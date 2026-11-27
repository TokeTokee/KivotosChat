package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.UUID
import java.net.URI

internal fun qqQuickControlPayload(route:JSONObject,action:String,requestId:String,scope:String="",enabled:Boolean=true):JSONObject {
    require(action in listOf("quota-reset","python-permission","event-media-enable","python-repair-setting") && UUID.fromString(requestId).toString()==requestId)
    require(route.optJSONObject("controlStatus")?.optInt("version")==1){"请先升级服务器快捷控制组件。"}
    val body=JSONObject().put("action",action).put("routeId",route.getString("id")).put("revision",route.getInt("revision")).put("requestId",requestId)
    if(action=="quota-reset"){
        require(scope in listOf("proactive","total","events"))
        val day=route.getJSONObject("controlStatus").getString("day");require(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}").matches(day))
        body.put("day",day).put("scope",scope)
    }
    if(action in listOf("python-permission","python-repair-setting"))body.put("enabled",enabled)
    if(action=="python-repair-setting")require(route.getJSONObject("controlStatus").optInt("toolLoopVersion")==1){"请先升级工具闭环服务端。"}
    return body
}
internal fun validDiscoveryLink(url:String):Boolean=runCatching{val u=URI(url);u.scheme=="https"&&u.rawUserInfo==null&&u.port==-1&&u.rawQuery==null&&u.rawFragment==null&&((u.host=="www.bilibili.com"&&Regex("/video/BV[A-Za-z0-9]{10}").matches(u.path))||(u.host=="github.com"&&Regex("/SchaleDB/SchaleDB/blob/main/images/student/portrait/[0-9]+\\.webp").matches(u.path))||(u.host=="commons.wikimedia.org"&&u.path.startsWith("/wiki/File:")))}.getOrDefault(false)

@Composable
internal fun QqQuickButton(vm:ChatViewModel,route:JSONObject,label:String,action:String,explanation:String,scope:String="",enabled:Boolean=true) {
    var confirm by remember{mutableStateOf(false)}
    var pending by rememberSaveable(companionSourceKey(vm.cloudConfig),route.getString("id"),action,scope,enabled){mutableStateOf("")}
    var sending by remember{mutableStateOf(false)};var notice by remember{mutableStateOf("")}
    LaunchedEffect(route.optJSONObject("controlStatus")?.optString("day")){
        if(action=="quota-reset"&&pending.isNotBlank()&&JSONObject(pending).optString("day")!=route.optJSONObject("controlStatus")?.optString("day")){pending="";notice="日期已更新，请按今天的额度操作。"}
    }
    fun send(){
        if(vm.busy||sending)return
        try{if(pending.isBlank())pending=qqQuickControlPayload(route,action,UUID.randomUUID().toString(),scope,enabled).toString()}catch(e:Exception){notice=e.message ?: "请求未创建";return}
        sending=true;notice=""
        vm.messagingAction(JSONObject(pending)){ok->sending=false;if(ok){pending="";notice=""}else if(vm.messagingNotice.contains("HTTP 409")||vm.messagingNotice.contains("HTTP 400")){pending="";notice="服务器拒绝了这次请求，没有应用；请刷新后重新确认。"}else notice="尚未确认；请刷新核对。重试会沿用原编号，不会重复清零。"}
    }
    TextButton(enabled=!vm.busy&&!sending&&route.optJSONObject("controlStatus")?.optInt("version")==1,onClick={if(pending.isNotBlank())send() else confirm=true}){Text(if(sending)"处理中…" else if(pending.isNotBlank())"核对上次操作" else label)}
    if(notice.isNotBlank())Text(notice,style=MaterialTheme.typography.bodySmall)
    if(confirm)AlertDialog(onDismissRequest={confirm=false},title={Text(label+"？")},text={Text(explanation)},confirmButton={TextButton(onClick={confirm=false;send()}){Text("确认")}},dismissButton={TextButton(onClick={confirm=false}){Text("取消")}})
}

@Composable
internal fun QqPythonPermission(vm:ChatViewModel,route:JSONObject) {
    val allowed=route.optBoolean("pythonWorkshop")
    Text("${route.optString("name")} · ${route.optString("peer")}\n临时 Python："+if(allowed)"服务器已允许" else "未允许",style=MaterialTheme.typography.titleSmall)
    QqQuickButton(vm,route,if(allowed)"关闭临时Python" else "开启临时Python","python-permission",if(allowed)"关闭本QQ绑定的临时程序权限。" else "允许本QQ绑定按你发送的制作要求编写并提交临时Python程序，由已配对主电脑或已开启后备的安卓执行；产物发回本QQ会话。只更新这个开关，角色卡和其他设置保留。",enabled=!allowed)
    if(allowed&&route.optJSONObject("controlStatus")?.optInt("toolLoopVersion")==1){
        val repair=route.optJSONObject("controlStatus")?.optBoolean("pythonRepair")==true
        Text("代码错误后自动修正一次："+if(repair)"已开启" else "未开启",style=MaterialTheme.typography.bodySmall)
        QqQuickButton(vm,route,if(repair)"关闭一次自动修正" else "开启一次自动修正","python-repair-setting",if(repair)"关闭后，后续新任务的代码错误不再自动尝试修正。" else "仅对新任务中已确认的Python代码错误，最多额外调用一次模型修改代码，再生成一个独立修正尝试。沿用本绑定的综合次数额度；原程序和错误保留。超时、掉线、结果不明和发送不明不会自动重做。",enabled=!repair)
    }
    if(route.optJSONObject("controlStatus")==null)Text("开启按钮需要本轮服务器快捷控制更新；请先升级服务器，再刷新绑定状态。",style=MaterialTheme.typography.bodySmall)
}

