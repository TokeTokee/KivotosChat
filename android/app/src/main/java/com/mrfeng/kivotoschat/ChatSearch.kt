package com.mrfeng.kivotoschat

import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal data class ChatSearchResult(val total: Int, val messages: List<ChatMessage>)
internal fun searchChat(messages: List<ChatMessage>, query: String, mode: String?, limit: Int = 200, favoritesOnly: Boolean = false): ChatSearchResult {
    require(limit > 0)
    val needle = query.trim()
    if (needle.isEmpty() && !favoritesOnly) return ChatSearchResult(0, emptyList())
    val matches = messages.filter { it.status !in listOf("context", "queued", "streaming") &&
        (!favoritesOnly || it.favorite) && (mode == null || it.mode == mode) && it.text.contains(needle, ignoreCase = true) }
    return ChatSearchResult(matches.size, matches.sortedByDescending { it.time }.take(limit))
}

@Composable
internal fun ChatSearchDialog(c: Conversation, favoritesInitially: Boolean = false, canEdit: Boolean = true, onFavorite: (String) -> Unit = {}, dismiss: () -> Unit) {
    var favoritesOnly by rememberSaveable(c.id) { mutableStateOf(favoritesInitially) }
    var query by rememberSaveable(c.id) { mutableStateOf("") }
    var allModes by rememberSaveable(c.id) { mutableStateOf(favoritesInitially) }
    val result by produceState<ChatSearchResult?>(null, c.messages, query, allModes, c.mode, favoritesOnly) {
        value = null
        delay(200)
        value = withContext(Dispatchers.Default) { searchChat(c.messages, query, if (allModes && c.members.isEmpty()) null else c.mode, favoritesOnly = favoritesOnly) }
    }
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row { Text("${if (favoritesOnly) "收藏" else "搜索"} · ${c.name}", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge); TextButton(onClick = dismiss) { Text("关闭") } }
                OutlinedTextField(query, { if (it.length <= 200) query = it }, Modifier.fillMaxWidth(), label = { Text("输入关键词（连续文字匹配）") }, singleLine = true)
                if (c.members.isEmpty()) Row { Checkbox(allModes, { allModes = it }); Text("同时搜索对话与剧情") }
                Row { Checkbox(favoritesOnly, { favoritesOnly = it }); Text("只看收藏") }
                val found = result
                Text(when {
                    query.isBlank() && !favoritesOnly -> "搜索当前会话的本地记录，不调用API。"
                    found == null -> "搜索中…"
                    found.total == 0 -> "没有找到匹配记录。试试缩短关键词或切换搜索范围。"
                    found.total > found.messages.size -> "共${found.total}条，显示最近${found.messages.size}条；可缩短范围或增加关键词。"
                    else -> "找到${found.total}条，按时间从新到旧显示。"
                })
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(found?.messages.orEmpty(), key = { it.id }) { m ->
                        var expanded by remember(m.id, query) { mutableStateOf(false) }
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text((if (m.mine) "我" else m.speaker.ifBlank { c.name }) + " · " + (if (m.mode == "story") "剧情" else "对话") + " · " + SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(m.time)), style = MaterialTheme.typography.labelMedium)
                                SelectionContainer { Text(m.text, maxLines = if (expanded) Int.MAX_VALUE else 5) }
                                TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "收起" else "展开全文 / 长按复制") }
                                TextButton(enabled = canEdit, onClick = { onFavorite(m.id) }) { Text(if (m.favorite) "★ 取消收藏" else "☆ 收藏消息") }
                                if (m.status == "error") Text("此条回复未完成", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }
    }
}

internal fun toggleFavorite(c: Conversation, messageId: String): Conversation {
    require(c.messages.any { it.id == messageId && it.status !in listOf("context", "queued", "streaming") }) { "这条消息暂时不能收藏。" }
    return c.copy(messages = c.messages.map { if (it.id == messageId) it.copy(favorite = !it.favorite) else it })
}
