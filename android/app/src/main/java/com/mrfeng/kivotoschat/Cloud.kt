package com.mrfeng.kivotoschat

import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URI

internal class CloudStore(private val context: Context) {
    val credentials = ApiConfigStore(context, "cloud-config.enc", "kivotos-cloud-v1") { deviceTier(context) == 3 }
    private val prefs = context.getSharedPreferences("cloud-roles", Context.MODE_PRIVATE)
    fun owns(id: String) = deviceTier(context) == 3 && prefs.getBoolean(id, false)
    fun registered(id:String)=prefs.getBoolean(id,false)
    fun release(id:String){check(prefs.edit().remove(id).commit())}
    fun own(id: String) { check(prefs.edit().putBoolean(id, true).commit()) }
}

internal suspend fun cloudSync(config: ApiConfig, c: Conversation, s: OutreachSettings, enabled: Boolean, all:List<Conversation> = listOf(c)): JSONObject = withContext(Dispatchers.IO) {
    cloudRoleExchange(config,c,s,enabled,all).second
}

internal typealias CloudTransport=suspend(ApiConfig,String,JSONObject,Int)->JSONObject
internal suspend fun cloudRoleExchange(config:ApiConfig,c:Conversation,s:OutreachSettings,enabled:Boolean,all:List<Conversation>,timeoutMs:Int=15000,transport:CloudTransport=::cloudRequest):Pair<JSONObject,JSONObject> {
    require(!desktopSchedulesRole(c)) { "此角色的服务器托管请在原电脑中管理。" }
    val syncKnowledge = c.knowledgeCloud.enabled || c.knowledgeCloud.pending
    val minuteWindows = s.startMinute != 0 || s.endMinute != 0
    val smart = s.targetMode == SMART_OUTREACH
    val status = if (syncKnowledge || minuteWindows || s.lifeEvents || smart)
        transport(config, "/cloud/status", JSONObject(), timeoutMs) else JSONObject()
    if (syncKnowledge) require(status.optInt("proactiveVersion") >= 8) { "请先升级服务器到v8；资料正文尚未上传。" }
    if (minuteWindows) require(status.optInt("proactiveTimeVersion") >= 1) { "请先升级分钟级联系时段服务端包，新的时间尚未保存。" }
    if (s.lifeEvents) require(status.optInt("phoneLifeVersion") >= 1) { "请先升级V1.5服务端包，随机事件设置尚未上传。" }
    val compatible = if (smart && status.optInt("smartOutreachVersion") < 1) s.copy(targetMode = "follow") else s
    val payload = cloudRolePayload(c, compatible, enabled, all)
    return payload to transport(config,"/cloud/sync",payload,timeoutMs)
}

internal fun cloudRolePayload(c:Conversation,s:OutreachSettings,enabled:Boolean,all:List<Conversation> = listOf(c)):JSONObject {
    validateOutreach(s); validateRolePreferences(c.rolePreferences)
    val destination=outreachContext(c,s)
    val memories = (outreachMemories(destination,s) + eligibleRoleMemories(destination).filter { it.enabled })
        .distinctBy { it.id }.take(30)
    val selected = mutableListOf<ChatMessage>()
    var size = 0
    for (m in c.messages.takeLast(40).asReversed()) {
        if (size + m.text.length > 16000) break
        selected.add(m); size += m.text.length
    }
    selected.reverse()
    val messages = JSONArray()
    selected.forEach { messages.put(JSONObject().put("id", it.id).put("text", it.text).put("mine", it.mine).put("time", it.time).put("mode", it.mode).put("status", it.status)) }
    val body = JSONObject().put("id", c.id).put("name", c.name).put("persona", rolePersona(c)).put("rolePreferences",rolePreferencesJson(c.rolePreferences)).put("worldBook",worldBookJson(worldBookForCloud(destination))).put("sharedEventContext",sharedCloudProjection(all,c).records).put("knowledgeContext",knowledgeCloudContext(c))
        .put("memories", (sceneCastReference(c) + sceneReference(c.scene) + summaryReference(c.contextSummary) + memories.joinToString("\n") { memoryLine(it) }).take(10000))
        .put("messages", messages).put("enabled", enabled).put("mode", destination.mode)
        .put("settings", JSONObject().put("min", s.minMinutes).put("max", s.maxMinutes).put("start", s.startHour).put("end", s.endHour).put("startMinute",s.startMinute).put("endMinute",s.endMinute).put("limit", s.dailyLimit).put("maxUnanswered", s.maxUnanswered).put("focus", s.focus).put("targetMode",s.targetMode).put("extraParts",s.extraParts).put("lifeEvents",s.lifeEvents).put("lifeMedia",s.lifeMedia).put("lifePython",s.lifePython).put("eventLimit",s.eventLimit).put("eventChance",s.eventChance))
    if (s.targetMode == SMART_OUTREACH) body.put("outreachScene", sceneToJson(c.scene))
    require(body.toString().toByteArray(Charsets.UTF_8).size<=240*1024){"角色设定、聊天、世界书和所选资料合计超过240KB，请减少云端资料勾选或其他同步内容；本次未上传。"}
    return body
}

