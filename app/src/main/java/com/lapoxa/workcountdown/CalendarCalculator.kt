package com.lapoxa.workcountdown

import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * 返工時段範本（純資料模型，唔依賴 Android API）。
 *
 * @property id 唯一識別碼
 * @property title 顯示名稱（空字串會自動正規化成「返工」）
 * @property startMinute 開工時間（當日第幾分鐘，0..1439）
 * @property endMinute 收工時間（當日第幾分鐘，0..1439）
 * @property effectiveMinutes 有效時段（計薪分鐘，0..1440；可自由填寫，唔強制 <= 時段長度）
 * @property colorIndex 顏色索引（對應 Palette.TEMPLATE_COLORS）
 */
data class ShiftTemplate(
    val id: Long,
    val title: String,
    val startMinute: Int,
    val endMinute: Int,
    val effectiveMinutes: Int,
    val colorIndex: Int,
) {
    val durationMinutes: Int get() = ShiftCalculator.durationMinutes(startMinute, endMinute)
    val isOvernight: Boolean get() = ShiftCalculator.isOvernight(startMinute, endMinute)
    val dailyEarnedCents: Long get() = dailyEarnedCents(ShiftCalculator.HOURLY_RATE_CENTS)
    val dailyEarnedText: String get() = dailyEarnedText(ShiftCalculator.HOURLY_RATE_CENTS)

    fun dailyEarnedCents(hourlyRateCents: Long): Long =
        CalendarCalculator.dailyEarnedCents(effectiveMinutes, hourlyRateCents)

    fun dailyEarnedText(hourlyRateCents: Long): String =
        ShiftCalculator.formatMoney(dailyEarnedCents(hourlyRateCents))
    val rangeText: String
        get() {
            val s = ShiftCalculator.formatMinute(startMinute)
            val e = ShiftCalculator.formatMinute(endMinute)
            return if (isOvernight) "$s–翌日 $e" else "$s–$e"
        }
}

/** Page2 當月統計結果 */
data class MonthStats(
    val workDays: Int,
    val totalShiftMinutes: Int,
    val totalEffectiveMinutes: Int,
    val totalEarnedCents: Long,
    val averageDailyEarnedCents: Long,
)

/** Page1 每月進度卡計算結果 */
data class MonthlyProgress(
    val earnedCents: Long,
    val targetEarnedCents: Long,
    val workedEffectiveMinutes: Double,
    val targetEffectiveMinutes: Int,
    val progress: Double,
    val completedPastDays: Int,
    val totalScheduledDays: Int,
    val remainingWorkDays: Int,
    val remainingEarnedCents: Long,
    val averageDailyEarnedCents: Long,
    val currentStreakDays: Int,
    val nextWorkDate: LocalDate?,
    val daysUntilNextWork: Long?,
    val todayAssigned: Boolean,
    val todayEarnedCents: Long,
    val todayTotalEarnedCents: Long,
) {
    val percentText: String get() = ShiftCalculator.formatPercent(progress)
}

/** 今日實際採用嘅班次設定（來自月曆指派或 Page1 自由設定） */
data class EffectiveDayConfig(
    val startMinute: Int,
    val endMinute: Int,
    val effectiveMinutes: Int,
    val assignedTemplate: ShiftTemplate?,
)

/**
 * 純邏輯：月曆計算、有效時段人工攤分、當月統計、本月進度、連續返工日數、下一個返工日。
 * 唔 import android.* 或 org.json.*，方便純 JVM 邊界測試。
 */
object CalendarCalculator {
    const val DEFAULT_TEMPLATE_TITLE = "返工"
    const val MIN_EFFECTIVE_MINUTES = 0
    const val MAX_EFFECTIVE_MINUTES = ShiftCalculator.MINUTES_PER_DAY // 1440
    private val ISO_DATE: DateTimeFormatter = DateTimeFormatter.ISO_LOCAL_DATE

    fun normalizeTitle(raw: String?): String =
        raw?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_TEMPLATE_TITLE

    fun clampEffectiveMinutes(minutes: Int): Int =
        minutes.coerceIn(MIN_EFFECTIVE_MINUTES, MAX_EFFECTIVE_MINUTES)

    fun dateKey(date: LocalDate): String = date.format(ISO_DATE)

    fun parseDateKey(key: String): LocalDate? = try {
        LocalDate.parse(key, ISO_DATE)
    } catch (_: Throwable) {
        null
    }

