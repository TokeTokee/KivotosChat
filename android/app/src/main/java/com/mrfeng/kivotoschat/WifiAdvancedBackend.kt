package com.mrfeng.kivotoschat

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.URI

internal data class WifiAdvancedConfig(
    val activeKind: String = "openclaw", // "openclaw" | "hermes"
    val mode: String = "paired-pc",      // "paired-pc" | "direct-lan"
    val openclawHost: String = "",
    val openclawPort: Int = 18789,
    val openclawToken: String = "",
    val openclawModel: String = "",
    val hermesHost: String = "",
    val hermesPort: Int = 8642,
    val hermesToken: String = "",
    val hermesModel: String = "",
    val autoFallback: Boolean = false,
) {
    fun hostFor(kind: String) = if (kind == "hermes") hermesHost else openclawHost
    fun portFor(kind: String) = if (kind == "hermes") hermesPort else openclawPort
    fun tokenFor(kind: String) = if (kind == "hermes") hermesToken else openclawToken
    fun modelFor(kind: String) = if (kind == "hermes") hermesModel else openclawModel
}

internal data class WifiProbeResult(
    val ok: Boolean,
    val summary: String,
    val detail: String = "",
    val latencyMs: Long = 0,
    val models: List<String> = emptyList(),
)

internal class WifiAdvancedBackendStore(context: Context) {
    private val prefs = context.getSharedPreferences("wifi-advanced-backend-v1", Context.MODE_PRIVATE)

    fun load(): WifiAdvancedConfig = WifiAdvancedConfig(
        activeKind = prefs.getString("activeKind", "openclaw").orEmpty().ifBlank { "openclaw" },
        mode = prefs.getString("mode", "paired-pc").orEmpty().ifBlank { "paired-pc" },
        openclawHost = prefs.getString("openclawHost", "").orEmpty(),
        openclawPort = prefs.getInt("openclawPort", 18789).coerceIn(1, 65535),
        openclawToken = prefs.getString("openclawToken", "").orEmpty(),
        openclawModel = prefs.getString("openclawModel", "").orEmpty(),
        hermesHost = prefs.getString("hermesHost", "").orEmpty(),
        hermesPort = prefs.getInt("hermesPort", 8642).coerceIn(1, 65535),
        hermesToken = prefs.getString("hermesToken", "").orEmpty(),
        hermesModel = prefs.getString("hermesModel", "").orEmpty(),
        autoFallback = prefs.getBoolean("autoFallback", false),
    )

    fun save(cfg: WifiAdvancedConfig) {
        prefs.edit()
            .putString("activeKind", cfg.activeKind)
            .putString("mode", cfg.mode)
            .putString("openclawHost", cfg.openclawHost.trim())
            .putInt("openclawPort", cfg.openclawPort.coerceIn(1, 65535))
            .putString("openclawToken", cfg.openclawToken.trim())
            .putString("openclawModel", cfg.openclawModel.trim())
            .putString("hermesHost", cfg.hermesHost.trim())
            .putInt("hermesPort", cfg.hermesPort.coerceIn(1, 65535))
            .putString("hermesToken", cfg.hermesToken.trim())
            .putString("hermesModel", cfg.hermesModel.trim())
            .putBoolean("autoFallback", cfg.autoFallback)
            .apply()
    }
}

internal fun isPrivateLanHost(raw: String): Boolean {
    val host = raw.trim().lowercase()
    if (host.isBlank()) return false
    if (host == "localhost" || host == "127.0.0.1") return true
    if (!Regex("""^\d{1,3}(\.\d{1,3}){3}$""").matches(host)) return false
    val parts = host.split('.').map { it.toIntOrNull() ?: return false }
    if (parts.any { it !in 0..255 }) return false
    val a = parts[0]; val b = parts[1]
    return a == 127 || a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168) || (a == 169 && b == 254)
}

internal fun extractLanIpFromDesktop(desktop: String): String {
    val clean = desktop.trim().substringBefore(':')
    return if (isPrivateLanHost(clean)) clean else ""
}

private fun parseModelIds(raw: String, kind: String): List<String> {
    val arr = JSONObject(raw).optJSONArray("data") ?: return emptyList()
    val out = mutableListOf<String>()
    for (i in 0 until arr.length()) {
        val id = arr.optJSONObject(i)?.optString("id").orEmpty().trim()
        if (id.isNotEmpty() && id.length <= 200 && (kind != "openclaw" || id == "openclaw" || id.startsWith("openclaw/"))) {
            out += id
        }
    }
    return out
}