internal fun cloudProactiveStatus(state: JSONObject): String {
    if (state.optInt("proactiveVersion") < 7) return "服务器尚未支持大世界书，请先升级服务器再同步。"
    val count = state.optInt("unanswered")
    val cap = state.optInt("maxUnanswered", 1)
    val reason = when {
        !state.optBoolean("enabled", true) -> "服务器联系已暂停"
        state.optString("blockReason").isNotBlank() -> state.optString("blockReason")
        count >= cap -> "已达未回复上限，等你回复后恢复"
        else -> "下一次：" + java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date((state.optDouble("next") * 1000).toLong())) + "（受允许时段和每日上限约束）"
    }
    val life=state.optJSONObject("phoneLife")
    val quota=if(state.has("remainingAttempts"))"主动剩余${state.optInt("remainingAttempts")}次；随机事件剩余${life?.optInt("remainingEvents") ?: 0}次。\n${life?.optString("lastRecord").orEmpty()}\n" else ""
    return quota+"${outreachTargetLabel(state.optString("targetMode","follow"))}；连续未回复$count/$cap 条；$reason。今日尝试${state.optInt("attemptsToday")}/${state.optInt("dailyLimit")}次。" + state.optString("lastReason").let { if (it.isBlank()) "" else " 最近动机：$it。" }
}

internal suspend fun cloudInbox(config: ApiConfig, id: String): JSONObject =
    cloudRequest(config, "/cloud/inbox", JSONObject().put("id", id))

internal suspend fun cloudRequest(config: ApiConfig, path: String, body: JSONObject, timeoutMs:Int = 15000): JSONObject = withContext(Dispatchers.IO) {
    val uri = URI(config.baseUrl.trim().trimEnd('/'))
    require(uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null && uri.path.orEmpty() in listOf("", "/")) { "服务器地址须为 HTTPS 根地址。" }
    require(config.apiKey.length >= 32 && !config.apiKey.contains('\n') && !config.apiKey.contains('\r')) { "请填写服务器访问令牌。" }
    val connection = URI(uri.toString().trimEnd('/') + path).toURL().openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = minOf(10000,timeoutMs); connection.readTimeout = timeoutMs
        connection.instanceFollowRedirects = false
        connection.requestMethod = "POST"; connection.doOutput = true
        connection.setRequestProperty("Authorization", "Bearer ${config.apiKey}")
        connection.setRequestProperty("Content-Type", "application/json")
        val requestText=body.toString()
        connection.outputStream.use { it.write(requestText.toByteArray(Charsets.UTF_8)) }
        if(path=="/cloud/workshop/owner" && body.optString("action")=="hermes-chat-submit")ChatRuntime.context()?.let{RawReplies.record(it,"Hermes · "+body.optString("id").take(8),requestText,config.apiKey,sent=true)}
        require(connection.responseCode == 200) { "服务器同步失败：HTTP ${connection.responseCode}" }
        val raw=connection.inputStream.use { String(readBounded(it, 2 * 1024 * 1024), Charsets.UTF_8) }
        try{JSONObject(raw)}catch(_:org.json.JSONException){throw IllegalArgumentException("应用服务器返回非JSON响应；这是同步／任务接口响应问题，尚未取得有效状态。")}
    } finally { connection.disconnect() }
}

@Composable
internal fun CloudDialog(vm: ChatViewModel, c: Conversation, dismiss: () -> Unit) {
    var url by remember { mutableStateOf(vm.cloudConfig.baseUrl) }
    var token by remember { mutableStateOf(vm.cloudConfig.apiKey) }
    TaskPage("服务器主动联系", close = { if (!vm.busy) dismiss() }, footer = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = !vm.busy, onClick = { vm.syncCloud(c.id, url, token, true) }, modifier = Modifier.fillMaxWidth()) {
                Text("开启 / 同步并收取")
            }
            OutlinedButton(enabled = !vm.busy, onClick = dismiss, modifier = Modifier.fillMaxWidth()) { Text("返回") }
        }
    }) {
        ToolSection("服务器联系", "离线由服务器负责；手机在线接管需要服务器支持在线状态接口") {
            Text("同步本角色设定、最多 30 条启用记忆和最近对话到你的服务器。DeepSeek 密钥在服务器填写。")
            Text("开启后会自动调用服务器配置的模型，可能产生费用。", style = MaterialTheme.typography.bodySmall)
            Text("沿用主动联系中的间隔、时段、每日上限、未回复上限和联系偏好。", style = MaterialTheme.typography.bodySmall)
        }
        ToolSection("服务器连接", "填写后点击底部“开启 / 同步并收取”生效；返回不会提交输入") {
            OutlinedTextField(url, { url = it }, label = { Text("服务器 HTTPS 地址") }, placeholder = { Text("https://example.com") }, enabled = !vm.busy,
                singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(token, { token = it }, label = { Text("服务器访问令牌（不是 ntfy 密码）") },
                visualTransformation = PasswordVisualTransformation(), enabled = !vm.busy, singleLine = true, modifier = Modifier.fillMaxWidth())
        }
        ToolSection("状态与暂停") {
            Text(vm.cloudNotice.ifBlank { "暂无同步状态" })
            Text("开启、同步和暂停都会立即提交当前连接信息并收取消息；返回不会撤销已提交的操作。", style = MaterialTheme.typography.bodySmall)
            OutlinedButton(enabled = !vm.busy, onClick = { vm.syncCloud(c.id, url, token, false) }, modifier = Modifier.fillMaxWidth()) {
                Text("暂停服务器联系并收取")
            }
        }
        ToolExplanation("收取与聊天时的调度说明") {
            Text("打开或返回 App 后自动收取，前台每 15 秒检查；收取不改变服务器计时。普通聊天前自动暂停服务器，回复后恢复。")
        }
    }
}




