package com.lapoxa.workcountdown

import java.util.Locale

/**
 * 純 Kotlin 版本號解析與比較工具（零 Android 依賴，可直接由 JVM 單元測試執行）。
 * 亦包含更新檔名安全檢查及容量格式化輔助函數。
 */
object VersionComparator {

    private val SAFE_APK_NAME_REGEX = Regex("^[A-Za-z0-9][A-Za-z0-9._-]*\\.apk$")

    /** 剝走開頭單個 v/V 並去掉前後空白，用作顯示 */
    fun normalizeDisplay(raw: String?): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return ""
        return if ((trimmed[0] == 'v' || trimmed[0] == 'V') && trimmed.length > 1) {
            trimmed.substring(1)
        } else {
            trimmed
        }
    }

    /**
     * 解析版本號做非負整數分段清單，例如 "v1.4" -> [1, 4]，"1.10.2" -> [1, 10, 2]。
     * 任何格式異常（空字串、非數字、雙點、負數、溢位等）回傳 null，絕不拋出例外。
     */
    fun parseSegments(raw: String?): List<Long>? {
        val trimmed = raw?.trim() ?: return null
        if (trimmed.isEmpty()) return null
        val body = if (trimmed[0] == 'v' || trimmed[0] == 'V') {
            trimmed.substring(1)
        } else {
            trimmed
        }
        if (body.isEmpty()) return null

        val parts = body.split('.')
        val result = ArrayList<Long>(parts.size)
        for (part in parts) {
            if (part.isEmpty()) return null
            for (i in 0 until part.length) {
                val c = part[i]
                if (c < '0' || c > '9') return null
            }
            val value = part.toLongOrNull() ?: return null
            result.add(value)
        }
        return result
    }

    /**
     * 比較兩個版本號（數字分段比較，短嘅一方尾段補 0）。
     * 回傳 >0 表示 a 較新、0 表示相同、<0 表示 a 較舊；任一方格式無效回傳 null。
     */
    fun compare(a: String?, b: String?): Int? {
        val segA = parseSegments(a) ?: return null
        val segB = parseSegments(b) ?: return null
        val maxLen = maxOf(segA.size, segB.size)
        for (i in 0 until maxLen) {
            val va = if (i < segA.size) segA[i] else 0L
            val vb = if (i < segB.size) segB[i] else 0L
            if (va != vb) return if (va > vb) 1 else -1
        }
        return 0
    }

    /** 判斷 remote 是否嚴格新過 current；格式怪異時安全回傳 false。 */
    fun isNewer(remote: String?, current: String?): Boolean {
        val cmp = compare(remote, current) ?: return false
        return cmp > 0
    }

    /**
     * 檢查檔名是否為安全嘅單層 APK 檔名，防止 path traversal（如 ../、/、\、空字元）。
     */
    fun isSafeApkFileName(fileName: String?): Boolean {
        if (fileName.isNullOrEmpty()) return false
        if (fileName.contains("..") || fileName.contains('/') || fileName.contains('\\')) return false
        return SAFE_APK_NAME_REGEX.matches(fileName)
    }

    /** 將位元組數格式化做 MB 字串（例如 "2.14 MB"）。 */
    fun formatMegabytes(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        val mb = safe / (1024.0 * 1024.0)
        return String.format(Locale.US, "%.2f MB", mb)
    }

    /** 計算下載百分比 (0..100)；若 totalBytes <= 0 回傳 null。 */
    fun progressPercent(downloadedBytes: Long, totalBytes: Long): Int? {
        if (totalBytes <= 0L) return null
        val clamped = downloadedBytes.coerceIn(0L, totalBytes)
        return ((clamped * 100L) / totalBytes).toInt().coerceIn(0, 100)
    }
}
