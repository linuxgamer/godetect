package dev.godetect.tf2demo

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import kotlin.math.abs

/**
 * Nameplates drawn over the 3D scene for every player in view: name, class,
 * health (text and an optional bar), uber charge and the weapon in hand.
 * The text shrinks automatically when many players are on screen.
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
        val showBar: Boolean,
    )

    private var labels: List<Label> = emptyList()
    private var scale = 1f
    private val density = resources.displayMetrics.density

    private val namePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }
    private val infoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xCC000000.toInt()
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
        scale = when {
            list.size > 10 -> 0.70f
            list.size > 6 -> 0.84f
            else -> 1f
        }
        invalidate()
    }

    private fun drawOutlined(canvas: Canvas, text: String, x: Float, y: Float, paint: Paint) {
        shadowPaint.textSize = paint.textSize
        shadowPaint.typeface = paint.typeface
        canvas.drawText(text, x, y + density * scale, shadowPaint)
        canvas.drawText(text, x, y, paint)
    }

    override fun onDraw(canvas: Canvas) {
        val unit = density * scale
        namePaint.textSize = 13f * unit
        infoPaint.textSize = 11f * unit
        val placed = ArrayList<Pair<Float, Float>>()
        for (label in labels) {
            // Never move a plate away from its player: skip it instead when it
            // would collide with one that is already drawn.
            val overlaps = placed.any { (x, y) ->
                abs(x - label.x) < 170f * unit && abs(y - label.y) < 46f * unit
            }
            if (overlaps) continue
            placed.add(label.x to label.y)
            val top = label.y - 30f * unit
            namePaint.color = if (label.team == 2) 0xFFFF6B6B.toInt() else 0xFF6FA8FF.toInt()
            drawOutlined(canvas, label.name, label.x, top, namePaint)
            if (label.info.isNotBlank()) {
                infoPaint.color = 0xFFFFFFFF.toInt()
                drawOutlined(canvas, label.info, label.x, top + 14f * unit, infoPaint)
            }
            if (!label.weapon.isNullOrBlank()) {
                infoPaint.color = 0xFFDDDDDD.toInt()
                drawOutlined(canvas, label.weapon, label.x, top + 26f * unit, infoPaint)
            }
            if (label.showBar) {
                val width = 46f * unit
                val height = 3f * unit
                val left = label.x - width / 2f
                val barTop = top + 31f * unit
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
}
