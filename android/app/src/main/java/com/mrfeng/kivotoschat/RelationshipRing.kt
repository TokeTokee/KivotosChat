package com.mrfeng.kivotoschat

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal const val RELATIONSHIP_USER = "local-user"

internal fun relationshipRole(c: Conversation) =
    c.members.isEmpty() && !c.temporary && c.interaction.kind != "world"

internal data class RoleRelationship(
    val first: String,
    val second: String,
    val label: String,
    val firstView: String = "",
    val secondView: String = "",
    val source: String = "",
    val chatEnabled: Boolean = false,
    val roomEnabled: Boolean = false
) {
    fun oriented(center: String) =
        if (first == center) this else copy(first = second, second = first, firstView = secondView, secondView = firstView)
}

internal fun updateRelationships(rows: List<RoleRelationship>, edge: RoleRelationship): List<RoleRelationship> {
    require(edge.first.isNotBlank() && edge.second.isNotBlank() && edge.first != edge.second)
    val remaining = rows.filterNot {
        it.first == edge.first && it.second == edge.second || it.first == edge.second && it.second == edge.first
    }
    return if (edge.label.isBlank()) remaining else remaining + edge
}

internal fun relationshipRing(rows: List<RoleRelationship>, center: String, people: Set<String>): List<RoleRelationship> =
    rows.filter { it.first == center || it.second == center }.map { it.oriented(center) }
        .filter { it.second in people }

internal fun relationshipsJson(rows: List<RoleRelationship>) = JSONArray(rows.map {
    JSONObject().put("first", it.first).put("second", it.second).put("label", it.label)
        .put("firstView", it.firstView).put("secondView", it.secondView).put("source", it.source)
        .put("chatEnabled", it.chatEnabled).put("roomEnabled", it.roomEnabled)
})

internal fun readRelationships(raw: String): List<RoleRelationship> {
    val rows = JSONArray(raw)
    return List(rows.length()) {
        val r = rows.getJSONObject(it)
        RoleRelationship(r.getString("first"), r.getString("second"), r.getString("label"),
            r.optString("firstView"), r.optString("secondView"), r.optString("source"),
            r.optBoolean("chatEnabled", false), r.optBoolean("roomEnabled", false))
    }
}

private data class RingPerson(val name: String, val avatar: String = "")

