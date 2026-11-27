package com.mrfeng.kivotoschat

import org.json.JSONArray
import org.json.JSONObject

internal data class MemoryRevision(val time: Long, val id: String, val previous: MemoryEntry?)
internal data class WorldBookRevision(val time: Long, val previous: WorldBook)

internal data class BranchHistory(
    val memories: List<MemoryRevision> = emptyList(),
    val books: List<WorldBookRevision> = emptyList()
) {
    fun json() = JSONObject().put("memories", JSONArray(memories.map {
        JSONObject().put("time", it.time).put("id", it.id)
            .put("previous", it.previous?.let { memory -> memoriesToJson(listOf(memory)) })
    })).put("books", JSONArray(books.map {
        JSONObject().put("time", it.time).put("worldBook", worldBookJson(it.previous))
    }))

    fun memoriesAt(current: List<MemoryEntry>, time: Long): List<MemoryEntry> {
        val rows = current.associateBy { it.id }.toMutableMap()
        memories.asReversed().filter { it.time > time }.forEach {
            val old = it.previous
            if (old == null) rows.remove(it.id) else rows[it.id] = old
        }
        return rows.values.filter { it.createdAt <= time && it.updatedAt <= time }
    }

    fun bookAt(current: WorldBook, time: Long): WorldBook =
        books.firstOrNull { it.time > time }?.previous ?: current
}

internal fun branchHistoryFromJson(data: JSONObject?): BranchHistory {
    fun <T> read(name: String, limit: Int, parse: (JSONObject) -> T): List<T> {
        val rows = data?.optJSONArray(name) ?: return emptyList()
        return (maxOf(0, rows.length() - limit) until rows.length()).mapNotNull {
            runCatching { parse(rows.getJSONObject(it)) }.getOrNull()
        }.toList()
    }
    return BranchHistory(
        read("memories", 120) {
            MemoryRevision(it.getLong("time"), it.getString("id"), memoriesFromJson(it.optJSONArray("previous")).singleOrNull())
        },
        read("books", 4) { WorldBookRevision(it.getLong("time"), worldBookFromConversation(it)) }
    )
}

internal fun Conversation.recordBranchHistory(before: Conversation?, now: Long = System.currentTimeMillis()): Conversation {
    if (before == null || temporary || (memories == before.memories && worldBook == before.worldBook)) return this
    val old = before.memories.associateBy { it.id }
    val new = memories.associateBy { it.id }
    val changes = (old.keys + new.keys).mapNotNull { id ->
        if (old[id] == new[id]) null else MemoryRevision(now, id, old[id])
    }
    val bookChanges = if (worldBook == before.worldBook) emptyList() else listOf(WorldBookRevision(now, before.worldBook))
    return copy(branchHistory = BranchHistory((before.branchHistory.memories + changes).takeLast(120),
        (before.branchHistory.books + bookChanges).takeLast(4)))
}
