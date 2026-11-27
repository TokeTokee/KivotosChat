package com.mrfeng.kivotoschat

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.net.URI
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ApiSettings(
    store: ApiConfigStore, canActivate: Boolean, onActivated: (ApiConfig) -> Unit, onDismiss: () -> Unit,
    startSetup: Boolean = false, onFirstSaved: (() -> Unit)? = null
) {
    val scope = rememberCoroutineScope()
    // The list leaves composition while editing; retain its position across that child page.
    val profileListState = rememberLazyListState()
    var saved by remember { mutableStateOf<ApiProfiles?>(null) }
    var draft by remember { mutableStateOf<ApiProfile?>(null) }
    var original by remember { mutableStateOf<ApiProfile?>(null) }
    var problem by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var discard by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<ApiProfile?>(null) }
    // Keep the nested destination at the same level as the toolbar/back handler.
    var picking by remember { mutableStateOf<String?>(null) }

    fun edit(profile: ApiProfile) {
        picking = null
        discard = false
        deleting = null
        original = profile
        draft = profile
        problem = ""
    }

    fun leaveEditor() {
        picking = null
        discard = false
        draft = null
        original = null
        problem = ""
    }

    LaunchedEffect(store) {
        try {
            val profiles = store.loadProfiles()
            saved = profiles
            if (startSetup && profiles.profiles.isEmpty()) edit(newApiProfile())
        }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { problem = "无法读取加密配置。请返回后重试。" }
    }

    fun back() {
        when {
            picking != null -> picking = null
            discard -> discard = false
            deleting != null -> deleting = null
            working -> Unit
            draft == null -> onDismiss()
            draft != original -> discard = true
            else -> leaveEditor()
        }
    }
    fun save(next: ApiProfiles, closeEditor: Boolean = false, continueToChat: Boolean = false) {
        working = true; problem = ""
        scope.launch {
            try {
                store.saveProfiles(next)
                val changed = saved?.active != next.active
                saved = next
                if (changed) onActivated(next.active)
                if (closeEditor) leaveEditor()
                if (continueToChat) onFirstSaved?.invoke()
            } catch (e: CancellationException) { throw e }
            catch (e: IllegalArgumentException) { problem = e.message.orEmpty().ifBlank { "请检查配置。" } }
            catch (_: Exception) { problem = "加密配置保存失败，请重试。" }
            finally { working = false }
        }
    }

    BackHandler { back() }
    if (discard) AlertDialog(onDismissRequest = { if (discard) back() }, title = { Text("放弃未保存的修改？") },
        confirmButton = { TextButton(onClick = ::leaveEditor) { Text("放弃修改") } },
        dismissButton = { TextButton(onClick = { discard = false }) { Text("继续编辑") } })
    deleting?.let { profile ->
        AlertDialog(onDismissRequest = { if (deleting?.id == profile.id) back() }, title = { Text("删除「${profile.name}」？") },
            text = { Text("这会删除该配置和对应的本机密钥。") },
            confirmButton = { TextButton(onClick = {
                deleting = null
                saved?.let { save(it.copy(profiles = it.profiles.filter { row -> row.id != profile.id })) }
            }) { Text("删除") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("取消") } })
    }
    Scaffold(modifier = Modifier.fillMaxSize().imePadding(), topBar = {
        TopAppBar(title = { Text(when {
            draft == null -> "模型与 API"
            saved?.profiles?.isEmpty() == true -> "配置聊天模型"
            else -> "编辑模型配置"
        }) },
            navigationIcon = { AppIconButton(UiGlyph.Back, "返回", enabled = !working, onClick = ::back) })
    }) { padding ->
        val current = draft
        val profiles = saved
        if (current != null && profiles != null) {
            val affectsActive = current.id == profiles.activeId || profiles.profiles.isEmpty()
            key(current.id) {
                ApiProfileEditor(current, { draft = it; problem = "" }, problem, working,
                    !affectsActive || canActivate, profiles.profiles.isEmpty(), onFirstSaved != null, Modifier.padding(padding),
                    picking = picking, onPickingChange = { target ->
                        // A model-list request may finish while discard confirmation is open.
                        if (target == null || (!discard && draft?.id == current.id)) picking = target
                    }, onPickerBack = {
                        // A late/repeated dialog dismissal must not pop the editor underneath.
                        if (draft?.id == current.id && picking != null) back()
                    }) { continueToChat ->
                    val normalized = current.copy(name = current.name.trim(), config = current.config.copy(
                        baseUrl = current.config.baseUrl.trim(), apiKey = current.config.apiKey.trim(),
                        model = current.config.model.trim(), intentModel = current.config.intentModel.trim()
                    ))
                    val rows = if (profiles.profiles.any { it.id == current.id })
                        profiles.profiles.map { if (it.id == current.id) normalized else it }
                    else profiles.profiles + normalized
                    save(ApiProfiles(profiles.activeId.ifBlank { current.id }, rows), closeEditor = true, continueToChat = continueToChat)
                }
            }
        } else {
            LazyColumn(Modifier.fillMaxSize().padding(padding), state = profileListState,
                contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item {
                    Text("默认聊天模型", style = MaterialTheme.typography.titleMedium)
                    ApiHelp("默认模型如何生效", "这里设置手机端默认配置。会话中选择的其他聊天后端可在会话设置里管理。")
                }
                if (profiles == null && problem.isBlank()) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                if (problem.isNotBlank()) item { Text(problem, color = MaterialTheme.colorScheme.error) }
                if (profiles != null) {
                    if (!canActivate) item { Text("有聊天请求或待发送消息，处理完后可切换默认配置。") }
                    if (profiles.profiles.isEmpty()) item { Text("还没有模型配置。新增后即可使用。") }
                    items(profiles.profiles, key = { it.id }) { profile ->
                        val active = profile.id == profiles.activeId
                        ElevatedCard(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    AppGlyph(UiGlyph.Cloud)
                                    Text(profile.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                                    if (active) Text("默认", color = MaterialTheme.colorScheme.primary,
                                        style = MaterialTheme.typography.labelLarge)
                                }
                                val host = runCatching { URI(profile.config.baseUrl).host }.getOrNull().orEmpty()
                                Text(listOfNotNull(profile.config.model, host.ifBlank { null }).joinToString(" · "),
                                    maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                if (profile.config.intentModel.isNotBlank()) Text("任务识别 · ${profile.config.intentModel}",
                                    maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    if (!active) TextButton(enabled = canActivate && !working,
                                        onClick = { save(profiles.copy(activeId = profile.id)) }) { Text("设为默认") }
                                    TextButton(enabled = !working, onClick = { edit(profile) }) { Text("编辑") }
                                    if (!active) TextButton(enabled = !working, onClick = { deleting = profile }) { Text("删除") }
                                }
                            }
                        }
                    }
                    item {
                        Button(enabled = profiles.profiles.size < 20 && !working, onClick = { edit(newApiProfile()) }) {
                            Text(if (profiles.profiles.isEmpty()) "开始配置" else "新增模型配置")
                        }
                    }
                }
            }
        }
    }
}