@Composable
internal fun QqQuotaReset(vm:ChatViewModel,route:JSONObject,kind:String) {
    val label=when(kind){"proactive"->"主动次数";"total"->"综合次数";"events"->"随机事件次数";else->error("unknown quota")}
    QqQuickButton(vm,route,"重置$label","quota-reset","将本绑定今天的${label}计数清零，恢复对应可用次数。后续仍按原计划运行，可能继续消耗API费用；实际账户资金不增加，聊天、原任务、未回复数和其他额度不变。",scope=kind)
}

@Composable
internal fun QqEventControls(vm:ChatViewModel,route:JSONObject) {
    val s=route.optJSONObject("eventStatus");val coroutine=rememberCoroutineScope();val uri=LocalUriHandler.current
    var busy by remember(route.getString("id")){mutableStateOf(false)};var result by remember(route.getString("id")){mutableStateOf<JSONObject?>(null)};var notice by remember(route.getString("id")){mutableStateOf("")}
    fun check(kind:String){busy=true;notice="正在检查公开来源，不调用模型或发送QQ消息…";coroutine.launch{try{
        result=cloudRequest(vm.cloudConfig,"/cloud/messaging/manage",JSONObject().put("action","event-source-check").put("routeId",route.getString("id")).put("kind",kind),30000)
        notice=if(result?.optBoolean("cached")==true)"显示60秒内的检查结果。" else "来源检查完成，没有发送QQ消息。"
        if(!vm.busy)vm.messagingAction(JSONObject().put("action","list"))
    }catch(e:Exception){notice=e.message ?: "来源检查未完成"}finally{busy=false}}}
    OutlinedCard(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){
        Text("每日随机事件",style=MaterialTheme.typography.titleSmall)
        Text((if(s?.optBoolean("enabled")==true)"已开启" else "未开启")+" · 剩余 ${outreachRemaining(s,"remaining")} 次 · 本轮已抽中 ${outreachRemaining(s,"attemptsToday")}/${outreachRemaining(s,"limit")}")
        QqQuotaReset(vm,route,"events")
        Text("图片类型："+(if(s?.optBoolean("imageEnabled")==true)"已允许" else "未允许")+" · 视频类型："+(if(s?.optBoolean("videoEnabled")==true)"已允许" else "未允许"))
        Text("随机事件随主动联系触发；每次检查有 ${s?.optInt("chance") ?: 0}% 的抽取概率。"+(if(s?.optBoolean("proactiveEnabled")==true)"" else "当前QQ主动联系未开启，需先在绑定设置开启。"),style=MaterialTheme.typography.bodySmall)
        if(s?.optBoolean("enabled")!=true||!s.optBoolean("imageEnabled")||!s.optBoolean("videoEnabled"))QqQuickButton(vm,route,"允许图片与视频随机事件","event-media-enable","允许在本QQ绑定原有主动联系计划中抽取图片和视频话题。保持其他类型、概率、每日上限和角色资料；不会立即发送。")
        Text("视频目前分享B站链接与可用封面；不会下载并发送完整视频文件。",style=MaterialTheme.typography.bodySmall)
        if(s?.has("deliveredToday")==true)Text("今日随机事件：已送达 ${s.optInt("deliveredToday")} 条 · 未完成 ${s.optInt("failedToday")} 条",style=MaterialTheme.typography.bodySmall)
        s?.optJSONObject("latest")?.let{last->
            Text("最近抽中："+qqRandomEventLabel(last.optString("kind"))+" · "+qqRecordDeliveryLabel(last.optString("state"),""))
            if(last.optString("error").isNotBlank())Text(last.optString("error"),style=MaterialTheme.typography.bodySmall)
            if(last.optString("deliveryNotice").isNotBlank())Text(last.optString("deliveryNotice"),style=MaterialTheme.typography.bodySmall)
            last.optJSONObject("material")?.let{m->Text(if(m.optString("state")=="ready")"本条事件已取得素材：${m.optString("source")} · ${m.optString("title")}" else m.optString("reason","本条事件未取得公开素材，改用普通话题。"),style=MaterialTheme.typography.bodySmall)}
        }

        Row{TextButton(enabled=!busy&&route.optJSONObject("controlStatus")!=null,onClick={check("image")}){Text("检查图片来源")};TextButton(enabled=!busy&&route.optJSONObject("controlStatus")!=null,onClick={check("video")}){Text("检查视频来源")}}
        if(notice.isNotBlank())Text(notice,style=MaterialTheme.typography.bodySmall)
        val checked=result?.optJSONObject("result") ?: s?.optJSONArray("sourceChecks")?.optJSONObject(0)?.optJSONObject("result")
        checked?.let{m->
            Text("下方是独立的来源检查，不表示上面的主动事件已经发送。",style=MaterialTheme.typography.bodySmall)
            Text(if(m.optString("state")=="ready")"来源检查找到：${m.optString("title")}（${m.optString("source")}）" else m.optString("reason","没有找到可用素材。"))
            if(validDiscoveryLink(m.optString("url")))TextButton(onClick={uri.openUri(m.getString("url"))}){Text("打开来源预览")}
            val attempts=m.optJSONArray("attempts");if(attempts!=null)for(i in 0 until attempts.length()){val a=attempts.getJSONObject(i);Text("${a.optString("source")}：${a.optString("reason")}",style=MaterialTheme.typography.bodySmall)}
        }
        route.optJSONObject("controlStatus")?.optJSONObject("resets")?.optJSONObject("events")?.let{Text("今天已重置${it.optInt("resets")}次；此前计数${it.optInt("previousAttempts")}次仍有记录。",style=MaterialTheme.typography.bodySmall)}
    }}
}
