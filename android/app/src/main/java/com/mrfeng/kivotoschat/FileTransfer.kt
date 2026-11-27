package com.mrfeng.kivotoschat

import android.content.Context
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID

private val downloadLock = Mutex()
private fun downloadStageFolder(context: Context) = File(context.filesDir, "resumable-downloads-v1")

internal suspend fun clearLocalTransferCache(context: Context, store: ResourceFileStore) = withContext(Dispatchers.IO) {
    downloadLock.withLock {
        store.clearDerivedCache() + deleteCacheFiles(
            downloadStageFolder(context).listFiles().orEmpty().filter { it.isFile && it.extension=="partial" }
        )
    }
}

private const val TRANSFER_CHUNK_BYTES = 640 * 1024
internal data class TransferFile(val id: String, val name: String, val size: Long, val hash: String, val offset: Long, val state: String) {
    companion object {
        fun read(j: JSONObject): TransferFile = TransferFile(
            j.getString("id"), j.getString("name"), j.getLong("size"), j.getString("sha256"), j.getLong("offset"), j.getString("state")
        ).also {
            require(UUID.fromString(it.id).toString() == it.id && it.size > 0L && it.offset in 0..it.size)
            require(it.hash.matches(Regex("[0-9a-f]{64}")) && it.state in setOf("partial", "checking", "complete", "checksum-failed"))
            require(it.state != "complete" || it.offset == it.size)
            require(it.name.length in 1..116 && it.name !in setOf(".", "..") &&
                it.name.none { ch -> ch.isISOControl() || ch in setOf('/', 92.toChar(), ':') })
        }
    }
}
private data class QqTransferDestination(val id:String,val peer:String,val revision:Int,val kind:String){
    val label get()=(if(kind=="group")"QQ群 " else "QQ 私聊 ")+peer
}

private data class OpenedWorkflowBundle(val local: LocalResourceFile, val contents: WorkflowBundle)

private fun qqTransferStatus(result:JSONObject):String = when(result.getString("state")){
    "accepted" -> "QQ 接口已接受文件，请在接收端核对。"
    "missing" -> "服务器还没有这条发送记录，请确认 QQ 是否已收到。"
    else -> "QQ 发送结果未确认，请先在接收端核对。"
}

private fun transferBody(action: String, id: String) = JSONObject().put("action", action).put("id", id)

internal suspend fun fileTransferRpc(config: ApiConfig, body: JSONObject, timeout: Int = 30000): JSONObject {
    return try {
        cloudRequest(config, "/cloud/workshop/file-transfer", body, timeout)
    } catch (e: IllegalArgumentException) {
        val reason = when {
            e.message.orEmpty().endsWith("HTTP 401") -> "原件中转未通过认证（HTTP 401）。请核对应用服务器访问令牌。"
            e.message.orEmpty().endsWith("HTTP 404") -> "服务器尚未支持文件中转，请先更新。"
            e.message.orEmpty().endsWith("HTTP 413") -> "服务器拒绝了上传分块（HTTP 413）。请检查原件中转的代理请求大小配置。"
            e.message.orEmpty().endsWith("HTTP 502") || e.message.orEmpty().endsWith("HTTP 503") -> "原件中转服务暂不可用，请刷新服务器状态后按原件继续。"
            e.message.orEmpty().endsWith("HTTP 409") -> "服务器拒绝继续，可能是空间不足、记录过期或校验不一致。请刷新进度。"
            else -> e.message
        }
        throw IllegalArgumentException(reason, e)
    }
}

