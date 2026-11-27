package com.mrfeng.kivotoschat

import androidx.compose.runtime.*
import androidx.compose.material3.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI

private val snapshotIdPattern=Regex("[0-9]{10,17}-[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
private val snapshotShaPattern=Regex("[0-9a-f]{64}")
private val restoreIdPattern=Regex("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")
internal data class SnapshotVersion(val id: String,val path: String,val time: String,val size: Long,val sha256: String)
internal data class SnapshotText(val available: Boolean,val text: String,val truncated: Boolean)
internal data class SnapshotInspection(val version: SnapshotVersion,val currentExists: Boolean,val currentSha: String,val currentSize: Long,
    val current: SnapshotText,val selected: SnapshotText,val confirmation: String,val expiresAt: Long) {
    val canRestore get()=confirmation.isNotEmpty() && current.available && selected.available && currentSha!=version.sha256
}
internal fun snapshotRelativePath(value: String): Boolean = value.length in 1..400 && value.none {it.code<32 || it.code==127 || it==':'} &&
    !value.startsWith('/') && !value.startsWith('\\') && value.replace('\\','/').split('/').none {it.isEmpty() || it=="." || it==".." || it.endsWith(' ') || it.endsWith('.')}
private fun snapshotEnvelope(raw: JSONObject,action: String) {require(raw.getString("schema")=="snapshot-browser-v1" && raw.getString("source")=="pc-plugin" && raw.getString("action")==action) {"快照接口格式不匹配，请确认电脑和服务器已升级。"}}
private fun snapshotVersion(raw: JSONObject): SnapshotVersion {
    val id=raw.getString("id");val path=raw.getString("relativePath");val sha=raw.getString("sha256");val time=raw.getString("localTime");val size=raw.getLong("size")
    require(snapshotIdPattern.matches(id) && snapshotRelativePath(path) && snapshotShaPattern.matches(sha) && time.length in 1..64 && time.none {it.code<32} && size in 0..10485760L)
    return SnapshotVersion(id,path,time,size,sha)
}
internal fun parseSnapshotList(raw: JSONObject): List<SnapshotVersion> {
    snapshotEnvelope(raw,"list");val rows=raw.getJSONArray("snapshots");require(rows.length()<=20)
    return (0 until rows.length()).map {snapshotVersion(rows.getJSONObject(it))}.also {require(it.map {v->v.id}.distinct().size==it.size)}
}
internal fun parseSnapshotInspection(raw: JSONObject,id: String): SnapshotInspection {
    snapshotEnvelope(raw,"inspect");val row=raw.getJSONObject("snapshot");val version=snapshotVersion(row)
    require(version.id==id && row.getBoolean("verified"))
    fun preview(key: String): SnapshotText {val p=row.getJSONObject(key);val text=p.getString("text");require(text.length<=6000);return SnapshotText(p.getBoolean("available"),text,p.getBoolean("truncated"))}
    val current=row.getJSONObject("current");val exists=current.getBoolean("exists");val sha=current.getString("sha256");val size=current.getLong("size")
    require((if(exists) snapshotShaPattern.matches(sha) else sha=="missing") && size in 0..10485760L && (exists || size==0L))
    val selected=preview("snapshotPreview");val currentPreview=preview("currentPreview");val restorable=raw.getBoolean("restorable")
    val nonce=if(restorable) raw.getString("confirmation") else ""
    require(!restorable || (restoreIdPattern.matches(nonce) && selected.available && currentPreview.available))
    return SnapshotInspection(version,exists,sha,size,currentPreview,selected,nonce,raw.getLong("expiresAt"))
}
internal fun snapshotDifference(current: String,selected: String): List<Pair<Boolean,String>> {
    val a=current.lines();val b=selected.lines();var start=0
    while(start<minOf(a.size,b.size) && a[start]==b[start]) start++
    var endA=a.size;var endB=b.size
    while(endA>start && endB>start && a[endA-1]==b[endB-1]) {endA--;endB--}
    return (a.subList(start,endA).map {false to it}+b.subList(start,endB).map {true to it}).take(80)
}
internal fun snapshotRestoreRequest(view: SnapshotInspection,operationId: String,now: Long=System.currentTimeMillis()): JSONObject {
    require(view.canRestore && now<view.expiresAt && restoreIdPattern.matches(operationId)) {"预览已失效或无需恢复，请重新校验版本。"}
    return JSONObject().put("action","restore").put("id",view.version.id).put("expected",view.currentSha).put("confirmation",view.confirmation).put("operationId",operationId).put("confirm",true)
}
internal fun snapshotRestoreResult(raw: JSONObject,view: SnapshotInspection,operationId: String): String {
    snapshotEnvelope(raw,"restore")
    require(raw.getString("id")==view.version.id && raw.getString("operationId")==operationId && raw.getString("relativePath")==view.version.path && raw.getString("sha256")==view.version.sha256)
    val restored=raw.getBoolean("restored");val ids=raw.getJSONArray("recoverySnapshotIds");require(ids.length()<=20)
    val recovery=(0 until ids.length()).map {ids.getString(it).also {id->require(snapshotIdPattern.matches(id))}}
    require(!restored || !view.currentExists || recovery.isNotEmpty()) {"恢复前备份信息缺失，请核对电脑，勿重复提交。"}
    return "电脑恢复接口直接返回："+(if(restored) "已恢复并读取核对。" else "内容已经相同，无需重复写入。")+"\n文件：${view.version.path}\n选择版本：${view.version.id}\nSHA256：${view.version.sha256}"+
        (if(recovery.isNotEmpty()) "\n恢复前保护快照：\n"+recovery.joinToString("\n") else "")+"\n操作编号：$operationId\n这是操作结束时的校验记录；文件之后仍可能被其他程序修改。"
}
internal suspend fun requestSnapshotApi(config: ApiConfig,payload: JSONObject,control: ReplyControl): JSONObject = withContext(Dispatchers.IO) {
    validateOpenClawTaskConfig(config)
    val endpoint=openClawModelsEndpoint(config.baseUrl).removeSuffix("/models")+"/snapshots"
    val body=payload.toString().toByteArray(Charsets.UTF_8);require(body.size<=4096)
    val connection=URI(endpoint).toURL().openConnection() as HttpURLConnection
    try {
        control.attach(connection);control.checkStopped();connection.requestMethod="POST";connection.instanceFollowRedirects=false
        connection.connectTimeout=15000;connection.readTimeout=60000;connection.doOutput=true
        connection.setRequestProperty("Authorization","Bearer ${config.apiKey}");connection.setRequestProperty("Content-Type","application/json; charset=utf-8");connection.setFixedLengthStreamingMode(body.size)
        connection.outputStream.use {it.write(body)}
        val code=connection.responseCode
        require(code==200) {when(code) {409->"预览已过期、文件发生变化或上次恢复状态未确认。请核对电脑并重新预览，不要直接重复恢复。";404->"快照浏览接口未安装，请更新电脑插件和服务器桥接。";else->"快照接口HTTP $code，请检查连接与部署版本。"}}
        val raw=connection.inputStream.use {readBounded(it,256*1024)}.toString(Charsets.UTF_8);control.checkStopped();JSONObject(raw)
    } finally {control.detach();connection.disconnect()}
}

@Composable
internal fun SnapshotHistoryDialog(vm: ChatViewModel,owner: String,initialFile: String="",dismiss: ()->Unit) {
    val scope=rememberCoroutineScope();var busy by remember {mutableStateOf(false)};var notice by remember {mutableStateOf("只读列出版本后，选择一个版本查看内容和差异。")}
    var file by remember(owner,initialFile) {mutableStateOf(initialFile.takeIf {snapshotRelativePath(it)}.orEmpty())};var versions by remember {mutableStateOf<List<SnapshotVersion>>(emptyList())};var view by remember {mutableStateOf<SnapshotInspection?>(null)}
    var confirming by remember {mutableStateOf(false)};var control by remember {mutableStateOf<ReplyControl?>(null)}
    DisposableEffect(Unit) {onDispose {control?.stop()}}
    fun load(id: String?=null) {
        if(busy || vm.busy) return
        if(id==null && file.isNotBlank() && !snapshotRelativePath(file.trim())) {notice="请填写工作目录内的相对文件路径。";return}
        busy=true;view=null;notice="正在读取电脑快照…";val active=ReplyControl();control=active
        scope.launch {
            try {
                val p=JSONObject().put("action",if(id==null) "list" else "inspect")
                if(id!=null) p.put("id",id) else {p.put("limit",20);if(file.isNotBlank()) p.put("file",file.trim())}
                val raw=requestSnapshotApi(vm.openClawStore.load(),p,active)
                if(id==null) {versions=parseSnapshotList(raw);notice=if(versions.isEmpty()) "没有找到保护快照。新建文件的第一次写入不会生成旧版本。" else "最近${versions.size}个版本；列表尚未完整校验哈希，点击版本进行校验。";if(raw.optInt("invalidRecordCount",0)>0) notice+=" 有异常元数据被跳过，请核对电脑。"}
                else {view=parseSnapshotInspection(raw,id);notice="版本已校验。预览最多展示每份内容的6000字，可能截断。"}
            } catch(e:Exception) {if(e !is CancellationException) notice=e.message ?: "读取失败。"} finally {busy=false;control=null}
        }
    }
    LaunchedEffect(owner,initialFile) {if(initialFile.isNotEmpty() && snapshotRelativePath(initialFile)) load()}
    TaskPage("电脑历史版本",dismiss) {
        Text("直接读取电脑保护快照，不调用模型。恢复需要预览后单独确认。")
        OutlinedTextField(file,{file=it.take(400)},Modifier.fillMaxWidth(),label={Text("相对路径（留空列出最近版本）")},enabled=!busy,singleLine=true)
        TextButton(enabled=!busy && !vm.busy,onClick={load()}) {Text("读取版本列表")}
        Text(notice)
        if(view==null) versions.forEach {v -> Card(Modifier.fillMaxWidth()) {Column(Modifier.padding(12.dp)) {
            Text(v.path);Text(v.time+" · "+v.size+"字节");SelectionContainer {Text(v.id,style=MaterialTheme.typography.bodySmall)}
            TextButton(enabled=!busy && !vm.busy,onClick={load(v.id)}) {Text("校验与预览此版本")}
        }}}
        view?.let {v ->
            Text(v.version.path,style=MaterialTheme.typography.titleMedium)
            SelectionContainer {Text("版本：${v.version.id}\n时间：${v.version.time}\n历史 SHA256：${v.version.sha256}\n当前 SHA256：${v.currentSha}")}
            if(v.currentSha==v.version.sha256) Text("当前内容与这个快照完全相同，无需恢复。")
            else Text(if(v.currentExists) "当前文件与所选版本不同。下方对照仅是内容预览，最终将恢复完整快照。" else "当前文件不存在；确认后将按历史版本恢复这个文件。")
            if(v.current.available && v.selected.available && v.currentSha!=v.version.sha256) {
                Text("差异区段（− 当前，＋ 历史）",style=MaterialTheme.typography.titleMedium)
                val difference=snapshotDifference(v.current.text,v.selected.text)
                if(difference.isEmpty()) Text("预览片段相同，完整文件哈希不同；差异可能在截断部分、换行编码或字节标记中。")
                difference.forEach {(added,line)->Text((if(added) "＋ " else "− ")+line.take(240),color=if(added) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)}
                Text("按行展示首尾共同内容之间的区段，最多80行、每行240字；区段可能包含未变的中间行，不是完整逐字符差异。",style=MaterialTheme.typography.bodySmall)
            }
            Text("当前文件",style=MaterialTheme.typography.titleMedium)
            SelectionContainer {Text(if(!v.currentExists) "（不存在）" else if(v.current.available) v.current.text.ifEmpty {"（空文件）"} else "（不支持文本预览）")}
            if(v.current.truncated) Text("当前内容预览已截断。")
            Text("所选历史版本",style=MaterialTheme.typography.titleMedium)
            SelectionContainer {Text(if(v.selected.available) v.selected.text.ifEmpty {"（空文件）"} else "（不支持文本预览）")}
            if(v.selected.truncated) Text("历史内容预览已截断。")
            TextButton(enabled=!busy && !vm.busy,onClick={load(v.version.id)}) {Text("重新校验并刷新预览")}
            TextButton(enabled=!busy && !vm.busy && v.canRestore,onClick={confirming=true}) {Text("恢复为这个版本",color=MaterialTheme.colorScheme.error)}
        }
    }
    if(confirming) view?.let {v -> AlertDialog(onDismissRequest={confirming=false},title={Text("确认恢复文件？")},text={Column(Modifier.verticalScroll(rememberScrollState())) {
        Text("文件：${v.version.path}\n版本时间：${v.version.time}\n版本编号：${v.version.id}")
        Text("将用完整历史内容替换当前文件。电脑会先保存当前内容的保护快照，重新核对当前哈希，再执行恢复。文件变化、预览过期或备份失败会停止。")
        if(v.current.truncated || v.selected.truncated) Text("你看到的是截断预览，恢复会使用完整版本。")
        Text("断线或停止等待不代表操作取消；不会自动重试。恢复记录会回到本对话。")
    }},confirmButton={TextButton(enabled=!vm.busy,onClick={if(vm.restoreComputerSnapshot(owner,v)) {confirming=false;dismiss()} else {confirming=false;notice=vm.error.orEmpty()}}) {Text("确认恢复")}},dismissButton={TextButton(onClick={confirming=false}) {Text("取消")}})}
}

internal fun restoreStatusText(raw: JSONObject,task: AssistantTask): Pair<Boolean,String> {
    require(task.kind=="computer_restore" && task.executor=="openclaw")
    snapshotEnvelope(raw,"status");val input=JSONObject(task.input)
    val id=input.getString("snapshotId");val path=input.getString("path")
    val operationId=input.optString("operationId",task.id);require(restoreIdPattern.matches(operationId))
    require(snapshotIdPattern.matches(id) && snapshotRelativePath(path) && raw.getString("id")==id && raw.getString("operationId")==operationId)
    return when(raw.getString("state")) {
        "done" -> {
            val result=raw.getJSONObject("result");val sha=result.getString("sha256")
            require(snapshotShaPattern.matches(sha) && (!input.has("snapshotSha") || input.getString("snapshotSha")==sha))
            val version=SnapshotVersion(id,path,"",0,sha)
            val view=SnapshotInspection(version,input.getString("expected")!="missing",input.getString("expected"),0,SnapshotText(false,"",false),SnapshotText(false,"",false),"",0)
            true to ("已按操作编号取回电脑保存的恢复结果（历史记录，并非重新恢复或校验当前文件）：\n"+snapshotRestoreResult(result,view,operationId))
        }
        "pending" -> false to "电脑存在这次恢复的待确认记录。它不代表仍在运行，也不能确认完成。请核对电脑记录与当前文件，不要重复恢复。"
        "missing" -> false to "电脑未找到这个操作编号的记录；不能据此断定没有执行。请核对连接的电脑、部署版本和文件状态。"
        "unknown" -> false to "电脑记录损坏或身份不匹配，无法确认恢复结果。请到电脑核对，不要重复恢复。"
        else -> error("恢复状态格式无效。")
    }
}

internal fun taskSnapshotPaths(task: AssistantTask): List<String> {
    if(task.executor!="openclaw") return emptyList()
    if(task.kind=="computer_restore") return try {listOf(JSONObject(task.input).getString("path")).filter(::snapshotRelativePath)} catch(_:Exception) {emptyList()}
    if(task.kind!="computer_files" || task.toolReceipt.isBlank()) return emptyList()
    return try {
        val raw=JSONObject(validatedToolReceipt(JSONObject(task.toolReceipt),task.kind))
        if(raw.optBoolean("unavailable")) return emptyList()
        val events=raw.getJSONArray("events")
        val paths=(0 until events.length()).reversed().mapNotNull {i->
            val e=events.getJSONObject(i)
            e.optString("path").takeIf {e.optString("status")=="returned" && e.optString("tool") in setOf("read","write","edit") && snapshotRelativePath(it)}
        }.distinct()
        paths.filterNot {it.replace('\\','/').startsWith(".backups/",ignoreCase=true)}.ifEmpty {paths}.take(20)
    } catch(_:Exception) {emptyList()}
}
