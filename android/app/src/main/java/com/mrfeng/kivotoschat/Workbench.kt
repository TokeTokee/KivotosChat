package com.mrfeng.kivotoschat

import org.json.JSONObject
import java.net.URI
import java.net.HttpURLConnection
import java.util.UUID
import kotlinx.coroutines.*
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

internal val workbenchApps=linkedMapOf("notepad" to "记事本","calculator" to "计算器","paint" to "画图","word" to "Word","excel" to "Excel","powerpoint" to "PowerPoint","workspace" to "助手工作文件夹")
private val wbUuid=Regex("[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}")
private val wbHash=Regex("[a-f0-9]{64}")
internal fun workbenchIssue(code: String): String = when(code){
    "CONTROL_EXPIRED"->"电脑控制授权已过期，请先在电脑重新授权。"
    "APP_NOT_INSTALLED"->"未找到这套Microsoft Office软件的安装记录。"
    "ACTIVE_DOCUMENT_MISMATCH"->"Office当前选中的文档与目标不一致，请先在电脑选中指定文档。"
    "ACTIVE_DOCUMENT_CHANGED"->"导出时活动文档状态变化，尚未确认保存结果。"
    "WINDOW_CHANGED"->"窗口已变化，请重新刷新列表后选择。"
    "COPY_TARGET_INVALID","FILE_CHANGED","CONTROL_OR_FILE_CHANGED"->"文件、目标位置或授权发生变化，请核对原操作记录。"
    "OPERATION_EXPIRED"->"本轮处理期限已过，请按原编号查询结果。"
    "NATIVE_UNCONFIRMED","NATIVE_OPERATION_UNCONFIRMED","PUBLISH_UNCONFIRMED"->"尚未确认最终结果，请按原编号查询，不重复执行。"
    else->"电脑未能完成或确认这次操作，请先核对原编号记录。"
}
internal fun workbenchRequest(action: String)=JSONObject().put("action",action).put("id",UUID.randomUUID().toString()).put("confirm",true)
internal fun validateWorkbenchRequest(p: JSONObject) {
    val fields=mapOf("catalog" to setOf("action"),"status" to setOf("action","id"),"preview-save" to setOf("action","file","destination"),"windows" to setOf("action","id","confirm"),"launch" to setOf("action","id","app","confirm"),"focus" to setOf("action","id","listing","window","confirm"),"save-copy" to setOf("action","id","previewId","confirm"),"open-copy" to setOf("action","id","saved","confirm"))
    require(p.keys().asSequence().toSet()==fields[p.getString("action")]) {"不支持的电脑操作参数。"}
    for(key in listOf("id","listing","previewId","saved"))if(p.has(key))require(p.opt(key) is String && wbUuid.matches(p.getString(key)))
    if(p.has("confirm"))require(p.opt("confirm")==true)
    if(p.has("app"))require(p.opt("app") is String && p.getString("app") in workbenchApps)
    if(p.has("window"))require(p.opt("window") is Int && p.getInt("window") in 0..49)
    for(key in listOf("file","destination"))if(p.has(key))require(p.opt(key) is String && p.getString(key).length<=240 && validDocumentPath(p.getString(key)))
}
internal fun parseWorkbenchResult(raw: JSONObject,p: JSONObject): JSONObject {
    require(raw.getString("schema")=="kivotos-workbench-v1" && raw.getString("source")=="pc-plugin") {"电脑操作接口格式不匹配。"}
    when(p.getString("action")) {
        "catalog"->require(raw.getString("action")=="catalog")
        "preview-save"->{
            require(raw.getString("action")=="preview-save" && raw.getString("file")==p.getString("file") && raw.getString("destination")==p.getString("destination"))
            require(wbUuid.matches(raw.getString("previewId")) && wbHash.matches(raw.getString("sha256")) && raw.getLong("size") in 1..10485760 && raw.getLong("expiresAt")>0)
        }
        else->{
            require(raw.getString("action")=="status" && raw.getString("id")==p.getString("id") && raw.getString("state") in setOf("pending","missing","unknown","failed","requested","succeeded"))
            if(raw.getString("state") !in setOf("missing"))require(raw.getString("operation") in setOf("launch","focus","windows","save-copy","open-copy"))
            if(raw.optString("operation") in setOf("save-copy","open-copy") && raw.getString("state") in setOf("succeeded","requested")) {
                require(validDocumentPath(raw.getString("file")) && wbHash.matches(raw.getString("sha256")) && raw.getLong("size") in 1..10485760)
                if(raw.getString("operation")=="save-copy")require(raw.getBoolean("originalUnchanged") && validDocumentPath(raw.getString("originalFile")) && wbHash.matches(raw.getString("originalSha256")) && Regex("\\d{10,17}-[a-f0-9-]{36}").matches(raw.getString("backupId")))
                else require(wbUuid.matches(raw.getString("savedOperation")))
            }
            if(raw.optString("operation")=="windows" && raw.getString("state")=="succeeded") {
                val windows=raw.getJSONArray("windows");require(windows.length()<=50)
                repeat(windows.length()){val row=windows.getJSONObject(it);require(row.getString("title").length<=160 && row.getInt("pid")>0 && Regex("\\d+").matches(row.getString("handle")) && Regex("\\d+").matches(row.getString("birth")))}
            }
        }
    }
    return raw
}
internal suspend fun requestWorkbench(config: ApiConfig,p: JSONObject,control: ReplyControl): JSONObject=withContext(Dispatchers.IO) {
    validateOpenClawTaskConfig(config);validateWorkbenchRequest(p)
    val body=p.toString().toByteArray(Charsets.UTF_8);require(body.size<=4096)
    val connection=URI(remoteTaskEndpoint(config)+"/workbench").toURL().openConnection() as HttpURLConnection
    try {
        control.attach(connection);control.checkStopped();connection.requestMethod="POST";connection.instanceFollowRedirects=false;connection.connectTimeout=10000;connection.readTimeout=35000;connection.doOutput=true
        connection.setRequestProperty("Authorization","Bearer ${config.apiKey}");connection.setRequestProperty("Content-Type","application/json; charset=utf-8");connection.setFixedLengthStreamingMode(body.size);connection.outputStream.use{it.write(body)}
        val code=connection.responseCode
        require(code==200) {when(code){404->"电脑操作新版接口未安装，请更新电脑和服务器。";409->"电脑拒绝了操作：请核对控制授权、预览有效期、文件变化及桌面节点；已有编号先查询，不要重做。";else->"电脑操作接口HTTP $code；请按原编号查询。"}}
        val raw=JSONObject(connection.inputStream.use{readBounded(it,65536)}.toString(Charsets.UTF_8));control.checkStopped();parseWorkbenchResult(raw,p)
    }finally{control.detach();connection.disconnect()}
}
internal suspend fun waitWorkbench(config: ApiConfig,first: JSONObject,control: ReplyControl,progress: suspend(JSONObject)->Unit): JSONObject {
    var view=first;val deadline=System.nanoTime()+45_000_000_000L
    while(true){control.checkStopped();progress(view);if(view.getString("state")!="pending")return view
        require(System.nanoTime()<deadline){"本轮等待已结束，请按原编号查询；不会重新执行。"}
        delay(1500);view=requestWorkbench(config,JSONObject().put("action","status").put("id",view.getString("id")),control)
    }
}
internal fun workbenchTask(c: Conversation,config: ApiConfig,p: JSONObject,title: String): AssistantTask {
    validateWorkbenchRequest(p);require(p.getString("action") in setOf("launch","focus","save-copy","open-copy"));validateFileAssistant(c);requireTaskRoom(c)
    return AssistantTask(id=p.getString("id"),name=title.take(80),input=JSONObject().put("schema","kivotos-workbench-request-v1").put("endpoint",remoteTaskEndpoint(config)).put("request",p).toString(),instruction=title.take(1000),mode="dialogue",members=c.members,kind="computer_operation",executor="openclaw",chatLinked=true,originalRequest=title.take(1000),computerEndpoint=remoteTaskEndpoint(config))
}
internal fun workbenchTaskRecord(t: AssistantTask): JSONObject {
    require(t.kind=="computer_operation" && t.executor=="openclaw")
    val raw=JSONObject(t.input);require(raw.getString("schema")=="kivotos-workbench-request-v1")
    val endpoint=raw.getString("endpoint");require(endpoint.length<=500 && openClawModelsEndpoint(endpoint).removeSuffix("/models")==endpoint)
    val p=raw.getJSONObject("request");validateWorkbenchRequest(p);require(p.getString("action") in setOf("launch","focus","save-copy","open-copy"));return raw
}
internal fun applyWorkbenchResult(t: AssistantTask,raw: JSONObject): AssistantTask {
    val request=workbenchTaskRecord(t).getJSONObject("request");parseWorkbenchResult(raw,JSONObject().put("action","status").put("id",request.getString("id")))
    if(raw.optString("state")!="missing")require(raw.getString("operation")==request.getString("action"))
    if(t.status=="completed" && raw.getString("state") !in setOf("succeeded","requested"))return t
    return t.copy(status=when(raw.getString("state")){"succeeded","requested"->"completed";"failed"->"failed";"pending"->"running";else->"interrupted"},result=raw.toString(),detail=when(raw.getString("state")){"pending"->"电脑已接收，等待独立操作记录；停止手机等待不取消电脑操作。";"unknown","missing"->"尚未确认操作结果。只能按原编号查询，不自动重做。";"failed"->workbenchIssue(raw.optString("code"));else->""})
}
internal fun taskDisplayResult(t: AssistantTask): String {
    if(t.kind!="computer_operation")return t.result
    return runCatching {
        val raw=JSONObject(t.result);val lines=mutableListOf("电脑独立操作记录：","操作编号："+raw.optString("id"))
        lines+=when(raw.getString("state")){"succeeded"->"电脑已完成并返回记录。";"requested"->"操作请求已发出；是否已显示窗口请核对画面。";"pending"->"电脑正在处理。";"failed"->workbenchIssue(raw.optString("code"));else->"最终结果尚未确认，没有自动重试。"}
        if(raw.optString("operation")=="save-copy" && raw.optString("state")=="succeeded") {
            lines+="新副本："+raw.getString("file");lines+="大小：${raw.getLong("size")}字节\nSHA256：${raw.getString("sha256")}"
            lines+="原文件未变：${raw.getString("originalFile")}\n原文件SHA256：${raw.getString("originalSha256")}\n备份版本：${raw.getString("backupId")}"
            lines+="原Office窗口仍是原文件；新副本没有自动打开。哈希只反映记录时的字节，不证明内容符合要求。"
        }
        if(raw.optBoolean("windowObserved"))lines+="桌面已观察到目标窗口。"
        lines.joinToString("\n")
    }.getOrDefault(t.result)
}
internal fun openedWorkbenchCopy(t: AssistantTask): DesktopDocumentSource {
    val record=workbenchTaskRecord(t);val raw=JSONObject(t.result);require(t.status=="completed" && record.getJSONObject("request").getString("action")=="open-copy")
    parseWorkbenchResult(raw,JSONObject().put("action","status").put("id",record.getJSONObject("request").getString("id")))
    require(raw.getString("state") in setOf("succeeded","requested") && raw.getString("savedOperation")==record.getJSONObject("request").getString("saved"))
    val source=DesktopDocumentSource(raw.getString("file"),raw.getString("sha256"),raw.getLong("size"),record.getString("endpoint"),raw.getString("savedOperation"))
    require(parseDesktopDocumentSource(desktopDocumentSourceJson(source))==source);return source
}