    /**
     * 當日總人工（仙），整數向下取整：effectiveMinutes * hourlyRateCents / 60。
     */
    fun dailyEarnedCents(
        effectiveMinutes: Int,
        hourlyRateCents: Long = ShiftCalculator.HOURLY_RATE_CENTS,
    ): Long {
        val safe = clampEffectiveMinutes(effectiveMinutes).toLong()
        val safeRate = hourlyRateCents.coerceAtLeast(0L)
        return safe * safeRate / 60L
    }

    /**
     * 按進度攤分已賺人工（仙），整數向下取整。
     * 公式：(elapsedMillis * effectiveMinutes * hourlyRateCents) / (60 * totalMillis)
     *
     * 性質：
     * - 當 effectiveMinutes == durationMinutes（totalMillis = effectiveMinutes * 60_000）時，
     *   簡化後完全等價於 ShiftCalculator.earnedCents(elapsedMillis, hourlyRateCents)（零誤差，唔會差 1 仙）。
     * - 當 elapsedMillis == totalMillis（100%）時，精確等於 dailyEarnedCents(effectiveMinutes, hourlyRateCents)。
     * - 當 elapsedMillis == 0 時為 0。
     * - 時薪上限 $100,000（10_000_000 仙）內唔會 Long 溢位（最大分子 ~1.24e18 << Long.MAX_VALUE 9.22e18）。
     */
    fun earnedCentsByEffective(
        elapsedMillis: Long,
        totalMillis: Long,
        effectiveMinutes: Int,
        hourlyRateCents: Long = ShiftCalculator.HOURLY_RATE_CENTS,
    ): Long {
        if (totalMillis <= 0L) return 0L
        val eff = clampEffectiveMinutes(effectiveMinutes).toLong()
        val safeRate = hourlyRateCents.coerceAtLeast(0L)
        if (eff <= 0L || safeRate <= 0L) return 0L
        val clampedElapsed = elapsedMillis.coerceIn(0L, totalMillis)
        return (clampedElapsed * eff * safeRate) / (60L * totalMillis)
    }

    /**
     * 生成某月份 6 行 x 7 列（42 格）嘅日期列表，星期一開頭。
     */
    fun buildMonthGrid(yearMonth: YearMonth): List<LocalDate> {
        val first = yearMonth.atDay(1)
        val leading = first.dayOfWeek.value - 1 // Monday=1 -> 0, Sunday=7 -> 6
        val start = first.minusDays(leading.toLong())
        return List(42) { start.plusDays(it.toLong()) }
    }

    /**
     * 決定今日應該採用邊組設定：今日有有效指派就跟範本，否則用自由設定。
     */
    fun resolveTodayConfig(
        today: LocalDate,
        templates: List<ShiftTemplate>,
        assignments: Map<String, Long>,
        freeStartMinute: Int,
        freeEndMinute: Int,
        freeEffectiveMinutes: Int,
    ): EffectiveDayConfig {
        val tid = assignments[dateKey(today)]
        val tpl = tid?.let { id -> templates.firstOrNull { it.id == id } }
        return if (tpl != null) {
            EffectiveDayConfig(
                startMinute = tpl.startMinute,
                endMinute = tpl.endMinute,
                effectiveMinutes = clampEffectiveMinutes(tpl.effectiveMinutes),
                assignedTemplate = tpl,
            )
        } else {
            EffectiveDayConfig(
                startMinute = freeStartMinute.coerceIn(0, ShiftCalculator.MINUTES_PER_DAY - 1),
                endMinute = freeEndMinute.coerceIn(0, ShiftCalculator.MINUTES_PER_DAY - 1),
                effectiveMinutes = clampEffectiveMinutes(freeEffectiveMinutes),
                assignedTemplate = null,
            )
        }
    }

    /**
     * 計算指定月份嘅當月統計（只計該月內有有效範本指派嘅日子）。
     */
    fun computeMonthStats(
        yearMonth: YearMonth,
        templates: List<ShiftTemplate>,
        assignments: Map<String, Long>,
        hourlyRateCents: Long = ShiftCalculator.HOURLY_RATE_CENTS,
    ): MonthStats {
        val byId = templates.associateBy { it.id }
        var days = 0
        var shiftMin = 0
        var effMin = 0
        var earned = 0L
        val len = yearMonth.lengthOfMonth()
        for (d in 1..len) {
            val date = yearMonth.atDay(d)
            val tid = assignments[dateKey(date)] ?: continue
            val tpl = byId[tid] ?: continue
            days++
            shiftMin += tpl.durationMinutes
            effMin += clampEffectiveMinutes(tpl.effectiveMinutes)
            earned += tpl.dailyEarnedCents(hourlyRateCents)
        }
        val avg = if (days > 0) earned / days else 0L
        return MonthStats(
            workDays = days,
            totalShiftMinutes = shiftMin,
            totalEffectiveMinutes = effMin,
            totalEarnedCents = earned,
            averageDailyEarnedCents = avg,
        )
    }

