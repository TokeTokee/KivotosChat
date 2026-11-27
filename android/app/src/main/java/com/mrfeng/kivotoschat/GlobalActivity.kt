package com.mrfeng.kivotoschat

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal enum class ActivityGroup(val label: String) {
    Chat("聊天"), Moments("动态"), Task("任务"), Operation("操作")
}

internal data class ActivityEntry(
    val group: ActivityGroup,
    val action: String,
    val subject: String = "",
    val detail: String = "",
    val time: Long = System.currentTimeMillis()
) {
    fun json() = JSONObject().put("group", group.name).put("action", action)
        .put("subject", subject).put("detail", detail).put("time", time)

    fun clipboardText(): String = listOf(
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(time)),
        action, subject, detail
    ).filter { it.isNotBlank() }.joinToString(" · ")
}

internal class GlobalActivityLog(context: Context) {
    private val prefs = context.getSharedPreferences("global-activity-v1", Context.MODE_PRIVATE)
    private var cursor = prefs.getInt("cursor", 0)
    private var count = prefs.getInt("count", 0).coerceIn(0, LIMIT)
    var entries by mutableStateOf(read())
        private set
    private val recentFailures = mutableMapOf<String, Long>()

    private fun read(): List<ActivityEntry> = (count downTo 1).mapNotNull { offset ->
        runCatching {
            val index = (cursor + LIMIT - offset) % LIMIT
            val item = JSONObject(prefs.getString("row:$index", null) ?: return@mapNotNull null)
            ActivityEntry(ActivityGroup.valueOf(item.getString("group")), item.optString("action"),
                item.optString("subject"), item.optString("detail"), item.optLong("time"))
        }.getOrNull()
    }

    fun append(rows: List<ActivityEntry>) {
        if (rows.isEmpty()) return
        val additions = rows.takeLast(LIMIT).map { it.copy(detail = it.detail.take(700)) }
        val edit = prefs.edit()
        for (entry in additions) {
            edit.putString("row:$cursor", entry.json().toString())
            cursor = (cursor + 1) % LIMIT
        }
        count = minOf(count + additions.size, LIMIT)
        edit.putInt("cursor", cursor).putInt("count", count).apply()
        entries = (entries + additions).takeLast(LIMIT)
    }

    fun record(group: ActivityGroup, action: String, subject: String = "", detail: String = "") {
        append(listOf(ActivityEntry(group, action, subject, detail)))
    }

    fun recordFailure(id: String, title: String, subject: String) {
        val now = System.currentTimeMillis()
        recentFailures.entries.removeAll { now - it.value > 60_000 }
        if (recentFailures.put(id + title, now) == null)
            record(ActivityGroup.Operation, title, subject, "编号 ${id.take(8)}")
    }

    fun clear() {
        prefs.edit().clear().apply()
        cursor = 0
        count = 0
        entries = emptyList()
        recentFailures.clear()
    }

    fun onConversationsChanged(before: List<Conversation>, after: List<Conversation>, userName: String) =
        append(conversationActivity(before, after, userName))

    companion object {
        const val LIMIT = 500
    }
}