@Composable
internal fun WorkbenchConsole(vm: ChatViewModel,owner: String,dismiss: ()->Unit) {
    var windows by remember {mutableStateOf<JSONObject?>(null)};var notice by remember {mutableStateOf("")};var confirm by remember {mutableStateOf<Pair<String,JSONObject>?>(null)}
    TaskPage("软件与窗口",dismiss) {
        Text("当前电脑："+desktopEnvironmentLabel(vm.desktopEnvironment),style=MaterialTheme.typography.labelLarge)
        Text("在已登录的电脑上启动常用软件或切换窗口。需开启原有短时桌面控制授权；这里不执行任意命令，不关闭窗口。")
        Text("启动软件",style=MaterialTheme.typography.titleMedium)
        workbenchApps.forEach{(id,label)->OutlinedButton(enabled=!vm.busy,onClick={confirm=("启动"+label) to workbenchRequest("launch").put("app",id)}){Text(label)}}
        HorizontalDivider();Text("当前窗口",style=MaterialTheme.typography.titleMedium)
        TextButton(enabled=!vm.busy,onClick={notice="正在读取已允许软件的窗口列表…";vm.inspectWorkbenchWindows{value,error->windows=value;notice=error ?: "窗口列表有效2分钟，切换前会再次核对。"}}){Text("刷新窗口列表")}
        if(notice.isNotBlank())Text(notice)
        windows?.let {listing->val rows=listing.getJSONArray("windows");if(rows.length()==0)Text("没有找到可切换的允许窗口。")
            repeat(rows.length()){i->val row=rows.getJSONObject(i);OutlinedButton(enabled=!vm.busy,onClick={confirm=("切换到："+row.getString("title").ifBlank{row.getString("app")}).take(80) to workbenchRequest("focus").put("listing",listing.getString("id")).put("window",i)}){Text(row.getString("title").ifBlank{row.getString("app")})}}
        }
        Text("操作进度和结果将回到当前对话，也可在任务中心按原编号查询。",style=MaterialTheme.typography.bodySmall)
    }
    confirm?.let{(title,request)->AlertDialog(onDismissRequest={confirm=null},title={Text("确认电脑操作")},text={Text(title+"。可能改变当前前台窗口；不会输入内容、删除文件或对外发送。")},confirmButton={TextButton(enabled=!vm.busy,onClick={confirm=null;vm.performWorkbench(owner,request,title);dismiss()}){Text("确认执行")}},dismissButton={TextButton(onClick={confirm=null}){Text("取消")}})}
}

