package com.lapoxa.workcountdown

import java.util.Locale

private var passed = 0

private fun assertEq(label: String, expected: Any?, actual: Any?) {
    if (expected != actual) {
        throw AssertionError("$label: expected <$expected>, actual <$actual>")
    }
}

private fun assertTrue(label: String, condition: Boolean) {
    if (!condition) throw AssertionError("$label: expected true, actual false")
}

private fun assertFalse(label: String, condition: Boolean) {
    if (condition) throw AssertionError("$label: expected false, actual true")
}

private fun m(h: Int, min: Int = 0) = ShiftCalculator.minuteOf(h, min)

private fun check(
    name: String,
    start: Int,
    end: Int,
    h: Int,
    min: Int,
    s: Int = 0,
    phase: ShiftPhase,
    percent: String,
    countdown: String,
): ShiftStatus {
    val st = ShiftCalculator.compute(start, end, h, min, s)
    val line = String.format(
        Locale.US,
        "%-34s %s-%s @ %02d:%02d:%02d -> %-11s %6s  %s",
        name,
        ShiftCalculator.formatMinute(start),
        ShiftCalculator.formatMinute(end),
        h,
        min,
        s,
        st.phase,
        st.percentText,
        st.countdownText,
    )
    assertEq("$name phase", phase, st.phase)
    assertEq("$name percent", percent, st.percentText)
    assertEq("$name countdown", countdown, st.countdownText)
    println("[PASS] $line")
    passed++
    return st
}

