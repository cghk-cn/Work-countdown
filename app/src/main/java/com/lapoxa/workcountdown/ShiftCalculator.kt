package com.lapoxa.workcountdown

import java.util.Locale

/** 返工狀態 */
enum class ShiftPhase { BEFORE_WORK, WORKING, AFTER_WORK }

/**
 * 某一刻嘅計算結果。
 *
 * @property progress 0.0..1.0
 * @property remainingSeconds 倒數秒數（向上取整，到點先變 0）
 * @property totalSeconds 成更工時（秒）
 * @property fromYesterday 呢一刻所屬嘅更係咪跨夜（尋日開工嗰更）
 * @property elapsedMillis 今更已過工時（毫秒）：未開工 0、返工中實際已過、已收工等於全更毫秒
 */
data class ShiftStatus(
    val phase: ShiftPhase,
    val progress: Double,
    val remainingSeconds: Long,
    val totalSeconds: Long,
    val fromYesterday: Boolean,
    val elapsedMillis: Long,
) {
    /** 百分比（小數點後一位，向下取整，避免未收工就顯示 100.0%） */
    val percentText: String get() = ShiftCalculator.formatPercent(progress)
    val countdownText: String get() = ShiftCalculator.formatHms(remainingSeconds)
    val earnedCents: Long get() = earnedCents(ShiftCalculator.HOURLY_RATE_CENTS)
    val earnedText: String get() = earnedText(ShiftCalculator.HOURLY_RATE_CENTS)
    val totalEarnedCents: Long get() = totalEarnedCents(ShiftCalculator.HOURLY_RATE_CENTS)
    val totalEarnedText: String get() = totalEarnedText(ShiftCalculator.HOURLY_RATE_CENTS)

    fun earnedCents(hourlyRateCents: Long): Long = ShiftCalculator.earnedCents(elapsedMillis, hourlyRateCents)
    fun earnedText(hourlyRateCents: Long): String = ShiftCalculator.formatMoney(earnedCents(hourlyRateCents))
    fun totalEarnedCents(hourlyRateCents: Long): Long = ShiftCalculator.earnedCents(totalSeconds * 1000L, hourlyRateCents)
    fun totalEarnedText(hourlyRateCents: Long): String = ShiftCalculator.formatMoney(totalEarnedCents(hourlyRateCents))
}

/** 時薪輸入驗證結果（純邏輯，零浮點誤差） */
data class HourlyRateParseResult(
    val cents: Long?,
    val errorMessage: String?,
) {
    val isValid: Boolean get() = cents != null && errorMessage == null
}

/**
 * 純邏輯：唔掂 Android API，方便 JVM unit test。
 *
 * 規則：
 *  - duration = (收工 - 開工) mod 24h；相等 = 24 小時。收工 <= 開工即翌日收工（跨夜更）。
 *  - 尋日開嗰更未完 → 返工中（跨夜更凌晨）。
 *  - 早過今日開工 → 未開工，倒數 = 距離今日開工。
 *  - 喺今更入面 → 返工中，倒數 = 距離收工。
 *  - 今更已完 → 已收工，100%，倒數 0。
 */
object ShiftCalculator {
    const val MINUTES_PER_DAY = 24 * 60
    const val MILLIS_PER_DAY = 24L * 60 * 60 * 1000
    const val MILLIS_PER_HOUR = 3_600_000L
    /** 預設時薪（HK$68 = 6800 仙） */
    const val HOURLY_RATE_CENTS = 6800L
    /** 時薪上限（$100,000.00 = 10,000,000 仙，避免整數乘除溢位） */
    const val MAX_HOURLY_RATE_CENTS = 10_000_000L

    /** 工時（分鐘），範圍 1..1440 */
    fun durationMinutes(startMinute: Int, endMinute: Int): Int {
        require(startMinute in 0 until MINUTES_PER_DAY) { "startMinute out of range: $startMinute" }
        require(endMinute in 0 until MINUTES_PER_DAY) { "endMinute out of range: $endMinute" }
        val d = Math.floorMod(endMinute - startMinute, MINUTES_PER_DAY)
        return if (d == 0) MINUTES_PER_DAY else d
    }

