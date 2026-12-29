package com.lapoxa.workcountdown

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

class MainActivity : Activity() {

    private enum class Page { TODAY, CALENDAR }
    private enum class Tab { START, END, EFFECTIVE }

    private lateinit var store: WorkCountdownStore

    // Page1 自由設定值（當今日無月曆指派時生效）
    private var freeStartMinute = WorkCountdownStore.DEFAULT_START
    private var freeEndMinute = WorkCountdownStore.DEFAULT_END
    private var freeEffectiveMinutes = ShiftCalculator.durationMinutes(freeStartMinute, freeEndMinute)
    private var freeEffectiveManual = false
    private var hourlyRateCents = ShiftCalculator.HOURLY_RATE_CENTS

    private var selectedTab = Tab.START
    private var currentPage = Page.TODAY
    private var displayedMonth: YearMonth = YearMonth.now()
    private var lastRenderedDate: LocalDate = LocalDate.now()

    // 返工時段範本同月曆指派
    private var templates: MutableList<ShiftTemplate> = mutableListOf()
    private var assignments: MutableMap<String, Long> = linkedMapOf()

    private val handler = Handler(Looper.getMainLooper())
    private var ticking = false
    private val ticker = object : Runnable {
        override fun run() {
            refresh()
            // 對齊到下一個整秒，倒數唔會飄
            val delay = 1000L - (System.currentTimeMillis() % 1000L) + 8L
            handler.postDelayed(this, delay)
        }
    }

