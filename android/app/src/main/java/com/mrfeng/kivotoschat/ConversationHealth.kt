package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

internal fun nextOutreachLabel(next:Long,now:Long):String=if(next<=0)"下次计划时间尚未读取"else{
    val at=java.time.Instant.ofEpochMilli(next).atZone(java.time.ZoneId.of("Asia/Shanghai"))
    "计划检查：${at.format(java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm"))} · "+
        if(next<=now)"已到检查时间，仍需满足时段、额度和会话条件"else"还有${taskDuration(next-now)}"
}
@Composable internal fun ConversationHealthScreen(vm:ChatViewModel,owner:String,close:()->Unit,navigate:(String)->Unit){
    val c=vm.conversations.firstOrNull{it.id==owner} ?: return
    var mode by androidx.compose.runtime.saveable.rememberSaveable(owner) { mutableStateOf(c.mode) }
    var query by androidx.compose.runtime.saveable.rememberSaveable(owner) {
        mutableStateOf(c.messages.lastOrNull { it.mine && it.mode == c.mode }?.text.orEmpty().take(2000))
    }
    var all by androidx.compose.runtime.saveable.rememberSaveable(owner) { mutableStateOf(false) }
    val elapsed by produceState(android.os.SystemClock.elapsedRealtime()) {
        while (true) { delay(1000); value = android.os.SystemClock.elapsedRealtime() }
    }
    val plan = remember(c, mode, query) { roleMemoryRecallPlan(c.copy(mode = mode), query) }
    val actual=vm.lastMemoryIds[owner]
    TaskPage("记忆与主动联系状态",close){
        ToolSection(c.name) {
            Text("在线 · " + vm.onlineOutreachStatus(owner, elapsed), style = MaterialTheme.typography.bodyMedium)
            ToolExplanation("离线调度") { Text(vm.outreachStatus(owner), style = MaterialTheme.typography.bodySmall) }
            Row {
                TextButton(onClick = { navigate("outreach") }) { Text("联系设置") }
                TextButton(onClick = { navigate("runtime") }) { Text("设备与链路") }
            }
        }
        Text("记忆保存与召回",style=MaterialTheme.typography.titleMedium)
        Text("已保存${c.memories.size}条 · 启用${c.memories.count{it.enabled}}条 · 待审核${c.pendingMemories.size}条\n"+memoryLearningHealth(c))
        Text(if(actual==null)"本次应用启动后尚无这位角色的召回记录。"else"最近一次手机聊天／主动联系准备选用${actual.size}条记忆；不代表接口已经接收或模型一定采用。下方查询是本机预览，不调用模型、不改变保存状态。")
        actual?.mapNotNull{id->c.memories.firstOrNull{it.id==id}}?.forEach{Text("本轮选用：${it.topic} · ${memoryOriginLabel(it.origin)}",style=MaterialTheme.typography.bodySmall)}
        OutlinedTextField(query,{query=it.take(2000)},Modifier.fillMaxWidth(),label={Text("试查一句话会召回什么")},minLines=2)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("dialogue", "story").forEach { target ->
                FilterChip(mode == target, { mode = target }, label = { Text(modeLabel(target)) })
            }
        }
        val selectedCount = plan.count { it.selected }
        Text("预计带入 $selectedCount 条", style = MaterialTheme.typography.titleSmall)
        if (plan.any { !it.selected }) TextButton(onClick = { all = !all }) {
            Text(if (all) "只看预计带入" else "查看未带入原因")
        }
        plan.filter { it.selected || all }.forEach{d->OutlinedCard(Modifier.fillMaxWidth()){Column(Modifier.padding(10.dp)){
            Text((if(d.selected)"会带入 · "else"未带入 · ")+d.memory.topic,style=MaterialTheme.typography.titleSmall)
            Text(d.reason+" · "+memoryOriginLabel(d.memory.origin),style=MaterialTheme.typography.bodySmall)
            var expanded by remember(d.memory.id){mutableStateOf(false)}
            TextButton(onClick={expanded=!expanded}){Text(if(expanded)"收起内容"else"查看内容")}
            if(expanded)Text(d.memory.text)
        }}}
        TextButton(onClick={navigate("memory")}){Text("管理、纠正或忘记记忆")}
    }
}
