package com.lapoxa.workcountdown

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/**
 * 自製唯讀 ContentProvider（零 AndroidX 依賴），只允許系統安裝程式讀取
 * app 私有 updates 目錄內嘅 .apk 檔案，並嚴格防範 path traversal。
 */
class ApkUpdateProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String? {
        return try {
            resolveSafeApkFile(uri)
            MIME_APK
        } catch (_: Throwable) {
            null
        }
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor {
        val file = resolveSafeApkFile(uri)
        val cols = if (projection.isNullOrEmpty()) DEFAULT_COLUMNS else projection
        val validCols = ArrayList<String>(cols.size)
        val row = ArrayList<Any?>(cols.size)
        for (col in cols) {
            when (col) {
                OpenableColumns.DISPLAY_NAME -> {
                    validCols.add(OpenableColumns.DISPLAY_NAME)
                    row.add(file.name)
                }
                OpenableColumns.SIZE -> {
                    validCols.add(OpenableColumns.SIZE)
                    row.add(file.length())
                }
            }
        }
        val cursor = MatrixCursor(validCols.toTypedArray(), 1)
        cursor.addRow(row.toTypedArray())
        return cursor
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") {
            throw SecurityException("ApkUpdateProvider only supports read-only access")
        }
        val file = resolveSafeApkFile(uri)
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? {
        throw UnsupportedOperationException("Read-only provider")
    }

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
        throw UnsupportedOperationException("Read-only provider")
    }

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int {
        throw UnsupportedOperationException("Read-only provider")
    }

    private fun resolveSafeApkFile(uri: Uri): File {
        if (uri.authority != AUTHORITY) {
            throw SecurityException("Invalid authority: ${uri.authority}")
        }
        val segments = uri.pathSegments
        if (segments == null || segments.size != 1) {
            throw SecurityException("Invalid update URI path")
        }
        val fileName = segments[0]
        if (!VersionComparator.isSafeApkFileName(fileName)) {
            throw SecurityException("Unsafe APK file name")
        }
        val ctx = context ?: throw FileNotFoundException("Provider context unavailable")
        val baseDir = updatesDir(ctx).canonicalFile
        val target = File(baseDir, fileName).canonicalFile
        if (target.parentFile != baseDir) {
            throw SecurityException("Path traversal blocked")
        }
        if (!target.exists() || !target.isFile) {
            throw FileNotFoundException("APK file not found: $fileName")
        }
        return target
    }

    companion object {
        const val AUTHORITY = "com.lapoxa.workcountdown.updateprovider"
        const val MIME_APK = "application/vnd.android.package-archive"
        private const val UPDATES_DIR_NAME = "updates"
        private val DEFAULT_COLUMNS = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)

        fun updatesDir(context: Context): File = File(context.filesDir, UPDATES_DIR_NAME)

        fun uriFor(apkFile: File): Uri {
            require(VersionComparator.isSafeApkFileName(apkFile.name)) {
                "Invalid APK file name: ${apkFile.name}"
            }
            return Uri.Builder()
                .scheme("content")
                .authority(AUTHORITY)
                .appendPath(apkFile.name)
                .build()
        }
    }
}