fun main() {
    println("=== ShiftCalculator 邊界測試 ===")

    // ---- 日更 09:00–18:00 ----
    check("未開工 (日更 07:30)", m(9), m(18), 7, 30, phase = ShiftPhase.BEFORE_WORK, percent = "0.0%", countdown = "01:30:00")
    check("未開工 (開工前 1 秒)", m(9), m(18), 8, 59, 59, phase = ShiftPhase.BEFORE_WORK, percent = "0.0%", countdown = "00:00:01")
    check("返工中 (啱啱 09:00)", m(9), m(18), 9, 0, phase = ShiftPhase.WORKING, percent = "0.0%", countdown = "09:00:00")
    // 13:00 = 4h / 9h = 44.44%
    check("返工中 (日更 13:00)", m(9), m(18), 13, 0, phase = ShiftPhase.WORKING, percent = "44.4%", countdown = "05:00:00")
    // 12:50:33 → 已過 3:50:33 = 13833s / 32400 = 42.69%
    check("返工中 (12:50:33)", m(9), m(18), 12, 50, 33, phase = ShiftPhase.WORKING, percent = "42.6%", countdown = "05:09:27")
    // 唔應該未收工就顯示 100.0%
    check("返工中 (收工前 1 秒)", m(9), m(18), 17, 59, 59, phase = ShiftPhase.WORKING, percent = "99.9%", countdown = "00:00:01")
    check("已收工 (啱啱 18:00)", m(9), m(18), 18, 0, phase = ShiftPhase.AFTER_WORK, percent = "100.0%", countdown = "00:00:00")
    check("已收工 (日更 21:15)", m(9), m(18), 21, 15, phase = ShiftPhase.AFTER_WORK, percent = "100.0%", countdown = "00:00:00")

    // ---- 跨夜更 22:00–06:00 ----
    // 尋日 22:00 開工，02:00 已過 4h / 8h = 50%
    val overnight0200 = check("跨夜更進行中 (02:00)", m(22), m(6), 2, 0, phase = ShiftPhase.WORKING, percent = "50.0%", countdown = "04:00:00")
    assertTrue("跨夜 02:00 fromYesterday", overnight0200.fromYesterday)

    check("跨夜未開工 (07:00)", m(22), m(6), 7, 0, phase = ShiftPhase.BEFORE_WORK, percent = "0.0%", countdown = "15:00:00")
    // 06:00 尋晚嗰更啱啱完 → 等今晚 22:00
    check("跨夜更啱啱收工 (06:00)", m(22), m(6), 6, 0, phase = ShiftPhase.BEFORE_WORK, percent = "0.0%", countdown = "16:00:00")
    val overnight2300 = check("跨夜更今晚開咗 (23:00)", m(22), m(6), 23, 0, phase = ShiftPhase.WORKING, percent = "12.5%", countdown = "07:00:00")
    assertFalse("跨夜 23:00 fromYesterday", overnight2300.fromYesterday)
    check("跨夜更 00:00", m(22), m(6), 0, 0, phase = ShiftPhase.WORKING, percent = "25.0%", countdown = "06:00:00")

    // ---- 開工 = 收工（24 小時更） ----
    assertEq("duration 09:00-09:00", 24 * 60, ShiftCalculator.durationMinutes(m(9), m(9)))
    check("開工=收工 (09:00-09:00 @ 09:00)", m(9), m(9), 9, 0, phase = ShiftPhase.WORKING, percent = "0.0%", countdown = "24:00:00")
    check("開工=收工 (09:00-09:00 @ 21:00)", m(9), m(9), 21, 0, phase = ShiftPhase.WORKING, percent = "50.0%", countdown = "12:00:00")
    check("開工=收工 (09:00-09:00 @ 08:00)", m(9), m(9), 8, 0, phase = ShiftPhase.WORKING, percent = "95.8%", countdown = "01:00:00")
    check("開工=收工 (00:00-00:00 @ 06:00)", m(0), m(0), 6, 0, phase = ShiftPhase.WORKING, percent = "25.0%", countdown = "18:00:00")

    // ---- 其他邊界 ----
    assertEq("duration 09-18", 9 * 60, ShiftCalculator.durationMinutes(m(9), m(18)))
    assertEq("duration 22-06", 8 * 60, ShiftCalculator.durationMinutes(m(22), m(6)))
    assertEq("duration 23:59-00:00", 1, ShiftCalculator.durationMinutes(m(23, 59), m(0)))
    println("[PASS] duration modulo: 09-18=540, 22-06=480, 23:59-00:00=1, 09-09=1440")
    passed++

    // 18:00–00:00：23:59:59 仲返緊；00:00 屬「未開工」
    check("18:00-00:00 @ 23:59:59", m(18), m(0), 23, 59, 59, phase = ShiftPhase.WORKING, percent = "99.9%", countdown = "00:00:01")
    check("18:00-00:00 @ 00:00", m(18), m(0), 0, 0, phase = ShiftPhase.BEFORE_WORK, percent = "0.0%", countdown = "18:00:00")

    // 12:59:59.400 → 仲有 0.6 秒到 13:00 開工，向上取整顯示 00:00:01
    val ms = ((12 * 60 + 59) * 60 + 59) * 1000L + 400
    val subSec = ShiftCalculator.compute(m(13), m(18), ms)
    assertEq("sub-second phase", ShiftPhase.BEFORE_WORK, subSec.phase)
    assertEq("sub-second countdown", "00:00:01", subSec.countdownText)
    println("[PASS] sub-second ceil: 12:59:59.400 before 13:00 -> ${subSec.countdownText}")
    passed++

    assertEq("formatPercent 0.4271", "42.7%", ShiftCalculator.formatPercent(0.4271))
    assertEq("formatPercent 1.0", "100.0%", ShiftCalculator.formatPercent(1.0))
    assertEq("formatPercent 0.0", "0.0%", ShiftCalculator.formatPercent(0.0))
    assertEq("formatHms 86400", "24:00:00", ShiftCalculator.formatHms(86400))
    assertEq("formatHms -5", "00:00:00", ShiftCalculator.formatHms(-5))
    println("[PASS] formatting: 42.7%, 100.0%, 0.0%, 24:00:00, 00:00:00")
    passed++

    // ---- 時薪統計 (HK$68/hr) ----
    // 未開工 09:00-18:00 @07:30 -> $0.00
    val wBefore = ShiftCalculator.compute(m(9), m(18), 7, 30)
    assertEq("wage before elapsed", 0L, wBefore.elapsedMillis)
    assertEq("wage before cents", 0L, wBefore.earnedCents)
    assertEq("wage before text", "\$0.00", wBefore.earnedText)
    assertEq("wage 9h total", "\$612.00", wBefore.totalEarnedText)
    println("[PASS] wage before work 09:00-18:00 @07:30 -> ${wBefore.earnedText} (total ${wBefore.totalEarnedText})")
    passed++

    // 返工中 09:00-18:00 @09:30 -> $34.00; @13:00 -> $272.00
    val wHalfHour = ShiftCalculator.compute(m(9), m(18), 9, 30)
    assertEq("wage 09:30 elapsed", 1_800_000L, wHalfHour.elapsedMillis)
    assertEq("wage 09:30 text", "\$34.00", wHalfHour.earnedText)
    val wFourHours = ShiftCalculator.compute(m(9), m(18), 13, 0)
    assertEq("wage 13:00 elapsed", 14_400_000L, wFourHours.elapsedMillis)
    assertEq("wage 13:00 text", "\$272.00", wFourHours.earnedText)
    println("[PASS] wage working 09:00-18:00 @09:30 -> ${wHalfHour.earnedText}, @13:00 -> ${wFourHours.earnedText}")
    passed++

    // 返工 1 秒 @09:00:01 -> $0.01 (向下取整); 53 秒 -> $1.00
    val w1s = ShiftCalculator.compute(m(9), m(18), 9, 0, 1)
    assertEq("wage 1s cents", 1L, w1s.earnedCents)
    assertEq("wage 1s text", "\$0.01", w1s.earnedText)
    val w52s = ShiftCalculator.compute(m(9), m(18), 9, 0, 52)
    assertEq("wage 52s text", "\$0.98", w52s.earnedText)
    val w53s = ShiftCalculator.compute(m(9), m(18), 9, 0, 53)
    assertEq("wage 53s cents", 100L, w53s.earnedCents)
    assertEq("wage 53s text", "\$1.00", w53s.earnedText)
    println("[PASS] wage floor seconds: 1s -> ${w1s.earnedText}, 52s -> ${w52s.earnedText}, 53s -> ${w53s.earnedText}")
    passed++

    // 已收工 @18:00 同 @21:15 -> $612.00 封頂
    val wAfter18 = ShiftCalculator.compute(m(9), m(18), 18, 0)
    val wAfter2115 = ShiftCalculator.compute(m(9), m(18), 21, 15)
    assertEq("wage after 18:00 elapsed", 9L * 3_600_000L, wAfter18.elapsedMillis)
    assertEq("wage after 18:00 text", "\$612.00", wAfter18.earnedText)
    assertEq("wage after 21:15 elapsed", 9L * 3_600_000L, wAfter2115.elapsedMillis)
    assertEq("wage after 21:15 text", "\$612.00", wAfter2115.earnedText)
    println("[PASS] wage capped after work: @18:00 -> ${wAfter18.earnedText}, @21:15 -> ${wAfter2115.earnedText}")
    passed++

    // 跨夜 22:00-06:00 @02:00 -> $272.00 (fromYesterday); @23:00 -> $68.00; @07:00 未開工 -> $0.00
    val wNight02 = ShiftCalculator.compute(m(22), m(6), 2, 0)
    assertTrue("wage night 02:00 fromYesterday", wNight02.fromYesterday)
    assertEq("wage night 02:00 text", "\$272.00", wNight02.earnedText)
    val wNight23 = ShiftCalculator.compute(m(22), m(6), 23, 0)
    assertFalse("wage night 23:00 fromYesterday", wNight23.fromYesterday)
    assertEq("wage night 23:00 text", "\$68.00", wNight23.earnedText)
    val wNight07 = ShiftCalculator.compute(m(22), m(6), 7, 0)
    assertEq("wage night 07:00 phase", ShiftPhase.BEFORE_WORK, wNight07.phase)
    assertEq("wage night 07:00 elapsed", 0L, wNight07.elapsedMillis)
    assertEq("wage night 07:00 text", "\$0.00", wNight07.earnedText)
    println("[PASS] wage overnight 22:00-06:00: @02:00 -> ${wNight02.earnedText}, @23:00 -> ${wNight23.earnedText}, @07:00 -> ${wNight07.earnedText}")
    passed++

    // 全日預計：12 小時更 $816.00；24 小時更 $1,632.00 (千分位)
    val w12h = ShiftCalculator.compute(m(9), m(21), 9, 0)
    assertEq("wage 12h total cents", 81600L, w12h.totalEarnedCents)
    assertEq("wage 12h total text", "\$816.00", w12h.totalEarnedText)
    val w24h = ShiftCalculator.compute(m(9), m(9), 21, 0)
    assertEq("wage 24h earned text", "\$816.00", w24h.earnedText)
    assertEq("wage 24h total cents", 163200L, w24h.totalEarnedCents)
    assertEq("wage 24h total text", "\$1,632.00", w24h.totalEarnedText)
    println("[PASS] wage total expected: 12h -> ${w12h.totalEarnedText}, 24h -> ${w24h.totalEarnedText}")
    passed++

    // formatMoney 邊界：0 -> $0.00, 5 cents -> $0.05, 千分位同負數保護
    assertEq("formatMoney 0", "\$0.00", ShiftCalculator.formatMoney(0L))
    assertEq("formatMoney 5", "\$0.05", ShiftCalculator.formatMoney(5L))
    assertEq("formatMoney 10", "\$0.10", ShiftCalculator.formatMoney(10L))
    assertEq("formatMoney 99999", "\$999.99", ShiftCalculator.formatMoney(99999L))
    assertEq("formatMoney 100000", "\$1,000.00", ShiftCalculator.formatMoney(100000L))
    assertEq("formatMoney 163200", "\$1,632.00", ShiftCalculator.formatMoney(163200L))
    assertEq("formatMoney negative", "\$0.00", ShiftCalculator.formatMoney(-50L))
    println("[PASS] formatMoney boundaries: 0, 5, 10, 99999, 100000, 163200, -50")
    passed++

    // ---- 自訂時薪計算（例：$75.50 = 7550 cents） ----
    val customRate = 7550L
    val wCustom4h = ShiftCalculator.compute(m(9), m(18), 13, 0)
    assertEq("custom 75.50 4h cents", 30200L, wCustom4h.earnedCents(customRate))
    assertEq("custom 75.50 4h text", "\$302.00", wCustom4h.earnedText(customRate))
    assertEq("custom 75.50 9h total cents", 67950L, wCustom4h.totalEarnedCents(customRate))
    assertEq("custom 75.50 9h total text", "\$679.50", wCustom4h.totalEarnedText(customRate))
    assertEq("custom 75.50 1s cents", 2L, ShiftCalculator.earnedCents(1_000L, customRate))
    val wCustom24h = ShiftCalculator.compute(m(9), m(9), 21, 0)
    assertEq("custom 75.50 24h total text", "\$1,812.00", wCustom24h.totalEarnedText(customRate))
    assertEq("custom max rate 24h no overflow", 240_000_000L, ShiftCalculator.earnedCents(ShiftCalculator.MILLIS_PER_DAY, ShiftCalculator.MAX_HOURLY_RATE_CENTS))
    println("[PASS] custom hourly rate (\$75.50): 4h=\$302.00, 9h=\$679.50, 24h=\$1,812.00, max rate overflow-safe")
    passed++

    // ---- 時薪輸入驗證（正數、小數點後最多兩位、整數 cents 零浮點誤差） ----
    assertEq("parse 68", 6800L, ShiftCalculator.parseHourlyRateCents("68"))
    assertEq("parse trimmed 68", 6800L, ShiftCalculator.parseHourlyRateCents("  68  "))
    assertEq("parse 68.5", 6850L, ShiftCalculator.parseHourlyRateCents("68.5"))
    assertEq("parse 68.50", 6850L, ShiftCalculator.parseHourlyRateCents("68.50"))
    assertEq("parse 75.50", 7550L, ShiftCalculator.parseHourlyRateCents("75.50"))
    assertEq("parse 19.99", 1999L, ShiftCalculator.parseHourlyRateCents("19.99"))
    assertEq("parse 0.5", 50L, ShiftCalculator.parseHourlyRateCents("0.5"))
    assertEq("parse 0.01", 1L, ShiftCalculator.parseHourlyRateCents("0.01"))
    assertEq("parse leading zero 0075.50", 7550L, ShiftCalculator.parseHourlyRateCents("0075.50"))
    assertEq("parse max 100000", 10_000_000L, ShiftCalculator.parseHourlyRateCents("100000"))
    assertEq("parse max 100000.00", 10_000_000L, ShiftCalculator.parseHourlyRateCents("100000.00"))
    println("[PASS] hourly rate valid inputs: 68, 68.5, 68.50, 75.50, 19.99, 0.5, 0.01, 100000.00")
    passed++

    val invalidInputs = listOf(
        "", "   ", "0", "0.0", "0.00",
        "-68", "-0.50", "+68",
        "68.555", "68.000", "0.001",
        "68.", ".5", ".", "68..5", "68.5.0",
        "abc", "\$68", "68,00", "1e2",
        "100000.01", "999999999999",
    )
    for (bad in invalidInputs) {
        val res = ShiftCalculator.validateHourlyRateInput(bad)
        assertFalse("invalid '$bad' isValid", res.isValid)
        assertEq("invalid '$bad' cents null", null, res.cents)
        assertTrue("invalid '$bad' has errorMessage", !res.errorMessage.isNullOrBlank())
    }
    println("[PASS] hourly rate invalid inputs rejected (${invalidInputs.size} cases)")
    passed++

    // ---- 時薪格式化 ----
    assertEq("formatHourlyRate 6800", "\$68", ShiftCalculator.formatHourlyRate(6800L))
    assertEq("formatHourlyRate 7550", "\$75.50", ShiftCalculator.formatHourlyRate(7550L))
    assertEq("formatHourlyRate 6805", "\$68.05", ShiftCalculator.formatHourlyRate(6805L))
    assertEq("formatHourlyRate 100000", "\$1,000", ShiftCalculator.formatHourlyRate(100000L))
    assertEq("formatHourlyRate 100050", "\$1,000.50", ShiftCalculator.formatHourlyRate(100050L))
    assertEq("formatHourlyRateInput 6800", "68", ShiftCalculator.formatHourlyRateInput(6800L))
    assertEq("formatHourlyRateInput 7550", "75.50", ShiftCalculator.formatHourlyRateInput(7550L))
    assertEq("formatHourlyRateInput 6805", "68.05", ShiftCalculator.formatHourlyRateInput(6805L))
    println("[PASS] formatHourlyRate & formatHourlyRateInput verified")
    passed++

    println("=== ALL $passed CHECKS PASSED ===")
}
