package com.lapoxa.workcountdown

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/**
 * SharedPreferences 持久化（work_countdown）：
 * - 保留舊版 keys（start_minute、end_minute、selected_tab）完全兼容
 * - 新增有效時段（effective_minutes）、選中頁面（selected_page）、
 *   返工時段範本（JSON Array）、日期指派（JSON Object）、種子範本旗標
 * - 使用 Android 內置 org.json，正確處理標題內任何特殊字元
 */
class WorkCountdownStore(context: Context) {

    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    var startMinute: Int
        get() = prefs.getInt(KEY_START, DEFAULT_START).coerceIn(0, ShiftCalculator.MINUTES_PER_DAY - 1)
        set(value) {
            prefs.edit().putInt(KEY_START, value.coerceIn(0, ShiftCalculator.MINUTES_PER_DAY - 1)).apply()
        }

    var endMinute: Int
        get() = prefs.getInt(KEY_END, DEFAULT_END).coerceIn(0, ShiftCalculator.MINUTES_PER_DAY - 1)
        set(value) {
            prefs.edit().putInt(KEY_END, value.coerceIn(0, ShiftCalculator.MINUTES_PER_DAY - 1)).apply()
        }

    /** 舊用戶升級若未寫過 effective_minutes，預設等於現有時段長度，唔會變人工 */
    var effectiveMinutes: Int
        get() {
            val raw = prefs.getInt(KEY_EFFECTIVE, -1)
            return if (raw < 0) {
                ShiftCalculator.durationMinutes(startMinute, endMinute)
            } else {
                CalendarCalculator.clampEffectiveMinutes(raw)
            }
        }
        set(value) {
            prefs.edit().putInt(KEY_EFFECTIVE, CalendarCalculator.clampEffectiveMinutes(value)).apply()
        }

    var effectiveManualOverride: Boolean
        get() = prefs.getBoolean(KEY_EFFECTIVE_MANUAL, false)
        set(value) {
            prefs.edit().putBoolean(KEY_EFFECTIVE_MANUAL, value).apply()
        }

    var selectedTabKey: String
        get() = prefs.getString(KEY_TAB, "start") ?: "start"
        set(value) {
            prefs.edit().putString(KEY_TAB, value).apply()
        }

    var selectedPageKey: String
        get() = prefs.getString(KEY_PAGE, "today") ?: "today"
        set(value) {
            prefs.edit().putString(KEY_PAGE, value).apply()
        }

    /** 時薪（整數 cents），預設 HK$68（6800），儲存為正整數避免浮點誤差 */
    var hourlyRateCents: Long
        get() {
            val raw = prefs.getLong(KEY_HOURLY_RATE_CENTS, ShiftCalculator.HOURLY_RATE_CENTS)
            return if (raw in 1L..ShiftCalculator.MAX_HOURLY_RATE_CENTS) {
                raw
            } else {
                ShiftCalculator.HOURLY_RATE_CENTS
            }
        }
        set(value) {
            val safe = value.coerceIn(1L, ShiftCalculator.MAX_HOURLY_RATE_CENTS)
            prefs.edit().putLong(KEY_HOURLY_RATE_CENTS, safe).apply()
        }

    fun saveFreeShift(start: Int, end: Int, effective: Int, manualOverride: Boolean) {
        prefs.edit()
            .putInt(KEY_START, start.coerceIn(0, ShiftCalculator.MINUTES_PER_DAY - 1))
            .putInt(KEY_END, end.coerceIn(0, ShiftCalculator.MINUTES_PER_DAY - 1))
            .putInt(KEY_EFFECTIVE, CalendarCalculator.clampEffectiveMinutes(effective))
            .putBoolean(KEY_EFFECTIVE_MANUAL, manualOverride)
            .apply()
    }