internal suspend fun testWifiAdvancedBackend(
    context: Context,
    settings: DeviceSyncSettings,
    deviceStore: DeviceSyncStore,
    cfg: WifiAdvancedConfig,
    kind: String,
): WifiProbeResult {
    val started = System.currentTimeMillis()
    return try {
        if (cfg.mode == "paired-pc") {
            require(settings.code.isNotBlank() && settings.desktop.isNotBlank()) {
                "尚未配对同一 Wi-Fi 下的电脑，请先在「设备同步」配对，或切换到「自定义局域网 IP 直连」。"
            }
            val res = deviceStore.askWifiAssistant(settings, JSONObject().put("action", "wifi-backend-check").put("kind", kind))
            val ms = System.currentTimeMillis() - started
            val connected = res.optBoolean("connected")
            val enabled = res.optBoolean("enabled")
            val modelsArr = res.optJSONArray("models")
            val models = buildList {
                if (modelsArr != null) for (i in 0 until modelsArr.length()) {
                    val m = modelsArr.optString(i)
                    if (m.isNotBlank()) add(m)
                }
            }
            val issue = res.optString("issue")
            if (connected) {
                WifiProbeResult(
                    ok = enabled,
                    summary = if (enabled) "已连接（配对电脑直连）" else "网关可达（待启用）",
                    detail = "${settings.desktop} → ${res.optString("host", "127.0.0.1")}:${res.optInt("port")} · ${models.size} 个模型",
                    latencyMs = ms,
                    models = models,
                )
            } else {
                WifiProbeResult(
                    ok = false,
                    summary = "电脑端网关未就绪",
                    detail = issue.ifBlank { "已连到电脑，但未检测到运行中的网关；可点「请求连接」自动启动并启用。" },
                    latencyMs = ms,
                )
            }
        } else {
            withContext(Dispatchers.IO) {
                val host = cfg.hostFor(kind).trim().ifBlank { extractLanIpFromDesktop(settings.desktop) }
                val port = cfg.portFor(kind).coerceIn(1, 65535)
                val token = cfg.tokenFor(kind).trim()
                require(isPrivateLanHost(host)) { "请填写同一 Wi-Fi 下的局域网私有 IP（如 192.168.1.x）" }
                val conn = URI("http://$host:$port/v1/models").toURL().openConnection() as HttpURLConnection
                try {
                    conn.connectTimeout = 4500
                    conn.readTimeout = 4500
                    if (token.isNotEmpty()) conn.setRequestProperty("Authorization", "Bearer $token")
                    val code = conn.responseCode
                    val ms = System.currentTimeMillis() - started
                    require(code == 200) { "局域网网关返回 HTTP $code，请核对端口与令牌。" }
                    val raw = conn.inputStream.use { readBounded(it, 512 * 1024).toString(Charsets.UTF_8) }
                    val models = parseModelIds(raw, kind)
                    require(models.isNotEmpty()) { "网关可达，但未返回可用模型。" }
                    WifiProbeResult(
                        ok = true,
                        summary = "局域网直连成功",
                        detail = "http://$host:$port · ${models.size} 个模型",
                        latencyMs = ms,
                        models = models,
                    )
                } finally {
                    conn.disconnect()
                }
            }
        }
    } catch (e: Exception) {
        WifiProbeResult(
            ok = false,
            summary = "未连通",
            detail = e.message ?: "无法连接到 Wi-Fi 网关",
            latencyMs = System.currentTimeMillis() - started,
        )
    }
}

internal suspend fun connectWifiAdvancedBackend(
    context: Context,
    settings: DeviceSyncSettings,
    deviceStore: DeviceSyncStore,
    store: WifiAdvancedBackendStore,
    cfg: WifiAdvancedConfig,
    kind: String,
): WifiProbeResult {
    val started = System.currentTimeMillis()
    return try {
        if (cfg.mode == "paired-pc") {
            require(settings.code.isNotBlank() && settings.desktop.isNotBlank()) {
                "请先在「设备同步」配对同一 Wi-Fi 下的电脑，或改用「自定义局域网 IP 直连」。"
            }
            val res = deviceStore.askWifiAssistant(settings, JSONObject().put("action", "wifi-backend-connect").put("kind", kind))
            val ms = System.currentTimeMillis() - started
            val modelsArr = res.optJSONArray("models")
            val models = buildList {
                if (modelsArr != null) for (i in 0 until modelsArr.length()) {
                    val m = modelsArr.optString(i)
                    if (m.isNotBlank()) add(m)
                }
            }
            val chosen = res.optString("model").ifBlank { models.firstOrNull().orEmpty() }
            val next = if (kind == "hermes") cfg.copy(activeKind = kind, hermesModel = chosen) else cfg.copy(activeKind = kind, openclawModel = chosen)
            store.save(next)
            WifiProbeResult(
                ok = true,
                summary = "已连接并启用",
                detail = "通过配对电脑（${settings.desktop}）免服务器直连 · 模型 $chosen",
                latencyMs = ms,
                models = models,
            )
        } else {
            val probe = testWifiAdvancedBackend(context, settings, deviceStore, cfg, kind)
            if (probe.ok) {
                val chosen = cfg.modelFor(kind).takeIf { it.isNotBlank() && it in probe.models } ?: probe.models.firstOrNull().orEmpty()
                val next = if (kind == "hermes") cfg.copy(activeKind = kind, hermesModel = chosen) else cfg.copy(activeKind = kind, openclawModel = chosen)
                store.save(next)
                probe.copy(summary = "已连接并保存", detail = "${probe.detail} · 模型 $chosen")
            } else {
                probe
            }
        }
    } catch (e: Exception) {
        WifiProbeResult(
            ok = false,
            summary = "请求连接失败",
            detail = e.message ?: "连接失败",
            latencyMs = System.currentTimeMillis() - started,
        )
    }
}

