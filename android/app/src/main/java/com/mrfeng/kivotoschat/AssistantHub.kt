package com.mrfeng.kivotoschat

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

private val localAssistantRoutes = setOf("assistant-center", "user-profile", "media-transcription", "office-copy", "file-formats", "resource-capacity", "delivery",
    "outreach", "raw", "chat-options", "memory", "role", "worldbook", "knowledge", "context", "runtime")

@Composable
internal fun AssistantHubDialog(name:String,pending:Int,skillCount:Int,favorites:Set<String>,toggleFavorite:(String)->Unit,close:()->Unit,navigate:(String)->Unit,tier:Int=3) {
    val entries = hubEntries.filter { tier == 3 || it.id in localAssistantRoutes }
    var query by rememberSaveable { mutableStateOf("") }
    var group by rememberSaveable { mutableStateOf("全部") }
    var managingFavorites by rememberSaveable { mutableStateOf(false) }
    var showDetails by rememberSaveable { mutableStateOf(false) }
    val home = query.isBlank() && group == "全部" && !managingFavorites
    val back: () -> Unit = {
        if (query.isNotBlank()) query = ""
        else if (managingFavorites) managingFavorites = false
        else if (group != "全部") group = "全部"
        else close()
    }
    val colors = MaterialTheme.colorScheme
    TaskPage(
        if (managingFavorites) "管理收藏" else if (query.isNotBlank()) "搜索工具" else if (home) "工具" else group,
        back
    ) {
        if (home) Text(
            name, style = MaterialTheme.typography.labelLarge,
            color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
        )
        OutlinedTextField(
            value = query, onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
            singleLine = true, placeholder = { Text("搜索工具") },
            shape = RoundedCornerShape(18.dp),
            leadingIcon = { HubGlyph("search", colors.onSurfaceVariant) },
            trailingIcon = {
                if (query.isNotEmpty()) IconButton(
                    onClick = { query = "" }, modifier = Modifier.size(48.dp).semantics { contentDescription = "清除搜索" }
                ) { HubGlyph("clear", colors.onSurfaceVariant) }
            },
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = colors.surface, unfocusedContainerColor = colors.surface,
                unfocusedBorderColor = colors.outlineVariant
            )
        )
        if (!home) TextButton(
            onClick = { query = ""; group = "全部"; managingFavorites = false },
            modifier = Modifier.heightIn(min = 48.dp)
        ) {
            HubGlyph("back", colors.primary, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("工具首页")
        }
        if (query.isBlank()) Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .toggleable(value = showDetails, role = Role.Switch, onValueChange = { showDetails = it })
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("显示说明", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            Switch(checked = showDetails, onCheckedChange = null)
        }
        if (home) {
            FilledTonalButton(
                onClick = { navigate("assistant-center") },
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = colors.secondaryContainer, contentColor = colors.onSecondaryContainer
                )
            ) {
                AppGlyph(UiGlyph.Settings)
                Spacer(Modifier.width(12.dp))
                Text("助手与后端中心（Wi-Fi / 服务器）", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                AppGlyph(UiGlyph.Chevron)
            }
            if (tier == 3) FilledTonalButton(
                onClick = { navigate("routing") },
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = colors.primaryContainer, contentColor = colors.onPrimaryContainer
                )
            ) {
                AppGlyph(UiGlyph.Tools)
                Spacer(Modifier.width(12.dp))
                Text("按目标选工具", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                AppGlyph(UiGlyph.Chevron)
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("收藏", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = { managingFavorites = true }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("管理 · ${favorites.size}/8")
                }
            }
            val savedEntries = entries.filter { it.id in favorites }
            if (savedEntries.isEmpty()) Surface(
                onClick = { managingFavorites = true }, shape = RoundedCornerShape(20.dp),
                color = colors.surface, modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    Modifier.padding(16.dp).heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    HubGlyphTile("bookmark")
                    Text("添加常用工具", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    HubGlyph("plus", colors.primary)
                }
            } else HubList {
                savedEntries.forEachIndexed { index, item ->
                    HubToolRow(item, showDetails, pending, skillCount, onClick = { navigate(item.id) })
                    if (index < savedEntries.lastIndex) HubDivider()
                }
            }
            Text("全部工具", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium)
            val visibleModules = hubModules.filter { m -> entries.any { it.group == m.name } }
            HubList {
                visibleModules.forEachIndexed { index, module ->
                    Surface(onClick = { group = module.name }, color = colors.surface) {
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            HubGlyphTile(module.name)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(module.name, style = MaterialTheme.typography.titleSmall)
                                if (showDetails) Text(module.description, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                            }
                            Text(entries.count { it.group == module.name }.toString(), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                            HubGlyph("chevron", colors.onSurfaceVariant, Modifier.size(16.dp))
                        }
                    }
                    if (index < visibleModules.lastIndex) HubDivider()
                }
            }
        } else {
            if (managingFavorites) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("已收藏 ${favorites.size}/8", style = MaterialTheme.typography.titleMedium)
                        Text("勾选即保存", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                    FilledTonalButton(
                        onClick = { managingFavorites = false; query = "" },
                        modifier = Modifier.heightIn(min = 48.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = colors.primaryContainer, contentColor = colors.onPrimaryContainer
                        )
                    ) { Text("完成") }
                }
                if (favorites.size >= 8) Text("收藏已满，取消一项后可添加。", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            // Searching always spans all modules, including while managing favorites.
            val entries = filterHubEntries(query, if (query.isNotBlank() || managingFavorites) "全部" else group)
                .filter { tier == 3 || it.id in localAssistantRoutes }
            if (query.isNotBlank()) Text("找到 ${entries.size} 项", style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
            if (entries.isEmpty()) Surface(shape = RoundedCornerShape(20.dp), color = colors.surface) {
                Text("没有匹配的工具，试试其他关键词。", Modifier.fillMaxWidth().padding(24.dp), color = colors.onSurfaceVariant)
            }
            entries.groupBy { it.group }.forEach { (section, items) ->
                if (query.isNotBlank() || managingFavorites) Text(
                    section, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall, color = colors.onSurfaceVariant
                )
                HubList {
                    items.forEachIndexed { index, item ->
                        HubToolRow(
                            item, showDetails || query.isNotBlank(), pending, skillCount,
                            managing = managingFavorites, selected = item.id in favorites,
                            canSelect = item.id in favorites || favorites.size < 8,
                            onClick = { if (managingFavorites) toggleFavorite(item.id) else navigate(item.id) }
                        )
                        if (index < items.lastIndex) HubDivider()
                    }
                }
            }
        }
    }
}

@Composable
private fun HubList(content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
        Column(content = content)
    }
}

@Composable
private fun HubDivider() {
    HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .6f))
}

