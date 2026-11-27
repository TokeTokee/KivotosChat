package com.mrfeng.kivotoschat
import org.json.JSONObject

// Display names are historical labels, never identity keys. Older group records remain unresolved.
internal fun messageActorId(c: Conversation, message: ChatMessage): String = when {
    message.mine -> ""
    message.speakerId.isNotBlank() -> message.speakerId
    c.members.isEmpty() -> c.id
    else -> ""
}
internal fun messageSource(c: Conversation, message: ChatMessage): JSONObject = JSONObject()
    .put("conversationId", c.id).put("messageId", message.id)
    .put("actorType", if (message.mine) "user" else if (messageActorId(c,message).isNotBlank()) "character" else "unknown_character")
    .put("actorId", messageActorId(c,message))
    .put("speakerName", if (message.mine) "用户" else message.speaker.ifBlank { if (c.members.isEmpty()) c.name else "身份未确认" })
    .put("mine", message.mine).put("mode", message.mode)
    .put("time", java.time.Instant.ofEpochMilli(message.time).atZone(java.time.ZoneId.of("Asia/Shanghai")).toString())
    .put("text", message.text)
