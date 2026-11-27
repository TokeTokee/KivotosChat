package com.mrfeng.kivotoschat

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.UUID

internal data class ChapterEntry(val id: String, val title: String, val note: String, val refs: List<String>, val updated: Long)
internal data class ChapterLine(val room: Conversation, val message: ChatMessage, val author: String) {
    val key = room.id + "/" + message.id
    val lane get() = if (message.mode == "story") "剧情模式" else "手机对话"
    fun caption() = "${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(message.time))} · ${room.name} · $lane"
}

internal fun chapterLines(rooms: List<Conversation>, world: String, user: String): List<ChapterLine> =
    rooms.asSequence().filter { it.worldline.id == world }.flatMap { room ->
        room.messages.asSequence().filter { it.status in setOf("complete", "proactive") && !it.taskPending && it.text.isNotBlank() }
            .map { ChapterLine(room, it, if (it.mine) user.ifBlank { "我" } else it.speaker.ifBlank { room.name }) }
    }.sortedBy { it.message.time }.toList()

internal fun chapterText(chapter: ChapterEntry, worldName: String, lines: List<ChapterLine>): String = buildString {
    appendLine("# " + chapter.title); appendLine(); appendLine("世界线 · $worldName")
    if (chapter.note.isNotBlank()) { appendLine(); appendLine(chapter.note) }
    val keys = chapter.refs.toSet()
    val picked = lines.filter { it.key in keys }
    picked.forEach { row ->
        appendLine(); appendLine("## " + row.caption()); appendLine(); appendLine(row.author); appendLine()
        row.message.text.lineSequence().forEach { appendLine("> $it") }
    }
    if (picked.size < keys.size) { appendLine(); appendLine("有 ${keys.size - picked.size} 条原文已不可用。") }
}