    fun loadTemplates(): MutableList<ShiftTemplate> {
        val raw = prefs.getString(KEY_TEMPLATES, null)
        val list = mutableListOf<ShiftTemplate>()
        if (!raw.isNullOrBlank()) {
            try {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optLong("id", -1L)
                    if (id <= 0L) continue
                    val title = CalendarCalculator.normalizeTitle(o.optString("title", ""))
                    val start = o.optInt("startMinute", DEFAULT_START).coerceIn(0, ShiftCalculator.MINUTES_PER_DAY - 1)
                    val end = o.optInt("endMinute", DEFAULT_END).coerceIn(0, ShiftCalculator.MINUTES_PER_DAY - 1)
                    val defaultEff = ShiftCalculator.durationMinutes(start, end)
                    val eff = CalendarCalculator.clampEffectiveMinutes(o.optInt("effectiveMinutes", defaultEff))
                    val color = o.optInt("colorIndex", i)
                    list.add(ShiftTemplate(id, title, start, end, eff, color))
                }
            } catch (_: Throwable) {
                // 損壞 JSON 時安全降級，唔 crash
            }
        }
        return list
    }

    /**
     * 首次開啟（尚未建立過種子範本且目前無範本）：建立「返工」範本，
     * 時段跟現有 prefs 開工/收工，有效時段 = 時段長度（唔假設扣食飯鐘）。
     */
    fun ensureSeedTemplate(templates: MutableList<ShiftTemplate>): Boolean {
        if (prefs.getBoolean(KEY_SEEDED, false)) return false
        if (templates.isNotEmpty()) {
            prefs.edit().putBoolean(KEY_SEEDED, true).apply()
            return false
        }
        val s = startMinute
        val e = endMinute
        val dur = ShiftCalculator.durationMinutes(s, e)
        val id = allocateTemplateId(templates)
        val seed = ShiftTemplate(
            id = id,
            title = CalendarCalculator.DEFAULT_TEMPLATE_TITLE,
            startMinute = s,
            endMinute = e,
            effectiveMinutes = dur,
            colorIndex = 0,
        )
        templates.add(seed)
        saveTemplates(templates)
        prefs.edit().putBoolean(KEY_SEEDED, true).apply()
        return true
    }

    fun saveTemplates(templates: List<ShiftTemplate>) {
        val arr = JSONArray()
        for (t in templates) {
            val o = JSONObject()
            o.put("id", t.id)
            o.put("title", CalendarCalculator.normalizeTitle(t.title))
            o.put("startMinute", t.startMinute)
            o.put("endMinute", t.endMinute)
            o.put("effectiveMinutes", CalendarCalculator.clampEffectiveMinutes(t.effectiveMinutes))
            o.put("colorIndex", t.colorIndex)
            arr.put(o)
        }
        prefs.edit().putString(KEY_TEMPLATES, arr.toString()).apply()
    }

    fun loadAssignments(): MutableMap<String, Long> {
        val raw = prefs.getString(KEY_ASSIGNMENTS, null)
        val map = LinkedHashMap<String, Long>()
        if (!raw.isNullOrBlank()) {
            try {
                val obj = JSONObject(raw)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    if (CalendarCalculator.parseDateKey(k) == null) continue
                    val tid = obj.optLong(k, -1L)
                    if (tid > 0L) map[k] = tid
                }
            } catch (_: Throwable) {
                // 損壞 JSON 時安全降級
            }
        }
        return map
    }

    fun saveAssignments(assignments: Map<String, Long>) {
        val obj = JSONObject()
        for ((k, v) in assignments) {
            if (v > 0L) obj.put(k, v)
        }
        prefs.edit().putString(KEY_ASSIGNMENTS, obj.toString()).apply()
    }

    fun allocateTemplateId(existing: List<ShiftTemplate>): Long {
        val maxExisting = existing.maxOfOrNull { it.id } ?: 0L
        val stored = prefs.getLong(KEY_NEXT_TEMPLATE_ID, 1L)
        val next = maxOf(stored, maxExisting + 1L)
        prefs.edit().putLong(KEY_NEXT_TEMPLATE_ID, next + 1L).apply()
        return next
    }

    fun nextColorIndex(existing: List<ShiftTemplate>): Int {
        if (existing.isEmpty()) return 0
        val usedCounts = IntArray(Palette.TEMPLATE_COLORS.size)
        for (t in existing) {
            usedCounts[Math.floorMod(t.colorIndex, usedCounts.size)]++
        }
        var bestIdx = 0
        for (i in 1 until usedCounts.size) {
            if (usedCounts[i] < usedCounts[bestIdx]) bestIdx = i
        }
        return bestIdx
    }

    companion object {
        const val PREFS = "work_countdown"
        const val KEY_START = "start_minute"
        const val KEY_END = "end_minute"
        const val KEY_TAB = "selected_tab"
        const val KEY_EFFECTIVE = "effective_minutes"
        const val KEY_EFFECTIVE_MANUAL = "effective_manual_override"
        const val KEY_PAGE = "selected_page"
        const val KEY_HOURLY_RATE_CENTS = "hourly_rate_cents"
        const val KEY_TEMPLATES = "shift_templates_json"
        const val KEY_ASSIGNMENTS = "day_assignments_json"
        const val KEY_NEXT_TEMPLATE_ID = "next_template_id"
        const val KEY_SEEDED = "seed_template_created"
        const val DEFAULT_START = 9 * 60
        const val DEFAULT_END = 18 * 60
    }
}