@Composable
private fun HubToolRow(
    item: HubEntry, details: Boolean, pending: Int, skillCount: Int,
    managing: Boolean = false, selected: Boolean = false, canSelect: Boolean = true,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val rowContent: @Composable () -> Unit = {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (!managing) HubGlyphTile(item.group)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(item.title, style = MaterialTheme.typography.titleSmall)
                val status = when {
                    item.id == "skills" -> "$skillCount 个模板"
                    item.id == "memory" && pending > 0 -> "$pending 条待审核"
                    else -> null
                }
                status?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = colors.primary) }
                if (details) Text(item.detail, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            if (managing) Checkbox(checked = selected, onCheckedChange = null, enabled = canSelect)
            else HubGlyph("chevron", colors.onSurfaceVariant, Modifier.size(16.dp))
        }
    }
    if (managing) Surface(
        color = if (selected) colors.primaryContainer.copy(alpha = .45f) else colors.surface,
        modifier = Modifier.fillMaxWidth().toggleable(
            value = selected, enabled = canSelect, role = Role.Checkbox, onValueChange = { onClick() }
        ), content = rowContent
    ) else Surface(onClick = onClick, color = colors.surface, content = rowContent)
}

@Composable
private fun HubGlyphTile(kind: String) {
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.primaryContainer) {
        Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
            HubGlyph(kind, MaterialTheme.colorScheme.primary)
        }
    }
}