    private lateinit var displayFont: Typeface
    private val medium: Typeface by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Typeface.create(Typeface.SANS_SERIF, 500, false)
        } else {
            Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
    }
    private val regular: Typeface by lazy { Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL) }

    // 兩頁容器同底部導航
    private lateinit var page1Scroll: ScrollView
    private lateinit var page2Scroll: ScrollView
    private lateinit var bottomBar: LinearLayout
    private lateinit var navTodayBtn: LinearLayout
    private lateinit var navCalendarBtn: LinearLayout
    private lateinit var navTodayIcon: NavIconView
    private lateinit var navCalendarIcon: NavIconView
    private lateinit var navTodayLabel: TextView
    private lateinit var navCalendarLabel: TextView
    private lateinit var assignOverlay: ShiftAssignOverlay

    // Page1 views
    private lateinit var dateText: TextView
    private lateinit var statusDot: View
    private lateinit var statusText: TextView
    private lateinit var durationText: TextView
    private lateinit var percentView: DigitsView
    private lateinit var progressBar: ProgressBarView
    private lateinit var rangeStartText: TextView
    private lateinit var rangeEndText: TextView
    private lateinit var wageSubtitleText: TextView
    private lateinit var earnedView: DigitsView
    private lateinit var countdownLabel: TextView
    private lateinit var countdownView: DigitsView
    private lateinit var countdownNote: TextView

    // Page1 每月進度卡 views
    private lateinit var monthlyHeaderRight: TextView
    private lateinit var monthlyEarnedView: DigitsView
    private lateinit var monthlyTargetText: TextView
    private lateinit var monthlyWorkedHoursText: TextView
    private lateinit var monthlyPercentText: TextView
    private lateinit var monthlyProgressBar: ProgressBarView
    private lateinit var monthlyInsightPrimary: TextView
    private lateinit var monthlyInsightSecondary: TextView

    // Page1 設定卡 views
    private lateinit var settingsRateBtn: TextView
    private lateinit var settingsSubtitle: TextView
    private lateinit var assignedBanner: LinearLayout
    private lateinit var assignedDot: View
    private lateinit var assignedLabel: TextView
    private lateinit var tabStart: LinearLayout
    private lateinit var tabEnd: LinearLayout
    private lateinit var tabEff: LinearLayout
    private lateinit var tabStartTime: TextView
    private lateinit var tabEndTime: TextView
    private lateinit var tabEndLabel: TextView
    private lateinit var tabEffTime: TextView
    private lateinit var wheel: TimeWheelView
    private lateinit var overnightNote: TextView

    // Page2 views
    private lateinit var jumpTodayBtn: TextView
    private lateinit var monthTitleText: TextView
    private lateinit var calendarGrid: CalendarGridView
    private lateinit var statMonthLabel: TextView
    private lateinit var statDaysValue: TextView
    private lateinit var statShiftHoursValue: TextView
    private lateinit var statEffHoursValue: TextView
    private lateinit var statWageValue: TextView
    private lateinit var statExtraSummary: TextView
    private lateinit var templatesContainer: LinearLayout

    private var dotPulse: ObjectAnimator? = null
    private var lastPhase: ShiftPhase? = null
    private var lastAppliedConfig: EffectiveDayConfig? = null
    private lateinit var updateController: UpdateDialogController
    private lateinit var templateDialog: ShiftTemplateDialog
    private lateinit var hourlyRateDialog: HourlyRateDialog

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = WorkCountdownStore(this)
        freeStartMinute = store.startMinute
        freeEndMinute = store.endMinute
        freeEffectiveMinutes = store.effectiveMinutes
        freeEffectiveManual = store.effectiveManualOverride
        hourlyRateCents = store.hourlyRateCents
        selectedTab = when (store.selectedTabKey) {
            "end" -> Tab.END
            "effective" -> Tab.EFFECTIVE
            else -> Tab.START
        }
        currentPage = if (store.selectedPageKey == "calendar") Page.CALENDAR else Page.TODAY
        templates = store.loadTemplates()
        store.ensureSeedTemplate(templates)
        assignments = store.loadAssignments()
        displayedMonth = YearMonth.now()
        lastRenderedDate = LocalDate.now()

        displayFont = try {
            resources.getFont(R.font.clash_display_medium) ?: medium
        } catch (_: Throwable) {
            medium
        }
        updateController = UpdateDialogController(
            activity = this,
            currentVersion = resolveVersionName(),
            medium = medium,
            regular = regular,
        )
        templateDialog = ShiftTemplateDialog(
            activity = this,
            displayFont = displayFont,
            medium = medium,
            regular = regular,
        )
        hourlyRateDialog = HourlyRateDialog(
            activity = this,
            displayFont = displayFont,
            medium = medium,
            regular = regular,
        )

        val root = buildUi()
        setContentView(root)
        setupWindow()
        root.requestApplyInsets()

        applyPageSelection(save = false)
        syncPage1SettingsFromToday(animateWheel = false)
        refreshCalendarPage()
        refresh()
    }

    override fun onResume() {
        super.onResume()
        if (!ticking) {
            ticking = true
            handler.post(ticker)
        }
        updateController.onActivityResumed()
    }

    override fun onPause() {
        super.onPause()
        ticking = false
        handler.removeCallbacks(ticker)
        dotPulse?.pause()
    }

    override fun onDestroy() {
        hourlyRateDialog.dismiss()
        templateDialog.dismiss()
        updateController.destroy()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (assignOverlay.isShowing) {
            assignOverlay.dismiss()
            return
        }
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    // ---------------------------------------------------------------- window

    @Suppress("DEPRECATION")
    private fun setupWindow() {
        val w = window
        val decor = w.decorView
        w.statusBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            w.setDecorFitsSystemWindows(false)
            w.navigationBarColor = Color.TRANSPARENT
            (decor.windowInsetsController ?: w.insetsController)?.setSystemBarsAppearance(
                WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) w.isNavigationBarContrastEnforced = false
        } else {
            var flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                flags = flags or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                w.navigationBarColor = Color.TRANSPARENT
            } else {
                w.navigationBarColor = Palette.SURFACE
            }
            w.decorView.systemUiVisibility = flags
        }
    }

    // ---------------------------------------------------------------- root UI

    private fun buildUi(): View {
        val root = FrameLayout(this).apply { setBackgroundColor(Palette.BG) }

        val mainShell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        val pageHost = FrameLayout(this)
        page1Scroll = buildPage1()
        page2Scroll = buildPage2()
        pageHost.addView(page1Scroll, FrameLayout.LayoutParams(-1, -1))
        pageHost.addView(page2Scroll, FrameLayout.LayoutParams(-1, -1))

        mainShell.addView(pageHost, LinearLayout.LayoutParams(-1, 0, 1f))
        bottomBar = buildBottomNavBar()
        mainShell.addView(bottomBar, LinearLayout.LayoutParams(-1, -2))

        root.addView(mainShell, FrameLayout.LayoutParams(-1, -1))

        assignOverlay = ShiftAssignOverlay(this, displayFont, medium, regular).apply {
            onAssignTemplate = { date, templateId -> assignTemplateToDate(date, templateId) }
            onClearAssignment = { date -> clearAssignmentForDate(date) }
            onRequestCreateTemplate = { openCreateTemplateDialog() }
            onDismissed = { calendarGrid.clearActiveHighlight() }
        }
        root.addView(assignOverlay, FrameLayout.LayoutParams(-1, -1))

        // edge-to-edge insets：頂部 padding 俾兩個 ScrollView，底部 padding 俾固定導航列
        root.setOnApplyWindowInsetsListener { _, insets ->
            val top: Int
            val bottom: Int
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                top = i.top
                bottom = i.bottom
            } else {
                @Suppress("DEPRECATION")
                top = insets.systemWindowInsetTop
                @Suppress("DEPRECATION")
                bottom = insets.systemWindowInsetBottom
            }
            page1Scroll.setPadding(0, top, 0, 0)
            page2Scroll.setPadding(0, top, 0, 0)
            bottomBar.setPadding(dp(12), dp(6), dp(12), dp(8) + bottom)
            insets
        }
        return root
    }

    private fun buildBottomNavBar(): LinearLayout {
        val barWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Palette.SURFACE)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                elevation = dpf(8f)
                outlineAmbientShadowColor = 0x18081020
                outlineSpotShadowColor = 0x1E081020
            }
        }
        barWrap.addView(
            View(this).apply { setBackgroundColor(Palette.LINE) },
            LinearLayout.LayoutParams(-1, dp(1)),
        )

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(2))
        }

        val todayItem = buildNavTab("今日", NavIconView.Kind.TODAY)
        navTodayBtn = todayItem.first
        navTodayIcon = todayItem.second
        navTodayLabel = todayItem.third
        navTodayBtn.setOnClickListener { switchPage(Page.TODAY) }

        val calItem = buildNavTab("月曆", NavIconView.Kind.CALENDAR)
        navCalendarBtn = calItem.first
        navCalendarIcon = calItem.second
        navCalendarLabel = calItem.third
        navCalendarBtn.setOnClickListener { switchPage(Page.CALENDAR) }

        row.addView(navTodayBtn, LinearLayout.LayoutParams(0, dp(46), 1f).apply { rightMargin = dp(4) })
        row.addView(navCalendarBtn, LinearLayout.LayoutParams(0, dp(46), 1f).apply { leftMargin = dp(4) })

        barWrap.addView(row, lpFull())
        return barWrap
    }

    private fun buildNavTab(title: String, kind: NavIconView.Kind): Triple<LinearLayout, NavIconView, TextView> {
        val icon = NavIconView(this, kind)
        val lbl = text(title, 12f, Palette.SOFT, regular).apply {
            setSingleLine(true)
        }
        val btn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            contentDescription = title
            addView(icon, LinearLayout.LayoutParams(dp(18), dp(18)).apply { rightMargin = dp(7) })
            addView(lbl)
        }
        return Triple(btn, icon, lbl)
    }

    // ---------------------------------------------------------------- Page 1 (今日)

    private fun buildPage1(): ScrollView {
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(10), dp(20), dp(26))
        }
        column.addView(buildHeader(), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        column.addView(buildHeroCard(), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })
        column.addView(buildMonthlyProgressCard(), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })
        column.addView(buildSettingsCard(), LinearLayout.LayoutParams(-1, -2))
        column.addView(text("設定只會儲存喺呢部機", 11f, Palette.SOFT).apply {
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        column.addView(buildUpdateEntry(), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        scroll.addView(column, ViewGroup.LayoutParams(-1, -2))
        return scroll
    }

    private fun buildUpdateEntry(): View {
        val versionName = resolveVersionName()
        val btn = text("v$versionName · 檢查更新", 12f, Palette.MUTED, medium).apply {
            gravity = Gravity.CENTER
            setSingleLine(true)
            setPadding(dp(14), dp(7), dp(14), dp(7))
            background = pill(Palette.SURFACE, Palette.LINE)
            isClickable = true
            isFocusable = true
            contentDescription = "檢查更新，當前版本 $versionName"
            setOnClickListener { updateController.openAndCheck() }
        }
        return FrameLayout(this).apply {
            addView(btn, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveVersionName(): String = try {
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.getPackageInfo(packageName, android.content.pm.PackageManager.PackageInfoFlags.of(0))
        } else {
            packageManager.getPackageInfo(packageName, 0)
        }
        info.versionName?.takeIf { it.isNotBlank() } ?: "1.5"
    } catch (_: Throwable) {
        "1.5"
    }

    private fun buildHeader(): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(8), dp(4), dp(0))
        }
        val mark = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.TRANSPARENT)
                setStroke(dp(3), Palette.INK)
            }
        }
        row.addView(mark, LinearLayout.LayoutParams(dp(16), dp(16)).apply { rightMargin = dp(10) })
        row.addView(text(getString(R.string.app_name), 18f, Palette.INK, medium).apply {
            letterSpacing = 0.02f
            setSingleLine(true)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        dateText = text("", 13f, Palette.SOFT).apply { setSingleLine(true) }
        row.addView(dateText)
        return row
    }

    private fun buildHeroCard(): View {
        val card = card(hero = true)
        card.setPadding(dp(22), dp(20), dp(22), dp(20))

        // 狀態列
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val chip = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(6), dp(14), dp(6))
            background = pill(Palette.BAND, Palette.LINE)
        }
        statusDot = View(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Palette.INK) }
        }
        chip.addView(statusDot, LinearLayout.LayoutParams(dp(7), dp(7)).apply { rightMargin = dp(8) })
        statusText = text("", 13f, Palette.INK, medium).apply { setSingleLine(true) }
        chip.addView(statusText)
        top.addView(chip)
        top.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        durationText = text("", 12f, Palette.SOFT).apply { setSingleLine(true) }
        top.addView(durationText)
        card.addView(top, lpFull())

        // 大百分比
        card.addView(text("今日進度", 13f, Palette.MUTED), lpFull(top = 20))
        percentView = DigitsView(this).apply {
            setTypeface(displayFont)
            suffixScale = 0.40f
            setTextSizeSp(78f)
            setColors(Palette.INK, Palette.MUTED)
            suffix = "%"
            text = "0.0"
            tracking = -0.02f
        }
        card.addView(percentView, lp(top = 4))

        progressBar = ProgressBarView(this)
        card.addView(progressBar, LinearLayout.LayoutParams(-1, dp(16)).apply { topMargin = dp(14) })

        val range = LinearLayout(this)
        rangeStartText = text("", 12f, Palette.SOFT).apply { setSingleLine(true) }
        rangeEndText = text("", 12f, Palette.SOFT).apply {
            gravity = Gravity.END
            setSingleLine(true)
        }
        range.addView(rangeStartText, LinearLayout.LayoutParams(0, -2, 1f))
        range.addView(rangeEndText, LinearLayout.LayoutParams(0, -2, 1f))
        card.addView(range, lpFull(top = 8))

        // 今日已賺
        val wageRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val wageLeft = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val wageTitleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        wageTitleRow.addView(text("今日已賺", 13f, Palette.MUTED).apply { setSingleLine(true) })
        val editRateChip = text("改時薪", 11f, Palette.INK_2, medium).apply {
            setSingleLine(true)
            setPadding(dp(9), dp(3), dp(9), dp(3))
            background = pill(Palette.BAND, Palette.LINE)
            isClickable = true
            isFocusable = true
            contentDescription = "設定時薪"
            setOnClickListener { openHourlyRateDialog() }
        }
        wageTitleRow.addView(
            editRateChip,
            LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) },
        )
        wageLeft.addView(wageTitleRow, lpFull())
        wageSubtitleText = text("", 12f, Palette.SOFT).apply {
            setLineSpacing(0f, 1.15f)
            isClickable = true
            isFocusable = true
            setOnClickListener { openHourlyRateDialog() }
        }
        wageLeft.addView(wageSubtitleText, lpFull(top = 4))
        wageRow.addView(wageLeft, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(12) })

        earnedView = DigitsView(this).apply {
            setTypeface(displayFont)
            setTextSizeSp(36f)
            setColors(Palette.INK, Palette.INK)
            tracking = -0.02f
            text = "\$0.00"
        }
        wageRow.addView(earnedView, lp())
        card.addView(wageRow, lpFull(top = 18))

        card.addView(
            View(this).apply { setBackgroundColor(Palette.LINE) },
            LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(18); bottomMargin = dp(16) },
        )

        countdownLabel = text("", 13f, Palette.MUTED)
        card.addView(countdownLabel, lpFull())
        countdownView = DigitsView(this).apply {
            setTypeface(displayFont)
            setTextSizeSp(46f)
            setColors(Palette.INK, Palette.INK)
            tracking = 0.01f
            text = "00:00:00"
        }
        card.addView(countdownView, lp(top = 4))
        countdownNote = text("", 12f, Palette.SOFT)
        card.addView(countdownNote, lpFull(top = 6))
        return card
    }

    private fun buildMonthlyProgressCard(): View {
        val card = card(hero = false)
        card.setPadding(dp(22), dp(18), dp(22), dp(18))

        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(text("本月進度", 16f, Palette.INK, medium), LinearLayout.LayoutParams(0, -2, 1f))
        monthlyHeaderRight = text("", 12f, Palette.SOFT).apply { setSingleLine(true) }
        head.addView(monthlyHeaderRight)
        card.addView(head, lpFull())

        val metricsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
        }
        val leftCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        leftCol.addView(text("本月已賺", 12f, Palette.MUTED), lpFull())
        monthlyEarnedView = DigitsView(this).apply {
            setTypeface(displayFont)
            setTextSizeSp(30f)
            setColors(Palette.INK, Palette.INK)
            tracking = -0.02f
            text = "\$0.00"
        }
        leftCol.addView(monthlyEarnedView, lp(top = 3))
        monthlyTargetText = text("", 11f, Palette.SOFT).apply { setSingleLine(true) }
        leftCol.addView(monthlyTargetText, lpFull(top = 3))

        val rightCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
        }
        rightCol.addView(text("本月已返", 12f, Palette.MUTED).apply { gravity = Gravity.END }, lpFull())
        monthlyWorkedHoursText = text("0.0 小時", 17f, Palette.INK, medium).apply {
            gravity = Gravity.END
            setSingleLine(true)
        }
        rightCol.addView(monthlyWorkedHoursText, lpFull(top = 4))
        monthlyPercentText = text("0.0%", 12f, Palette.MUTED, medium).apply {
            gravity = Gravity.END
            setSingleLine(true)
        }
        rightCol.addView(monthlyPercentText, lpFull(top = 3))

        metricsRow.addView(leftCol, LinearLayout.LayoutParams(0, -2, 1.35f).apply { rightMargin = dp(10) })
        metricsRow.addView(rightCol, LinearLayout.LayoutParams(0, -2, 1f))
        card.addView(metricsRow, lpFull(top = 12))

        monthlyProgressBar = ProgressBarView(this)
        card.addView(monthlyProgressBar, LinearLayout.LayoutParams(-1, dp(11)).apply { topMargin = dp(12) })

        // 創意亮點區：剩餘返工日/仲差金額 + 平均每日 / 連續返工 / 下一個返工日
        val insightBand = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = rounded(Palette.BG, Palette.LINE, 14f)
        }
        monthlyInsightPrimary = text("", 12f, Palette.INK_2, medium).apply {
            setLineSpacing(0f, 1.25f)
        }
        monthlyInsightSecondary = text("", 11f, Palette.MUTED, regular).apply {
            setLineSpacing(0f, 1.25f)
        }
        insightBand.addView(monthlyInsightPrimary, lpFull())
        insightBand.addView(monthlyInsightSecondary, lpFull(top = 4))
        card.addView(insightBand, lpFull(top = 12))

        return card
    }

    private fun buildSettingsCard(): View {
        val card = card(hero = false)
        card.setPadding(dp(22), dp(20), dp(22), dp(20))

        val settingsHead = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        settingsHead.addView(
            text("工作時間", 16f, Palette.INK, medium),
            LinearLayout.LayoutParams(0, -2, 1f),
        )
        settingsRateBtn = text("時薪 ${ShiftCalculator.formatHourlyRate(hourlyRateCents)} ›", 12f, Palette.INK_2, medium).apply {
            setSingleLine(true)
            setPadding(dp(11), dp(5), dp(11), dp(5))
            background = pill(Palette.BG, Palette.LINE)
            isClickable = true
            isFocusable = true
            contentDescription = "設定時薪"
            setOnClickListener { openHourlyRateDialog() }
        }
        settingsHead.addView(settingsRateBtn)
        card.addView(settingsHead, lpFull())
        settingsSubtitle = text("揀好即刻生效，自動保存", 12f, Palette.SOFT).apply {
            setLineSpacing(0f, 1.2f)
        }
        card.addView(settingsSubtitle, lpFull(top = 4))

        // 今日有月曆指派時顯示嘅標記列
        assignedBanner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(11), dp(7), dp(11), dp(7))
            background = rounded(Palette.BG, Palette.LINE, 12f)
            visibility = View.GONE
        }
        assignedDot = View(this)
        assignedBanner.addView(assignedDot, LinearLayout.LayoutParams(dp(8), dp(8)).apply { rightMargin = dp(8) })
        assignedLabel = text("", 12f, Palette.INK_2, medium).apply {
            setSingleLine(true)
            ellipsize = TextUtils.TruncateAt.END
        }
        assignedBanner.addView(assignedLabel, LinearLayout.LayoutParams(0, -2, 1f))
        card.addView(assignedBanner, lpFull(top = 10))

        // 開工 / 收工 / 有效 三分段切換
        val seg = LinearLayout(this).apply {
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = rounded(Palette.BAND, Palette.LINE, 20f)
        }
        tabStart = segTab("開工").also { tabStartTime = it.getChildAt(1) as TextView }
        tabEnd = segTab("收工").also {
            tabEndLabel = it.getChildAt(0) as TextView
            tabEndTime = it.getChildAt(1) as TextView
        }
        tabEff = segTab("有效").also { tabEffTime = it.getChildAt(1) as TextView }
        tabStart.setOnClickListener { selectTab(Tab.START) }
        tabEnd.setOnClickListener { selectTab(Tab.END) }
        tabEff.setOnClickListener { selectTab(Tab.EFFECTIVE) }

        seg.addView(tabStart, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(2) })
        seg.addView(tabEnd, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(2); rightMargin = dp(2) })
        seg.addView(tabEff, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(2) })
        card.addView(seg, lpFull(top = 12))

        wheel = TimeWheelView(this).apply {
            setTypeface(displayFont)
            onTimeSettled = { h, m -> onWheelSettled(h, m) }
        }
        card.addView(wheel, lpFull(top = 8))

        overnightNote = text("", 12f, Palette.SOFT).apply {
            gravity = Gravity.CENTER
            setLineSpacing(0f, 1.25f)
        }
        card.addView(overnightNote, lpFull(top = 4))
        return card
    }

    private fun segTab(label: String): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setPadding(dp(4), dp(8), dp(4), dp(8))
        isClickable = true
        isFocusable = true
        addView(text(label, 11f, Palette.MUTED).apply {
            gravity = Gravity.CENTER
            setSingleLine(true)
        }, lpFull())
        addView(text("00:00", 19f, Palette.INK, displayFont).apply {
            gravity = Gravity.CENTER
            setSingleLine(true)
            setPadding(0, dp(2), 0, 0)
        }, lpFull())
    }

    // ---------------------------------------------------------------- Page 2 (月曆)

    private fun buildPage2(): ScrollView {
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            visibility = View.GONE
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(10), dp(20), dp(26))
        }

        // Page2 頁首
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(8), dp(4), dp(0))
        }
        val mark = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.TRANSPARENT)
                setStroke(dp(3), Palette.INK)
            }
        }
        head.addView(mark, LinearLayout.LayoutParams(dp(16), dp(16)).apply { rightMargin = dp(10) })
        head.addView(text("返工月曆", 18f, Palette.INK, medium).apply {
            letterSpacing = 0.02f
            setSingleLine(true)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        jumpTodayBtn = text("返今月", 12f, Palette.INK, medium).apply {
            setPadding(dp(11), dp(5), dp(11), dp(5))
            background = pill(Palette.SURFACE, Palette.LINE)
            isClickable = true
            isFocusable = true
            setOnClickListener {
                displayedMonth = YearMonth.now()
                refreshCalendarPage()
            }
        }
        head.addView(jumpTodayBtn)
        column.addView(head, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        // 月曆卡
        column.addView(buildCalendarCard(), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })

        // 當月統計卡
        column.addView(buildMonthStatsCard(), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })

        // 返工時段範本卡
        column.addView(buildTemplatesCard(), LinearLayout.LayoutParams(-1, -2))

        scroll.addView(column, ViewGroup.LayoutParams(-1, -2))
        return scroll
    }

    private fun buildCalendarCard(): View {
        val card = card(hero = true)
        card.setPadding(dp(14), dp(16), dp(14), dp(14))

        // 月份切換列
        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(4), dp(12))
        }
        val prevBtn = monthArrowButton("‹", "上一個月") {
            displayedMonth = displayedMonth.minusMonths(1)
            refreshCalendarPage()
        }
        val nextBtn = monthArrowButton("›", "下一個月") {
            displayedMonth = displayedMonth.plusMonths(1)
            refreshCalendarPage()
        }
        monthTitleText = text("", 17f, Palette.INK, medium).apply {
            gravity = Gravity.CENTER
            setSingleLine(true)
        }
        nav.addView(prevBtn, LinearLayout.LayoutParams(dp(36), dp(36)))
        nav.addView(monthTitleText, LinearLayout.LayoutParams(0, -2, 1f))
        nav.addView(nextBtn, LinearLayout.LayoutParams(dp(36), dp(36)))
        card.addView(nav, lpFull())

        // 星期列（星期一開頭）
        val weekRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(6))
        }
        val weekdays = arrayOf("一", "二", "三", "四", "五", "六", "日")
        weekdays.forEachIndexed { idx, w ->
            val col = if (idx >= 5) Palette.SOFT else Palette.MUTED
            weekRow.addView(
                text(w, 11f, col, medium).apply { gravity = Gravity.CENTER },
                LinearLayout.LayoutParams(0, -2, 1f),
            )
        }
        card.addView(weekRow, lpFull())

        // 6x7 日期格
        calendarGrid = CalendarGridView(this).apply {
            setTypefaces(medium, regular)
            onDayTap = { date, rect ->
                val assignedId = assignments[CalendarCalculator.dateKey(date)]
                assignOverlay.show(date, rect, templates, assignedId, fromLongPress = false, hourlyRateCents = hourlyRateCents)
            }
            onDayLongPressStart = { date, rect ->
                val assignedId = assignments[CalendarCalculator.dateKey(date)]
                assignOverlay.show(date, rect, templates, assignedId, fromLongPress = true, hourlyRateCents = hourlyRateCents)
            }
            onDayDragMove = { rx, ry -> assignOverlay.updateDrag(rx, ry) }
            onDayDragEnd = { rx, ry -> assignOverlay.finishDrag(rx, ry) }
            onDayDragCancel = { assignOverlay.dismiss() }
        }
        card.addView(calendarGrid, lpFull())

        card.addView(
            text("長按日期拖動快速指派 · 點按日期揀選或清除", 11f, Palette.SOFT).apply {
                gravity = Gravity.CENTER
            },
            lpFull(top = 8),
        )
        return card
    }

    private fun monthArrowButton(symbol: String, desc: String, onClick: () -> Unit): TextView =
        text(symbol, 20f, Palette.INK, medium).apply {
            gravity = Gravity.CENTER
            background = pill(Palette.BAND, Palette.LINE)
            isClickable = true
            isFocusable = true
            contentDescription = desc
            setOnClickListener { onClick() }
        }

    private fun buildMonthStatsCard(): View {
        val card = card(hero = false)
        card.setPadding(dp(20), dp(18), dp(20), dp(18))

        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(text("當月統計", 16f, Palette.INK, medium), LinearLayout.LayoutParams(0, -2, 1f))
        statMonthLabel = text("", 12f, Palette.SOFT).apply { setSingleLine(true) }
        head.addView(statMonthLabel)
        card.addView(head, lpFull())

        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val tileDays = statTile("總返工日").also { statDaysValue = it.second }
        val tileShift = statTile("返工時數").also { statShiftHoursValue = it.second }
        row1.addView(tileDays.first, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(6) })
        row1.addView(tileShift.first, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(6) })
        card.addView(row1, lpFull(top = 12))

        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val tileEff = statTile("有效時數").also { statEffHoursValue = it.second }
        val tileWage = statTile("當月總人工").also { statWageValue = it.second }
        row2.addView(tileEff.first, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(6) })
        row2.addView(tileWage.first, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(6) })
        card.addView(row2, lpFull(top = 10))

        statExtraSummary = text("", 12f, Palette.MUTED).apply {
            setLineSpacing(0f, 1.3f)
        }
        card.addView(statExtraSummary, lpFull(top = 12))
        return card
    }

    private fun statTile(labelStr: String): Pair<LinearLayout, TextView> {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = rounded(Palette.BG, Palette.LINE, 16f)
        }
        box.addView(text(labelStr, 11f, Palette.MUTED), lpFull())
        val valTv = text("0", 20f, Palette.INK, displayFont).apply {
            setSingleLine(true)
            ellipsize = TextUtils.TruncateAt.END
        }
        box.addView(valTv, lpFull(top = 4))
        return box to valTv
    }

    private fun buildTemplatesCard(): View {
        val card = card(hero = false)
        card.setPadding(dp(20), dp(18), dp(20), dp(18))

        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(text("返工時段", 16f, Palette.INK, medium), LinearLayout.LayoutParams(0, -2, 1f))
        val addBtn = text("＋ 新增時段", 12f, Palette.SURFACE, medium).apply {
            setPadding(dp(13), dp(7), dp(13), dp(7))
            background = pill(Palette.INK, Palette.INK)
            isClickable = true
            isFocusable = true
            setOnClickListener { openCreateTemplateDialog() }
        }
        head.addView(addBtn)
        card.addView(head, lpFull())

        templatesContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        card.addView(templatesContainer, lpFull(top = 12))
        return card
    }

    // ---------------------------------------------------------------- navigation & behaviour

    private fun switchPage(page: Page) {
        if (page == currentPage) return
        if (assignOverlay.isShowing) assignOverlay.dismiss()
        currentPage = page
        applyPageSelection(save = true)
        if (page == Page.CALENDAR) {
            refreshCalendarPage()
        } else {
            syncPage1SettingsFromToday(animateWheel = false)
            refresh()
        }
    }

    private fun applyPageSelection(save: Boolean) {
        if (save) {
            store.selectedPageKey = if (currentPage == Page.CALENDAR) "calendar" else "today"
        }
        val onToday = currentPage == Page.TODAY
        page1Scroll.visibility = if (onToday) View.VISIBLE else View.GONE
        page2Scroll.visibility = if (onToday) View.GONE else View.VISIBLE

        val activeBg = rounded(Palette.BAND, Palette.LINE, 14f)
        navTodayBtn.background = if (onToday) activeBg else null
        navTodayIcon.setActive(onToday)
        navTodayLabel.setTextColor(if (onToday) Palette.INK else Palette.SOFT)
        navTodayLabel.typeface = if (onToday) medium else regular

        navCalendarBtn.background = if (!onToday) activeBg else null
        navCalendarIcon.setActive(!onToday)
        navCalendarLabel.setTextColor(if (!onToday) Palette.INK else Palette.SOFT)
        navCalendarLabel.typeface = if (!onToday) medium else regular
    }

    private fun currentTodayConfig(today: LocalDate = LocalDate.now()): EffectiveDayConfig =
        CalendarCalculator.resolveTodayConfig(
            today = today,
            templates = templates,
            assignments = assignments,
            freeStartMinute = freeStartMinute,
            freeEndMinute = freeEndMinute,
            freeEffectiveMinutes = freeEffectiveMinutes,
        )

    private fun selectTab(tab: Tab) {
        if (tab == selectedTab) return
        selectedTab = tab
        store.selectedTabKey = when (tab) {
            Tab.START -> "start"
            Tab.END -> "end"
            Tab.EFFECTIVE -> "effective"
        }
        syncPage1SettingsFromToday(animateWheel = true)
    }

    private fun syncPage1SettingsFromToday(animateWheel: Boolean) {
        val cfg = currentTodayConfig()
        lastAppliedConfig = cfg

        val sel = rounded(Palette.SURFACE, Palette.LINE, 16f)
        listOf(
            tabStart to (selectedTab == Tab.START),
            tabEnd to (selectedTab == Tab.END),
            tabEff to (selectedTab == Tab.EFFECTIVE),
        ).forEach { (v, on) ->
            v.background = if (on) sel else null
            v.elevation = if (on) dp(2).toFloat() else 0f
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                v.outlineAmbientShadowColor = 0x22081020
                v.outlineSpotShadowColor = 0x22081020
            }
            (v.getChildAt(0) as TextView).setTextColor(if (on) Palette.INK else Palette.SOFT)
            (v.getChildAt(1) as TextView).setTextColor(if (on) Palette.INK else Palette.SOFT)
            v.isSelected = on
        }

        val tpl = cfg.assignedTemplate
        if (tpl != null) {
            assignedBanner.visibility = View.VISIBLE
            assignedDot.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Palette.templateColor(tpl.colorIndex))
            }
            assignedLabel.text = "跟月曆指派：${tpl.title}"
            settingsSubtitle.text = "手動調整輪盤會解除今日指派，唔影響範本同其他日子"
        } else {
            assignedBanner.visibility = View.GONE
            settingsSubtitle.text = "揀好即刻生效，自動保存"
        }

        when (selectedTab) {
            Tab.START -> {
                wheel.configure(0, 23, "時", "分", showColon = true, maxTotalMinutes = null)
                wheel.setTime(cfg.startMinute / 60, cfg.startMinute % 60, animateWheel)
                wheel.contentDescription = "設定開工時間"
            }
            Tab.END -> {
                wheel.configure(0, 23, "時", "分", showColon = true, maxTotalMinutes = null)
                wheel.setTime(cfg.endMinute / 60, cfg.endMinute % 60, animateWheel)
                wheel.contentDescription = "設定收工時間"
            }
            Tab.EFFECTIVE -> {
                wheel.configure(0, 24, "小時", "分鐘", showColon = false, maxTotalMinutes = CalendarCalculator.MAX_EFFECTIVE_MINUTES)
                wheel.setTime(cfg.effectiveMinutes / 60, cfg.effectiveMinutes % 60, animateWheel)
                wheel.contentDescription = "設定有效時段"
            }
        }
        updateTimeTexts(cfg)
    }

    /**
     * 行為決定（記錄於 BUILD_REPORT）：
     * 若今日有月曆指派範本，喺 Page1 手動調整任何輪盤（開工/收工/有效）會：
     * 1. 以該範本原值為底套用新改動，存成自由設定；
     * 2. 解除今日喺月曆嘅指派（移除今日 key），唔會靜靜雞改動範本本身或其他日子。
     */
    private fun onWheelSettled(hour: Int, minute: Int) {
        val today = LocalDate.now()
        val cfg = currentTodayConfig(today)
        val todayKey = CalendarCalculator.dateKey(today)

        var newStart = cfg.startMinute
        var newEnd = cfg.endMinute
        var newEff = cfg.effectiveMinutes
        var newManual = if (cfg.assignedTemplate != null) {
            cfg.effectiveMinutes != ShiftCalculator.durationMinutes(cfg.startMinute, cfg.endMinute)
        } else {
            freeEffectiveManual
        }

        when (selectedTab) {
            Tab.START -> {
                newStart = ShiftCalculator.minuteOf(hour, minute)
                if (!newManual) {
                    newEff = ShiftCalculator.durationMinutes(newStart, newEnd)
                }
            }
            Tab.END -> {
                newEnd = ShiftCalculator.minuteOf(hour, minute)
                if (!newManual) {
                    newEff = ShiftCalculator.durationMinutes(newStart, newEnd)
                }
            }
            Tab.EFFECTIVE -> {
                newEff = CalendarCalculator.clampEffectiveMinutes(hour * 60 + minute)
                newManual = newEff != ShiftCalculator.durationMinutes(newStart, newEnd)
            }
        }

        var detachedToday = false
        if (cfg.assignedTemplate != null) {
            assignments.remove(todayKey)
            store.saveAssignments(assignments)
            detachedToday = true
        }

        freeStartMinute = newStart
        freeEndMinute = newEnd
        freeEffectiveMinutes = newEff
        freeEffectiveManual = newManual
        store.saveFreeShift(freeStartMinute, freeEndMinute, freeEffectiveMinutes, freeEffectiveManual)

        if (detachedToday) {
            syncPage1SettingsFromToday(animateWheel = false)
            refreshCalendarPage()
        } else {
            val updatedCfg = currentTodayConfig(today)
            lastAppliedConfig = updatedCfg
            updateTimeTexts(updatedCfg)
        }
        refresh()
    }

    private fun updateTimeTexts(cfg: EffectiveDayConfig) {
        val start = cfg.startMinute
        val end = cfg.endMinute
        val eff = cfg.effectiveMinutes
        val overnight = ShiftCalculator.isOvernight(start, end)
        val dur = ShiftCalculator.durationMinutes(start, end)

        tabStartTime.text = ShiftCalculator.formatMinute(start)
        tabEndTime.text = ShiftCalculator.formatMinute(end)
        tabEndLabel.text = if (overnight) "收工·翌日" else "收工"
        tabEffTime.text = CalendarCalculator.formatDurationClock(eff)

        tabStart.contentDescription = "開工時間 ${ShiftCalculator.formatMinute(start)}"
        tabEnd.contentDescription = "收工時間 ${ShiftCalculator.formatMinute(end)}"
        tabEff.contentDescription = "有效時段 ${CalendarCalculator.formatDuration(eff)}"

        overnightNote.text = when {
            selectedTab == Tab.EFFECTIVE -> {
                val daily = ShiftCalculator.formatMoney(CalendarCalculator.dailyEarnedCents(eff, hourlyRateCents))
                if (eff > dur) {
                    "有效 ${CalendarCalculator.formatDuration(eff)}（高於班次 ${CalendarCalculator.formatDuration(dur)}）· 全日 $daily"
                } else {
                    "有效時段 ${CalendarCalculator.formatDuration(eff)} · 全日預計 $daily"
                }
            }
            start == end -> "開工同收工時間一樣，當做一更 24 小時。"
            overnight -> "跨夜更：翌日 ${ShiftCalculator.formatMinute(end)} 收工。"
            else -> "收工時間早過或等於開工，會當跨夜更計。"
        }
        durationText.text = "工時 " + CalendarCalculator.formatDuration(dur)
        rangeStartText.text = "${ShiftCalculator.formatMinute(start)} 開工"
        rangeEndText.text = (if (overnight) "翌日 " else "") + "${ShiftCalculator.formatMinute(end)} 收工"
    }

    private fun refresh() {
        val today = LocalDate.now()
        if (today != lastRenderedDate) {
            lastRenderedDate = today
            syncPage1SettingsFromToday(animateWheel = false)
            refreshCalendarPage()
        }

        val now = LocalTime.now()
        val nowMs = now.toNanoOfDay() / 1_000_000L
        val cfg = currentTodayConfig(today)
        if (cfg != lastAppliedConfig) {
            syncPage1SettingsFromToday(animateWheel = false)
        }

        val st = ShiftCalculator.compute(cfg.startMinute, cfg.endMinute, nowMs)
        val totalMs = st.totalSeconds * 1000L
        val earnedTodayCents = CalendarCalculator.earnedCentsByEffective(st.elapsedMillis, totalMs, cfg.effectiveMinutes, hourlyRateCents)
        val totalDailyCents = CalendarCalculator.dailyEarnedCents(cfg.effectiveMinutes, hourlyRateCents)

        dateText.text = today.format(DATE_FMT)
        percentView.text = st.percentText.removeSuffix("%")
        progressBar.setProgress(st.progress.toFloat())
        wageSubtitleText.text = "時薪 ${ShiftCalculator.formatHourlyRate(hourlyRateCents)} · 有效 ${CalendarCalculator.formatDuration(cfg.effectiveMinutes)} · 全日預計 ${ShiftCalculator.formatMoney(totalDailyCents)}"
        earnedView.text = ShiftCalculator.formatMoney(earnedTodayCents)
        countdownView.text = st.countdownText

        val start = ShiftCalculator.formatMinute(cfg.startMinute)
        val end = ShiftCalculator.formatMinute(cfg.endMinute)
        when (st.phase) {
            ShiftPhase.BEFORE_WORK -> {
                statusText.text = "未開工"
                countdownLabel.text = "距離開工"
                countdownNote.text = "今日 $start 開工"
            }
            ShiftPhase.WORKING -> {
                statusText.text = "返工中"
                countdownLabel.text = "距離收工"
                val endDay = if (st.fromYesterday || !ShiftCalculator.isOvernight(cfg.startMinute, cfg.endMinute)) "今日" else "翌日"
                countdownNote.text = "$endDay $end 收工"
            }
            ShiftPhase.AFTER_WORK -> {
                statusText.text = "已收工"
                countdownLabel.text = "距離收工"
                countdownNote.text = "辛苦晒，聽日 $start 再開工"
            }
        }
        percentView.contentDescription = "今日進度 ${st.percentText}"
        earnedView.contentDescription = "今日已賺 ${ShiftCalculator.formatMoney(earnedTodayCents)}"
        countdownView.contentDescription = "${countdownLabel.text} ${st.countdownText}"

        if (st.phase != lastPhase) {
            lastPhase = st.phase
            applyPhaseStyle(st.phase)
        } else if (ticking && dotPulse?.isPaused == true) {
            dotPulse?.resume()
        }

        // 更新 Page1 每月進度卡
        val mp = CalendarCalculator.computeMonthlyProgress(
            today = today,
            nowMillisOfDay = nowMs,
            templates = templates,
            assignments = assignments,
            freeStartMinute = freeStartMinute,
            freeEndMinute = freeEndMinute,
            freeEffectiveMinutes = freeEffectiveMinutes,
            hourlyRateCents = hourlyRateCents,
        )
        monthlyHeaderRight.text = "${today.monthValue}月 · 共 ${mp.totalScheduledDays} 日"
        monthlyEarnedView.text = ShiftCalculator.formatMoney(mp.earnedCents)
        monthlyTargetText.text = "當月總人工 ${ShiftCalculator.formatMoney(mp.targetEarnedCents)}"
        monthlyWorkedHoursText.text = CalendarCalculator.formatWorkedHours(mp.workedEffectiveMinutes)
        monthlyPercentText.text = mp.percentText
        monthlyProgressBar.setProgress(mp.progress.toFloat())

        monthlyInsightPrimary.text = when {
            mp.totalScheduledDays == 0 -> "未有排更記錄，去「月曆」標記返工日子"
            mp.remainingWorkDays == 0 && mp.remainingEarnedCents == 0L -> "本月排更已全部完成 · 總計 ${ShiftCalculator.formatMoney(mp.targetEarnedCents)}"
            else -> "本月仲要返 ${mp.remainingWorkDays} 日 · 仲差 ${ShiftCalculator.formatMoney(mp.remainingEarnedCents)}"
        }

        val secondaryParts = mutableListOf<String>()
        if (mp.averageDailyEarnedCents > 0L) {
            secondaryParts.add("平均每日 ${ShiftCalculator.formatMoney(mp.averageDailyEarnedCents)}")
        }
        if (mp.currentStreakDays >= 2) {
            secondaryParts.add("連續返工 ${mp.currentStreakDays} 日")
        }
        val nextD = mp.nextWorkDate
        val daysUntil = mp.daysUntilNextWork
        if (nextD != null && daysUntil != null) {
            val nextStr = "${nextD.monthValue}月${nextD.dayOfMonth}日"
            val suffix = if (daysUntil == 1L) "聽日" else "仲有 $daysUntil 日"
            secondaryParts.add("下個返工日：$nextStr（$suffix）")
        }
        monthlyInsightSecondary.text = if (secondaryParts.isEmpty()) {
            "喺「月曆」長按日期即可快速排更"
        } else {
            secondaryParts.joinToString(" · ")
        }
    }

    private fun applyPhaseStyle(phase: ShiftPhase) {
        val dot = statusDot.background as GradientDrawable
        dotPulse?.cancel(); dotPulse = null
        statusDot.alpha = 1f
        when (phase) {
            ShiftPhase.WORKING -> {
                dot.setColor(Palette.INK)
                dotPulse = ObjectAnimator.ofFloat(statusDot, View.ALPHA, 1f, 0.25f).apply {
                    duration = 1100
                    repeatMode = ValueAnimator.REVERSE
                    repeatCount = ValueAnimator.INFINITE
                    start()
                }
            }
            ShiftPhase.BEFORE_WORK -> dot.setColor(Palette.SOFT)
            ShiftPhase.AFTER_WORK -> dot.setColor(Palette.MUTED)
        }
        val mainColor = if (phase == ShiftPhase.BEFORE_WORK) Palette.MUTED else Palette.INK
        percentView.setColors(mainColor, Palette.MUTED)
        earnedView.setColors(mainColor, mainColor)
    }

    // ---------------------------------------------------------------- Page 2 data & actions

    private fun refreshCalendarPage() {
        val today = LocalDate.now()
        val ym = displayedMonth
        val label = "${ym.year}年${ym.monthValue}月"
        monthTitleText.text = label
        statMonthLabel.text = label
        jumpTodayBtn.visibility = if (ym == YearMonth.from(today)) View.INVISIBLE else View.VISIBLE

        calendarGrid.setData(ym, today, templates, assignments, hourlyRateCents)

        val stats = CalendarCalculator.computeMonthStats(ym, templates, assignments, hourlyRateCents)
        statDaysValue.text = "${stats.workDays} 日"
        statShiftHoursValue.text = CalendarCalculator.formatDuration(stats.totalShiftMinutes)
        statEffHoursValue.text = CalendarCalculator.formatDuration(stats.totalEffectiveMinutes)
        statWageValue.text = ShiftCalculator.formatMoney(stats.totalEarnedCents)

        val byId = templates.associateBy { it.id }
        val streak = CalendarCalculator.computeStreak(today, byId, assignments)
        val nextWork = CalendarCalculator.findNextWorkDate(today, byId, assignments)
        val extraParts = mutableListOf<String>()
        if (stats.workDays > 0) {
            extraParts.add("平均每日 ${ShiftCalculator.formatMoney(stats.averageDailyEarnedCents)}")
        }
        if (streak >= 1) {
            extraParts.add("連續返工 $streak 日")
        }
        if (nextWork != null) {
            val diff = java.time.temporal.ChronoUnit.DAYS.between(today, nextWork)
            extraParts.add("下個返工日：${nextWork.monthValue}月${nextWork.dayOfMonth}日（仲有 $diff 日）")
        }
        statExtraSummary.text = if (extraParts.isEmpty()) {
            "本月未有指派返工日，長按月曆格仔即可快速標記。"
        } else {
            extraParts.joinToString(" · ")
        }

        renderTemplatesList()
    }

    private fun renderTemplatesList() {
        templatesContainer.removeAllViews()
        if (templates.isEmpty()) {
            templatesContainer.addView(
                text("未有返工時段，撳右上角「＋ 新增時段」建立。", 13f, Palette.SOFT).apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(8), dp(18), dp(8), dp(18))
                },
                lpFull(),
            )
            return
        }

        templates.forEachIndexed { idx, tpl ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(12), dp(12), dp(12))
                background = rounded(Palette.BG, Palette.LINE, 16f)
                isClickable = true
                isFocusable = true
                setOnClickListener { openEditTemplateDialog(tpl) }
            }
            val dot = View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Palette.templateColor(tpl.colorIndex))
                }
            }
            row.addView(dot, LinearLayout.LayoutParams(dp(10), dp(10)).apply { rightMargin = dp(11) })

            val mid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            mid.addView(
                text(tpl.title, 15f, Palette.INK, medium).apply {
                    setSingleLine(true)
                    ellipsize = TextUtils.TruncateAt.END
                },
                lpFull(),
            )
            mid.addView(
                text("${tpl.rangeText} · 有效 ${CalendarCalculator.formatDuration(tpl.effectiveMinutes)}", 12f, Palette.MUTED).apply {
                    setSingleLine(true)
                    ellipsize = TextUtils.TruncateAt.END
                },
                lpFull(top = 3),
            )
            row.addView(mid, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(8) })

            row.addView(
                text(tpl.dailyEarnedText(hourlyRateCents), 16f, Palette.INK, displayFont).apply { setSingleLine(true) },
                LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(6) },
            )
            row.addView(text("›", 16f, Palette.SOFT, medium))

            templatesContainer.addView(
                row,
                lpFull(top = if (idx == 0) 0 else 8),
            )
        }
    }

    private fun openHourlyRateDialog() {
        hourlyRateDialog.show(hourlyRateCents) { newRateCents ->
            hourlyRateCents = newRateCents
            store.hourlyRateCents = newRateCents
            settingsRateBtn.text = "時薪 ${ShiftCalculator.formatHourlyRate(hourlyRateCents)} ›"
            updateTimeTexts(currentTodayConfig())
            refreshCalendarPage()
            refresh()
        }
    }

    private fun openCreateTemplateDialog() {
        val nextColor = store.nextColorIndex(templates)
        templateDialog.show(
            existing = null,
            defaultStart = freeStartMinute,
            defaultEnd = freeEndMinute,
            defaultColorIndex = nextColor,
            assignedDayCount = 0,
            hourlyRateCents = hourlyRateCents,
            onSave = { title, start, end, eff, colorIdx ->
                val id = store.allocateTemplateId(templates)
                templates.add(ShiftTemplate(id, title, start, end, eff, colorIdx))
                store.saveTemplates(templates)
                refreshCalendarPage()
                refresh()
            },
        )
    }

    private fun openEditTemplateDialog(tpl: ShiftTemplate) {
        val assignedCount = assignments.values.count { it == tpl.id }
        templateDialog.show(
            existing = tpl,
            defaultStart = tpl.startMinute,
            defaultEnd = tpl.endMinute,
            defaultColorIndex = tpl.colorIndex,
            assignedDayCount = assignedCount,
            hourlyRateCents = hourlyRateCents,
            onSave = { title, start, end, eff, colorIdx ->
                val idx = templates.indexOfFirst { it.id == tpl.id }
                if (idx >= 0) {
                    templates[idx] = tpl.copy(
                        title = title,
                        startMinute = start,
                        endMinute = end,
                        effectiveMinutes = eff,
                        colorIndex = colorIdx,
                    )
                    store.saveTemplates(templates)
                    syncPage1SettingsFromToday(animateWheel = false)
                    refreshCalendarPage()
                    refresh()
                }
            },
            onDelete = { templateId ->
                val (newTpls, newAssigns) = CalendarCalculator.deleteTemplate(templates, assignments, templateId)
                templates = newTpls.toMutableList()
                assignments = LinkedHashMap(newAssigns)
                store.saveTemplates(templates)
                store.saveAssignments(assignments)
                syncPage1SettingsFromToday(animateWheel = false)
                refreshCalendarPage()
                refresh()
            },
        )
    }

    private fun assignTemplateToDate(date: LocalDate, templateId: Long) {
        if (templates.none { it.id == templateId }) return
        assignments[CalendarCalculator.dateKey(date)] = templateId
        store.saveAssignments(assignments)
        if (date == LocalDate.now()) {
            syncPage1SettingsFromToday(animateWheel = false)
        }
        refreshCalendarPage()
        refresh()
    }

    private fun clearAssignmentForDate(date: LocalDate) {
        val removed = assignments.remove(CalendarCalculator.dateKey(date))
        if (removed != null) {
            store.saveAssignments(assignments)
            if (date == LocalDate.now()) {
                syncPage1SettingsFromToday(animateWheel = false)
            }
            refreshCalendarPage()
            refresh()
        }
    }

    // ---------------------------------------------------------------- helpers

    private fun card(hero: Boolean): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = if (hero) {
            GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Palette.SURFACE, 0xFFFCFCFD.toInt())).apply {
                cornerRadius = dpf(28f); setStroke(dp(1), Palette.LINE)
            }
        } else rounded(Palette.SURFACE, Palette.LINE, 28f)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            elevation = dpf(if (hero) 10f else 6f)
            outlineAmbientShadowColor = 0x14081020
            outlineSpotShadowColor = 0x1A081020
        } else {
            elevation = dpf(1.5f)
        }
    }

    private fun rounded(fill: Int, stroke: Int, radiusDp: Float) = GradientDrawable().apply {
        setColor(fill); cornerRadius = dpf(radiusDp); setStroke(dp(1), stroke)
    }

    private fun pill(fill: Int, stroke: Int) = rounded(fill, stroke, 100f)

    private fun text(s: String, sp: Float, color: Int, tf: Typeface = regular) = TextView(this).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        setTextColor(color)
        typeface = tf
        includeFontPadding = false
    }

    private fun lp(top: Int = 0) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
    ).apply { topMargin = dp(top) }

    private fun lpFull(top: Int = 0) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
    ).apply { topMargin = dp(top) }

    private fun dp(v: Int) = (v * resources.displayMetrics.density + 0.5f).toInt()
    private fun dpf(v: Float) = v * resources.displayMetrics.density

    /** 底部導航列極簡線條圖示（零外部 drawable 依賴） */
    private class NavIconView(context: Context, private val kind: Kind) : View(context) {
        enum class Kind { TODAY, CALENDAR }

        private val d = resources.displayMetrics.density
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.7f * d
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = Palette.SOFT
        }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Palette.SOFT
        }
        private val rect = RectF()

        fun setActive(active: Boolean) {
            val c = if (active) Palette.INK else Palette.SOFT
            stroke.color = c
            fill.color = c
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            when (kind) {
                Kind.TODAY -> {
                    val cx = w / 2f
                    val cy = h / 2f
                    val r = minOf(w, h) * 0.40f
                    canvas.drawCircle(cx, cy, r, stroke)
                    canvas.drawLine(cx, cy, cx, cy - r * 0.52f, stroke)
                    canvas.drawLine(cx, cy, cx + r * 0.40f, cy + r * 0.16f, stroke)
                }
                Kind.CALENDAR -> {
                    val pad = 2f * d
                    rect.set(pad, pad + 2f * d, w - pad, h - pad)
                    canvas.drawRoundRect(rect, 3f * d, 3f * d, stroke)
                    // 頂部掛耳
                    canvas.drawLine(w * 0.33f, pad, w * 0.33f, pad + 3.8f * d, stroke)
                    canvas.drawLine(w * 0.67f, pad, w * 0.67f, pad + 3.8f * d, stroke)
                    // 橫線
                    val lineY = pad + 6.5f * d
                    canvas.drawLine(pad, lineY, w - pad, lineY, stroke)
                    // 兩個小圓點
                    val dotY = (lineY + (h - pad)) / 2f
                    canvas.drawCircle(w * 0.35f, dotY, 1.3f * d, fill)
                    canvas.drawCircle(w * 0.65f, dotY, 1.3f * d, fill)
                }
            }
        }
    }

    companion object {
        private val DATE_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("M月d日 EEEE", Locale.TRADITIONAL_CHINESE)
    }
}
