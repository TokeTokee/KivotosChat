package com.mrfeng.kivotoschat

internal const val FILE_ASSISTANT_LABEL = "文件助手"
private const val ASSISTANT_OPERATION = "assistant-operation"
private val receiptPrefixes = listOf("dependent-workflow:", "computer-workflow:", "mobile-tool:",
    "research-chat:", "mobile-discovery:", "assistant-task:", "file-result:")
private val oldRoleReceiptId = Regex("^[a-fA-F0-9-]{36}-voice-(?:start|end)-.+$")

internal fun ChatMessage.asAssistantOperation(): ChatMessage = copy(detail = ASSISTANT_OPERATION)

internal fun isFileAssistantReceipt(message: ChatMessage): Boolean = !message.mine &&
    (message.taskPending || message.text.startsWith("【任务回执 · ") ||
        receiptPrefixes.any { message.detail.startsWith(it) })

internal fun isAssistantOperation(message: ChatMessage): Boolean =
    message.detail == ASSISTANT_OPERATION || isFileAssistantReceipt(message) ||
        (!message.mine && oldRoleReceiptId.matches(message.id))

internal fun roleConversationHistory(messages: List<ChatMessage>): List<ChatMessage> {
    val excluded = mutableSetOf<String>()
    val visible=messages.filterNot{it.scriptHidden}
    for ((index, message) in visible.withIndex()) {
        if (!isAssistantOperation(message)) continue
        excluded += message.id
        if (message.mine) continue
        if (message.replyToId.isNotBlank()) excluded += message.replyToId
        else if (message.text.startsWith("【任务回执 · ")) excluded += message.id.substringBeforeLast('-') + "-request"
        else if (message.detail.startsWith("dependent-workflow:")) {
            // Old mixed flow requests were written immediately before their receipts.
            visible.getOrNull(index - 1)?.takeIf {
                it.mine && it.mode == message.mode && mixedWorkflowCommand(it.text) != null
            }?.let { excluded += it.id }
        }
    }
    return if (excluded.isEmpty()) visible else visible.filterNot {
        it.id in excluded || (!it.mine && it.replyToId in excluded)
    }
}
