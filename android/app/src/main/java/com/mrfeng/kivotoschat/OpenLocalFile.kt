package com.mrfeng.kivotoschat

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

internal fun guessOpenMime(name: String, fallback: String = "application/octet-stream"): String {
    val ext = name.substringAfterLast('.', "").lowercase()
    return when (ext) {
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        "pdf" -> "application/pdf"
        "md", "txt", "log", "tsv" -> "text/plain"
        "csv" -> "text/csv"
        "html", "htm" -> "text/html"
        "json" -> "application/json"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        "zip" -> "application/zip"
        else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: fallback.ifBlank { "*/*" }
    }
}

private fun sanitizeOpenFileName(name: String): String {
    val cleaned = name.map { if (it in "/\\:*?\"<>|" || it.isISOControl()) '_' else it }.joinToString("").trim('.', ' ').take(120)
    return cleaned.ifBlank { "file.bin" }
}

private fun stageOpenFile(context: Context, key: String, displayName: String, write: (File) -> Unit): File {
    val dir = File(context.cacheDir, "open_files").apply { mkdirs() }
    val prefix = key.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(12).ifBlank { "open" }
    val target = File(dir, "${prefix}-${sanitizeOpenFileName(displayName)}")
    write(target)
    return target
}

internal suspend fun openLocalFileBytes(context: Context, key: String, displayName: String, mime: String, bytes: ByteArray): Result<String> = runCatching {
    val target = withContext(Dispatchers.IO) {
        stageOpenFile(context, key, displayName) { it.writeBytes(bytes) }
    }
    launchOpenIntent(context, target, guessOpenMime(displayName, mime))
    displayName
}

internal suspend fun openDeviceBlobFile(context: Context, fileId: String, displayName: String): Result<String> = runCatching {
    require(Regex("[a-zA-Z0-9_-]{8,80}").matches(fileId)) { "文件编号无效" }
    val blob = File(File(context.noBackupFilesDir, "device-files"), "$fileId.blob")
    require(blob.isFile) { "本机暂无原件，请先下载原件。" }
    val target = withContext(Dispatchers.IO) {
        stageOpenFile(context, fileId, displayName) { dst ->
            if (!dst.isFile || dst.length() != blob.length()) blob.copyTo(dst, overwrite = true)
        }
    }
    launchOpenIntent(context, target, guessOpenMime(displayName))
    displayName
}

private fun launchOpenIntent(context: Context, file: File, mime: String) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, mime)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    try {
        context.startActivity(Intent.createChooser(intent, "打开文件").apply {
            if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        })
    } catch (_: ActivityNotFoundException) {
        error("本机没有可打开此格式的应用，请点「另存文件」导出后查看。")
    }
}