    /**
     * 計算 Page1「本月進度」卡片所有數據。
     *
     * 規則：
     * - 過去日子（本月內且 < today）：只計有指派範本嘅日子，全額計入已賺與目標。
     * - 今日（== today）：
     *   - 有指派範本：用該範本計算今日實時進度攤分；目標包含該範本全額。
     *   - 無指派範本（自由設定）：用 Page1 自由設定計算今日實時進度攤分；同時把今日全額加入分母目標，保證進度永唔超過 100%。
     *   - 唔會重複計今日。
     * - 未來日子（本月內且 > today）：唔計入已賺與已返時數；有指派者計入當月目標與剩餘返工日數。
     */
    fun computeMonthlyProgress(
        today: LocalDate,
        nowMillisOfDay: Long,
        templates: List<ShiftTemplate>,
        assignments: Map<String, Long>,
        freeStartMinute: Int,
        freeEndMinute: Int,
        freeEffectiveMinutes: Int,
        hourlyRateCents: Long = ShiftCalculator.HOURLY_RATE_CENTS,
    ): MonthlyProgress {
        val byId = templates.associateBy { it.id }
        val ym = YearMonth.from(today)
        val len = ym.lengthOfMonth()

        var pastEarned = 0L
        var pastEffMinutes = 0
        var pastDays = 0

        var futureTargetEarned = 0L
        var futureEffMinutes = 0
        var futureDays = 0

        var todayTemplate: ShiftTemplate? = null

        for (d in 1..len) {
            val date = ym.atDay(d)
            val tid = assignments[dateKey(date)]
            val tpl = tid?.let { byId[it] }
            when {
                date.isBefore(today) -> {
                    if (tpl != null) {
                        pastDays++
                        pastEarned += tpl.dailyEarnedCents(hourlyRateCents)
                        pastEffMinutes += clampEffectiveMinutes(tpl.effectiveMinutes)
                    }
                }
                date.isEqual(today) -> {
                    todayTemplate = tpl
                }
                else -> {
                    if (tpl != null) {
                        futureDays++
                        futureTargetEarned += tpl.dailyEarnedCents(hourlyRateCents)
                        futureEffMinutes += clampEffectiveMinutes(tpl.effectiveMinutes)
                    }
                }
            }
        }

        val todayAssigned = todayTemplate != null
        val todayStart = todayTemplate?.startMinute ?: freeStartMinute.coerceIn(0, ShiftCalculator.MINUTES_PER_DAY - 1)
        val todayEnd = todayTemplate?.endMinute ?: freeEndMinute.coerceIn(0, ShiftCalculator.MINUTES_PER_DAY - 1)
        val todayEff = clampEffectiveMinutes(todayTemplate?.effectiveMinutes ?: freeEffectiveMinutes)

        val todayStatus = ShiftCalculator.compute(todayStart, todayEnd, nowMillisOfDay)
        val todayTotalMs = todayStatus.totalSeconds * 1000L
        val todayTotalCents = dailyEarnedCents(todayEff, hourlyRateCents)
        val todayEarnedCents = earnedCentsByEffective(todayStatus.elapsedMillis, todayTotalMs, todayEff, hourlyRateCents)
        val todayWorkedEffMin = if (todayTotalMs > 0L) {
            todayEff.toDouble() * todayStatus.elapsedMillis.coerceIn(0L, todayTotalMs).toDouble() / todayTotalMs.toDouble()
        } else {
            0.0
        }

        // 今日無論係指派抑或自由設定都計一次（分子計今日實時、分母計今日全額，避免 >100%）
        val earnedCents = pastEarned + todayEarnedCents
        val targetEarnedCents = pastEarned + todayTotalCents + futureTargetEarned
        val workedEffMin = pastEffMinutes.toDouble() + todayWorkedEffMin
        val targetEffMin = pastEffMinutes + todayEff + futureEffMinutes

        val includeTodayInDays = todayAssigned || todayEff > 0
        val totalScheduledDays = pastDays + (if (includeTodayInDays) 1 else 0) + futureDays
        val todayStillPending = includeTodayInDays && todayStatus.phase != ShiftPhase.AFTER_WORK
        val remainingWorkDays = futureDays + if (todayStillPending) 1 else 0

        val progress = if (targetEarnedCents > 0L) {
            (earnedCents.toDouble() / targetEarnedCents.toDouble()).coerceIn(0.0, 1.0)
        } else {
            0.0
        }
        val remainingEarned = (targetEarnedCents - earnedCents).coerceAtLeast(0L)
        val avgDaily = if (totalScheduledDays > 0) targetEarnedCents / totalScheduledDays else 0L

        val streak = computeStreak(today, byId, assignments)
        val nextDate = findNextWorkDate(today, byId, assignments)
        val daysUntilNext = nextDate?.let { ChronoUnit.DAYS.between(today, it) }

        return MonthlyProgress(
            earnedCents = earnedCents,
            targetEarnedCents = targetEarnedCents,
            workedEffectiveMinutes = workedEffMin,
            targetEffectiveMinutes = targetEffMin,
            progress = progress,
            completedPastDays = pastDays,
            totalScheduledDays = totalScheduledDays,
            remainingWorkDays = remainingWorkDays,
            remainingEarnedCents = remainingEarned,
            averageDailyEarnedCents = avgDaily,
            currentStreakDays = streak,
            nextWorkDate = nextDate,
            daysUntilNextWork = daysUntilNext,
            todayAssigned = todayAssigned,
            todayEarnedCents = todayEarnedCents,
            todayTotalEarnedCents = todayTotalCents,
        )
    }

