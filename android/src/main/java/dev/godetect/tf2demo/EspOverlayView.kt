package dev.godetect.tf2demo

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View

/**
 * Nameplates drawn over the 3D scene for every player in view: name, class,
 * health (text and a small bar), uber charge and the weapon in hand.
 */
class EspOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    data class Label(
        val x: Float,
        val y: Float,
        val name: String,
        val info: String,
        val weapon: String?,
        val team: Int,
        val healthFraction: Float,
    )

    private var labels: List<Label> = emptyList()
    private val density = resources.displayMetrics.density

    private val namePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 13f * density
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }
    private val infoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 11f * density
        textAlign = Paint.Align.CENTER
    }
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xCC000000.toInt()
        textSize = 11f * density
        textAlign = Paint.Align.CENTER
    }
    private val barBackground = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x99000000.toInt()
    }
    private val barFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
    }

    fun setLabels(list: List<Label>) {
        labels = list
        invalidate()
    }

    private fun drawOutlined(canvas: Canvas, text: String, x: Float, y: Float, paint: Paint) {
        shadowPaint.textSize = paint.textSize
        shadowPaint.typeface = paint.typeface
        canvas.drawText(text, x, y + density, shadowPaint)
        canvas.drawText(text, x, y, paint)
    }

    override fun onDraw(canvas: Canvas) {
        val placed = ArrayList<Pair<Float, Float>>()
        for (label in labels) {
            var y = label.y
            // Nudge overlapping plates down so crowded areas stay readable.
            var attempts = 0
            while (attempts < 10 && placed.any { (x, otherY) -> kotlin.math.abs(x - label.x) < 170f * density && kotlin.math.abs(otherY - y) < 46f * density }) {
                y += 46f * density
                attempts++
            }
            placed.add(label.x to y)
            val top = y - 30f * density
            val teamColor = if (label.team == 2) 0xFFFF6B6B.toInt() else 0xFF6FA8FF.toInt()
            namePaint.color = teamColor
            drawOutlined(canvas, label.name, label.x, top, namePaint)
            if (label.info.isNotBlank()) {
                infoPaint.color = 0xFFFFFFFF.toInt()
                drawOutlined(canvas, label.info, label.x, top + 14f * density, infoPaint)
            }
            if (!label.weapon.isNullOrBlank()) {
                infoPaint.color = 0xFFDDDDDD.toInt()
                drawOutlined(canvas, label.weapon, label.x, top + 26f * density, infoPaint)
            }
            // Health bar under the text.
            val width = 46f * density
            val height = 3f * density
            val left = label.x - width / 2f
            val barTop = top + 31f * density
            canvas.drawRect(left, barTop, left + width, barTop + height, barBackground)
            barFill.color = when {
                label.healthFraction > 0.5f -> 0xFF7FD37F.toInt()
                label.healthFraction > 0.25f -> 0xFFFFD37A.toInt()
                else -> 0xFFFF6B6B.toInt()
            }
            canvas.drawRect(
                left,
                barTop,
                left + width * label.healthFraction.coerceIn(0f, 1f),
                barTop + height,
                barFill,
            )
        }
    }
}
