package com.lapoxa.workcountdown

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.InputFilter
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * 新增／編輯返工時段範本窗口（lapoxa 圓角 Dialog 風格，跟 UpdateDialogController 一致）：
 * - 標題輸入（空值儲存時自動當「返工」）
 * - 顏色點選擇（自動輪派預設色，亦可手動更換）
 * - 開工 / 收工 / 有效 三分段 + 共用 TimeWheelView
 *   - 有效時段預設等於時段長度；未手動改過有效時段前，改開工/收工會自動同步有效時段
 *   - 一旦手動調整過有效時段（flag），再改開工/收工唔會覆寫有效時段
 * - 即時計算顯示：時段長度、有效時數、當日人工
 * - 編輯模式附設「刪除」掣及確認提示（會一併清除所有已指派嘅日子）
 */
class ShiftTemplateDialog(
    private val activity: Activity,
    private val displayFont: Typeface,
    private val medium: Typeface,
    private val regular: Typeface,
) {
    private enum class Mode { START, END, EFFECTIVE }

    private var activeDialog: Dialog? = null
    private var confirmDialog: Dialog? = null

    fun show(
        existing: ShiftTemplate?,
        defaultStart: Int,
        defaultEnd: Int,
        defaultColorIndex: Int,
        assignedDayCount: Int,
        hourlyRateCents: Long = ShiftCalculator.HOURLY_RATE_CENTS,
        onSave: (title: String, startMinute: Int, endMinute: Int, effectiveMinutes: Int, colorIndex: Int) -> Unit,
        onDelete: ((templateId: Long) -> Unit)? = null,
    ) {
        dismiss()

        var startMin = existing?.startMinute ?: defaultStart
        var endMin = existing?.endMinute ?: defaultEnd
        val initDur = ShiftCalculator.durationMinutes(startMin, endMin)
        var effMin = existing?.effectiveMinutes ?: initDur
        var manualEffective = existing != null && existing.effectiveMinutes != initDur
        var colorIdx = existing?.colorIndex ?: defaultColorIndex
        var mode = Mode.START

        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setCanceledOnTouchOutside(true)

        val rootScroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        }

        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(18))
            background = rounded(Palette.SURFACE, Palette.LINE, 28f)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                elevation = dpf(14f)
                outlineAmbientShadowColor = 0x24081020
                outlineSpotShadowColor = 0x2E081020
            }
        }

        // 標題列
        card.addView(
            label(if (existing == null) "新增返工時段" else "編輯返工時段", 18f, Palette.INK, medium),
            lpFull(),
        )

        // 標題輸入框
        card.addView(label("名稱", 12f, Palette.MUTED, medium), lpFull(top = 14))
        val titleInput = EditText(activity).apply {
            setText(existing?.title ?: "")
            hint = CalendarCalculator.DEFAULT_TEMPLATE_TITLE
            setHintTextColor(Palette.SOFT)
            setTextColor(Palette.INK)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = regular
            setSingleLine(true)
            filters = arrayOf(InputFilter.LengthFilter(24))
            setPadding(dp(14), dp(11), dp(14), dp(11))
            background = rounded(Palette.BG, Palette.LINE, 14f)
        }
        card.addView(titleInput, lpFull(top = 6))

        // 顏色點選擇列
        card.addView(label("標記顏色", 12f, Palette.MUTED, medium), lpFull(top = 12))
        val colorRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val colorViews = mutableListOf<View>()
        fun refreshColorSelection() {
            val active = Math.floorMod(colorIdx, Palette.TEMPLATE_COLORS.size)
            colorViews.forEachIndexed { idx, v ->
                val fill = Palette.templateColor(idx)
                v.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(fill)
                    if (idx == active) {
                        setStroke(dp(3), Palette.INK)
                    } else {
                        setStroke(dp(1), Palette.LINE)
                    }
                }
                v.scaleX = if (idx == active) 1.15f else 1f
                v.scaleY = if (idx == active) 1.15f else 1f
            }
        }
        for (i in Palette.TEMPLATE_COLORS.indices) {
            val dot = View(activity).apply {
                isClickable = true
                isFocusable = true
                contentDescription = "顏色 ${i + 1}"
                setOnClickListener {
                    colorIdx = i
                    refreshColorSelection()
                }
            }
            colorViews.add(dot)
            colorRow.addView(
                dot,
                LinearLayout.LayoutParams(dp(24), dp(24)).apply {
                    if (i > 0) leftMargin = dp(10)
                },
            )
        }
        refreshColorSelection()
        card.addView(colorRow, lpFull(top = 8))

        // 三分段切換（開工 / 收工 / 有效）
        val seg = LinearLayout(activity).apply {
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = rounded(Palette.BAND, Palette.LINE, 18f)
        }
        val tabStart = segTab("開工")
        val tabEnd = segTab("收工")
        val tabEff = segTab("有效")
        val tabStartVal = tabStart.getChildAt(1) as TextView
        val tabEndLbl = tabEnd.getChildAt(0) as TextView
        val tabEndVal = tabEnd.getChildAt(1) as TextView
        val tabEffVal = tabEff.getChildAt(1) as TextView

        seg.addView(tabStart, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(2) })
        seg.addView(tabEnd, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(2); rightMargin = dp(2) })
        seg.addView(tabEff, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(2) })
        card.addView(seg, lpFull(top = 14))

        // 輪盤
        val wheel = TimeWheelView(activity).apply {
            setTypeface(displayFont)
        }
        card.addView(wheel, lpFull(top = 6))

        // 即時計算摘要條
        val summaryCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(11), dp(14), dp(11))
            background = rounded(Palette.BG, Palette.LINE, 16f)
        }
        val summaryRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val summaryLeft = label("", 12f, Palette.MUTED, regular).apply {
            setLineSpacing(0f, 1.25f)
        }
        val summaryWage = label("", 20f, Palette.INK, displayFont).apply {
            setSingleLine(true)
        }
        summaryRow.addView(summaryLeft, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(8) })
        summaryRow.addView(summaryWage)
        summaryCard.addView(summaryRow, lpFull())

        val extraNote = label("", 11f, Palette.SOFT, regular).apply {
            visibility = View.GONE
            setLineSpacing(0f, 1.2f)
        }
        summaryCard.addView(extraNote, lpFull(top = 4))
        card.addView(summaryCard, lpFull(top = 6))

        fun refreshTexts() {
            val overnight = ShiftCalculator.isOvernight(startMin, endMin)
            val dur = ShiftCalculator.durationMinutes(startMin, endMin)
            val wage = CalendarCalculator.dailyEarnedCents(effMin, hourlyRateCents)

            tabStartVal.text = ShiftCalculator.formatMinute(startMin)
            tabEndLbl.text = if (overnight) "收工·翌日" else "收工"
            tabEndVal.text = ShiftCalculator.formatMinute(endMin)
            tabEffVal.text = CalendarCalculator.formatDurationClock(effMin)

            summaryLeft.text = "時段 ${CalendarCalculator.formatDuration(dur)} · 有效 ${CalendarCalculator.formatDuration(effMin)}"
            summaryWage.text = ShiftCalculator.formatMoney(wage)

            if (effMin > dur) {
                extraNote.visibility = View.VISIBLE
                extraNote.text = "有效時數大過時段長度，當日人工會按有效時數計。"
            } else if (!manualEffective) {
                extraNote.visibility = View.VISIBLE
                extraNote.text = "有效時段自動跟隨班次長度；揀「有效」分頁可手動微調（例如扣食飯）。"
            } else {
                extraNote.visibility = View.GONE
            }
        }

        fun applyMode(newMode: Mode, animateWheel: Boolean) {
            mode = newMode
            val selBg = rounded(Palette.SURFACE, Palette.LINE, 14f)
            listOf(
                tabStart to (mode == Mode.START),
                tabEnd to (mode == Mode.END),
                tabEff to (mode == Mode.EFFECTIVE),
            ).forEach { (v, on) ->
                v.background = if (on) selBg else null
                v.elevation = if (on) dp(2).toFloat() else 0f
                (v.getChildAt(0) as TextView).setTextColor(if (on) Palette.INK else Palette.SOFT)
                (v.getChildAt(1) as TextView).setTextColor(if (on) Palette.INK else Palette.SOFT)
            }
            when (mode) {
                Mode.START -> {
                    wheel.configure(0, 23, "時", "分", showColon = true, maxTotalMinutes = null)
                    wheel.setTime(startMin / 60, startMin % 60, animateWheel)
                }
                Mode.END -> {
                    wheel.configure(0, 23, "時", "分", showColon = true, maxTotalMinutes = null)
                    wheel.setTime(endMin / 60, endMin % 60, animateWheel)
                }
                Mode.EFFECTIVE -> {
                    wheel.configure(0, 24, "小時", "分鐘", showColon = false, maxTotalMinutes = CalendarCalculator.MAX_EFFECTIVE_MINUTES)
                    wheel.setTime(effMin / 60, effMin % 60, animateWheel)
                }
            }
            refreshTexts()
        }

        tabStart.setOnClickListener { applyMode(Mode.START, animateWheel = true) }
        tabEnd.setOnClickListener { applyMode(Mode.END, animateWheel = true) }
        tabEff.setOnClickListener { applyMode(Mode.EFFECTIVE, animateWheel = true) }

        wheel.onTimeSettled = { h, m ->
            when (mode) {
                Mode.START -> {
                    startMin = ShiftCalculator.minuteOf(h, m)
                    if (!manualEffective) {
                        effMin = ShiftCalculator.durationMinutes(startMin, endMin)
                    }
                }
                Mode.END -> {
                    endMin = ShiftCalculator.minuteOf(h, m)
                    if (!manualEffective) {
                        effMin = ShiftCalculator.durationMinutes(startMin, endMin)
                    }
                }
                Mode.EFFECTIVE -> {
                    effMin = CalendarCalculator.clampEffectiveMinutes(h * 60 + m)
                    manualEffective = true
                }
            }
            refreshTexts()
        }

        // 主按鈕列：取消 / 儲存
        val btnRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        btnRow.addView(
            actionButton("取消", primary = false) { dialog.dismiss() },
            LinearLayout.LayoutParams(0, dp(46), 1f).apply { rightMargin = dp(8) },
        )
        btnRow.addView(
            actionButton("儲存", primary = true) {
                val finalTitle = CalendarCalculator.normalizeTitle(titleInput.text?.toString())
                dialog.dismiss()
                onSave(finalTitle, startMin, endMin, effMin, colorIdx)
            },
            LinearLayout.LayoutParams(0, dp(46), 1.35f),
        )
        card.addView(btnRow, lpFull(top = 14))

        // 編輯模式：刪除掣 + 二次確認
        if (existing != null && onDelete != null) {
            val delBtn = label("刪除此返工時段", 13f, Palette.DANGER, medium).apply {
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(11), dp(12), dp(11))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    showDeleteConfirm(existing, assignedDayCount) {
                        dialog.dismiss()
                        onDelete(existing.id)
                    }
                }
            }
            card.addView(delBtn, lpFull(top = 6))
        }

        rootScroll.addView(card, ViewGroup.LayoutParams(-1, -2))
        dialog.setContentView(rootScroll)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setDimAmount(0.42f)
            setGravity(Gravity.CENTER)
            @Suppress("DEPRECATION")
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }

        applyMode(Mode.START, animateWheel = false)
        dialog.show()
        val dm = activity.resources.displayMetrics
        val targetW = (dm.widthPixels - dp(32)).coerceAtMost(dp(420)).coerceAtLeast(dp(280))
        dialog.window?.setLayout(targetW, WindowManager.LayoutParams.WRAP_CONTENT)
        activeDialog = dialog
    }

    private fun showDeleteConfirm(
        template: ShiftTemplate,
        assignedDayCount: Int,
        onConfirmed: () -> Unit,
    ) {
        confirmDialog?.dismiss()
        val d = Dialog(activity)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(20), dp(22), dp(18))
            background = rounded(Palette.SURFACE, Palette.LINE, 24f)
        }
        card.addView(label("刪除「${template.title}」？", 16f, Palette.INK, medium), lpFull())
        val msg = if (assignedDayCount > 0) {
            "目前有 $assignedDayCount 日指派咗呢個時段。刪除後，嗰啲日子嘅月曆指派都會一併清除。"
        } else {
            "刪除後無法復原，你可以隨時再新增返工時段。"
        }
        card.addView(label(msg, 13f, Palette.MUTED, regular).apply { setLineSpacing(0f, 1.35f) }, lpFull(top = 8))

        val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(
            actionButton("取消", primary = false) { d.dismiss() },
            LinearLayout.LayoutParams(0, dp(44), 1f).apply { rightMargin = dp(8) },
        )
        val delConfirm = label("確認刪除", 14f, Palette.SURFACE, medium).apply {
            gravity = Gravity.CENTER
            background = rounded(Palette.DANGER, Palette.DANGER, 14f)
            isClickable = true
            setOnClickListener {
                d.dismiss()
                onConfirmed()
            }
        }
        row.addView(delConfirm, LinearLayout.LayoutParams(0, dp(44), 1.2f))
        card.addView(row, lpFull(top = 16))

        d.setContentView(card)
        d.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setDimAmount(0.45f)
            setGravity(Gravity.CENTER)
        }
        d.show()
        val dm = activity.resources.displayMetrics
        val targetW = (dm.widthPixels - dp(48)).coerceAtMost(dp(360)).coerceAtLeast(dp(260))
        d.window?.setLayout(targetW, WindowManager.LayoutParams.WRAP_CONTENT)
        confirmDialog = d
    }

    fun dismiss() {
        try {
            confirmDialog?.dismiss()
            activeDialog?.dismiss()
        } catch (_: Throwable) {
        }
        confirmDialog = null
        activeDialog = null
    }

    private fun segTab(title: String): LinearLayout = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setPadding(dp(4), dp(7), dp(4), dp(7))
        isClickable = true
        isFocusable = true
        addView(label(title, 11f, Palette.MUTED).apply {
            gravity = Gravity.CENTER
            setSingleLine(true)
        }, lpFull())
        addView(label("00:00", 17f, Palette.INK, displayFont).apply {
            gravity = Gravity.CENTER
            setSingleLine(true)
            setPadding(0, dp(2), 0, 0)
        }, lpFull())
    }

    private fun actionButton(text: String, primary: Boolean, onClick: () -> Unit): TextView =
        TextView(activity).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(if (primary) Palette.SURFACE else Palette.INK)
            typeface = medium
            gravity = Gravity.CENTER
            includeFontPadding = false
            isClickable = true
            isFocusable = true
            background = if (primary) {
                rounded(Palette.INK, Palette.INK, 16f)
            } else {
                rounded(Palette.BAND, Palette.LINE, 16f)
            }
            setOnClickListener { onClick() }
        }

    private fun label(s: String, sp: Float, color: Int, tf: Typeface = regular) = TextView(activity).apply {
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

    private fun lpFull(top: Int = 0) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
    ).apply { topMargin = dp(top) }

    private fun dp(v: Int) = (v * activity.resources.displayMetrics.density + 0.5f).toInt()
    private fun dpf(v: Float) = v * activity.resources.displayMetrics.density
}
