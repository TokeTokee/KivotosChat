package com.mrfeng.kivotoschat

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val coverPalettes = linkedMapOf(
    "blue" to ("晴蓝" to listOf(Color(0xff183659), Color(0xff3d7397), Color(0xff8ebacc))),
    "violet" to ("暮紫" to listOf(Color(0xff342554), Color(0xff735990), Color(0xffc8a9bf))),
    "green" to ("竹青" to listOf(Color(0xff153d3f), Color(0xff407c73), Color(0xff9ac7a1)))
)

@Composable
private fun ContactImage(id: String, uri: Uri?, description: String?, modifier: Modifier, scale: ContentScale) {
    val context = LocalContext.current
    key(id, uri) {
        val bitmap by produceState<Bitmap?>(null) {
            value = withContext(Dispatchers.IO) {
                runCatching {
                    if (uri != null) readPreparedImage(context, uri, 1024)
                    else stickerFile(context, id)?.let { BitmapFactory.decodeFile(it.path) }
                }.getOrNull()
            }
        }
        bitmap?.let { Image(it.asImageBitmap(), description, modifier, contentScale = scale) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ContactProfilePage(
    vm: ChatViewModel, role: Conversation, modifier: Modifier = Modifier,
    back: () -> Unit, openMoments: () -> Unit, sendMessage: () -> Unit, roleSettings: () -> Unit
) {
    var editing by rememberSaveable(role.id) { mutableStateOf(false) }
    var avatar by rememberSaveable(role.id) { mutableStateOf(false) }
    var memoryOpen by rememberSaveable(role.id) { mutableStateOf(false) }
    if (memoryOpen) {
        androidx.activity.compose.BackHandler { memoryOpen = false }
        RoleMemoryReader(listOf(role), role.id, rooms=vm.conversations,linkedPhone=vm.linkedStoryHistory) { memoryOpen = false }
        return
    }
    val card = role.contactCard
    var editingAffinity by rememberSaveable(role.id) { mutableStateOf(false) }
    if (editingAffinity) AffinityEditor(vm, role.id) { editingAffinity = false }
    if (editing) ContactCardEditor(vm, role) { editing = false }
    if (avatar) AvatarDialog(vm, role) { avatar = false }
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(title = { Text("角色资料") },
                navigationIcon = { AppIconButton(UiGlyph.Back, "返回", onClick = back) },
                actions = { TextButton(onClick = { editing = true }) { Text("编辑资料") } })
        },
        bottomBar = {
            Surface(tonalElevation = 1.dp) {
                Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(openMoments, Modifier.weight(1f).heightIn(min = 48.dp)) { Text("动态") }
                    Button(sendMessage, Modifier.weight(1f).heightIn(min = 48.dp)) { Text("发消息") }
                }
            }
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            Box(Modifier.fillMaxWidth().height(230.dp)) {
                val colors = (coverPalettes[card.palette] ?: coverPalettes.getValue("blue")).second
                Box(Modifier.matchParentSize().background(Brush.linearGradient(colors)))
                ContactImage(card.coverId, null, null, Modifier.matchParentSize(), ContentScale.Crop)
                Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xc9000000)), startY = 125f)))
                Row(Modifier.align(Alignment.BottomStart).padding(20.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Surface(onClick = { avatar = true }, shape = androidx.compose.foundation.shape.CircleShape, color = Color.White) {
                        RoleAvatar(role.name, role.avatarId, Modifier.padding(2.dp).size(62.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(role.name, color = Color.White, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                        if (card.signature.isNotBlank()) Text(card.signature, color = Color.White.copy(alpha = .9f),
                            style = MaterialTheme.typography.bodyMedium, maxLines = 2)
                    }
                }
            }
            Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                if (card.introduction.isNotBlank()) AppGroup("简介") {
                    Text(card.introduction, Modifier.fillMaxWidth().padding(16.dp), style = MaterialTheme.typography.bodyLarge)
                }
                AppGroup("动态") {
                    val last = role.moments.lastOrNull()
                    AppRow("查看动态", last?.text?.ifBlank { "分享了一张图片" }?.take(58) ?: "还没有发布", glyph = UiGlyph.Cloud, onClick = openMoments)
                }
                AppGroup("角色") {
                    AppRow("角色记忆", "已启用 " + role.memories.count { it.enabled } + " 条", glyph = UiGlyph.Person) { memoryOpen = true }
                    HorizontalDivider()
                    AppRow("角色设定", glyph = UiGlyph.Person, onClick = roleSettings)
                    if (role.worldline.affinityEnabled) {
                        HorizontalDivider()
                        AppRow("好感", role.affinityScore?.let { "$it / 100 · ${affinityLevel(it)}" } ?: "未评分",
                            glyph = UiGlyph.Person) { editingAffinity = true }
                    }
                }
            }
        }
    }
}

