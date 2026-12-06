package dev.godetect.tf2demo

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import kotlin.math.min

/**
 * Centre crosshair for the 3D player, supporting the three styles and sizes
 * the visuals menu offers. A dark outline keeps it visible on both bright and
 * dark map areas.
 */
class CrosshairView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val density = resources.displayMetrics.density
    private val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(0xA6, 0, 0, 0)
        style = Paint.Style.STROKE
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }

    /** 0 = cross, 1 = dot, 2 = circle. */
    private var style = 0

    /** 0 = small, 1 = medium, 2 = large. */
    private var size = 1

    fun configure(style: Int, size: Int) {
        this.style = style.coerceIn(0, 2)
        this.size = size.coerceIn(0, 2)
        invalidate()
    }

    private val scale: Float
        get() = when (size) {
            0 -> 0.7f
            2 -> 1.35f
            else -> 1f
        }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val unit = density * scale
        val arm = min(width, height) / 2f - 2f * unit
        val gap = 4f * unit
        when (style) {
            1 -> {
                canvas.drawCircle(cx, cy, 2.4f * unit, linePaint)
                canvas.drawCircle(cx, cy, 2.4f * unit, outlinePaint)
            }

            2 -> {
                outlinePaint.strokeWidth = 2.6f * unit
                linePaint.strokeWidth = 1.4f * unit
                canvas.drawCircle(cx, cy, arm * 0.85f, outlinePaint)
                canvas.drawCircle(cx, cy, arm * 0.85f, linePaint)
            }

            else -> {
                outlinePaint.strokeWidth = 3.5f * unit
                linePaint.strokeWidth = 1.5f * unit
                for (paint in listOf(outlinePaint, linePaint)) {
                    canvas.drawLine(cx - arm, cy, cx - gap, cy, paint)
                    canvas.drawLine(cx + gap, cy, cx + arm, cy, paint)
                    canvas.drawLine(cx, cy - arm, cx, cy - gap, paint)
                    canvas.drawLine(cx, cy + gap, cx, cy + arm, paint)
                }
                canvas.drawCircle(cx, cy, 1.2f * unit, dotPaint)
            }
        }
    }
}
