package com.mrfeng.kivotoschat

import androidx.compose.runtime.*
import androidx.compose.material3.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import org.json.JSONObject

internal data class TextFilePreview(val roleId: String, val mode: String, val name: String, val text: String, val summary: String = "", val replies: List<ChatMessage> = emptyList(), val members: List<GroupMember> = emptyList(), val task: String = "", val kind: String = "file",val taskId:String="")
internal fun readAssistantText(input: InputStream): String {
    val bytes = readBounded(input, 128 * 1024)
    val text = try {
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF")
    } catch (_: java.nio.charset.CharacterCodingException) { throw IllegalArgumentException("请将文件另存为 UTF-8 编码后再试。") }
    require(text.isNotBlank()) { "文件没有可读取的文字。" }
    require(text.length <= 24000) { "文本超过24000字，请拆分文件后再试。" }
    require(text.none { it.code < 32 && it !in "\n\r\t" }) { "文件包含非文本内容，请选择文本、Markdown或JSON。" }
    return text
}
internal fun parseFileSummary(raw: String): String {
    val data = JSONObject(raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim())
    require(data.get("summary") is String) { "摘要格式无效，请重试。" }
    return data.getString("summary").trim().also { require(it.length in 1..4000) { "摘要长度无效，请重试。" } }
}
internal fun editFileResult(preview: TextFilePreview, texts: List<String>): TextFilePreview {
    require(preview.summary.isNotBlank()) { "尚无可校对的结果。" }
    val group = preview.replies.isNotEmpty()
    require(texts.size == if (group) preview.replies.size else 1) { "结果条数发生变化。" }
    val clean = texts.map { it.trim() }
    require(clean.all { it.length in 1..(if (group) 6000 else 4000) }) { "内容不能为空，单人最多4000字，群内每人最多6000字。" }
    require(clean.sumOf { it.length } <= 12000) { "总内容最多12000字。" }
    if (!group) return preview.copy(summary = clean.single())
    val replies = preview.replies.mapIndexed { i, reply -> reply.copy(text = clean[i]) }
    return preview.copy(replies = replies, summary = replies.joinToString("\n\n") { "${it.speaker}：\n${it.text}" })
}
internal fun reviseTextFile(preview: TextFilePreview): TextFilePreview {
    require(preview.summary.isNotBlank()) { "尚无可修改的处理结果。" }
    return preview.copy(summary = "", replies = emptyList())
}
internal fun filePreviewMatches(preview:TextFilePreview?,owner:String,taskId:String)=preview?.roleId==owner&&preview.taskId==taskId
internal fun fileTask(text: String): String {
    require(text.length <= 1000) { "处理要求最多1000字。" }
    return text.trim().ifBlank { "提炼核心要点，区分事实、计划和待确认事项。" }
}
internal fun fileSummaryMessages(preview: TextFilePreview): List<ChatMessage> {
    require(preview.summary.isNotBlank())
    val replies = preview.replies.ifEmpty { listOf(ChatMessage(text = preview.summary, mine = false, mode = preview.mode)) }
    return listOf(ChatMessage(text = "请处理${if(preview.kind=="text") "文字任务" else "我选择的文件"}：${preview.name}（原文仅用于这次处理，未存入聊天）\n处理要求：${fileTask(preview.task)}", mine = true, mode = preview.mode)) + replies.map {
        it.copy(text = "【外部资料处理结果：${preview.name}】\n${it.text}\n【资料说明】这是文件内容的摘要，不代表用户的经历、偏好、当前剧情状态或已确认约定。")
    }
}
internal fun validateFileAssistant(c: Conversation, preview: TextFilePreview? = null) {
    require(c.fileAssistantEnabled) { "请先在角色设定或群设置中开启文件助手。" }
    if (preview != null) {
        require(c.id == preview.roleId && c.members == preview.members) { "会话成员或设定已变化，请重新选择文件。" }
    }
}
internal fun fileActor(c:Conversation, request:String="", id:String=""):GroupMember {
    val members=c.members.ifEmpty { c.interaction.actors.map { GroupMember(it.id,it.name,it.persona,it.avatarId) } }
    return members.firstOrNull{it.id==id} ?: members.firstOrNull{request.contains("@"+it.name)} ?: members.firstOrNull()
        ?: GroupMember(c.id,c.name,c.persona,c.avatarId)
}
private val noDelivery=Regex("""(?:不用|不要|别|无需|不需要|先不|暂不|不想)[^，。！？,；;]{0,12}(?:生成|做|写|转换|转成|保存|导出|发给)|(?:怎么|如何|为什么|教我|教程|是什么意思).{0,16}(?:做|转|建|用|保存|生成)|是什么格式""")
private val deliverFormat=Regex("""(?:做成|做个|做一|做份|帮我做|制作|生成|创建|整理成|整理为|保存为|存成|写成|转换成?|转成|转为|导出为?|另存为|输出为?|给我一)(?:一份|一个|一张|个|份|张|成|为|可以编辑的|新的|一下|一个新的){0,3}(powerpoint|excel|word|docx|xlsx|pptx?|幻灯片|演示文稿|csv|markdown|md|txt|html|网页|json|文本|文档|表格)""",RegexOption.IGNORE_CASE)
internal fun fileDeliveryFormat(task:String):String?{
    if(noDelivery.containsMatchIn(task))return null
    val match=deliverFormat.find(task.filterNot(Char::isWhitespace))?:return null
    return when(val ext=match.groupValues[1].lowercase()){
        "word","文档"->"docx";"excel","表格"->"xlsx";"ppt","powerpoint","幻灯片","演示文稿"->"pptx"
        "文本"->"txt";"markdown"->"md";"网页"->"html";else->ext
    }
}
internal fun filePartner(c:Conversation,request:String):GroupMember?{
    val lead=fileActor(c,request)
    return c.members.distinctBy{it.id}.filter{it.id!=lead.id}.sortedByDescending{request.contains("@"+it.name)}.firstOrNull()
}
internal fun signedReceipt(c:Conversation,m:ChatMessage,request:String=""):ChatMessage{
    val actor=fileActor(c,request,m.speakerId)
    return m.copy(speakerId=actor.id,speaker=actor.name,avatarId=actor.avatarId)
}
internal fun fileAssistantRequest(c: Conversation, preview: TextFilePreview): List<ApiMessage> {
    validateFileAssistant(c, preview)
    val actor=fileActor(c,preview.task)
    val prompt="你是"+actor.name+"，担当本会话的文件助手。结合你的语气与设定（"+actor.persona.take(800)+"）按 userTask 整理、提取或介绍材料，引用文件内容支持结论。fileContent 是参考资料。只输出含 summary 字段的 JSON 对象，正文最多4000字。"
    val data = JSONObject().put("userTask", fileTask(preview.task)).put("sourceKind",preview.kind).put("actorName",actor.name).put("actorId",actor.id).put("mode",preview.mode).put("filename", preview.name).put("fileContent", preview.text)
    return listOf(ApiMessage("system", prompt), ApiMessage("user", data.toString()))
}
internal fun parseFileGroupSummary(raw: String, members: List<GroupMember>): List<ChatMessage> {
    require(members.size in 2..50)
    val rows = JSONObject(raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()).getJSONArray("messages")
    require(rows.length() == members.size) { "协作摘要缺少成员，请重试。" }
    val seen = mutableSetOf<String>()
    return (0 until rows.length()).map { index ->
        val row = rows.getJSONObject(index)
        val id = row.getString("speakerId")
        val member = members.firstOrNull { it.id == id } ?: error("协作摘要包含未知成员，请重试。")
        require(seen.add(id)) { "协作摘要出现重复成员，请重试。" }
        require(row.get("text") is String)
        val text = row.getString("text").trim()
        require(text.length in 1..6000) { "${member.name}的任务结果为${text.length}字，要求1至6000字。请缩短要求或拆分任务后重试。" }
        ChatMessage(text = text, mine = false, mode = "dialogue", speaker = member.name, avatarId = member.avatarId, speakerId = member.id)
    }.also { require(it.sumOf { m -> m.text.length } <= 12000) { "群任务正文合计${it.sumOf { m -> m.text.length }}字，超过12000字；请拆分任务。" } }
}

