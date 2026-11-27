package com.mrfeng.kivotoschat

import java.util.Locale
import java.util.UUID

internal data class MemoryEntry(
    val id: String = UUID.randomUUID().toString(),
    val topic: String,
    val text: String,
    val keywords: List<String> = emptyList(),
    val pinned: Boolean = false,
    val enabled: Boolean = true,
    val sourceIds: List<String> = emptyList(),
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val origin: String = "unknown",
    val autoKind:String="",val subjects:List<String> = emptyList(),val autoEvidence:List<MemoryEvidence> = emptyList(),
    val sourceVersions:List<String> = emptyList()
)

internal data class MemoryEvidence(val messageId: String, val quote: String)

internal fun evidenceIsSupported(evidence: List<MemoryEvidence>, userSources: Map<String, String>): Boolean =
    evidence.size in 1..4 && evidence.all { it.quote.length in 2..500 && userSources[it.messageId]?.contains(it.quote) == true }

internal fun normalizedTopic(value: String): String = value.trim().lowercase(Locale.ROOT)
    .filter { it.isLetterOrDigit() }

internal fun validateMemory(memory: MemoryEntry) {
    require(memory.sourceVersions.isEmpty() || memory.sourceVersions.size==memory.sourceIds.size && memory.sourceVersions.size<=4 && memory.sourceVersions.all{it.matches(Regex("[0-9a-z]+-[0-9a-f]{1,8}"))})
    require(memory.autoKind in setOf("","explicit","role-relation","stage-scene","history-quote") && memory.subjects.size<=5 && memory.subjects.all{it.length in 1..100} && memory.subjects.distinct().size==memory.subjects.size)
    require(memory.autoEvidence.size<=4 && memory.autoEvidence.all{it.messageId.length in 1..100&&it.quote.length in 2..500})
    if(memory.autoKind.isNotBlank())require(memory.autoEvidence.isNotEmpty()&&memory.sourceIds==memory.autoEvidence.map{it.messageId}.distinct())
    if(memory.autoKind=="role-relation")require(memory.subjects.size==1&&memory.autoEvidence.size==2)
    require(normalizedTopic(memory.topic).isNotEmpty() && memory.topic.length <= 40) { "主题请填写 1–40 个字符。" }
    require(memory.text.isNotBlank() && memory.text.length <= 500) { "记忆内容请填写 1–500 个字符。" }
    require(memory.keywords.size <= 8 && memory.keywords.all { it.isNotBlank() && it.length <= 24 }) { "最多 8 个关键词，每个不超过 24 个字符。" }
}

// Small, inspectable lexical retriever. No embedding service or extra API calls.
private fun terms(value: String): Set<String> {
    val normalized = value.lowercase(Locale.ROOT)
    val result = mutableSetOf<String>()
    Regex("[a-z0-9_]{2,}").findAll(normalized).forEach { result.add(it.value) }
    Regex("[\\p{IsHan}]+").findAll(normalized).forEach { match ->
        val chars = match.value
        if (chars.length == 1) result.add(chars)
        else chars.windowed(2).forEach { result.add(it) }
    }
    return result - setOf("老师", "用户", "我们", "你们", "这个", "那个", "什么", "一下")
}

internal fun memoryLine(memory: MemoryEntry): String =
    "- ["+memoryOriginLabel(memory.origin)+"] "+memory.topic+"："+memory.text

internal fun currentMemoryWording(m:MemoryEntry):MemoryEntry{
    val prefix="在虚构剧情中，用户原话："
    val name=m.topic.removePrefix("角色约定：")
    val oldRelation="【本会话虚构关系】用户向"+name+"提出求婚，该角色在聊天中明确答应。后续按双方约定的伴侣关系延续，不代表现实婚姻或其他角色也已答应。"
    val text=when{
        m.autoKind=="explicit" && m.origin=="story" && m.text.startsWith(prefix) &&
            m.autoEvidence.singleOrNull()?.quote?.contains(m.text.removePrefix(prefix))==true ->
                "用户原话："+m.text.removePrefix(prefix)
        m.autoKind=="role-relation" && m.text==oldRelation -> partnerPromise(name)
        else -> m.text.replace(Regex("^【本会话虚构(?:关系|消息|剧情)】"),"").replace(Regex("，?不代表现实婚姻或其他角色也已答应。?$"),"。")
    }
    return if(text==m.text)m else m.copy(text=text)
}

internal fun partnerPromise(name:String)="用户向"+name+"求婚，"+name+"答应了。两人约定以伴侣相处。"

internal fun normalizeMemoryOrigin(value: String) = if (value in listOf("dialogue", "story", "mixed", "manual")) value else "unknown"
internal fun memoryOriginLabel(value: String): String = when (normalizeMemoryOrigin(value)) {
    "dialogue" -> "手机对话"
    "story" -> "剧情经历"
    "mixed" -> "对话与剧情混合"
    "manual" -> "手动设定"
    else -> "来源未分类"
}
internal fun inferMemoryOrigin(messages: List<ChatMessage>): String {
    if (messages.isEmpty()) return "unknown"
    val modes = messages.map { normalizeMode(it.mode) }.toSet()
    return if (modes.size > 1) "mixed" else modes.first()
}

internal fun selectMemories(
    memories: List<MemoryEntry>, query: String, maxChars: Int = 2400, maxCount: Int = 8
): List<MemoryEntry> {
    return recallMemoryPlan(memories,query,maxChars,maxCount).filter{it.selected}.map{it.memory.copy(text=it.promptText)}
}

internal fun upsertMemory(existing: List<MemoryEntry>, replacement: MemoryEntry): List<MemoryEntry> {
    validateMemory(replacement)
    val conflict = existing.any { it.id != replacement.id && normalizedTopic(it.topic) == normalizedTopic(replacement.topic) }
    require(!conflict) { "已有同主题记忆，请选择替换该条记录，或修改主题。" }
    return if (existing.any { it.id == replacement.id }) existing.map { if (it.id == replacement.id) replacement else it }
    else existing + replacement
}