internal fun conversationActivity(
    before: List<Conversation>, after: List<Conversation>, userName: String
): List<ActivityEntry> = buildList {
    val oldById = before.associateBy { it.id }
    val currentIds = after.mapTo(hashSetOf()) { it.id }
    before.filter { it.id !in currentIds }.forEach { add(ActivityEntry(ActivityGroup.Operation, "删除会话", it.name)) }
    for (chat in after) {
        val old = oldById[chat.id]
        fun entry(group: ActivityGroup, action: String, detail: String = "") =
            add(ActivityEntry(group, action, chat.name, detail))
        if (old == null) {
            entry(ActivityGroup.Operation, "新增会话")
            continue
        }
        if (old == chat) continue
        if (old.contactCard != chat.contactCard) entry(ActivityGroup.Operation, "更新角色资料")
        if (old.memories != chat.memories) entry(ActivityGroup.Operation, "更新长期记忆")
        if (old.scene != chat.scene) entry(ActivityGroup.Operation, "更新剧情场景")
        if (old.worldBook != chat.worldBook) entry(ActivityGroup.Operation, "更新世界书")

        if (old.messages != chat.messages) {
            val previous = old.messages.associateBy { it.id }
            for (message in chat.messages) {
                val prior = previous[message.id]
                if (prior?.status == message.status && prior.text == message.text &&
                    prior.stickerId == message.stickerId && prior.attachments == message.attachments) continue
                if (message.taskPending) continue
                val action = when (message.status) {
                    "complete", "proactive", "scene-phone" -> when {
                        message.mine -> "发送消息"
                        message.status == "proactive" -> "主动联系"
                        else -> "收到回复"
                    }
                    "interrupted" -> if (message.mine) continue else "回复中断"
                    "withdrawn" -> "撤回消息"
                    else -> continue
                }
                val text = message.text.trim()
                val body = text.ifBlank { when {
                    message.stickerId.isNotBlank() -> "表情或图片"
                    message.attachments.isNotEmpty() -> "${message.attachments.size} 份附件"
                    else -> ""
                } }
                val speaker = if (message.mine) userName else message.speaker.ifBlank { chat.name }
                entry(ActivityGroup.Chat, action, "$speaker · ${body.take(650)}")
            }
        }
        if (old.assistantTasks != chat.assistantTasks) {
            val previous = old.assistantTasks.associateBy { it.id }
            val current = chat.assistantTasks.associateBy { it.id }
            for (task in chat.assistantTasks) {
                val prior = previous[task.id]
                val detail = "${task.name} · ${task.id.take(8)}"
                if (prior?.status != task.status) entry(ActivityGroup.Task, taskLabel(task), detail)
                if (task.documentOpenRecord.isNotBlank() && prior?.documentOpenRecord != task.documentOpenRecord)
                    entry(ActivityGroup.Task, "更新文档打开记录", detail)
            }
            for (task in old.assistantTasks) {
                if (task.id !in current) entry(ActivityGroup.Task, "移除任务", "${task.name} · ${task.id.take(8)}")
            }
        }
        if (old.moments != chat.moments) {
            val previous = old.moments.associateBy { it.id }
            val current = chat.moments.associateBy { it.id }
            for (post in old.moments) if (post.id !in current) entry(ActivityGroup.Moments, "删除动态", post.text)
            for (post in chat.moments) {
                val prior = previous[post.id]
                if (prior == post) continue
                if (prior != null && prior.saved != post.saved) entry(ActivityGroup.Moments,
                    if (post.saved) "收藏动态" else "取消收藏动态", post.text)
                if (prior == null) entry(ActivityGroup.Moments, if (post.automatic) "自动发布动态" else "发布动态",
                    post.text.ifBlank { "图片动态" })
                if (post.liked != (prior?.liked ?: false)) entry(ActivityGroup.Moments,
                    if (post.liked) "点赞动态" else "取消点赞", "$userName · ${post.text.take(80)}")
                for ((id, name) in post.roleLikes) {
                    if (id !in prior?.roleLikes.orEmpty())
                        entry(ActivityGroup.Moments, "角色点赞", "$name · ${post.text.take(80)}")
                }
                post.comments.drop(prior?.comments?.size ?: 0).forEach {
                    entry(ActivityGroup.Moments, "评论动态", "$userName · $it")
                }
                post.roleComments.drop(prior?.roleComments?.size ?: 0).forEach {
                    entry(ActivityGroup.Moments, if (it.replyToUser) "角色回复评论" else "角色评论动态", "${it.name} · ${it.text}")
                }
            }
        }
    }
}

@Suppress("DEPRECATION")
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GlobalActivityPage(log: GlobalActivityLog, close: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    var filter by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    var rowLimit by rememberSaveable { mutableIntStateOf(25) }
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    var feedback by remember { mutableStateOf("") }
    val entries = log.entries
    val matching = remember(query, filter, entries) {
        entries.asReversed().filter { item ->
            (filter.isBlank() || filter == item.group.name) &&
                (query.isBlank() || listOf(item.action, item.subject, item.detail).any { it.contains(query.trim(), ignoreCase = true) })
        }
    }
    TaskPage("全局消息记录", close) {
        OutlinedTextField(query, { query = it.take(100); rowLimit = 25 }, label = { Text("搜索会话、操作或内容") },
            singleLine = true, modifier = Modifier.fillMaxWidth())
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(filter.isEmpty(), { filter = ""; rowLimit = 25 }, { Text("全部") })
            ActivityGroup.entries.forEach { group ->
                FilterChip(filter == group.name, { filter = group.name; rowLimit = 25 }, { Text(group.label) })
            }
        }
        Text("本机最近 ${GlobalActivityLog.LIMIT} 条活动 · 当前 ${matching.size} 条", style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton(enabled = matching.isNotEmpty(), onClick = {
                clipboard.setText(AnnotatedString(matching.joinToString("\n", transform = ActivityEntry::clipboardText)))
                feedback = "已复制 ${matching.size} 条记录"
            }) { Text("复制筛选结果") }
            TextButton(enabled = entries.isNotEmpty(), onClick = { confirmClear = true }) { Text("清空记录") }
        }
        if (feedback.isNotBlank()) Text(feedback, style = MaterialTheme.typography.bodySmall)
        if (matching.isEmpty()) Text(if (entries.isEmpty()) "暂时没有新记录" else "没有匹配的记录")
        matching.take(rowLimit).forEach { item ->
            OutlinedCard {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(item.action, style = MaterialTheme.typography.titleSmall)
                    Text(listOf(item.group.label, item.subject, SimpleDateFormat("MM/dd HH:mm:ss", Locale.getDefault())
                        .format(Date(item.time))).filter { it.isNotBlank() }.joinToString(" · "),
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (item.detail.isNotBlank()) Text(item.detail, style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = {
                        clipboard.setText(AnnotatedString(item.clipboardText()))
                        feedback = "已复制一条记录"
                    }) { Text("复制") }
                }
            }
        }
        if (matching.size > rowLimit) TextButton(onClick = { rowLimit += 25 }) { Text("显示更早记录") }
        if (confirmClear) AlertDialog(onDismissRequest = { confirmClear = false },
            title = { Text("清空本机活动记录？") },
            text = { Text("只清空此页面的记录。") },
            confirmButton = { TextButton(onClick = { log.clear(); confirmClear = false; feedback = "已清空" }) { Text("清空") } },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("取消") } })
    }
}
