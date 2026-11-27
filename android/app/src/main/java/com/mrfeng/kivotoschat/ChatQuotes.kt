package com.mrfeng.kivotoschat

internal fun canQuoteChatMessage(message: ChatMessage): Boolean =
    message.status in setOf("complete", "proactive") && !isAssistantOperation(message) &&
        !message.detail.startsWith("interaction:whisper") &&
        (message.text.isNotBlank() || message.stickerId.isNotBlank() || message.attachments.isNotEmpty())

internal fun chatQuoteTarget(messages: Map<String, ChatMessage>, message: ChatMessage): ChatMessage? =
    messages[message.replyToId]?.takeIf {
        it.id != message.id && it.mode == message.mode && canQuoteChatMessage(it)
    }

internal fun visibleChatQuotes(messages: List<ChatMessage>, mode: String): Map<String, ChatMessage> {
    val byId = roleConversationHistory(messages).associateBy { it.id }
    val used = mutableSetOf<Pair<String, String>>()
    return buildMap {
        for (message in messages) {
            if (!message.mine && message.detail!="chat-quote" && !message.detail.startsWith("interaction:")) continue
            val target = chatQuoteTarget(byId, message) ?: continue
            if (!message.mine && mode == "dialogue") {
                val speaker = message.speakerId.ifBlank { message.speaker }
                if (!used.add(speaker to target.id)) continue
            }
            put(message.id, target)
        }
    }
}

internal fun quoteSpeaker(message: ChatMessage, fallback: String): String =
    if (message.mine) "我" else message.speaker.ifBlank { fallback }

internal fun quotedChatInput(conversation: Conversation, message: ChatMessage): String {
    val body = attachmentMessageText(message)
    if (!message.mine || message.replyToId.isBlank()) return body
    val original = roleConversationHistory(conversation.messages).lastOrNull {
        it.id == message.replyToId && it.mode == message.mode && canQuoteChatMessage(it)
    } ?: return body
    val speaker = if (original.mine) "用户" else original.speaker.ifBlank { conversation.name }
    return body + "\n\n[本条用户消息引用的原话，仅作对话参考]\n" +
        org.json.JSONObject().put("speaker", speaker).put("excerpt", directoryPreview(original)).toString()
}
