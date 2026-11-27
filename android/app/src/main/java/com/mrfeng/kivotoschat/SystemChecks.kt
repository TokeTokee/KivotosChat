package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONObject
import java.util.UUID
import java.net.URI
import java.net.HttpURLConnection

internal fun chatModelsCheckEndpoint(base:String)=completionEndpoint(base).removeSuffix("/chat/completions")+"/models"
internal suspend fun fetchChatModels(config:ApiConfig):List<String> = withContext(Dispatchers.IO) {
    require(config.apiKey.none { it == '\r' || it == '\n' }) { "API Key 不能包含换行。" }
    val c=URI(chatModelsCheckEndpoint(config.baseUrl)).toURL().openModelConnection()
    try{
        c.instanceFollowRedirects=false;c.connectTimeout=8000;c.readTimeout=12000
        if (config.apiKey.isNotBlank()) c.setRequestProperty("Authorization","Bearer "+config.apiKey)
        val status = c.responseCode
        if (status != 200) throw RequestHttpError(status, when (status) {
            401, 403 -> "密钥无效或没有模型列表访问权限"
            404, 405 -> "服务商没有提供模型列表，可以手动填写模型 ID"
            else -> "模型列表请求失败"
        })
        val text = c.inputStream.use{readBounded(it,256*1024)}.toString(Charsets.UTF_8).trimStart().removePrefix("\uFEFF")
        if (text.trimStart().startsWith("<")) throw IllegalArgumentException("模型列表接口返回了网页。请核对中转站 API 路径和代理分流。")
        val models=JSONObject(text).getJSONArray("data")
        List(models.length()) { models.optJSONObject(it)?.optString("id").orEmpty() }
            .filter { it.isNotBlank() && it.length <= 200 && it.none(Char::isISOControl) }.distinct().sorted()
    }finally{c.disconnect()}
}

internal suspend fun checkChatApi(config:ApiConfig):String {
    if(config.baseUrl.isBlank())return "尚未配置聊天API。"
    val listed=config.model in fetchChatModels(config)
    return "模型列表接口可访问；当前模型"+(if(listed)"已列出" else "未列出")+"。只读取列表，未调用模型。"
}

internal data class SystemCheck(val title:String,val status:String,val detail:String,val at:Long=System.currentTimeMillis())
internal suspend fun collectSystemChecks(probes:List<Pair<String,suspend ()->String>>):List<SystemCheck> = supervisorScope {
    probes.map{(title,probe)->async{try{SystemCheck(title,"已读取",probe())}catch(e:CancellationException){throw e}catch(_:Exception){SystemCheck(title,"未确认","连接、鉴权或组件未就绪；本项失败不影响其他项。")}}}.awaitAll()
}
internal fun desktopAccessScopes(choice:String):List<String> = when(choice){"both"->listOf("view","control");"view","control"->listOf(choice);else->error("未知授权范围")}

