package com.lapoxa.workcountdown

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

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

private fun pass(msg: String) {
    println("[PASS] $msg")
    passed++
}

private fun m(h: Int, min: Int = 0) = ShiftCalculator.minuteOf(h, min)

fun main() {
    println("=== CalendarCalculator 邊界測試 ===")

    // 1. 範本人工：有效 11h -> $748.00；有效 11.5h -> $782.00；跨夜時段長度
    val tpl11h = ShiftTemplate(1L, "全日更", m(9), m(21), 11 * 60, 0)
    assertEq("11h duration", 12 * 60, tpl11h.durationMinutes)
    assertEq("11h daily cents", 74800L, tpl11h.dailyEarnedCents)
    assertEq("11h daily text", "\$748.00", tpl11h.dailyEarnedText)
    assertFalse("11h overnight", tpl11h.isOvernight)

    val tpl11h30 = ShiftTemplate(2L, "長更", m(9), m(21, 30), 11 * 60 + 30, 1)
    assertEq("11.5h daily cents", 78200L, tpl11h30.dailyEarnedCents)
    assertEq("11.5h daily text", "\$782.00", tpl11h30.dailyEarnedText)

    val tplNight = ShiftTemplate(3L, "通宵更", m(22), m(6), 7 * 60 + 30, 2)
    assertEq("overnight duration", 8 * 60, tplNight.durationMinutes)
    assertTrue("overnight flag", tplNight.isOvernight)
    assertTrue("overnight rangeText", tplNight.rangeText.contains("翌日"))
    assertEq("overnight 7.5h cents", 51000L, tplNight.dailyEarnedCents)
    pass("template wages & overnight: 11h=$748.00, 11.5h=$782.00, 22:00-06:00=8h")

    // 2. 有效時段邊界（0、大過時段長度、超過 1440 clamp、空標題正規化）
    assertEq("eff 0 cents", 0L, CalendarCalculator.dailyEarnedCents(0))
    assertEq("eff negative clamp", 0L, CalendarCalculator.dailyEarnedCents(-30))
    assertEq("eff > duration allowed", 68000L, ShiftTemplate(4L, "雙薪", m(9), m(17), 10 * 60, 0).dailyEarnedCents)
    assertEq("eff > 1440 clamp", 163200L, CalendarCalculator.dailyEarnedCents(2000))
    assertEq("normalize blank title", "返工", CalendarCalculator.normalizeTitle("   "))
    assertEq("normalize null title", "返工", CalendarCalculator.normalizeTitle(null))
    assertEq("normalize trim title", "早更", CalendarCalculator.normalizeTitle(" 早更 "))
    pass("effective bounds (0, >duration, >1440 clamp) & title normalization")

    // 3. 有效時段進度攤分：0% / 50% / 100%
    val dur12hMs = 12L * 3_600_000L
    assertEq("prorate 0%", 0L, CalendarCalculator.earnedCentsByEffective(0L, dur12hMs, 11 * 60))
    assertEq("prorate 50%", 37400L, CalendarCalculator.earnedCentsByEffective(dur12hMs / 2L, dur12hMs, 11 * 60))
    assertEq("prorate 100%", 74800L, CalendarCalculator.earnedCentsByEffective(dur12hMs, dur12hMs, 11 * 60))
    assertEq("prorate over 100% clamped", 74800L, CalendarCalculator.earnedCentsByEffective(dur12hMs * 2L, dur12hMs, 11 * 60))
    pass("effective proration (12h shift / 11h eff): 0%=$0.00, 50%=$374.00, 100%=$748.00")

    // 4. 有效 = 全更長度時，同舊公式 ShiftCalculator.earnedCents 完全一致（零誤差）
    val testShifts = listOf(
        Pair(m(9), m(18)),       // 9h (540m)
        Pair(m(9), m(21)),       // 12h (720m)
        Pair(m(22), m(6)),       // 8h overnight
        Pair(m(23, 59), m(0)),   // 1m edge case (not divisible by 3)
        Pair(m(9), m(9)),        // 24h (1440m)
    )
    for ((s, e) in testShifts) {
        val durMin = ShiftCalculator.durationMinutes(s, e)
        val totalMs = durMin * 60_000L
        val sampleElapsed = listOf(0L, 1_000L, 52_000L, 53_000L, totalMs / 3L, totalMs / 2L, totalMs - 1_000L, totalMs)
        for (el in sampleElapsed) {
            val clamped = el.coerceIn(0L, totalMs)
            val legacy = ShiftCalculator.earnedCents(clamped)
            val effectiveFormula = CalendarCalculator.earnedCentsByEffective(clamped, totalMs, durMin)
            assertEq("parity dur=$durMin el=$clamped", legacy, effectiveFormula)
        }
    }
    pass("exact parity with legacy earnedCents when effective == full duration (0-cent diff)")

    // 5. 當月統計（日數、時段時數、有效時數、總人工、平均每日、跨月隔離）
    val ym = YearMonth.of(2026, 12)
    val templates = listOf(tpl11h, tplNight)
    val assignments = mutableMapOf(
        "2026-11-30" to 1L, // 上月，唔計入 12 月
        "2026-12-01" to 1L, // 12h shift, 11h eff, $748
        "2026-12-02" to 1L, // 12h shift, 11h eff, $748
        "2026-12-03" to 3L, // 8h shift, 7.5h eff, $510
        "2026-12-05" to 999L, // 無效範本 ID，應安全忽略
        "2027-01-01" to 1L, // 下月，唔計入 12 月
    )
    val stats = CalendarCalculator.computeMonthStats(ym, templates, assignments)
    assertEq("month workDays", 3, stats.workDays)
    assertEq("month shiftMinutes", 12 * 60 + 12 * 60 + 8 * 60, stats.totalShiftMinutes)
    assertEq("month effectiveMinutes", 11 * 60 + 11 * 60 + 450, stats.totalEffectiveMinutes)
    assertEq("month totalEarnedCents", 74800L + 74800L + 51000L, stats.totalEarnedCents)
    assertEq("month avgDaily", (74800L + 74800L + 51000L) / 3L, stats.averageDailyEarnedCents)
    pass("month stats: 3 days, 32h shift, 29.5h eff, $2,006.00 (cross-month isolated)")

    // 6. 本月已賺：過去日全額 + 今日指派實時進度（50%） + 未來日唔計
    val today = LocalDate.of(2026, 12, 2)
    val nowAt1500 = 15L * 3_600_000L // 09:00-21:00 @ 15:00 = 50%
    val mpAssigned = CalendarCalculator.computeMonthlyProgress(
        today = today,
        nowMillisOfDay = nowAt1500,
        templates = templates,
        assignments = assignments,
        freeStartMinute = m(9),
        freeEndMinute = m(18),
        freeEffectiveMinutes = 9 * 60,
    )
    // Past: Dec 1 ($748). Today: Dec 2 assigned tpl11h @ 50% ($374). Future: Dec 3 ($510, target only).
    assertTrue("todayAssigned", mpAssigned.todayAssigned)
    assertEq("assigned monthly earned", 74800L + 37400L, mpAssigned.earnedCents)
    assertEq("assigned monthly target", 74800L + 74800L + 51000L, mpAssigned.targetEarnedCents)
    assertEq("assigned worked eff hours", "16.5 小時", CalendarCalculator.formatWorkedHours(mpAssigned.workedEffectiveMinutes))
    assertEq("assigned totalScheduledDays", 3, mpAssigned.totalScheduledDays)
    assertEq("assigned remainingWorkDays", 2, mpAssigned.remainingWorkDays) // Dec 2 (working) + Dec 3 (future)
    assertTrue("assigned progress <= 1", mpAssigned.progress in 0.0..1.0)
    pass("monthly progress (today assigned @ 50%): earned=$1,122.00 / $2,006.00, 16.5h, 2 days left")

    // 7. 本月已賺：今日無指派自由設定，分子同分母一致，進度永唔超 100%
    val freeAssignments = mapOf(
        "2026-12-01" to 1L, // past $748
        "2026-12-10" to 1L, // future $748
    )
    val mpFreeMid = CalendarCalculator.computeMonthlyProgress(
        today = LocalDate.of(2026, 12, 2),
        nowMillisOfDay = 13L * 3_600_000L, // 09:00-18:00 @ 13:00 (4h/9h)
        templates = templates,
        assignments = freeAssignments,
        freeStartMinute = m(9),
        freeEndMinute = m(18),
        freeEffectiveMinutes = 9 * 60, // $612 full day
    )
    assertFalse("free todayAssigned", mpFreeMid.todayAssigned)
    assertEq("free monthly earned", 74800L + 27200L, mpFreeMid.earnedCents)
    assertEq("free monthly target includes today full", 74800L + 61200L + 74800L, mpFreeMid.targetEarnedCents)
    assertTrue("free progress <= 1", mpFreeMid.progress <= 1.0)

    // 今日已收工、又無任何未來日子時，剛好 100.0% 唔會超 100%
    val mpFreeOnlyTodayDone = CalendarCalculator.computeMonthlyProgress(
        today = LocalDate.of(2026, 12, 2),
        nowMillisOfDay = 20L * 3_600_000L, // after 18:00 -> 100%
        templates = templates,
        assignments = emptyMap(),
        freeStartMinute = m(9),
        freeEndMinute = m(18),
        freeEffectiveMinutes = 9 * 60,
    )
    assertEq("only today done earned", 61200L, mpFreeOnlyTodayDone.earnedCents)
    assertEq("only today done target", 61200L, mpFreeOnlyTodayDone.targetEarnedCents)
    assertEq("only today done percent", "100.0%", mpFreeOnlyTodayDone.percentText)
    assertEq("only today done remaining days", 0, mpFreeOnlyTodayDone.remainingWorkDays)
    pass("monthly progress (today free mode): numerator & denominator aligned, capped at 100.0%")

    // 8. 清除指派後統計變；刪除範本後指派一併清除
    val afterClear = assignments.toMutableMap().apply { remove("2026-12-01") }
    val statsAfterClear = CalendarCalculator.computeMonthStats(ym, templates, afterClear)
    assertEq("after clear days", 2, statsAfterClear.workDays)
    assertEq("after clear earned", 74800L + 51000L, statsAfterClear.totalEarnedCents)

    val (remTpls, remAssigns) = CalendarCalculator.deleteTemplate(templates, assignments, 1L)
    assertEq("remaining templates count", 1, remTpls.size)
    assertEq("remaining template id", 3L, remTpls[0].id)
    assertFalse("deleted template date removed 12-01", remAssigns.containsKey("2026-12-01"))
    assertFalse("deleted template date removed 12-02", remAssigns.containsKey("2026-12-02"))
    assertFalse("deleted template date removed 11-30", remAssigns.containsKey("2026-11-30"))
    assertTrue("other template date kept 12-03", remAssigns["2026-12-03"] == 3L)
    val statsAfterDelete = CalendarCalculator.computeMonthStats(ym, remTpls, remAssigns)
    assertEq("stats after delete days", 1, statsAfterDelete.workDays)
    assertEq("stats after delete earned", 51000L, statsAfterDelete.totalEarnedCents)
    pass("clear assignment & delete template cascade cleanup verified")

    // 9. 連續返工日數（含跨月）與下一個返工日（含跨月）
    val byId = templates.associateBy { it.id }
    // assignments 有 2026-11-30, 2026-12-01, 2026-12-02 -> 截至 12-02 連續 3 日
    assertEq("streak cross-month 3d", 3, CalendarCalculator.computeStreak(LocalDate.of(2026, 12, 2), byId, assignments))
    assertEq("streak unassigned today 0d", 0, CalendarCalculator.computeStreak(LocalDate.of(2026, 12, 4), byId, assignments))
    assertEq("next work date in-month", LocalDate.of(2026, 12, 3), CalendarCalculator.findNextWorkDate(LocalDate.of(2026, 12, 2), byId, assignments))
    assertEq("next work date cross-month", LocalDate.of(2027, 1, 1), CalendarCalculator.findNextWorkDate(LocalDate.of(2026, 12, 10), byId, assignments))
    assertEq("next work date none", null, CalendarCalculator.findNextWorkDate(LocalDate.of(2027, 1, 1), byId, assignments))
    pass("streak (cross-month 3d / 0d) & next work date (in-month / cross-month / none)")

    // 10. 月曆 6x7 格仔生成（星期一開頭）與格式化輔助
    val grid = CalendarCalculator.buildMonthGrid(YearMonth.of(2026, 12))
    assertEq("grid size 42", 42, grid.size)
    assertEq("grid starts Monday", DayOfWeek.MONDAY, grid.first().dayOfWeek)
    assertEq("grid ends Sunday", DayOfWeek.SUNDAY, grid.last().dayOfWeek)
    assertTrue("grid contains Dec 1", grid.contains(LocalDate.of(2026, 12, 1)))
    assertTrue("grid contains Dec 31", grid.contains(LocalDate.of(2026, 12, 31)))

    assertEq("formatDuration 660", "11 小時", CalendarCalculator.formatDuration(660))
    assertEq("formatDuration 690", "11.5 小時", CalendarCalculator.formatDuration(690))
    assertEq("formatDuration 675", "11 小時 15 分", CalendarCalculator.formatDuration(675))
    assertEq("formatDurationClock 1440", "24:00", CalendarCalculator.formatDurationClock(1440))
    assertEq("formatCompactMoney 74800", "\$748", CalendarCalculator.formatCompactMoney(74800L))
    assertEq("formatCompactMoney 74850", "\$748.5", CalendarCalculator.formatCompactMoney(74850L))
    assertEq("formatCompactMoney 74825", "\$748.25", CalendarCalculator.formatCompactMoney(74825L))
    pass("6x7 Monday-first month grid & formatting helpers")

    // 11. 自訂時薪（$75.50 = 7550 cents）：範本人工、有效攤分、同 ShiftCalculator 零誤差、月統計、每月進度
    val rate7550 = 7550L
    assertEq("custom 75.50 11h cents", 83050L, tpl11h.dailyEarnedCents(rate7550))
    assertEq("custom 75.50 11h text", "\$830.50", tpl11h.dailyEarnedText(rate7550))
    assertEq("custom 75.50 11.5h cents", 86825L, tpl11h30.dailyEarnedCents(rate7550))
    assertEq("custom 75.50 11.5h text", "\$868.25", tpl11h30.dailyEarnedText(rate7550))
    assertEq("custom 75.50 7.5h cents", 56625L, tplNight.dailyEarnedCents(rate7550))
    assertEq("custom 75.50 compact 83050", "\$830.5", CalendarCalculator.formatCompactMoney(83050L))
    assertEq("custom 75.50 compact 86825", "\$868.25", CalendarCalculator.formatCompactMoney(86825L))

    assertEq("custom 75.50 prorate 0%", 0L, CalendarCalculator.earnedCentsByEffective(0L, dur12hMs, 11 * 60, rate7550))
    assertEq("custom 75.50 prorate 50%", 41525L, CalendarCalculator.earnedCentsByEffective(dur12hMs / 2L, dur12hMs, 11 * 60, rate7550))
    assertEq("custom 75.50 prorate 100%", 83050L, CalendarCalculator.earnedCentsByEffective(dur12hMs, dur12hMs, 11 * 60, rate7550))

    // 有效 = 全更長度時，自訂時薪 $75.50 同 ShiftCalculator.earnedCents 零誤差
    for ((s, e) in testShifts) {
        val durMin = ShiftCalculator.durationMinutes(s, e)
        val totalMs = durMin * 60_000L
        for (el in listOf(0L, 1_000L, 53_000L, totalMs / 3L, totalMs / 2L, totalMs)) {
            val clamped = el.coerceIn(0L, totalMs)
            assertEq(
                "custom parity dur=$durMin el=$clamped",
                ShiftCalculator.earnedCents(clamped, rate7550),
                CalendarCalculator.earnedCentsByEffective(clamped, totalMs, durMin, rate7550),
            )
        }
    }
    // 上限時薪 $100,000 × 24h 無溢位
    assertEq(
        "max rate 24h effective no overflow",
        240_000_000L,
        CalendarCalculator.earnedCentsByEffective(ShiftCalculator.MILLIS_PER_DAY, ShiftCalculator.MILLIS_PER_DAY, 1440, ShiftCalculator.MAX_HOURLY_RATE_CENTS),
    )

    // 自訂時薪 $75.50 當月統計
    val customStats = CalendarCalculator.computeMonthStats(ym, templates, assignments, rate7550)
    assertEq("custom month workDays", 3, customStats.workDays)
    assertEq("custom month totalEarnedCents", 83050L + 83050L + 56625L, customStats.totalEarnedCents)
    assertEq("custom month avgDaily", (83050L + 83050L + 56625L) / 3L, customStats.averageDailyEarnedCents)

    // 自訂時薪 $75.50 每月進度（指派模式 + 自由模式）
    val customMpAssigned = CalendarCalculator.computeMonthlyProgress(
        today = today,
        nowMillisOfDay = nowAt1500,
        templates = templates,
        assignments = assignments,
        freeStartMinute = m(9),
        freeEndMinute = m(18),
        freeEffectiveMinutes = 9 * 60,
        hourlyRateCents = rate7550,
    )
    assertEq("custom assigned earned", 83050L + 41525L, customMpAssigned.earnedCents)
    assertEq("custom assigned target", 83050L + 83050L + 56625L, customMpAssigned.targetEarnedCents)
    assertEq("custom assigned remaining", (83050L + 83050L + 56625L) - (83050L + 41525L), customMpAssigned.remainingEarnedCents)
    assertTrue("custom assigned progress <= 1", customMpAssigned.progress in 0.0..1.0)

    val customMpFree = CalendarCalculator.computeMonthlyProgress(
        today = LocalDate.of(2026, 12, 2),
        nowMillisOfDay = 13L * 3_600_000L, // 4h / 9h
        templates = templates,
        assignments = freeAssignments,
        freeStartMinute = m(9),
        freeEndMinute = m(18),
        freeEffectiveMinutes = 9 * 60,
        hourlyRateCents = rate7550,
    )
    assertEq("custom free todayEarned", 30200L, customMpFree.todayEarnedCents)
    assertEq("custom free todayTotal", 67950L, customMpFree.todayTotalEarnedCents)
    assertEq("custom free monthly earned", 83050L + 30200L, customMpFree.earnedCents)
    assertEq("custom free monthly target", 83050L + 67950L + 83050L, customMpFree.targetEarnedCents)
    pass("custom hourly rate (\$75.50): templates, proration parity, month stats & monthly progress")

    println("=== ALL $passed CALENDAR CHECKS PASSED ===")
}
