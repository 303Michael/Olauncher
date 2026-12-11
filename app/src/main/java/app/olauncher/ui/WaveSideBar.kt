package app.olauncher.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.AttributeSet
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import app.olauncher.R
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * A-Z scrubber on the right edge. Drag along the strip to jump through the list: a
 * large letter bubble follows the finger and the phone ticks on every letter.
 * Long-press the strip to adjust where the alphabet starts and ends on screen.
 *
 * The view fills the full height of the drawer; the strip itself spans
 * [topPercent]..[bottomPercent] of that height. Touches outside the strip fall
 * through to the list underneath. The strip sits close to the right edge. A
 * sideways swipe from the edge still triggers the system back gesture (Android
 * only treats horizontal edge swipes as back), while vertical drags scrub.
 */
class WaveSideBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    var letters: List<String> = emptyList()
        set(value) {
            if (field == value) return
            field = value
            selected = -1
            invalidate()
        }

    var topPercent = 30
    var bottomPercent = 90
    var onLetterSelected: ((String) -> Unit)? = null
    var onReleased: (() -> Unit)? = null
    /** When set, touching the strip calls this with the letter under the finger and the gesture is handed on. */
    var onScrubStart: ((String) -> Unit)? = null
    private var handedOff = false
    /** Called when a scrub finishes, whichever strip it began on. */
    var onScrubEnd: (() -> Unit)? = null
    var onRangeChanged: ((top: Int, bottom: Int) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val stripWidth = 34f * density
    private val edgeMargin = 7f * density
    private val handleRadius = 14f * density
    private val minGapPercent = 15

    private val color = themeColor()
    private val navScale = app.olauncher.data.Prefs(context).fontScaleNav / 100f
    private val letterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Fonts.typeface(app.olauncher.data.Prefs(context), Typeface.BOLD)
        textSize = 12f * density * app.olauncher.data.Prefs(context).fontScaleNav / 100f
        color = this@WaveSideBar.color
    }
    private val bubblePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCC000000.toInt() }
    private val bubbleTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Fonts.typeface(app.olauncher.data.Prefs(context), Typeface.BOLD)
        textSize = 34f * density
        color = this@WaveSideBar.color
    }
    private val panelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x66000000 }
    private val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        color = this@WaveSideBar.color
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = this@WaveSideBar.color }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.RIGHT
        textSize = 13f * density
        color = this@WaveSideBar.color
    }
    private val bounds = Rect()

    private var touchY = -1f
    private var selected = -1

    /** A scrub carried over from a swipe up on the home screen. */
    private class Swipe(val underThumb: Boolean, val showLetters: Boolean, var rawX: Float, var rawY: Float) {
        var anchorY = Float.NaN // where the finger came to rest; scrubbing is measured from here
        var stillRawY = rawY
        var moving = false
        var rangeTop = Float.NaN // set when the letters are placed around the finger
        var rangeHeight = 0f
    }
    private var swipe: Swipe? = null
    private val armSwipe = object : Runnable {
        override fun run() {
            val s = swipe ?: return
            if (height == 0 || letters.isEmpty()) {
                postDelayed(this, 30)
                return
            }
            val loc = IntArray(2)
            getLocationOnScreen(loc)
            val y = s.rawY - loc[1]
            s.anchorY = y
            tick() // ready: the finger can now move through the letters
            if (s.underThumb) {
                s.rangeHeight = height * (bottomPercent - topPercent) / 100f
                s.rangeTop = (y - s.rangeHeight / 2f).coerceIn(height * 0.04f, max(height * 0.04f, height * 0.96f - s.rangeHeight))
            }
            invalidate()
        }
    }

    /** The finger is still down after swiping up. It scrubs once it has come to rest. */
    fun beginSwipe(underThumb: Boolean, showLetters: Boolean, rawX: Float, rawY: Float) {
        swipe = Swipe(underThumb, showLetters, rawX, rawY)
        removeCallbacks(armSwipe)
        postDelayed(armSwipe, SWIPE_PAUSE_MS)
    }

    private var editMode = false
    private var dragging = DRAG_NONE
    private var downX = 0f
    private var downY = 0f
    private var longPressed = false
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val longPressRunnable = Runnable {
        longPressed = true
        editMode = true
        touchY = -1f
        selected = -1
        tick()
        invalidate()
    }

    private val vibrator: Vibrator? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
            (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        else
            @Suppress("DEPRECATION") context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

    private fun themeColor(): Int {
        val tv = TypedValue()
        return if (context.theme.resolveAttribute(R.attr.primaryColor, tv, true)) tv.data else 0xFFFFFFFF.toInt()
    }

    private fun stripTop() = swipe?.rangeTop?.takeUnless { it.isNaN() } ?: (height * topPercent / 100f)
    private fun stripBottom() = swipe?.takeUnless { it.rangeTop.isNaN() }?.let { it.rangeTop + it.rangeHeight }
        ?: (height * bottomPercent / 100f)
    private fun stripRight() = width - edgeMargin
    private fun stripLeft() = stripRight() - stripWidth
    private fun stripCenterX() = stripRight() - stripWidth / 2f
    private fun itemHeight() = if (letters.isEmpty()) 0f else (stripBottom() - stripTop()) / letters.size

    private fun tick() {
        val v = vibrator ?: return
        if (!v.hasVibrator()) return
        try {
            when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ->
                    v.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))

                Build.VERSION.SDK_INT >= Build.VERSION_CODES.O ->
                    v.vibrate(VibrationEffect.createOneShot(8, VibrationEffect.DEFAULT_AMPLITUDE))

                else -> @Suppress("DEPRECATION") v.vibrate(8)
            }
        } catch (_: Exception) {
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (letters.isEmpty()) return
        val top = stripTop()
        val itemH = itemHeight()
        val cx = stripCenterX()

        if (editMode) {
            val rect = RectF(stripLeft(), top, stripRight(), stripBottom())
            canvas.drawRoundRect(rect, 12f * density, 12f * density, panelPaint)
            canvas.drawRoundRect(rect, 12f * density, 12f * density, outlinePaint)
        }

        val s = swipe
        if (s != null && !s.showLetters) {
            // No strip: just the letter, above the finger where it can be seen
            if (selected >= 0) {
                val loc = IntArray(2)
                getLocationOnScreen(loc)
                val r = 36f * density
                val x = (s.rawX - loc[0]).coerceIn(r, max(r, width - r))
                val y = (s.rawY - loc[1] - 100f * density).coerceIn(r, max(r, height - r))
                drawBubble(canvas, x, y, r)
            }
            return
        }

        letters.forEachIndexed { i, letter ->
            val cy = top + itemH * (i + 0.5f)
            val active = i == selected
            letterPaint.alpha = if (active) 255 else 150
            letterPaint.textSize = (if (active) 16f else 12f) * density * navScale
            letterPaint.getTextBounds(letter, 0, letter.length, bounds)
            canvas.drawText(letter, cx, cy + bounds.height() / 2f, letterPaint)
        }

        if (selected >= 0 && touchY >= 0f) {
            val bubbleR = 36f * density
            val bx = stripLeft() - bubbleR - 16f * density
            val by = min(max(touchY, bubbleR), height - bubbleR)
            drawBubble(canvas, bx, by, bubbleR)
        }

        if (editMode) {
            canvas.drawCircle(cx, top, handleRadius, handlePaint)
            canvas.drawCircle(cx, stripBottom(), handleRadius, handlePaint)
            val hx = stripLeft() - 16f * density
            val hy = (top + stripBottom()) / 2f
            canvas.drawText("Drag the dots", hx, hy - 8f * density, hintPaint)
            canvas.drawText("Tap here when done", hx, hy + 14f * density, hintPaint)
        }
    }

    private fun drawBubble(canvas: Canvas, x: Float, y: Float, radius: Float) {
        canvas.drawCircle(x, y, radius, bubblePaint)
        bubbleTextPaint.getTextBounds(letters[selected], 0, letters[selected].length, bounds)
        canvas.drawText(letters[selected], x, y + bounds.height() / 2f, bubbleTextPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (letters.isEmpty()) return false
        return if (editMode) handleEdit(event) else handleScrub(event)
    }

    private fun handleScrub(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // Only the strip reacts; everything else falls through to the list.
                if (event.x < stripLeft() || event.x > stripRight() || event.y < stripTop() || event.y > stripBottom()) return false
                parent?.requestDisallowInterceptTouchEvent(true)
                downX = event.x
                downY = event.y
                longPressed = false
                handedOff = false
                val start = onScrubStart
                if (start != null) {
                    val i = min(letters.size - 1, max(0, ((event.y - stripTop()) / itemHeight()).toInt()))
                    handedOff = true
                    start(letters[i])
                    return true
                }
                postDelayed(longPressRunnable, (ViewConfiguration.getLongPressTimeout() * 1.6f).toLong())
                update(event.y)
            }

            MotionEvent.ACTION_MOVE -> {
                if (handedOff) return true
                if (abs(event.x - downX) > touchSlop || abs(event.y - downY) > touchSlop)
                    removeCallbacks(longPressRunnable)
                if (!longPressed) update(event.y)
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPressRunnable)
                if (handedOff) { handedOff = false; return true }
                if (event.actionMasked == MotionEvent.ACTION_UP && !longPressed && selected >= 0) onReleased?.invoke()
                onScrubEnd?.invoke()
                touchY = -1f
                selected = -1
                invalidate()
            }
        }
        return true
    }

    private fun handleEdit(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val slop = handleRadius * 2.5f
                dragging = when {
                    abs(event.y - stripTop()) < slop && event.x > stripLeft() - slop -> DRAG_TOP
                    abs(event.y - stripBottom()) < slop && event.x > stripLeft() - slop -> DRAG_BOTTOM
                    else -> DRAG_NONE
                }
                if (dragging == DRAG_NONE) {
                    // Tap anywhere else (the hint text, the panel or empty space) finishes editing.
                    editMode = false
                    onRangeChanged?.invoke(topPercent, bottomPercent)
                    invalidate()
                }
            }

            MotionEvent.ACTION_MOVE -> {
                val pct = (event.y / height * 100f).toInt()
                when (dragging) {
                    DRAG_TOP -> topPercent = min(max(pct, 5), bottomPercent - minGapPercent)
                    DRAG_BOTTOM -> bottomPercent = max(min(pct, 98), topPercent + minGapPercent)
                }
                invalidate()
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (dragging != DRAG_NONE) onRangeChanged?.invoke(topPercent, bottomPercent)
                dragging = DRAG_NONE
            }
        }
        // Consume everything while editing so the list underneath doesn't scroll.
        return true
    }

    val isEditing get() = editMode

    /** Carry on a gesture that started on the home screen: [rawX], [rawY] is the finger's screen position. */
    fun forwardScrub(action: Int, rawX: Float, rawY: Float) {
        val s = swipe
        s?.rawX = rawX
        s?.rawY = rawY
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            removeCallbacks(armSwipe)
            if (selected >= 0) onScrubEnd?.invoke()
            swipe = null
            touchY = -1f
            selected = -1
            invalidate()
            return
        }
        if (letters.isEmpty() || editMode) return
        val loc = IntArray(2)
        getLocationOnScreen(loc)
        val y = rawY - loc[1]
        if (s != null && s.anchorY.isNaN()) {
            // Still travelling: that is only the swipe, so start waiting for the pause again
            if (abs(rawY - s.stillRawY) > SWIPE_STILL_DP * density) {
                s.stillRawY = rawY
                removeCallbacks(armSwipe)
                postDelayed(armSwipe, SWIPE_PAUSE_MS)
            }
            return
        }
        if (s != null && !s.moving) {
            // Not yet far enough from where it rested to mean anything
            if (abs(y - s.anchorY) < SWIPE_DEAD_ZONE_DP * density) return
            s.moving = true
        }
        update(y)
    }

    fun hitsStrip(x: Float, y: Float) =
        x >= stripLeft() && x <= stripRight() && y >= stripTop() && y <= stripBottom()

    private fun update(y: Float) {
        touchY = min(max(y, stripTop()), stripBottom())
        val index = min(letters.size - 1, max(0, ((touchY - stripTop()) / itemHeight()).toInt()))
        if (index != selected) {
            selected = index
            tick()
            onLetterSelected?.invoke(letters[index])
        }
        invalidate()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(longPressRunnable)
        removeCallbacks(armSwipe)
        super.onDetachedFromWindow()
    }

    companion object {
        private const val SWIPE_PAUSE_MS = 130L
        private const val SWIPE_STILL_DP = 6f
        private const val SWIPE_DEAD_ZONE_DP = 14f
        private const val DRAG_NONE = 0
        private const val DRAG_TOP = 1
        private const val DRAG_BOTTOM = 2
    }
}
