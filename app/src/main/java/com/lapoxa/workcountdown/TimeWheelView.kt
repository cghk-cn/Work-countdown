package com.lapoxa.workcountdown

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.Gravity
import android.widget.LinearLayout

/**
 * 時 / 分 兩條 [WheelPickerView] 並排，後面畫一條中央高亮帶（幼邊框 + 淡灰玻璃感），
 * 前面上下加白色漸層遮罩，令數字向上下淡出。
 */
class TimeWheelView(context: Context) : LinearLayout(context) {

    private val d = resources.displayMetrics.density
    val hourWheel = WheelPickerView(context).apply { setRange(0, 23) }
    val minuteWheel = WheelPickerView(context).apply { setRange(0, 59) }

    /** (hour, minute) 停定後 callback */
    var onTimeSettled: ((Int, Int) -> Unit)? = null

    private var hourUnit: String = "時"
    private var minuteUnit: String = "分"
    private var showColon: Boolean = true
    private var maxTotalMinutes: Int? = null

    private val bandFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.BAND }
    private val bandStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = d; color = Palette.LINE
    }
    private val colonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.INK; textAlign = Paint.Align.CENTER
    }
    private val unitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.SOFT
        textAlign = Paint.Align.LEFT
        textSize = 12 * d
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
    }
    private val fadePaint = Paint()
    private val band = RectF()

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER
        setWillNotDraw(false)
        val wheelH = (180 * d).toInt()
        addView(hourWheel, LayoutParams((92 * d).toInt(), wheelH))
        addView(android.view.View(context), LayoutParams((36 * d).toInt(), wheelH)) // 冒號/間距位
        addView(minuteWheel, LayoutParams((92 * d).toInt(), wheelH))
        val listener: (Int) -> Unit = {
            var h = hourWheel.value
            var m = minuteWheel.value
            val limit = maxTotalMinutes
            if (limit != null && h * 60 + m > limit) {
                h = limit / 60
                m = limit % 60
                if (hourWheel.value != h) hourWheel.setValue(h, animate = true)
                if (minuteWheel.value != m) minuteWheel.setValue(m, animate = true)
            }
            onTimeSettled?.invoke(h, m)
        }
        hourWheel.onValueSettled = listener
        minuteWheel.onValueSettled = listener
    }

    /**
     * 自訂小時範圍同單位標籤，同時兼容原本時鐘模式（0..23 時/分 + 冒號）同有效時段模式（0..24 小時/分鐘）。
     */
    fun configure(
        hourMin: Int = 0,
        hourMax: Int = 23,
        hourUnit: String = "時",
        minuteUnit: String = "分",
        showColon: Boolean = true,
        maxTotalMinutes: Int? = null,
    ) {
        this.hourUnit = hourUnit
        this.minuteUnit = minuteUnit
        this.showColon = showColon
        this.maxTotalMinutes = maxTotalMinutes
        hourWheel.setRange(hourMin, hourMax)
        invalidate()
    }

    fun setTypeface(tf: Typeface) {
        hourWheel.setTypeface(tf); minuteWheel.setTypeface(tf); colonPaint.typeface = tf
        invalidate()
    }

    fun setTime(hour: Int, minute: Int, animate: Boolean) {
        val limit = maxTotalMinutes
        val safeTotal = if (limit != null) (hour * 60 + minute).coerceIn(0, limit) else null
        val h = (safeTotal?.div(60) ?: hour).coerceIn(hourWheel.minValue, hourWheel.maxValue)
        val m = (safeTotal?.rem(60) ?: minute).coerceIn(minuteWheel.minValue, minuteWheel.maxValue)
        hourWheel.setValue(h, animate)
        minuteWheel.setValue(m, animate)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val ih = hourWheel.height / hourWheel.visibleItems.toFloat()
        if (ih <= 0f) return
        val cy = height / 2f
        val left = (hourWheel.left - 8 * d).coerceAtLeast(0f)
        val extraRight = if (minuteUnit.length > 1) 20 * d else 8 * d
        val right = (minuteWheel.right + extraRight).coerceAtMost(width.toFloat())
        band.set(left, cy - ih / 2f, right, cy + ih / 2f)
        val r = ih / 2f
        canvas.drawRoundRect(band, r, r, bandFill)
        band.inset(d / 2, d / 2)
        canvas.drawRoundRect(band, r, r, bandStroke)
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        val ih = hourWheel.height / hourWheel.visibleItems.toFloat()
        if (ih <= 0f) return
        val cy = height / 2f
        // 冒號（時鐘模式）
        if (showColon) {
            colonPaint.textSize = ih * 0.56f
            val fm = colonPaint.fontMetrics
            canvas.drawText(":", (hourWheel.right + minuteWheel.left) / 2f, cy - (fm.ascent + fm.descent) / 2f - ih * 0.04f, colonPaint)
        }
        // 單位標籤（單字「時/分」貼近輪盤右緣；雙字「小時/分鐘」微微向外延伸避開數字）
        val ufm = unitPaint.fontMetrics
        val uy = cy - (ufm.ascent + ufm.descent) / 2f
        val hourUnitX = if (hourUnit.length > 1) hourWheel.right - 10 * d else hourWheel.right - 18 * d
        val minUnitX = if (minuteUnit.length > 1) minuteWheel.right - 10 * d else minuteWheel.right - 18 * d
        canvas.drawText(hourUnit, hourUnitX, uy, unitPaint)
        canvas.drawText(minuteUnit, minUnitX, uy, unitPaint)
        // 上下淡出遮罩
        val fadeH = ih * 1.35f
        fadePaint.shader = LinearGradient(0f, 0f, 0f, fadeH, Palette.SURFACE, Palette.SURFACE and 0x00FFFFFF, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, width.toFloat(), fadeH, fadePaint)
        fadePaint.shader = LinearGradient(0f, height - fadeH, 0f, height.toFloat(), Palette.SURFACE and 0x00FFFFFF, Palette.SURFACE, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, height - fadeH, width.toFloat(), height.toFloat(), fadePaint)
    }
}
