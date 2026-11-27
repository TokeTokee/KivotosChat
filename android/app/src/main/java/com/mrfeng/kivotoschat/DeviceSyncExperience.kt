package com.mrfeng.kivotoschat

import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

internal data class DeviceSyncReport(
    val at: Long = System.currentTimeMillis(), val route: String,
    val pending: Int = 0, val bytes: Long = 0, val files: Int = 0, val problem: String = "", val relay:Boolean=false
) {
    fun json() = JSONObject().put("at", at).put("relay",relay).put("route", route).put("pending", pending).put("bytes", bytes).put("files", files).put("problem", problem)
    fun text(): String {
        val title = when (route) {
            "wifi" -> "Wi-Fi 已连接"
            "pan" -> "蓝牙 PAN 已连接"
            "server" -> "服务器已连接"
            "paused" -> "同步已暂停"
            "error" -> "本轮未完成"
            else -> "等待电脑连接"
        }
        val detail = listOfNotNull(
            "${pending} 条（约 ${(bytes + 1023) / 1024} KiB）待对端确认".takeIf { pending > 0 },
            "${files} 个文件等待传输".takeIf { files > 0 }, problem.takeIf { it.isNotEmpty() })
        return title + if (detail.isNotEmpty()) " · " + detail.joinToString(" · ")
            else if (route in setOf("wifi", "pan", "server")) " · 当前队列已同步" else ""
    }
}
internal fun deviceLanProblem(error: java.io.IOException): String = when {
    error.message.orEmpty().startsWith("电脑回执传输中断") -> error.message.orEmpty()
    error.cause is java.io.EOFException -> "电脑端口已响应，但配对未通过。请从电脑重新复制连接信息，并核对两端系统时间。"
    error.message.orEmpty().startsWith("已连到电脑端口") -> "电脑端口已连接，未收到回执。请确认 KivotosChat 已开启手机同步。"
    error.message.orEmpty().startsWith("无法连接电脑") -> "手机未连到电脑端口。请核对电脑当前 WLAN 地址、两端 Wi-Fi 和 Windows 防火墙。"
    else -> "局域网传输中断，将重试。"
}
internal fun deviceSyncProblem(error: Throwable): String {
    val value = error.message.orEmpty()
    return when {
        Regex("HTTP (401|403)").containsMatchIn(value) -> "服务器拒绝访问，请核对服务器令牌"
        "HTTP 404" in value -> "服务器未提供设备同步接口，请核对根地址和服务端版本"
        Regex("配对|签名|认证|401|403|密钥|AEAD").containsMatchIn(value) -> "请核对两端配对码或服务器令牌"
        "时间" in value -> "请检查两端系统时间"
        Regex("空间|磁盘|disk|space", RegexOption.IGNORE_CASE).containsMatchIn(value) -> "接收设备存储空间不足"
        Regex("写入|保存聊天|再次").containsMatchIn(value) -> "本机数据正在更新，将自动重试"
        Regex("校验|分块|文件").containsMatchIn(value) -> "文件传输未完成，可暂停后继续"
        "权限" in value || "允许局域网" in value -> "请允许局域网访问"
        else -> "连接未完成，请检查网络、设备地址或防火墙"
    }
}
internal fun appendDeviceReport(history: List<DeviceSyncReport>, next: DeviceSyncReport): List<DeviceSyncReport> {
    val last = history.lastOrNull()
    if (last?.copy(at = next.at) == next && next.at - last.at < 60000) return history
    return history.takeLast(39) + next
}
internal fun deviceSyncBackoff(failures: Int) = minOf(60000L, 5000L * (1L shl (failures - 1).coerceIn(0, 4)))
internal data class DeviceConnectionInfo(val address: String, val code: String)
internal fun parseDeviceConnectionInfo(value: String): DeviceConnectionInfo {
    require(value.length <= 600) { "连接信息过长" }
    val uri = runCatching { URI(value.trim()) }.getOrElse { error("请粘贴电脑复制的连接信息") }
    require(uri.scheme == "kivotos-sync" && uri.rawAuthority == "pair" && uri.path.orEmpty().isEmpty() && uri.fragment == null) { "连接信息格式无效" }
    val parts = uri.rawQuery.orEmpty().split('&').map { it.split('=', limit = 2) }
    require(parts.size == 3 && parts.all { it.size == 2 } && parts.map { it[0] }.toSet() == setOf("v", "address", "code")) { "连接信息格式无效" }
    val params = parts.associate { it[0] to URLDecoder.decode(it[1], "UTF-8") }
    require(params["v"] == "1") { "连接信息版本不支持" }
    val address = params.getValue("address")
    val code = params.getValue("code")
    require(Regex("[0-9a-f]{64}").matches(code) && address.endsWith(":18766")) { "请复制完整地址和 64 位配对码" }
    deviceLanAddress(address)
    return DeviceConnectionInfo(address, code)
}
internal fun deviceConnectionInfo(settings: DeviceSyncSettings): String {
    val address = settings.desktop.let { if (':' in it) it else "$it:18766" }
    val value = "kivotos-sync://pair?v=1&address=${URLEncoder.encode(address, "UTF-8")}&code=${settings.code}"
    parseDeviceConnectionInfo(value)
    return value
}
internal fun deviceExportRows(data: DeviceRows, world: String?): List<SyncRow> {
    if (world == null) return syncRows(data)
    require(worldlines(data.room).any { it.id == world }) { "世界线已变更，请重新选择。" }
    val selected = data.copy(room = data.room.filter { it.worldline.id == world },
        shared=data.shared.filterKeys { k->val p=k.split('/');if(p[0] in setOf("review","lore","reference"))data.room.any{it.id==p[1]&&it.worldline.id==world} else p[1]==world },
        chapters = data.chapters.filterKeys { it.substringBefore('/') == world }, userPosts = data.userPosts.filterKeys { it == world })
    return syncRows(selected).filter { !it.key.startsWith("world/") || it.key == "world/$world" }
}
internal data class DeviceImportPreview(val events: List<SyncEvent>, val added: Int, val kept: Int, val counts: List<Int>,
    val worlds: List<String>, val dialogue: Int, val story: Int)
