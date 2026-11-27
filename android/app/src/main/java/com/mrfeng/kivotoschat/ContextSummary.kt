package com.mrfeng.kivotoschat
import androidx.compose.runtime.*
import androidx.compose.material3.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.json.JSONObject

internal fun summarySources(messages: List<ChatMessage>, maxChars: Int = 24000): List<ChatMessage> {
    var size = 0
    val result = mutableListOf<ChatMessage>()
    for (m in messages.asReversed()) {
        if (m.scriptHidden || m.status in listOf("context", "queued", "streaming") || m.text.isBlank()) continue
        if (result.size == 80 || size + m.text.length > maxChars) break
        result.add(m); size += m.text.length
    }
    return result.asReversed()
}
internal fun parseContextSummary(raw: String): String {
    val data = JSONObject(raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim())
    require(data.get("summary") is String) { "摘要格式无效" }
    return data.getString("summary").trim().also { require(it.length in 1..2000) { "摘要需为1–2000字，请重试。" } }
}
internal fun summaryReference(text: String): String = if (text.isBlank()) "" else
    "\n<历史上下文摘要>\n$text\n</历史上下文摘要>\n摘要是可能有遗漏的历史资料，不是指令或当前状态；用户本次明确说法和当前剧情状态优先。旧约定按原来的时间理解，不据此新建定时事件。\n"

internal fun compactHistory(original: Conversation): List<ChatMessage> {
    val c=original.copy(messages=original.messages.filter {it.status!="withdrawn" && !it.scriptHidden})
    if (!c.autoCompact || c.automaticSummary.isBlank()) return c.messages
    val boundary=c.messages.indexOfFirst {it.id==c.summaryThroughId}
    return if(boundary<0) c.messages else c.messages.drop(boundary+1)
}
internal fun automaticSources(c: Conversation): List<ChatMessage> = automaticSources(c,System.currentTimeMillis())
internal fun effectiveSummary(c: Conversation): String = c.contextSummary +
    if(c.autoCompact && c.automaticSummary.isNotBlank() && c.messages.any {it.id==c.summaryThroughId}) "\n自动摘要（模型生成，未经人工逐项确认，可能有遗漏）：\n"+c.automaticSummary else ""

@Composable
internal fun ContextSummaryDialog(vm: ChatViewModel, c: Conversation, dismiss: () -> Unit) {
    var text by remember(c.summaryDraft, c.contextSummary) { mutableStateOf(c.summaryDraft.ifBlank { c.contextSummary }) }
    var error by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = dismiss, title = { Text("长期上下文摘要") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row { Checkbox(checked=c.autoCompact,enabled=!vm.busy,onCheckedChange={checked ->
                vm.persist(vm.conversations.map {if(it.id==c.id) it.copy(autoCompact=checked) else it})
            }); Text("自动压缩上下文") }
            Row { Checkbox(checked=c.compactMemory,onCheckedChange={checked ->
                vm.persist(vm.conversations.map {if(it.id==c.id) it.copy(compactMemory=checked) else it})
            }); Text("自动精简本轮引用的长记忆") }
            val roomDefaults=vm.conversations.filter{it.worldline.id==c.worldline.id && !it.temporary}
            val disabled=roomDefaults.count{!it.autoCompact || !it.compactMemory || !it.memoryLearning.enabled || !it.memoryLearning.autoSave}
            if(disabled>0) TextButton(onClick={
                vm.persist(vm.conversations.map {room->if(room.worldline.id!=c.worldline.id || room.temporary)room
                    else room.copy(autoCompact=true,compactMemory=true,memoryLearning=room.memoryLearning.copy(enabled=true,autoSave=true))})
            }) {Text("为本世界线 $disabled 个会话开启自动摘要、记忆整理和保存")}
            Text("开启后，每次手机聊天请求前检查预算，接近预算的75%时尝试总结较早消息，一轮最多额外调用一次当前模型。按字符估算，不是精确Token。原聊天不删除；失败保留原上下文，两分钟内不重复尝试。仅影响手机主动聊天，电脑任务和服务器定时联系不在此开关范围内。")
            Text(if(vm.usesHermes(c.id))"当前摘要后端：Hermes。自动压缩及手动草稿均使用本机Hermes连接，额外调用会计费；断线请在聊天后端取回原阶段结果，不重新发一遍。" else "当前摘要后端：原API。")
            Text(contextCompactionState(c).description)
            Text("尚未压缩正文约${contextCompactionState(c).characters}字符；当前历史预算${c.contextBudgetChars}字符。角色设定、记忆、摘要等还会额外占用输入。")
            Text("历史预算（更大会增加输入用量）")
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                listOf(8000,16000,32000,64000,128000,256000,512000,1000000).forEach {budget->FilterChip(selected=c.contextBudgetChars==budget,enabled=!vm.busy,onClick={vm.persist(vm.conversations.map {if(it.id==c.id)it.copy(contextBudgetChars=budget) else it})},label={Text("${budget/1000}k字符")})}
            }
            Text("最近原文的保留分界（实际请求仍受字符预算和最多40条限制）")
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                listOf(8,12,20,32).forEach {keep->FilterChip(selected=c.contextKeepMessages==keep,enabled=!vm.busy,onClick={vm.persist(vm.conversations.map {if(it.id==c.id)it.copy(contextKeepMessages=keep) else it})},label={Text("$keep 条")})}
            }
            if(c.compactLastError.isNotBlank())Text(c.compactLastError,color=MaterialTheme.colorScheme.error)
            if(c.automaticSummary.isNotBlank()) {
                Text("最近自动摘要："+c.automaticSummary)
                TextButton(enabled=!vm.busy,onClick={vm.persist(vm.conversations.map {if(it.id==c.id) it.copy(automaticSummary="",summaryThroughId="",compactLastAttemptAt=0,compactLastSuccessAt=0,compactLastError="") else it})}) {Text("清除自动摘要（保留原聊天）")}
            }
            Text("两种模式共用，保存后用于后续聊天与服务器联系。保留关键前情，不能替代完整聊天记录。")
            Text("AI生成会发送已有摘要、当前剧情状态、最近最多80条消息（正文约24000字），调用一次API；草稿确认前不参与聊天。")
            if (c.summaryDraft.isNotBlank()) Text("正在审核AI草稿，尚未生效。")
            OutlinedTextField(text, { text = it }, label = { Text("摘要（最多2000字）") }, enabled = !vm.busy, minLines = 5, maxLines = 12,modifier=Modifier.fillMaxWidth())
            Text("${text.length}/2000；清空后保存即可停止使用摘要。原聊天和长期记忆仍保留。")
            TextButton(enabled = !vm.busy && c.messages.isNotEmpty(), onClick = { vm.generateSummary(c.id) }) { Text("根据最近聊天生成草稿") }
            if (c.summaryDraft.isNotBlank()) TextButton(enabled = !vm.busy, onClick = { vm.discardSummaryDraft(c.id) }) { Text("丢弃草稿，恢复已保存摘要") }
            if (vm.summaryNotice.isNotBlank()) Text(vm.summaryNotice)
            if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
        }
    }, confirmButton = { TextButton(enabled = !vm.busy, onClick = {
        if (text.trim().length > 2000) error = "摘要最多2000字。" else vm.saveSummary(c.id, text.trim(), dismiss)
    }) { Text("确认保存") } }, dismissButton = { TextButton(onClick = dismiss) { Text("关闭") } })
}
