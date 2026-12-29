package com.lapoxa.workcountdown

import android.content.Context
import android.graphics.Color
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 月曆日期指派彈出覆蓋層（擺喺根 FrameLayout 最上層）：
 * - 長按月曆日期時彈出，手指唔放拖過邊項就高亮邊項，放手即刻確認指派
 * - 若長按彈出後無拖到任何項目就放手，列表會留低俾用戶直接點按選擇（後備操作）
 * - 短按月曆日期同樣可以彈出呢個列表俾用戶點按選擇或清除
 * - 若未有任何返工時段範本，顯示「先新增返工時段」提示連快捷新增掣
 */
class ShiftAssignOverlay(
    context: Context,
    private val displayFont: Typeface,
    private val medium: Typeface,
    private val regular: Typeface,
) : FrameLayout(context) {

    private data class MenuEntry(
        val rowView: View,
        val templateId: Long?, // null = 清除指派
        val isClear: Boolean,
        val isEmptyAction: Boolean = false,
    )

    private val d = resources.displayMetrics.density
    private val entries = mutableListOf<MenuEntry>()
    private var hoveredIndex: Int = -1
    private var currentDate: LocalDate? = null
    private var dragMode: Boolean = false
    private var cardView: LinearLayout? = null
    private val locBuf = IntArray(2)
    private val overlayLoc = IntArray(2)

    var onAssignTemplate: ((date: LocalDate, templateId: Long) -> Unit)? = null
    var onClearAssignment: ((date: LocalDate) -> Unit)? = null
    var onRequestCreateTemplate: (() -> Unit)? = null
    var onDismissed: (() -> Unit)? = null

    init {
        visibility = View.GONE
        setBackgroundColor(0x3808090C)
        isClickable = true
        isFocusable = true
        setOnClickListener { dismiss() }
    }

    val isShowing: Boolean get() = visibility == View.VISIBLE

    fun show(
        date: LocalDate,
        anchorScreenRect: RectF,
        templates: List<ShiftTemplate>,
        currentAssignedId: Long?,
        fromLongPress: Boolean,
        hourlyRateCents: Long = ShiftCalculator.HOURLY_RATE_CENTS,
    ) {
        currentDate = date
        dragMode = fromLongPress
        hoveredIndex = -1
        entries.clear()
        removeAllViews()

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(12))
            background = rounded(Palette.SURFACE, Palette.LINE, 22f)
            isClickable = true // 阻止點穿去背景 dismiss
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                elevation = dpf(16f)
                outlineAmbientShadowColor = 0x28081020
                outlineSpotShadowColor = 0x36081020
            } else {
                elevation = dpf(8f)
            }
        }
        cardView = card

        // 標題列：日期 + 提示
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(0), dp(4), dp(8))
        }
        header.addView(
            label(date.format(HEADER_FMT), 14f, Palette.INK, medium),
            LinearLayout.LayoutParams(0, -2, 1f),
        )
        val hintText = if (fromLongPress) "拖動揀選" else "揀選時段"
        header.addView(label(hintText, 11f, Palette.SOFT, regular))
        card.addView(header, lpFull())

        card.addView(
            View(context).apply { setBackgroundColor(Palette.LINE) },
            LinearLayout.LayoutParams(-1, dp(1)).apply { bottomMargin = dp(8) },
        )

        if (templates.isEmpty()) {
            // 無範本提示
            card.addView(
                label("先新增返工時段", 14f, Palette.INK, medium).apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(8), dp(10), dp(8), dp(4))
                },
                lpFull(),
            )
            card.addView(
                label("去下方「返工時段」建立班次後，就可以指派到月曆。", 12f, Palette.MUTED).apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(8), dp(0), dp(8), dp(12))
                    setLineSpacing(0f, 1.3f)
                },
                lpFull(),
            )
            val addBtn = label("＋ 新增時段", 13f, Palette.SURFACE, medium).apply {
                gravity = Gravity.CENTER
                setPadding(dp(16), dp(10), dp(16), dp(10))
                background = rounded(Palette.INK, Palette.INK, 14f)
                isClickable = true
                setOnClickListener {
                    dismiss()
                    onRequestCreateTemplate?.invoke()
                }
            }
            card.addView(addBtn, lpFull())
            entries.add(MenuEntry(addBtn, null, isClear = false, isEmptyAction = true))
        } else {
            val listWrap = MaxHeightScrollView(context, dp(260)).apply {
                isVerticalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            }
            val listCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

            for (tpl in templates) {
                val isSelected = tpl.id == currentAssignedId
                val row = buildTemplateRow(tpl, isSelected, hourlyRateCents)
                row.setOnClickListener {
                    val targetDate = currentDate
                    dismiss()
                    if (targetDate != null) onAssignTemplate?.invoke(targetDate, tpl.id)
                }
                listCol.addView(row, lpFull(bottom = 6))
                entries.add(MenuEntry(row, tpl.id, isClear = false))
            }

            // 「清除」選項（放最底，明確區分）
            val clearRow = buildClearRow(hasAssigned = currentAssignedId != null)
            clearRow.setOnClickListener {
                val targetDate = currentDate
                dismiss()
                if (targetDate != null) onClearAssignment?.invoke(targetDate)
            }
            listCol.addView(clearRow, lpFull(top = 2))
            entries.add(MenuEntry(clearRow, null, isClear = true))

            listWrap.addView(listCol, ViewGroup.LayoutParams(-1, -2))
            card.addView(listWrap, lpFull())
        }

        val cardWidth = ((width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels) - dp(40))
            .coerceIn(dp(230), dp(310))
        val lp = LayoutParams(cardWidth, ViewGroup.LayoutParams.WRAP_CONTENT)
        addView(card, lp)

        visibility = View.VISIBLE
        bringToFront()

        // 量度並錨定喺目標格仔上方或下方，確保完全喺畫面內
        positionCard(card, cardWidth, anchorScreenRect)
    }

    private fun positionCard(card: View, cardWidth: Int, anchorScreenRect: RectF) {
        val availW = if (width > 0) width else resources.displayMetrics.widthPixels
        val availH = if (height > 0) height else resources.displayMetrics.heightPixels

        card.measure(
            MeasureSpec.makeMeasureSpec(cardWidth, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(availH - dp(48), MeasureSpec.AT_MOST),
        )
        val cardH = card.measuredHeight

        getLocationOnScreen(overlayLoc)
        val anchorCenterX = anchorScreenRect.centerX() - overlayLoc[0]
        val anchorTop = anchorScreenRect.top - overlayLoc[1]
        val anchorBottom = anchorScreenRect.bottom - overlayLoc[1]

        val marginH = dp(16)
        val left = (anchorCenterX - cardWidth / 2f).toInt()
            .coerceIn(marginH, (availW - cardWidth - marginH).coerceAtLeast(marginH))

        val gap = dp(10)
        val safeTop = dp(44)
        val safeBottom = availH - dp(24)

        val spaceBelow = safeBottom - (anchorBottom + gap)
        val spaceAbove = (anchorTop - gap) - safeTop

        val top = when {
            spaceBelow >= cardH -> (anchorBottom + gap).toInt()
            spaceAbove >= cardH -> (anchorTop - gap - cardH).toInt()
            spaceBelow >= spaceAbove -> (safeBottom - cardH).coerceAtLeast(safeTop)
            else -> safeTop
        }

        val lp = card.layoutParams as LayoutParams
        lp.leftMargin = left
        lp.topMargin = top
        card.layoutParams = lp
    }

    /** 長按唔放拖動途中更新高亮項 */
    fun updateDrag(rawX: Float, rawY: Float) {
        if (!isShowing || !dragMode) return
        val hit = hitTest(rawX, rawY)
        if (hit != hoveredIndex) {
            hoveredIndex = hit
            refreshHoverHighlights()
            if (hit >= 0) {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
        }
    }

    /**
     * 長按放手：
     * - 若手指落喺其中一個項目上 → 即時確認並關閉
     * - 若手指未落喺任何項目上 → 保留彈出列表轉為點按選擇模式（後備方案）
     */
    fun finishDrag(rawX: Float, rawY: Float) {
        if (!isShowing) return
        val hit = hitTest(rawX, rawY)
        val date = currentDate
        if (hit in entries.indices && date != null) {
            val entry = entries[hit]
            dismiss()
            when {
                entry.isEmptyAction -> onRequestCreateTemplate?.invoke()
                entry.isClear -> onClearAssignment?.invoke(date)
                entry.templateId != null -> onAssignTemplate?.invoke(date, entry.templateId)
            }
        } else {
            // 轉成點按後備模式：列表留低，清除 hover 高亮
            dragMode = false
            hoveredIndex = -1
            refreshHoverHighlights()
        }
    }

    fun dismiss() {
        if (visibility != View.GONE) {
            visibility = View.GONE
            removeAllViews()
            entries.clear()
            hoveredIndex = -1
            currentDate = null
            dragMode = false
            onDismissed?.invoke()
        }
    }

    private fun hitTest(rawX: Float, rawY: Float): Int {
        for (i in entries.indices) {
            val v = entries[i].rowView
            if (!v.isShown) continue
            v.getLocationOnScreen(locBuf)
            val l = locBuf[0].toFloat()
            val t = locBuf[1].toFloat()
            val r = l + v.width
            val b = t + v.height
            if (rawX >= l && rawX <= r && rawY >= t && rawY <= b) {
                return i
            }
        }
        return -1
    }

    private fun refreshHoverHighlights() {
        for (i in entries.indices) {
            val entry = entries[i]
            if (entry.isEmptyAction) continue
            val hovered = i == hoveredIndex
            val row = entry.rowView as? LinearLayout ?: continue
            if (hovered) {
                row.background = rounded(Palette.INK, Palette.INK, 14f)
                tintRowTexts(row, inverted = true, isClear = entry.isClear)
            } else {
                val bgFill = if (entry.isClear) Palette.SURFACE else Palette.BG
                row.background = rounded(bgFill, Palette.LINE, 14f)
                tintRowTexts(row, inverted = false, isClear = entry.isClear)
            }
        }
    }

    private fun tintRowTexts(row: LinearLayout, inverted: Boolean, isClear: Boolean) {
        for (c in 0 until row.childCount) {
            val child = row.getChildAt(c)
            if (child is TextView) {
                val tag = child.tag as? String
                child.setTextColor(
                    when {
                        inverted -> Palette.SURFACE
                        isClear -> Palette.DANGER
                        tag == "sub" -> Palette.MUTED
                        else -> Palette.INK
                    }
                )
            } else if (child is LinearLayout) {
                tintRowTexts(child, inverted, isClear)
            }
        }
    }

    private fun buildTemplateRow(tpl: ShiftTemplate, isSelected: Boolean, hourlyRateCents: Long): LinearLayout {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = rounded(Palette.BG, if (isSelected) Palette.INK else Palette.LINE, 14f)
            isClickable = true
            isFocusable = true
        }
        val dot = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Palette.templateColor(tpl.colorIndex))
            }
        }
        row.addView(dot, LinearLayout.LayoutParams(dp(9), dp(9)).apply { rightMargin = dp(10) })

        val mid = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val titleText = if (isSelected) "${tpl.title} · 目前" else tpl.title
        mid.addView(label(titleText, 14f, Palette.INK, medium).apply {
            setSingleLine(true)
            ellipsize = android.text.TextUtils.TruncateAt.END
        }, lpFull())
        mid.addView(label(
            "${tpl.rangeText} · 有效 ${CalendarCalculator.formatDuration(tpl.effectiveMinutes)}",
            11f,
            Palette.MUTED,
            regular,
        ).apply {
            tag = "sub"
            setSingleLine(true)
            ellipsize = android.text.TextUtils.TruncateAt.END
        }, lpFull(top = 2))
        row.addView(mid, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(8) })

        row.addView(label(tpl.dailyEarnedText(hourlyRateCents), 14f, Palette.INK, displayFont).apply {
            setSingleLine(true)
        })
        return row
    }

    private fun buildClearRow(hasAssigned: Boolean): LinearLayout {
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = rounded(Palette.SURFACE, Palette.LINE, 14f)
            isClickable = true
            isFocusable = true
            addView(
                label(
                    if (hasAssigned) "清除當日指派" else "清除（當日未指派）",
                    13f,
                    if (hasAssigned) Palette.DANGER else Palette.SOFT,
                    medium,
                ).apply { setSingleLine(true) }
            )
        }
    }

    private fun label(s: String, sp: Float, color: Int, tf: Typeface = regular) = TextView(context).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        setTextColor(color)
        typeface = tf
        includeFontPadding = false
    }

    private fun rounded(fill: Int, stroke: Int, radiusDp: Float) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dpf(radiusDp)
        setStroke(dp(1), stroke)
    }

    private fun lpFull(top: Int = 0, bottom: Int = 0) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
    ).apply {
        topMargin = dp(top)
        bottomMargin = dp(bottom)
    }

    private fun dp(v: Int) = (v * d + 0.5f).toInt()
    private fun dpf(v: Float) = v * d

    private class MaxHeightScrollView(
        context: Context,
        private val maxHeightPx: Int,
    ) : ScrollView(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val mode = MeasureSpec.getMode(heightMeasureSpec)
            val limit = if (mode == MeasureSpec.UNSPECIFIED) {
                maxHeightPx
            } else {
                minOf(maxHeightPx, MeasureSpec.getSize(heightMeasureSpec))
            }
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST))
        }
    }

    companion object {
        private val HEADER_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("M月d日 EEEE", Locale.TRADITIONAL_CHINESE)
    }
}