internal fun newDeviceImportEvents(state: DeviceRows, events: List<SyncEvent>): List<SyncEvent> {
    val known = syncRows(state).mapTo(hashSetOf()) { it.key }
    if (state.room.none { it.worldline.id == BASE_WORLDLINE } &&
        events.any { it.key == "world/base" && it.value?.opt("affinityEnabled") == true }) known.remove("world/base")
    return events.filter { it.value != null && it.key !in known }
}
internal fun previewDeviceImport(state: DeviceRows, events: List<SyncEvent>): DeviceImportPreview {
    val unique = events.filter { it.value != null }.associateBy { it.key }.values.toList()
    val fresh = newDeviceImportEvents(state, unique)
    mergeDeviceRows(state, fresh, JSONObject())
    return DeviceImportPreview(unique, fresh.size, unique.size - fresh.size,
        (listOf("world", "room", "message", "memory", "relationship") + socialKinds).map { type -> fresh.count { it.key.startsWith("$type/") } },
        unique.filter { it.key.startsWith("world/") }.map { it.value?.optString("name").orEmpty().take(40) },
        fresh.count { it.key.startsWith("message/") && it.value?.optString("mode") == "dialogue" },
        fresh.count { it.key.startsWith("message/") && it.value?.optString("mode") == "story" })
}
internal fun deviceTransferOrder(rows: List<JSONObject>): List<JSONObject> = rows.filter { row ->
    if (row.optString("owner") == "android") row.optJSONObject("demand") != null
    else row.optString("wanted").isNotBlank() && !row.optBoolean("paused") && !row.optBoolean("ready")
}.sortedBy { it.optLong("servedAt") }
internal fun setDeviceDownloadPaused(row: JSONObject, paused: Boolean) {
    require(row.optString("owner") == "desktop") { "只能暂停本机下载" }
    if (row.optBoolean("ready")) return
    row.put("paused", paused)
    if (paused) row.remove("wanted") else row.put("wanted", java.util.UUID.randomUUID().toString())
}
internal fun deviceSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1048576 -> "%.1f KiB".format(bytes / 1024.0)
    bytes < 1073741824 -> "%.1f MiB".format(bytes / 1048576.0)
    else -> "%.2f GiB".format(bytes / 1073741824.0)
}

internal fun latestDeviceRoute(history:List<DeviceSyncReport>)=history.lastOrNull()?.route
internal fun resetWifiContact(before:DeviceSyncSettings,after:DeviceSyncSettings)=
    before.desktop!=after.desktop || before.code!=after.code || after.paused || after.tier<2 || after.relayOnly
