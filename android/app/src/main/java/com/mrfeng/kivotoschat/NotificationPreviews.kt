package com.mrfeng.kivotoschat

import org.json.JSONArray
import org.json.JSONObject

internal data class MessageNotificationPreview(val id: String, val owner: String, val mode: String,
    val sender: String, val name: String, val text: String, val time: Long, val order: Int, val anchor: String?,
    val avatarId: String = "", val placeholder: Boolean = false, val cloudMessageId: String? = null)

internal fun notificationEllipsis(raw: String, limit: Int): String {
    val text = raw.trim().replace(Regex("\\s+"), " ")
    return if (text.codePointCount(0, text.length) <= limit) text
        else text.substring(0, text.offsetByCodePoints(0, limit - 1)) + "…"
}

internal fun mergeNotificationPreviews(old: List<MessageNotificationPreview>,
    additions: List<MessageNotificationPreview>): List<MessageNotificationPreview> =
    (additions.asReversed() + old).distinctBy { it.owner to it.id }
        .sortedWith(compareByDescending<MessageNotificationPreview> { it.time }.thenByDescending { it.order })

internal fun latestNotificationPerSender(rows: List<MessageNotificationPreview>): Map<String, MessageNotificationPreview> =
    rows.distinctBy { it.sender }.associateBy { it.sender }

internal fun retainNotificationPreviews(rows: List<MessageNotificationPreview>): List<MessageNotificationPreview> =
    rows.distinctBy { Triple(it.sender, it.owner, it.mode) }.take(32)

internal fun encodeNotificationPreviews(rows: List<MessageNotificationPreview>): String = JSONArray(rows.map {
    JSONObject().put("id", it.id).put("owner", it.owner).put("mode", it.mode).put("sender", it.sender)
        .put("name", it.name).put("text", it.text).put("time", it.time).put("order", it.order).put("anchor", it.anchor)
        .put("avatarId", it.avatarId).put("placeholder", it.placeholder).put("cloudMessageId", it.cloudMessageId)
}).toString()

internal fun readNotificationPreviews(raw: String): List<MessageNotificationPreview> = runCatching {
    val rows = JSONArray(raw)
    (0 until minOf(32, rows.length())).map {
        val x = rows.getJSONObject(it)
        MessageNotificationPreview(x.getString("id"), x.getString("owner"), x.getString("mode"),
            x.getString("sender"), x.getString("name"), x.getString("text"), x.getLong("time"),
            x.getInt("order"), x.optString("anchor").takeIf(String::isNotEmpty), x.optString("avatarId"), x.optBoolean("placeholder"),
            x.optString("cloudMessageId").takeIf(String::isNotEmpty))
    }
}.getOrDefault(emptyList())
