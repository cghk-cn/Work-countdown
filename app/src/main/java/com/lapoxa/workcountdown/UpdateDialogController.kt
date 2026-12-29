package com.lapoxa.workcountdown

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * App 內檢查更新窗口控制器（lapoxa 風格圓角 Dialog）。
 * 處理檢查中、有新版、已是最新、下載進度、未知來源授權引導、系統安裝觸發，
 * 並於關閉窗口或 Activity 銷毀／旋轉時妥善取消背景任務與釋放資源。
 */
class UpdateDialogController(
    private val activity: Activity,
    private val currentVersion: String,
    private val medium: Typeface,
    private val regular: Typeface,
) {

    private sealed class UiState {
        object Checking : UiState()
        data class UpToDate(val latestVersion: String) : UiState()
        data class UpdateAvailable(val release: ReleaseInfo) : UiState()
        data class Downloading(
            val release: ReleaseInfo,
            val downloadedBytes: Long,
            val totalBytes: Long,
        ) : UiState()
        data class NeedsInstallPermission(val release: ReleaseInfo, val apkFile: File) : UiState()
        data class ReadyToInstall(val release: ReleaseInfo, val apkFile: File) : UiState()
        data class CheckError(val message: String) : UiState()
        data class DownloadError(val release: ReleaseInfo, val message: String) : UiState()
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor: ExecutorService = Executors.newSingleThreadExecutor()
    private var activeCancelFlag: AtomicBoolean? = null
    private var destroyed = false

    private var dialog: Dialog? = null
    private var state: UiState = UiState.Checking

    // Dialog views
    private var latestVersionText: TextView? = null
    private var bodyContainer: LinearLayout? = null
    private var buttonRow: LinearLayout? = null
    private var downloadBar: ProgressBarView? = null
    private var downloadIndeterminate: ProgressBar? = null
    private var downloadPercentText: TextView? = null
    private var downloadSizeText: TextView? = null

    fun openAndCheck() {
        if (destroyed || activity.isFinishing || activity.isDestroyed) return
        ensureDialog()
        if (dialog?.isShowing != true) {
            dialog?.show()
            applyDialogWindowSize()
        }
        startCheck()
    }

    fun onActivityResumed() {
        if (destroyed || dialog?.isShowing != true) return
        val current = state
        if (current is UiState.NeedsInstallPermission && canInstallPackages()) {
            if (current.apkFile.exists()) {
                render(UiState.ReadyToInstall(current.release, current.apkFile))
            } else {
                render(UiState.UpdateAvailable(current.release))
            }
        }
    }

    fun destroy() {
        destroyed = true
        cancelActiveWork()
        mainHandler.removeCallbacksAndMessages(null)
        try {
            dialog?.setOnDismissListener(null)
            if (dialog?.isShowing == true) {
                dialog?.dismiss()
            }
        } catch (_: Throwable) {
        }
        dialog = null
        clearViewRefs()
        executor.shutdownNow()
    }

    // ---------------------------------------------------------------- work

    private fun cancelActiveWork() {
        activeCancelFlag?.set(true)
        activeCancelFlag = null
    }

    private fun startCheck() {
        cancelActiveWork()
        val cancelFlag = AtomicBoolean(false)
        activeCancelFlag = cancelFlag
        render(UiState.Checking)

        executor.execute {
            val result = AppUpdater.checkLatestRelease(currentVersion, cancelFlag)
            postIfAlive(cancelFlag) {
                when (result) {
                    is UpdateCheckResult.UpToDate -> render(UiState.UpToDate(result.latestVersion))
                    is UpdateCheckResult.UpdateAvailable -> render(UiState.UpdateAvailable(result.release))
                    is UpdateCheckResult.Error -> render(UiState.CheckError(result.message))
                }
            }
        }
    }

    private fun startDownload(release: ReleaseInfo) {
        cancelActiveWork()
        val cancelFlag = AtomicBoolean(false)
        activeCancelFlag = cancelFlag
        val initialTotal = release.assetSize
        render(UiState.Downloading(release, 0L, initialTotal))

        val appCtx = activity.applicationContext
        executor.execute {
            val result = AppUpdater.downloadApk(
                context = appCtx,
                release = release,
                currentVersion = currentVersion,
                cancelled = cancelFlag,
                onProgress = { downloaded, total ->
                    postIfAlive(cancelFlag) {
                        updateDownloadProgress(release, downloaded, total)
                    }
                },
            )
            postIfAlive(cancelFlag) {
                when (result) {
                    is DownloadResult.Success -> onDownloadCompleted(release, result.apkFile)
                    is DownloadResult.Cancelled -> Unit
                    is DownloadResult.Error -> render(UiState.DownloadError(release, result.message))
                }
            }
        }
    }

    private fun onDownloadCompleted(release: ReleaseInfo, apkFile: File) {
        if (!canInstallPackages()) {
            render(UiState.NeedsInstallPermission(release, apkFile))
            return
        }
        render(UiState.ReadyToInstall(release, apkFile))
        launchPackageInstaller(release, apkFile)
    }

    private fun canInstallPackages(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            activity.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    private fun openUnknownSourcesSettings() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        try {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${activity.packageName}"),
            )
            activity.startActivity(intent)
        } catch (_: Throwable) {
            val cur = state
            if (cur is UiState.NeedsInstallPermission) {
                render(UiState.DownloadError(cur.release, "無法開啟系統設定，請手動前往系統設定允許此 App 安裝未知應用程式"))
            }
        }
    }

    private fun launchPackageInstaller(release: ReleaseInfo, apkFile: File) {
        if (!apkFile.exists()) {
            render(UiState.DownloadError(release, "更新檔不存在，請重新下載"))
            return
        }
        if (!canInstallPackages()) {
            render(UiState.NeedsInstallPermission(release, apkFile))
            return
        }
        try {
            val uri = ApkUpdateProvider.uriFor(apkFile)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, ApkUpdateProvider.MIME_APK)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            activity.startActivity(intent)
        } catch (e: Throwable) {
            render(UiState.DownloadError(release, "無法啟動系統安裝程式：${e.localizedMessage ?: "未知錯誤"}"))
        }
    }

    private fun postIfAlive(cancelFlag: AtomicBoolean, block: () -> Unit) {
        mainHandler.post {
            if (destroyed || cancelFlag.get() || activeCancelFlag !== cancelFlag) return@post
            if (activity.isFinishing || activity.isDestroyed) return@post
            if (dialog?.isShowing != true) return@post
            block()
        }
    }

    // ---------------------------------------------------------------- dialog UI

    private fun ensureDialog() {
        if (dialog != null) return

        val d = Dialog(activity)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        d.setCanceledOnTouchOutside(false)
        d.setOnDismissListener {
            cancelActiveWork()
            downloadBar = null
            downloadIndeterminate = null
            downloadPercentText = null
            downloadSizeText = null
        }

        val rootScroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        }

        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(22), dp(22), dp(20))
            background = rounded(Palette.SURFACE, Palette.LINE, 28f)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                elevation = dpf(14f)
                outlineAmbientShadowColor = 0x24081020
                outlineSpotShadowColor = 0x2E081020
            }
        }

        // 標題列
        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(
            label("檢查更新", 18f, Palette.INK, medium),
            LinearLayout.LayoutParams(0, -2, 1f),
        )
        val badge = label("v$currentVersion", 11f, Palette.MUTED, medium).apply {
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = pill(Palette.BAND, Palette.LINE)
        }
        header.addView(badge)
        card.addView(header, lpFull())

        // 版本對照條
        val verBand = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = rounded(Palette.BG, Palette.LINE, 18f)
        }
        val curCol = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        curCol.addView(label("當前版本", 11f, Palette.SOFT))
        curCol.addView(label("v$currentVersion", 16f, Palette.INK, medium), lpFull(top = 3))

        val divider = View(activity).apply { setBackgroundColor(Palette.LINE) }

        val latestCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
        }
        latestCol.addView(label("最新版本", 11f, Palette.SOFT).apply { gravity = Gravity.END }, lpFull())
        val latestTv = label("檢查中...", 16f, Palette.SOFT, medium).apply { gravity = Gravity.END }
        latestVersionText = latestTv
        latestCol.addView(latestTv, lpFull(top = 3))

        verBand.addView(curCol, LinearLayout.LayoutParams(0, -2, 1f))
        verBand.addView(divider, LinearLayout.LayoutParams(dp(1), ViewGroup.LayoutParams.MATCH_PARENT).apply {
            leftMargin = dp(12)
            rightMargin = dp(12)
        })
        verBand.addView(latestCol, LinearLayout.LayoutParams(0, -2, 1f))
        card.addView(verBand, lpFull(top = 16))

        // 動態內容區
        val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        bodyContainer = body
        card.addView(body, lpFull(top = 16))

        // 底部按鈕區
        val btnRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        buttonRow = btnRow
        card.addView(btnRow, lpFull(top = 18))

        rootScroll.addView(card, ViewGroup.LayoutParams(-1, -2))
        d.setContentView(rootScroll)

        d.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setDimAmount(0.40f)
            setGravity(Gravity.CENTER)
        }

        dialog = d
    }

    private fun applyDialogWindowSize() {
        val dm = activity.resources.displayMetrics
        val targetWidth = (dm.widthPixels - dp(40)).coerceAtMost(dp(400)).coerceAtLeast(dp(260))
        dialog?.window?.setLayout(targetWidth, WindowManager.LayoutParams.WRAP_CONTENT)
    }

    private fun render(newState: UiState) {
        state = newState
        val body = bodyContainer ?: return
        val buttons = buttonRow ?: return
        val latestTv = latestVersionText ?: return

        body.removeAllViews()
        buttons.removeAllViews()
        downloadBar = null
        downloadIndeterminate = null
        downloadPercentText = null
        downloadSizeText = null

        when (newState) {
            is UiState.Checking -> {
                latestTv.text = "檢查中..."
                latestTv.setTextColor(Palette.SOFT)

                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(2), dp(8), dp(2), dp(8))
                }
                row.addView(
                    spinner(dp(20)),
                    LinearLayout.LayoutParams(dp(20), dp(20)).apply { rightMargin = dp(12) },
                )
                row.addView(label("正在連線檢查最新版本...", 13f, Palette.MUTED))
                body.addView(row, lpFull())

                buttons.addView(
                    actionButton("取消", primary = false) { dialog?.dismiss() },
                    LinearLayout.LayoutParams(0, dp(46), 1f),
                )
            }

            is UiState.UpToDate -> {
                latestTv.text = "v${newState.latestVersion}"
                latestTv.setTextColor(Palette.INK)

                body.addView(label("已是最新版本", 15f, Palette.INK, medium), lpFull())
                body.addView(
                    label("目前安裝嘅已經係最新發佈版本，無需更新。", 13f, Palette.MUTED).apply {
                        setLineSpacing(0f, 1.3f)
                    },
                    lpFull(top = 6),
                )

                buttons.addView(
                    actionButton("關閉", primary = true) { dialog?.dismiss() },
                    LinearLayout.LayoutParams(0, dp(46), 1f),
                )
            }

            is UiState.UpdateAvailable -> {
                val rel = newState.release
                latestTv.text = "v${rel.versionName}"
                latestTv.setTextColor(Palette.INK)

                val metaRow = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                metaRow.addView(
                    label("更新內容", 13f, Palette.INK, medium),
                    LinearLayout.LayoutParams(0, -2, 1f),
                )
                if (rel.assetSize > 0L) {
                    metaRow.addView(label(VersionComparator.formatMegabytes(rel.assetSize), 12f, Palette.SOFT))
                }
                body.addView(metaRow, lpFull())

                val notesScroll = MaxHeightScrollView(activity, dp(190)).apply {
                    background = rounded(Palette.BG, Palette.LINE, 16f)
                    isVerticalScrollBarEnabled = true
                    overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
                }
                val notesText = rel.body.ifBlank { "（此版本暫無更新說明）" }
                val notesTv = label(notesText, 13f, Palette.INK_2).apply {
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                    setLineSpacing(0f, 1.38f)
                }
                notesScroll.addView(notesTv, ViewGroup.LayoutParams(-1, -2))
                body.addView(notesScroll, lpFull(top = 8))

                buttons.addView(
                    actionButton("稍後", primary = false) { dialog?.dismiss() },
                    LinearLayout.LayoutParams(0, dp(46), 1f).apply { rightMargin = dp(8) },
                )
                buttons.addView(
                    actionButton("下載更新", primary = true) { startDownload(rel) },
                    LinearLayout.LayoutParams(0, dp(46), 1.35f),
                )
            }

            is UiState.Downloading -> {
                latestTv.text = "v${newState.release.versionName}"
                latestTv.setTextColor(Palette.INK)

                val topRow = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                topRow.addView(
                    label("正在下載更新...", 14f, Palette.INK, medium),
                    LinearLayout.LayoutParams(0, -2, 1f),
                )
                val pctTv = label("", 14f, Palette.INK, medium)
                downloadPercentText = pctTv
                topRow.addView(pctTv)
                body.addView(topRow, lpFull())

                val bar = ProgressBarView(activity)
                downloadBar = bar
                body.addView(bar, LinearLayout.LayoutParams(-1, dp(12)).apply { topMargin = dp(12) })

                val ind = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
                    isIndeterminate = true
                    indeterminateTintList = ColorStateList.valueOf(Palette.INK)
                    visibility = View.GONE
                }
                downloadIndeterminate = ind
                body.addView(ind, LinearLayout.LayoutParams(-1, dp(12)).apply { topMargin = dp(8) })

                val sizeTv = label("", 12f, Palette.SOFT)
                downloadSizeText = sizeTv
                body.addView(sizeTv, lpFull(top = 10))

                applyDownloadMetrics(newState.downloadedBytes, newState.totalBytes)

                buttons.addView(
                    actionButton("取消下載", primary = false) { dialog?.dismiss() },
                    LinearLayout.LayoutParams(0, dp(46), 1f),
                )
            }

            is UiState.NeedsInstallPermission -> {
                latestTv.text = "v${newState.release.versionName}"
                latestTv.setTextColor(Palette.INK)

                body.addView(label("需要開啟安裝權限", 15f, Palette.INK, medium), lpFull())
                body.addView(
                    label(
                        "更新檔已下載完成。Android 系統要求開啟「安裝未知應用程式」權限，先可以直接安裝更新。請先前往設定開啟，返嚟後再撳安裝即可。",
                        13f,
                        Palette.MUTED,
                    ).apply { setLineSpacing(0f, 1.38f) },
                    lpFull(top = 6),
                )

                buttons.addView(
                    actionButton("關閉", primary = false) { dialog?.dismiss() },
                    LinearLayout.LayoutParams(0, dp(46), 1f).apply { rightMargin = dp(8) },
                )
                buttons.addView(
                    actionButton("前往設定", primary = true) { openUnknownSourcesSettings() },
                    LinearLayout.LayoutParams(0, dp(46), 1.35f),
                )
            }

            is UiState.ReadyToInstall -> {
                latestTv.text = "v${newState.release.versionName}"
                latestTv.setTextColor(Palette.INK)

                body.addView(label("下載完成，準備安裝", 15f, Palette.INK, medium), lpFull())
                body.addView(
                    label(
                        "v${newState.release.versionName} 更新檔已準備好。如果系統未自動彈出安裝確認，可以撳下面掣繼續安裝。",
                        13f,
                        Palette.MUTED,
                    ).apply { setLineSpacing(0f, 1.38f) },
                    lpFull(top = 6),
                )

                buttons.addView(
                    actionButton("關閉", primary = false) { dialog?.dismiss() },
                    LinearLayout.LayoutParams(0, dp(46), 1f).apply { rightMargin = dp(8) },
                )
                buttons.addView(
                    actionButton("安裝更新", primary = true) {
                        launchPackageInstaller(newState.release, newState.apkFile)
                    },
                    LinearLayout.LayoutParams(0, dp(46), 1.35f),
                )
            }

            is UiState.CheckError -> {
                latestTv.text = "—"
                latestTv.setTextColor(Palette.SOFT)

                body.addView(label("檢查更新失敗", 15f, Palette.INK, medium), lpFull())
                body.addView(
                    label(newState.message, 13f, Palette.MUTED).apply { setLineSpacing(0f, 1.35f) },
                    lpFull(top = 6),
                )

                buttons.addView(
                    actionButton("關閉", primary = false) { dialog?.dismiss() },
                    LinearLayout.LayoutParams(0, dp(46), 1f).apply { rightMargin = dp(8) },
                )
                buttons.addView(
                    actionButton("重試", primary = true) { startCheck() },
                    LinearLayout.LayoutParams(0, dp(46), 1.35f),
                )
            }

            is UiState.DownloadError -> {
                latestTv.text = "v${newState.release.versionName}"
                latestTv.setTextColor(Palette.INK)

                body.addView(label("下載失敗", 15f, Palette.INK, medium), lpFull())
                body.addView(
                    label(newState.message, 13f, Palette.MUTED).apply { setLineSpacing(0f, 1.35f) },
                    lpFull(top = 6),
                )

                buttons.addView(
                    actionButton("關閉", primary = false) { dialog?.dismiss() },
                    LinearLayout.LayoutParams(0, dp(46), 1f).apply { rightMargin = dp(8) },
                )
                buttons.addView(
                    actionButton("重試下載", primary = true) { startDownload(newState.release) },
                    LinearLayout.LayoutParams(0, dp(46), 1.35f),
                )
            }
        }
    }

    private fun updateDownloadProgress(release: ReleaseInfo, downloadedBytes: Long, totalBytes: Long) {
        if (state !is UiState.Downloading) {
            render(UiState.Downloading(release, downloadedBytes, totalBytes))
            return
        }
        state = UiState.Downloading(release, downloadedBytes, totalBytes)
        applyDownloadMetrics(downloadedBytes, totalBytes)
    }

    private fun applyDownloadMetrics(downloadedBytes: Long, totalBytes: Long) {
        val pct = VersionComparator.progressPercent(downloadedBytes, totalBytes)
        val dlText = VersionComparator.formatMegabytes(downloadedBytes)
        if (pct != null) {
            downloadBar?.visibility = View.VISIBLE
            downloadIndeterminate?.visibility = View.GONE
            downloadBar?.setProgress(pct / 100f)
            downloadPercentText?.text = "$pct%"
            downloadSizeText?.text = "已下載 $dlText / ${VersionComparator.formatMegabytes(totalBytes)}"
        } else {
            downloadBar?.visibility = View.GONE
            downloadIndeterminate?.visibility = View.VISIBLE
            downloadPercentText?.text = ""
            downloadSizeText?.text = "已下載 $dlText"
        }
    }

    private fun clearViewRefs() {
        latestVersionText = null
        bodyContainer = null
        buttonRow = null
        downloadBar = null
        downloadIndeterminate = null
        downloadPercentText = null
        downloadSizeText = null
    }

    // ---------------------------------------------------------------- UI helpers

    private fun spinner(sizePx: Int): ProgressBar = ProgressBar(activity).apply {
        isIndeterminate = true
        indeterminateTintList = ColorStateList.valueOf(Palette.INK)
        minimumWidth = sizePx
        minimumHeight = sizePx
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

    private fun pill(fill: Int, stroke: Int) = rounded(fill, stroke, 100f)

    private fun lpFull(top: Int = 0) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
    ).apply { topMargin = dp(top) }

    private fun dp(v: Int) = (v * activity.resources.displayMetrics.density + 0.5f).toInt()
    private fun dpf(v: Float) = v * activity.resources.displayMetrics.density

    private class MaxHeightScrollView(
        context: Context,
        private val maxHeightPx: Int,
    ) : ScrollView(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val mode = MeasureSpec.getMode(heightMeasureSpec)
            val limit = if (mode == MeasureSpec.UNSPECIFIED) {
                maxHeightPx
            } else {
                minOf(maxHeightPx, MeasureSpec.getSize(heightMeasureSpec))
            }
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST))
        }
    }
}