    fun isOvernight(startMinute: Int, endMinute: Int): Boolean = endMinute <= startMinute

    /**
     * @param startMinute 開工（當日第幾分鐘，0..1439）
     * @param endMinute 收工（當日第幾分鐘，0..1439）
     * @param nowMillisOfDay 而家係當日第幾毫秒（0..86_399_999）
     */
    fun compute(startMinute: Int, endMinute: Int, nowMillisOfDay: Long): ShiftStatus {
        require(nowMillisOfDay in 0 until MILLIS_PER_DAY) { "nowMillisOfDay out of range: $nowMillisOfDay" }
        val durMs = durationMinutes(startMinute, endMinute) * 60_000L
        val startMs = startMinute * 60_000L
        val totalSec = durMs / 1000

        // 1) 尋日開嗰更（只有跨夜/24 小時更先會伸到今日）
        val yStart = startMs - MILLIS_PER_DAY
        val yEnd = yStart + durMs
        if (nowMillisOfDay < yEnd) {
            val elapsed = nowMillisOfDay - yStart
            return working(elapsed, durMs, totalSec, fromYesterday = true)
        }
        // 2) 今日未開工
        if (nowMillisOfDay < startMs) {
            return ShiftStatus(
                phase = ShiftPhase.BEFORE_WORK,
                progress = 0.0,
                remainingSeconds = ceilSeconds(startMs - nowMillisOfDay),
                totalSeconds = totalSec,
                fromYesterday = false,
                elapsedMillis = 0L,
            )
        }
        // 3) 今更進行中
        if (nowMillisOfDay < startMs + durMs) {
            return working(nowMillisOfDay - startMs, durMs, totalSec, fromYesterday = false)
        }
        // 4) 今更已完
        return ShiftStatus(ShiftPhase.AFTER_WORK, 1.0, 0, totalSec, fromYesterday = false, elapsedMillis = durMs)
    }

    /** 方便測試：用 時:分:秒 */
    fun compute(startMinute: Int, endMinute: Int, hour: Int, minute: Int, second: Int = 0): ShiftStatus =
        compute(startMinute, endMinute, ((hour * 60L + minute) * 60 + second) * 1000)

    private fun working(elapsedMs: Long, durMs: Long, totalSec: Long, fromYesterday: Boolean): ShiftStatus {
        val clamped = elapsedMs.coerceIn(0L, durMs)
        return ShiftStatus(
            phase = ShiftPhase.WORKING,
            progress = (clamped.toDouble() / durMs).coerceIn(0.0, 1.0),
            remainingSeconds = ceilSeconds(durMs - clamped),
            totalSeconds = totalSec,
            fromYesterday = fromYesterday,
            elapsedMillis = clamped,
        )
    }

    /** 整數計算已賺仙數（向下取整，避免未賺到就顯示多一仙） */
    fun earnedCents(
        elapsedMillis: Long,
        hourlyRateCents: Long = HOURLY_RATE_CENTS,
    ): Long {
        val safeRate = hourlyRateCents.coerceAtLeast(0L)
        return elapsedMillis.coerceAtLeast(0L) * safeRate / MILLIS_PER_HOUR
    }

