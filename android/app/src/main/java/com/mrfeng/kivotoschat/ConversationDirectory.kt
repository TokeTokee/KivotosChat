package com.mrfeng.kivotoschat

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch

internal fun directoryMode(c: Conversation, mode: String): String = when {
    c.interaction.kind == "world" -> "story"
    c.members.isNotEmpty() -> "dialogue"
    else -> mode
}

internal fun isUnreadCandidate(message: ChatMessage, mode: String): Boolean =
    message.mode == mode && !message.syncedHistory && !message.mine && message.status !in setOf("streaming", "context")

internal fun directoryPreview(message: ChatMessage): String = when {
    message.attachments.isNotEmpty() && message.text.isBlank() -> "附件 · ${message.attachments.size} 份"
    message.stickerId.isNotBlank() && message.text.isBlank() -> "表情"
    else -> message.text.trim().replace(Regex("\\s+"), " ").take(180).ifBlank { "消息" }
}

internal fun directorySearchMessages(c: Conversation, mode: String, query: String): List<ChatMessage> {
    if (query.isBlank()) return emptyList()
    return c.messages.asReversed().asSequence().filter {
        it.mode == mode && it.status in setOf("complete", "proactive") && !it.taskPending &&
            (it.text.contains(query, ignoreCase = true) || it.speaker.contains(query, ignoreCase = true))
    }.take(3).toList()
}