@Composable
private fun ContactCardEditor(vm: ChatViewModel, role: Conversation, close: () -> Unit) {
    var signature by rememberSaveable { mutableStateOf(role.contactCard.signature) }
    var intro by rememberSaveable { mutableStateOf(role.contactCard.introduction) }
    var palette by rememberSaveable { mutableStateOf(role.contactCard.palette) }
    val initialAutomatic = rememberSaveable(role.id) { vm.automaticMomentsEnabled(role) }
    var automatic by rememberSaveable(role.id) { mutableStateOf(initialAutomatic) }
    var originalCover by rememberSaveable { mutableStateOf(role.contactCard.coverId) }
    var cover by rememberSaveable { mutableStateOf<Uri?>(null) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) cover = it }
    AlertDialog(onDismissRequest = { if (!saving) close() }, title = { Text("编辑资料") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(signature, { signature = it.take(100) }, Modifier.fillMaxWidth(), label = { Text("个性签名") })
                OutlinedTextField(intro, { intro = it.take(1200) }, Modifier.fillMaxWidth(), label = { Text("简介") }, minLines = 3)
                Text("资料背景", style = MaterialTheme.typography.titleSmall)
                if (originalCover.isNotBlank() || cover != null) {
                    ContactImage(originalCover, cover, "资料背景预览", Modifier.fillMaxWidth().height(100.dp), ContentScale.Crop)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    coverPalettes.forEach { (id, option) ->
                        FilterChip(palette == id, { palette = id; cover = null; originalCover = "" }, { Text(option.first) })
                    }
                }
                TextButton(onClick = { picker.launch(arrayOf("image/*")) }) { Text("从手机选择背景") }
                HorizontalDivider()
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("允许角色自动发动态")
                        Text("本机主动联系成功后可另写一条动态，每天最多一条。生成会调用模型。", style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(automatic, { automatic = it })
                }
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(enabled = !saving && !vm.busy, onClick = {
                saving = true
                vm.saveContactCard(role.id, ContactCard(signature, intro, originalCover, palette, automatic), cover, automatic != initialAutomatic) {
                    saving = false
                    if (it == null) close() else error = it
                }
            }) { Text(if (saving) "保存中…" else "保存") }
        }, dismissButton = { TextButton(enabled = !saving, onClick = close) { Text("取消") } })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RoleMomentsPage(
    vm: ChatViewModel, roles: List<Conversation>, worldline: String, author: Conversation?,
    modifier: Modifier = Modifier, back: (() -> Unit)? = null, openProfile: (String) -> Unit
) {
    val authors = remember(roles, worldline) { roles.filter { relationshipRole(it) && it.worldline.id == worldline } }
    var filter by rememberSaveable(worldline, author?.id) { mutableStateOf("all") }
    var query by rememberSaveable(worldline, author?.id) { mutableStateOf("") }
    var searching by rememberSaveable(worldline, author?.id) { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val listScope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    var previewId by rememberSaveable(worldline) { mutableStateOf<String?>(null) }
    val userPosts = if (author == null) vm.userMoments(worldline) else emptyList()
    val feed = remember(roles, worldline, author?.id, userPosts) {
        (momentFeed(roles, worldline, author?.id).map { (role, post) -> (role as Conversation?) to post } +
            userPosts.map { null to it }).sortedByDescending { it.second.time }
    }
    val visibleFeed = remember(feed, filter, query, vm.userProfile.visibleId) {
        feed.filter { (role, post) ->
            matchesMoment(post, role?.name ?: vm.userProfile.visibleId, filter, query, role == null)
        }
    }
    var choosing by rememberSaveable { mutableStateOf(false) }
    var plusMenu by remember { mutableStateOf(false) }
    var automaticSettings by rememberSaveable { mutableStateOf(false) }
    var momentSettings by rememberSaveable { mutableStateOf(false) }
    var composer by rememberSaveable { mutableStateOf<String?>(null) }

    var pendingDelete by remember { mutableStateOf<Pair<String, String>?>(null) }
    var editingId by rememberSaveable(worldline) { mutableStateOf<String?>(null) }
    var issue by remember { mutableStateOf("") }
    fun composeMoment() {
        if (author != null) composer = author.id else choosing = true
    }
    if (momentSettings) {
        MomentRulesPage(vm.momentRules, vm::saveMomentRules) { momentSettings=false }
        return
    }
    if (automaticSettings) {
        AutomaticMomentsManager(vm,authors,worldline) { automaticSettings=false }
        return
    }
    val showMenu: @Composable () -> Unit = {
        DropdownMenu(plusMenu,{plusMenu=false}) {
            if (author == null) DropdownMenuItem(text={Text("发我的动态")},onClick={plusMenu=false;composer=USER_MOMENT_OWNER})
            if (authors.isNotEmpty()) DropdownMenuItem(text={Text("以角色发布")},onClick={plusMenu=false;composeMoment()})
            DropdownMenuItem(text={Text("动态设置")},onClick={plusMenu=false;momentSettings=true})
            DropdownMenuItem(text={Text("角色自动发动态")},onClick={plusMenu=false;automaticSettings=true})
        }
    }
    if (choosing) AlertDialog(onDismissRequest = { choosing = false }, title = { Text("选择发布角色") },
        text = { LazyColumn(Modifier.heightIn(max = 320.dp)) {
            items(authors, key = { it.id }) { role ->
                AppRow(role.name, glyph = UiGlyph.Person, onClick = { choosing = false; composer = role.id })
            }
        } }, confirmButton = { TextButton(onClick = { choosing = false }) { Text("关闭") } })
    if (composer == USER_MOMENT_OWNER) MomentComposer(vm, null, worldline) { composer = null }
    else authors.firstOrNull { it.id == composer }?.let { role -> MomentComposer(vm, role, worldline) { composer = null } }
    pendingDelete?.let { (owner, id) ->
        AlertDialog(onDismissRequest = { pendingDelete = null }, title = { Text("删除这条动态？") },
            confirmButton = { TextButton(enabled = owner == USER_MOMENT_OWNER || !vm.busy, onClick = {
                val complete: (String?) -> Unit = { issue = it.orEmpty(); if (it == null) pendingDelete = null }
                if (owner == USER_MOMENT_OWNER) complete(vm.changeUserMoment(worldline, id, delete = true))
                else vm.changeRoleMoment(owner, id, delete = true, done = complete)
            }) { Text("删除") } }, dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("取消") } })
    }
    userPosts.firstOrNull { it.id == editingId }?.let { post ->
        var draft by rememberSaveable(post.id) { mutableStateOf(post.text) }
        var saveIssue by rememberSaveable(post.id) { mutableStateOf("") }
        AlertDialog(onDismissRequest = { editingId = null }, title = { Text("编辑我的动态") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(draft, { draft = it.take(1000) }, Modifier.fillMaxWidth(),
                    label = { Text("动态正文") }, minLines = 3, maxLines = 8)
                if (saveIssue.isNotBlank()) Text(saveIssue, color = MaterialTheme.colorScheme.error)
            }
        }, confirmButton = {
            TextButton(enabled = draft.isNotBlank() || post.imageId.isNotBlank(), onClick = {
                saveIssue = vm.editUserMoment(worldline, post.id, draft).orEmpty()
                if (saveIssue.isEmpty()) editingId = null
            }) { Text("保存修改") }
        }, dismissButton = { TextButton(onClick = { editingId = null }) { Text("取消") } })
    }
    previewId?.let { id ->
        Dialog(onDismissRequest = { previewId = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(color = androidx.compose.ui.graphics.Color.Black, modifier = Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                    ContactImage(id, null, "动态图片大图", Modifier.fillMaxSize().padding(12.dp)
                        .clickable(onClickLabel = "关闭大图") { previewId = null }, ContentScale.Fit)
                    Box(Modifier.align(Alignment.TopEnd)) {
                        CompositionLocalProvider(LocalContentColor provides androidx.compose.ui.graphics.Color.White) {
                            AppIconButton(UiGlyph.Close, "关闭大图") { previewId = null }
                        }
                    }
                }
            }
        }
    }
    Scaffold(modifier = modifier, topBar = {
        if (back != null) TopAppBar(title = { Text("${author?.name ?: "角色"}的动态") },
            navigationIcon = { AppIconButton(UiGlyph.Back, "返回", onClick = back) },
            actions = { Box {
                AppIconButton(UiGlyph.Plus,"动态菜单",authors.isNotEmpty()) { plusMenu=true }
                showMenu()
            } })
    }, floatingActionButton = {
        if (back == null) Box {
            SmallFloatingActionButton(onClick={plusMenu=true}, modifier=Modifier.semantics { contentDescription="动态菜单" }) {
                AppGlyph(UiGlyph.Plus)
            }
            showMenu()
        }
    }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), state = listState,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 80.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (author == null) item(key = "moment-filters") {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.foundation.lazy.LazyRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(listOf("all" to "全部", "mine" to "我的", "roles" to "角色", "saved" to "收藏"), key = { it.first }) { (id, title) ->
                        FilterChip(selected = filter == id, onClick = {
                            filter = id
                            listScope.launch { listState.scrollToItem(0) }
                        }, label = { Text(title, maxLines = 1) })
                    }
                    }
                    AppIconButton(if (searching) UiGlyph.Close else UiGlyph.Search, if (searching) "关闭动态搜索" else "搜索动态") {
                        searching = !searching
                        if (!searching) query = ""
                    }
                }
                if (searching) OutlinedTextField(query, { query = it.take(100) }, Modifier.fillMaxWidth(),
                    label = { Text("搜索正文或发布者") }, singleLine = true)
            }
            if (visibleFeed.isEmpty()) item {
                Column(Modifier.fillMaxWidth().padding(top = 68.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(when {
                        query.isNotBlank() -> "没有匹配的动态"
                        filter == "saved" -> "还没有收藏动态"
                        filter == "roles" -> "还没有角色动态"
                        else -> "还没有动态"
                    }, style = MaterialTheme.typography.titleMedium)
                    if (query.isBlank() && filter in setOf("all", "mine")) TextButton(onClick = {
                        if (author == null) composer = USER_MOMENT_OWNER else composeMoment()
                    }) { Text("发布第一条") }
                }
            }
            if (issue.isNotBlank()) item { Text(issue, color = MaterialTheme.colorScheme.error) }
            items(visibleFeed, key = { (role, post) -> "${role?.id ?: USER_MOMENT_OWNER}:${post.id}" }) { (role, post) ->
                val owner = role?.id ?: USER_MOMENT_OWNER
                val name = role?.name ?: vm.userProfile.visibleId
                val avatar = role?.avatarId ?: vm.userProfile.avatarId
                Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            RoleAvatar(name, avatar, Modifier.size(42.dp))
                            Column(Modifier.weight(1f)) {
                                if (author == null && role != null) TextButton(onClick = { openProfile(role.id) }, contentPadding = PaddingValues(0.dp)) {
                                    Text(name, style = MaterialTheme.typography.titleSmall)
                                } else Text(name, style = MaterialTheme.typography.titleSmall)
                                val time = remember(post.time) { SimpleDateFormat("MM/dd HH:mm", Locale.getDefault()).format(Date(post.time)) }
                                Text(time + if (post.editedAt > 0) " · 已编辑" else "", style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            var menu by remember { mutableStateOf(false) }
                            Box {
                                AppIconButton(UiGlyph.More, "动态操作", onClick = { menu = true })
                                DropdownMenu(menu, { menu = false }) {
                                    if (role == null) DropdownMenuItem(text = { Text("编辑正文") }, onClick = {
                                        menu = false
                                        editingId = post.id
                                    })
                                    DropdownMenuItem(text = { Text(if (post.saved) "取消收藏" else "收藏动态") },
                                        enabled = role == null || !vm.busy, onClick = {
                                            menu = false
                                            vm.toggleSavedMoment(worldline, owner, post.id) { issue = it.orEmpty() }
                                        })
                                    if (post.text.isNotBlank()) DropdownMenuItem(text = { Text("复制正文") }, onClick = {
                                        clipboard.setText(AnnotatedString(post.text)); menu = false
                                    })
                                    DropdownMenuItem(text = { Text("删除动态") }, onClick = { menu = false; pendingDelete = owner to post.id })
                                }
                            }
                        }
                        if (post.text.isNotBlank()) Text(post.text, style = MaterialTheme.typography.bodyLarge)
                        if (post.imageId.isNotBlank()) ContactImage(post.imageId, null, "动态图片",
                            Modifier.fillMaxWidth().heightIn(max = 320.dp).clickable(onClickLabel = "查看大图") {
                                previewId = post.imageId
                            }, ContentScale.Fit)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(enabled = role == null || !vm.busy, onClick = {
                                if (role == null) issue = vm.changeUserMoment(worldline, post.id).orEmpty()
                                else vm.changeRoleMoment(role.id, post.id) { issue = it.orEmpty() }
                            }) { Text(if (post.liked) "♥ 已赞" else "♡ 点赞") }
                        }
                        val likedBy = listOfNotNull(vm.userProfile.visibleId.takeIf { post.liked }) +
                            post.roleLikes.map { (id,name) -> authors.find { it.id == id }?.name ?: name }
                        if (likedBy.isNotEmpty() || post.comments.isNotEmpty() || post.roleComments.isNotEmpty()) HorizontalDivider()
                        if (likedBy.isNotEmpty()) Text("♥ " + likedBy.joinToString("、"),color=MaterialTheme.colorScheme.primary,
                            style=MaterialTheme.typography.labelLarge)
                        MomentComments(vm, worldline, owner, post, authors)
                    }
                }
            }
        }
    }
}