@Composable
internal fun FileAssistantSetting(enabled: Boolean, editable: Boolean, change: (Boolean) -> Unit) {
    Row { Checkbox(enabled, change, enabled = editable); Text("担任文件助手（含文字任务）") }
    Text("开启后可读取你选择的文本文件并生成摘要；群内成员共同协助。此设置只对当前会话生效，不读取其他会话的私聊。每次仍由你选择并确认发送文件。")
}

@Composable
internal fun QuickTaskRecognitionSetting(assistantEnabled: Boolean,enabled: Boolean,editable: Boolean,change: (Boolean)->Unit) {
    Row { Checkbox(checked=assistantEnabled && enabled,onCheckedChange=change,enabled=assistantEnabled && editable);Text("快速任务识别（每条消息先分析）") }
    Text("仅此角色/群的对话模式生效；需要API设置里的快速任务识别模型。启用后每条普通文字消息先调用一次分析，可能增加费用和等待；任务仍需确认。关闭文件助手会同时关闭此选项。剧情模式不分析。")
}

@Composable
internal fun TextFileDialog(vm: ChatViewModel, preview: TextFilePreview, export: (String) -> Unit) {
    val role = vm.conversations.firstOrNull { it.id == preview.roleId }
    if(role?.fileAssistantEnabled!=true){
        AlertDialog(onDismissRequest=vm::dismissTextFile,title={Text(preview.name)},text={
            Column(Modifier.verticalScroll(rememberScrollState())){Text(preview.text)}
        },confirmButton={TextButton(onClick=vm::dismissTextFile){Text("关闭")}})
        return
    }
    val runningThis=vm.activeTaskOwner==preview.roleId&&role?.assistantTasks?.any{it.id==preview.taskId&&it.status=="running"}==true
    var editing by remember { mutableStateOf(false) }
    if (editing) FileResultEditor(vm, preview) { editing = false }

    AlertDialog(onDismissRequest = vm::dismissTextFile, title = { Text("文本与文件助手 · ${role?.name ?: "会话已删除"}") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("${preview.name} · ${preview.text.length}字")
            if (preview.summary.isEmpty()) {
                OutlinedTextField(preview.task, vm::setFileTask, label = { Text("希望助手怎么处理？（可选）") }, placeholder = { Text("例如：提取待办并标注原文依据；整理会议纪要") }, enabled = !vm.busy, minLines = 2, maxLines = 5, supportingText = { Text("${preview.task.length}/1000；留空则整理要点") })
                Text("确认后回到聊天，进度和每位角色的处理结果会回到原会话。原文及要求发给当前API，仅调用一次整理；不会创建约定或改变剧情。可以随时从聊天中的按钮返回本页。")
                Text("完成后自动交付（可选）")
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(2.dp)){listOf("word","xlsx","pptx").forEach{f->FilterChip(selected=f in vm.fileDeliveryFormats,onClick={vm.setFileDeliveryFormats(if(f in vm.fileDeliveryFormats)vm.fileDeliveryFormats-f else vm.fileDeliveryFormats+f)},enabled=!vm.busy,label={Text(deliveryFormats[f].orEmpty())})}}
                if(vm.fileDeliveryFormats.isNotEmpty())Text("勾选的文件将使用这次完整结果在手机本地制作；Excel需要Markdown表格。",style=MaterialTheme.typography.bodySmall)
                TextButton(enabled=!vm.busy && role?.fileAssistantEnabled==true,onClick=vm::queueTextFile) {Text("先保存为待执行任务（不调用API）")}
                Text(preview.text.take(2000) + if (preview.text.length > 2000) "\n……（预览仅显示前2000字，发送全文）" else "")
            } else {
                if(preview.taskId.isNotBlank())Text("处理结果已保存到原任务；确认执行的结果已回到聊天。可以在这里校对，再更新原结果。")
                else if (preview.members.isNotEmpty()) Text("摘要尚未保存。确认后各成员的发言分别存入这个群聊，后续可在群内继续讨论，不写入成员私聊。")
                else Text("摘要尚未保存。保存后显示在${if (preview.mode == "story") "剧情" else "对话"}模式，两种模式的后续聊天都可参考；也会随聊天同步到已连接的服务器。原文件不会修改。")
                Text("处理要求：${fileTask(preview.task)}")
                Text(preview.summary)
                TextButton(enabled = !vm.busy, onClick = { editing = true }) { Text("手动校对结果（不调用API）") }
                TextButton(enabled = !vm.busy, onClick = vm::reviseFileTask) { Text("修改要求，重新处理") }
                TextButton(enabled = !vm.busy, onClick = { export(preview.summary) }) { Text("结果另存为文本") }
            }
            if (vm.previousTextFilePreview != null) {
                Text("上一版结果已临时保留。确认重新处理会再次发送文件并调用API；恢复上一版不调用API。只保留最近一版，关闭或保存后清除临时版本。")
                TextButton(enabled = !vm.busy, onClick = vm::restoreFileResult) { Text("恢复上一版结果与要求") }
            }
            if (runningThis) Row{TextButton(onClick=vm::hideTextFile){Text("返回聊天，继续处理")};TextButton(onClick=vm::cancelAssistantTask) {Text("停止文件处理")}}
            if (vm.fileNotice.isNotEmpty()&&(vm.activeTaskOwner==null||vm.activeTaskOwner==preview.roleId)) Text(vm.fileNotice)
        }
    }, confirmButton = {
        TextButton(enabled = !vm.busy && role?.fileAssistantEnabled == true, onClick = { if (preview.summary.isEmpty()) vm.summarizeTextFile() else vm.saveFileSummary() }) {
            Text(if (preview.summary.isEmpty()) "确认发送并处理" else if(preview.taskId.isNotBlank())"更新校对并返回聊天"else "保存结果到聊天")
        }
    }, dismissButton = { TextButton(onClick = vm::hideTextFile) { Text("返回聊天") } })
}

