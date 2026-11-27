package com.mrfeng.kivotoschat

import android.os.SystemClock
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONObject
import java.util.UUID

internal fun reconnectPayload(kind:String,id:String):JSONObject {
    require(kind in listOf("host","private") && UUID.fromString(id).toString()==id)
    return JSONObject().put("action","connection-request").put("target",kind).put("id",id)
}
internal fun outreachCountdown(seconds:Long):String {
    val n=seconds.coerceAtLeast(0)
    return when {n==0L->"已到检查时间，等待调度";n>=3600->"${n/3600}小时${n%3600/60}分";n>=60->"${n/60}分${n%60}秒";else->"${n}秒"}
}
internal fun outreachRemaining(status:JSONObject?,key:String):String = if(status?.has(key)==true && !status.isNull(key))status.optInt(key).coerceAtLeast(0).toString() else "未读取"

@Composable
internal fun QqOutreachStatus(vm:ChatViewModel,route:JSONObject) {
    val s=route.optJSONObject("proactiveStatus")
    val anchor=remember(s){SystemClock.elapsedRealtime()}
    var elapsed by remember(s){mutableStateOf(0L)}
    LaunchedEffect(s){while(true){elapsed=(SystemClock.elapsedRealtime()-anchor)/1000;delay(1000)}}
    ToolSection("主动联系 · 今日可用") {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("主动额度剩余 ${outreachRemaining(s,"remainingAttempts")} 次 · 综合可用 ${outreachRemaining(s,"effectiveRemainingAttempts")} 次")
            Text("绑定全部模型尝试剩余 ${outreachRemaining(s,"totalRemainingAttempts")} 次（普通回复、规划与主动共用）",style=MaterialTheme.typography.bodySmall)
            Text("额度重置经确认后立即生效，不需要保存页面设置。", style = MaterialTheme.typography.bodySmall)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                QqQuotaReset(vm,route,"proactive")
                QqQuotaReset(vm,route,"total")
            }
            route.optJSONObject("controlStatus")?.optJSONObject("resets")?.let{resets->
                listOf("proactive" to "主动","total" to "综合").forEach{(key,name)->resets.optJSONObject(key)?.let{Text("${name}今天重置${it.optInt("resets")}次，此前计数${it.optInt("previousAttempts")}次仍有记录。",style=MaterialTheme.typography.bodySmall)}}
            }

            Text(s?.optString("reason")?.ifBlank{"状态未读取"} ?: "状态未读取")
            if(s?.has("serverNow")==true){
                val next=s.optDouble("nextCheckAt")
                if(next>0 && !s.optBoolean("blocked")) {
                    Text("下次主动检查："+outreachCountdown((next-s.optDouble("serverNow")).toLong()-elapsed))
                    val format=java.text.SimpleDateFormat("MM-dd HH:mm:ss",java.util.Locale.CHINA).apply{timeZone=java.util.TimeZone.getTimeZone("Asia/Shanghai")}
                    Text("预计检查时间："+format.format(java.util.Date((next*1000).toLong()))+"（北京时间）",style=MaterialTheme.typography.bodySmall)
                }
                else Text("当前未安排可执行的主动检查；先处理上面的原因。")
                ToolExplanation("检查时间与额度说明") {
                    Text("这是随机抽定的检查时间；模型可以决定暂不打扰，并非保证届时发送。午夜按北京时间重置额度。",style=MaterialTheme.typography.bodySmall)
                }
                s.optJSONObject("lastOutcome")?.let{last->Text("最近主动记录：${qqRecordDeliveryLabel(last.optString("state"),"")}"+(if(last.optString("error").isNotBlank())" · "+last.optString("error") else ""),style=MaterialTheme.typography.bodySmall)}
            }else Text("请升级服务器以读取余额和倒计时；未读取不代表0。",style=MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
internal fun DeepSeekBalance(vm:ChatViewModel) {
    val cfg=vm.cloudConfig;val scope=rememberCoroutineScope()
    var busy by remember(cfg){mutableStateOf(false)};var notice by remember(cfg){mutableStateOf("")}
    TextButton(enabled=!busy,onClick={busy=true;scope.launch{try{
        val r=cloudRequest(cfg,"/cloud/messaging/manage",JSONObject().put("action","account-balance"),20000)
        val list=r.getJSONArray("balances")
        notice=(0 until list.length()).joinToString("；"){val b=list.getJSONObject(it);"${b.getString("currency")} ${b.getString("total_balance")}"}+if(r.optBoolean("available"))" · 账户可用" else " · 账户不可用"
    }catch(_:Exception){notice="账户余额未取得，请检查服务器版本与官方API连接；主动次数余额见各绑定。"}finally{busy=false}}}){Text(if(busy)"查询账户余额…" else "查询 DeepSeek 账户余额")}
    if(notice.isNotBlank())Text(notice)
}

@Composable
internal fun ComputerConnectionControls(vm:ChatViewModel) {
    val cfg=vm.cloudConfig;val scope=rememberCoroutineScope()
    var state by remember(cfg){mutableStateOf<JSONObject?>(null)}
    var busy by remember(cfg){mutableStateOf(false)};var notice by remember(cfg){mutableStateOf("")}
    var requestId by remember(cfg){mutableStateOf("")};var target by remember(cfg){mutableStateOf("")}
    var checked by remember(cfg){mutableStateOf("")};var computerConfig by remember(cfg){mutableStateOf<ApiConfig?>(null)}
    var selector by remember{mutableStateOf(false)};var pairKind by remember{mutableStateOf<String?>(null)};var pair by remember(cfg){mutableStateOf("")}
    var switchTarget by remember{mutableStateOf<String?>(null)};var switchConfig by remember{mutableStateOf<ApiConfig?>(null)};var switchIdentity by remember{mutableStateOf<PrivateDesktopIdentity?>(null)}
    suspend fun read(){state=workshopRpc(cfg,JSONObject().put("action","connection-status"));require(state?.optInt("connectionControlVersion")==1){"请升级服务器复连组件。"}}
    LaunchedEffect(cfg,requestId){while(true){try{
        read()
        if(requestId.isNotBlank() && checked!=requestId){
            val rows=state?.optJSONArray("requests")
            val r=rows?.let{(0 until it.length()).map{n->it.getJSONObject(n)}.firstOrNull{row->row.optString("id")==requestId}}
            if(r!=null){
                notice=when(r.optString("state")){"queued"->"复连已排队，等待${desktopEnvironmentLabel(target)}联网领取（最多10分钟）。";"running"->"电脑正在处理固定复连请求…";"expired"->"10分钟内未领取。请确认电脑已开机、登录和联网。";"unknown"->"电脑结果未确认；请只读检查连接，不会重做原任务。";"done"->"电脑已处理："+(r.optJSONObject("result")?.optString("reason") ?: "状态未读取");else->"状态未读取"}
                if(r.optString("state")=="done"){
                    val c=computerConfig
                    if(vm.desktopEnvironment!=target){notice="${desktopEnvironmentLabel(target)}已处理复连；当前选择已改变，请切回原电脑后只读核对。";checked=requestId}
                    else if(c!=null)try{
                        if(target=="private")vm.openClawStore.requireSelectedIdentity(c,requestPrivateDesktopIdentity(c))
                        checkOpenClaw(c);notice="${desktopEnvironmentLabel(target)}连接核验通过。桌面查看与控制仍沿用本人授权。";checked=requestId
                    }catch(_:Exception){notice+="\n远端尚未核验通过，继续等待；也可手动只读检查。"}
                }
            }
        }
    }catch(e:Exception){notice=e.message ?: "云端复连状态未取得。"};delay(if(requestId.isNotBlank()&&checked!=requestId)5000 else 15000)}}
    val workers=state?.optJSONArray("workers")
    fun receiverStatus(kind:String):String {
        val rows=workers?.let{(0 until it.length()).map{n->it.getJSONObject(n)}.filter{w->w.optString("kind")==kind}}
        return when {
            rows==null -> "复连接收器未读取"
            rows.any{it.optBoolean("online")&&it.optInt("connectionVersion")>=1} -> "复连接收器在线"
            rows.isEmpty() -> "尚未配对接收器"
            rows.any{it.optInt("connectionVersion")>=1} -> "接收器离线"
            else -> "接收器需更新"
        }
    }
    Column(verticalArrangement=Arrangement.spacedBy(12.dp)) {
        ToolSection("任务电脑","当前选择：${desktopEnvironmentLabel(vm.desktopEnvironment)}") {
            Text("新任务会发往当前选择；切换不会改变已创建任务的来源。",style=MaterialTheme.typography.bodySmall)
            AppRow(
                "主电脑",
                if(vm.desktopEnvironment=="host") "当前任务电脑" else "切换前需确认",
                enabled=!busy&&!vm.busy,
                glyph=UiGlyph.Screen,
                selected=vm.desktopEnvironment=="host",
                onClick={switchTarget="host"}
            )
            AppRow(
                "副电脑 · 虚拟机",
                if(vm.desktopEnvironment=="private") "当前任务电脑" else "先核验连接，再确认切换",
                enabled=!busy&&!vm.busy,
                glyph=UiGlyph.Screen,
                selected=vm.desktopEnvironment=="private",
                onClick={
                    busy=true
                    scope.launch{try{
                        val c=vm.openClawStore.loadGuest();switchIdentity=requestPrivateDesktopIdentity(c);switchConfig=c;switchTarget="private"
                    }catch(e:Exception){notice="副电脑核验未通过，请先管理连接地址。\n"+friendlyApiError(e)}finally{busy=false}}
                }
            )
            Text("当前选择不代表在线；副电脑断线不会自动改用主电脑。",style=MaterialTheme.typography.bodySmall)
        }

        ToolSection("连接接收器","只读显示两台电脑的复连组件状态") {
            listOf("host" to "主电脑","private" to "副电脑 · 虚拟机").forEach{(kind,label)->
                OutlinedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                        Text(label,style=MaterialTheme.typography.titleSmall)
                        Text(receiverStatus(kind),style=MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        ToolSection("复连与核对","处理连接状态，不处理任务内容") {
            Text("复连只处理连接，不重做原任务，也不开启桌面查看或控制权限。电脑需开机并登录 Windows。",style=MaterialTheme.typography.bodySmall)
            Button(
                enabled=!busy&&!vm.busy,
                onClick={busy=true;target=vm.desktopEnvironment;checked="";requestId="";scope.launch{try{
                    computerConfig=if(target=="private")vm.openClawStore.loadGuest() else vm.openClawStore.loadHost()
                    val r=workshopRpc(cfg,reconnectPayload(target,UUID.randomUUID().toString()));state=r;requestId=r.getString("requestId");notice="复连请求已保存。"
                }catch(e:Exception){notice=e.message ?: "请求未确认，请刷新核对。"}finally{busy=false}}},
                modifier=Modifier.fillMaxWidth()
            ){Text(if(busy)"处理中…" else "重新连接当前电脑")}
            OutlinedButton(
                enabled=!busy,
                onClick={busy=true;scope.launch{try{val kind=vm.desktopEnvironment;val c=if(kind=="private")vm.openClawStore.loadGuest() else vm.openClawStore.loadHost();if(kind=="private")vm.openClawStore.requireSelectedIdentity(c,requestPrivateDesktopIdentity(c));notice=desktopEnvironmentLabel(kind)+"："+checkOpenClaw(c)}catch(e:Exception){notice=friendlyApiError(e)}finally{busy=false}}},
                modifier=Modifier.fillMaxWidth()
            ){Text("只读核对当前连接")}
            ToolExplanation("复连结果与接收器说明") {
                Text("独立云端接收器可在隧道断线时领取固定复连请求；请求最多等待10分钟。接收器只处理连接，不重做原任务。")
                Text("复连完成后会再次核验连接；如果当前选择已改变，只报告原电脑结果，不会替你切换任务电脑。")
            }
        }

        ToolSection("接收器配对","为对应电脑生成一次性命令") {
            Text("配对命令只发给对应电脑执行；生成命令不会立即撤销旧接收器。",style=MaterialTheme.typography.bodySmall)
            AppRow("主电脑接收器","生成配对命令",enabled=!busy,glyph=UiGlyph.Plus,onClick={pairKind="host"})
            AppRow("副电脑接收器","生成配对命令",enabled=!busy,glyph=UiGlyph.Plus,onClick={pairKind="private"})
            if(pair.isNotBlank()){
                SelectionContainer{Text(pair)}
                Text("请在本轮电脑更新包解压目录运行；命令有效5分钟。",style=MaterialTheme.typography.bodySmall)
            }
        }

        ToolSection("副电脑连接地址") {
            AppRow("管理副电脑连接地址","编辑独立连接并进行只读核验",glyph=UiGlyph.Tools,onClick={selector=true})
        }
        if(notice.isNotBlank())OutlinedCard(Modifier.fillMaxWidth()){Text(notice,Modifier.padding(12.dp))}
    }
    switchTarget?.let{kind->AlertDialog(onDismissRequest={switchTarget=null},title={Text("切换到"+desktopEnvironmentLabel(kind)+"？")},text={Text("新任务将发往这台电脑；已创建任务保留原来源，查看与操作权限仍需本人确认。")},confirmButton={TextButton(enabled=!busy&&!vm.busy,onClick={switchTarget=null;busy=true;vm.switchDesktopEnvironment(kind,if(kind=="private")switchConfig else null,if(kind=="private")switchIdentity else null){notice=it;busy=false}}){Text("确认切换")}},dismissButton={TextButton(onClick={switchTarget=null}){Text("取消")}})}
    pairKind?.let{kind->AlertDialog(onDismissRequest={pairKind=null},title={Text("配对"+desktopEnvironmentLabel(kind)+"？")},text={Text("生成新命令不会立即撤销现有执行器；新电脑成功配对后，会替换同类接收器。请在对应电脑的本轮解压目录运行。")},confirmButton={TextButton(onClick={pairKind=null;busy=true;scope.launch{try{val r=workshopRpc(cfg,JSONObject().put("action","pair-code").put("kind",kind));pair=workshopPairCommand(cfg.baseUrl,r.getString("code"),kind)}catch(e:Exception){notice=e.message ?: "配对命令未取得"}finally{busy=false}}}){Text("生成命令")}},dismissButton={TextButton(onClick={pairKind=null}){Text("取消")}})}
    if(selector)PrivateDesktopDialog(vm){selector=false}
}
