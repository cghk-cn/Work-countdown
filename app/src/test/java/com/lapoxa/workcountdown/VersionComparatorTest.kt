package com.lapoxa.workcountdown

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

fun main() {
    println("=== VersionComparator 邊界測試 ===")

    // ---- 相同版本（含 v / V 前綴、空白、補 0） ----
    assertEq("1.4 vs v1.4", 0, VersionComparator.compare("v1.4", "1.4"))
    assertEq("v1.4 vs 1.4", 0, VersionComparator.compare("1.4", "v1.4"))
    assertEq("V1.4 vs 1.4", 0, VersionComparator.compare("V1.4", "1.4"))
    assertEq("v1.4.0 vs 1.4", 0, VersionComparator.compare("v1.4.0", "1.4"))
    assertEq("trim whitespace", 0, VersionComparator.compare("  v1.4  ", " 1.4 "))
    assertFalse("isNewer(v1.4, 1.4)", VersionComparator.isNewer("v1.4", "1.4"))
    assertFalse("isNewer(1.4, v1.4)", VersionComparator.isNewer("1.4", "v1.4"))
    assertFalse("isNewer(v1.4.0, 1.4)", VersionComparator.isNewer("v1.4.0", "1.4"))
    pass("same version: 1.4 == v1.4 == V1.4 == v1.4.0")

    // ---- 新版比較（基本 + 多位數字分段 + 主版本躍升） ----
    assertTrue("v1.5 > 1.4", VersionComparator.isNewer("v1.5", "1.4"))
    assertFalse("1.4 > v1.5", VersionComparator.isNewer("1.4", "v1.5"))
    assertEq("compare(v1.5, 1.4)", 1, VersionComparator.compare("v1.5", "1.4"))
    assertEq("compare(1.4, v1.5)", -1, VersionComparator.compare("1.4", "v1.5"))
    pass("minor bump: v1.5 > 1.4")

    // 數字分段比較：v1.10 必須大過 v1.9（唔可以字串字典序誤判）
    assertTrue("v1.10 > v1.9", VersionComparator.isNewer("v1.10", "v1.9"))
    assertFalse("v1.9 > v1.10", VersionComparator.isNewer("v1.9", "v1.10"))
    assertTrue("v1.10 > 1.9", VersionComparator.isNewer("v1.10", "1.9"))
    assertTrue("v1.20.1 > v1.20", VersionComparator.isNewer("v1.20.1", "v1.20"))
    pass("numeric segments: v1.10 > v1.9, v1.20.1 > v1.20")

    // 主版本升級：v2.0
    assertTrue("v2.0 > 1.4", VersionComparator.isNewer("v2.0", "1.4"))
    assertTrue("v2.0 > v1.99.99", VersionComparator.isNewer("v2.0", "v1.99.99"))
    assertTrue("v2.0 > v1.10", VersionComparator.isNewer("v2.0", "v1.10"))
    assertFalse("v1.99 > v2.0", VersionComparator.isNewer("v1.99", "v2.0"))
    pass("major bump: v2.0 > 1.4 & v1.99.99")

    // 舊版
    assertFalse("v1.3 > 1.4", VersionComparator.isNewer("v1.3", "1.4"))
    assertFalse("v0.9 > 1.0", VersionComparator.isNewer("v0.9", "1.0"))
    pass("older versions rejected: v1.3 < 1.4, v0.9 < 1.0")

    // ---- 格式怪異唔 crash ----
    val malformed = listOf(
        null,
        "",
        "   ",
        "v",
        "V",
        "vv1.4",
        "abc",
        "v1..4",
        "1.4.",
        ".1.4",
        "v1.-4",
        "v1.4-beta",
        "v1.4+build1",
        "1.4.x",
        "v99999999999999999999999999.1",
        "v1.4/../../etc/passwd",
    )
    for (bad in malformed) {
        assertEq("parseSegments($bad)", null, VersionComparator.parseSegments(bad))
        assertEq("compare($bad, 1.4)", null, VersionComparator.compare(bad, "1.4"))
        assertFalse("isNewer($bad, 1.4)", VersionComparator.isNewer(bad, "1.4"))
        assertFalse("isNewer(v1.5, $bad)", VersionComparator.isNewer("v1.5", bad))
    }
    pass("malformed inputs (${malformed.size} cases): no crash, safely rejected")

    // ---- normalizeDisplay ----
    assertEq("normalize v1.4", "1.4", VersionComparator.normalizeDisplay("v1.4"))
    assertEq("normalize V2.0", "2.0", VersionComparator.normalizeDisplay(" V2.0 "))
    assertEq("normalize 1.4", "1.4", VersionComparator.normalizeDisplay("1.4"))
    assertEq("normalize null", "", VersionComparator.normalizeDisplay(null))
    pass("normalizeDisplay: v1.4 -> 1.4, V2.0 -> 2.0")

    // ---- APK 檔名安全驗證（防 path traversal） ----
    assertTrue("safe work-countdown.apk", VersionComparator.isSafeApkFileName("work-countdown.apk"))
    assertTrue("safe app_v1.4.apk", VersionComparator.isSafeApkFileName("app_v1.4.apk"))
    val unsafeNames = listOf(
        null,
        "",
        ".apk",
        "../work-countdown.apk",
        "..\\work-countdown.apk",
        "updates/work-countdown.apk",
        "work-countdown.apk.tmp",
        "work-countdown.txt",
        "work..countdown.apk",
        "a/b.apk",
        "work-countdown.apk\u0000",
    )
    for (u in unsafeNames) {
        assertFalse("unsafe($u)", VersionComparator.isSafeApkFileName(u))
    }
    pass("isSafeApkFileName: rejects traversal & non-apk (${unsafeNames.size} cases)")

    // ---- 容量與下載百分比格式化 ----
    assertEq("formatMegabytes 0", "0.00 MB", VersionComparator.formatMegabytes(0L))
    assertEq("formatMegabytes negative", "0.00 MB", VersionComparator.formatMegabytes(-100L))
    assertEq("formatMegabytes 1MB", "1.00 MB", VersionComparator.formatMegabytes(1024L * 1024L))
    assertEq("progressPercent unknown", null, VersionComparator.progressPercent(500L, -1L))
    assertEq("progressPercent zero total", null, VersionComparator.progressPercent(500L, 0L))
    assertEq("progressPercent 50%", 50, VersionComparator.progressPercent(500L, 1000L))
    assertEq("progressPercent clamp over", 100, VersionComparator.progressPercent(1500L, 1000L))
    pass("formatMegabytes & progressPercent boundaries")

    println("=== ALL $passed VERSION CHECKS PASSED ===")
}