@Composable
internal fun RelationshipRingPage(vm: ChatViewModel, initial: String, close: () -> Unit) {
    val people = vm.rolesInWorldline().filter(::relationshipRole).associate { it.id to RingPerson(it.name, it.avatarId) } +
        (RELATIONSHIP_USER to RingPerson(vm.userProfile.visibleId, vm.userProfile.avatarId))
    var centerId by rememberSaveable(initial) { mutableStateOf(initial) }
    var choosingCenter by rememberSaveable { mutableStateOf(false) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var managing by rememberSaveable { mutableStateOf(false) }
    var analysisNotice by rememberSaveable(centerId) { mutableStateOf("") }
    var reviewMessage by rememberSaveable(centerId) { mutableStateOf<String?>(null) }
    var search by rememberSaveable { mutableStateOf("") }
    val center = people[centerId]
    val role = vm.rolesInWorldline().firstOrNull { it.id == centerId }
    val review = role?.let(vm::personalRelationshipReview)
    val savedEdges = relationshipRing(vm.roleRelationships, centerId, people.keys).associateBy { it.second }
    val roleOrder = people.keys.filter { it != RELATIONSHIP_USER }.sortedBy { people[it]?.name }
    val ringIds = when {
        center == null -> emptyList()
        centerId == RELATIONSHIP_USER -> roleOrder
        else -> listOf(RELATIONSHIP_USER) + roleOrder.filter { it in savedEdges }
    }
    val edges = ringIds.map { savedEdges[it] ?: RoleRelationship(centerId, it, "") }
    var page by rememberSaveable(centerId) { mutableIntStateOf(0) }
    val pages = edges.chunked(6)
    val shownPage = page.coerceAtMost((pages.size - 1).coerceAtLeast(0))
    val visible = pages.getOrNull(shownPage).orEmpty()
    fun moveTo(id: String) { centerId = id; page = 0 }
    TaskPage("角色关系环", close) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            Text("世界线 · ${worldlines(vm.conversations).firstOrNull { it.id == vm.activeWorldline }?.name.orEmpty()}",
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            TextButton(onClick = { managing = true }) { Text("导入与导出") }
        }
        if (center == null) {
            AppRow("我的关系环", "查看当前世界线里和我的关系", glyph = UiGlyph.Person) { moveTo(RELATIONSHIP_USER) }
            OutlinedTextField(search, { search = it.take(100) }, modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("搜索角色") }, singleLine = true)
            val links = vm.roleRelationships.filter { it.first in people && it.second in people }
                .flatMap { listOf(it.first, it.second) }.groupingBy { it }.eachCount()
            val results = people.entries.filter { it.key != RELATIONSHIP_USER && it.value.name.contains(search.trim(), ignoreCase = true) }
            if (results.isEmpty()) Text("没有匹配的角色。")
            results.sortedWith(compareByDescending<Map.Entry<String, RingPerson>> { links[it.key] ?: 0 }
                .thenBy { it.value.name }).forEach { (id, person) ->
                AppRow(person.name, "${links[id] ?: 0} 条关系", glyph = UiGlyph.Person) { moveTo(id) }
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { choosingCenter = true }) { Text("切换中心") }
                if (centerId != RELATIONSHIP_USER) TextButton(onClick = { adding = true }) { Text("添加关系") }
            }
            if (centerId != RELATIONSHIP_USER) {
                AppRow("与我的关系", savedEdges[RELATIONSHIP_USER]?.label ?: "未设置", glyph = UiGlyph.Person) {
                    editing = RELATIONSHIP_USER
                }
                if (role != null) TextButton(enabled = !vm.busy, onClick = {
                    analysisNotice = "正在检查最近一轮…"
                    vm.reviewRecentRelationship(role.id) { analysisNotice = it }
                }) { Text("让 AI 检查近期对话") }
                if (analysisNotice.isNotBlank()) Text(analysisNotice, style = MaterialTheme.typography.bodySmall)
                review?.let { (id, proposal) ->
                    AppRow("核对待更新关系", proposal.relation?.label.orEmpty(), glyph = UiGlyph.Person) { reviewMessage = id }
                }
            }
            if (visible.isNotEmpty()) {
                RingDiagram(center, visible, people, ::moveTo) { editing = it }
                if (pages.size > 1) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically) {
                    TextButton(enabled = shownPage > 0, onClick = { page = shownPage - 1 }) { Text("上一组") }
                    Text("${shownPage + 1} / ${pages.size}")
                    TextButton(enabled = shownPage + 1 < pages.size, onClick = { page = shownPage + 1 }) { Text("下一组") }
                }
            } else Text("${center.name}还没有关系。")
            vm.lastRelationshipRecall[centerId]?.let { (mode, recalled) ->
                Text("最近一次${modeLabel(mode)}选用的关系", style = MaterialTheme.typography.titleSmall)
                if (recalled.isEmpty()) Text("这轮未匹配到已开启引用的关系。", style = MaterialTheme.typography.bodySmall)
                recalled.forEach { match ->
                    Text("${match.name} · ${match.edge.label} · ${match.reason}", style = MaterialTheme.typography.bodySmall)
                }
            }
            visible.filterNot { it.second == RELATIONSHIP_USER }.forEach { edge ->
                AppRow(people.getValue(edge.second).name, edge.label.ifBlank { "未设置" }) { editing = edge.second }
            }
        }
    }
    if (choosingCenter) RingPicker("切换中心", people - centerId, { choosingCenter = false }) {
        choosingCenter = false
        moveTo(it)
    }
    if (adding) RingPicker("选择关系对象", (people - centerId - RELATIONSHIP_USER) - savedEdges.keys, { adding = false }) {
        adding = false
        editing = it
    }
    val target = editing?.let(people::get)
    if (center != null && target != null) {
        val other = editing.orEmpty()
        val edge = savedEdges[other] ?: RoleRelationship(centerId, other, "")
        val revisions = vm.relationshipHistory.asReversed().filter {
            setOf(it.edge.first, it.edge.second) == setOf(edge.first, edge.second)
        }.take(12)
        RingEditor(edge, center.name, target.name, revisions, { editing = null }) {
            vm.saveRelationship(it).also { saved -> if (saved) editing = null }
        }
    }
    reviewMessage?.takeIf { it == review?.first }?.let {
        RelationshipUpdateReview(vm, centerId, it, review?.second) { reviewMessage = null }
    }
    if (managing) RelationshipTransferPage(vm) { managing = false }
}

