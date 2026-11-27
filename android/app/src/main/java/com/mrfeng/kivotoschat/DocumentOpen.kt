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

private val documentOperationId=Regex("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")
private val documentSha=Regex("[0-9a-f]{64}")
internal data class DocumentInspection(val file: String,val size: Long,val sha256: String,val confirmation: String,val expiresAt: Long,val originalSha256:String="",val originalSize:Long=0) {val versionChanged:Boolean get()=originalSha256.isNotBlank()&&originalSha256!=sha256}
internal data class DocumentOpenRecord(val operationId: String,val file: String,val sha256: String,val state: String="unknown",val delivery: String="",val windowObserved: Boolean=false,val sourceSha256:String="",val currentSize:Long=0)
internal fun documentOpenJson(record: DocumentOpenRecord): String = JSONObject().put("operationId",record.operationId).put("file",record.file).put("sha256",record.sha256).put("state",record.state).put("delivery",record.delivery).put("windowObserved",record.windowObserved).also{if(record.sourceSha256.isNotBlank())it.put("sourceSha256",record.sourceSha256).put("currentSize",record.currentSize)}.toString()
internal fun parseDocumentOpenRecord(raw: String): DocumentOpenRecord? = try {
    require(raw.length<=1500);val value=JSONObject(raw)
    DocumentOpenRecord(value.getString("operationId"),value.getString("file"),value.getString("sha256"),value.getString("state"),value.optString("delivery",""),value.optBoolean("windowObserved",false),value.optString("sourceSha256"),value.optLong("currentSize")).also {
        require(documentOperationId.matches(it.operationId) && validDocumentPath(it.file) && documentSha.matches(it.sha256) && it.state in setOf("unknown","requested","failed") && it.delivery in setOf("","interactive") && (!it.windowObserved || it.delivery=="interactive"))
        require(it.sourceSha256.isEmpty() || (documentSha.matches(it.sourceSha256) && it.sourceSha256!=it.sha256 && it.currentSize in 1..10485760))
        require(!value.has("confirmation"))
    }
} catch(_:Exception) {null}
internal fun documentRecordedVersion(task:AssistantTask,file:String):Pair<String,Long> {
    val receipt=JSONObject(validatedToolReceipt(JSONObject(task.toolReceipt),task.kind))
    require(!receipt.optBoolean("unavailable")&&receipt.optBoolean("storageOk")){"缺少文档原始工具记录。"}
    val rows=receipt.getJSONArray("events")
    val row=(0 until rows.length()).map{rows.getJSONObject(it)}.lastOrNull{it.optString("path")==file&&it.optString("status")=="returned"&&it.optJSONObject("observed")?.optString("sha256")?.let(documentSha::matches)==true} ?: error("缺少原始文档哈希。")
    val observed=row.getJSONObject("observed");return observed.getString("sha256") to observed.getLong("size")
}
private fun documentDesktopEnvelope(raw: JSONObject,action: String) {require(raw.getString("source")=="pc-plugin" && raw.getString("schema")=="kivotos-desktop-v1" && raw.getString("action")==action) {"电脑打开接口格式不匹配，请确认已升级。"}}
internal fun parseDocumentInspection(raw: JSONObject,file: String): DocumentInspection {
    documentDesktopEnvelope(raw,"inspect")
    val result=DocumentInspection(raw.getString("file"),raw.getLong("size"),raw.getString("sha256"),raw.getString("confirmation"),raw.getLong("expiresAt"))
    require(result.file==file && validDocumentPath(file) && result.size in 1..10485760 && documentSha.matches(result.sha256) && documentOperationId.matches(result.confirmation) && result.expiresAt>0)
    return result
}
internal fun documentOpenRequest(view: DocumentInspection,id: String,now: Long=System.currentTimeMillis()): JSONObject {
    require(validDocumentPath(view.file) && documentSha.matches(view.sha256) && documentOperationId.matches(id) && documentOperationId.matches(view.confirmation) && now<view.expiresAt) {"校验已过期，请重新校验后确认打开。"}
    return JSONObject().put("action","open").put("file",view.file).put("expected",view.sha256).put("confirmation",view.confirmation).put("operationId",id).put("confirm",true)
}
internal fun documentOpenResult(raw: JSONObject,record: DocumentOpenRecord): String {
    documentDesktopEnvelope(raw,"open")
    if(raw.opt("requested")==false) {
        require(raw.getString("file")==record.file && raw.getString("operationId")==record.operationId && raw.getString("code") in setOf("DESKTOP_OFFLINE","OPEN_EXPIRED","FILE_CHANGED","NO_ASSOCIATION","LAUNCH_FAILED"))
        return "已确认本次未打开："+when(raw.getString("code")){"DESKTOP_OFFLINE"->"桌面节点未就绪，请检查电脑登录与桌面节点";"OPEN_EXPIRED"->"请求已过期，未执行";"FILE_CHANGED"->"文档已变化，请重新生成或核对";"NO_ASSOCIATION"->"电脑没有关联Office应用";else->"Windows未能启动应用"}+"。处理原因后可重新校验并确认。"
    }
    require(raw.getString("file")==record.file && raw.getString("sha256")==record.sha256 && raw.getString("operationId")==record.operationId && raw.getBoolean("requested") && raw.getLong("size") in 1..10485760)
    if(raw.has("delivery") || raw.has("windowObserved")) require(raw.getString("delivery")=="interactive" && raw.get("windowObserved") is Boolean)
    return if(raw.optString("delivery")=="interactive") {
        if(raw.getBoolean("windowObserved")) "已检测到标题与 ${record.file} 匹配的桌面窗口。请查看画面确认具体内容；标题匹配不等于正文已核验。"
        else "桌面已接收打开请求，但5秒内未检测到标题匹配的窗口，尚不能确认打开成功。请查看电脑画面；可能有应用提示或首次启动界面。不会自动重发。"
    } else "旧后台接口已接收启动请求，但未确认送达你的桌面，不证明窗口已显示。请更新电脑打开组件后检查；不要据此当作打开成功。"
}
internal fun documentOpenStatus(raw: JSONObject,record: DocumentOpenRecord): Pair<Boolean,String> {
    documentDesktopEnvelope(raw,"status")
    require(raw.getString("operationId")==record.operationId && raw.getString("file")==record.file)
    val state=raw.getString("state");require(state in setOf("done","pending","missing","unknown","failed"))
    if(state=="done") return true to ("已查到历史打开记录，没有再次打开。\n"+documentOpenResult(raw.getJSONObject("result"),record))
    if(state=="failed") require(raw.getString("code") in setOf("DESKTOP_OFFLINE","OPEN_EXPIRED","FILE_CHANGED","NO_ASSOCIATION","LAUNCH_FAILED"))
    return false to when(state) {
        "failed"->"已确认本次未打开："+when(raw.getString("code")){"DESKTOP_OFFLINE"->"桌面节点未就绪";"OPEN_EXPIRED"->"打开请求已过期，未执行";"FILE_CHANGED"->"文档与校验记录不符";"NO_ASSOCIATION"->"电脑未关联Office应用";else->"Windows拒绝启动应用"}+"。处理原因后可重新校验并确认。"
        "pending"->"打开请求已登记，但最终结果尚未确认；这不证明程序仍在运行。不会自动重发。"
        "missing"->"未找到这个操作编号的记录；这不证明请求没有执行。请检查电脑，本次没有重发。"
        else->"打开请求状态未知，请检查电脑；不会自动重发。"
    }
}
internal suspend fun requestDocumentDesktop(config: ApiConfig,task: AssistantTask,payload: JSONObject,control: ReplyControl): JSONObject = withContext(Dispatchers.IO) {
    validateOpenClawTaskConfig(config);validateRemoteIdentity(task,config)
    require(task.kind=="computer_documents")
    val body=payload.toString().toByteArray(Charsets.UTF_8);require(body.size<=4096)
    val connection=URI(task.remoteEndpoint+"/desktop").toURL().openConnection() as HttpURLConnection
    try {
        control.attach(connection);control.checkStopped();connection.requestMethod="POST";connection.instanceFollowRedirects=false
        connection.connectTimeout=5000;connection.readTimeout=15000;connection.doOutput=true
        connection.setRequestProperty("Authorization","Bearer ${config.apiKey}");connection.setRequestProperty("Content-Type","application/json; charset=utf-8");connection.setFixedLengthStreamingMode(body.size)
        connection.outputStream.use {it.write(body)}
        val code=connection.responseCode
        require(code==200) {when(code) {404->"电脑打开接口尚未安装，请更新电脑插件与服务器。";409->"文档发生变化、校验已过期或操作状态未确认，请检查电脑；不要重复提交。";else->"电脑打开接口HTTP $code，请检查连接。"}}
        val raw=connection.inputStream.use {readBounded(it,16384)}.toString(Charsets.UTF_8);control.checkStopped();JSONObject(raw)
    } finally {control.detach();connection.disconnect()}
}

