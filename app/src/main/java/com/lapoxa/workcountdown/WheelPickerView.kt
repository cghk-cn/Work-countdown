package com.lapoxa.workcountdown

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 自製輪盤（滾筒）選擇器：循環滾動、fling 慣性、放手吸附到整數、
 * 上下數字按圓柱投影縮放 + 漸淡。中央高亮帶由外層 [TimeWheelView] 畫。
 */
class WheelPickerView(context: Context) : View(context) {

    var minValue = 0
        private set
    var maxValue = 59
        private set
    private val count get() = maxValue - minValue + 1

    /** 連續位置（以 item 為單位）；value = round(position) mod count */
    private var position = 0f

    /** 放手後停定先 call（避免滾動途中狂寫設定） */
    var onValueSettled: ((Int) -> Unit)? = null

    var visibleItems = 5
    var label: String? = null

    private val density = resources.displayMetrics.density
    private val itemHeight get() = height.toFloat() / visibleItems

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        color = Palette.INK
    }

    private var velocityTracker: VelocityTracker? = null
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val minFling = ViewConfiguration.get(context).scaledMinimumFlingVelocity
    private val maxFling = ViewConfiguration.get(context).scaledMaximumFlingVelocity
    private var downY = 0f
    private var lastY = 0f
    private var dragging = false
    private var animator: ValueAnimator? = null
    private var lastTickValue = Int.MIN_VALUE

    fun setRange(min: Int, max: Int) {
        if (minValue == min && maxValue == max) return
        val cur = value
        animator?.cancel()
        minValue = min
        maxValue = max
        val clamped = cur.coerceIn(minValue, maxValue)
        position = (clamped - minValue).toFloat()
        lastTickValue = clamped
        invalidate()
    }

    fun setTypeface(tf: Typeface) {
        textPaint.typeface = tf; invalidate()
    }

    val value: Int get() = minValue + Math.floorMod(position.roundToInt(), count)

    /** 程式設定值；animate=true 會行最短路徑滾過去（唔觸發 onValueSettled） */
    fun setValue(v: Int, animate: Boolean = false) {
        val idx = (v.coerceIn(minValue, maxValue) - minValue)
        if (!animate || width == 0) {
            animator?.cancel()
            position = idx.toFloat()
            lastTickValue = value
            invalidate()
            return
        }
        val cur = position.roundToInt()
        var delta = Math.floorMod(idx - cur, count)
        if (delta > count / 2) delta -= count
        animateTo((cur + delta).toFloat(), notify = false)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = resolveSize((76 * density).toInt(), widthMeasureSpec)
        val h = resolveSize((180 * density).toInt(), heightMeasureSpec)
        setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        val ih = itemHeight
        if (ih <= 0f) return
        val cx = width / 2f
        val cy = height / 2f
        // 圓柱半徑：令可見範圍大約覆蓋 ±80°
        val radius = height / 2f / sin(Math.toRadians(80.0)).toFloat()
        val baseSize = ih * 0.56f
        val base = floor(position).toInt()
        val half = visibleItems / 2 + 2
        for (i in -half..half) {
            val idx = base + i
            val offsetItems = idx - position          // 相對中央幾多格
            val arc = offsetItems * ih                 // 沿圓柱表面嘅弧長
            val theta = arc / radius
            if (abs(theta) >= Math.PI / 2) continue
            val c = cos(theta)
            val y = cy + radius * sin(theta)
            val closeness = (1f - abs(offsetItems).coerceAtMost(1f))   // 1 = 正中
            val v = minValue + Math.floorMod(idx, count)

            textPaint.textSize = baseSize * (0.80f + 0.20f * c)
            textPaint.color = blend(Palette.SOFT, Palette.INK, closeness)
            textPaint.alpha = (255 * (0.22f + 0.78f * c * c)).toInt().coerceIn(0, 255)

            canvas.save()
            canvas.translate(cx, y)
            canvas.scale(1f, c)   // 圓柱壓扁感
            val fm = textPaint.fontMetrics
            canvas.drawText(String.format(Locale.US, "%02d", v), 0f, -(fm.ascent + fm.descent) / 2f, textPaint)
            canvas.restore()
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        if (velocityTracker == null) velocityTracker = VelocityTracker.obtain()
        velocityTracker?.addMovement(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                animator?.cancel()
                parent?.requestDisallowInterceptTouchEvent(true)
                downY = event.y; lastY = event.y; dragging = false
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging && abs(event.y - downY) > touchSlop) dragging = true
                if (dragging) {
                    position -= (event.y - lastY) / itemHeight
                    lastY = event.y
                    tickIfChanged()
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                if (dragging) {
                    val vt = velocityTracker!!
                    vt.computeCurrentVelocity(1000, maxFling.toFloat())
                    val vy = vt.yVelocity
                    val target = if (abs(vy) > minFling) {
                        // 慣性距離 ~ v * k，再吸附到整數
                        val travel = -vy / itemHeight * 0.32f
                        (position + travel).roundToInt().toFloat()
                    } else position.roundToInt().toFloat()
                    animateTo(target, notify = true)
                } else {
                    // 點上/下面嘅數字 → 行去嗰格
                    val steps = ((event.y - height / 2f) / itemHeight).roundToInt()
                    animateTo((position.roundToInt() + steps).toFloat(), notify = true)
                    if (steps != 0) performClick()
                }
                recycleTracker()
            }
            MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                animateTo(position.roundToInt().toFloat(), notify = true)
                recycleTracker()
            }
        }
        return true
    }

    override fun performClick(): Boolean = super.performClick()

    private fun recycleTracker() {
        velocityTracker?.recycle(); velocityTracker = null
    }

    private fun animateTo(target: Float, notify: Boolean) {
        animator?.cancel()
        val start = position
        val dist = abs(target - start)
        if (dist < 0.001f) {
            position = target; invalidate()
            if (notify) onValueSettled?.invoke(value)
            return
        }
        val duration = (160 + 70 * kotlin.math.sqrt(dist.toDouble()) * 3).toLong().coerceIn(180, 1100)
        animator = ValueAnimator.ofFloat(start, target).apply {
            this.duration = duration
            interpolator = DecelerateInterpolator(1.8f)
            addUpdateListener {
                position = it.animatedValue as Float
                tickIfChanged()
                invalidate()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: android.animation.Animator) { cancelled = true }
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (cancelled) return
                    // 正規化，避免 position 無限增大
                    position = Math.floorMod(target.roundToInt(), count).toFloat()
                    invalidate()
                    if (notify) onValueSettled?.invoke(value)
                }
            })
            start()
        }
    }

    private fun tickIfChanged() {
        val v = value
        if (v != lastTickValue) {
            if (lastTickValue != Int.MIN_VALUE) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            lastTickValue = v
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        super.onDetachedFromWindow()
    }

    private fun blend(from: Int, to: Int, t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        fun ch(shift: Int) = (((from shr shift) and 0xFF) + (((to shr shift) and 0xFF) - ((from shr shift) and 0xFF)) * k).toInt()
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }
}
