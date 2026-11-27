package com.mrfeng.kivotoschat

/** Navigation only. Never accepts credentials, message content or remote commands. */
internal fun conversationFromLink(value: String?): String? = try {
    val uri = java.net.URI(value ?: "")
    if (uri.scheme != "kivotoschat" || uri.host != "chat" || uri.rawUserInfo != null ||
        uri.port != -1 || uri.rawQuery != null || uri.rawFragment != null) null
    else uri.rawPath.removePrefix("/").takeIf { it.matches(Regex("[A-Za-z0-9_-]{1,100}(/(dialogue|story)(/[A-Za-z0-9_-]{1,100})?)?")) }?.substringBefore('/')
} catch (_: Exception) { null }

internal fun modeFromLink(value: String?): String? = if (conversationFromLink(value) == null) null else
    value?.split('/')?.getOrNull(4)?.takeIf { it == "dialogue" || it == "story" }

internal fun messageIdFromLink(value: String?): String? = if (conversationFromLink(value) == null) null else
    value?.split('/')?.getOrNull(5)
