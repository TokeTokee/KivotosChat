package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.json.JSONObject

private data class AssistantProbeUi(
    val ok: Boolean? = null,
    val testing: Boolean = false,
    val summary: String = "未检测",
    val detail: String = "",
    val latencyMs: Long? = null,
)

@Composable
internal fun AssistantCenterScreen(
    vm: ChatViewModel,
    owner: String,
    close: () -> Unit,
    openRoute: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val advStore = remember(context) { WifiAdvancedBackendStore(context) }
    val c = vm.conversations.firstOrNull { it.id == owner } ?: return

    var advCfg by remember { mutableStateOf(advStore.load()) }
    var wifiKind by remember { mutableStateOf(advCfg.activeKind) }
    var wifiMode by remember { mutableStateOf(advCfg.mode) }
    var hostInput by remember(wifiKind) { mutableStateOf(advCfg.hostFor(wifiKind)) }
    var portInput by remember(wifiKind) { mutableStateOf(advCfg.portFor(wifiKind).toString()) }
    var tokenInput by remember(wifiKind) { mutableStateOf(advCfg.tokenFor(wifiKind)) }
    var modelInput by remember(wifiKind) { mutableStateOf(advCfg.modelFor(wifiKind)) }
    var autoFallback by remember { mutableStateOf(advCfg.autoFallback) }
    var advModels by remember(wifiKind) { mutableStateOf<List<String>>(emptyList()) }

    var wifiProbe by remember { mutableStateOf(AssistantProbeUi()) }
    var openClawServerProbe by remember { mutableStateOf(AssistantProbeUi()) }
    var hermesServerProbe by remember { mutableStateOf(AssistantProbeUi()) }
    var wifiOpenClawProbe by remember { mutableStateOf(AssistantProbeUi()) }
    var wifiHermesProbe by remember { mutableStateOf(AssistantProbeUi()) }
    var testingAll by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }

    fun currentAdvDraft(): WifiAdvancedConfig {
        val port = portInput.toIntOrNull()?.coerceIn(1, 65535) ?: if (wifiKind == "hermes") 8642 else 18789
        return if (wifiKind == "hermes") {
            advCfg.copy(
                activeKind = wifiKind,
                mode = wifiMode,
                hermesHost = hostInput.trim(),
                hermesPort = port,
                hermesToken = tokenInput.trim(),
                hermesModel = modelInput.trim(),
                autoFallback = autoFallback,
            )
        } else {
            advCfg.copy(
                activeKind = wifiKind,
                mode = wifiMode,
                openclawHost = hostInput.trim(),
                openclawPort = port,
                openclawToken = tokenInput.trim(),
                openclawModel = modelInput.trim(),
                autoFallback = autoFallback,
            )
        }
    }

    fun persistAdv(): WifiAdvancedConfig {
        val next = currentAdvDraft()
        advStore.save(next)
        advCfg = next
        return next
    }

    suspend fun testWifiFileAssistant() {
        wifiProbe = AssistantProbeUi(testing = true, summary = "测试中…")
        val t0 = System.currentTimeMillis()
        try {
            val s = vm.deviceSyncSettings
            if (s.tier < 2 || s.code.isBlank()) {
                wifiProbe = AssistantProbeUi(
                    ok = false,
                    summary = "未配对电脑",
                    detail = "本机文件整理已可用；若要同 Wi-Fi 互联电脑共享工作区，请先到「设置 → 设备同步」选择 Plus/Pro 并配对。",
                    latencyMs = System.currentTimeMillis() - t0,
                )
                return
            }
            val msg = vm.diagnoseWifiLink()
            val ms = System.currentTimeMillis() - t0
            val healthy = msg.contains("正常") || msg.contains("已连接") || msg.contains("可用") || msg.contains("在线")
            wifiProbe = AssistantProbeUi(
                ok = healthy,
                summary = if (healthy) "局域网已连通" else "需检查连接",
                detail = msg,
                latencyMs = ms,
            )
        } catch (e: Exception) {
            wifiProbe = AssistantProbeUi(
                ok = false,
                summary = "连接失败",
                detail = e.message ?: "无法连接配对电脑",
                latencyMs = System.currentTimeMillis() - t0,
            )
        }
    }

    suspend fun connectWifiFileAssistant() {
        wifiProbe = AssistantProbeUi(testing = true, summary = "请求连接中…")
        val t0 = System.currentTimeMillis()
        try {
            val s = vm.deviceSyncSettings
            if (s.tier < 2 || s.code.isBlank()) {
                notice = "请先在「设置 → 设备同步」选择 Plus/Pro 并配对电脑。"
                wifiProbe = AssistantProbeUi(ok = false, summary = "待配对", detail = notice, latencyMs = System.currentTimeMillis() - t0)
                return
            }
            val found = vm.requestWifiReconnect()
            val ms = System.currentTimeMillis() - t0
            wifiProbe = AssistantProbeUi(
                ok = found.first,
                summary = if (found.first) "已连接电脑" else "未发现电脑",
                detail = found.second,
                latencyMs = ms,
            )
        } catch (e: Exception) {
            wifiProbe = AssistantProbeUi(ok = false, summary = "请求连接失败", detail = e.message.orEmpty(), latencyMs = System.currentTimeMillis() - t0)
        }
    }

    suspend fun testOpenClawServer() {
        openClawServerProbe = AssistantProbeUi(testing = true, summary = "测试中…")
        val t0 = System.currentTimeMillis()
        try {
            if (vm.deviceSyncSettings.tier < 3) {
                openClawServerProbe = AssistantProbeUi(
                    ok = false,
                    summary = "需要 Pro 服务器档",
                    detail = "OpenClaw（服务器）经 HTTPS 服务器跨网络转发；同一 Wi-Fi 下可直接用下方「Wi-Fi 版 OpenClaw」。",
                    latencyMs = System.currentTimeMillis() - t0,
                )
                return
            }
            val check = checkOpenClawChat(vm.openClawStore.loadHost())
            val ms = System.currentTimeMillis() - t0
            openClawServerProbe = AssistantProbeUi(
                ok = check.available,
                summary = if (check.available) "服务器已连通" else "服务器未连通",
                detail = check.reason.ifBlank { "OpenClaw（服务器）网关就绪，跨网络可用。" },
                latencyMs = ms,
            )
        } catch (e: Exception) {
            openClawServerProbe = AssistantProbeUi(
                ok = false,
                summary = "连接失败",
                detail = e.message ?: "请检查 OpenClaw（服务器）网关地址与令牌",
                latencyMs = System.currentTimeMillis() - t0,
            )
        }
    }

    suspend fun testHermesServer() {
        hermesServerProbe = AssistantProbeUi(testing = true, summary = "测试中…")
        val t0 = System.currentTimeMillis()
        try {
            if (vm.deviceSyncSettings.tier < 3) {
                hermesServerProbe = AssistantProbeUi(
                    ok = false,
                    summary = "需要 Pro 服务器档",
                    detail = "Hermes（服务器）经中转服务器跨网络转发；同一 Wi-Fi 下可直接用下方「Wi-Fi 版 Hermes」。",
                    latencyMs = System.currentTimeMillis() - t0,
                )
                return
            }
            val check = checkHermesChat(vm.cloudConfig.copy(), owner)
            val ms = System.currentTimeMillis() - t0
            hermesServerProbe = AssistantProbeUi(
                ok = check.available,
                summary = if (check.available) "服务器已连通" else "工作节点未就绪",
                detail = check.reason.ifBlank { "Hermes（服务器）中转与工作节点均在线。" },
                latencyMs = ms,
            )
        } catch (e: Exception) {
            hermesServerProbe = AssistantProbeUi(
                ok = false,
                summary = "连接失败",
                detail = e.message ?: "请检查 Pro 中转服务器配置",
                latencyMs = System.currentTimeMillis() - t0,
            )
        }
    }

    suspend fun connectHermesServer() {
        if (vm.deviceSyncSettings.tier < 3) {
            notice = "Hermes（服务器）需要 Pro 档；若在同一 Wi-Fi 下，推荐使用下方「Wi-Fi 版 Hermes」。"
            return
        }
        hermesServerProbe = AssistantProbeUi(testing = true, summary = "请求连接中…")
        val t0 = System.currentTimeMillis()
        try {
            val check = checkHermesChat(vm.cloudConfig.copy(), owner)
            if (check.available) {
                hermesServerProbe = AssistantProbeUi(ok = true, summary = "服务器已连通", detail = "已连接到 Hermes（服务器）。", latencyMs = System.currentTimeMillis() - t0)
            } else {
                val res = hermesRpc(vm.cloudConfig.copy(), JSONObject().put("action", "hermes-pair").put("thread", owner))
                val code = res.optString("code")
                hermesServerProbe = AssistantProbeUi(
                    ok = false,
                    summary = if (code.isNotBlank()) "已生成配对码" else "等待电脑接入",
                    detail = if (code.isNotBlank()) "请在电脑端 Hermes 输入配对码：$code，随后再点「测试连接」。" else check.reason,
                    latencyMs = System.currentTimeMillis() - t0,
                )
            }
        } catch (e: Exception) {
            hermesServerProbe = AssistantProbeUi(ok = false, summary = "请求连接失败", detail = e.message.orEmpty(), latencyMs = System.currentTimeMillis() - t0)
        }
    }

    suspend fun testWifiAdvanced(kind: String) {
        val cfg = if (kind == wifiKind) persistAdv() else advCfg
        if (kind == "openclaw") wifiOpenClawProbe = AssistantProbeUi(testing = true, summary = "测试中…")
        else wifiHermesProbe = AssistantProbeUi(testing = true, summary = "测试中…")
        val res = vm.testWifiAdvanced(cfg, kind)
        val ui = AssistantProbeUi(ok = res.ok, summary = res.summary, detail = res.detail, latencyMs = res.latencyMs)
        if (kind == "openclaw") wifiOpenClawProbe = ui else wifiHermesProbe = ui
        if (kind == wifiKind && res.models.isNotEmpty()) {
            advModels = res.models
            if (modelInput.isBlank()) modelInput = res.models.first()
        }
    }

    suspend fun connectWifiAdvanced(kind: String) {
        val cfg = if (kind == wifiKind) persistAdv() else advCfg
        if (kind == "openclaw") wifiOpenClawProbe = AssistantProbeUi(testing = true, summary = "请求连接中…")
        else wifiHermesProbe = AssistantProbeUi(testing = true, summary = "请求连接中…")
        val res = vm.connectWifiAdvanced(advStore, cfg, kind)
        val ui = AssistantProbeUi(ok = res.ok, summary = res.summary, detail = res.detail, latencyMs = res.latencyMs)
        if (kind == "openclaw") wifiOpenClawProbe = ui else wifiHermesProbe = ui
        if (kind == wifiKind) {
            advCfg = advStore.load()
            if (res.models.isNotEmpty()) advModels = res.models
            modelInput = advCfg.modelFor(kind)
        }
        if (res.ok) notice = "Wi-Fi 版 ${if (kind == "hermes") "Hermes" else "OpenClaw"} 已连接就绪。"
    }

    val currentChatBackend = vm.preferredChatBackend(owner)
    val currentFileBackend = vm.fileBackendSetting(owner)
    val defaultFileBackend = vm.fileBackendSetting()
    val colors = MaterialTheme.colorScheme

    @Composable
    fun StatusBadge(label: String, ui: AssistantProbeUi) {
        val bg = when {
            ui.testing -> colors.tertiaryContainer
            ui.ok == true -> colors.primaryContainer
            ui.ok == false -> colors.errorContainer
            else -> colors.surfaceVariant
        }
        val fg = when {
            ui.testing -> colors.onTertiaryContainer
            ui.ok == true -> colors.onPrimaryContainer
            ui.ok == false -> colors.onErrorContainer
            else -> colors.onSurfaceVariant
        }
        Surface(color = bg, contentColor = fg, shape = RoundedCornerShape(999.dp)) {
            Text(
                "$label · ${ui.summary}" + (ui.latencyMs?.let { " ${it}ms" } ?: ""),
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }

    TaskPage("助手与后端中心", close) {
        ElevatedCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f)) {
                        Text(c.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text("统一管理本会话后端、服务器版与同 Wi-Fi 直连助手", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                    Button(
                        enabled = !testingAll,
                        onClick = {
                            testingAll = true
                            scope.launch {
                                try {
                                    coroutineScope {
                                        val j1 = async { testWifiFileAssistant() }
                                        val j2 = async { testOpenClawServer() }
                                        val j3 = async { testHermesServer() }
                                        val j4 = async { testWifiAdvanced("openclaw") }
                                        val j5 = async { testWifiAdvanced("hermes") }
                                        j1.await(); j2.await(); j3.await(); j4.await(); j5.await()
                                    }
                                } finally { testingAll = false }
                            }
                        }
                    ) { Text(if (testingAll) "检测中…" else "一键全检") }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatusBadge("Wi-Fi 文件助手", wifiProbe)
                    StatusBadge("OpenClaw（服务器）", openClawServerProbe)
                    StatusBadge("Hermes（服务器）", hermesServerProbe)
                    StatusBadge("Wi-Fi 版 OpenClaw", wifiOpenClawProbe)
                    StatusBadge("Wi-Fi 版 Hermes", wifiHermesProbe)
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("助手离线或离开 Wi-Fi 时自动回落普通聊天模型", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    Switch(checked = autoFallback, onCheckedChange = {
                        autoFallback = it
                        persistAdv()
                    })
                }
                if (notice.isNotBlank()) Text(notice, style = MaterialTheme.typography.bodySmall, color = colors.primary)
            }
        }

        ToolSection("本会话后端选择", "切换本会话聊天与文件助手使用的后端") {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("启用本会话的文件助手", Modifier.weight(1f))
                Switch(checked = c.fileAssistantEnabled, onCheckedChange = { enabled ->
                    vm.setAssistantRecognition(owner, enabled, if (enabled) c.quickTaskRecognition else false) {}
                })
            }
            if (c.fileAssistantEnabled) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("快速识别文字制作任务", Modifier.weight(1f))
                    Switch(checked = c.quickTaskRecognition, onCheckedChange = { quick ->
                        vm.setAssistantRecognition(owner, true, quick) {}
                    })
                }
            }
            HorizontalDivider()
            Text("本会话聊天后端", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val chatChoices = listOf(
                    ConversationBackend.Api to "普通聊天 API",
                    ConversationBackend.WifiOpenClaw to "Wi-Fi 版 OpenClaw",
                    ConversationBackend.WifiHermes to "Wi-Fi 版 Hermes",
                    ConversationBackend.OpenClaw to "OpenClaw（服务器）",
                    ConversationBackend.Hermes to "Hermes（服务器）",
                )
                for ((backend, label) in chatChoices) {
                    val locked = (backend == ConversationBackend.OpenClaw || backend == ConversationBackend.Hermes) && vm.deviceSyncSettings.tier < 3
                    FilterChip(
                        selected = currentChatBackend == backend,
                        enabled = !locked,
                        onClick = {
                            runCatching { vm.selectChatBackend(owner, backend) }
                                .onSuccess { notice = "本会话聊天后端已切换为：$label" }
                                .onFailure { notice = it.message.orEmpty() }
                        },
                        label = { Text(if (locked) "$label · Pro" else label) }
                    )
                }
            }
            HorizontalDivider()
            Text("本会话文件助手后端", style = MaterialTheme.typography.labelLarge)
            val fileChoices = listOf(
                "" to "跟随默认",
                "wifi" to "Wi-Fi 文件助手",
                "wifi-openclaw" to "Wi-Fi 版 OpenClaw",
                "wifi-hermes" to "Wi-Fi 版 Hermes",
                "openclaw" to "OpenClaw（服务器）",
                "hermes" to "Hermes（服务器）",
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((id, label) in fileChoices) {
                    val locked = (id == "openclaw" || id == "hermes") && vm.deviceSyncSettings.tier < 3
                    FilterChip(
                        selected = currentFileBackend == id,
                        enabled = !locked,
                        onClick = {
                            runCatching { vm.setFileBackend(owner, id) }
                                .onSuccess { notice = "本会话文件助手已设为：$label" }
                                .onFailure { notice = it.message.orEmpty() }
                        },
                        label = { Text(if (locked) "$label · Pro" else label) }
                    )
                }
            }
            Text("全局默认文件助手：" + when (defaultFileBackend) {
                "wifi-openclaw" -> "Wi-Fi 版 OpenClaw（局域网直连）"
                "wifi-hermes" -> "Wi-Fi 版 Hermes（局域网直连）"
                "openclaw" -> "OpenClaw（服务器）"
                "hermes" -> "Hermes（服务器）"
                else -> "Wi-Fi 文件助手（局域网）"
            }, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }

        ToolSection("三种文件助手测试与请求连接", "可分别测试连通状态或直接请求连接") {
            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Wi-Fi 文件助手（局域网）", style = MaterialTheme.typography.titleSmall)
                        StatusBadge("状态", wifiProbe)
                    }
                    Text("同一 Wi-Fi 下与已配对电脑直连共享文件与文档生成，无需服务器。", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    if (wifiProbe.detail.isNotBlank()) Text(wifiProbe.detail, style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(enabled = !wifiProbe.testing, onClick = { scope.launch { testWifiFileAssistant() } }) { Text("测试连接") }
                        Button(enabled = !wifiProbe.testing, onClick = { scope.launch { connectWifiFileAssistant() } }) { Text("请求连接") }
                    }
                }
            }

            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("OpenClaw（服务器）", style = MaterialTheme.typography.titleSmall)
                        StatusBadge("状态", openClawServerProbe)
                    }
                    Text("经 HTTPS 服务器转发（Pro），离开局域网跨网络也可远程连接 OpenClaw。", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    if (openClawServerProbe.detail.isNotBlank()) Text(openClawServerProbe.detail, style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(enabled = !openClawServerProbe.testing, onClick = { scope.launch { testOpenClawServer() } }) { Text("测试连接") }
                        Button(enabled = !openClawServerProbe.testing, onClick = {
                            if (vm.deviceSyncSettings.tier < 3) notice = "OpenClaw（服务器）需要 Pro 档；同 Wi-Fi 可使用下方「Wi-Fi 版 OpenClaw」。"
                            else openRoute("connection")
                        }) { Text("请求连接 / 配置") }
                    }
                }
            }

            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Hermes（服务器）", style = MaterialTheme.typography.titleSmall)
                        StatusBadge("状态", hermesServerProbe)
                    }
                    Text("经中转服务器转发（Pro），跨网络远程转交 Hermes Agent 执行任务。", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    if (hermesServerProbe.detail.isNotBlank()) Text(hermesServerProbe.detail, style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(enabled = !hermesServerProbe.testing, onClick = { scope.launch { testHermesServer() } }) { Text("测试连接") }
                        Button(enabled = !hermesServerProbe.testing, onClick = { scope.launch { connectHermesServer() } }) { Text("请求连接") }
                    }
                }
            }
        }

        ToolSection("高级 Wi-Fi 助手设置（免服务器直连）", "同一 Wi-Fi 下无需经过服务器，直接连接 OpenClaw / Hermes") {
            val activeProbe = if (wifiKind == "openclaw") wifiOpenClawProbe else wifiHermesProbe
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = wifiKind == "openclaw", onClick = { wifiKind = "openclaw" }, label = { Text("Wi-Fi 版 OpenClaw") })
                FilterChip(selected = wifiKind == "hermes", onClick = { wifiKind = "hermes" }, label = { Text("Wi-Fi 版 Hermes") })
            }
            Text("连接通道", style = MaterialTheme.typography.labelMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = wifiMode == "paired-pc",
                    onClick = { wifiMode = "paired-pc"; persistAdv() },
                    label = { Text("通过已配对电脑加密直连（推荐）") }
                )
                FilterChip(
                    selected = wifiMode == "direct-lan",
                    onClick = { wifiMode = "direct-lan"; persistAdv() },
                    label = { Text("自定义局域网 IP 直连") }
                )
            }
            if (wifiMode == "paired-pc") {
                val desktopAddr = vm.deviceSyncSettings.desktop.ifBlank { "尚未配对电脑" }
                Text("复用已配对电脑（$desktopAddr）的 AES-GCM 加密局域网通道，直接调用电脑上运行的 ${if (wifiKind == "hermes") "Hermes" else "OpenClaw"}，零公网转发。", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            } else {
                OutlinedTextField(
                    value = hostInput,
                    onValueChange = { hostInput = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("局域网主机 IP（如 192.168.1.10）") },
                    trailingIcon = {
                        val pcIp = extractLanIpFromDesktop(vm.deviceSyncSettings.desktop)
                        if (pcIp.isNotBlank()) TextButton(onClick = { hostInput = pcIp }) { Text("填电脑IP") }
                    }
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = portInput,
                        onValueChange = { portInput = it.filter(Char::isDigit).take(5) },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        label = { Text("端口") }
                    )
                    OutlinedTextField(
                        value = modelInput,
                        onValueChange = { modelInput = it },
                        modifier = Modifier.weight(1.6f),
                        singleLine = true,
                        label = { Text("模型（留空自动选择）") }
                    )
                }
                OutlinedTextField(
                    value = tokenInput,
                    onValueChange = { tokenInput = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("访问令牌 Token（可选）") }
                )
            }
            if (advModels.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    advModels.take(8).forEach { m ->
                        FilterChip(selected = modelInput == m, onClick = { modelInput = m; persistAdv() }, label = { Text(m) })
                    }
                }
            }
            if (activeProbe.detail.isNotBlank()) {
                Text("${activeProbe.summary}：${activeProbe.detail}", style = MaterialTheme.typography.bodySmall, color = if (activeProbe.ok == true) colors.primary else colors.onSurfaceVariant)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(enabled = !activeProbe.testing, onClick = { scope.launch { testWifiAdvanced(wifiKind) } }) { Text("测试连接") }
                Button(enabled = !activeProbe.testing, onClick = { scope.launch { connectWifiAdvanced(wifiKind) } }) { Text("请求连接") }
                FilledTonalButton(onClick = {
                    persistAdv()
                    val fileId = if (wifiKind == "hermes") "wifi-hermes" else "wifi-openclaw"
                    val chatBe = if (wifiKind == "hermes") ConversationBackend.WifiHermes else ConversationBackend.WifiOpenClaw
                    runCatching {
                        vm.setFileBackend(owner, fileId)
                        vm.selectChatBackend(owner, chatBe)
                    }.onSuccess { notice = "已将本会话切换为 Wi-Fi 版 ${if (wifiKind == "hermes") "Hermes" else "OpenClaw"}" }
                        .onFailure { notice = it.message.orEmpty() }
                }) { Text("设为本会话后端") }
            }
        }
    }
}