internal suspend fun wifiAdvancedChatReply(
    context: Context,
    settings: DeviceSyncSettings,
    deviceStore: DeviceSyncStore,
    kind: String,
    owner: String,
    messages: List<ApiMessage>,
    control: ReplyControl,
): String {
    val cfg = WifiAdvancedBackendStore(context).load()
    if (cfg.mode == "paired-pc") {
        require(settings.code.isNotBlank() && settings.desktop.isNotBlank()) {
            "尚未配对同一 Wi-Fi 下的电脑，请先配对或在「助手与后端中心」切换为自定义局域网 IP 直连。"
        }
        control.checkStopped()
        val msgArray = JSONArray()
        for (m in messages) {
            msgArray.put(JSONObject().put("role", m.role).put("content", m.content))
        }
        val query = JSONObject()
            .put("action", "wifi-backend-reply")
            .put("kind", kind)
            .put("room", owner)
            .put("messages", msgArray)
        val res = deviceStore.askWifiAssistant(settings, query)
        control.checkStopped()
        val reply = res.optString("reply").trim()
        require(reply.isNotBlank()) { "Wi-Fi 版 ${if (kind == "hermes") "Hermes" else "OpenClaw"} 未返回有效回复。" }
        return reply
    }
    return withContext(Dispatchers.IO) {
        val host = cfg.hostFor(kind).trim().ifBlank { extractLanIpFromDesktop(settings.desktop) }
        val port = cfg.portFor(kind).coerceIn(1, 65535)
        val token = cfg.tokenFor(kind).trim()
        require(isPrivateLanHost(host)) { "请先在「助手与后端中心 → 高级 Wi-Fi 助手」填写局域网 IP。" }
        val model = cfg.modelFor(kind).ifBlank { if (kind == "openclaw") "openclaw/main" else "hermes-agent" }
        val msgArray = JSONArray()
        for (m in messages) msgArray.put(JSONObject().put("role", m.role).put("content", m.content))
        val payload = JSONObject()
            .put("model", model)
            .put("stream", false)
            .put("messages", msgArray)
        if (kind == "openclaw") payload.put("user", "kivotos-files-$owner")
        val body = payload.toString().toByteArray(Charsets.UTF_8)
        val conn = URI("http://$host:$port/v1/chat/completions").toURL().openConnection() as HttpURLConnection
        try {
            control.attach(conn)
            control.checkStopped()
            conn.requestMethod = "POST"
            conn.connectTimeout = 6000
            conn.readTimeout = 150000
            conn.doOutput = true
            conn.setFixedLengthStreamingMode(body.size)
            conn.setRequestProperty("Content-Type", "application/json")
            if (token.isNotEmpty()) conn.setRequestProperty("Authorization", "Bearer $token")
            if (kind == "hermes") conn.setRequestProperty("X-Hermes-Session-Key", "kivotos-files-$owner")
            conn.outputStream.use { it.write(body) }
            val code = conn.responseCode
            if (code in setOf(502, 503, 504)) throw ChatBackendOffline("Wi-Fi 局域网网关暂时不可达（HTTP $code）。")
            if (code != 200) throw IOException("Wi-Fi 局域网网关返回 HTTP $code。")
            val raw = conn.inputStream.use { readBounded(it, 4 * 1024 * 1024).toString(Charsets.UTF_8) }
            control.checkStopped()
            val choice = JSONObject(raw).getJSONArray("choices").getJSONObject(0)
            checkProviderRefusal(choice)
            val content = choice.getJSONObject("message").optString("content").trim()
            require(content.isNotBlank()) { "Wi-Fi 局域网网关未返回正文。" }
            content
        } finally {
            control.detach()
            conn.disconnect()
        }
    }
}
