package com.lapoxa.workcountdown

import android.content.Context
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.util.concurrent.atomic.AtomicBoolean

data class ReleaseInfo(
    val tagName: String,
    val versionName: String,
    val body: String,
    val downloadUrl: String,
    val assetSize: Long,
)

sealed class UpdateCheckResult {
    data class UpToDate(val currentVersion: String, val latestVersion: String) : UpdateCheckResult()
    data class UpdateAvailable(val currentVersion: String, val release: ReleaseInfo) : UpdateCheckResult()
    data class Error(val message: String) : UpdateCheckResult()
}

sealed class DownloadResult {
    data class Success(val apkFile: File) : DownloadResult()
    object Cancelled : DownloadResult()
    data class Error(val message: String) : DownloadResult()
}

/**
 * App 內檢查更新同下載核心（純 Android SDK HttpURLConnection + org.json，零第三方依賴）。
 * 所有方法都必須喺背景線程呼叫。
 */
object AppUpdater {

    const val LATEST_RELEASE_URL = "https://api.github.com/repos/cghk-cn/work-countdown/releases/latest"
    const val ASSET_NAME = "work-countdown.apk"

    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 20_000
    private const val MAX_REDIRECTS = 8
    private const val MAX_JSON_BYTES = 2 * 1024 * 1024
    private const val BUFFER_SIZE = 16 * 1024

    fun userAgent(currentVersion: String): String = "WorkCountdown/$currentVersion (Android)"

