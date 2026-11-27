package com.mrfeng.kivotoschat

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToLong

private const val TRANSCRIPTION_MAX = 24 * 1024 * 1024
private val transcriptionMedia = mapOf("wav" to "audio/wav", "mp3" to "audio/mpeg", "mpga" to "audio/mpeg",
    "m4a" to "audio/mp4", "mp4" to "video/mp4", "mpeg" to "video/mpeg", "webm" to "video/webm",
    "ogg" to "audio/ogg", "flac" to "audio/flac")

internal data class TranscriptionResult(val text: String, val subtitles: String?)

internal fun transcriptionEndpoint(value: String): URI {
    val uri = URI(value.trim())
    require(uri.scheme.equals("https", true) && !uri.host.isNullOrBlank() &&
        uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null) { "请填写 HTTPS 转写接口地址。" }
    require(uri.path.orEmpty().endsWith("/audio/transcriptions")) { "接口地址须以 /audio/transcriptions 结尾。" }
    return uri
}

internal fun transcriptionResult(raw: String): TranscriptionResult {
    val json = JSONObject(raw)
    val text = (json.opt("text") as? String).orEmpty().trim()
    require(text.isNotBlank() && text.length <= 300_000) { "接口没有返回可用的转写正文。" }
    val segments = json.optJSONArray("segments")
    if (segments == null || segments.length() == 0) return TranscriptionResult(text, null)
    require(segments.length() <= 5000) { "字幕段落过多。" }
    fun stamp(ms: Long): String = String.format(Locale.ROOT, "%02d:%02d:%02d,%03d",
        ms / 3_600_000, ms / 60_000 % 60, ms / 1000 % 60, ms % 1000)
    var lastStart = -1L
    val srt = buildString {
        for (index in 0 until segments.length()) {
            val row = segments.getJSONObject(index)
            fun timestamp(name: String): Long {
                val seconds = (row.opt(name) as? Number)?.toDouble() ?: error("字幕缺少有效时间戳。")
                require(seconds.isFinite() && seconds in 0.0..359999.999) { "字幕时间戳超出范围。" }
                return (seconds * 1000).roundToLong()
            }
            val start = timestamp("start")
            val end = timestamp("end")
            require(start >= lastStart && end > start) { "字幕时间戳顺序无效。" }
            lastStart = start
            val cue = (row.opt("text") as? String).orEmpty().trim().lineSequence()
                .map(String::trim).filter(String::isNotEmpty).joinToString("\n")
            require(cue.isNotBlank() && cue.length <= 6000 && '\u0000' !in cue) { "字幕内容无效。" }
            append(index + 1).append('\n').append(stamp(start)).append(" --> ").append(stamp(end))
                .append('\n').append(cue).append("\n\n")
        }
    }
    return TranscriptionResult(text, srt)
}

private suspend fun transcribeMedia(endpoint: URI, key: String, model: String, withTimings: Boolean,
                                   file: File, ext: String, control: ReplyControl): TranscriptionResult =
    withContext(Dispatchers.IO) {
        require(key.length <= 512 && key.none { it.isISOControl() } && Regex("[A-Za-z0-9._:-]{1,160}").matches(model))
        require(file.length() in 1..TRANSCRIPTION_MAX.toLong())
        val mime = transcriptionMedia.getValue(ext)
        val boundary = "Kivotos-" + UUID.randomUUID()
        val prefix = ("--$boundary\r\nContent-Disposition: form-data; name=\"model\"\r\n\r\n$model\r\n" +
            "--$boundary\r\nContent-Disposition: form-data; name=\"response_format\"\r\n\r\n" +
            (if (withTimings) "verbose_json" else "json") +
            "\r\n--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"recording.$ext\"\r\n" +
            "Content-Type: $mime\r\n\r\n").toByteArray()
        val footer = "\r\n--$boundary--\r\n".toByteArray()
        val connection = endpoint.toURL().openModelConnection()
        try {
            control.attach(connection)
            connection.instanceFollowRedirects = false
            connection.requestMethod = "POST"
            connection.connectTimeout = 15000
            connection.readTimeout = 180_000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            if (key.isNotBlank()) connection.setRequestProperty("Authorization", "Bearer $key")
            connection.setFixedLengthStreamingMode(prefix.size + file.length() + footer.size)
            connection.outputStream.use { output ->
                output.write(prefix)
                file.inputStream().use { input ->
                    val buffer = ByteArray(32768)
                    while (true) {
                        control.checkStopped()
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                    }
                }
                output.write(footer)
            }
            val status = connection.responseCode
            if (status !in 200..299) throw IOException("转写接口返回 HTTP $status。请核对地址、模型及所选格式。")
            val raw = connection.inputStream.use { readBounded(it, 2 * 1024 * 1024) }.toString(Charsets.UTF_8)
            control.checkStopped()
            transcriptionResult(raw)
        } finally { control.detach(); connection.disconnect() }
    }