@Composable
internal fun SaveOfficeCopyDialog(vm: ChatViewModel,owner: String,task: AssistantTask,chatText: String?=null,onSubmitted: ()->Unit={},dismiss: ()->Unit) {
    val source=remember(task){runCatching{completedDocumentSource(task)}.getOrNull()}
    if(source==null){AlertDialog(onDismissRequest=dismiss,title={Text("文档来源无效")},confirmButton={TextButton(onClick=dismiss){Text("关闭")}});return}
    var destination by remember(task.id){mutableStateOf(source.file.substringBeforeLast('.')+"-版本-"+UUID.randomUUID().toString().take(8)+"."+source.file.substringAfterLast('.'))}
    var preview by remember {mutableStateOf<JSONObject?>(null)};var notice by remember {mutableStateOf("")}
    AlertDialog(onDismissRequest={if(!vm.busy)dismiss()},title={Text("备份原件并保存当前草稿副本")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Text("原文件：${source.file}\n请在Office中选中这份文档。保存时会核对活动文档，先备份磁盘原文件，再保存当前草稿为新副本；原窗口和原文件保持不变。")
        OutlinedTextField(destination,{destination=it.take(240);preview=null},label={Text("新副本相对路径")},singleLine=true,enabled=!vm.busy)
        Text("只支持Microsoft Office当前活动的DOCX/XLSX/PPTX；未打开、文件不匹配或目标已存在时停止。已有磁盘文件若已被其他程序修改，也会拒绝。",style=MaterialTheme.typography.bodySmall)
        TextButton(enabled=!vm.busy && validDocumentPath(destination) && destination.substringAfterLast('.').equals(source.file.substringAfterLast('.'),true) && !destination.equals(source.file,true),onClick={vm.previewWorkbenchSave(source,destination){value,error->preview=value;notice=error.orEmpty()}}){Text("读取原件校验与保存预览")}
        preview?.let{p->SelectionContainer {Text("原件：${p.getLong("size")}字节\nSHA256：${p.getString("sha256")}\n将保存新副本：${p.getString("destination")}")}}
        if(notice.isNotBlank())Text(notice,color=MaterialTheme.colorScheme.error)
        Text("这是一次独立保存操作，不重做修改，不自动打开副本。确认后进度回到对话；异常时按原编号查询，不重复保存。")
    }},confirmButton={TextButton(enabled=!vm.busy && preview!=null,onClick={val p=preview!!;preview=null;vm.performWorkbench(owner,workbenchRequest("save-copy").put("previewId",p.getString("previewId")),("保存草稿副本："+p.getString("destination")).take(80),source.endpoint,chatText=chatText,onSubmitted=onSubmitted);dismiss()}){Text("确认备份并保存副本")}},dismissButton={TextButton(enabled=!vm.busy,onClick=dismiss){Text("取消")}})
}

