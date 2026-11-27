package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun WorldlineTimelinePage(vm: ChatViewModel, line: Worldline, close: () -> Unit,
    branch: (StoryBranchPoint) -> Unit) {
    val rows = remember(vm.conversations, line.id) { storyTimeline(vm.conversations, line.id) }
    val people = storyPeople(vm.rolesInWorldline(line.id))
    val locations = storyMap(rows).let { map ->
        vm.currentWorldlinePosition(line.id)?.takeIf { line.strictEnabled }?.let {
            map + (RELATIONSHIP_USER to StoryMove(RELATIONSHIP_USER, it.position))
        } ?: map
    }
    val pending = rows.filter { it.message.storyRecord?.state == "proposed" }
    var reviewId by rememberSaveable { mutableStateOf<String?>(null) }
    var reviewOwner by rememberSaveable { mutableStateOf<String?>(null) }
    var reviewedRevision by rememberSaveable { mutableStateOf("") }
    var notice by rememberSaveable { mutableStateOf("") }
    var historyLimit by rememberSaveable { mutableIntStateOf(30) }

    fun review(item: StoryTimelineItem) {
        reviewId = item.message.id
        reviewOwner = item.owner.id
        reviewedRevision = vm.storyReviewRevision(line.id)
        notice = ""
    }

    TaskPage("${line.name} · 剧情时间线", close) {
        if (line.strictEnabled) vm.currentStrictScene(line.id)?.let { scene ->
            AppGroup("当前场景") {
                Text(listOf(scene.stamp.position.location, scene.stamp.position.time).filter(String::isNotBlank).joinToString(" · "))
                val cast = scene.stamp.present.mapNotNull(people::get)
                Text(if (cast.isEmpty()) "在场角色待确认" else "在场 · ${cast.joinToString("、")}", style = MaterialTheme.typography.bodySmall)
                scene.moments.takeLast(5).forEach { moment ->
                    Text("${moment.speaker} · ${moment.text}", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        val places = locations.filterKeys { it in people }.entries.groupBy { it.value.position.location }
        if (places.isNotEmpty()) AppGroup("剧情地图") {
            places.forEach { (place, actors) ->
                Text(place, style = MaterialTheme.typography.titleSmall)
                actors.forEach { (id, move) ->
                    val details = listOfNotNull(people[id], move.motion.label,
                        move.position.time.takeIf(String::isNotBlank))
                    Text(details.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        if (pending.isNotEmpty()) AppGroup("待确认 ${pending.size} 项") {
            pending.asReversed().take(30).forEach { item ->
                AppRow(item.owner.name, storyTimelineLabel(item), enabled = !vm.busy) { review(item) }
            }
        }
        val history = rows.filter { it.message.storyRecord?.state !in setOf("proposed", "dismissed") }
        AppGroup("已确认事件") {
            if (history.isEmpty()) Text("暂无已确认事件。剧情消息菜单也可以从指定消息创建分支。")
            history.asReversed().take(historyLimit).forEach { item ->
                AppRow(storyTimelineLabel(item), item.owner.name + " · " + storyDate(item.time), enabled = !vm.busy) {
                    branch(StoryBranchPoint(item.owner.id, item.message.id))
                }
            }
            if (history.size > historyLimit) TextButton(onClick = { historyLimit += 30 }) { Text("查看更多") }
        }
    }
    val item = pending.firstOrNull { it.owner.id == reviewOwner && it.message.id == reviewId }
    val record = item?.message?.storyRecord
    if (item != null && record != null) {
        val current = vm.storyReviewRevision(line.id)
        val originalStateChanged = record.revision.isNotBlank() && record.revision != current
        val changedDuringReview = reviewedRevision != current
        fun dismiss() { reviewId = null; reviewOwner = null }
        AlertDialog(onDismissRequest = { if (!vm.busy) dismiss() }, title = { Text("核对剧情更新") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (originalStateChanged) Text("生成这条建议后，世界线已有更新。请以当前人物位置核对。")
                    if (record.evidence.isNotBlank()) Text("原文 · ${record.evidence}", style = MaterialTheme.typography.bodySmall)
                    if (record.fact.isNotBlank()) Text(record.fact)
                    record.moves.forEach { move ->
                        val old = locations[move.actor]?.position?.location.orEmpty()
                        val change = "${move.motion.label} · ${move.position.location}"
                        Text("${people[move.actor].orEmpty()} · " + (if (old.isBlank()) "" else "当前 $old · ") + change +
                            move.position.time.takeIf(String::isNotBlank)?.let { " · $it" }.orEmpty())
                    }
                    if (record.witnesses.isNotEmpty()) Text("亲历 · " + record.witnesses.mapNotNull(people::get).joinToString("、"))
                    if (record.informed.isNotEmpty()) Text("事后获知 · " + record.informed.mapNotNull(people::get).joinToString("、"))
                    record.relation?.let {
                        val old = findRelationship(vm.roleRelationships, it)?.label.orEmpty()
                        Text("${people[it.first]} ↔ ${people[it.second]} · " +
                            (if (old.isBlank()) "" else "$old → ") + it.label)
                    }
                    if (changedDuringReview) TextButton(enabled = !vm.busy, onClick = { reviewedRevision = current }) {
                        Text("按当前状态重新核对")
                    }
                    if (notice.isNotBlank()) Text(notice, color = MaterialTheme.colorScheme.error)
                }
            },
            confirmButton = {
                TextButton(enabled = !vm.busy && (line.strictEnabled || item.message.stage!=null || record.isRelationshipOnly()) && !changedDuringReview, onClick = {
                    vm.resolveStoryRecord(item.owner.id, item.message.id, record, true, reviewedRevision) {
                        if (it == null) dismiss() else notice = it
                    }
                }) { Text("确认保存") }
            },
            dismissButton = {
                TextButton(enabled = !vm.busy, onClick = {
                    vm.resolveStoryRecord(item.owner.id, item.message.id, record, false, reviewedRevision) {
                        if (it == null) dismiss() else notice = it
                    }
                }) { Text("忽略建议") }
            })
    }
}

internal fun storyDate(time: Long): String = java.text.SimpleDateFormat("MM/dd HH:mm", java.util.Locale.getDefault())
    .format(java.util.Date(time))

private fun storyTimelineLabel(item: StoryTimelineItem): String {
    val message = item.message
    val record = message.storyRecord
    val summary = listOfNotNull(
        message.confirmedStoryPosition?.let { listOf(it.location, it.time).filter(String::isNotBlank).joinToString(" · ") },
        record?.scene?.location,
        record?.fact, record?.relation?.label, record?.moves?.firstOrNull()?.let { "${it.motion.label} · ${it.position.location}" }
    ).filter(String::isNotBlank).distinct().joinToString(" · ")
    return summary.ifBlank { message.text }.replace('\n', ' ').take(100).ifBlank { "剧情状态更新" }
}
