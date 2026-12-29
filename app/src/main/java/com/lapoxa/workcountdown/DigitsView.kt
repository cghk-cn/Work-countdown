package com.lapoxa.workcountdown

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.view.View

/**
 * 等寬數字顯示：Clash Display 冇 tabular figures，逐秒跳嘅時候數字會左右郁，
 * 所以每個數字放喺同一闊度嘅格仔入面置中畫。可選細啲嘅後綴（例如 "%"）。
 */
class DigitsView(context: Context) : View(context) {

    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.INK }
    private val suffixPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.INK }

    var text: String = ""
        set(value) {
            if (field == value) return
            val relayout = value.length != field.length
            field = value
            if (relayout) requestLayout()
            contentDescription = value + suffix
            invalidate()
        }
    var suffix: String = ""
        set(value) { field = value; requestLayout(); invalidate() }

    /** 字距（em 倍數，負數 = 收緊） */
    var tracking = -0.01f
    var suffixScale = 0.42f

    fun setTextSizeSp(sp: Float) {
        paint.textSize = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, sp, resources.displayMetrics)
        suffixPaint.textSize = paint.textSize * suffixScale
        requestLayout()
    }

    fun setTypeface(tf: Typeface) {
        paint.typeface = tf; suffixPaint.typeface = tf; requestLayout()
    }

    fun setColors(main: Int, suffixColor: Int) {
        paint.color = main; suffixPaint.color = suffixColor; invalidate()
    }

    private fun digitCell(): Float = (0..9).maxOf { paint.measureText(it.toString()) }

    private fun charWidth(ch: Char): Float =
        if (ch.isDigit()) digitCell() else paint.measureText(ch.toString())

    private fun contentWidth(): Float {
        val track = tracking * paint.textSize
        var w = 0f
        text.forEach { w += charWidth(it) + track }
        if (suffix.isNotEmpty()) w += 0.06f * paint.textSize + suffixPaint.measureText(suffix)
        return w
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val fm = paint.fontMetrics
        // 只用 cap 高度附近嘅範圍，令大數字上下唔會留太多空
        val h = (fm.descent - fm.ascent) * 0.86f
        setMeasuredDimension(
            resolveSize((contentWidth() + paddingLeft + paddingRight).toInt() + 2, widthMeasureSpec),
            resolveSize((h + paddingTop + paddingBottom).toInt(), heightMeasureSpec),
        )
    }

    override fun onDraw(canvas: Canvas) {
        val fm = paint.fontMetrics
        val boxH = height - paddingTop - paddingBottom
        val baseline = paddingTop + boxH / 2f - (fm.ascent + fm.descent) / 2f
        val avail = (width - paddingLeft - paddingRight).toFloat()
        val cwTotal = contentWidth()
        val scale = if (avail > 0f && cwTotal > avail) avail / cwTotal else 1f
        val saved = canvas.save()
        if (scale < 1f) {
            canvas.scale(scale, scale, paddingLeft.toFloat(), paddingTop + boxH / 2f)
        }
        val track = tracking * paint.textSize
        var x = paddingLeft.toFloat()
        val cell = digitCell()
        for (ch in text) {
            val s = ch.toString()
            val cw = if (ch.isDigit()) cell else paint.measureText(s)
            val gw = paint.measureText(s)
            canvas.drawText(s, x + (cw - gw) / 2f, baseline, paint)
            x += cw + track
        }
        if (suffix.isNotEmpty()) {
            x += 0.06f * paint.textSize
            // 後綴對齊數字頂部（cap height 附近）
            val capTop = baseline + fm.ascent * 0.72f
            val sfm = suffixPaint.fontMetrics
            canvas.drawText(suffix, x, capTop - sfm.ascent * 0.72f, suffixPaint)
        }
        canvas.restoreToCount(saved)
    }
}
