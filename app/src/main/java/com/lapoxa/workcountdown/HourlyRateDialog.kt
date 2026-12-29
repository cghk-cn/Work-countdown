package com.lapoxa.workcountdown

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.text.method.DigitsKeyListener
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale

/**
 * 自訂時薪輸入窗口（lapoxa 圓角 Dialog 風格，跟 ShiftTemplateDialog / UpdateDialogController 一致）：
 * - 預填目前時薪（預設 $68）
 * - 驗證：必須正數、小數點後最多兩位、上限 $100,000（純整數 cents 解析，無浮點誤差）
 * - 唔合法時顯示紅色錯誤提示且唔儲存；合法時按「儲存」即時重算全 app 人工
 */
class HourlyRateDialog(
    private val activity: Activity,
    private val displayFont: Typeface,
    private val medium: Typeface,
    private val regular: Typeface,
) {
    private var activeDialog: Dialog? = null

    fun show(
        currentRateCents: Long,
        onSave: (newRateCents: Long) -> Unit,
    ) {
        dismiss()

        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setCanceledOnTouchOutside(true)

        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(20), dp(22), dp(18))
            background = rounded(Palette.SURFACE, Palette.LINE, 28f)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                elevation = dpf(14f)
                outlineAmbientShadowColor = 0x24081020
                outlineSpotShadowColor = 0x2E081020
            }
        }

        // 標題列
        val titleRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(
            label("設定時薪", 18f, Palette.INK, medium),
            LinearLayout.LayoutParams(0, -2, 1f),
        )
        val resetBtn = label("重設 \$68", 12f, Palette.MUTED, medium).apply {
            setPadding(dp(10), dp(5), dp(10), dp(5))
            background = rounded(Palette.BAND, Palette.LINE, 100f)
            isClickable = true
            isFocusable = true
        }
        titleRow.addView(resetBtn)
        card.addView(titleRow, lpFull())

        card.addView(
            label("輸入每小時人工（正數，小數點後最多兩位），儲存後即時重算所有頁面。", 12f, Palette.MUTED, regular).apply {
                setLineSpacing(0f, 1.3f)
            },
            lpFull(top = 6),
        )

        // 金額輸入框容器（$ + EditText + / 小時）
        val inputBox = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = rounded(Palette.BG, Palette.LINE, 16f)
        }
        inputBox.addView(
            label("\$", 22f, Palette.MUTED, displayFont),
            LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(6) },
        )

        val initText = ShiftCalculator.formatHourlyRateInput(currentRateCents)
        val rateInput = EditText(activity).apply {
            setText(initText)
            setSelection(initText.length)
            hint = "68"
            setHintTextColor(Palette.SOFT)
            setTextColor(Palette.INK)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
            typeface = displayFont
            setSingleLine(true)
            background = null
            setPadding(0, dp(2), 0, dp(2))
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            keyListener = DigitsKeyListener.getInstance(Locale.US, false, true)
            imeOptions = EditorInfo.IME_ACTION_DONE
            filters = arrayOf(InputFilter.LengthFilter(10))
            contentDescription = "輸入時薪"
        }
        inputBox.addView(rateInput, LinearLayout.LayoutParams(0, -2, 1f))
        inputBox.addView(
            label("/ 小時", 13f, Palette.SOFT, regular),
            LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(6) },
        )
        card.addView(inputBox, lpFull(top = 14))

        // 提示／錯誤訊息列
        val feedbackText = label("", 12f, Palette.SOFT, regular).apply {
            setLineSpacing(0f, 1.25f)
        }
        card.addView(feedbackText, lpFull(top = 8))

        fun renderFeedback(showErrorForEmpty: Boolean) {
            val raw = rateInput.text?.toString() ?: ""
            val res = ShiftCalculator.validateHourlyRateInput(raw)
            if (res.isValid && res.cents != null) {
                inputBox.background = rounded(Palette.BG, Palette.LINE, 16f)
                feedbackText.setTextColor(Palette.MUTED)
                val nineH = CalendarCalculator.dailyEarnedCents(9 * 60, res.cents)
                val twelveH = CalendarCalculator.dailyEarnedCents(12 * 60, res.cents)
                feedbackText.text = "9 小時 ${ShiftCalculator.formatMoney(nineH)} · 12 小時 ${ShiftCalculator.formatMoney(twelveH)}"
                resetBtn.visibility = if (res.cents == ShiftCalculator.HOURLY_RATE_CENTS) View.INVISIBLE else View.VISIBLE
            } else if (!showErrorForEmpty && raw.trim().isEmpty()) {
                inputBox.background = rounded(Palette.BG, Palette.LINE, 16f)
                feedbackText.setTextColor(Palette.SOFT)
                feedbackText.text = "例：68、68.5、75.50"
                resetBtn.visibility = View.VISIBLE
            } else {
                inputBox.background = rounded(Palette.BG, Palette.DANGER, 16f)
                feedbackText.setTextColor(Palette.DANGER)
                feedbackText.text = res.errorMessage ?: "請輸入有效時薪"
                resetBtn.visibility = View.VISIBLE
            }
        }

        fun trySave() {
            val res = ShiftCalculator.validateHourlyRateInput(rateInput.text?.toString() ?: "")
            if (!res.isValid || res.cents == null) {
                renderFeedback(showErrorForEmpty = true)
                return
            }
            dialog.dismiss()
            onSave(res.cents)
        }

        resetBtn.setOnClickListener {
            val defStr = ShiftCalculator.formatHourlyRateInput(ShiftCalculator.HOURLY_RATE_CENTS)
            rateInput.setText(defStr)
            rateInput.setSelection(defStr.length)
        }

        rateInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                renderFeedback(showErrorForEmpty = false)
            }
        })

        rateInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                trySave()
                true
            } else {
                false
            }
        }

        // 按鈕列：取消 / 儲存
        val btnRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        btnRow.addView(
            actionButton("取消", primary = false) { dialog.dismiss() },
            LinearLayout.LayoutParams(0, dp(46), 1f).apply { rightMargin = dp(8) },
        )
        btnRow.addView(
            actionButton("儲存", primary = true) { trySave() },
            LinearLayout.LayoutParams(0, dp(46), 1.35f),
        )
        card.addView(btnRow, lpFull(top = 14))

        renderFeedback(showErrorForEmpty = false)

        dialog.setContentView(card)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setDimAmount(0.42f)
            setGravity(Gravity.CENTER)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        }
        dialog.show()
        val dm = activity.resources.displayMetrics
        val targetW = (dm.widthPixels - dp(36)).coerceAtMost(dp(390)).coerceAtLeast(dp(270))
        dialog.window?.setLayout(targetW, WindowManager.LayoutParams.WRAP_CONTENT)
        rateInput.requestFocus()
        activeDialog = dialog
    }

    fun dismiss() {
        try {
            activeDialog?.dismiss()
        } catch (_: Throwable) {
        }
        activeDialog = null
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