/** Small decorative vectors; interactive parents supply their accessible labels. */
@Composable
private fun HubGlyph(kind: String, tint: Color, modifier: Modifier = Modifier.size(24.dp)) {
    val shared = when (kind) {
        "search" -> UiGlyph.Search
        "clear" -> UiGlyph.Close
        "plus" -> UiGlyph.Plus
        "back" -> UiGlyph.Back
        "chevron" -> UiGlyph.Chevron
        "制作与产物" -> UiGlyph.Folder
        "连接与权限" -> UiGlyph.Screen
        "角色与记忆" -> UiGlyph.Person
        else -> null
    }
    if (shared != null) {
        CompositionLocalProvider(LocalContentColor provides tint) { AppGlyph(shared, modifier) }
        return
    }
    Canvas(modifier) {
        val unit = size.minDimension / 24f
        val stroke = 1.8f * unit
        fun point(x: Float, y: Float) = Offset(x * unit, y * unit)
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
            drawLine(tint, point(x1, y1), point(x2, y2), stroke, StrokeCap.Round)
        fun box(x: Float, y: Float, w: Float, h: Float) = drawRoundRect(
            tint, point(x, y), Size(w * unit, h * unit), CornerRadius(2 * unit), style = Stroke(stroke)
        )
        when (kind) {
            "bookmark" -> {
                val path = Path().apply {
                    moveTo(6 * unit, 4 * unit); lineTo(18 * unit, 4 * unit)
                    lineTo(18 * unit, 21 * unit); lineTo(12 * unit, 17 * unit)
                    lineTo(6 * unit, 21 * unit); close()
                }
                drawPath(path, tint, style = Stroke(stroke))
            }
            "任务与技能" -> { box(4f, 3f, 16f, 18f); line(8f, 8f, 16f, 8f); line(8f, 12f, 16f, 12f); line(8f, 16f, 12f, 16f) }
            "主动联系" -> { drawCircle(tint, 3 * unit, point(12f, 12f), style = Stroke(stroke)); drawArc(tint, -60f, 120f, false, point(3f, 3f), Size(18 * unit, 18 * unit), style = Stroke(stroke)); drawArc(tint, 120f, 120f, false, point(3f, 3f), Size(18 * unit, 18 * unit), style = Stroke(stroke)) }
            "外部聊天" -> { box(3f, 4f, 18f, 14f); line(7f, 18f, 7f, 21f); line(7f, 21f, 11f, 18f); line(7f, 9f, 17f, 9f); line(7f, 13f, 14f, 13f) }
            else -> { line(4f, 6f, 20f, 6f); line(4f, 12f, 20f, 12f); line(4f, 18f, 20f, 18f); drawCircle(tint, 2.5f * unit, point(9f, 6f)); drawCircle(tint, 2.5f * unit, point(16f, 12f)); drawCircle(tint, 2.5f * unit, point(9f, 18f)) }
        }
    }
}

