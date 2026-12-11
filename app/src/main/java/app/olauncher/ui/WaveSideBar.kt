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
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * A-Z scrubber. Drag along the letters to jump through the list: a large letter bubble
 * sits up and to the left of the finger and the phone ticks on every letter.
 * Long-press the letters to move them, change how tall they are, and widen or narrow
 * the pill-shaped scrub area around them.
 *
 * The view fills its parent; the letters span [topPercent]..[bottomPercent] of the
 * height, centred at [xFraction] of the width. Touches elsewhere fall through. The
 * scrub area is not handled by touching this view: the list underneath keeps its taps
 * and long presses, and hands over only a vertical drag, through [beginDrag].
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

    /** The list moved on its own: where it is now, so a look that marks its place can follow. */
    var listLetter = 0
        set(value) {
            if (field == value) return
            field = value
            if (looks != null) invalidate()
        }
    /** The first app under a letter, for the looks that name it. */
    var appUnder: ((String) -> String?)? = null

    var topPercent = 30
    var bottomPercent = 90
    var onLetterSelected: ((String) -> Unit)? = null
    /** Every move while scrubbing: the letter, and how far through its stretch of the strip (0 to 1). */
    var onScrubMoved: ((String, Float) -> Unit)? = null
    /** Called when a scrub finishes, whichever strip it began on. */
    var onScrubEnd: (() -> Unit)? = null
    /** The letters were moved, or the scrub area resized. */
    var onPlaceChanged: (() -> Unit)? = null

    /** Centre of the letters as a share of the width; below zero means by the right edge. */
    var xFraction = -1f
    /** How far the scrub area reaches beyond the letters, the same on every side. */
    var areaPadDp = DEFAULT_AREA_PAD_DP
    /** Edit mode began (true) or ended (false), so Back can end it. */
    var onEditing: ((Boolean) -> Unit)? = null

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
    private val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        color = this@WaveSideBar.color
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = this@WaveSideBar.color }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 15f * density
        color = 0xFFFFFFFF.toInt()
    }
    private val areaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = (this@WaveSideBar.color and 0x00FFFFFF) or 0x33000000 }
    private val bounds = Rect()
    private val loc = IntArray(2)
    private val area = RectF()
    private val lookState = ScrubberLooks.State()

    // Null draws the plain letters
    private val looks = app.olauncher.data.Prefs(context).scrubberLook.takeIf { it != ScrubberLooks.LETTERS }
        ?.let { ScrubberLooks(context, it, color, letterPaint.typeface) }

    private fun drawLook(canvas: Canvas, looks: ScrubberLooks, rail: Boolean) {
        val active = selected >= 0 && touchY >= 0f
        val position = when {
            active -> ((touchY - stripTop()) / itemHeight()).coerceIn(0f, letters.size - 0.001f)
            else -> listLetter.coerceIn(0, letters.size - 1) + 0.5f
        }
        val st = lookState // one, reused: this runs on every frame of a scrub
        st.width = width
        st.height = height
        st.letters = letters
        st.top = stripTop()
        st.bottom = stripBottom()
        st.cx = stripCenterX()
        st.position = position
        st.selected = if (active) selected else -1
        st.fingerX = fingerX
        st.fingerY = fingerY
        st.rail = rail
        st.label = if (active) appUnder?.invoke(letters[selected]) else null
        looks.draw(canvas, st)
    }

    private var touchY = -1f
    private var selected = -1
    private var fingerX = 0f // where the finger is, in this view; the bubble is placed from it
    private var fingerY = 0f

    // Edit mode: what is being dragged, and whether this touch can still be the tap that finishes
    private var grabDx = 0f
    private var grabY = 0f
    private var grabTop = 0
    private var grabBottom = 0
    private var grabPad = 0f
    private var grabFromEdge = 0f
    private var tapToFinish = false

    /** A scrub carried over from a swipe up on the home screen. */
    private class Swipe(var rawY: Float) {
        var anchorY = Float.NaN // where the finger came to rest; scrubbing is measured from here
        var stillRawY = rawY
        var moving = false
    }
    private var swipe: Swipe? = null
    private val armSwipe = object : Runnable {
        override fun run() {
            val s = swipe ?: return
            if (height == 0 || letters.isEmpty()) {
                postDelayed(this, 30)
                return
            }
            arm(s)
            tick() // ready: the finger can now move through the letters
        }
    }

    // Take where the finger is as the starting point
    private fun arm(s: Swipe) {
        getLocationOnScreen(loc)
        val y = s.rawY - loc[1]
        s.anchorY = y
        invalidate()
    }

    /** A vertical drag began in the scrub area. It scrubs at once; follow it with [forwardScrub]. */
    fun beginDrag(downRawY: Float) {
        val s = Swipe(downRawY) // the letters stay where they are, in view
        swipe = s
        arm(s)
        s.moving = true
    }

    /** Whether a drag starting at this screen position should scrub. */
    fun inScrubArea(rawX: Float, rawY: Float): Boolean {
        if (editMode || letters.isEmpty() || visibility != VISIBLE) return false
        getLocationOnScreen(loc)
        return fromAreaEdge(rawX - loc[0], rawY - loc[1]) <= 0f
    }

    // The scrub area never takes so much that nothing is left beside it to scroll
    private fun fitPad(dp: Float): Float = fit(dp, stripCenterX(), width.toFloat(), density)

    private fun areaRect(): RectF {
        val pad = fitPad(areaPadDp) * density
        area.set(stripLeft() - pad, stripTop() - pad, stripRight() + pad, stripBottom() + pad)
        return area
    }

    // How far a point is from the pill's outline: below zero inside it
    private fun fromAreaEdge(x: Float, y: Float): Float {
        val a = areaRect()
        val r = min(a.width(), a.height()) / 2f
        val qx = abs(x - a.centerX()) - (a.width() / 2f - r)
        val qy = abs(y - a.centerY()) - (a.height() / 2f - r)
        return hypot(max(qx, 0f), max(qy, 0f)) + min(max(qx, qy), 0f) - r
    }

    // Dragging sideways from the screen edge is Android's back gesture. While editing, claim the
    // pill from it; Android honours at most 200dp of height, so that is taken around the middle
    private fun claimEdge() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        systemGestureExclusionRects = if (!editMode) emptyList() else {
            val a = areaRect()
            val half = min(a.height() / 2f, 100f * density)
            listOf(Rect(max(0f, a.left).toInt(), (a.centerY() - half).toInt(), min(width.toFloat(), a.right).toInt(), (a.centerY() + half).toInt()))
        }
    }

    /** The finger is still down after swiping up. It scrubs once it has come to rest. */
    fun beginSwipe(rawY: Float) {
        swipe = Swipe(rawY)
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
        claimEdge()
        onEditing?.invoke(true)
        touchY = -1f
        selected = -1
        tapToFinish = false // the finger that held is still down; its lift must not close this
        onScrubEnd?.invoke() // the hold may have moved the list to one letter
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

    private fun stripTop() = height * topPercent / 100f
    private fun stripBottom() = height * bottomPercent / 100f
    private fun stripCenterX() =
        if (xFraction < 0f) width - edgeMargin - stripWidth / 2f
        else (xFraction * width).coerceIn(stripWidth / 2f, max(stripWidth / 2f, width - stripWidth / 2f))
    private fun stripRight() = stripCenterX() + stripWidth / 2f
    private fun stripLeft() = stripCenterX() - stripWidth / 2f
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
            canvas.drawColor(0xB3000000.toInt())
            val rect = areaRect()
            val round = min(rect.width(), rect.height()) / 2f
            canvas.drawRoundRect(rect, round, round, areaPaint)
            canvas.drawRoundRect(rect, round, round, outlinePaint)
        }

        // Editing always shows the plain letters: they mark out what is being moved
        if (looks != null && !editMode) {
            drawLook(canvas, looks, rail = true)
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

        if (selected >= 0 && touchY >= 0f) drawBubble(canvas)

        if (editMode) {
            canvas.drawCircle(cx, top, handleRadius, handlePaint)
            canvas.drawCircle(cx, stripBottom(), handleRadius, handlePaint)
            hint(canvas, context.getString(R.string.scrub_edit_move), width / 2f, height * 0.07f)
            hint(canvas, context.getString(R.string.scrub_edit_area), width / 2f, height * 0.07f + 24f * density)
            hint(canvas, context.getString(R.string.scrub_edit_done), width / 2f, height * 0.07f + 48f * density)
        }
    }

    private fun hint(canvas: Canvas, text: String, x: Float, y: Float) = canvas.drawText(text, x, y, hintPaint)

    // At half past ten from the finger, so the thumb doesn't cover it; half past one when there's no room
    private fun drawBubble(canvas: Canvas) {
        val radius = 36f * density
        val off = BUBBLE_DISTANCE_DP * density * 0.707f
        var x = fingerX - off
        if (x < radius) x = fingerX + off
        x = x.coerceIn(radius, max(radius, width - radius))
        val y = (fingerY - off).coerceIn(radius, max(radius, height - radius))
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
                // A deliberate hold: about a second, so resting on a letter to read the list doesn't start it
                postDelayed(longPressRunnable, (ViewConfiguration.getLongPressTimeout() * 2.5f).toLong())
                fingerX = event.x
                fingerY = event.y
                update(event.y)
            }

            MotionEvent.ACTION_MOVE -> {
                if (abs(event.x - downX) > touchSlop || abs(event.y - downY) > touchSlop)
                    removeCallbacks(longPressRunnable)
                fingerX = event.x
                fingerY = event.y
                if (!longPressed) {
                    val was = selected
                    update(event.y)
                    // Scrubbing to another letter, however slowly, is not a hold
                    if (selected != was) removeCallbacks(longPressRunnable)
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPressRunnable)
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
                val slop = handleRadius * 2f
                val cx = stripCenterX()
                val fromEdge = fromAreaEdge(event.x, event.y)
                val onLetters = abs(event.x - cx) < stripWidth / 2f + 4f * density && event.y > stripTop() && event.y < stripBottom()
                dragging = when {
                    abs(event.y - stripTop()) < slop && abs(event.x - cx) < slop -> DRAG_TOP
                    abs(event.y - stripBottom()) < slop && abs(event.x - cx) < slop -> DRAG_BOTTOM
                    onLetters -> DRAG_LETTERS
                    abs(fromEdge) < AREA_EDGE_REACH_DP * density -> DRAG_AREA
                    fromEdge < 0f -> DRAG_LETTERS
                    else -> DRAG_NONE
                }
                areaPadDp = fitPad(areaPadDp)
                grabPad = areaPadDp
                grabFromEdge = fromEdge
                grabDx = event.x - cx
                grabY = event.y
                grabTop = topPercent
                grabBottom = bottomPercent
                downX = event.x
                downY = event.y
                tapToFinish = dragging == DRAG_NONE
            }

            MotionEvent.ACTION_MOVE -> {
                if (abs(event.x - downX) > touchSlop || abs(event.y - downY) > touchSlop) tapToFinish = false
                val pct = (event.y / height * 100f).toInt()
                when (dragging) {
                    DRAG_TOP -> topPercent = min(max(pct, 5), bottomPercent - minGapPercent)
                    DRAG_BOTTOM -> bottomPercent = max(min(pct, 98), topPercent + minGapPercent)
                    DRAG_LETTERS -> {
                        val half = stripWidth / 2f / width
                        xFraction = ((event.x - grabDx) / width).coerceIn(half, 1f - half)
                        // Pushed all the way right, they go back to their usual place by the edge
                        if (xFraction * width >= width - edgeMargin - half * width) xFraction = -1f
                        val span = grabBottom - grabTop
                        topPercent = (grabTop + ((event.y - grabY) / height * 100f).toInt()).coerceIn(5, max(5, 98 - span))
                        bottomPercent = topPercent + span
                    }
                    // The outline follows the finger: as much padding as it has moved out or in
                    DRAG_AREA -> {
                        val now = areaPadDp
                        areaPadDp = grabPad // measure against the pill as it was when the drag began
                        val moved = fromAreaEdge(event.x, event.y) - grabFromEdge
                        areaPadDp = now
                        areaPadDp = fitPad(grabPad + moved / density)
                    }
                }
                invalidate()
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (tapToFinish && event.actionMasked == MotionEvent.ACTION_UP) finishEditing()
                else if (dragging != DRAG_NONE) onPlaceChanged?.invoke()
                dragging = DRAG_NONE
                tapToFinish = false
                if (editMode) claimEdge()
            }
        }
        // Consume everything while editing so the list underneath doesn't scroll.
        return true
    }

    /** Leave edit mode, keeping what was changed. False if it wasn't on. */
    fun finishEditing(): Boolean {
        if (!editMode) return false
        editMode = false
        dragging = DRAG_NONE
        claimEdge()
        onPlaceChanged?.invoke()
        onEditing?.invoke(false)
        invalidate()
        return true
    }

    /** Carry on a gesture that started on the home screen: [rawX], [rawY] is the finger's screen position. */
    fun forwardScrub(action: Int, rawX: Float, rawY: Float) {
        val s = swipe
        s?.rawY = rawY
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            removeCallbacks(armSwipe)
            onScrubEnd?.invoke()
            swipe = null
            touchY = -1f
            selected = -1
            invalidate()
            return
        }
        if (letters.isEmpty() || editMode) return
        getLocationOnScreen(loc)
        val y = rawY - loc[1]
        fingerX = rawX - loc[0]
        fingerY = y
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

    // Which way the finger last went along the scrubber, so a tremor back the other way is not taken as a turn
    private var scrubDir = 0f

    private fun update(y: Float) {
        val next = min(max(y, stripTop()), stripBottom())
        if (selected < 0) scrubDir = 0f
        else {
            val step = next - touchY
            if (step == 0f) return
            if (scrubDir != 0f && kotlin.math.sign(step) != scrubDir && abs(step) < REVERSE_DP * density) return
            scrubDir = kotlin.math.sign(step)
        }
        touchY = next
        val index = min(letters.size - 1, max(0, ((touchY - stripTop()) / itemHeight()).toInt()))
        if (index != selected) {
            selected = index
            tick()
            onLetterSelected?.invoke(letters[index])
        }
        onScrubMoved?.invoke(letters[index], ((touchY - stripTop()) / itemHeight() - index).coerceIn(0f, 1f))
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
        private const val DRAG_LETTERS = 3
        private const val DRAG_AREA = 4
        private const val BUBBLE_DISTANCE_DP = 100f
        private const val MIN_SCROLL_SHARE = 0.15f
        const val DEFAULT_AREA_PAD_DP = 56f
        private const val MIN_AREA_PAD_DP = 20f
        private const val AREA_EDGE_REACH_DP = 24f
        private const val STRIP_WIDTH_DP = 34f
        private const val REVERSE_DP = 1.5f // how far back along the scrubber the finger must go to count as turning
        private const val EDGE_MARGIN_DP = 7f

        private fun fit(dp: Float, cx: Float, width: Float, density: Float): Float {
            val most = (max(cx, width - cx) - STRIP_WIDTH_DP * density / 2f - width * MIN_SCROLL_SHARE) / density
            return dp.coerceIn(MIN_AREA_PAD_DP, max(MIN_AREA_PAD_DP, most))
        }

        /** Left and right edges of the scrub area, before the view exists: where the list has to stop. */
        fun areaEdges(widthPx: Float, xFraction: Float, padDp: Float, density: Float): Pair<Float, Float> {
            val half = STRIP_WIDTH_DP * density / 2f
            val cx = if (xFraction < 0f) widthPx - EDGE_MARGIN_DP * density - half
            else (xFraction * widthPx).coerceIn(half, max(half, widthPx - half))
            val pad = fit(padDp, cx, widthPx, density) * density
            return (cx - half - pad) to (cx + half + pad)
        }
    }
}
