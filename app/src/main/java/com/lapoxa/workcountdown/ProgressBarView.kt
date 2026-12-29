package com.lapoxa.workcountdown

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import android.view.animation.DecelerateInterpolator

/** 大進度條：淺灰軌道 + 墨色→深灰漸變填充 + 頂部一絲玻璃高光 */
class ProgressBarView(context: Context) : View(context) {

    private val d = resources.displayMetrics.density
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.TRACK }
    private val trackStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = d; color = Palette.LINE
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glossPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val clip = Path()

    private var shown = 0f
    private var animator: ValueAnimator? = null

    /** 0..1；大跳動（例如改時間）會有動畫，逐秒細變化直接畫 */
    fun setProgress(p: Float) {
        val target = p.coerceIn(0f, 1f)
        if (kotlin.math.abs(target - shown) > 0.02f && isAttachedToWindow) {
            animator?.cancel()
            animator = ValueAnimator.ofFloat(shown, target).apply {
                duration = 520
                interpolator = DecelerateInterpolator(2f)
                addUpdateListener { shown = it.animatedValue as Float; invalidate() }
                start()
            }
        } else if (animator?.isRunning != true) {
            shown = target; invalidate()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(
            resolveSize((240 * d).toInt(), widthMeasureSpec),
            resolveSize((18 * d).toInt(), heightMeasureSpec),
        )
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat(); val r = h / 2f
        rect.set(0f, 0f, w, h)
        canvas.drawRoundRect(rect, r, r, trackPaint)
        rect.set(d / 2, d / 2, w - d / 2, h - d / 2)
        canvas.drawRoundRect(rect, r, r, trackStroke)
        rect.set(0f, 0f, w, h)

        if (shown > 0f) {
            clip.reset(); clip.addRoundRect(rect, r, r, Path.Direction.CW)
            canvas.save()
            canvas.clipPath(clip)
            val fw = (w * shown).coerceAtLeast(h)
            fillPaint.shader = LinearGradient(0f, 0f, fw, 0f, Palette.INK_2, Palette.INK, Shader.TileMode.CLAMP)
            rect.set(0f, 0f, fw, h)
            canvas.drawRoundRect(rect, r, r, fillPaint)
            // 玻璃高光：上半部白色淡漸層
            glossPaint.shader = LinearGradient(0f, 0f, 0f, h * 0.55f, 0x38FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP)
            rect.set(r * 0.5f, d, fw - r * 0.5f, h * 0.55f)
            canvas.drawRoundRect(rect, r / 2, r / 2, glossPaint)
            canvas.restore()
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel(); super.onDetachedFromWindow()
    }
}
