package com.mrfeng.kivotoschat

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class StickerLibraryPage { Browse, Manage, Import, Settings }

@Composable
internal fun StickerLibraryPanel(vm: ChatViewModel, conversation: Conversation, dismiss: () -> Unit) {
    var page by rememberSaveable { mutableStateOf(StickerLibraryPage.Browse) }
    var importParent by rememberSaveable { mutableStateOf(StickerLibraryPage.Browse) }
    var query by rememberSaveable { mutableStateOf("") }
    var label by rememberSaveable { mutableStateOf("") }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedIds by rememberSaveable(stateSaver = listSaver<Set<String>, String>(
        save = { it.toList() }, restore = { it.toSet() }
    )) { mutableStateOf(emptySet<String>()) }
    var removing by rememberSaveable { mutableStateOf(false) }
    var notice by rememberSaveable { mutableStateOf("") }
    var pendingImport by remember { mutableStateOf(false) }
    var previousIds by remember { mutableStateOf(emptySet<String>()) }
    val selected = vm.stickers.firstOrNull { it.id == selectedId }
    val gridState = rememberLazyGridState()
    val matches = vm.stickers.filter { it.label.contains(query.trim(), ignoreCase = true) }
    val visibleIds = matches.map { it.id }.toSet()
    val activeSelection = selectedIds.intersect(vm.stickers.map { it.id }.toSet())
    LaunchedEffect(vm.stickers) { selectedIds = activeSelection }
    val selecting = page == StickerLibraryPage.Manage
    val toggleSelection: (String) -> Unit = { id ->
        selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
        notice = ""
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            previousIds = vm.stickers.map { it.id }.toSet()
            pendingImport = true
            vm.importSticker(uri, label.trim())
        }
    }
    LaunchedEffect(vm.busy, vm.stickers, pendingImport) {
        if (pendingImport && !vm.busy) {
            pendingImport = false
            if (vm.stickers.any { it.id !in previousIds }) {
                label = ""
                query = ""
                if (page == StickerLibraryPage.Import) page = importParent
                notice = "表情已加入"
            } else {
                notice = vm.error.orEmpty().ifBlank { "未能导入图片，请重试。" }
            }
        }
    }
    // Dialog's own back dispatcher and the visible navigation button use the same stack.
    // Do not wire onDismissRequest directly to dismiss: it would skip child pages.
    val navigateBack: () -> Unit = {
        when {
            removing -> removing = false
            selectedId != null -> { selectedId = null; notice = "" }
            page == StickerLibraryPage.Import -> { page = importParent; notice = "" }
            page != StickerLibraryPage.Browse -> {
                page = StickerLibraryPage.Browse; selectedIds = emptySet(); notice = ""
            }
            else -> dismiss()
        }
    }
    val atRoot = page == StickerLibraryPage.Browse && selectedId == null
    val title = when {
        selectedId != null -> "表情预览"
        page == StickerLibraryPage.Manage -> "选择表情"
        page == StickerLibraryPage.Import -> "添加表情"
        page == StickerLibraryPage.Settings -> "AI 表情设置"
        else -> "表情管理"
    }

    Dialog(
        onDismissRequest = navigateBack,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
                Surface(color = MaterialTheme.colorScheme.surface) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        AppIconButton(if (atRoot) UiGlyph.Close else UiGlyph.Back,
                            if (atRoot) "关闭表情库" else "返回上一级", onClick = navigateBack)
                        Column(Modifier.weight(1f)) {
                            Text(title, style = MaterialTheme.typography.titleLarge)
                            Text(if (selecting) "已选 ${activeSelection.size} 张"
                                else if (atRoot) "${vm.stickers.size}/${STICKER_LIBRARY_LIMIT} 张 · 整理本机表情" else "本机表情库",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (atRoot) TextButton(enabled = vm.stickers.isNotEmpty(), onClick = {
                            page = StickerLibraryPage.Manage; notice = ""
                        }) { Text("多选") }
                    }
                }
                if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (notice.isNotBlank()) Surface(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.secondaryContainer
                ) { Text(notice, Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium) }

                when {
                    selectedId != null -> Column(
                        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        if (selected == null) {
                            Text("这张表情已不在库中")
                            OutlinedButton(onClick = navigateBack) { Text("返回表情库") }
                        } else {
                            Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
                                StickerLibraryThumbnail(selected, Modifier.fillMaxWidth().height(260.dp))
                            }
                            Text(selected.label, style = MaterialTheme.typography.titleMedium)
                            Button(onClick = {
                                if (selecting) toggleSelection(selected.id)
                                else { selectedIds = setOf(selected.id); page = StickerLibraryPage.Manage }
                                selectedId = null
                            }, modifier = Modifier.fillMaxWidth()) {
                                Text(if (selected.id in activeSelection) "取消选中" else "选中并返回")
                            }
                            if (!selecting) OutlinedButton(onClick = {
                                if (vm.enqueueMessage(conversation.id, conversation.mode,
                                        "[表情：${selected.label}]", selected.id)) dismiss()
                                else notice = vm.error.orEmpty().ifBlank { "暂时无法发送，请稍后重试。" }
                            }, modifier = Modifier.fillMaxWidth(), enabled = !vm.busy) {
                                AppGlyph(UiGlyph.Send)
                                Spacer(Modifier.width(8.dp))
                                Text("发送到 ${conversation.name}")
                            }
                        }
                    }
                    page == StickerLibraryPage.Import -> Column(
                        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Text("写下描述，再选择图片", style = MaterialTheme.typography.titleMedium)
                        OutlinedTextField(label, { label = it.take(60) },
                            modifier = Modifier.fillMaxWidth(), enabled = !vm.busy,
                            label = { Text("表情描述") }, placeholder = { Text("例如：优香开心挥手") },
                            supportingText = { Text("${label.trim().length}/60 · 用于搜索和 AI 选图") },
                            minLines = 2, maxLines = 4)
                        Button(enabled = !vm.busy && label.trim().length in 1..60 && vm.stickers.size < STICKER_LIBRARY_LIMIT,
                            onClick = { notice = ""; picker.launch(arrayOf("image/*")) },
                            modifier = Modifier.fillMaxWidth()) {
                            AppGlyph(UiGlyph.Plus)
                            Spacer(Modifier.width(8.dp))
                            Text(if (pendingImport) "正在导入…" else "选择图片并加入")
                        }
                        if (vm.stickers.size >= STICKER_LIBRARY_LIMIT) Text("表情库已满（${STICKER_LIBRARY_LIMIT} 张），请先到管理页移除不常用的表情。",
                            color = MaterialTheme.colorScheme.error)
                        StickerLibraryDetails("图片与描述说明") {
                            Text("图片保存在本机，大图会自动压缩。支持静态图片，动图只取首帧。AI 仅收到描述，不会看到图片，请准确描述内容。")
                        }
                    }
                    page == StickerLibraryPage.Settings -> Column(
                        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
                            Row(Modifier.fillMaxWidth().padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("允许角色选择表情", style = MaterialTheme.typography.titleMedium)
                                    Text("在手机端对话回复中使用", style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Switch(vm.stickerAI, { vm.setStickerAI(it) },
                                    modifier = Modifier.semantics { contentDescription = "允许角色选择表情" })
                            }
                        }
                        StickerLibraryDetails("角色如何使用表情") {
                            Text("AI 仅收到表情描述，不会看到图片。请在导入时准确描述内容；角色会按语境选择，并限制连续回复的使用频率。此设置适用于手机端对话回复。")
                        }
                    }
                    else -> {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedTextField(query, { query = it }, singleLine = true,
                                modifier = Modifier.fillMaxWidth(), label = { Text("搜索表情描述") },
                                leadingIcon = { AppGlyph(UiGlyph.Search) },
                                trailingIcon = {
                                    if (query.isNotEmpty()) AppIconButton(UiGlyph.Close, "清除搜索", onClick = { query = "" })
                                })
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (selecting) {
                                    TextButton(enabled = visibleIds.isNotEmpty(), onClick = {
                                        selectedIds = activeSelection + visibleIds
                                    }) { Text("全选当前筛选") }
                                    TextButton(enabled = activeSelection.isNotEmpty(), onClick = {
                                        selectedIds = emptySet()
                                    }) { Text("清空") }
                                } else {
                                    FilledTonalButton(onClick = {
                                        importParent = page; page = StickerLibraryPage.Import; notice = ""
                                    }) {
                                        AppGlyph(UiGlyph.Plus)
                                        Spacer(Modifier.width(6.dp))
                                        Text("添加表情")
                                    }
                                    TextButton(onClick = { page = StickerLibraryPage.Settings; notice = "" }) {
                                        Text("AI 设置")
                                    }
                                }
                            }
                            Text(if (selecting) "点按可多选 · 当前筛选 ${matches.size} 张 · 已选 ${activeSelection.size} 张"
                                else if (query.isNotBlank()) "找到 ${matches.size} 张表情" else "点按预览 · 多选可批量删除",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (matches.isEmpty()) Column(
                            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            AppGlyph(if (vm.stickers.isEmpty()) UiGlyph.Smile else UiGlyph.Search)
                            Text(if (vm.stickers.isEmpty()) "收藏第一张表情" else "没有匹配的表情",
                                style = MaterialTheme.typography.titleMedium)
                            Text(if (vm.stickers.isEmpty()) "点击「添加表情」，将喜欢的图片收进库里。" else "换个描述关键词，或清除搜索。",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium)
                            if (query.isNotEmpty()) TextButton(onClick = { query = "" }) { Text("清除搜索") }
                            if (vm.stickers.isEmpty() && selecting) FilledTonalButton(onClick = {
                                importParent = page; page = StickerLibraryPage.Import; notice = ""
                            }) { Text("添加表情") }
                        } else LazyVerticalGrid(
                            columns = GridCells.Adaptive(100.dp), state = gridState,
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(matches, key = { it.id }) { item ->
                                val checked = item.id in activeSelection
                                Card(onClick = {
                                    if (selecting) toggleSelection(item.id) else selectedId = item.id
                                    notice = ""
                                }, modifier = Modifier.semantics {
                                    if (selecting) {
                                        this.selected = checked
                                        contentDescription = "选择表情：${item.label}"
                                    }
                                }, border = if (selecting && checked) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
                                    colors = CardDefaults.cardColors(containerColor = if (selecting && checked)
                                        MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)) {
                                    Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Box {
                                            StickerLibraryThumbnail(item, Modifier.fillMaxWidth().aspectRatio(1f))
                                            if (selecting) Checkbox(checked = checked, onCheckedChange = null,
                                                modifier = Modifier.align(Alignment.TopEnd))
                                        }
                                        Text(item.label, style = MaterialTheme.typography.bodySmall,
                                            minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                        if (selecting) Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                                if (activeSelection.any { it !in visibleIds }) Text(
                                    "含 ${activeSelection.count { it !in visibleIds }} 张不在当前筛选中的表情",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(enabled = activeSelection.size == 1, onClick = {
                                        selectedId = activeSelection.singleOrNull()
                                    }) { Text("预览") }
                                    Button(enabled = !vm.busy && activeSelection.isNotEmpty(),
                                        onClick = { removing = true }, modifier = Modifier.weight(1f),
                                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error,
                                            contentColor = MaterialTheme.colorScheme.onError)) {
                                        Text("删除所选（${activeSelection.size}）")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (removing) AlertDialog(
            onDismissRequest = { removing = false },
            title = { Text("删除 ${activeSelection.size} 张表情？") },
            text = { Text("将所选表情从表情库移除，包含其他筛选下选中的表情。旧聊天中的图片仍会保留。") },
            confirmButton = {
                TextButton(enabled = !vm.busy && activeSelection.isNotEmpty(), onClick = {
                    val count = activeSelection.size
                    if (vm.hideStickers(activeSelection)) {
                        selectedIds = emptySet()
                        selectedId = null
                        notice = "已删除 $count 张表情，旧聊天图片已保留"
                    } else notice = vm.error.orEmpty().ifBlank { "删除失败，请重试。" }
                    removing = false
                }) { Text("确认删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { removing = false }) { Text("取消") } }
        )
    }
}

@Composable
private fun StickerLibraryDetails(title: String, content: @Composable ColumnScope.() -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column {
        TextButton(onClick = { expanded = !expanded }) {
            Text(if (expanded) "收起$title" else title)
            Spacer(Modifier.width(6.dp))
            AppGlyph(if (expanded) UiGlyph.ArrowDown else UiGlyph.Chevron)
        }
        if (expanded) Surface(shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.padding(14.dp), content = content)
        }
    }
}

@Composable
internal fun StickerLibraryThumbnail(item: Sticker, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val bitmap by produceState<Bitmap?>(null, item.id) {
        value = withContext(Dispatchers.IO) {
            runCatching { stickerFile(context, item.id)?.takeIf { it.isFile }?.let { BitmapFactory.decodeFile(it.path) } }.getOrNull()
        }
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        if (bitmap != null) Image(bitmap!!.asImageBitmap(), item.label,
            modifier = Modifier.fillMaxSize().padding(4.dp), contentScale = ContentScale.Fit)
        else Column(horizontalAlignment = Alignment.CenterHorizontally) {
            AppGlyph(UiGlyph.Smile)
            Text("图片预览", style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