    /**
     * 驗證並解析用戶輸入嘅時薪字串做整數 cents（零浮點誤差）：
     * - 必須係正數（> 0）
     * - 小數點後最多兩位（例：68、68.5、68.50、75.50）
     * - 上限 $100,000
     */
    fun validateHourlyRateInput(raw: String): HourlyRateParseResult {
        val s = raw.trim()
        if (s.isEmpty()) {
            return HourlyRateParseResult(null, "請輸入時薪")
        }
        if (s.startsWith("-")) {
            return HourlyRateParseResult(null, "時薪必須係正數")
        }
        for (ch in s) {
            if (ch !in '0'..'9' && ch != '.') {
                return HourlyRateParseResult(null, "請輸入有效數字（例：68、68.50）")
            }
        }
        val dotCount = s.count { it == '.' }
        if (dotCount > 1) {
            return HourlyRateParseResult(null, "請輸入有效數字（例：68、68.50）")
        }

        val intPart: String
        val fracCents: Long
        if (dotCount == 0) {
            intPart = s
            fracCents = 0L
        } else {
            val dotIdx = s.indexOf('.')
            intPart = s.substring(0, dotIdx)
            val fracPart = s.substring(dotIdx + 1)
            if (intPart.isEmpty() || fracPart.isEmpty()) {
                return HourlyRateParseResult(null, "請輸入有效數字（例：68、68.50）")
            }
            if (fracPart.length > 2) {
                return HourlyRateParseResult(null, "小數點後最多兩位")
            }
            fracCents = if (fracPart.length == 1) {
                fracPart.toLong() * 10L
            } else {
                fracPart.toLong()
            }
        }

        val trimmedInt = intPart.trimStart('0')
        if (trimmedInt.length > 10) {
            return HourlyRateParseResult(null, "時薪上限為 \$100,000")
        }
        val dollars = if (trimmedInt.isEmpty()) 0L else trimmedInt.toLong()
        val cents = dollars * 100L + fracCents
        if (cents <= 0L) {
            return HourlyRateParseResult(null, "時薪必須大過 0")
        }
        if (cents > MAX_HOURLY_RATE_CENTS) {
            return HourlyRateParseResult(null, "時薪上限為 \$100,000")
        }
        return HourlyRateParseResult(cents, null)
    }

    /** 簡便解析：合法返回整數 cents，唔合法返回 null */
    fun parseHourlyRateCents(raw: String): Long? = validateHourlyRateInput(raw).cents

    /**
     * 格式化時薪顯示：整數元省去 .00（例 "$68"、"$1,000"），有仙數保留兩位（例 "$75.50"、"$68.05"）。
     */
    fun formatHourlyRate(hourlyRateCents: Long): String {
        val safe = hourlyRateCents.coerceAtLeast(0L)
        val dollars = safe / 100L
        val rem = safe % 100L
        val raw = dollars.toString()
        return buildString(raw.length + raw.length / 3 + 4) {
            append('$')
            for (i in raw.indices) {
                if (i > 0 && (raw.length - i) % 3 == 0) append(',')
                append(raw[i])
            }
            if (rem != 0L) {
                append('.')
                if (rem < 10L) append('0')
                append(rem)
            }
        }
    }

    /** 格式化時薪做輸入框預填字串（唔加 $ 同千分位）：6800 -> "68"、7550 -> "75.50" */
    fun formatHourlyRateInput(hourlyRateCents: Long): String {
        val safe = hourlyRateCents.coerceAtLeast(0L)
        val dollars = safe / 100L
        val rem = safe % 100L
        return if (rem == 0L) {
            dollars.toString()
        } else {
            String.format(Locale.US, "%d.%02d", dollars, rem)
        }
    }

    /** 用整數 cents 格式化做 "$1,632.00"（加千分位、小數點後兩位） */
    fun formatMoney(cents: Long): String {
        val safe = cents.coerceAtLeast(0L)
        val dollars = safe / 100L
        val rem = safe % 100L
        val raw = dollars.toString()
        return buildString(raw.length + raw.length / 3 + 4) {
            append('$')
            for (i in raw.indices) {
                if (i > 0 && (raw.length - i) % 3 == 0) append(',')
                append(raw[i])
            }
            append('.')
            if (rem < 10L) append('0')
            append(rem)
        }
    }

    private fun ceilSeconds(ms: Long): Long = (ms + 999) / 1000

    fun formatHms(totalSeconds: Long): String {
        val s = totalSeconds.coerceAtLeast(0)
        return String.format(Locale.US, "%02d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60)
    }

    fun formatPercent(progress: Double): String {
        val tenths = Math.floor(progress.coerceIn(0.0, 1.0) * 1000.0 + 1e-9).toLong()
        return String.format(Locale.US, "%d.%d%%", tenths / 10, tenths % 10)
    }

    fun formatMinute(minuteOfDay: Int): String =
        String.format(Locale.US, "%02d:%02d", minuteOfDay / 60, minuteOfDay % 60)

    fun minuteOf(hour: Int, minute: Int): Int = hour * 60 + minute
}
