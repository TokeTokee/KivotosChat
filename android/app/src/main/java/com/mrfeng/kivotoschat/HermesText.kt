package com.mrfeng.kivotoschat

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import org.json.JSONObject
import java.util.UUID
import java.net.URI

internal fun hermesStateLabel(state:String)=when(state){
    "queued"->"等待主电脑领取";"dispatching"->"电脑正在提交原任务";"running"->"Hermes 处理中"
    "stopping"->"停止已申请，等待确认";"completed"->"已收到最终回复";"failed"->"处理失败"
    "unknown"->"原任务结果未确认，不会自动重做";"cancelled"->"已取消";"interrupted"->"已中断"
    "expired"->"等待已过期，未执行";"waiting_for_approval"->"等待后端审批";"waiting_for_clarification"->"等待后端补充信息"
    else->"未知状态，未认定完成"
}
internal fun hermesReadyLabel(reason:String)=when(reason){
    "ready"->"Hermes认证与文字接口已通过"
    "authentication-refused"->"本机Hermes认证失败，请在电脑核对原配置"
    "capabilities-unavailable"->"Hermes的Runs文字接口尚未就绪"
    "tool-inventory-unverified"->"无法核对Hermes工具范围，暂未领取任务"
    "tools-enabled"->"Hermes开启了原生工具，与当前文字接入范围不一致"
    "gateway-connection-or-response"->"无法连接本机Hermes或读取有效响应；网关可能未启动"
    "gateway-check-failed"->"本机Hermes检查失败，需运行电脑只读诊断"
    else->"尚无详细检查结果，请更新电脑连接组件并刷新"
}
internal fun hermesActive(state:String)=state in setOf("queued","dispatching","running","stopping")
internal fun hermesSubmit(id:String,thread:String,text:String):JSONObject {
    require(UUID.fromString(id).toString()==id && UUID.fromString(id).version()==4){"原任务编号无效。"}
    require(thread.length in 1..100 && text.trim().length in 1..2000 && !text.contains('\u0000')){"请填写1至2000字的文字要求。"}
    return JSONObject().put("action","hermes-submit").put("id",id).put("thread",thread).put("text",text)
}
internal fun hermesReply(job:JSONObject)=if(job.optString("state")=="completed")job.optString("output") else ""
internal fun hermesConfigScope(config:ApiConfig):String {
    val uri=URI(config.baseUrl.trim().trimEnd('/'))
    require(uri.scheme=="https" && !uri.host.isNullOrBlank() && uri.rawUserInfo==null && uri.rawQuery==null && uri.rawFragment==null && uri.path.orEmpty() in listOf("","/")){"请先配置HTTPS服务器根地址。"}
    require(config.apiKey.length>=32 && config.apiKey.none{it=='\n'||it=='\r'}){"请先配置服务器访问令牌。"}
    return uri.toString().trimEnd('/')+":"+desktopTokenDigest(config)
}
internal suspend fun hermesRpc(config:ApiConfig,body:JSONObject):JSONObject {
    val value=cloudRequest(config,"/cloud/workshop/owner",body,20000)
    require(value.optString("schema")=="kivotos-hermes-mobile-v1"){"请先安装本批 Hermes 服务端更新。"}
    return value
}

