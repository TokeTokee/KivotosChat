package com.mrfeng.kivotoschat

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MemoryScreen(vm: ChatViewModel, conversation: Conversation, onBack: () -> Unit) {
    val snackbar = remember { SnackbarHostState() }
    var editId by rememberSaveable { mutableStateOf<String?>(null) }
    var candidateId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteId by rememberSaveable { mutableStateOf<String?>(null) }
    var sourceId by rememberSaveable { mutableStateOf<String?>(null) }
    var page by rememberSaveable(conversation.id) { mutableStateOf("已保存") }
    var search by rememberSaveable(conversation.id) { mutableStateOf("") }
    var recallQuery by rememberSaveable(conversation.id) { mutableStateOf("") }
    var manage by rememberSaveable { mutableStateOf(false) }
    val candidates=conversation.pendingMemories
    var learning by remember {mutableStateOf(false)}
    val back: () -> Unit = {
        when {
            sourceId != null -> sourceId = null
            deleteId != null -> deleteId = null
            editId != null -> { editId = null; candidateId = null }
            learning -> learning = false
            manage -> manage = false
            page != "已保存" -> page = "已保存"
            search.isNotEmpty() -> search = ""
            else -> onBack()
        }
    }
    ToolPageBackHandler(enabled = true, onBack = back)
    BackHandler(onBack = back)
    if(learning)MemoryLearningDialog(vm,conversation.id){learning=false}
    val included = vm.lastMemoryIds[conversation.id].orEmpty()
    val extracting = vm.extractingMemoryId == conversation.id
    LaunchedEffect(vm.error) {
        vm.error?.let { message -> snackbar.showSnackbar(message); if (vm.error == message) vm.error = null }
    }
    Scaffold(topBar = {
        TopAppBar(title = { Text("${conversation.name}的记忆", maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) }, navigationIcon = {
            AppIconButton(UiGlyph.Back,"返回",onClick=back)
        }, actions = {
            TextButton(enabled = !vm.busy, onClick = { editId = UUID.randomUUID().toString(); candidateId = null }) { Text("新增") }
        })
    }, snackbarHost = { SnackbarHost(snackbar) }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                ToolSection("长期记忆", "已保存 ${conversation.memories.size} 条 · 已启用 ${conversation.memories.count { it.enabled }} 条") {
                    TextButton(onClick={manage=!manage}){Text(if(manage)"收起设置与整理" else "设置与整理")}
                }
            }
            item {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    listOf("已保存","待审核","召回检查").forEach { tab ->
                        FilterChip(page==tab,{page=tab},label={Text(tab+if(tab=="待审核")" ${candidates.size}" else "")})
                    }
                }
                if(page!="召回检查")OutlinedTextField(search,{search=it},Modifier.fillMaxWidth(),singleLine=true,label={Text("搜索主题、正文或关键词")})
            }
            if(manage)item {
                ToolSection("设置与整理") {
                    OutlinedButton(onClick={learning=true}){Text("自动记忆设置")}
                    ToolExplanation("记忆状态与提取说明") {
                        Text(memoryLearningHealth(conversation), style=MaterialTheme.typography.bodyMedium)
                        Text(if(vm.usesHermes(conversation.id))"历史候选提取使用Hermes；原文引文核对和确认规则保持不变，未确认不会加入记忆。" else "历史候选提取使用当前API。")
                    }
                    ExpandableManagement("整理已有聊天","明确内容自动保存，冲突审核；保留原文来源，可关闭或删除。") {
                        Text("来源策略：${roleMemoryScopeLabel(conversation.rolePreferences.memoryScope)}；每次最多召回8条、约2400字符。")
                        OutlinedButton(enabled=!vm.busy,onClick={vm.repairOldMemory(conversation.id)}){Text("本地补整理旧聊天")}
                        Text("本地检查最近最多2000条消息，不调用模型。模型提取则发送最近最多40条用户消息、约16000字符，可能产生费用。",style=MaterialTheme.typography.bodySmall)
                        OutlinedButton(enabled=!vm.busy&&candidates.size<12,onClick={vm.extractMemories(conversation.id)}){Text("用模型提取候选")}
                        if(extracting){LinearProgressIndicator(Modifier.fillMaxWidth());TextButton(onClick=vm::stopReply){Text("停止提取")}}
                        if(conversation.memoryLearning.notice.isNotBlank())Text(conversation.memoryLearning.notice)
                        if(vm.candidateConversationId==conversation.id&&vm.memoryNotice.isNotBlank())Text(vm.memoryNotice)
                    }
                }
            }
            if(page=="召回检查") {
                item {
                    Text("输入一句话，查看当前本地规则会选用哪些记忆；不会调用模型或发送消息。")
                    OutlinedTextField(recallQuery,{recallQuery=it},Modifier.fillMaxWidth(),label={Text("例如：今天晚饭吃什么")})
                    Text("最近一次真实聊天请求选用 ${included.size} 条；下方是当前规则的预览。",style=MaterialTheme.typography.bodySmall)
                }
                items(roleMemoryRecallPlan(conversation,recallQuery),key={"recall-"+it.memory.id}){decision->
                    OutlinedCard(Modifier.fillMaxWidth()){Column(Modifier.padding(14.dp)){
                        Text((if(decision.selected)"选用 · " else "未选 · ")+decision.memory.topic,fontWeight=FontWeight.Bold)
                        Text(decision.reason,color=MaterialTheme.colorScheme.primary)
                        Text(decision.memory.text,style=MaterialTheme.typography.bodySmall)
                    }}
                }
            }
            if(page=="待审核"&&candidates.isEmpty())item{Text("暂无待审核候选。明确内容自动保存后，可在“已保存”查看。")}

            if (page=="待审核"&&candidates.isNotEmpty()) item { Text("待确认 · ${candidates.size}", fontWeight = FontWeight.Bold) }
            items(if(page=="待审核") candidates.filter{search.isBlank()||(it.memory.topic+it.memory.text).contains(search,true)} else emptyList(), key = { "candidate-${it.memory.id}" }) { candidate ->
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(candidate.memory.topic, fontWeight = FontWeight.Bold)
                        Text(candidate.memory.text)
                        Text(memoryOriginLabel(candidate.memory.origin), style = MaterialTheme.typography.labelMedium)
                        candidate.evidence.forEach { Text("原文：“${it.quote}”", style = MaterialTheme.typography.bodySmall) }
                        val evidenceValid=candidateEvidenceCurrent(conversation,candidate)
                        if(!evidenceValid)Text("原消息依据已变化，请核对后手动新增；此候选不能直接确认。",color=MaterialTheme.colorScheme.error)
                        val conflict = memoryConflict(conversation,candidate.memory)
                        if (conflict != null) Text("与已保存条目存在重合或冲突，保存时请核对并明确选择替换。", color = MaterialTheme.colorScheme.error)
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                            TextButton(enabled = !vm.busy && evidenceValid, onClick = { editId = candidate.memory.id; candidateId = candidate.memory.id }) { Text("审核并保存") }
                            TextButton(enabled = !vm.busy, onClick = { vm.dismissCandidate(conversation.id,candidate.memory.id) }) { Text("忽略") }
                        }
                    }
                }
            }

            if (page=="已保存"&&conversation.memories.isEmpty()) item { Text("还没有长期记忆。可以手动新增，例如“称呼：叫我老师”。") }
            items((if(page=="已保存") conversation.memories.filter{search.isBlank()||(it.topic+it.text+it.keywords.joinToString()).contains(search,true)} else emptyList()).sortedWith(compareByDescending<MemoryEntry> { it.pinned }.thenByDescending { it.updatedAt }), key = { it.id }) { memory ->
                OutlinedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text((if (memory.pinned) "★ " else "") + memory.topic, fontWeight = FontWeight.Bold)
                        Text(memory.text)
                        Text(memoryOriginLabel(memory.origin), style = MaterialTheme.typography.labelMedium)
                        if(memory.autoKind.isNotBlank())Text(when(memory.autoKind){"role-relation"->"角色约定";"stage-scene"->"演出记忆";"history-quote"->"历史原文";else->"用户原话"},style=MaterialTheme.typography.labelSmall)
                        if(!automaticProofCurrent(conversation,memory))Text("原文依据或对应角色已变化，本条暂不参与自动召回；可核对后手动编辑。",color=MaterialTheme.colorScheme.error)
                        if (memory.keywords.isNotEmpty()) Text("关键词：${memory.keywords.joinToString("、")}", style = MaterialTheme.typography.bodySmall)
                        if (memory.id in included) Text("最近一次请求已选用", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(if (memory.enabled) "已启用" else "已暂停", Modifier.weight(1f))
                            Switch(checked = memory.enabled, enabled = !vm.busy, onCheckedChange = { vm.saveMemory(conversation.id, memory.copy(enabled = it)) })
                        }
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                            TextButton(enabled = !vm.busy, onClick = { editId = memory.id; candidateId = null }) { Text("编辑") }
                            TextButton(enabled = !vm.busy, onClick = { vm.saveMemory(conversation.id, memory.copy(pinned = !memory.pinned)) }) { Text(if (memory.pinned) "取消置顶" else "置顶") }
                            if (memory.sourceIds.isNotEmpty()) TextButton(onClick = { sourceId = memory.id }) { Text("来源") }
                            TextButton(enabled = !vm.busy, onClick = { deleteId = memory.id }) { Text("删除") }
                        }
                    }
                }
            }
        }
    }
    editId?.let { id ->
        val candidate = candidates.find { it.memory.id == candidateId }
        val saved = conversation.memories.find { it.id == id }
        val initial = saved ?: candidate?.memory ?: MemoryEntry(id = id, topic = "", text = "", origin = "manual")
        key(id) {
            MemoryEditor(initial, saved != null, conversation.memories, vm.busy, onDismiss = { editId = null; candidateId = null }) { memory ->
                vm.saveMemory(conversation.id, memory, candidateId) { editId = null; candidateId = null }
            }
        }
    }
    deleteId?.let { id ->
        AlertDialog(onDismissRequest = { deleteId = null }, title = { Text("删除这条记忆？") },
            text = { Text("这条长期记忆及同来源的旧候选将移除，阻止从原消息自动学回来。聊天原文保留，近期上下文仍可能提到它；新消息或手动新增可重新表达。") },
            confirmButton = { TextButton(enabled = !vm.busy, onClick = { vm.deleteMemory(conversation.id, id); deleteId = null }) { Text("删除") } },
            dismissButton = { TextButton(onClick = { deleteId = null }) { Text("取消") } })
    }
    sourceId?.let { id ->
        val memory = conversation.memories.find { it.id == id }
        val sources = conversation.messages.filter { it.id in memory?.sourceIds.orEmpty() }
        AlertDialog(onDismissRequest = { sourceId = null }, title = { Text("来源消息") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("下方保留关联原消息；自动关系约定同时核对用户提出和对应角色自己答应的原文。")
                sources.forEach { message ->
                    Text(SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(message.time)), style = MaterialTheme.typography.labelSmall)
                    Text(modeLabel(message.mode) + " · " + (if(message.mine)"用户" else message.speaker.ifBlank{"角色"})+" · " + message.text)
                }
                if (sources.isEmpty()) Text("原消息已不可用。")
            }
        }, confirmButton = { TextButton(onClick = { sourceId = null }) { Text("关闭") } })
    }
}

