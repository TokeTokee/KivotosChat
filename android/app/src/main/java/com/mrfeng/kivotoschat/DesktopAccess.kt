package com.mrfeng.kivotoschat
import org.json.JSONObject
import org.json.JSONArray
import java.util.UUID
import java.net.URI
import java.net.HttpURLConnection
import kotlinx.coroutines.*
import android.content.Context
import android.content.ContextWrapper
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.runtime.*
import androidx.compose.material3.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

private val accessUuid=Regex("[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}")
internal fun desktopAccessRequest(action:String,scopes:List<String> = emptyList(),mode:String="15m"):JSONObject {
    val p=JSONObject().put("action",action);if(action!="status")p.put("id",UUID.randomUUID().toString()).put("scopes",JSONArray(scopes));if(action=="request")p.put("mode",mode);validateDesktopAccess(p);return p
}
internal fun validateDesktopAccess(p:JSONObject){
    val fields=when(p.getString("action")){"status"->if(p.has("id"))setOf("action","id")else setOf("action");"request"->setOf("action","id","scopes","mode");"revoke"->setOf("action","id","scopes");else->error("不支持的授权操作。")}
    require(p.keys().asSequence().toSet()==fields)
    if(p.has("id"))require(accessUuid.matches(p.getString("id")))
    if(p.has("scopes")){val rows=p.getJSONArray("scopes");val values=(0 until rows.length()).map{rows.getString(it)};require(values.size in 1..2 && values.toSet().size==values.size && values.all{it in setOf("view","control")})}
    if(p.has("mode"))require(p.getString("mode") in setOf("15m","session"))
}
internal fun desktopAccessResult(raw:JSONObject,p:JSONObject):JSONObject {
    require(raw.getString("schema")=="kivotos-desktop-access-v1" && raw.getString("source")=="pc-plugin") {"电脑授权接口格式不匹配。"}
    if(p.getString("action")=="status" && !p.has("id")){
        require(raw.getString("action")=="status");for(k in listOf("brokerOnline","viewEnabled","controlEnabled"))require(raw.opt(k) is Boolean)
        for(k in listOf("viewExpiresAt","controlExpiresAt"))require((raw.opt(k) is Long || raw.opt(k) is Int) && raw.getLong(k)>=0)
        for(k in listOf("viewMode","controlMode"))require(raw.getString(k) in setOf("off","15m","session"))
    }else{
        require(raw.getString("id")==p.getString("id") && raw.getString("action")==if(p.getString("action")=="revoke")"revoke"else"status")
        val rows=raw.getJSONArray("scopes");val scopes=(0 until rows.length()).map{rows.getString(it)};require(scopes.size<=2 && scopes.toSet().size==scopes.size && scopes.all{it in setOf("view","control")})
        if(p.has("scopes"))require(scopes.toSet()==(0 until p.getJSONArray("scopes").length()).map{p.getJSONArray("scopes").getString(it)}.toSet())
        if(p.getString("action")=="revoke")require(raw.getString("state")=="revoked")else{
            require(raw.getString("state") in setOf("pending","approved","denied","expired","revoked","unavailable","missing") && raw.getString("mode") in setOf("15m","session") && raw.getLong("expiresAt")>=0)
            val granted=raw.getJSONArray("approvedScopes");val approved=(0 until granted.length()).map{granted.getString(it)};require(approved.toSet().size==approved.size && approved.all{it in scopes} && (raw.getString("state")=="approved" || approved.isEmpty()))
        }
    };return raw
}
internal suspend fun requestDesktopAccess(config:ApiConfig,p:JSONObject,control:ReplyControl):JSONObject=withContext(Dispatchers.IO){
    validateOpenClawTaskConfig(config);validateDesktopAccess(p);val bytes=p.toString().toByteArray(Charsets.UTF_8);require(bytes.size<=2048)
    val connection=URI(remoteTaskEndpoint(config)+"/desktop-access").toURL().openConnection() as HttpURLConnection
    try{control.attach(connection);control.checkStopped();connection.requestMethod="POST";connection.instanceFollowRedirects=false;connection.connectTimeout=8000;connection.readTimeout=15000;connection.doOutput=true
        connection.setRequestProperty("Authorization","Bearer ${config.apiKey}");connection.setRequestProperty("Content-Type","application/json; charset=utf-8");connection.setFixedLengthStreamingMode(bytes.size);connection.outputStream.use{it.write(bytes)}
        val code=connection.responseCode;require(code==200){when(code){404->"授权开关接口尚未安装，请先更新电脑和服务器。";409->"电脑确认服务未就绪、已有请求待确认或请求已变化；没有直接授予权限。";else->"授权接口HTTP $code，请检查连接。"}}
        desktopAccessResult(JSONObject(connection.inputStream.use{readBounded(it,16384)}.toString(Charsets.UTF_8)),p)
    }finally{control.detach();connection.disconnect()}
}
private fun accessLifecycle(context:Context):LifecycleOwner?{var current=context;repeat(12){if(current is LifecycleOwner)return current as LifecycleOwner;current=(current as? ContextWrapper)?.baseContext?:return null};return null}
@Composable
internal fun DesktopAccessDialog(vm:ChatViewModel,expectedEndpoint:String?=null,dismiss:()->Unit){
    val scope=rememberCoroutineScope();val context=LocalContext.current;val lifecycle=remember(context){accessLifecycle(context)}
    var foreground by remember{mutableStateOf(lifecycle?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED)==true)}
    var snapshot by remember{mutableStateOf<JSONObject?>(null)};var boundEndpoint by remember{mutableStateOf(expectedEndpoint)}
    var loading by remember{mutableStateOf(false)};var notice by remember{mutableStateOf("先刷新授权状态。开启需要在电脑弹窗确认。")}
    var session by remember{mutableStateOf(true)};var confirmation by remember{mutableStateOf<String?>(null)}
    var pending by remember{mutableStateOf("")};var pendingScopes by remember{mutableStateOf<List<String>>(emptyList())}
    var active by remember{mutableStateOf<ReplyControl?>(null)};var job by remember{mutableStateOf<Job?>(null)}
    fun call(p:JSONObject){if(loading||!foreground)return;val control=ReplyControl();active=control;loading=true
        job=scope.launch{try{val config=vm.openClawStore.load();requireDesktopViewingEndpoint(config,boundEndpoint);val endpoint=remoteTaskEndpoint(config);boundEndpoint=endpoint
            val raw=requestDesktopAccess(config,p,control);control.checkStopped();require(foreground && vm.openClawStore.load()==config){"连接设置或前台状态已变化，请重新打开授权页。"}
            if(p.getString("action")=="status" && !p.has("id")){snapshot=raw;notice=if(raw.getBoolean("brokerOnline"))"电脑确认服务在线。开启后请在电脑选择允许；这里只发送请求，电脑确认期间暂停助手控制。"else"电脑确认服务未在线，请确认已安装本次更新、电脑已登录及桌面节点运行。"}
            else if(p.getString("action")=="revoke"){pending="";pendingScopes=emptyList();snapshot=requestDesktopAccess(config,desktopAccessRequest("status"),control);notice="所选权限已关闭，持续续期已停止。已开始的一步可能仍会完成。"}
            else{when(raw.getString("state")){
                "pending"->{pending=raw.getString("id");pendingScopes=(0 until raw.getJSONArray("scopes").length()).map{raw.getJSONArray("scopes").getString(it)};notice="等待电脑弹窗确认，尚未获得权限。请在电脑选择15分钟或本次登录持续开启。"}
                "approved"->{pending="";notice="原请求已获电脑确认，当前权限以刷新后的开关状态为准。";snapshot=requestDesktopAccess(config,desktopAccessRequest("status"),control)}
                else->{pending="";notice=when(raw.getString("state")){"denied"->"电脑已拒绝本次请求。";"expired"->"本次确认已超时，没有新增授权。";"revoked"->"本次请求已撤销。";"unavailable"->"电脑确认进程已变化，请重新发起并在电脑确认。";else->"未找到原请求；不会自动重发。"};snapshot=requestDesktopAccess(config,desktopAccessRequest("status"),control)}
            }}
        }catch(e:Exception){if(e !is CancellationException && active===control)notice=e.message ?: "授权状态未确认，请刷新原请求，不要反复开启。"}finally{if(active===control){active=null;loading=false}}}
    }
    DisposableEffect(lifecycle){val observer=LifecycleEventObserver{_,event->if(event==Lifecycle.Event.ON_STOP){foreground=false;active?.stop();job?.cancel();active=null;loading=false}else if(event==Lifecycle.Event.ON_RESUME)foreground=true};lifecycle?.lifecycle?.addObserver(observer);onDispose{lifecycle?.lifecycle?.removeObserver(observer);active?.stop();job?.cancel()}}
    LaunchedEffect(foreground){if(foreground && !loading)call(desktopAccessRequest("status"))}
    LaunchedEffect(pending,foreground){while(pending.isNotEmpty() && foreground){delay(2000);if(!loading)call(JSONObject().put("action","status").put("id",pending))}}
    TaskPage("电脑查看与控制授权",dismiss){
        ToolSection("授权对象","当前操作环境：${desktopEnvironmentLabel(vm.desktopEnvironment)}") {
            Text("手机只发送申请，必须由当前电脑弹窗确认。查看和控制是两项独立权限。",style=MaterialTheme.typography.bodySmall)
            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                    Text("当前电脑确认服务",style=MaterialTheme.typography.titleSmall)
                    Text(
                        when {
                            snapshot==null -> "尚未读取"
                            snapshot?.optBoolean("brokerOnline")==true -> "在线 · 可以发送电脑确认申请"
                            else -> "未在线 · 请确认电脑已登录且桌面节点运行"
                        }
                    )
                }
            }
            Text("查看只允许手机获取屏幕画面。控制还允许截图交给模型、点击、输入和滚动。",style=MaterialTheme.typography.bodySmall)
            Text("关闭本页不会撤销权限；请用下方开关关闭。关闭后阻止后续操作，已经开始的一步可能完成。",style=MaterialTheme.typography.bodySmall)
            ToolExplanation("确认与授权期限说明") {
                Text("电脑确认期间助手控制会暂停。电脑重启或节点退出后，授权不会自动恢复。")
            }
        }

        ToolSection("申请查看与控制","申请后请在电脑弹窗选择允许") {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Checkbox(session,{session=it},enabled=!loading && pending.isEmpty())
                Text("请求本次登录持续开启（仍需电脑确认）",Modifier.weight(1f))
            }
            Button(
                enabled=foreground&&!loading&&pending.isEmpty()&&snapshot?.optBoolean("brokerOnline")==true,
                onClick={call(desktopAccessRequest("request",desktopAccessScopes("both"),if(session)"session"else"15m"))},
                modifier=Modifier.fillMaxWidth()
            ){Text("申请查看与控制")}
            Text("一次把两项权限发到当前电脑弹窗；实际结果以电脑确认后的开关为准。",style=MaterialTheme.typography.bodySmall)
        }

        ToolSection("当前权限","开关只反映电脑返回的实际授权结果") {
            for((key,label)in listOf("view" to "允许手机查看桌面","control" to "允许助手操作电脑")){
                val enabled=snapshot?.optBoolean(key+"Enabled")==true
                OutlinedCard(Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth().padding(start=12.dp,end=8.dp),verticalAlignment=Alignment.CenterVertically) {
                        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)) {
                            Text(label,style=MaterialTheme.typography.titleSmall)
                            Text(
                                if(snapshot==null)"尚未读取"else if(enabled)if(snapshot?.optString(key+"Mode")=="session")"已开启 · 本次登录持续续期"else"已开启 · 短时授权"else"当前关闭",
                                style=MaterialTheme.typography.bodySmall
                            )
                        }
                        Switch(enabled,{turnOn->if(turnOn)confirmation=key else call(desktopAccessRequest("revoke",listOf(key)))},enabled=foreground && !loading && (enabled || (pending.isEmpty() && snapshot?.optBoolean("brokerOnline")==true)))
                    }
                }
            }
            TextButton(enabled=foreground && !loading,onClick={call(if(pending.isEmpty())desktopAccessRequest("status")else JSONObject().put("action","status").put("id",pending))}){Text("刷新状态")}
            if(pending.isNotEmpty()) {
                Text("等待电脑确认：${pending.take(8)} · 本次申请尚未获准。",style=MaterialTheme.typography.bodySmall)
                Text("取消申请会同时关闭本次申请涉及的权限。",style=MaterialTheme.typography.bodySmall)
                TextButton(enabled=foreground && !loading,onClick={call(desktopAccessRequest("revoke",pendingScopes))}){Text("取消并关闭权限")}
            }
        }

        if(loading)LinearProgressIndicator(Modifier.fillMaxWidth())
        if(notice.isNotBlank())OutlinedCard(Modifier.fillMaxWidth()){Text(notice,Modifier.padding(12.dp))}

        ToolSection("连接恢复","恢复连接不会授予查看或控制权限") {
            ComputerReconnectButtons(vm,enabled=foreground&&!loading&&pending.isEmpty())
            ToolExplanation("状态操作的区别") {
                Text("刷新状态只读取当前电脑权限和原申请结果，不复连。申请授权会发送电脑确认弹窗，不修复断线。重新连接只修复所选电脑连接；完成后请回到上方刷新权限。")
            }
        }
    }
    confirmation?.let{s->AlertDialog(onDismissRequest={confirmation=null},title={Text("向电脑申请"+if(s=="both")"查看与控制两项权限" else if(s=="view")"查看权限"else"控制权限")},text={Text((if(s in listOf("control","both"))"将允许助手截图并把画面发送给模型，以及点击、输入和滚动。"else"将允许已鉴权手机查看当前Windows屏幕。")+"电脑会弹出确认窗口；未允许前权限保持原状。"+(if(session)"申请本次登录持续开启。"else"申请15分钟。"))},confirmButton={TextButton(enabled=!loading,onClick={confirmation=null;call(desktopAccessRequest("request",desktopAccessScopes(s),if(session)"session"else"15m"))}){Text("发送请求，去电脑确认")}},dismissButton={TextButton(onClick={confirmation=null}){Text("取消")}})}
}
internal fun withAssistantRecognition(c:Conversation,enabled:Boolean,quick:Boolean)=c.copy(fileAssistantEnabled=enabled,quickTaskRecognition=enabled && quick)
internal fun assistantRecognitionStatus(c:Conversation,config:ApiConfig):String=when{!c.fileAssistantEnabled->"文件助手未开启";!c.quickTaskRecognition->"文件助手已开启 · 快速识别未开启";config.intentModel.isBlank()->"快速识别待配置：尚未填写识别模型";c.mode!="dialogue"->"快速识别已设置 · 剧情模式不生效";else->"快速识别已生效 · "+config.intentModel}
@Composable
internal fun FileBackendDialog(vm:ChatViewModel,owner:String,dismiss:()->Unit){
    var value by remember(owner){mutableStateOf(vm.fileBackendSetting(owner))}
    val choices=listOf(
        "" to "跟随默认",
        "wifi" to "Wi-Fi 文件助手（局域网）",
        "wifi-openclaw" to "Wi-Fi 版 OpenClaw（高级·同Wi-Fi）",
        "wifi-hermes" to "Wi-Fi 版 Hermes（高级·同Wi-Fi）",
        "openclaw" to "OpenClaw（服务器）",
        "hermes" to "Hermes（服务器）",
    )
    AlertDialog(onDismissRequest=dismiss,title={Text(if(owner.isBlank())"默认文件助手后端" else "本会话文件助手后端")},text={
        Column{choices.filter{owner.isNotEmpty()||it.first.isNotEmpty()}.forEach{(id,label)->
            TextButton(onClick={value=id}){RadioButton(selected=value==id,onClick=null);Spacer(Modifier.width(8.dp));Text(label)}
        }}
    },confirmButton={TextButton(onClick={vm.setFileBackend(owner,value);dismiss()}){Text("保存")}},dismissButton={TextButton(onClick=dismiss){Text("取消")}})
}
@Composable
internal fun AssistantRecognitionDialog(vm:ChatViewModel,owner:String,dismiss:()->Unit){
    val c=vm.conversations.firstOrNull{it.id==owner}?:return
    var assistant by remember(owner){mutableStateOf(c.fileAssistantEnabled)};var quick by remember(owner){mutableStateOf(c.quickTaskRecognition)};var api by remember{mutableStateOf(false)}
    var backend by remember(owner){mutableStateOf(false)}
    if(backend){FileBackendDialog(vm,owner){backend=false};return}
    if(api){ApiSettings(vm.configStore,canActivate=vm.canChangeDefaultApi(),onActivated={vm.config=it},onDismiss={api=false});return}
    AlertDialog(onDismissRequest=dismiss,title={Text("本会话的文件助手与任务识别")},text={Column(verticalArrangement=Arrangement.spacedBy(10.dp)){
        Text(c.name)
        FileAssistantSetting(assistant,true){assistant=it;if(!it)quick=false}
        QuickTaskRecognitionSetting(assistant,quick,true){quick=it}
        TextButton(onClick={backend=true}){Text("本会话文件助手后端 · "+when(vm.fileBackendSetting(owner)){"wifi"->"Wi-Fi 文件助手";"wifi-openclaw"->"Wi-Fi 版 OpenClaw";"wifi-hermes"->"Wi-Fi 版 Hermes";"openclaw"->"OpenClaw（服务器）";"hermes"->"Hermes（服务器）";else->"跟随默认"})}
        Text("手机端自动识别文字制作任务适用于 Pro。各档位都可使用本机模型整理附件并在本机交付。",style=MaterialTheme.typography.bodySmall)
        TextButton(onClick={api=true}){Text("配置快速识别模型")}
    }},confirmButton={TextButton(enabled=!vm.busy,onClick={vm.setAssistantRecognition(owner,assistant,quick,dismiss)}){Text("保存设置")}},dismissButton={TextButton(onClick=dismiss){Text("取消")}})
}
