package com.mrfeng.kivotoschat

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun RelationshipTransferPage(vm: ChatViewModel, close: () -> Unit) {
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    val names = relationshipNames(vm.rolesInWorldline())
    var description by rememberSaveable { mutableStateOf("") }
    var plan by remember { mutableStateOf<RelationshipImport?>(null) }
    var selected by remember { mutableStateOf(emptySet<Int>()) }
    var working by remember { mutableStateOf(false) }
    var notice by rememberSaveable { mutableStateOf("") }
    var confirming by rememberSaveable { mutableStateOf(false) }
    var showHistory by rememberSaveable { mutableStateOf(false) }
    fun showPreview(preview: RelationshipImport) {
        plan = preview
        selected = preview.changes.indices.filter { preview.changes[it].previous == null }.toSet()
        notice = "可导入 ${preview.changes.size} 条，跳过 ${preview.skipped} 条重复、无变化或无法匹配的关系。"
    }
    fun perform(operation: suspend () -> Unit) {
        if (working) return
        working = true
        scope.launch {
            try {
                operation()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notice = if (e is IllegalArgumentException) e.message.orEmpty().take(200).ifBlank { "关系数据格式有误。" }
                    else "操作未完成，请检查文件格式或 API 连接后重试。"
            } finally {
                working = false
            }
        }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) perform {
            plan = null
            notice = "正在读取关系文件…"
            val raw = withContext(Dispatchers.IO) {
                val input = resolver.openInputStream(uri) ?: error("文件不可读。")
                val bytes = input.use { readBounded(it, RELATIONSHIP_TRANSFER_BYTES) }
                Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF")
            }
            showPreview(planRelationshipImport(raw, names, vm.roleRelationships))
        }
    }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) perform {
            val rows = vm.roleRelationships
            val text = exportRelationships(rows, names)
            withContext(Dispatchers.IO) {
                val output = resolver.openOutputStream(uri, "wt") ?: error("文件不可写。")
                output.use { it.write(text.toByteArray(Charsets.UTF_8)) }
            }
            notice = "关系文件已导出。"
        }
    }
    val preview = plan
    TaskPage("导入与导出关系", close, footer = if (preview == null) null else ({
        Button(enabled = selected.isNotEmpty() && !working, onClick = {
            try {
                val changes = preview.changes.filterIndexed { index, _ -> index in selected }
                vm.importRelationships(changes)
                notice = "已保存 ${changes.size} 条关系。"
                plan = null
            } catch (e: Exception) {
                notice = e.message ?: "未保存，请重试。"
            }
        }, modifier = Modifier.fillMaxWidth()) { Text("保存所选关系（${selected.size}）") }
    })) {
        if (preview == null) {
            AppRow("导入关系 JSON", "先预览，再选择要保存的关系", enabled = !working) {
                importer.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
            }
            AppRow("导出关系 JSON", "保存当前世界线的人物关系",
                enabled = !working && vm.roleRelationships.any { it.first in names && it.second in names }) {
                exporter.launch("Kivotos-角色关系.json")
            }
            Text("导入和覆盖的关系默认关闭聊天引用，可在关系详情中开启。", style = MaterialTheme.typography.bodySmall)
            val history = vm.relationshipHistory.asReversed().filter { it.edge.first in names && it.edge.second in names }.take(30)
            if (history.isNotEmpty()) AppRow("本线关系变更", if (showHistory) "收起" else "查看最近的新增、编辑和删除") {
                showHistory = !showHistory
            }
            if (showHistory) history.forEach { change ->
                val edge = change.edge
                val action = when {
                    change.after == null -> "删除「${edge.label}」"
                    change.before == null -> "新增「${edge.label}」"
                    change.before.label != edge.label -> "${change.before.label} → ${edge.label}"
                    else -> "更新「${edge.label}」"
                }
                Text(storyDate(change.time) + " · ${names[edge.first]} ↔ ${names[edge.second]} · $action",
                    style = MaterialTheme.typography.bodySmall)
            }
            HorizontalDivider()
            Text("从关系描写提取", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(description, { description = it.take(6000) }, label = { Text("粘贴人物关系描写") },
                modifier = Modifier.fillMaxWidth(), minLines = 3, maxLines = 9, enabled = !working)
            TextButton(enabled = description.isNotBlank() && !working && names.size > 1, onClick = { confirming = true }) {
                Text("让 AI 提取关系")
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("导入预览", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = { plan = null; notice = "" }) { Text("放弃预览") }
            }
            if (preview.changes.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { selected = preview.changes.indices.filter { preview.changes[it].previous == null }.toSet() }) {
                    Text("仅选新增")
                }
                TextButton(onClick = { selected = preview.changes.indices.toSet() }) { Text("全选（含覆盖）") }
                TextButton(onClick = { selected = emptySet() }) { Text("清空") }
            }
            preview.changes.forEachIndexed { index, change ->
                val edge = change.incoming
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                    Checkbox(index in selected, { selected = if (it) selected + index else selected - index })
                    Column(Modifier.weight(1f).padding(top = 10.dp, bottom = 6.dp)) {
                        Text("${names[edge.first].orEmpty()} ↔ ${names[edge.second].orEmpty()}")
                        Text(when {
                            edge.label.isBlank() -> "删除「${change.previous?.label.orEmpty()}」"
                            change.previous == null -> "新增「${edge.label}」"
                            change.previous.label == edge.label -> "更新「${edge.label}」的详情"
                            else -> "覆盖「${change.previous.label}」为「${edge.label}」"
                        },
                            style = MaterialTheme.typography.bodyMedium)
                        if (edge.firstView.isNotBlank()) Text("${names[edge.first]}：${edge.firstView}", style = MaterialTheme.typography.bodySmall)
                        if (edge.secondView.isNotBlank()) Text("${names[edge.second]}：${edge.secondView}", style = MaterialTheme.typography.bodySmall)
                        if (edge.source.isNotBlank()) Text(edge.source, style = MaterialTheme.typography.bodySmall)
                    }
                }
                HorizontalDivider()
            }
        }
        if (working) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (notice.isNotEmpty()) Text(notice, style = MaterialTheme.typography.bodyMedium)
    }
    if (confirming) AlertDialog(onDismissRequest = { confirming = false },
        title = { Text("提交关系描写？") },
        text = { Text("会把这段描写和本机角色名称发送给当前配置的聊天 API，可能产生费用。提取结果需要你确认。") },
        confirmButton = {
            TextButton(onClick = {
                confirming = false
                perform {
                    notice = "正在提取人物关系…"
                    showPreview(vm.proposeRelationships(description.trim()))
                }
            }) { Text("提取") }
        },
        dismissButton = { TextButton(onClick = { confirming = false }) { Text("取消") } })
}
