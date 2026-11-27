package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

internal data class TaskWaitPresentation(val title: String,val timing: String,val query: String,val guidance: String)

internal fun taskWaitReceiptId(c: Conversation,t: AssistantTask): String? =
    if(!t.chatLinked) null else c.messages.lastOrNull {!it.mine && it.id in setOf(t.id+"-progress",t.id+"-result")}?.id

internal fun taskReceiptDisplayBody(t: AssistantTask?,message: ChatMessage,body: String): String =
    if(t?.status=="running" && message.id==t.id+"-result")
        "正在按原编号继续查询与等待；先前回执仍保留，本次不会重新执行电脑操作。"
    else body

internal fun taskDuration(millis: Long): String {
    val seconds=(millis.coerceAtLeast(0)/1000)
    return when {
        seconds>=3600->"${seconds/3600}小时${seconds%3600/60}分"
        seconds>=60->"${seconds/60}分${seconds%60}秒"
        else->"${seconds}秒"
    }
}

// Elapsed time is a local observation, never evidence of actions performed by the computer.
internal fun taskWaitPresentation(t: AssistantTask,now: Long,monitoring: Boolean): TaskWaitPresentation {
    val active=monitoring && t.status=="running"
    val end=if(active) now else t.remoteCheckedAt
    val elapsed=if(t.remoteSubmittedAt>0 && end>=t.remoteSubmittedAt) end-t.remoteSubmittedAt else 0
    val title=when {
        t.status=="completed"->"已收到电脑最终回复"
        t.remoteState=="unknown"->"桥接未确认最终结果"
        t.remoteState=="missing"->"桥接未找到原编号记录"
        monitoring && t.remoteState=="running"->"桥接已接收，等待电脑最终回复"
        t.remoteState=="running"->"手机未在等待；上次桥接仍未返回最终结果"
        t.remoteTaskId.isBlank()->"尚未登记远端任务"
        t.remoteCheckedAt==0L && active->"正在提交，尚未确认桥接接收"
        else->"尚未取得原任务的当前状态"
    }
    val timing=when {
        t.status=="completed"->"结果已取回并保存，等待计时已停止。"
        t.remoteSubmittedAt==0L->"旧任务没有记录首次提交时间。"
        active->"距首次提交已过 ${taskDuration(elapsed)}"
        t.remoteCheckedAt>=t.remoteSubmittedAt->"截至上次查询，提交后经过 ${taskDuration(elapsed)}"
        else->"尚未收到首次查询结果。"
    }
    val query=if(t.remoteCheckedAt>0) {
        val age=if(now>=t.remoteCheckedAt) now-t.remoteCheckedAt else 0
        "状态确认于：${taskDuration(age)}前"+(if(!monitoring) "；当前未自动查询" else "")
    } else "尚未成功查询桥接状态"
    val guidance=when {
        t.status=="completed"->"最终回复是助手报告；具体操作请结合工具记录或电脑画面核对。"
        t.remoteState in setOf("unknown","missing")->"不能据此判断电脑未执行。可按原编号只读查询；复制重做可能重复操作。"
        !monitoring->"可取回结果或继续等待原编号，不会重新提交任务。"
        elapsed>=90_000->"等待较久，尚不能确认具体操作进度。可停止手机等待，稍后按原编号取回；电脑操作不会因此取消。"
        else->"计时与桥接状态不表示助手正在点击、读取或编辑；已有独立工具记录会另行显示。"
    }
    return TaskWaitPresentation(title,timing,query,guidance)
}

// Persist at most once per 15 seconds during unchanged polling, except for new state/evidence.
internal fun observedRemoteTask(t: AssistantTask,v: RemoteTaskView,waiting: Boolean,now: Long): AssistantTask {
    val next=applyRemoteTaskView(t,v,waiting)
    if(t.status=="completed" && v.state!="completed") return next
    val stamp=t.remoteCheckedAt==0L || now<t.remoteCheckedAt || now-t.remoteCheckedAt>=15_000 ||
        t.remoteState!=v.state || next!=t || v.state!="running"
    return next.copy(remoteState=v.state,remoteCheckedAt=if(stamp) now.coerceAtLeast(0) else t.remoteCheckedAt)
}

@Composable
internal fun TaskWaitPanel(t: AssistantTask,monitoring: Boolean,enabled: Boolean=true,
    onRefresh: (() -> Unit)?=null,onWait: (() -> Unit)?=null,onStop: (() -> Unit)?=null,onDetails: (() -> Unit)?=null,onDraft: (() -> Unit)?=null,onFinish: (() -> Unit)?=null) {
    if(t.executor!="openclaw" || t.remoteTaskId.isBlank()) return
    var now by remember(t.id,t.remoteCheckedAt) {mutableLongStateOf(System.currentTimeMillis())}
    LaunchedEffect(t.id,t.status,monitoring,t.remoteCheckedAt) {
        now=System.currentTimeMillis()
        while(monitoring && t.status=="running") {delay(1000);now=System.currentTimeMillis()}
    }
    val view=taskWaitPresentation(t,now,monitoring)
    Column(verticalArrangement=Arrangement.spacedBy(4.dp)) {
        Text(view.title,style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.primary)
        Text(view.timing,style=MaterialTheme.typography.bodySmall)
        Text(view.query,style=MaterialTheme.typography.bodySmall)
        Text(view.guidance,style=MaterialTheme.typography.bodySmall)
        if(t.status=="completed")Text("原任务结果已取回。如果刚才选择的是只读查询，到这里结束属于正常；没有重新操作电脑。需要检查、修改或保存，请点“继续处理这条电脑任务”另选下一步。",style=MaterialTheme.typography.bodySmall)
        if(monitoring && t.status=="running") LinearProgressIndicator(Modifier.fillMaxWidth())
        if(onRefresh!=null && !monitoring) TextButton(enabled=enabled,onClick=onRefresh) {Text("取回结果（只读查询）")}
        if(onWait!=null && !monitoring && t.status!="completed") TextButton(enabled=enabled,onClick=onWait) {Text("继续等待原任务")}
        if(onStop!=null && monitoring && t.status=="running") TextButton(onClick=onStop) {Text("停止手机等待")}
        if(onDraft!=null && !monitoring) TextButton(enabled=enabled,onClick=onDraft) {Text("根据建议修改草稿（先确认）")}
        if(onFinish!=null && !monitoring) TextButton(enabled=enabled,onClick=onFinish) {Text("复查 / 生成报告")}
        if(onDetails!=null) TextButton(onClick=onDetails) {Text("查看任务与工具记录")}
    }
}