private fun newApiProfile() = ApiProfile(UUID.randomUUID().toString(), "自定义服务商", ApiConfig())

@Composable
private fun ApiProfileEditor(profile: ApiProfile, onChange: (ApiProfile) -> Unit, saveProblem: String,
                             saving: Boolean, canSave: Boolean, firstProfile: Boolean, canContinue: Boolean,
                             modifier: Modifier, picking: String?, onPickingChange: (String?) -> Unit,
                             onPickerBack: () -> Unit, onSave: (Boolean) -> Unit) {
    val config = profile.config
    val scope = rememberCoroutineScope()
    var reveal by remember { mutableStateOf(false) }
    var advanced by rememberSaveable { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf("") }
    var testedConfig by remember { mutableStateOf<ApiConfig?>(null) }
    var models by remember { mutableStateOf<List<String>?>(null) }
    var credentialAddress by remember { mutableStateOf(config.baseUrl) }
    val control = remember { ReplyControl() }
    DisposableEffect(Unit) { onDispose { control.stop() } }
    val enabled = !working && !saving
    val ready = config.baseUrl.isNotBlank() && config.model.isNotBlank()
    val canCommit = enabled && canSave && ready && profile.name.isNotBlank()
    fun update(next: ApiConfig) {
        if (next.baseUrl != config.baseUrl || next.apiKey != config.apiKey) models = null
        result = ""
        onChange(profile.copy(config = next))
    }
    fun check(progress: String, block: suspend (ApiConfig) -> String) {
        working = true; result = progress
        val snapshot = config.copy(baseUrl = config.baseUrl.trim(), apiKey = config.apiKey.trim(),
            model = config.model.trim(), intentModel = config.intentModel.trim())
        scope.launch {
            try { result = block(snapshot) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { result = apiConnectionDiagnostic(e) }
            finally { working = false }
        }
    }

    picking?.let { target ->
        var filter by remember(target) { mutableStateOf("") }
        AlertDialog(onDismissRequest = onPickerBack, title = { Text("选择${target}") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(filter, { filter = it }, label = { Text("搜索模型 ID") }, singleLine = true)
                val rows = models.orEmpty().filter { it.contains(filter.trim(), ignoreCase = true) }
                if (rows.isEmpty()) Text("没有匹配模型，可返回手动填写。")
                LazyColumn(Modifier.heightIn(max = 280.dp)) {
                    items(rows, key = { it }) { id ->
                        TextButton(onClick = {
                            update(if (target == "聊天模型") config.copy(model = id) else config.copy(intentModel = id))
                            onPickingChange(null)
                        }) { Text(id) }
                    }
                }
            } }, confirmButton = { TextButton(onClick = onPickerBack) { Text("返回编辑") } })
    }
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(if (firstProfile) "1. 选择服务商" else "连接", style = MaterialTheme.typography.titleLarge)
        ApiHelp("填写帮助", "可使用 DeepSeek 预设，或填写服务商的 HTTPS 地址与 API Key。地址请保留服务商提供的路径，例如 /v1；聊天模型 ID 也可手动填写。")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(enabled = enabled, onClick = {
                val address = "https://api.deepseek.com"
                val next = config.copy(baseUrl = address,
                    apiKey = if (sameApiOrigin(credentialAddress, address)) config.apiKey else "",
                    model = "deepseek-v4-pro", intentModel = "deepseek-flash", compatibilityMode = false)
                models = null; result = ""; reveal = false
                credentialAddress = address
                val name = profile.name.takeUnless { it.isBlank() || it == "自定义服务商" } ?: "DeepSeek"
                onChange(profile.copy(name = name, config = next))
            }) { Text("DeepSeek 预设") }
        }
        if (!firstProfile || advanced) OutlinedTextField(profile.name, { onChange(profile.copy(name = it.take(40))) }, Modifier.fillMaxWidth(),
            label = { Text("配置名称") }, enabled = enabled, singleLine = true)
        val appContext = androidx.compose.ui.platform.LocalContext.current
        val networkPrefs = remember { appContext.getSharedPreferences("model-network", 0) }
        var savedProxy by remember { mutableStateOf(networkPrefs.getString("http-proxy", "").orEmpty()) }
        var proxyDraft by remember { mutableStateOf(savedProxy) }
        var proxyError by remember { mutableStateOf("") }
        var mode by remember { mutableStateOf(savedModelRoute(networkPrefs)) }
        fun route(): String {
            if (mode == ModelRoute.MANUAL) return "手动 HTTP 代理 · $savedProxy"
            if (mode == ModelRoute.DIRECT) return "直连（忽略 HTTP 代理，仍遵循系统 VPN 路由）"
            val cm=appContext.getSystemService(android.net.ConnectivityManager::class.java)
            val caps=cm?.getNetworkCapabilities(cm.activeNetwork)
            val vpn=caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)==true
            return listOfNotNull(if(vpn) "系统 VPN" else "系统默认网络", if(cm?.defaultProxy!=null) "系统代理" else null).joinToString(" · ")
        }
        var routeInfo by remember { mutableStateOf(route()) }
        Text("支持 OpenAI 兼容的 Chat Completions 接口，按供应商要求填写根地址和模型 ID。")
        TextButton(onClick={routeInfo=route()}){ Text("模型网络 · $routeInfo（刷新）") }
        fun applyRoute(next: ModelRoute) {
            val address = proxyDraft.trim()
            if (runCatching { saveModelRoute(networkPrefs,next,address) }.isFailure) {
                proxyError = "请输入有效的 HTTP 或混合代理地址，例如 127.0.0.1:7890。"
                return
            }
            mode = next
            savedProxy = if (next == ModelRoute.MANUAL) address else ""
            proxyDraft = savedProxy
            proxyError = ""; testedConfig = null; models = null; result = ""; routeInfo = route()
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(enabled=enabled,onClick={applyRoute(ModelRoute.SYSTEM)}) { Text("跟随系统 / VPN") }
            OutlinedButton(enabled=enabled,onClick={applyRoute(ModelRoute.DIRECT)}) { Text("关闭 HTTP 代理") }
        }
        Text("以上两项会立即清除手动端口。使用智能分流时，请在 VPN 客户端把本应用和中转站域名加入代理范围。")
        OutlinedTextField(proxyDraft, { proxyDraft = it; proxyError = "" }, Modifier.fillMaxWidth(),
            singleLine = true, label = { Text("手动 HTTP 代理地址") }, placeholder = { Text("127.0.0.1:端口") })
        TextButton(enabled=enabled && proxyDraft.isNotBlank(), onClick={applyRoute(ModelRoute.MANUAL)}) { Text("启用手动代理") }
        runCatching { completionEndpoint(config.baseUrl) }.getOrNull()?.let {
            Text("聊天请求地址 · $it", style=MaterialTheme.typography.bodySmall)
            if (URI(it).rawPath == "/v1/chat/completions") Text("若供应商使用不含 /v1 的地址，可直接填写完整的 /chat/completions 地址。",style=MaterialTheme.typography.bodySmall)
        }
        if (proxyError.isNotEmpty()) Text(proxyError, color = MaterialTheme.colorScheme.error)
        OutlinedTextField(config.baseUrl, {
            val newOrigin = runCatching { completionEndpoint(it) }.getOrNull()
            val clearKey = newOrigin != null && config.apiKey.isNotBlank() &&
                credentialAddress.isNotBlank() && !sameApiOrigin(credentialAddress, it)
            if (newOrigin != null) credentialAddress = it
            update(config.copy(baseUrl = it, apiKey = if (clearKey) "" else config.apiKey))
            if (clearKey) { reveal = false; result = "服务商地址已变更，请填写新服务商的密钥。" }
        }, Modifier.fillMaxWidth(), label = { Text("HTTPS 接口地址") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), enabled = enabled, singleLine = true)
        OutlinedTextField(config.apiKey, {
            credentialAddress = config.baseUrl
            update(config.copy(apiKey = it))
        }, Modifier.fillMaxWidth(),
            label = { Text("API Key") }, trailingIcon = {
                TextButton(onClick = { reveal = !reveal }) { Text(if (reveal) "隐藏" else "显示") }
            }, visualTransformation = if (reveal) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), enabled = enabled, singleLine = true)
        HorizontalDivider()
        Text(if (firstProfile) "2. 选择聊天模型" else "模型", style = MaterialTheme.typography.titleLarge)
        OutlinedButton(enabled = enabled && config.baseUrl.isNotBlank(), onClick = {
            check("正在读取模型列表…") { snapshot ->
                val loaded = fetchChatModels(snapshot)
                models = loaded
                if (loaded.isNotEmpty()) onPickingChange("聊天模型")
                if (loaded.isEmpty()) "服务商未列出模型，可以手动填写。" else "已读取 ${loaded.size} 个模型，未调用生成。"
            }
        }) { Text("获取模型列表") }
        OutlinedTextField(config.model, { update(config.copy(model = it.take(200))) }, Modifier.fillMaxWidth(),
            label = { Text("聊天模型 ID") }, trailingIcon = {
                if (!models.isNullOrEmpty()) TextButton(enabled = enabled, onClick = { onPickingChange("聊天模型") }) { Text("选择") }
            }, enabled = enabled, singleLine = true)
        if (!firstProfile || advanced) OutlinedTextField(config.intentModel, { update(config.copy(intentModel = it.take(200))) }, Modifier.fillMaxWidth(),
            label = { Text("快速任务识别模型（可选）") }, trailingIcon = {
                if (!models.isNullOrEmpty()) TextButton(enabled = enabled, onClick = { onPickingChange("任务识别模型") }) { Text("选择") }
            }, enabled = enabled, singleLine = true)
        TextButton(onClick = { advanced = !advanced }) { Text(if (advanced) "收起高级选项" else "高级选项") }
        if (advanced) {
            ApiToggle("流式回复", "逐段显示模型返回的文字。", config.streaming, enabled) { update(config.copy(streaming = it)) }
            ApiToggle("兼容模式", "只发送基础聊天字段。遇到接口拒绝额外参数时可打开。",
                config.compatibilityMode, enabled) { update(config.copy(compatibilityMode = it)) }
        }
        HorizontalDivider()
        Text(if (firstProfile) "3. 试连并开始聊天" else "连接诊断", style = MaterialTheme.typography.titleLarge)
        Text("试连会发送测试消息，可能产生费用。", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        ApiHelp("试连与保存说明", "获取模型列表不会调用生成。聊天试连用于检查文本回复；任务识别测试用于检查返回格式。试连通过后再保存配置，也可以直接保存。")
        OutlinedButton(enabled = enabled && ready, onClick = {
            check("正在测试聊天模型…") {
                val reply = generateReply(it, listOf(ApiMessage("user", "Reply with OK only.")), control) {}
                require(reply.isNotBlank()) { "接口未返回可用的文本回复。" }
                testedConfig = config
                "试连成功，聊天模型已返回文本。"
            }
        }) { Text(if (testedConfig == config) "重新试连" else "试连聊天模型") }
        if (!firstProfile || advanced) OutlinedButton(enabled = enabled && config.baseUrl.isNotBlank() && config.intentModel.isNotBlank(), onClick = {
            check("正在测试任务识别模型…") {
                val sample = Conversation(name = "测试助手", persona = "", mode = "dialogue", fileAssistantEnabled = true)
                val intent = generateTaskIntent(it.copy(model = it.intentModel, streaming = false), sample,
                    "在电脑上创建一个 txt 并写下今天的计划", control)
                if (intent.kind == "computer_files") "任务识别通过，已识别为电脑文件任务。"
                else "模型返回有效格式，识别类型为 ${intent.kind}，预期为电脑文件任务。"
            }
        }) { Text("实测任务识别") }
        if (working || saving) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (result.isNotBlank()) Text(result)
        if (saveProblem.isNotBlank()) Text(saveProblem, color = MaterialTheme.colorScheme.error)
        if (!canSave) Text("当前聊天或待发送消息处理完成后，可以更新默认模型。")
        if (firstProfile && canContinue) {
            Button(enabled = canCommit && testedConfig == config, onClick = { onSave(true) }) { Text("保存并开始聊天") }
            if (testedConfig != config) TextButton(enabled = canCommit, onClick = { onSave(true) }) { Text("跳过试连并保存") }
        } else Button(enabled = canCommit, onClick = { onSave(false) }) { Text("保存配置") }
    }
}

@Composable
private fun ApiHelp(title: String, detail: String) {
    var expanded by rememberSaveable(title) { mutableStateOf(false) }
    Column {
        TextButton(onClick = { expanded = !expanded }) {
            AppGlyph(if (expanded) UiGlyph.ArrowDown else UiGlyph.Chevron)
            Spacer(Modifier.width(6.dp))
            Text(if (expanded) "收起$title" else title)
        }
        if (expanded) Text(detail, Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun sameApiOrigin(a: String, b: String): Boolean = runCatching {
    val first = URI(completionEndpoint(a)); val second = URI(completionEndpoint(b))
    first.host.equals(second.host, ignoreCase = true) &&
        (if (first.port == -1) 443 else first.port) == (if (second.port == -1) 443 else second.port)
}.getOrDefault(false)

@Composable
private fun ApiToggle(title: String, description: String, checked: Boolean, enabled: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title)
            Text(description, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked, change, enabled = enabled)
    }
}