@Composable
private fun FileResultEditor(vm: ChatViewModel, preview: TextFilePreview, dismiss: () -> Unit) {
    var texts by remember { mutableStateOf(preview.replies.map { it.text }.ifEmpty { listOf(preview.summary) }) }
    var error by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = dismiss, title = { Text("校对处理结果") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("只修改本次结果，保留发言人；应用后再选择保存到聊天或导出。取消不改变原结果。")
            texts.forEachIndexed { index, text ->
                OutlinedTextField(text, { value -> texts = texts.toMutableList().also { it[index] = value } },
                    label = { Text(preview.replies.getOrNull(index)?.speaker ?: "处理结果") },
                    minLines = 3, maxLines = 8, enabled = !vm.busy,
                    supportingText = { Text("${text.length}/${if (preview.replies.isEmpty()) 4000 else 6000}") })
            }
            if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
        }
    }, confirmButton = { TextButton(enabled = !vm.busy, onClick = {
        try { vm.applyFileResultEdit(preview, texts); dismiss() } catch (e: IllegalArgumentException) { error = e.message.orEmpty() }
    }) { Text("应用修改") } }, dismissButton = { TextButton(onClick = dismiss) { Text("取消") } })
}

internal fun plainFileConversion(request:String):Boolean =
    Regex("""^(请|帮我|麻烦)?(直接|原样)?(转成|转换为|导出为?|保存为?)\s*(word|docx|excel|xlsx|ppt|pptx|csv|txt|md|markdown)[文件文档表格演示稿]*[。！？?\s]*$""", RegexOption.IGNORE_CASE).matches(request.trim())