@Composable internal fun HermesTextDialog(vm:ChatViewModel,owner:String,close:()->Unit,initialDraft:String="",openClaw:()->Unit) {
    val context=LocalContext.current
    val prefs=remember{context.getSharedPreferences("hermes-phone-text-v1",Context.MODE_PRIVATE)}
    val scope=rememberCoroutineScope()
    val refreshMutex=remember{Mutex()}
    var lastCheck by remember{mutableStateOf(0L)}
    var input by remember{mutableStateOf(initialDraft)}
    var busy by remember{mutableStateOf(false)}
    var notice by remember{mutableStateOf("")}
    var pairing by remember{mutableStateOf("")}
    var cloudSettings by remember{mutableStateOf(false)}
    var nativeTools by remember{mutableStateOf(false)}
    var connections by remember{mutableStateOf(false)}
    var revoke by remember{mutableStateOf(false)}
    var jobs by remember{mutableStateOf<List<JSONObject>>(emptyList())}
    var worker by remember{mutableStateOf(JSONObject())}
    var pending by remember(owner){mutableStateOf(prefs.getString("pending:$owner",null)?.let{runCatching{JSONObject(it)}.getOrNull()})}
    suspend fun config()=vm.cloudStore.credentials.load()
    fun key(config:ApiConfig)=hermesConfigScope(config)
    suspend fun refresh() = refreshMutex.withLock {
        val cfg=config();val result=hermesRpc(cfg,JSONObject().put("action","hermes-list").put("thread",owner))
        require(hermesConfigScope(vm.cloudStore.credentials.load())==key(cfg)){"连接已变化，未显示旧服务器结果。"}
        lastCheck=System.currentTimeMillis()
        val rows=result.getJSONArray("jobs");jobs=(0 until rows.length()).map{rows.getJSONObject(it)};worker=result.getJSONObject("worker")
        val original=pending
        if(original!=null && original.optString("scope")==key(cfg) && jobs.any{it.optString("id")==original.optString("id")}){
            check(prefs.edit().remove("pending:$owner").commit());pending=null
        }
        notice="状态已更新；只查询原任务，不会重做。"
    }
    fun run(action:suspend ()->Unit){if(busy)return;busy=true;scope.launch{try{action()}catch(e:CancellationException){throw e}catch(e:Exception){notice=friendlyApiError(e)}finally{busy=false}}}
    fun submitOriginal(){run{
        val cfg=config();val record=pending ?: error("没有待核对的原编号。")
        require(record.getString("scope")==key(cfg)){"服务器或凭据已变化，请恢复原连接核对；未转发旧任务。"}
        hermesRpc(cfg,hermesSubmit(record.getString("id"),owner,record.getString("text")))
        refresh()
    }}
    TaskPageAutoRefresh(owner,vm.foreground&&!nativeTools&&!cloudSettings,pending!=null||jobs.any{hermesActive(it.optString("state"))},{refresh()},{notice=friendlyApiError(it)})
    TaskPage(if(connections)"Hermes 连接管理" else "Hermes 文本助手",{if(connections)connections=false else close()}){
        ToolSection("主电脑 · Hermes", "手机 → 已配置服务器 → 配对主电脑上的 Hermes") {
            Text(when{lastCheck==0L->"连接状态尚未核对";worker.optBoolean("ready")->"主电脑在线 · Hermes 已就绪";worker.optBoolean("connected")->"电脑连接在线 · Hermes 尚未就绪";else->"主电脑连接未在线 · 已提交任务会等待"},style=MaterialTheme.typography.titleSmall)
            if(worker.optBoolean("connected"))Text(hermesReadyLabel(worker.optString("readyReason")),style=MaterialTheme.typography.bodySmall)
            if(worker.optBoolean("maintenance"))Text("电脑正在维护中。",style=MaterialTheme.typography.bodySmall)
            if(lastCheck>0 && worker.optInt("linkVersion",1)<2)Text("当前组件仅支持独立文字；角色聊天需更新电脑连接组件。",style=MaterialTheme.typography.bodySmall)
            Text("离线时等待，不转给 OpenClaw，也不随副电脑选择切换。",style=MaterialTheme.typography.bodySmall)
            if(lastCheck>0)Text("最近核对 "+java.text.SimpleDateFormat("HH:mm:ss",java.util.Locale.getDefault()).format(java.util.Date(lastCheck)),style=MaterialTheme.typography.bodySmall)
            TextButton(enabled=!busy,onClick={run{refresh()}}){Text("刷新状态与记录")}
            if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
            if(notice.isNotBlank())Text(notice)
        }
        if(connections){
            ToolSection("连接与配对") {
                AppRow("服务器设置","Hermes 的任务转交服务",enabled=!busy,glyph=UiGlyph.Cloud){cloudSettings=true}
                Text("在主电脑运行 connect-phone.ps1，填写服务器地址和配对码。电脑主动连接服务器，模型密钥留在电脑。",style=MaterialTheme.typography.bodySmall)
                OutlinedButton(enabled=!busy,onClick={run{pairing=hermesRpc(config(),JSONObject().put("action","hermes-pair")).getString("code")}}){Text("生成主电脑配对码")}
                TextButton(enabled=!busy,onClick={revoke=true}){Text("断开电脑转交连接")}
            }
            ToolExplanation("连接诊断与登录自动启动") {
                if(lastCheck>0)Text("电脑连接组件版本：${worker.optInt("linkVersion",1)} · ${if(worker.optInt("linkVersion",1)>=2)"支持角色聊天" else "仅支持独立文字，请更新电脑连接组件"}${if(worker.optBoolean("maintenance"))" · 维护中" else ""}",style=MaterialTheme.typography.bodySmall)
                Text("电脑登录自动启动：在主电脑运行本批 manage-gateway-startup.ps1 后生效；只启动已核验的原 Hermes，不重新配对、不自动重做任务。手机显示在线不等于开机启动已配置。")
            }
            AppRow("OpenClaw 连接设置","独立的电脑任务后端，不会切换 Hermes",glyph=UiGlyph.Screen,onClick=openClaw)
        }else{
        ToolSection("工具与连接") {
            AppRow("Hermes 连接管理","服务器、主电脑配对与连接诊断",glyph=UiGlyph.Screen){connections=true}
            AppRow("原生资料与真实工具目录","查看 Hermes 可用资料与工具",glyph=UiGlyph.Folder){nativeTools=true}
        }
        ToolSection("独立文字测试", "仅发送本页文字，不附带角色设定和记忆。") {
        if(pending!=null){
            Text("提交结果待核对 · ${pending!!.optString("id").take(8)}。原要求已保存在本机，先核对原编号。")
            TextButton(enabled=!busy,onClick={run{refresh()}}){Text("核对原编号")}
            OutlinedButton(enabled=!busy,onClick={submitOriginal()}){Text("继续提交同一编号（不会新建重复任务）")}
        }
        OutlinedTextField(input,{input=it},Modifier.fillMaxWidth(),enabled=!busy && pending==null,label={Text("明确的文字问题，最多2000字")},minLines=3)
        Text("文字和结果会存于已配置服务器；每日最多200条新任务。本次提交会调用主电脑 Hermes 的模型，费用按电脑端模型服务计费。",style=MaterialTheme.typography.bodySmall)
        Button(enabled=!busy && pending==null && input.trim().length in 1..2000,onClick={run{
            val cfg=config();val text=input.trim();val id=UUID.randomUUID().toString();hermesSubmit(id,owner,text)
            val record=JSONObject().put("id",id).put("text",text).put("scope",key(cfg))
            check(prefs.edit().putString("pending:$owner",record.toString()).commit()){ "原编号保存失败，尚未提交。" };pending=record;input=""
            hermesRpc(cfg,hermesSubmit(id,owner,text));refresh()
        }}){Text("提交给 Hermes")}
        }
        ToolExplanation("任务范围与结果查询") {
            Text("本页可查看本会话的 Hermes 角色任务。只有从聊天后端开启的角色任务才附带本轮选中的设定和记忆；本页新建的文字测试不附带。")
            Text("返回此页可继续查询原任务，超时不会自动重新提交。独立文字测试不开放文件或电脑工具；原生工具请从工具目录查看。")
        }
        ToolSection("本会话文字记录") {
        if(jobs.none{it.optString("kind")!="native"})Text(if(lastCheck==0L)"记录尚未读取。" else "暂无文字任务记录。",style=MaterialTheme.typography.bodySmall)
        jobs.filter{it.optString("kind")!="native"}.forEach{job->OutlinedCard(Modifier.fillMaxWidth()){Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text(hermesStateLabel(job.optString("state")),style=MaterialTheme.typography.titleMedium)
            Text("Hermes · ${job.getString("id").take(8)}")
            if(hermesActive(job.optString("state")))TaskActivityBar("正在核对 Hermes 原任务…")
            SelectionContainer{Text(job.getString("prompt"))}
            val reply=hermesReply(job);if(reply.isNotBlank())SelectionContainer{Text(reply)}
            if(job.optString("detail").isNotBlank())Text(job.getString("detail"))
            if(hermesActive(job.optString("state")))TextButton(enabled=!busy,onClick={run{
                hermesRpc(config(),JSONObject().put("action","hermes-stop").put("thread",owner).put("id",job.getString("id")));refresh()
            }}){Text(if(job.optString("state")=="queued")"取消等待" else "申请停止原任务")}
        }}}
        }
        }
    }
    if(pairing.isNotBlank())AlertDialog(onDismissRequest={pairing=""},title={Text("主电脑配对码")},text={Column{
        Text("10分钟内有效，仅用于连接这台电脑的 Hermes。请在电脑窗口填写，不发送到聊天。重新生成会使旧码失效。")
        SelectionContainer{Text(pairing)}
    }},confirmButton={TextButton(onClick={pairing=""}){Text("关闭")}})
    if(cloudSettings){val c=vm.conversations.firstOrNull{it.id==owner};if(c!=null)CloudDialog(vm,c){cloudSettings=false}}
    if(nativeTools)HermesNativeDialog(vm,owner,{nativeTools=false}){draft->input=draft.take(2000);nativeTools=false;notice="资料已带入草稿；核对后点击提交才会调用模型。"}
    if(revoke)AlertDialog(onDismissRequest={revoke=false},title={Text("断开 Hermes 转交？")},text={Text("电脑将不能继续领取或回传任务。已经提交给 Hermes 的任务可能仍在处理，断开不等于停止；如需停止，请先对原任务申请停止。等待中的任务保留，重新配对后可领取。")},confirmButton={TextButton(enabled=!busy,onClick={revoke=false;run{hermesRpc(config(),JSONObject().put("action","hermes-revoke"));refresh()}}){Text("确认断开")}},dismissButton={TextButton(onClick={revoke=false}){Text("返回")}})
}