internal suspend fun uploadOriginal(
    config: ApiConfig, row: LocalResourceFile, original: File, progress: (Long) -> Unit
): TransferFile = withContext(Dispatchers.IO) {
    var remote = TransferFile.read(fileTransferRpc(config, transferBody("begin", row.id)
        .put("name", row.name).put("size", row.size).put("sha256", row.hash)).getJSONObject("file"))
    require(remote.id == row.id && remote.hash == row.hash && remote.size == row.size && remote.name == row.name)
    require(remote.state != "checksum-failed") { "此文件的旧传输校验失败。请删除服务器记录后重传。" }
    progress(remote.offset)
    if (remote.state == "complete") return@withContext remote
    RandomAccessFile(original, "r").use { stream ->
        require(stream.length() == row.size)
        while (remote.offset < row.size) {
            currentCoroutineContext().ensureActive()
            val start = remote.offset
            val data = ByteArray(minOf(TRANSFER_CHUNK_BYTES.toLong(), row.size - start).toInt())
            stream.seek(start)
            stream.readFully(data)
            val reply = fileTransferRpc(config, transferBody("append", row.id).put("offset", start)
                .put("chunk", Base64.encodeToString(data, Base64.NO_WRAP)).put("sha256", researchHash(data)))
            remote = TransferFile.read(reply.getJSONObject("file"))
            require(remote.id == row.id && remote.hash == row.hash && remote.size == row.size && remote.offset == start + data.size)
            progress(remote.offset)
        }
    }
    withTimeoutOrNull(180000) {
        var verified = TransferFile.read(fileTransferRpc(config, transferBody("finish", row.id)).getJSONObject("file"))
        while (verified.state == "checking") {
            delay(1500)
            verified = TransferFile.read(fileTransferRpc(config, transferBody("status", row.id)).getJSONObject("file"))
        }
        require(verified.id == row.id && verified.hash == row.hash && verified.size == row.size && verified.state == "complete") {
            "服务器整文件校验未通过。"
        }
        verified
    } ?: error("服务器仍在校验。可按原文件继续查看结果。")
}

internal suspend fun downloadOriginal(
    context: Context, config: ApiConfig, remote: TransferFile, limits: ResourceCapacity, progress: (Long) -> Unit
): LocalResourceFile = withContext(Dispatchers.IO) {
    downloadLock.withLock {
        require(remote.state == "complete" && remote.size <= limits.fileMB * MIB) { "文件未传完，或超过本机单文件上限。" }
        val folder = downloadStageFolder(context).apply { mkdirs() }
        val stage = File(folder, companionSourceKey(config) + "-" + remote.id + "-" + remote.hash + ".partial")
        val store = resourceFileStore(context)
        store.list().firstOrNull { it.hash == remote.hash && it.size == remote.size && it.name == remote.name }?.let {
            stage.delete()
            return@withLock it
        }
        val scope = currentCoroutineContext()
        RandomAccessFile(stage, "rw").use { stream ->
            var offset = stream.length()
            if (offset > remote.size) offset = 0
            if (offset != remote.size) offset -= offset % TRANSFER_CHUNK_BYTES
            stream.setLength(offset)
            progress(offset)
            while (offset < remote.size) {
                scope.ensureActive()
                val expected = minOf(TRANSFER_CHUNK_BYTES.toLong(), remote.size - offset).toInt()
                require(folder.usableSpace > 64 * MIB + expected) { "本机空间不足，已保留已下载部分。" }
                val reply = fileTransferRpc(config, transferBody("read", remote.id).put("offset", offset))
                val data = Base64.decode(reply.getString("chunk"), Base64.NO_WRAP)
                require(reply.getLong("offset") == offset && reply.getLong("next") == offset + expected &&
                    data.size == expected && researchHash(data) == reply.getString("sha256")) { "下载分块校验失败。" }
                stream.seek(offset)
                stream.write(data)
                stream.fd.sync()
                offset += data.size
                progress(offset)
            }
        }
        store.acceptDownload(remote.name, stage, remote.size, remote.hash, limits) { scope.ensureActive() }
    }
}