private class ChapterStore(context: Context, world: String) {
    private val prefs = context.getSharedPreferences("chapter-notebook-v1", Context.MODE_PRIVATE)
    private val prefix = "$world/"
    fun read(): List<ChapterEntry> = prefs.all.filterKeys { it.startsWith(prefix) }.map { (key, raw) ->
        val obj = JSONObject(raw as String)
        val refs = obj.getJSONArray("refs")
        ChapterEntry(key.removePrefix(prefix), obj.getString("title"), obj.getString("note"),
            List(refs.length()) { refs.getString(it) }, obj.getLong("updated"))
    }.sortedByDescending { it.updated }
    fun write(entry: ChapterEntry) {
        require(entry.title.isNotBlank() && entry.title.length <= 80 && entry.note.length <= 2000 && entry.refs.size in 1..200)
        val obj = JSONObject().put("title", entry.title).put("note", entry.note)
            .put("refs", JSONArray(entry.refs)).put("updated", entry.updated)
        check(prefs.edit().putString(prefix + entry.id, obj.toString()).commit()) { "无法保存手记" }
    }
    fun remove(id: String) { check(prefs.edit().remove(prefix + id).commit()) { "无法删除手记" } }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ChapterNotebook(rooms: List<Conversation>, world: String, user: String,
    onOriginal: (Conversation, ChatMessage) -> Unit, close: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember(world) { ChapterStore(context, world) }
    val worldName = rooms.firstOrNull { it.worldline.id == world }?.worldline?.name ?: "本"
    var library by remember { mutableStateOf<List<ChapterEntry>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var revision by remember(store) { mutableIntStateOf(0) }
    DisposableEffect(store) {
        val prefs = context.getSharedPreferences("chapter-notebook-v1",Context.MODE_PRIVATE)
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key.startsWith("$world/")) revision++
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    LaunchedEffect(store,revision) {
        try { library = withContext(Dispatchers.IO) { store.read() }; loaded = true }
        catch (e: Exception) { if (e is CancellationException) throw e; status = "读取手记失败" }
    }
    val lines by produceState(emptyList<ChapterLine>(), rooms, world, user) {
        value = withContext(Dispatchers.Default) { chapterLines(rooms, world, user) }
    }
    var currentId by rememberSaveable { mutableStateOf("") }
    val current = library.firstOrNull { it.id == currentId }
    var editing by rememberSaveable { mutableStateOf(false) }
    var editId by rememberSaveable { mutableStateOf("") }
    var title by rememberSaveable { mutableStateOf("") }
    var note by rememberSaveable { mutableStateOf("") }
    var refs by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var query by rememberSaveable { mutableStateOf("") }
    var lane by rememberSaveable { mutableStateOf("") }
    var favorites by rememberSaveable { mutableStateOf(false) }
    var chosen by rememberSaveable { mutableStateOf(false) }
    var day by rememberSaveable { mutableStateOf("") }
    var shelfQuery by rememberSaveable { mutableStateOf("") }
    var deleting by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    val selectedKeys = remember(refs) { refs.toSet() }
    val dayBounds = remember(day) {
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT)
        if (day.isBlank()) null else fmt.parse(day)?.let { start ->
            val end = java.util.Calendar.getInstance().apply { time = start; add(java.util.Calendar.DAY_OF_MONTH, 1) }
            start.time until end.timeInMillis
        }
    }
    val matches = key(System.identityHashCode(lines), query, lane, favorites, if (chosen) selectedKeys else null, editing, dayBounds) {
        produceState(emptyList<ChapterLine>()) {
            if (editing) value = withContext(Dispatchers.Default) {
                val terms = query.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
                lines.asReversed().filter { row ->
                    (dayBounds == null || row.message.time in dayBounds) && (lane.isEmpty() || row.message.mode == lane) && (!favorites || row.message.favorite) && (!chosen || row.key in selectedKeys) &&
                        terms.all { term -> listOf(row.author, row.room.name, row.message.text).any { it.contains(term, ignoreCase = true) } }
                }
            }
        }
    }.value
    var aroundKey by remember { mutableStateOf("") }
    val around = remember(aroundKey, lines) {
        val row = lines.firstOrNull { it.key == aroundKey }
        if (row == null) emptyList() else {
            val laneRows = lines.filter { it.room.id == row.room.id && it.message.mode == row.message.mode }
            val at = laneRows.indexOfFirst { it.key == row.key }
            listOfNotNull(laneRows.getOrNull(at - 1), laneRows.getOrNull(at + 1))
        }
    }
    val reading = remember(lines, current) { val keys = current?.refs.orEmpty().toSet(); lines.filter { it.key in keys } }
    fun edit(entry: ChapterEntry?) {
        editId = entry?.id ?: UUID.randomUUID().toString()
        title = entry?.title.orEmpty(); note = entry?.note.orEmpty(); refs = ArrayList(entry?.refs.orEmpty())
        lane = ""; day = ""; query = ""; chosen = false; favorites = false; status = ""; editing = true
    }
    fun change(entry: ChapterEntry, remove: Boolean) {
        if (working) return
        working = true
        scope.launch {
            try {
                library = withContext(Dispatchers.IO) {
                    if (remove) store.remove(entry.id) else store.write(entry)
                    store.read()
                }
                editing = false; currentId = if (remove) "" else entry.id
                status = if (remove) "已删除手记" else "已保存手记"
            } catch (e: Exception) { if (e is CancellationException) throw e; status = e.message ?: "操作失败" }
            finally { working = false }
        }
    }
    fun back() {
        if (working) return
        when { editing -> editing = false; currentId.isNotEmpty() -> currentId = ""; else -> close() }
        status = ""
    }
    BackHandler { back() }
    var staged by rememberSaveable { mutableStateOf("") }
    val output = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { uri ->
        val name = staged
        staged = ""
        if (!name.matches(Regex("chapter-[a-zA-Z0-9-]+[.]md"))) return@rememberLauncherForActivityResult
        scope.launch {
            val file = File(context.cacheDir, name)
            try {
                withContext(Dispatchers.IO) {
                    if (uri != null) file.inputStream().use { input ->
                        checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { input.copyTo(it) }
                    }
                }
                if (uri != null) status = "已导出 Markdown"
            } catch (e: Exception) { if (e is CancellationException) throw e; status = "导出失败，请重新选择保存位置" }
            finally { file.delete(); working = false }
        }
    }
    fun export(entry: ChapterEntry) {
        if (working) return
        working = true
        scope.launch {
            try {
                val snapshot = reading
                staged = withContext(Dispatchers.IO) {
                    val file = File.createTempFile("chapter-", ".md", context.cacheDir)
                    try { file.writeText(chapterText(entry, worldName, snapshot)); file.name }
                    catch (e: Exception) { file.delete(); throw e }
                }
                output.launch(entry.title.replace(Regex("""[\\/:*?"<>|]"""), "_") + ".md")
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (staged.isNotEmpty()) File(context.cacheDir, staged).delete()
                staged = ""; working = false; status = "无法准备导出文件"
            }
        }
    }
    if (deleting && current != null) AlertDialog(onDismissRequest = { deleting = false }, title = { Text("删除这章手记？") },
        text = { Text(current.title + " · 原聊天会保留。") },
        confirmButton = { TextButton(onClick = { deleting = false; change(current, true) }) { Text("删除") } },
        dismissButton = { TextButton(onClick = { deleting = false }) { Text("取消") } })
    Scaffold(topBar = { TopAppBar(title = { Text(if (editing) "编辑手记" else "章节手记") }, navigationIcon = {
        AppIconButton(UiGlyph.Back, "返回", onClick = ::back)
    }, actions = {
        if (editing) TextButton(enabled = loaded && !working && title.isNotBlank() && refs.isNotEmpty(), onClick = {
            change(ChapterEntry(editId, title.trim(), note.trim(), refs.toList(), System.currentTimeMillis()), false)
        }) { Text("保存") }
        else if (current == null) TextButton(enabled = loaded, onClick = { edit(null) }) { Text("新建手记") }
    }) }) { padding ->
        key(editing, currentId) {
        LazyColumn(Modifier.fillMaxSize().padding(padding).imePadding(), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { Text(worldName, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary) }
            if (status.isNotEmpty()) item { Text(status) }
            if (editing) {
                item { OutlinedTextField(title, { title = it.take(80) }, Modifier.fillMaxWidth(), label = { Text("章节标题") }, singleLine = true) }
                item { OutlinedTextField(note, { note = it.take(2000) }, Modifier.fillMaxWidth(), label = { Text("手记") }, maxLines = 4) }
                item { OutlinedTextField(query, { query = it.take(200) }, Modifier.fillMaxWidth(), label = { Text("搜索会话、发言人或原文") }, singleLine = true) }
                item { FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(day.isNotEmpty(), {
                        val cal = java.util.Calendar.getInstance()
                        dayBounds?.let { cal.timeInMillis = it.first }
                        android.app.DatePickerDialog(context, { _, y, m, d ->
                            day = "%04d-%02d-%02d".format(java.util.Locale.ROOT, y, m + 1, d)
                        }, cal.get(java.util.Calendar.YEAR), cal.get(java.util.Calendar.MONTH), cal.get(java.util.Calendar.DAY_OF_MONTH)).show()
                    }, label = { Text(day.ifBlank { "按日期" }) })
                    if (day.isNotEmpty()) TextButton(onClick = { day = "" }) { Text("所有日期") }
                    listOf("手机对话" to "dialogue", "剧情" to "story").forEach { (name, mode) ->
                        FilterChip(lane == mode, { lane = if (lane == mode) "" else mode }, label = { Text(name) })
                    }
                    FilterChip(favorites, { favorites = !favorites }, label = { Text("只看收藏") })
                    FilterChip(chosen, { chosen = !chosen }, label = { Text("已选 ${refs.size}") })
                } }
                if (!chosen && matches.isNotEmpty()) item { TextButton(onClick = {
                    val batch = (refs + matches.map { it.key }).distinct()
                    if (batch.size > 200) status = "每章最多 200 条，请先缩小范围。"
                    else { refs = ArrayList(batch); status = "" }
                }) { Text("收录筛选结果（${matches.size} 条）") } }
                if (matches.isEmpty()) item { Text("没有匹配的原话") }
                items(matches, key = { "pick:" + it.key }) { row ->
                    Row(Modifier.fillMaxWidth().clickable {
                        if (row.key in selectedKeys) refs = ArrayList(refs.filterNot { it == row.key })
                        else if (refs.size < 200) refs = ArrayList(refs + row.key)
                        else status = "每章最多收录 200 条。"
                    }.padding(vertical = 5.dp)) {
                        Checkbox(row.key in selectedKeys, null)
                        Column(Modifier.padding(start = 10.dp)) {
                            Text(row.caption(), style = MaterialTheme.typography.labelSmall)
                            Text(row.author + " · " + row.message.text, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            } else if (current != null) {
                item { Text(current.title, style = MaterialTheme.typography.headlineSmall) }
                if (current.note.isNotEmpty()) item { SelectionContainer { Text(current.note) } }
                item { FlowRow {
                    TextButton(enabled = !working, onClick = { edit(current) }) { Text("编辑") }
                    TextButton(enabled = !working, onClick = { export(current) }) { Text("导出 Markdown") }
                    TextButton(enabled = !working, onClick = { deleting = true }) { Text("删除手记") }
                } }
                if (reading.size < current.refs.size) item { Text("${current.refs.size - reading.size} 条原文已不可用") }
                items(reading, key = { "read:" + it.key }) { row ->
                    Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(row.caption(), style = MaterialTheme.typography.labelSmall)
                        Text(row.author, style = MaterialTheme.typography.titleSmall)
                        SelectionContainer { Text(row.message.text) }
                        Row {
                            TextButton(onClick = { onOriginal(row.room, row.message) }) { Text("查看原话") }
                            TextButton(onClick = { aroundKey = if (aroundKey == row.key) "" else row.key }) {
                                Text(if (aroundKey == row.key) "收起前后文" else "看前后文")
                            }
                        }
                        if (aroundKey == row.key) {
                            if (around.isEmpty()) Text("同一会话与模式下没有相邻消息", style = MaterialTheme.typography.bodySmall)
                            around.forEach { line -> SelectionContainer { Text(line.author + " · " + line.message.text) } }
                        }
                    } }
                }
            } else {
                if (library.isNotEmpty()) item { OutlinedTextField(shelfQuery, { shelfQuery = it.take(160) }, Modifier.fillMaxWidth(), label = { Text("搜索标题或手记") }, singleLine = true) }
                val shelf = library.filter { it.title.contains(shelfQuery, true) || it.note.contains(shelfQuery, true) }
                if (loaded && shelf.isEmpty()) item { Text(if (library.isEmpty()) "选几条手机消息或剧情原话，写成你的第一章。" else "没有匹配的章节") }
                items(shelf, key = { it.id }) { entry ->
                    AppRow(entry.title, "${entry.refs.size} 条 · " + DateFormat.getDateInstance().format(Date(entry.updated)), true, UiGlyph.Folder) {
                        currentId = entry.id; status = ""
                    }
                }
            }
        }
        }
    }
}
