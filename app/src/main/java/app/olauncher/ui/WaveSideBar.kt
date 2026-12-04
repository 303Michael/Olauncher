package app.olauncher.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.os.Build
import android.util.AttributeSet
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import app.olauncher.R
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * Niagara-style alphabet scrubber. Letters sit along the right edge; while a finger
 * drags over them, letters near the finger bulge to the left and grow, and
 * [onLetterSelected] fires (with a haptic tick) each time the finger crosses a letter.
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

    var onLetterSelected: ((String) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val baseTextSize = 11f * density
    private val maxBulge = 56f * density
    private val spread = 56f * density // vertical reach of the wave
    private val rightPadding = 10f * density

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
        color = themeColor()
    }
    private val bounds = Rect()

    private var touchY = -1f
    private var selected = -1

    private fun themeColor(): Int {
        val tv = TypedValue()
        return if (context.theme.resolveAttribute(R.attr.primaryColor, tv, true)) tv.data else 0xFFFFFFFF.toInt()
    }

    private fun itemHeight() = if (letters.isEmpty()) 0f else height.toFloat() / letters.size

    override fun onDraw(canvas: Canvas) {
        if (letters.isEmpty()) return
        val itemH = itemHeight()
        val baseX = width - rightPadding
        val touching = touchY >= 0f
        letters.forEachIndexed { i, letter ->
            val cy = itemH * (i + 0.5f)
            var influence = 0f
            if (touching) {
                val d = (cy - touchY) / spread
                influence = exp(-d * d)
            }
            paint.textSize = baseTextSize * (1f + influence * 1.1f)
            paint.alpha = if (touching) (110 + 145 * influence).toInt() else 150
            paint.getTextBounds(letter, 0, letter.length, bounds)
            canvas.drawText(letter, baseX - influence * maxBulge, cy + bounds.height() / 2f, paint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (letters.isEmpty()) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                update(event.y)
            }

            MotionEvent.ACTION_MOVE -> update(event.y)

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                touchY = -1f
                selected = -1
                invalidate()
            }
        }
        return true
    }

    private fun update(y: Float) {
        touchY = min(max(y, 0f), height.toFloat())
        val index = min(letters.size - 1, max(0, (touchY / itemHeight()).toInt()))
        if (index != selected) {
            selected = index
            performHapticFeedback(
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) HapticFeedbackConstants.CLOCK_TICK
                else HapticFeedbackConstants.KEYBOARD_TAP
            )
            onLetterSelected?.invoke(letters[index])
        }
        invalidate()
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        // Keep the system back-swipe gesture from stealing touches on this edge.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            systemGestureExclusionRects = listOf(Rect(0, 0, right - left, bottom - top))
        }
    }
}
