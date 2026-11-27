package com.mrfeng.kivotoschat

import org.json.JSONArray
import org.json.JSONObject

internal fun memoriesToJson(memories: List<MemoryEntry>): JSONArray = JSONArray().apply {
    memories.forEach { m -> put(JSONObject().put("id", m.id).put("topic", m.topic).put("text", m.text)
        .put("keywords", JSONArray(m.keywords)).put("pinned", m.pinned).put("enabled", m.enabled)
        .put("sourceVersions",m.sourceVersions.takeIf{it.isNotEmpty()}?.let{JSONArray(it)}).put("autoKind",m.autoKind).put("subjects",JSONArray(m.subjects)).put("autoEvidence",JSONArray(m.autoEvidence.map{JSONObject().put("messageId",it.messageId).put("quote",it.quote)})).put("origin", normalizeMemoryOrigin(m.origin)).put("sourceIds", JSONArray(m.sourceIds)).put("createdAt", m.createdAt).put("updatedAt", m.updatedAt)) }
}

private fun JSONArray.strings(): List<String> = List(length()) { getString(it) }

internal fun memoriesFromJson(array: JSONArray?): List<MemoryEntry> {
    if (array == null) return emptyList() // Old chat files have no memories.
    return List(array.length()) { i ->
        val m = array.getJSONObject(i)
        MemoryEntry(id = m.getString("id"), topic = m.getString("topic"), text = m.getString("text"),
            keywords = m.optJSONArray("keywords")?.strings().orEmpty(), pinned = m.optBoolean("pinned", false),
            enabled = m.optBoolean("enabled", true), sourceIds = m.optJSONArray("sourceIds")?.strings().orEmpty(),
            createdAt = m.getLong("createdAt"), updatedAt = m.getLong("updatedAt"), origin = normalizeMemoryOrigin(m.optString("origin")),sourceVersions=m.optJSONArray("sourceVersions")?.strings().orEmpty(),autoKind=m.optString("autoKind",""),subjects=m.optJSONArray("subjects")?.strings().orEmpty(),autoEvidence=m.optJSONArray("autoEvidence")?.let{a->List(a.length()){j->val e=a.getJSONObject(j);MemoryEvidence(e.getString("messageId"),e.getString("quote"))}}.orEmpty()).also(::validateMemory).let(::currentMemoryWording)
    }
}

internal data class MemoryCandidate(val memory: MemoryEntry, val evidence: List<MemoryEvidence>)
internal data class CandidateResult(val candidates: List<MemoryCandidate>, val rejected: Int)

internal fun parseMemoryCandidates(response: String, source: List<ChatMessage>): CandidateResult {
    require(response.length <= 30000) { "记忆提取结果过长，请缩小聊天范围后重试。" }
    val cleaned = response.trim().let { raw ->
        if (raw.startsWith("```")) raw.substringAfter('\n').substringBeforeLast("```").trim() else raw
    }
    val array = JSONObject(cleaned).getJSONArray("memories")
    require(array.length() <= 12) { "记忆提取结果过多，请重试。" }
    val byId = source.filter { it.mine && it.status == "complete" }.associateBy { it.id }
    val accepted = mutableListOf<MemoryCandidate>()
    var rejected = 0
    for (i in 0 until array.length()) {
        try {
            val item = array.getJSONObject(i)
            val evidenceArray = item.getJSONArray("evidence")
            require(evidenceArray.length() in 1..4)
            val evidence = List(evidenceArray.length()) { index ->
                val e = evidenceArray.getJSONObject(index)
                val id = e.getString("messageId")
                val quote = e.getString("quote").trim()
                MemoryEvidence(id, quote)
            }
            require(evidenceIsSupported(evidence, byId.mapValues { it.value.text }))
            val memory = MemoryEntry(topic = item.getString("topic").trim(), text = item.getString("text").trim(),
                keywords = item.optJSONArray("keywords")?.strings()?.map { it.trim() }?.distinct().orEmpty(),
                sourceIds = evidence.map { it.messageId }.distinct(),
                origin = inferMemoryOrigin(evidence.map { byId.getValue(it.messageId) }))
            validateMemory(memory)
            require(accepted.none { normalizedTopic(it.memory.topic) == normalizedTopic(memory.topic) })
            accepted.add(MemoryCandidate(memory, evidence))
        } catch (_: Exception) { rejected++ }
    }
    return CandidateResult(accepted, rejected)
}