    /**
     * 計算截至 today（含 today）嘅連續指派返工日數。
     * 若今日有指派，從今日向前數連續有指派嘅日數（可跨月）；若今日無指派，返回 0。
     */
    fun computeStreak(
        today: LocalDate,
        templatesById: Map<Long, ShiftTemplate>,
        assignments: Map<String, Long>,
    ): Int {
        var count = 0
        var cursor = today
        while (true) {
            val tid = assignments[dateKey(cursor)] ?: break
            if (!templatesById.containsKey(tid)) break
            count++
            cursor = cursor.minusDays(1)
            if (count > 3660) break // 安全上限
        }
        return count
    }

    /**
     * 搵出嚴格遲過 today 嘅最近一個已指派返工日（可跨月）。
     */
    fun findNextWorkDate(
        today: LocalDate,
        templatesById: Map<Long, ShiftTemplate>,
        assignments: Map<String, Long>,
    ): LocalDate? {
        var best: LocalDate? = null
        for ((key, tid) in assignments) {
            if (!templatesById.containsKey(tid)) continue
            val d = parseDateKey(key) ?: continue
            if (d.isAfter(today)) {
                if (best == null || d.isBefore(best)) {
                    best = d
                }
            }
        }
        return best
    }

    /**
     * 刪除指定範本，並一併清除所有指派咗該範本嘅日子。
     */
    fun deleteTemplate(
        templates: List<ShiftTemplate>,
        assignments: Map<String, Long>,
        templateId: Long,
    ): Pair<List<ShiftTemplate>, Map<String, Long>> {
        val newTemplates = templates.filter { it.id != templateId }
        val newAssignments = assignments.filterValues { it != templateId }
        return newTemplates to newAssignments
    }

    /**
     * 格式化整數分鐘做簡潔工時文字：例 660 -> "11 小時"、690 -> "11.5 小時"、675 -> "11 小時 15 分"。
     */
    fun formatDuration(minutes: Int): String {
        val safe = minutes.coerceAtLeast(0)
        val h = safe / 60
        val m = safe % 60
        return when {
            safe == 0 -> "0 小時"
            m == 0 -> "$h 小時"
            m == 30 -> "$h.5 小時"
            h == 0 -> "$m 分"
            else -> "$h 小時 $m 分"
        }
    }

    /**
     * 格式化小數分鐘做一位小數小時（向下取整，避免未完就顯示滿額）：例 660.0 -> "11.0 小時"。
     */
    fun formatWorkedHours(minutes: Double): String {
        val safe = minutes.coerceAtLeast(0.0)
        val tenths = Math.floor(safe / 6.0 + 1e-9).toLong()
        return String.format(Locale.US, "%d.%d 小時", tenths / 10L, tenths % 10L)
    }

    /**
     * 格式化為 "HH:MM" 樣式（支援 24:00），供 3 分段切換顯示有效時段。
     */
    fun formatDurationClock(minutes: Int): String {
        val safe = clampEffectiveMinutes(minutes)
        return String.format(Locale.US, "%02d:%02d", safe / 60, safe % 60)
    }

    /**
     * 月曆細格用嘅精簡金額格式：整數元省去 .00（例 "$748"），有仙數保留（例 "$748.5"）。
     */
    fun formatCompactMoney(cents: Long): String {
        val safe = cents.coerceAtLeast(0L)
        val dollars = safe / 100L
        val rem = safe % 100L
        return when {
            rem == 0L -> "\$$dollars"
            rem % 10L == 0L -> "\$$dollars.${rem / 10L}"
            else -> String.format(Locale.US, "\$%d.%02d", dollars, rem)
        }
    }
}