@Composable
internal fun DocumentOpenDialog(vm: ChatViewModel,owner: String,taskId: String,file: String,onDesktopTask: ((DesktopDocumentSource)->Unit)?=null,chatText: String?=null,onSubmitted: ()->Unit={},dismiss: ()->Unit) {
    var showScreenEndpoint by remember {mutableStateOf<String?>(null)}
    val scope=rememberCoroutineScope();var checking by remember {mutableStateOf(false)};var view by remember {mutableStateOf<DocumentInspection?>(null)}
    var notice by remember {mutableStateOf("先只读校验生成的文档，再单独确认打开。")};var confirming by remember {mutableStateOf(false)}
    var control by remember {mutableStateOf<ReplyControl?>(null)}
    val task=vm.conversations.firstOrNull {it.id==owner}?.assistantTasks?.firstOrNull {it.id==taskId}
    val record=task?.documentOpenRecord?.let(::parseDocumentOpenRecord)
    val lastUnknown=record?.state=="unknown"
    val opening=vm.busy && vm.documentOpenOwner==owner && vm.documentOpenTaskId==taskId
    var elapsed by remember {mutableStateOf(0)}
    LaunchedEffect(opening){elapsed=0;while(opening){delay(1000);elapsed++}}
    DisposableEffect(Unit) {onDispose {control?.stop()}}
    fun inspect() {
        if(checking || vm.busy || task==null) return
        if(lastUnknown) {notice="上次打开请求结果未确认，请先只读核对原操作；不会直接重发。";return}
        checking=true;view=null;notice="只读校验文档中…";val active=ReplyControl();control=active
        scope.launch {
            try {require(file in taskDocumentPaths(task));val baseline=documentRecordedVersion(task,file);view=parseDocumentInspection(requestDocumentDesktop(vm.openClawStore.load(),task,JSONObject().put("action","inspect").put("file",file),active),file).copy(originalSha256=baseline.first,originalSize=baseline.second);notice=if(view!!.versionChanged)"文件与原始记录不同，请核对下方变化后单独确认当前版本。" else "当前字节与原始记录一致。确认前不会打开软件。"}
            catch(e:Exception) {if(e !is CancellationException) notice=e.message ?: "文档校验失败。"}
            finally {checking=false;control=null}
        }
    }
    val handoff=task?.let {runCatching {desktopDocumentSource(it,file)}.getOrNull()}
    TaskPage("在电脑上打开Office文档",dismiss) {
        Text(file,style=MaterialTheme.typography.titleMedium)
        Card(Modifier.fillMaxWidth()) {Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            Text(if(opening) "正在处理 · 已等待${elapsed}秒" else when(record?.state){"unknown"->"结果未确认，请核对原操作";"failed"->"本次未打开";"requested"->if(record.windowObserved) "已检测到匹配窗口" else "已接收请求，窗口未确认";else->"尚未发送打开请求"},style=MaterialTheme.typography.titleMedium)
            if(vm.documentOpenOwner==owner && vm.documentOpenTaskId==taskId && vm.documentOpenNotice.isNotBlank()) Text(vm.documentOpenNotice)
            if(opening) {LinearProgressIndicator(Modifier.fillMaxWidth());Text("网络请求有时限；停止等待不会撤回电脑请求。")}
            if(lastUnknown) Text("不要重复点击打开。请只读核对原操作，或查看电脑画面。")
        }}
        Text("这是固定的文档打开操作，不调用模型，也不授予任意鼠标、键盘或命令权限。支持有原始生成记录的DOCX、XLSX、PPTX；变化后需另行确认当前版本。电脑插件需支持本轮当前版本核验。")
        if(task==null) Text("任务记录已不存在。")
        else {
            TextButton(enabled=!vm.busy && !checking && !lastUnknown && file in taskDocumentPaths(task),onClick={inspect()}) {Text("只读校验这份文档")}
            Text(notice)
            if(checking) LinearProgressIndicator(Modifier.fillMaxWidth())
            view?.let {checked ->
                SelectionContainer {Text("文件：${checked.file}\n大小：${checked.size}字节\nSHA256：${checked.sha256}")}
                if(checked.versionChanged)Text("版本变化：原记录${checked.originalSize}字节，当前${checked.size}字节。\n原SHA256：${checked.originalSha256}\n可能是Office保存正文或内部属性造成；不能把当前内容当作原生成版本。",color=MaterialTheme.colorScheme.error)
                TextButton(enabled=!vm.busy && !checking,onClick={confirming=true}) {Text("在电脑上打开（需确认）")}
            }
            record?.let {saved ->
                SelectionContainer {Text("上次打开操作：${saved.operationId}\n文件：${saved.file}")}
                Text(when(saved.state){"failed"->"本次未打开，处理原因后重新校验。";"requested"->if(saved.windowObserved) "检测到匹配窗口，请查看画面确认内容。" else "已保存请求记录，尚未确认窗口。";else->"结果未知，请核对原操作，不要重发。"})
                TextButton(enabled=!vm.busy && !checking,onClick={vm.checkComputerDocumentOpen(owner,taskId)}) {Text("只读核对上次打开记录")}
            }
            TextButton(enabled=task.remoteEndpoint.isNotEmpty(),onClick={showScreenEndpoint=task.remoteEndpoint}) {Text("查看来源电脑画面（只查看）")}
            if(handoff!=null && onDesktopTask!=null) {
                Text("接下来想怎么处理？",style=MaterialTheme.typography.titleMedium)
                TextButton(enabled=!vm.busy && !checking,onClick={onDesktopTask(handoff.copy(workMode="review"))}) {Text("检查这份文档并给建议")}
                TextButton(enabled=!vm.busy && !checking,onClick={onDesktopTask(handoff.copy(workMode="draft_edit"))}) {Text("编辑这份文档的草稿")}
                Text("选择后先核对要求，再确认开始；不会立即操作。建议直接回到原聊天，草稿修改不保存。桌面任务仍需电脑短时控制授权。")
            }

        }
    }
    if(showScreenEndpoint!=null) DesktopViewDialog(vm,expectedEndpoint=showScreenEndpoint) {showScreenEndpoint=null}
    var acceptChanged by remember(view?.confirmation){mutableStateOf(false)}
    if(confirming && view!=null) AlertDialog(onDismissRequest={confirming=false},title={Text("在电脑上打开这份文档？")},text={Column {Text("将调用电脑默认关联应用打开 ${view!!.file}。电脑需已登录桌面；不会自动编辑、覆盖或发送文件。只确认刚核对的这一版本，再次变化就停止。")
        if(view!!.versionChanged){Text("注意：文件内容与原生成哈希不同，可能包含之后保存的修改。请先确认它仍来自你信任的来源。原生成记录保留，当前版本不会被伪装成原版本。打开Office可能触发软件自身的自动保存或外部提示。")
            Row{Checkbox(acceptChanged,{acceptChanged=it});Text("我已核对变化，同意打开当前版本")}}}},confirmButton={TextButton(enabled=!vm.busy&&(!view!!.versionChanged||acceptChanged),onClick={val selected=view!!;confirming=false;view=null;vm.openComputerDocument(owner,taskId,selected,chatText,onSubmitted)}) {Text("确认打开")}},dismissButton={TextButton(onClick={confirming=false}) {Text("取消")}})
}