@Composable
internal fun AllSystemChecks(vm:ChatViewModel) {
    val cfg=vm.cloudConfig.copy();val source=companionSourceKey(cfg);val scope=rememberCoroutineScope()
    var busy by remember(source){mutableStateOf(false)}
    var results by remember(source){mutableStateOf<List<SystemCheck>>(emptyList())}
    var notice by remember(source){mutableStateOf("")}
    OutlinedButton(enabled=!busy,onClick={busy=true;results=emptyList();scope.launch{try{
        val probes=mutableListOf<Pair<String,suspend ()->String>>()
        val chatApi=vm.config.copy()
        probes+="当前聊天API" to suspend {val value=checkChatApi(chatApi);require(vm.config==chatApi);value}
        probes+="云端服务与执行器" to suspend {
            val r=workshopRpc(cfg,JSONObject().put("action","runtime-status"))
            require(r.optInt("runtimeStatusVersion")==1&&r.optBoolean("readOnly"))
            val workers=r.getJSONArray("workers")
            "发行：${r.optString("serverRelease")}\n"+(0 until workers.length()).joinToString("\n"){runtimeWorkerLabel(workers.getJSONObject(it))}.ifBlank{"没有已配对电脑执行器"}
        }
        probes+="Hermes与原生工具" to suspend {
            val worker=hermesRpc(cfg,JSONObject().put("action","hermes-list").put("thread","capability-check")).getJSONObject("worker")
            val plain=hermesToolReadiness(worker,false);val native=hermesToolReadiness(worker,true)
            "文字：${plain.state} · ${plain.detail}\n原生：${native.state} · ${native.detail}"
        }
        probes+="QQ / NapCat" to suspend {
            val r=cloudRequest(cfg,"/cloud/messaging/manage",JSONObject().put("action","probe"),20000)
            if(r.optBoolean("ready"))"QQ接口在线，登录账号核对通过；没有发送消息。" else "QQ接口或登录尚未就绪：${r.optString("reason")}"
        }
        for(kind in listOf("host","private")){
            probes+=desktopEnvironmentLabel(kind) to suspend {
                val c=if(kind=="host")vm.openClawStore.loadHost() else vm.openClawStore.loadGuest()
                if(c.baseUrl.isBlank()||c.apiKey.isBlank())"尚未配置连接，不作离线判断。" else {
                    if(kind=="private")vm.openClawStore.requireSavedGuestIdentity(c,requestPrivateDesktopIdentity(c))
                    val link=checkOpenClaw(c)
                    val control=ReplyControl()
                    val access=try{requestDesktopAccess(c,desktopAccessRequest("status"),control)}finally{control.stop()}
                    require((if(kind=="host")vm.openClawStore.loadHost() else vm.openClawStore.loadGuest())==c)
                    link+"\n电脑确认服务："+(if(access.optBoolean("brokerOnline"))"在线" else "未在线")+"；查看："+(if(access.optBoolean("viewEnabled"))"已授权" else "未授权")+"；控制："+(if(access.optBoolean("controlEnabled"))"已授权" else "未授权")
                }
            }
        }
        val read=collectSystemChecks(probes)
        require(companionSourceKey(vm.cloudConfig)==source)
        results=read+SystemCheck("本手机执行器","本机状态",if(PythonWorkshopService.running)"服务运行中；实际领取以任务记录为准。" else "服务未运行；可在手机工具页开启。")
        notice="本轮只读检查完成。没有切换电脑、申请授权、提交任务或重启服务。"
    }catch(e:CancellationException){throw e}catch(_:Exception){notice="配置读取失败或检查期间连接已变化，请重试；没有执行任务。"}finally{busy=false}}}){Text(if(busy)"正在读取各环境…" else "一键读取全部已配置环境状态")}
    Text("并行检查云端、QQ、已保存的主电脑和副电脑及本机服务；不会扫描其他地址。电脑未配置、组件离线与权限未开分别说明。",style=MaterialTheme.typography.bodySmall)
    if(notice.isNotBlank())Text(notice)
    results.forEach{r->OutlinedCard(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
        Text("${r.title} · ${r.status}",style=MaterialTheme.typography.titleMedium);Text(r.detail);Text(companionTime(r.at),style=MaterialTheme.typography.bodySmall)
    }}}
}

@Composable
internal fun ComputerReconnectButtons(vm:ChatViewModel,enabled:Boolean=true) {
    val cfg=vm.cloudConfig.copy();val scope=rememberCoroutineScope()
    var busy by remember(cfg){mutableStateOf(false)};var notice by remember(cfg){mutableStateOf("")}
    var target by remember(cfg){mutableStateOf("")};var id by remember(cfg){mutableStateOf("")}
    var waiting by remember(cfg){mutableStateOf(false)}
    suspend fun read(){
        val r=workshopRpc(cfg,JSONObject().put("action","connection-status"));require(vm.cloudConfig==cfg)
        val rows=r.optJSONArray("requests")
        val found=rows?.let{(0 until it.length()).map{n->it.getJSONObject(n)}.firstOrNull{it.optString("id")==id}}
        if(found!=null){val state=found.optString("state");waiting=state in listOf("queued","running")
            notice=desktopEnvironmentLabel(target)+" · "+when(state){"queued"->"已排队，等待电脑联网领取";"running"->"正在处理复连";"done"->"复连处理已返回，请刷新授权或检查连接";"expired"->"请求过期，请确认已开机、登录和联网";else->"结果未确认，请只读核对原请求"}}
        else notice="尚未找到原请求；结果未确认，不会自动重发。"
    }
    Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
        listOf("host","private").forEach{kind->OutlinedButton(enabled=enabled&&!busy&&!waiting,onClick={busy=true;target=kind;id=UUID.randomUUID().toString();scope.launch{try{
            workshopRpc(cfg,reconnectPayload(kind,id));waiting=true;notice=desktopEnvironmentLabel(kind)+"复连请求已发送，请刷新原请求。"
        }catch(_:Exception){waiting=true;notice="复连提交未确认，请刷新原请求核对，避免重复发送。"}finally{busy=false}}},modifier=Modifier.fillMaxWidth()){Text(desktopEnvironmentLabel(kind)+" · 重新连接")}}
    }
    if(id.isNotBlank())TextButton(enabled=enabled&&!busy,onClick={busy=true;scope.launch{try{read()}catch(_:Exception){notice="复连状态读取失败，保留原请求。"}finally{busy=false}}}){Text("刷新复连请求 ${id.take(8)}")}
    if(notice.isNotBlank())Text(notice)
    Text("复连：请电脑侧已配对接收器恢复隧道并启动缺失组件，电脑需开机、登录和联网。不会重做任务或授予权限，也不会强制重启仍运行的网关；副电脑复连不会切换当前任务电脑。",style=MaterialTheme.typography.bodySmall)
}
