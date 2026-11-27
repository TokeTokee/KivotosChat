package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun WorldlineQuickPicker(vm: ChatViewModel, dismiss: () -> Unit, manage: () -> Unit,
    select: (Worldline) -> Unit) {
    AlertDialog(onDismissRequest = dismiss, title = { Text("切换世界线") }, text = {
        Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
            worldlines(vm.conversations).forEach { line ->
                val active = line.id == vm.activeWorldline
                val mode = if (line.strictEnabled) "严格模式" else "自由模式"
                AppRow(line.name, if (active) "$mode · 当前" else mode, selected = active) { select(line) }
            }
        }
    }, confirmButton = { TextButton(onClick = manage) { Text("管理世界线") } },
        dismissButton = { TextButton(onClick = dismiss) { Text("关闭") } })
}

@Composable
internal fun WorldlinePage(vm: ChatViewModel, close: () -> Unit, initialPoint: StoryBranchPoint? = null,
    openTimeline: Boolean = false, switched: () -> Unit) {
    val rows = vm.conversations
    val lines = worldlines(rows)
    val byLine = rows.groupBy { it.worldline.id }
    val initialOwner = rows.firstOrNull { it.id == initialPoint?.owner }
    var sourceId by rememberSaveable { mutableStateOf(initialOwner?.worldline?.id ?: vm.activeWorldline) }
    var editing by rememberSaveable { mutableStateOf(if (initialPoint == null) "" else "create") }
    var pointOwner by rememberSaveable { mutableStateOf(initialPoint?.owner) }
    var pointMessage by rememberSaveable { mutableStateOf(initialPoint?.message) }
    var timeline by rememberSaveable { mutableStateOf(openTimeline) }
    val point = pointOwner?.let { owner -> pointMessage?.let { StoryBranchPoint(owner, it) } }
    var name by rememberSaveable { mutableStateOf("") }
    var context by rememberSaveable { mutableStateOf(true) }
    var memory by rememberSaveable { mutableStateOf(true) }
    var books by rememberSaveable { mutableStateOf(true) }
    var relations by rememberSaveable { mutableStateOf(true) }
    var notice by rememberSaveable { mutableStateOf("") }
    var deleting by rememberSaveable { mutableStateOf(false) }
    var strict by rememberSaveable { mutableStateOf(false) }
    val active = lines.firstOrNull { it.id == vm.activeWorldline } ?: lines.first()
    val source = lines.firstOrNull { it.id == sourceId } ?: lines.first()
    if (timeline) {
        WorldlineTimelinePage(vm, active, { if (openTimeline) close() else timeline = false }) { node ->
            pointOwner = node.owner
            pointMessage = node.message
            sourceId = active.id
            strict = false
            name = ""
            editing = "create"
            timeline = false
        }
        return
    }
    TaskPage("世界线", { if (!vm.busy) close() }) {
        if (editing.isEmpty()) {
            AppGroup("切换世界线") {
                lines.forEach { line ->
                    val count = byLine[line.id].orEmpty().size
                    val detail = if (line.id == BASE_WORLDLINE) "本世界线 · ${count} 个会话"
                    else "${count} 个会话 · ${if (line.strictEnabled) "严格" else "自由"}" + (lines.firstOrNull { it.id == line.parent }?.let { " · 分支自「${it.name}」" } ?: "")
                    AppRow(line.name, detail, enabled = !vm.busy, selected = line.id == vm.activeWorldline) {
                        vm.selectWorldline(line.id); switched()
                    }
                }
            }
            AppGroup("当前世界线 · ${active.name}") {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    WorldlineOption("严格世界线", active.strictEnabled, active.id != BASE_WORLDLINE && !vm.busy) {
                        vm.setWorldlineStrict(active.id, it) { notice = it ?: "" }
                    }
                    if (active.id == BASE_WORLDLINE) {
                        Text("本世界线固定使用自由模式。", style = MaterialTheme.typography.bodySmall)
                    } else {
                        Text("严格模式共享本线当前地点。未经确认的跨地点行动会要求补转场，冲突的剧情草稿不会发出；手机消息照常。", style = MaterialTheme.typography.bodySmall)
                    }
                    if (active.strictEnabled && vm.currentWorldlinePosition(active.id) == null)
                        Text("尚未确定地点。可在剧情中写明已到达的位置，或手动设置剧情地点。", style = MaterialTheme.typography.bodySmall)
                    if (active.strictEnabled) vm.currentWorldlinePosition(active.id)?.let { state ->
                        val location = listOf(state.position.location, state.position.time).filter(String::isNotBlank)
                        Text("当前地点 · " + location.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                        Text("来源 · ${state.conversation}", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            AppRow("剧情时间线与人物位置", "查看已确认事件、审核剧情变化或从节点分支") { timeline = true }
            Button(onClick = { sourceId = active.id; pointOwner = null; pointMessage = null
                editing = "create"; name = ""; notice = ""; strict = false }, enabled = !vm.busy &&
                rows.any { !it.temporary }) { Text("新建世界线") }
            if (source.id != BASE_WORLDLINE) TextButton(onClick = {
                editing = "rename"; name = source.name; notice = ""
            }, enabled = !vm.busy) { Text("重命名「${source.name}」") }
            if (source.id != BASE_WORLDLINE) TextButton(enabled = !vm.busy, onClick = { deleting = true }) {
                Text("删除「${source.name}」", color = MaterialTheme.colorScheme.error)
            }
        } else {
            if(editing!="rename")Text("插件变量与候选回复保留在原世界线。")
            Text(if (editing == "rename") "重命名世界线" else "从现有世界线创建分支", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(name, { name = it.take(40) }, Modifier.fillMaxWidth(), enabled = !vm.busy,
                label = { Text("世界线名称") }, singleLine = true)
            if (editing == "create") {
                val message = point?.let { node -> rows.firstOrNull { it.id == node.owner }?.messages?.firstOrNull { it.id == node.message } }
                if (message != null) {
                    Text("分支节点 · " + message.text.replace('\n', ' ').take(100).ifBlank { "已确认场景" })
                    Text("按节点截取上下文，并使用当时可查到的记忆、关系和世界书版本。旧数据可能缺少修改前的版本。", style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { pointOwner = null; pointMessage = null }) { Text("改从当前状态创建") }
                }
                if (point == null) AppGroup("选择来源") {
                    lines.filter { line -> byLine[line.id].orEmpty().any { !it.temporary } }.forEach { line ->
                        AppRow(line.name, selected = line.id == source.id, enabled = !vm.busy) { sourceId = line.id }
                    }
                }
                Text("继承内容", style = MaterialTheme.typography.titleSmall)
                WorldlineOption("聊天上下文与当前场景", context, !vm.busy) { context = it }
                WorldlineOption("角色长期记忆", memory, !vm.busy) { memory = it }
                WorldlineOption("世界书条目", books, !vm.busy) { books = it }
                WorldlineOption("关系环与引用设置", relations, !vm.busy) { relations = it }
                WorldlineOption("开启严格世界线", strict, !vm.busy) { strict = it }
                Text("角色与群成员设定会复制。分支中的角色、聊天和关系分别保存。", style = MaterialTheme.typography.bodySmall)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(enabled = !vm.busy && name.isNotBlank(), onClick = {
                    if (editing == "create") vm.createWorldline(source, name, WorldlineInheritance(context, memory, books, relations, strict), point) {
                        if (it == null) switched() else notice = it
                    }
                    else vm.renameWorldline(source.id, name) {
                        if (it == null) { editing = ""; notice = "已重命名。" } else notice = it
                    }
                }) { Text(if (editing == "create") "创建并进入" else "保存名称") }
                TextButton(enabled = !vm.busy, onClick = { editing = ""; notice = "" }) { Text("取消") }
            }
            if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        if (notice.isNotBlank()) Text(notice, style = MaterialTheme.typography.bodySmall)
    }
    if (deleting && source.id != BASE_WORLDLINE) AlertDialog(
        onDismissRequest = { if (!vm.busy) deleting = false },
        title = { Text("删除「${source.name}」？") },
        text = { Text("此分支的 ${byLine[source.id].orEmpty().size} 个会话及本机记录会删除，无法撤销。由它另建的分支会保留。") },
        confirmButton = { TextButton(enabled = !vm.busy, onClick = {
            vm.deleteConversations(byLine[source.id].orEmpty().map { it.id }.toSet()) {
                deleting = false
                vm.selectWorldline(BASE_WORLDLINE)
                switched()
            }
        }) { Text("删除") } },
        dismissButton = { TextButton(enabled = !vm.busy, onClick = { deleting = false }) { Text("取消") } }
    )
}

@Composable
private fun WorldlineOption(label: String, checked: Boolean, enabled: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, onCheckedChange = change, enabled = enabled)
        Text(label, Modifier.weight(1f))
    }
}