@Composable
internal fun FileTransferPanel(
    vm: ChatViewModel, selected: LocalResourceFile?, importing: Boolean,
    pick: () -> Unit, refreshLocal: suspend () -> Unit,
    localFiles: List<LocalResourceFile>, selectLocal: (LocalResourceFile) -> Unit, importNotice: String
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<TransferFile>?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var workflowsOnly by rememberSaveable { mutableStateOf(false) }
    var visibleCount by rememberSaveable { mutableIntStateOf(20) }
    var openedBundle by remember { mutableStateOf<OpenedWorkflowBundle?>(null) }
    var exporting by remember { mutableStateOf<Pair<LocalResourceFile, WorkflowBundleMember>?>(null) }
    var savingMember by remember { mutableStateOf(false) }
    var showLocalFiles by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf<Job?>(null) }
    var deleting by remember { mutableStateOf<TransferFile?>(null) }
    var confirmUpload by remember { mutableStateOf<LocalResourceFile?>(null) }
    var qqFile by remember { mutableStateOf<TransferFile?>(null) }
    var qqDestinationSource by remember { mutableStateOf("") }
    var destinations by remember { mutableStateOf(emptyList<QqTransferDestination>()) }
    var destination by remember { mutableStateOf<QqTransferDestination?>(null) }
    var qqRequest by rememberSaveable { mutableStateOf("") }
    var qqRequestSource by rememberSaveable { mutableStateOf("") }
    var sendingToQq by remember { mutableStateOf(false) }
    var qqHistory by remember { mutableStateOf<org.json.JSONArray?>(null) }
    var current by remember { mutableLongStateOf(0) }
    var total by remember { mutableLongStateOf(0) }

    fun run(operation: suspend (ApiConfig) -> Unit) {
        if (pending != null) return
        val config = vm.cloudConfig.copy()
        current = 0
        total = 0
        note = ""
        pending = scope.launch(start = CoroutineStart.LAZY) {
            try {
                operation(config)
            } catch (e: CancellationException) {
                note = "已停止等待。再次选择同一文件可从已确认的位置继续。"
                throw e
            } catch (e: Exception) {
                note = e.message ?: "传输未完成。"
            } finally {
                pending = null
            }
        }
        pending?.start()
    }
    suspend fun refresh(config: ApiConfig) {
        val data = fileTransferRpc(config, JSONObject().put("action", "list")).getJSONArray("files")
        items = List(data.length()) { TransferFile.read(data.getJSONObject(it)) }
    }
    val exportMember = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val selection = exporting
        exporting = null
        if (uri != null && selection != null) run { _ ->
            val (local, member) = selection
            savingMember = true
            try {
                withContext(Dispatchers.IO) {
                    val bytes = readWorkflowMember(resourceFileStore(context).file(local), member)
                    context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) }
                        ?: error("无法写入所选位置。")
                }
                note = "${member.name} 已核对并另存。"
            } finally {
                savingMember = false
            }
        }
    }
    LaunchedEffect(Unit) {
        if (vm.cloudConfig.baseUrl.isNotBlank() && vm.cloudConfig.apiKey.isNotBlank()) run { refresh(it) }
    }

    Text("选文件后确认上传。完整原件进入中转库，可在其他设备下载。")
    Button(enabled = pending == null && !importing, onClick = pick) { Text("选择完整原件") }
    if(localFiles.isNotEmpty()) Box {
        TextButton(enabled=pending==null && !importing,onClick={showLocalFiles=true}){Text("从本机原件选择")}
        DropdownMenu(showLocalFiles,{showLocalFiles=false}){
            localFiles.forEach { row ->
                DropdownMenuItem(text={Text(row.name)},onClick={showLocalFiles=false;selectLocal(row)})
            }
        }
    }
    if(importing) {
        Text("正在把原件复制到手机，完成后可上传。")
        LinearProgressIndicator(Modifier.fillMaxWidth())
    }
    if(importNotice.isNotBlank()) Text(importNotice,color=MaterialTheme.colorScheme.error)
    if (selected != null) {
        Text(selected.name, style = MaterialTheme.typography.titleSmall)
        OutlinedButton(enabled = pending == null && !importing, onClick = { confirmUpload = selected }) {
            Text("上传原件／继续上传")
        }
    }
    if (pending != null) {
        if(!sendingToQq && !savingMember)TextButton(onClick={pending?.cancel()}){Text("暂停")}
        if(total>0){
            LinearProgressIndicator(progress={ (current.toDouble()/total).toFloat().coerceIn(0f,1f) },modifier=Modifier.fillMaxWidth())
            Text(android.text.format.Formatter.formatShortFileSize(context,current)+" / "+android.text.format.Formatter.formatShortFileSize(context,total))
        }else LinearProgressIndicator(Modifier.fillMaxWidth())
    }
    if (note.isNotBlank()) Text(note)
    HorizontalDivider()
    Text("服务器中转库", style = MaterialTheme.typography.titleMedium)
    Text("同一服务器令牌下的设备可见。中转文件七天未更新后清理。", style = MaterialTheme.typography.bodySmall)
    TextButton(enabled = pending == null, onClick = { run { refresh(it) } }) { Text("刷新中转列表") }
    OutlinedTextField(query, { query = it; visibleCount = 20 }, Modifier.fillMaxWidth(), singleLine = true,
        label = { Text("查找文件名或中转编号") },
        trailingIcon = { if (query.isNotEmpty()) TextButton(onClick = { query = ""; visibleCount = 20 }) { Text("清除") } })
    FilterChip(selected = workflowsOnly, onClick = { workflowsOnly = !workflowsOnly; visibleCount = 20 },
        label = { Text("只看流程包") })
    TextButton(enabled=pending==null,onClick={
        run { config ->
            val response=fileTransferRpc(config,JSONObject().put("action","qq-send-history"))
            require(companionSourceKey(config)==companionSourceKey(vm.cloudConfig)){"服务器已切换，请重新读取记录。"}
            qqHistory=response.getJSONArray("sends")
        }
    }) { Text("QQ 发送记录") }
    qqHistory?.let { history ->
        AlertDialog(onDismissRequest={qqHistory=null},title={Text("最近 QQ 发送记录")},text={
            Column(Modifier.heightIn(max=360.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
                if(history.length()==0)Text("暂无发送记录")
                for(index in 0 until history.length()){
                    val entry=history.getJSONObject(index)
                    val name=entry.optString("name").ifBlank{"旧版发送记录"}
                    val peer=entry.optString("peer")
                    val target=if(entry.optString("kind")=="group")" · QQ群 " else " · QQ 私聊 "
                    Text(name+if(peer.isBlank())"" else target+peer,style=MaterialTheme.typography.titleSmall)
                    Text(entry.getString("requestId"),style=MaterialTheme.typography.bodySmall)
                    Text(qqTransferStatus(entry),style=MaterialTheme.typography.bodySmall)
                }
            }
        },confirmButton={TextButton(onClick={qqHistory=null}){Text("关闭")}})
    }
    if (qqRequest.isNotBlank() && qqRequestSource==companionSourceKey(vm.cloudConfig)) {
        TextButton(enabled=pending==null,onClick={
            run { config ->
                val status=fileTransferRpc(config,JSONObject().put("action","qq-send-status").put("requestId",qqRequest))
                note=qqTransferStatus(status)
            }
        }) { Text("核对上一次 QQ 发送 · "+qqRequest.take(8)) }
    }
    Text("QQ 私聊可先发 /中转接收，再发一份 8 MiB 内的附件。",style=MaterialTheme.typography.bodySmall)
    val matches = remember(items, query, workflowsOnly) { filterTransferFiles(items.orEmpty(), query, workflowsOnly) }
    if (items != null && matches.isEmpty()) Text(if (items.orEmpty().isEmpty()) "暂无中转文件" else "没有匹配的中转文件")
    matches.take(visibleCount).forEach { file ->
        OutlinedCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(10.dp)) {
                Text(file.name)
                Text("${file.offset} / ${file.size} 字节 · ${when (file.state) {
                    "complete" -> "已校验"; "checking" -> "校验中"; "checksum-failed" -> "校验失败"; else -> "上传中"
                }}")
                Text("中转编号 ${file.id.take(8)}", style = MaterialTheme.typography.bodySmall)
                if (file.state == "complete" && file.isWorkflowBundle()) {
                    TextButton(enabled = pending == null, onClick = {
                        run { config ->
                            total = file.size
                            val local = downloadOriginal(context, config, file, ResourceSettings.current) { current = it }
                            refreshLocal()
                            val bundle = withContext(Dispatchers.IO) {
                                inspectWorkflowBundle(resourceFileStore(context).file(local), file.name, file.hash)
                            }
                            openedBundle = OpenedWorkflowBundle(local, bundle)
                        }
                    }) { Text("核对并查看包内文件") }
                }
                Row {
                    if (file.state == "complete") TextButton(enabled = pending == null, onClick = {
                        run { config ->
                            total = file.size
                            downloadOriginal(context, config, file, ResourceSettings.current) { current = it }
                            refreshLocal()
                            note = "完整原件已校验并保存到本地原件。"
                        }
                    }) { Text("保存到本机／续传") }
                    TextButton(enabled = pending == null, onClick = { deleting = file }) { Text("删除中转记录") }
                }
                TextButton(onClick = { clipboard.setText(AnnotatedString(file.id)) }) { Text("复制中转编号") }
                if(file.state=="complete" && file.size<=8*MIB) TextButton(enabled=pending==null,onClick={
                    run { config ->
                        val request=JSONObject().put("action","qq-destinations")
                        val response=try{
                            fileTransferRpc(config,JSONObject(request.toString()).put("includeGroups",true))
                        }catch(e:IllegalArgumentException){
                            if(!e.cause?.message.orEmpty().endsWith("HTTP 409"))throw e
                            fileTransferRpc(config,request)
                        }.getJSONArray("destinations")
                        destinations=List(response.length()){ index ->
                            val item=response.getJSONObject(index)
                            QqTransferDestination(item.getString("id"),item.getString("peer"),item.getInt("revision"),item.optString("kind","private"))
                        }
                        destination=null
                        qqDestinationSource=companionSourceKey(config)
                        if(destinations.isEmpty()) note="没有可发送的 QQ 私聊或已开启临时 Python 工具的群绑定。" else qqFile=file
                    }
                }) { Text("发送到 QQ") }
            }
        }
    }
    if (matches.size > visibleCount) TextButton(onClick = { visibleCount += 20 }) { Text("显示更多 · ${matches.size - visibleCount} 份") }
    openedBundle?.let { opened ->
        AlertDialog(onDismissRequest = { openedBundle = null }, title = { Text("流程包 · ${opened.contents.members.size} 份") },
            text = {
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("原流程 ${opened.contents.flowId.take(8)} · 整包和成员已核对")
                    if (savingMember) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (note.isNotBlank()) Text(note)
                    opened.contents.members.forEach { member ->
                        Text(member.name, style = MaterialTheme.typography.titleSmall)
                        Text("${member.size} 字节 · SHA256 ${member.hash.take(12)}", style = MaterialTheme.typography.bodySmall)
                        TextButton(enabled = pending == null && exporting == null, onClick = {
                            exporting = opened.local to member
                            exportMember.launch(member.name)
                        }) { Text("另存此文件") }
                    }
                }
            }, confirmButton = { TextButton(onClick = { openedBundle = null }) { Text("关闭") } })
    }
    qqFile?.let { file ->
        AlertDialog(onDismissRequest={qqFile=null},title={Text("把原件发送到 QQ？")},text={
            Column(Modifier.heightIn(max=300.dp).verticalScroll(rememberScrollState())) {
                Text(file.name)
                destinations.forEach { item ->
                    Row {
                        RadioButton(selected=item==destination,onClick={destination=item})
                        Text(item.label,Modifier.padding(top=12.dp))
                    }
                }
                if(destination?.kind=="group")Text("该文件将上传到所选群，群成员可能都能查看。",color=MaterialTheme.colorScheme.error)
            }
        },confirmButton={
            TextButton(enabled=destination!=null,onClick={
                val selectedRoute=destination ?: return@TextButton
                qqFile=null
                run { config ->
                    require(qqDestinationSource==companionSourceKey(config)) { "服务器已切换，请重新选择接收方。" }
                    qqRequest=UUID.randomUUID().toString()
                    qqRequestSource=companionSourceKey(config)
                    val request=transferBody("qq-send",file.id).put("routeId",selectedRoute.id)
                        .put("revision",selectedRoute.revision).put("requestId",qqRequest)
                    if(selectedRoute.kind=="group")request.put("kind","group")
                    sendingToQq=true
                    try{note=qqTransferStatus(fileTransferRpc(config,request,45000))}
                    finally{sendingToQq=false}
                }
            }) { Text(if(destination?.kind=="group")"确认发到所选群" else "确认发送原件") }
        },dismissButton={TextButton(onClick={qqFile=null}){Text("取消")}})
    }
    confirmUpload?.let { file ->
        AlertDialog(onDismissRequest = { confirmUpload = null }, title = { Text("上传完整原件？") },
            text = { Text(file.name + "\n将完整文件发送给你配置的服务器。可暂停，重新选择此原件会续传。") },
            confirmButton = { TextButton(onClick = {
                confirmUpload = null
                run { config ->
                    total = file.size
                    uploadOriginal(config, file, resourceFileStore(context).file(file)) { current = it }
                    refresh(config)
                    note = "上传完成，服务器已校验整文件。"
                }
            }) { Text("确认上传") } },
            dismissButton = { TextButton(onClick = { confirmUpload = null }) { Text("取消") } })
    }
    deleting?.let { file ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text("删除服务器中转文件？") },
            text = { Text(file.name) },
            confirmButton = { TextButton(onClick = {
                deleting = null
                run { config -> fileTransferRpc(config, transferBody("delete", file.id)); refresh(config) }
            }) { Text("删除") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("取消") } })
    }
}