private data class MomentIdentity(val name: String, val avatar: String)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MomentComments(vm: ChatViewModel, line: String, owner: String, post: RoleMoment, authors: List<Conversation>) {
    val profile = vm.userProfile
    val clipboard = LocalClipboardManager.current
    val user = MomentIdentity(profile.visibleId, profile.avatarId)
    fun actor(comment: RoleMomentComment): MomentIdentity {
        val role = authors.firstOrNull { it.id == comment.roleId }
        return MomentIdentity(role?.name ?: comment.name, role?.avatarId.orEmpty())
    }
    var text by rememberSaveable { mutableStateOf("") }
    var targetIndex by rememberSaveable { mutableIntStateOf(-1) }
    var targetRole by rememberSaveable { mutableStateOf(false) }
    var requestFocus by remember { mutableIntStateOf(0) }
    var submitting by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val bringIntoView = remember { BringIntoViewRequester() }
    var focused by remember { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val target = when {
        targetRole -> post.roleComments.getOrNull(targetIndex)?.let(::actor)
        targetIndex in post.comments.indices -> user
        else -> null
    }
    LaunchedEffect(requestFocus) {
        if (requestFocus > 0) {
            focus.requestFocus()
            keyboard?.show()
            bringIntoView.bringIntoView()
        }
    }
    val ordered = remember(post.comments, post.roleComments, post.userCommentInfo) { momentCommentOrder(post) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    val hidden = (ordered.size - 4).coerceAtLeast(0)
    if (hidden > 0 && !expanded) TextButton(onClick = { expanded = true }) { Text("查看更早的 $hidden 条评论") }
    for (ref in if (expanded) ordered else ordered.takeLast(4)) {
        val comment = if (ref.role) post.roleComments[ref.index] else null
        val info = if (ref.role) null else post.userCommentInfo[ref.index]
        val sender = comment?.let(::actor) ?: user
        val recipient = if (comment?.replyToUser == true) user
            else info?.let { post.roleComments.getOrNull(it.targetRoleIndex)?.let(::actor) ?: user.takeIf { _ -> it.targetUserIndex in post.comments.indices } }
        val body = comment?.text ?: post.comments[ref.index]
        val time = comment?.time ?: info?.time ?: 0L
        Column(Modifier.fillMaxWidth().combinedClickable(
            onClickLabel = "回复 ${sender.name}",
            onClick = {
                if (!submitting) {
                    targetIndex = ref.index
                    targetRole = ref.role
                    requestFocus++
                }
            },
            onLongClickLabel = "复制评论",
            onLongClick = { clipboard.setText(AnnotatedString(body)) }
        ).padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                MomentIdentityLabel(sender, ref.role || profile.hasChatIdentity || recipient != null,
                    Modifier.weight(1f, fill = false))
                if (recipient != null) {
                    Text("回复", style = MaterialTheme.typography.labelMedium)
                    MomentIdentityLabel(recipient, true, Modifier.weight(1f, fill = false))
                }
                Text("：", style = MaterialTheme.typography.labelMedium)
                if (time > 0) {
                    Spacer(Modifier.weight(1f))
                    val stamp = remember(time) { SimpleDateFormat("MM/dd HH:mm", Locale.getDefault()).format(Date(time)) }
                    Text(stamp, maxLines = 1, style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text(body, style = MaterialTheme.typography.bodyMedium)
        }
    }
    if (expanded && hidden > 0) TextButton(onClick = { expanded = false }) { Text("收起早期评论") }
    if (post.pendingReplies.isNotEmpty()) Text("角色稍后回复", style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (target != null && text.isNotBlank()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("回复 ${target.name}", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
            TextButton(enabled = !submitting, onClick = { targetIndex = -1 }) { Text("取消回复") }
        }
    }
    OutlinedTextField(text, { if (!submitting) text = it.take(400) },
        Modifier.fillMaxWidth().bringIntoViewRequester(bringIntoView).focusRequester(focus)
            .onFocusChanged { focused = it.isFocused }, readOnly = submitting,
        placeholder = { Text(target?.let { "回复 ${it.name}" } ?: "说点什么吧...", maxLines = 1) },
        leadingIcon = { RoleAvatar(user.name, user.avatar, Modifier.size(22.dp), MaterialTheme.typography.labelSmall) },
        trailingIcon = {
            if (text.isNotBlank()) AppIconButton(UiGlyph.Send, "发送评论", enabled = !submitting) {
                submitting = true
                val ref = target?.let { MomentCommentKey(targetRole, targetIndex) }
                vm.commentOnMoment(line, owner, post.id, text, ref) { issue ->
                    submitting = false
                    error = issue.orEmpty()
                    if (issue == null) {
                        text = ""
                        targetIndex = -1
                        if (focused) {
                            focusManager.clearFocus()
                            keyboard?.hide()
                        }
                    }
                }
            } else if (target != null) AppIconButton(UiGlyph.Close, "取消回复", onClick = { targetIndex = -1 })
        }, maxLines = 3, shape = MaterialTheme.shapes.large,
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Sentences))
    if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun MomentIdentityLabel(person: MomentIdentity, showAvatar: Boolean, modifier: Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (showAvatar) RoleAvatar(person.name, person.avatar, Modifier.size(16.dp), MaterialTheme.typography.labelSmall)
        Text(person.name, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun MomentComposer(vm: ChatViewModel, role: Conversation?, worldline: String, close: () -> Unit) {
    var topic by rememberSaveable { mutableStateOf("") }
    var content by rememberSaveable { mutableStateOf("") }
    var image by rememberSaveable { mutableStateOf<Uri?>(null) }
    var drafting by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var issue by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) image = it }
    AlertDialog(onDismissRequest = { if (!saving) close() }, title = { Text(if (role == null) "发我的动态" else "以${role.name}发布") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (role != null) {
                OutlinedTextField(topic, { topic = it.take(300) }, Modifier.fillMaxWidth(), label = { Text("让角色写的主题（可选）") })
                TextButton(enabled = !drafting && !saving, onClick = {
                    drafting = true
                    issue = ""
                    scope.launch {
                        try { content = vm.draftRoleMoment(role.id, topic) }
                        catch (e: CancellationException) { throw e }
                        catch (e: Exception) { issue = friendlyApiError(e) }
                        finally { drafting = false }
                    }
                }) { Text(if (drafting) "正在写…" else "让角色写一条") }
                }
                OutlinedTextField(content, { content = it.take(1000) }, Modifier.fillMaxWidth(),
                    enabled = !drafting && !saving, label = { Text("动态正文") }, minLines = 3)
                if (image != null) ContactImage("", image, "待发布图片", Modifier.fillMaxWidth().height(140.dp), ContentScale.Fit)
                Row {
                    TextButton(onClick = { picker.launch(arrayOf("image/*")) }) { Text(if (image == null) "添加图片" else "更换图片") }
                    if (image != null) TextButton(onClick = { image = null }) { Text("移除图片") }
                }
                if (issue.isNotBlank()) Text(issue, color = MaterialTheme.colorScheme.error)
            }
        }, confirmButton = {
            TextButton(enabled = !drafting && !saving && (role == null || !vm.busy) && (content.isNotBlank() || image != null), onClick = {
                saving = true
                val complete: (String?) -> Unit = { saving = false; if (it == null) close() else issue = it }
                if (role == null) vm.publishUserMoment(worldline, content, image, complete)
                else vm.publishRoleMoment(role.id, content, image, complete)
            }) { Text(if (saving) "发布中…" else "发布") }
        }, dismissButton = { TextButton(enabled = !saving, onClick = close) { Text("取消") } })
}
