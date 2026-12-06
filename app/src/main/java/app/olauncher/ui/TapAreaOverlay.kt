package app.olauncher.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import app.olauncher.helper.getColorFromAttr

// Briefly outlines the tappable area of each visible app row in the app list, so the
// "minimum tap width" setting can be judged by eye. Touches pass straight through.
class TapAreaOverlay @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null,
) : View(context, attrs) {

    var rects: (() -> List<RectF>)? = null

    private val density = resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density
    }
    private val loc = IntArray(2)

    init {
        visibility = GONE
        isClickable = false
        isFocusable = false
    }

    fun flash(holdMs: Long = 3000L) {
        val base = context.getColorFromAttr(app.olauncher.R.attr.primaryColor)
        fill.color = (base and 0x00FFFFFF) or (0x40 shl 24)
        line.color = (base and 0x00FFFFFF) or (0xC0 shl 24)
        animate().cancel()
        alpha = 1f
        visibility = VISIBLE
        animate().alpha(0f).setStartDelay(holdMs).setDuration(600L).withEndAction { visibility = GONE }.start()
    }

    override fun onDraw(canvas: Canvas) {
        getLocationInWindow(loc)
        val r = 12 * density
        rects?.invoke()?.forEach {
            val x = RectF(it.left - loc[0], it.top - loc[1], it.right - loc[0], it.bottom - loc[1])
            canvas.drawRoundRect(x, r, r, fill)
            canvas.drawRoundRect(x, r, r, line)
        }
        postInvalidateOnAnimation()
    }
}
