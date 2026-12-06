package dev.godetect.tf2demo

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import kotlin.math.hypot

/**
 * Analog flight stick for the 3D player's free camera. Dragging inside the
 * circle reports axes in -1..1 (forward, side); releasing recentres the knob
 * and reports zero so the camera stops.
 */
class PlayerJoystick @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    /** `forward` is up on screen (negative y), `side` is right. */
    var onMove: ((forward: Float, side: Float) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val tint = themeColor(android.R.attr.colorControlNormal)
    private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ColorUtils.setAlphaComponent(tint, 0x33)
        style = Paint.Style.FILL
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ColorUtils.setAlphaComponent(tint, 0x66)
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
    }
    private val knobPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ColorUtils.setAlphaComponent(tint, 0xCC)
        style = Paint.Style.FILL
    }

    private var knobX = 0f
    private var knobY = 0f

    /** Resolves a theme colour so the stick is visible in light and dark themes. */
    private fun themeColor(attr: Int): Int {
        val value = TypedValue()
        return if (context.theme.resolveAttribute(attr, value, true)) {
            if (value.resourceId != 0) ContextCompat.getColor(context, value.resourceId)
            else value.data
        } else {
            0xFFFFFFFF.toInt()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val centerX = width / 2f
        val centerY = height / 2f
        val radius = (minOf(centerX, centerY) - 2f).coerceAtLeast(1f)
        canvas.drawCircle(centerX, centerY, radius, basePaint)
        canvas.drawCircle(centerX, centerY, radius, ringPaint)
        canvas.drawCircle(centerX + knobX, centerY + knobY, radius * 0.34f, knobPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val centerX = width / 2f
        val centerY = height / 2f
        val radius = (minOf(centerX, centerY) - 2f).coerceAtLeast(1f)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                var dx = event.x - centerX
                var dy = event.y - centerY
                val length = hypot(dx, dy)
                if (length > radius) {
                    dx = dx / length * radius
                    dy = dy / length * radius
                }
                knobX = dx
                knobY = dy
                invalidate()
                onMove?.invoke(
                    (-dy / radius).coerceIn(-1f, 1f),
                    (dx / radius).coerceIn(-1f, 1f),
                )
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                reset()
                performClick()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean = super.performClick()

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility != View.VISIBLE) reset()
    }

    /** Recentres the knob and tells the player the stick is idle. */
    fun reset() {
        if (knobX == 0f && knobY == 0f) {
            onMove?.invoke(0f, 0f)
            return
        }
        knobX = 0f
        knobY = 0f
        invalidate()
        onMove?.invoke(0f, 0f)
    }
}
