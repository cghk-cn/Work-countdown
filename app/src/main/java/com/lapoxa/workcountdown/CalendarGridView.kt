package com.lapoxa.workcountdown

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs

/**
 * 6 行 x 7 列（星期一開頭）返工月曆格仔（自繪 Canvas）：
 * - 今日用墨色實心圓高亮
 * - 非本月日期淡色顯示
 * - 已指派日子顯示淡色圓角膠囊 + 範本顏色點 + 精簡人工金額（$748）
 * - 支援短按點選、以及長按不放直接拖動到彈出列表指派（drag-select）
 */
class CalendarGridView(context: Context) : View(context) {

    private val d = resources.displayMetrics.density
    private fun spPx(v: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)
    private val cellHeightPx = (56 * d).toInt()

    private var displayedMonth: YearMonth = YearMonth.now()
    private var today: LocalDate = LocalDate.now()
    private var cells: List<LocalDate> = CalendarCalculator.buildMonthGrid(displayedMonth)
    private var templatesById: Map<Long, ShiftTemplate> = emptyMap()
    private var assignments: Map<String, Long> = emptyMap()
    private var hourlyRateCents: Long = ShiftCalculator.HOURLY_RATE_CENTS

    private var pressedIndex: Int = -1
    private var activeIndex: Int = -1
    private var dragSelecting: Boolean = false
    private var longPressTriggered: Boolean = false
    private var downX = 0f
    private var downY = 0f
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val longPressTimeout = ViewConfiguration.getLongPressTimeout().toLong().coerceAtMost(420L)

    /** 短按某一日（本月日期）：開啟點按選擇列表 */
    var onDayTap: ((date: LocalDate, anchorScreenRect: RectF) -> Unit)? = null

    /** 長按觸發：開啟拖動選擇列表 */
    var onDayLongPressStart: ((date: LocalDate, anchorScreenRect: RectF) -> Unit)? = null

    /** 長按唔放拖動途中更新手指螢幕座標 */
    var onDayDragMove: ((rawX: Float, rawY: Float) -> Unit)? = null

    /** 長按放手：若指住某項即時確認，否則保留列表俾點按 */
    var onDayDragEnd: ((rawX: Float, rawY: Float) -> Unit)? = null

    /** 手勢被系統取消 */
    var onDayDragCancel: (() -> Unit)? = null