@Composable
internal fun MediaTranscriptionPage(close: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val config = remember { ApiConfigStore(context, "media-transcription.enc", "kivotos-media-transcription-v1") }
    var endpoint by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("") }
    var model by remember { mutableStateOf("gpt-transcribe") }
    var timings by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Pair<Uri, String>?>(null) }
    var control by remember { mutableStateOf<ReplyControl?>(null) }
    var result by remember { mutableStateOf<TranscriptionResult?>(null) }
    var issue by remember { mutableStateOf("") }
    var pendingExport by remember { mutableStateOf("") }
    LaunchedEffect(config) {
        try {
            val saved = config.load()
            if (endpoint.isBlank()) {
                endpoint = saved.baseUrl
                key = saved.apiKey
                if (saved.model.isNotBlank()) model = saved.model
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { issue = "未能读取上次转写配置，请重新填写。" }
    }
    DisposableEffect(Unit) { onDispose { control?.stop() } }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            issue = ""
            try {
                val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: error("无法读取文件名。")
                require(name.substringAfterLast('.').lowercase(Locale.ROOT) in transcriptionMedia) { "所选文件格式不支持。" }
                selected = uri to name
                result = null
            } catch (e: Exception) { issue = e.message.orEmpty() }
        }
    }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val text = pendingExport
        pendingExport = ""
        if (uri != null && text.isNotBlank()) scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    requireNotNull(context.contentResolver.openOutputStream(uri)).use { it.write(text.toByteArray(Charsets.UTF_8)) }
                }
                issue = "已保存。"
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { issue = "保存失败，请重新选择位置。" }
        }
    }
    TaskPage("音视频转写", close) {
        Text("转写会把这一份文件发送到下面的接口。上限 24 MiB，时间轴取自接口实际返回。")
        OutlinedTextField(endpoint, { endpoint = it.take(500) }, label = { Text("HTTPS 转写接口") },
            singleLine = true, enabled = control == null, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(model, { model = it.take(160) }, label = { Text("转写模型") }, singleLine = true, enabled = control == null)
        OutlinedTextField(key, { key = it.take(512) }, label = { Text("独立访问密钥") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(), enabled = control == null)
        Row { Checkbox(timings, { timings = it }, enabled = control == null); Text("请求字幕时间轴", Modifier.padding(top = 10.dp)) }
        OutlinedButton(onClick = { picker.launch(arrayOf("audio/*", "video/*")) }, enabled = control == null) { Text("选择音频或视频") }
        selected?.let { Text(it.second) }
        Button(enabled = selected != null && endpoint.isNotBlank() && model.isNotBlank() && control == null, onClick = {
            val (uri, name) = selected ?: return@Button
            val active = ReplyControl()
            control = active
            result = null
            issue = ""
            scope.launch {
                try {
                    val target = transcriptionEndpoint(endpoint)
                    val ext = name.substringAfterLast('.').lowercase(Locale.ROOT)
                    val temporary = withContext(Dispatchers.IO) { stageTranscription(context, uri, active) }
                    try {
                        result = transcribeMedia(target, key, model, timings, temporary, ext, active)
                        if (key.isNotBlank()) config.save(ApiConfig(target.toString(), key, model))
                    } finally { temporary.delete() }
                } catch (e: CancellationException) {
                    if (!active.isStopped) throw e
                    issue = "转写等待已停止。"
                } catch (e: Exception) { issue = if (active.isStopped) "转写等待已停止。" else friendlyApiError(e) }
                finally { control = null }
            }
        }) { Text("确认上传并转写") }
        if (control != null) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            TextButton(onClick = { control?.stop() }) { Text("停止等待") }
        }
        if (issue.isNotBlank()) Text(issue)
        result?.let { output ->
            SelectionContainer { Text(output.text.take(5000)) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { pendingExport = output.text; exporter.launch("转写.txt") }) { Text("保存 TXT") }
                output.subtitles?.let { subtitles ->
                    OutlinedButton(onClick = { pendingExport = subtitles; exporter.launch("字幕.srt") }) { Text("保存 SRT") }
                }
            }
        }
    }
}

private fun stageTranscription(context: Context, uri: Uri, control: ReplyControl): File {
    val file = File.createTempFile("media-transcribe-", ".tmp", context.cacheDir)
    try {
        requireNotNull(context.contentResolver.openInputStream(uri)).use { input ->
            file.outputStream().use { out ->
                val buffer = ByteArray(65536)
                var total = 0
                while (true) {
                    control.checkStopped()
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= TRANSCRIPTION_MAX) { "文件超过 24 MiB，请先剪出需要转写的片段。" }
                    out.write(buffer, 0, count)
                }
                require(total > 0) { "文件为空。" }
            }
        }
        return file
    } catch (error: Exception) { file.delete(); throw error }
}