private val directoryTime = DateTimeFormatter.ofPattern("HH:mm")
private val directoryDay = DateTimeFormatter.ofPattern("MM/dd")
private val directoryYear = DateTimeFormatter.ofPattern("yyyy/MM/dd")

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ConversationDirectory(
    vm: ChatViewModel, conversations: List<Conversation>, mode: String, managing: Boolean,
    selection: Set<String>, listState: LazyListState, modifier: Modifier = Modifier, selectAll: (Set<String>) -> Unit,
    mentions: () -> Unit, openMessage: (Conversation, ChatMessage) -> Unit, open: (Conversation) -> Unit, manage: (Conversation) -> Unit,
    setArchived: (Boolean) -> Unit,
    markSelectedRead: () -> Unit,
    openQuickWorldlines: () -> Unit, openTransfer: () -> Unit,
    setupModel: (() -> Unit)? = null,
    showFilters: Boolean = false, onFiltersDismiss: () -> Unit = {}, contacts: Boolean = false,
    showSort: Boolean = false, onSortDismiss: () -> Unit = {}
) {
    val directoryState = rememberSaveableStateHolder()
    directoryState.SaveableStateProvider(if (contacts) "contacts" else "messages") {
    var query by rememberSaveable { mutableStateOf("") }
    var filterMask by rememberSaveable { mutableIntStateOf(0) }
    var filtersCollapsed by rememberSaveable { mutableStateOf(false) }
    var swipedId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(managing) { swipedId = null }
    val revealWorldlines by rememberUpdatedState(openQuickWorldlines)
    val canRevealWorldlines by rememberUpdatedState(!contacts && !managing)
    val pullThreshold = with(LocalDensity.current) { 72.dp.toPx() }
    val directoryScroll = remember(listState, pullThreshold) {
        object : NestedScrollConnection {
            private var pull = 0f
            private var revealed = false

            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.y != 0f) swipedId = null
                if (available.y < 0f) pull = 0f
                return Offset.Zero
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || !canRevealWorldlines ||
                    listState.canScrollBackward || available.y <= 0f || revealed) return Offset.Zero
                pull += available.y
                if (pull >= pullThreshold) {
                    revealed = true
                    revealWorldlines()
                }
                return Offset(0f, available.y)
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                pull = 0f
                revealed = false
                return Velocity.Zero
            }
        }
    }
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
            if (scrolling) swipedId = null
        }
    }
    var importPacks by remember { mutableStateOf(false) }
    if(importPacks && contacts) androidx.compose.runtime.key(vm.activeWorldline){ ContactImportDialog(vm){importPacks=false} }
    val scope = rememberCoroutineScope()
    fun resetPosition() { scope.launch { listState.scrollToItem(0) } }
    val term = if (managing) "" else query.trim()
    val pinned = vm.pinnedConversations
    val archived = vm.archivedConversations
    // Read VM snapshot state during composition so hiding and unread updates immediately remove rows.
    // Each selected bit is a positive AND predicate; zero includes archived as well as active cards.
    val candidates = conversations.filter { c ->
        if (contacts) c.members.isEmpty() && !c.temporary && c.interaction.kind != "world"
        else (c.members.isEmpty() || mode == "dialogue") && !vm.isConversationHidden(c.id)
    }.filter { c ->
        (filterMask and 1 == 0 || vm.unreadReplies(c.id, directoryMode(c, mode)) > 0) &&
            (filterMask and 2 == 0 || c.members.isNotEmpty()) &&
            (filterMask and 4 == 0 || draftFor(vm.drafts, c.id, directoryMode(c, mode)).isNotBlank()) &&
            (filterMask and 8 == 0 || c.id in archived)
    }
    val visible = remember(candidates, vm.directorySort, pinned, contacts, mode) {
        if (contacts) return@remember contactsByName(candidates)
        val (top, rest) = sortedConversations(candidates, vm.directorySort, mode).partition { it.id in pinned }
        top + rest
    }
    val matches = remember(visible, term, mode) {
        visible.associate { c -> c.id to directorySearchMessages(c, directoryMode(c, mode), term) }
    }
    val rows = remember(visible, matches, term) {
        visible.filter { term.isBlank() || it.name.contains(term, ignoreCase = true) || matches[it.id].orEmpty().isNotEmpty() }
    }
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    val largeText = LocalDensity.current.fontScale >= 1.3f
    if (showFilters) DirectoryFilterDialog(filterMask, contacts, change = {
        filterMask = it
        filtersCollapsed = false
        swipedId = null
        resetPosition()
    }, dismiss = onFiltersDismiss)
    if (showSort && !contacts) AlertDialog(onDismissRequest = onSortDismiss, title = { Text("会话排序") },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            directorySorts.forEach { (id, label) ->
                TextButton(onClick = { vm.setDirectorySort(id); resetPosition(); onSortDismiss() },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics { selected = vm.directorySort == id }) {
                    Text(label, Modifier.weight(1f))
                    if (vm.directorySort == id) AppGlyph(UiGlyph.Check)
                }
            }
        } }, confirmButton = { TextButton(onClick = onSortDismiss) { Text("关闭") } })
    Box(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
    LazyColumn(
        Modifier.fillMaxSize().nestedScroll(directoryScroll)
            .semantics { contentDescription = if (contacts) "联系人列表" else "会话列表" },
        state = listState, contentPadding = PaddingValues(bottom = 16.dp)
    ) {
        if(!contacts&&!managing&&vm.activeWorldline==BASE_WORLDLINE&&(query.isBlank()||"文件传输助手".contains(query)))item(key=TRANSFER_ID){AppRow("文件传输助手","我的设备 · 文字与文件",true,UiGlyph.Folder,onClick=openTransfer)}
        item(key = "directory-controls") {
            Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                if(contacts && !managing) TextButton(onClick={importPacks=true},modifier=Modifier.padding(horizontal=10.dp)){Text("导入素材与角色")}
                if (managing) Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("已选 ${selection.size} 项", Modifier.weight(1f).padding(start = 4.dp),
                        style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = { selectAll(rows.map { it.id }.toSet()) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("全选") }
                    TextButton(onClick = { selectAll(emptySet()) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("清空") }
                }
                if (managing && selection.isNotEmpty()) LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    item { TextButton(enabled = selection.any { it !in archived }, onClick = { setArchived(true) },
                        modifier = Modifier.heightIn(min = 48.dp)) { Text("归档所选") } }
                    item { TextButton(enabled = selection.any { it in archived }, onClick = { setArchived(false) },
                        modifier = Modifier.heightIn(min = 48.dp)) { Text("移出归档") } }
                    item { TextButton(enabled = rows.any { it.id in selection && vm.unreadReplies(it.id, directoryMode(it, mode)) > 0 },
                        onClick = markSelectedRead, modifier = Modifier.heightIn(min = 48.dp)) { Text("标为已读") } }
                }
                if (!managing) {
                    DirectorySearchField(query, contacts) { query = it.take(100); swipedId = null; resetPosition() }
                }
            }
        }
        if (!contacts && !managing && filterMask == 0 && term.isBlank() && setupModel != null) item(key = "model-setup") {
            Surface(
                onClick = setupModel, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
            ) {
                Row(Modifier.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    AppGlyph(UiGlyph.Cloud)
                    Text("配置聊天模型", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                    AppGlyph(UiGlyph.Chevron)
                }
            }
        }
        if (rows.isEmpty()) item {
            val empty = when {
                term.isNotBlank() -> "没有匹配的会话或消息。"
                filterMask != 0 -> "没有同时满足所选条件的${if (contacts) "角色" else "会话"}。"
                contacts -> "当前世界线没有角色。"
                else -> "当前列表没有会话。"
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 48.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (term.isBlank() && filterMask == 0 && !contacts) KivotosWelcomeMark(compact = true)
                else {
                    Text(if (term.isNotBlank()) "未找到结果" else if (contacts) "暂无角色" else "暂无会话", style = MaterialTheme.typography.titleMedium)
                    Text(empty, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        items(rows, key = { it.id }) { c ->
            val activeMode = directoryMode(c, mode)
            val latest = c.messages.lastOrNull { it.mode == activeMode && it.status != "withdrawn" && it.status != "context" }
            val unread = vm.unreadReplies(c.id, activeMode)
            val draft = draftFor(vm.drafts, c.id, activeMode).trim()
            val roomType = when {
                c.interaction.kind == "world" -> "自由世界"
                c.members.isNotEmpty() -> "群聊"
                c.temporary -> "临时"
                else -> ""
            }
            val marker = listOfNotNull(roomType.takeIf { it.isNotEmpty() },
                "置顶".takeIf { c.id in pinned }, "免打扰".takeIf { vm.isConversationMuted(c.id) },
                "归档".takeIf { c.id in archived && filterMask and 8 == 0 }).joinToString(" · ")
            val timestamp = latest?.let {
                val date = Instant.ofEpochMilli(it.time).atZone(zone)
                date.format(when {
                    date.toLocalDate() == today -> directoryTime
                    date.year == today.year -> directoryDay
                    else -> directoryYear
                })
            }
            DirectorySwipeRow(
                enabled = !managing && !contacts,
                expanded = swipedId == c.id,
                setExpanded = { expanded -> if (expanded) swipedId = c.id else if (swipedId == c.id) swipedId = null },
                pinned = c.id in pinned,
                pin = { vm.toggleConversationPin(c.id) },
                hide = { vm.hideConversationCard(c.id) },
                read = { vm.markRepliesSeen(c.id, activeMode) }
            ) { swipeModifier ->
            Surface(
                modifier = swipeModifier.fillMaxWidth()
                    .combinedClickable(
                        role = if (managing) Role.Checkbox else Role.Button,
                        onClick = {
                            if (swipedId != null) swipedId = null
                            else {
                                open(c)
                            }
                        }, onClickLabel = if (managing) "选择会话" else if (swipedId == c.id) "收起操作" else if (contacts) "查看角色资料" else "打开会话",
                        onLongClickLabel = "管理会话", onLongClick = { swipedId = null; manage(c) }
                    )
                    .semantics {
                        if (managing) selected = c.id in selection
                        customActions = buildList {
                            add(CustomAccessibilityAction("管理${c.name}的会话") { swipedId = null; manage(c); true })
                            if (!managing && !contacts) {
                                add(CustomAccessibilityAction(if (c.id in pinned) "取消置顶" else "置顶") {
                                    swipedId = null; vm.toggleConversationPin(c.id); true
                                })
                                add(CustomAccessibilityAction("删除消息卡片，保留角色与聊天记录") {
                                    swipedId = null; vm.hideConversationCard(c.id); true
                                })
                                add(CustomAccessibilityAction("标为已读") {
                                    swipedId = null; vm.markRepliesSeen(c.id, activeMode); true
                                })
                            }
                        }
                    },
                color = if (managing && c.id in selection) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface
            ) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 76.dp).padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically
                ) {
                    if (managing) Checkbox(c.id in selection, null, modifier = Modifier.size(24.dp))
                    RoleAvatar(c.name, c.avatarId, Modifier.size(52.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(c.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (!contacts && !largeText && timestamp != null) {
                                Text(timestamp, Modifier.widthIn(max = 88.dp),
                                    style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(if (contacts && !managing) c.contactCard.signature.ifBlank { "查看角色资料" }
                            else if (draft.isNotEmpty()) "草稿 · " + draft.replace(Regex("\\s+"), " ").take(180) else latest?.let { m ->
                                val sender = if (c.members.isEmpty()) "" else if (m.mine) "我：" else m.speaker.takeIf { it.isNotBlank() }?.plus("：").orEmpty()
                                sender + directoryPreview(m)
                            } ?: "开始聊天", Modifier.weight(1f), maxLines = 1,
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (draft.isNotEmpty()) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                overflow = TextOverflow.Ellipsis)
                            if (!contacts && unread > 0) Badge(
                                modifier = Modifier.semantics { contentDescription = "$unread 条未读消息" },
                                containerColor = if (vm.isConversationMuted(c.id)) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.primary,
                                contentColor = if (vm.isConversationMuted(c.id)) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onPrimary
                            ) { Text(if (unread > 99) "99+" else unread.toString(), style = MaterialTheme.typography.labelMedium) }
                        }
                        if (!contacts && largeText && timestamp != null) Text(timestamp, style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (marker.isNotBlank()) Text(marker, style = MaterialTheme.typography.labelSmall,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            }
            matches[c.id].orEmpty().forEach { message ->
                Box(
                    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)
                        .clickable(onClickLabel = "打开匹配消息") {
                            swipedId = null
                            if (contacts) vm.restoreConversationCard(c.id)
                            openMessage(c, message)
                        }
                        .heightIn(min = 48.dp).padding(start = 80.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Text("${if (message.mine) "我" else message.speaker.ifBlank { c.name }} · ${directoryPreview(message)}",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onPrimaryContainer,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            HorizontalDivider(Modifier.padding(start = if (managing) 116.dp else 80.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .55f))
        }
    }
    DirectoryFilterBanner(filterMask, filtersCollapsed,
        collapse = { filtersCollapsed = it },
        remove = { bit -> filterMask = filterMask and bit.inv(); swipedId = null; resetPosition() },
        modifier = Modifier.align(Alignment.TopEnd).padding(top = 4.dp, end = 12.dp))
    }
    }
}

internal fun contactsByName(roles:List<Conversation>):List<Conversation> {
    val names = java.text.Collator.getInstance(java.util.Locale.SIMPLIFIED_CHINESE)
    return roles.sortedWith(compareBy<Conversation,String>(names) { it.name }.thenBy { it.id })
}

internal val directorySorts=linkedMapOf("original" to "原有顺序","created-new" to "创建时间 · 新到旧","created-old" to "创建时间 · 旧到新","recent-new" to "最近消息 · 新到旧","recent-old" to "最近消息 · 旧到新","name" to "名称")
internal fun conversationCreatedAt(c:Conversation)=c.createdAt.takeIf{it>0} ?: c.messages.minOfOrNull{it.time} ?: 0L
internal fun conversationRecentAt(c: Conversation, mode: String = c.mode): Long {
    val activeMode = directoryMode(c, mode)
    return c.messages.asSequence().filter {
        it.mode == activeMode && it.status !in setOf("withdrawn", "queued", "streaming", "context") && !it.taskPending
    }.maxOfOrNull { it.time } ?: conversationCreatedAt(c)
}

internal fun sortedConversations(rows: List<Conversation>, sort: String, mode: String? = null): List<Conversation> = when (sort) {
    "created-new"->rows.sortedByDescending(::conversationCreatedAt)
    "created-old"->rows.sortedBy(::conversationCreatedAt)
    "recent-new" -> rows.sortedByDescending { conversationRecentAt(it, mode ?: it.mode) }
    "recent-old" -> rows.sortedBy { conversationRecentAt(it, mode ?: it.mode) }
    "name"->rows.sortedBy{it.name.lowercase()}
    else->rows
}

internal data class UserMention(val owner:String,val conversation:String,val message:ChatMessage)
internal fun mentionsUser(m:ChatMessage,profile:UserProfile):Boolean {
    if(m.mine||m.taskPending||m.status !in setOf("complete","proactive"))return false
    if(m.mentionsUser)return true
    val names=(listOf("老师","我","用户","所有人","全体成员")+profile.name.takeIf{it.isNotBlank()}.orEmpty()).filter{it.isNotBlank()}.distinct()
    return names.any{Regex("@"+Regex.escape(it)+"(?=$|[\\s，。！？:：、])").containsMatchIn(m.text)}
}
internal fun userMentions(rows:List<Conversation>,profile:UserProfile)=rows.flatMap{c->c.messages.filter{mentionsUser(it,profile)}.map{UserMention(c.id,c.name,it)}}.sortedByDescending{it.message.time}