    private val dayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = spPx(13f)
    }
    private val todayCirclePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.INK
    }
    private val pillBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pillBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = d * 0.8f
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.LEFT
        textSize = spPx(9.5f)
    }
    private val activeStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = d * 1.5f
        color = Palette.INK
    }
    private val cellBgPressedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.BAND
    }

    private val rect = RectF()
    private val screenLoc = IntArray(2)

    private val longPressRunnable = Runnable {
        val idx = pressedIndex
        if (idx in cells.indices) {
            val date = cells[idx]
            if (YearMonth.from(date) == displayedMonth) {
                longPressTriggered = true
                dragSelecting = true
                activeIndex = idx
                parent?.requestDisallowInterceptTouchEvent(true)
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                invalidate()
                onDayLongPressStart?.invoke(date, cellScreenRect(idx))
            }
        }
    }

    fun setTypefaces(medium: Typeface, regular: Typeface) {
        dayPaint.typeface = medium
        badgeTextPaint.typeface = medium
        invalidate()
    }

    fun setData(
        month: YearMonth,
        todayDate: LocalDate,
        templates: List<ShiftTemplate>,
        dayAssignments: Map<String, Long>,
        rateCents: Long = ShiftCalculator.HOURLY_RATE_CENTS,
    ) {
        displayedMonth = month
        today = todayDate
        cells = CalendarCalculator.buildMonthGrid(month)
        templatesById = templates.associateBy { it.id }
        assignments = dayAssignments
        hourlyRateCents = rateCents
        invalidate()
    }

    fun clearActiveHighlight() {
        if (activeIndex != -1 || pressedIndex != -1) {
            activeIndex = -1
            pressedIndex = -1
            invalidate()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = cellHeightPx * 6
        setMeasuredDimension(w, resolveSize(h, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return
        val cellW = width / 7f
        val cellH = height / 6f

        for (i in cells.indices) {
            val col = i % 7
            val row = i / 7
            val left = col * cellW
            val top = row * cellH
            val cx = left + cellW / 2f

            val date = cells[i]
            val inMonth = YearMonth.from(date) == displayedMonth
            val isToday = inMonth && date == today

            // 按下 / 選中格仔底框
            if (i == activeIndex || (i == pressedIndex && inMonth)) {
                rect.set(left + 2 * d, top + 2 * d, left + cellW - 2 * d, top + cellH - 2 * d)
                canvas.drawRoundRect(rect, 11 * d, 11 * d, cellBgPressedPaint)
                if (i == activeIndex) {
                    canvas.drawRoundRect(rect, 11 * d, 11 * d, activeStrokePaint)
                }
            }

            // 日期數字（頂部置中）
            val dayCenterY = top + 16 * d
            if (isToday) {
                canvas.drawCircle(cx, dayCenterY, 11.5f * d, todayCirclePaint)
                dayPaint.color = Palette.SURFACE
            } else if (inMonth) {
                dayPaint.color = Palette.INK
            } else {
                dayPaint.color = (Palette.SOFT and 0x00FFFFFF) or 0x55000000
            }
            val dfm = dayPaint.fontMetrics
            canvas.drawText(
                date.dayOfMonth.toString(),
                cx,
                dayCenterY - (dfm.ascent + dfm.descent) / 2f,
                dayPaint,
            )

            // 本月已指派標記：淡底膠囊 + 顏色點 + 金額
            if (inMonth) {
                val tid = assignments[CalendarCalculator.dateKey(date)]
                val tpl = tid?.let { templatesById[it] }
                if (tpl != null) {
                    drawAssignmentBadge(canvas, left, top, cellW, cellH, tpl)
                }
            }
        }
    }

    private fun drawAssignmentBadge(
        canvas: Canvas,
        cellLeft: Float,
        cellTop: Float,
        cellW: Float,
        cellH: Float,
        tpl: ShiftTemplate,
    ) {
        val padX = 2.5f * d
        val pillTop = cellTop + 31 * d
        val pillBottom = (cellTop + cellH - 5 * d).coerceAtLeast(pillTop + 17 * d)
        val pillLeft = cellLeft + padX
        val pillRight = cellLeft + cellW - padX
        val pillW = pillRight - pillLeft
        if (pillW <= 8 * d) return

        val radius = 6.5f * d
        rect.set(pillLeft, pillTop, pillRight, pillBottom)
        pillBgPaint.color = Palette.templateTint(tpl.colorIndex)
        canvas.drawRoundRect(rect, radius, radius, pillBgPaint)
        pillBorderPaint.color = Palette.templateBorder(tpl.colorIndex)
        canvas.drawRoundRect(rect, radius, radius, pillBorderPaint)

        val amount = CalendarCalculator.formatCompactMoney(tpl.dailyEarnedCents(hourlyRateCents))
        val dotR = 2.4f * d
        val gap = 2.5f * d
        val innerAvail = (pillW - 5 * d).coerceAtLeast(6 * d)

        // 自適應縮小字級避免細螢幕裁切
        var textSz = spPx(9.5f)
        badgeTextPaint.textSize = textSz
        var tw = badgeTextPaint.measureText(amount)
        val needWithDot = dotR * 2f + gap + tw
        if (needWithDot > innerAvail) {
            val ratio = (innerAvail - dotR * 2f - gap).coerceAtLeast(4 * d) / tw.coerceAtLeast(1f)
            textSz = (textSz * ratio).coerceAtLeast(spPx(7.2f))
            badgeTextPaint.textSize = textSz
            tw = badgeTextPaint.measureText(amount)
        }

        val totalContentW = dotR * 2f + gap + tw
        val startX = pillLeft + (pillW - totalContentW) / 2f
        val cy = (pillTop + pillBottom) / 2f

        dotPaint.color = Palette.templateColor(tpl.colorIndex)
        canvas.drawCircle(startX + dotR, cy, dotR, dotPaint)

        badgeTextPaint.color = Palette.INK_2
        val bfm = badgeTextPaint.fontMetrics
        canvas.drawText(amount, startX + dotR * 2f + gap, cy - (bfm.ascent + bfm.descent) / 2f, badgeTextPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val idx = indexAt(event.x, event.y)
                if (idx !in cells.indices || YearMonth.from(cells[idx]) != displayedMonth) {
                    return false
                }
                downX = event.x
                downY = event.y
                pressedIndex = idx
                dragSelecting = false
                longPressTriggered = false
                invalidate()
                removeCallbacks(longPressRunnable)
                postDelayed(longPressRunnable, longPressTimeout)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (dragSelecting) {
                    onDayDragMove?.invoke(event.rawX, event.rawY)
                    return true
                }
                if (abs(event.x - downX) > touchSlop || abs(event.y - downY) > touchSlop) {
                    // 移動超門檻 → 取消長按，交返 ScrollView 捲動
                    removeCallbacks(longPressRunnable)
                    if (pressedIndex != -1) {
                        pressedIndex = -1
                        invalidate()
                    }
                    return false
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPressRunnable)
                if (dragSelecting) {
                    dragSelecting = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                    pressedIndex = -1
                    invalidate()
                    onDayDragEnd?.invoke(event.rawX, event.rawY)
                } else if (!longPressTriggered && pressedIndex in cells.indices) {
                    val idx = pressedIndex
                    pressedIndex = -1
                    val date = cells[idx]
                    if (YearMonth.from(date) == displayedMonth) {
                        activeIndex = idx
                        invalidate()
                        performClick()
                        onDayTap?.invoke(date, cellScreenRect(idx))
                    }
                } else {
                    pressedIndex = -1
                    invalidate()
                }
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPressRunnable)
                if (dragSelecting) {
                    dragSelecting = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                    activeIndex = -1
                    pressedIndex = -1
                    invalidate()
                    onDayDragCancel?.invoke()
                } else {
                    pressedIndex = -1
                    invalidate()
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean = super.performClick()

    override fun onDetachedFromWindow() {
        removeCallbacks(longPressRunnable)
        super.onDetachedFromWindow()
    }

    private fun indexAt(x: Float, y: Float): Int {
        if (width <= 0 || height <= 0) return -1
        if (x < 0f || x >= width || y < 0f || y >= height) return -1
        val col = ((x / width) * 7f).toInt().coerceIn(0, 6)
        val row = ((y / height) * 6f).toInt().coerceIn(0, 5)
        return row * 7 + col
    }

    private fun cellScreenRect(index: Int): RectF {
        getLocationOnScreen(screenLoc)
        val cellW = width / 7f
        val cellH = height / 6f
        val col = index % 7
        val row = index / 7
        val l = screenLoc[0] + col * cellW
        val t = screenLoc[1] + row * cellH
        return RectF(l, t, l + cellW, t + cellH)
    }
}