@Composable
internal fun ExpandableManagement(title:String,summary:String,content:@Composable ColumnScope.()->Unit) {
    var expanded by rememberSaveable(title){mutableStateOf(false)}
    Surface(Modifier.fillMaxWidth(), shape=RoundedCornerShape(20.dp), color=MaterialTheme.colorScheme.surface) {
        Column {
            Surface(onClick={expanded=!expanded},color=MaterialTheme.colorScheme.surface) {
                Row(Modifier.fillMaxWidth().heightIn(min=60.dp).padding(16.dp),verticalAlignment=Alignment.CenterVertically) {
                    Text(title,Modifier.weight(1f),style=MaterialTheme.typography.titleSmall)
                    AppGlyph(if(expanded)UiGlyph.ArrowDown else UiGlyph.Chevron)
                }
            }
            if(expanded)Column(Modifier.padding(start=16.dp,end=16.dp,bottom=16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                if(summary.isNotBlank())Text(summary,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                content()
            }
        }
    }
}

@Composable
internal fun MemoryCenterDialog(vm:ChatViewModel,owner:String,close:()->Unit) {
    val c=vm.conversations.firstOrNull{it.id==owner} ?: return
    val backStack=remember { ToolPageBackStack() }
    val currentClose by rememberUpdatedState(close)
    androidx.compose.ui.window.Dialog(onDismissRequest={if(!backStack.consume())currentClose()},properties=androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth=false,dismissOnClickOutside=false)) {
        CompositionLocalProvider(LocalToolPageBackStack provides backStack) {
            Surface(Modifier.fillMaxSize().safeDrawingPadding()){MemoryScreen(vm,c,close)}
        }
    }
}

@Composable
internal fun AssistantHubPages(vm:ChatViewModel,owner:String,export:(String)->Unit,initialRoute:String="",close:()->Unit) {
    val c=vm.conversations.firstOrNull{it.id==owner} ?: return
    var route by rememberSaveable(owner,initialRoute) {mutableStateOf(initialRoute)}
    var history by rememberSaveable(owner,initialRoute) {mutableStateOf(listOf<String>())}
    fun open(next:String){if(next!=route && (vm.deviceSyncSettings.tier == 3 || next in localAssistantRoutes)){history=history+route;route=next}}
    val back:()->Unit={
        when {
            history.isNotEmpty() -> { route=history.last(); history=history.dropLast(1) }
            initialRoute.isNotEmpty() || route.isEmpty() -> close()
            else -> route=""
        }
    }
    var workflowTaskFocus by rememberSaveable(owner){mutableStateOf<String?>(null)}
    var nativeDraft by rememberSaveable(owner){mutableStateOf("")}
    val notifications=androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()){allowed->if(!allowed)vm.error="通知未获允许；消息仍会保存，可在系统设置中开启通知。"}
    val holder=androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    if(route.isEmpty() || (vm.deviceSyncSettings.tier < 3 && route !in localAssistantRoutes))holder.SaveableStateProvider("hub"){AssistantHubDialog(c.name,c.pendingMemories.size,c.workflowSkills.size,vm.hubFavorites,vm::toggleHubFavorite,close,::open,vm.deviceSyncSettings.tier)}
    else holder.SaveableStateProvider(route){when(route) {
        "assistant-center"->AssistantCenterScreen(vm,owner,back){open(it)}
        "user-profile"->UserProfileScreen(vm,back,owner)
        "media-transcription"->MediaTranscriptionPage(back)
        "hermes-native-delivery"->HermesNativeDeliveryPage(vm,owner,back)
        "office-copy"->OfficeCopyEditDialog(vm,owner,back)
        "file-formats"->DocumentFormatsScreen(back)
        "file-transfer"->OriginalTransferScreen(vm,back)
        "resource-capacity"->ResourceCapacityScreen(vm,owner,back){open(it)}
        "delivery"->DeliveryCenterScreen(vm,owner,back)
        "conversation-health"->ConversationHealthScreen(vm,owner,back){open(it)}
        "routing"->ToolDispatchDialog(vm,owner,back){open(it)}
        "recognition"->AssistantRecognitionDialog(vm,owner,back)
        "python-results"->PythonWorkshopDialog(vm,owner,close=back)
        "workflow-overview"->WorkflowOverviewDialog(vm,owner,back)
        "skills","workflows"->ComputerWorkflowsDialog(vm,owner,onOpenTask={workflowTaskFocus=it},initialLibrary=route=="skills",dismiss=back)
        "flows"->DependentWorkflowDialog(vm,owner,emptyList(),"",mixedInitial=true,close=back)
        "outreach"->RoleOutreachSettings(vm,owner,back)
        "ntfy"->NtfySettingsScreen(vm.cloudConfig.baseUrl,back)
        "cloud"->CloudDialog(vm,c,back)
        "raw"->RawReplyDialog(vm,owner,close=back)
        "chat-options"->ChatDisplayOptions(vm,back)
        "chat-backend"->ChatBackendDialog(vm,owner,back){open("hermes")}
        "hermes"->HermesTextDialog(vm,owner,back,initialDraft=nativeDraft){open("connection")}
        "hermes-native"->HermesNativeDialog(vm,owner,back){draft->nativeDraft=draft.take(2000);open("hermes")}
        "hermes-research"->HermesResearchDialog(vm,owner,back)
        "runtime"->RuntimeStatusDialog(vm,back)
        "memory"->MemoryCenterDialog(vm,owner,back)
        "role"->RoleExperienceDialog(vm,owner,back)
        "worldbook"->WorldBookDialog(vm,owner,back)
        "knowledge"->KnowledgeBookDialog(vm,owner,back)
        "events"->SharedEventsDialog(vm,c,back)
        "tools"->MobileCompanionDialog(vm,owner,close=back)
        "tasks"->AssistantTasksDialog(vm,owner,export=export,dismiss=back)
        "connection"->OpenClawSettings(vm,back)
        "environment"->PrivateDesktopDialog(vm,back)
        "access"->DesktopAccessDialog(vm,dismiss=back)
        "qq"->MessagingDialog(vm,owner,back)
        "context"->ContextSummaryDialog(vm,c,back)
        else->AssistantCenterDialog(vm,owner,export=export,dismiss=back)
    }}
    workflowTaskFocus?.let{id->AssistantTasksDialog(vm,owner,export=export,initialTaskId=id){workflowTaskFocus=null}}
}