    fun checkLatestRelease(currentVersion: String, cancelled: AtomicBoolean): UpdateCheckResult {
        var conn: HttpURLConnection? = null
        return try {
            if (cancelled.get()) return UpdateCheckResult.Error("已取消檢查")

            conn = openFollowingRedirects(
                initialUrl = LATEST_RELEASE_URL,
                userAgent = userAgent(currentVersion),
                accept = "application/vnd.github+json",
                cancelled = cancelled,
            )

            val code = conn.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                val msg = when (code) {
                    403 -> "GitHub API 請求次數達上限，請稍後再試（HTTP 403）"
                    404 -> "暫時搵唔到最新發佈版本（HTTP 404）"
                    else -> "檢查更新失敗（伺服器回應 HTTP $code）"
                }
                return UpdateCheckResult.Error(msg)
            }

            val jsonText = readStreamUtf8(conn, cancelled)
                ?: return UpdateCheckResult.Error("已取消檢查")

            val release = parseReleaseJson(jsonText)

            if (VersionComparator.isNewer(release.tagName, currentVersion)) {
                UpdateCheckResult.UpdateAvailable(currentVersion, release)
            } else {
                UpdateCheckResult.UpToDate(currentVersion, release.versionName)
            }
        } catch (e: ParseReleaseException) {
            UpdateCheckResult.Error(e.message ?: "無法解析更新資訊")
        } catch (e: UnknownHostException) {
            UpdateCheckResult.Error("無法連線到更新伺服器，請檢查網絡連線")
        } catch (e: SocketTimeoutException) {
            UpdateCheckResult.Error("連線逾時，請稍後重試")
        } catch (e: IOException) {
            if (cancelled.get()) UpdateCheckResult.Error("已取消檢查")
            else UpdateCheckResult.Error("網絡錯誤：${e.localizedMessage ?: "無法取得更新資料"}")
        } catch (e: Exception) {
            UpdateCheckResult.Error("檢查更新時發生錯誤：${e.localizedMessage ?: e.javaClass.simpleName}")
        } finally {
            try {
                conn?.disconnect()
            } catch (_: Throwable) {
            }
        }
    }

    /**
     * 解析 GitHub latest release JSON。缺少必要欄位或搵唔到 work-countdown.apk 時會拋出 ParseReleaseException。
     */
    @Throws(ParseReleaseException::class)
    fun parseReleaseJson(jsonText: String): ReleaseInfo {
        val obj = try {
            JSONObject(jsonText)
        } catch (_: Exception) {
            throw ParseReleaseException("伺服器回應格式錯誤")
        }

        val tagName = if (obj.isNull("tag_name")) "" else obj.optString("tag_name", "").trim()
        if (tagName.isEmpty() || VersionComparator.parseSegments(tagName) == null) {
            throw ParseReleaseException("最新版本號格式無效：$tagName")
        }

        val body = if (obj.isNull("body")) "" else obj.optString("body", "").trim()

        val assets = obj.optJSONArray("assets")
            ?: throw ParseReleaseException("最新發佈未包含 $ASSET_NAME 安裝檔")

        var downloadUrl = ""
        var assetSize = -1L
        for (i in 0 until assets.length()) {
            val item = assets.optJSONObject(i) ?: continue
            val name = if (item.isNull("name")) "" else item.optString("name", "")
            if (name == ASSET_NAME) {
                downloadUrl = if (item.isNull("browser_download_url")) "" else item.optString("browser_download_url", "").trim()
                assetSize = item.optLong("size", -1L)
                break
            }
        }

        if (downloadUrl.isEmpty() || (!downloadUrl.startsWith("https://") && !downloadUrl.startsWith("http://"))) {
            throw ParseReleaseException("最新發佈未包含 $ASSET_NAME 安裝檔")
        }

        return ReleaseInfo(
            tagName = tagName,
            versionName = VersionComparator.normalizeDisplay(tagName),
            body = body,
            downloadUrl = downloadUrl,
            assetSize = assetSize,
        )
    }

    /**
     * 直接下載 APK 到 app 私有 updates 目錄（先寫去 .tmp，完整驗證後先 rename 成 .apk）。
     */
    fun downloadApk(
        context: Context,
        release: ReleaseInfo,
        currentVersion: String,
        cancelled: AtomicBoolean,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): DownloadResult {
        val appCtx = context.applicationContext
        val updatesDir = ApkUpdateProvider.updatesDir(appCtx)
        if (!updatesDir.exists() && !updatesDir.mkdirs()) {
            return DownloadResult.Error("無法建立更新下載目錄")
        }

        val targetFile = File(updatesDir, ASSET_NAME)
        val tmpFile = File(updatesDir, "$ASSET_NAME.tmp")
        if (tmpFile.exists()) tmpFile.delete()

        var conn: HttpURLConnection? = null
        var completed = false
        return try {
            if (cancelled.get()) return DownloadResult.Cancelled

            conn = openFollowingRedirects(
                initialUrl = release.downloadUrl,
                userAgent = userAgent(currentVersion),
                accept = null,
                cancelled = cancelled,
            )

            val code = conn.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                return DownloadResult.Error("下載失敗（伺服器回應 HTTP $code）")
            }

            val httpLength = conn.contentLengthLong
            val totalBytes = if (httpLength > 0L) httpLength else release.assetSize
            var downloaded = 0L
            var lastEmitTime = 0L

            onProgress(0L, totalBytes)

            BufferedInputStream(conn.inputStream, BUFFER_SIZE).use { input ->
                FileOutputStream(tmpFile).use { output ->
                    val buf = ByteArray(BUFFER_SIZE)
                    while (true) {
                        if (cancelled.get()) {
                            return DownloadResult.Cancelled
                        }
                        val read = input.read(buf)
                        if (read < 0) break
                        if (read == 0) continue
                        output.write(buf, 0, read)
                        downloaded += read

                        val now = System.currentTimeMillis()
                        if (now - lastEmitTime >= 80L || (totalBytes > 0L && downloaded >= totalBytes)) {
                            lastEmitTime = now
                            onProgress(downloaded, totalBytes)
                        }
                    }
                    output.flush()
                }
            }

            if (cancelled.get()) {
                return DownloadResult.Cancelled
            }
            if (downloaded <= 0L) {
                return DownloadResult.Error("下載檔案為空，請重試")
            }
            if (httpLength > 0L && downloaded != httpLength) {
                return DownloadResult.Error("下載未完整（預期 ${VersionComparator.formatMegabytes(httpLength)}，實際 ${VersionComparator.formatMegabytes(downloaded)}），請重試")
            }

            if (targetFile.exists() && !targetFile.delete()) {
                return DownloadResult.Error("無法覆寫舊更新檔，請重試")
            }
            if (!tmpFile.renameTo(targetFile)) {
                return DownloadResult.Error("儲存更新檔失敗，請重試")
            }

            completed = true
            onProgress(downloaded, if (totalBytes > 0L) totalBytes else downloaded)
            DownloadResult.Success(targetFile)
        } catch (e: UnknownHostException) {
            DownloadResult.Error("無法連線下載伺服器，請檢查網絡連線")
        } catch (e: SocketTimeoutException) {
            DownloadResult.Error("下載逾時，請稍後重試")
        } catch (e: IOException) {
            if (cancelled.get()) DownloadResult.Cancelled
            else DownloadResult.Error("下載中斷：${e.localizedMessage ?: "網絡連線異常"}")
        } catch (e: Exception) {
            if (cancelled.get()) DownloadResult.Cancelled
            else DownloadResult.Error("下載失敗：${e.localizedMessage ?: e.javaClass.simpleName}")
        } finally {
            try {
                conn?.disconnect()
            } catch (_: Throwable) {
            }
            if (!completed && tmpFile.exists()) {
                tmpFile.delete()
            }
        }
    }

    /**
     * 手動跟蹤 301/302/303/307/308 redirect（確保 GitHub asset 302 去 S3/objects.githubusercontent.com 正常運作）。
     */
    @Throws(IOException::class)
    private fun openFollowingRedirects(
        initialUrl: String,
        userAgent: String,
        accept: String?,
        cancelled: AtomicBoolean,
    ): HttpURLConnection {
        var currentUrl = initialUrl
        for (hop in 0..MAX_REDIRECTS) {
            if (cancelled.get()) throw IOException("Cancelled")
            val url = URL(currentUrl)
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("User-Agent", userAgent)
                if (accept != null && hop == 0) {
                    setRequestProperty("Accept", accept)
                }
            }

            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_MOVED_PERM ||
                code == HttpURLConnection.HTTP_MOVED_TEMP ||
                code == HttpURLConnection.HTTP_SEE_OTHER ||
                code == 307 ||
                code == 308
            ) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) {
                    throw IOException("重定向缺少目標位址（HTTP $code）")
                }
                val resolved = URL(url, location).toString()
                if (!resolved.startsWith("https://") && !resolved.startsWith("http://")) {
                    throw IOException("不支援嘅重定向協定")
                }
                currentUrl = resolved
                continue
            }
            return conn
        }
        throw IOException("重定向次數過多")
    }

    @Throws(IOException::class)
    private fun readStreamUtf8(conn: HttpURLConnection, cancelled: AtomicBoolean): String? {
        BufferedInputStream(conn.inputStream, BUFFER_SIZE).use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            while (true) {
                if (cancelled.get()) return null
                val read = input.read(buf)
                if (read < 0) break
                total += read
                if (total > MAX_JSON_BYTES) {
                    throw IOException("伺服器回應過大")
                }
                out.write(buf, 0, read)
            }
            return out.toString("UTF-8")
        }
    }

    class ParseReleaseException(message: String) : Exception(message)
}