@Composable
private fun RingDiagram(center: RingPerson, edges: List<RoleRelationship>, people: Map<String, RingPerson>,
                        moveTo: (String) -> Unit, edit: (String) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().height(300.dp)) {
        val centerX = maxWidth / 2
        val centerY = maxHeight / 2
        val radiusX = centerX - 38.dp
        val radiusY = centerY - 36.dp
        val points = edges.mapIndexed { index, edge ->
            val angle = -PI / 2 + index * 2 * PI / edges.size
            edge to (centerX + radiusX * cos(angle).toFloat() to centerY + radiusY * sin(angle).toFloat())
        }
        val color = MaterialTheme.colorScheme.outlineVariant
        Canvas(Modifier.matchParentSize()) {
            for ((_, point) in points) drawLine(color, Offset(centerX.toPx(), centerY.toPx()),
                Offset(point.first.toPx(), point.second.toPx()), strokeWidth = 2.dp.toPx())
        }
        Surface(Modifier.offset(centerX - 36.dp, centerY - 33.dp).width(72.dp), shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.primaryContainer) {
            RingNode(center)
        }
        for ((edge, point) in points) {
            val person = people.getValue(edge.second)
            Surface(onClick = { moveTo(edge.second) }, modifier = Modifier.offset(point.first - 36.dp, point.second - 31.dp).width(72.dp),
                shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) { RingNode(person) }
            val x = (point.first + centerX) / 2
            val y = (point.second + centerY) / 2
            TextButton(onClick = { edit(edge.second) },
                modifier = Modifier.offset(x - 36.dp, y - 22.dp).width(72.dp).height(44.dp)
                    .semantics { contentDescription = "查看与${person.name}的关系，${edge.label.ifBlank { "未设置" }}" },
                contentPadding = PaddingValues(0.dp)) {
                Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.small) {
                    Text(relationshipLinkLabel(edge.label), Modifier.padding(horizontal = 5.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun RingNode(person: RingPerson) {
    Column(Modifier.padding(3.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        RoleAvatar(person.name, person.avatar)
        Text(person.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun RingPicker(title: String, people: Map<String, RingPerson>, close: () -> Unit, select: (String) -> Unit) {
    var query by rememberSaveable(title) { mutableStateOf("") }
    AlertDialog(onDismissRequest = close, title = { Text(title) }, text = {
        Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
            OutlinedTextField(query, { query = it.take(100) }, label = { Text("搜索角色") }, singleLine = true)
            val rows = people.filterValues { it.name.contains(query.trim(), ignoreCase = true) }
            if (rows.isEmpty()) Text("没有可选角色。")
            rows.forEach { (id, person) -> AppRow(person.name) { select(id) } }
        }
    }, confirmButton = { TextButton(onClick = close) { Text("关闭") } })
}

@Composable
private fun RingEditor(edge: RoleRelationship, first: String, second: String,
    revisions: List<RelationshipRevision>, close: () -> Unit, save: (RoleRelationship) -> Boolean) {
    var label by rememberSaveable(edge.first, edge.second) { mutableStateOf(edge.label) }
    var firstView by rememberSaveable(edge.first, edge.second) { mutableStateOf(edge.firstView) }
    var secondView by rememberSaveable(edge.first, edge.second) { mutableStateOf(edge.secondView) }
    var source by rememberSaveable(edge.first, edge.second) { mutableStateOf(edge.source) }
    var chatEnabled by rememberSaveable(edge.first, edge.second) { mutableStateOf(edge.chatEnabled) }
    var roomEnabled by rememberSaveable(edge.first, edge.second) { mutableStateOf(edge.roomEnabled) }
    var removing by rememberSaveable { mutableStateOf(false) }
    var showHistory by rememberSaveable { mutableStateOf(false) }
    var saveFailed by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest = close, title = { Text("$first ↔ $second") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(label, { label = it.take(60) }, label = { Text("关系，例如同事") })
            OutlinedTextField(firstView, { firstView = it.take(500) }, label = { Text("$first 对 $second 的看法") })
            OutlinedTextField(secondView, { secondView = it.take(500) }, label = { Text("$second 对 $first 的看法") })
            OutlinedTextField(source, { source = it.take(300) }, label = { Text("剧情出处或备注") })
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(chatEnabled, { chatEnabled = it })
                Text("在手机原 API 单人聊天中引用")
            }
            if (chatEnabled) Text("与我的关系可用于每轮。其他关系按角色名字或关系名称匹配，例如问「和谁一起值日」。", style = MaterialTheme.typography.bodySmall)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(roomEnabled, { roomEnabled = it })
                Text("允许手机群聊和自由世界引用关系名称")
            }
            if (roomEnabled) Text("双方角色在场时才引用。与我的关系可在该角色所在的会话中引用。", style = MaterialTheme.typography.bodySmall)
            if (revisions.isNotEmpty()) TextButton(onClick = { showHistory = !showHistory }) {
                Text(if (showHistory) "收起变更历史" else "查看变更历史")
            }
            if (showHistory) revisions.forEach { change ->
                val old = change.before?.label ?: "未登记"
                val new = change.after?.label ?: "已删除"
                Text(storyDate(change.time) + " · " + if (old == new) "更新「$new」的详情或引用设置" else "$old → $new",
                    style = MaterialTheme.typography.bodySmall)
            }
            if (saveFailed) Text("关系保存失败，请重试。", color = MaterialTheme.colorScheme.error)
            if (edge.label.isNotBlank()) TextButton(onClick = { removing = true }) { Text("删除关系") }
        }
    }, confirmButton = { TextButton(enabled = label.isNotBlank(), onClick = {
        saveFailed = !save(edge.copy(label = label.trim(), firstView = firstView.trim(), secondView = secondView.trim(),
            source = source.trim(), chatEnabled = chatEnabled, roomEnabled = roomEnabled))
    }) { Text("保存") } }, dismissButton = { TextButton(onClick = close) { Text("取消") } })
    if (removing) AlertDialog(onDismissRequest = { removing = false }, title = { Text("删除这条关系？") },
        confirmButton = { TextButton(onClick = { removing = false; saveFailed = !save(edge.copy(label = "")) }) { Text("删除") } },
        dismissButton = { TextButton(onClick = { removing = false }) { Text("取消") } })
}