@Composable
private fun MemoryEditor(initial: MemoryEntry, editing: Boolean, existing: List<MemoryEntry>, busy: Boolean,
    onDismiss: () -> Unit, onSave: (MemoryEntry) -> Unit) {
    val original=remember {initial}
    var origin by rememberSaveable { mutableStateOf(initial.origin) }
    var originMenu by remember { mutableStateOf(false) }
    var topic by rememberSaveable { mutableStateOf(initial.topic) }
    var text by rememberSaveable { mutableStateOf(initial.text) }
    var keywords by rememberSaveable { mutableStateOf(initial.keywords.joinToString("，")) }
    var pinned by rememberSaveable { mutableStateOf(initial.pinned) }
    var enabled by rememberSaveable { mutableStateOf(initial.enabled) }
    var replaceId by rememberSaveable { mutableStateOf<String?>(if (editing) initial.id else null) }
    var menu by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val target = existing.find { it.id == replaceId }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(if (editing) "编辑记忆" else "确认记忆") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Box {
                OutlinedButton(enabled = true, onClick = { originMenu = true }) { Text("记忆归属：" + memoryOriginLabel(origin)) }
                DropdownMenu(expanded = originMenu, onDismissRequest = { originMenu = false }) {
                    listOf("dialogue", "story", "mixed", "manual", "unknown").forEach { value ->
                        DropdownMenuItem(text = { Text(memoryOriginLabel(value)) }, onClick = { origin = value; originMenu = false })
                    }
                }
            }
            if(busy)Text("后台操作进行中，可以继续编辑；操作结束后再保存。",style=MaterialTheme.typography.bodySmall)
            ToolExplanation("记忆来源与召回说明") {
                Text("可在本会话的记忆来源设置中选择哪些记录参与召回。", style = MaterialTheme.typography.bodySmall)
            }
            OutlinedTextField(topic, { topic = it }, label = { Text("主题，例如“饮品偏好”") }, enabled = true, singleLine = true,modifier=Modifier.fillMaxWidth())
            OutlinedTextField(text, { text = it }, label = { Text("记忆内容") }, enabled = true, minLines = 3, maxLines = 6,modifier=Modifier.fillMaxWidth())
            OutlinedTextField(keywords, { keywords = it }, label = { Text("关键词，用逗号分隔") }, enabled = true,modifier=Modifier.fillMaxWidth())
            Text("关键词用于匹配话题，例如“饮料、咖啡、口味”。", style = MaterialTheme.typography.bodySmall)
            if (!editing && existing.isNotEmpty()) {
                Box {
                    OutlinedButton(enabled = true, onClick = { menu = true }) { Text(target?.let { "替换：${it.topic}" } ?: "保存为新记忆") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("保存为新记忆") }, onClick = { replaceId = null; menu = false })
                        existing.forEach { memory -> DropdownMenuItem(text = { Text("替换：${memory.topic}") }, onClick = {
                            replaceId = memory.id; pinned = memory.pinned; enabled = memory.enabled; menu = false
                        }) }
                    }
                }
                if (target != null) Text("将替换原内容：${target.text}", style = MaterialTheme.typography.bodySmall)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("置顶优先使用", Modifier.weight(1f)); Switch(pinned, { pinned = it }, enabled = true) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("启用", Modifier.weight(1f)); Switch(enabled, { enabled = it }, enabled = true) }
            if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
        }
    }, confirmButton = {
        TextButton(enabled = !busy, onClick = {
            val memory = original.copy(id = target?.id ?: original.id, topic = topic.trim(), text = text.trim(),
                keywords = keywords.split(',', '，', '、', '\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
                pinned = pinned, enabled = enabled, origin = origin, createdAt = target?.createdAt ?: original.createdAt,
                updatedAt = if(editing)original.updatedAt else target?.updatedAt ?: original.updatedAt)
            try { upsertMemory(existing, memory); onSave(memory) }
            catch (e: IllegalArgumentException) { error = e.message ?: "内容无效。" }
        }) { Text(if (busy) "保存中" else if (!editing && target != null) "确认替换" else "保存") }
    }, dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } })
}