@Composable
internal fun WorkbenchTaskActions(vm: ChatViewModel,owner: String,t: AssistantTask,onReview: (DesktopDocumentSource)->Unit) {
    if(t.kind!="computer_operation")return
    var confirmOpen by remember(t.id){mutableStateOf(false)}
    if(confirmOpen)AlertDialog(onDismissRequest={confirmOpen=false},title={Text("在电脑打开保存的新副本？")},text={Text("将用电脑关联的Office软件打开已校验的新副本，原窗口不会被关闭。之后可检查新副本；打开请求仍需核对实际画面。")},confirmButton={TextButton(enabled=!vm.busy,onClick={confirmOpen=false;val record=workbenchTaskRecord(t);vm.performWorkbench(owner,workbenchRequest("open-copy").put("saved",record.getJSONObject("request").getString("id")),"打开保存的新副本",record.getString("endpoint"))}){Text("确认打开")}},dismissButton={TextButton(onClick={confirmOpen=false}){Text("取消")}})
    TextButton(enabled=!vm.busy,onClick={vm.checkWorkbenchTask(owner,t.id)}){Text("只读查询原电脑操作")}
    val raw=runCatching{JSONObject(t.result)}.getOrNull()
    if(t.status=="completed" && raw?.optString("operation")=="save-copy" && raw.optString("state")=="succeeded") {
        TextButton(enabled=!vm.busy,onClick={confirmOpen=true}){Text("确认在电脑打开新副本")}
    }
    runCatching{openedWorkbenchCopy(t)}.getOrNull()?.let{source->TextButton(enabled=!vm.busy,onClick={onReview(source)}){Text("检查这份已打开的新副本")}}
}
