package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.json.JSONObject

internal fun qqSendReceiptLines(row:JSONObject):List<String> = buildList {
    val id=row.optString("sent_id")
    if(id.isNotBlank())add("QQ接口返回编号：$id")
    val parts=row.optJSONArray("parts")
    if(parts!=null)for(i in 0 until parts.length()){
        val p=parts.getJSONObject(i)
        add("第${p.optInt("part")+1}段 · ${qqRecordDeliveryLabel(p.optString("state"),"")}"+p.optString("sent_id").takeIf{it.isNotBlank()}?.let{" · 编号 $it"}.orEmpty())
    }
    if(row.optString("state")=="sent")add("QQ接口已接受；这不证明收件客户端已经显示。缺失时请保留编号核对，避免直接重复发送。")
}

internal fun runtimeWorkerLabel(w:JSONObject):String {
    val name=when(w.optString("kind")){"private"->"独立虚拟机";"android"->"手机";"host"->"主电脑";else->"其他执行器"}
    return name+" · "+when {
        !w.optBoolean("enabled")->"已停用"
        w.optBoolean("draining")->"维护中，暂停领取新任务"
        w.optBoolean("online")->"执行器在线"
        else->"执行器离线"
    }+" · 上次心跳${w.optLong("ageSeconds")}秒前"
}

@Composable
internal fun installedAppVersion(): String {
    val context = androidx.compose.ui.platform.LocalContext.current
    return remember(context) {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        "${info.versionName} · 构建 ${androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(info)}"
    }
}

@Composable
internal fun RuntimeStatusDialog(vm:ChatViewModel,close:()->Unit) {
    val appVersion = installedAppVersion()
    val cfg=vm.cloudConfig.copy();val source=companionSourceKey(cfg);val scope=rememberCoroutineScope()
    var result by remember(source){mutableStateOf<JSONObject?>(null)}
    var notice by remember(source){mutableStateOf("尚未核对服务器。")}
    var checking by remember(source){mutableStateOf(false)}
    fun refresh(){if(checking)return;checking=true;scope.launch{try {
        val value=workshopRpc(cfg,JSONObject().put("action","runtime-status"))
        require(companionSourceKey(vm.cloudConfig)==source){"服务器已切换，未显示旧结果。"}
        require(value.optInt("runtimeStatusVersion")==1&&value.optBoolean("readOnly")){"状态接口不兼容。"}
        result=value;notice="只读核对完成。"
    }catch(e:Exception){result=null;notice="本次未确认运行版本："+(e.message ?: "连接失败")+"。可能是旧服务端或连接异常；不会据此认定所有功能不可用。"}finally{checking=false}}}
    LaunchedEffect(source){refresh()}
    TaskPage("运行版本与链路",close){
        Text("手机版本 $appVersion",style=MaterialTheme.typography.titleMedium)
        Text("本手机执行服务："+if(PythonWorkshopService.running)"正在运行" else "未运行；需要时在手机工具页开启")
        Text("此页只读运行状态，不发送QQ消息、不调用模型或重启服务。")
        AllSystemChecks(vm)
        HorizontalDivider()
        Text(notice)
        OutlinedButton(enabled=!checking,onClick={refresh()}){Text(if(checking)"正在核对…" else "重新核对")}
        result?.let {r->
            Text("服务器发行："+r.optString("serverRelease"))
            Text("核对时间："+companionTime((r.optDouble("checkedAt")*1000).toLong()))
            Text("手机指定执行："+if(r.optInt("phoneTargetVersion")>=1)"支持" else "未确认")
            Text("离线排队提示："+if(r.optInt("waitingNoticeVersion")>=1)"支持" else "未确认")
            Text("随机事件失败提示："+if(r.optInt("eventFailureNoticeVersion")>=1)"支持" else "未确认")
            HorizontalDivider();Text("执行器",style=MaterialTheme.typography.titleMedium)
            val workers=r.optJSONArray("workers")
            if(workers==null||workers.length()==0)Text("没有配对的电脑执行器；手机执行器请在手机工具页查看常驻服务状态。")
            if(workers!=null)for(i in 0 until workers.length())Text(runtimeWorkerLabel(workers.getJSONObject(i)))
            val counts=r.optJSONObject("jobCounts") ?: JSONObject()
            Text("任务快照：排队${counts.optInt("queued")} · 运行${counts.optInt("running")} · 结果未确认${counts.optInt("unknown")}")
            Text("电脑开机不等于执行器在线；在线也不代表任务已生成产物。")
        }
        HorizontalDivider();Text("QQ当前读取状态",style=MaterialTheme.typography.titleMedium)
        val protocol=vm.trustedMessagingProtocol()
        if(protocol==null)Text("尚无当前服务器的QQ状态，请先在QQ接入页刷新。") else {
            Text("QQ协议版本：${protocol.optInt("messagingVersion")} · 事件诊断版本：${protocol.optInt("qqEventDiagnosticsVersion")} · QQ Hermes：${protocol.optInt("qqHermesVersion")} · 工具：${protocol.optInt("qqHermesToolsVersion")}")
            Text(companionSnapshotLabel(vm.messagingCheckedAt))
        }
        Text("随机事件未收到时：先在QQ处理记录核对生成错误，再查看发送编号与各段状态。已接受与投递结果不明的消息不自动补发。")
    }
}
