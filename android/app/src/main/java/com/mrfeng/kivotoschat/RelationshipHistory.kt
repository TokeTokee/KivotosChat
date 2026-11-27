package com.mrfeng.kivotoschat

import org.json.JSONArray
import org.json.JSONObject

internal data class RelationshipRevision(
    val time: Long, val before: RoleRelationship?, val after: RoleRelationship?
) {
    val edge get() = requireNotNull(after ?: before)

    fun json() = JSONObject().put("time", time)
        .put("before", before?.let { relationshipsJson(listOf(it)).getJSONObject(0) })
        .put("after", after?.let { relationshipsJson(listOf(it)).getJSONObject(0) })
}

internal fun relationshipHistoryFromJson(rows: JSONArray?): List<RelationshipRevision> =
    if (rows == null) emptyList() else (0 until rows.length()).mapNotNull { index ->
        runCatching {
            val row = rows.getJSONObject(index)
            fun read(name: String) = row.optJSONObject(name)?.let { readRelationships(JSONArray().put(it).toString()).single() }
            RelationshipRevision(row.getLong("time"), read("before"), read("after")).takeIf { revision ->
                revision.time > 0 && (revision.before != null || revision.after != null)
            }
        }.getOrNull()
    }

internal fun relationshipRevisions(
    before: List<RoleRelationship>, after: List<RoleRelationship>, now: Long
): List<RelationshipRevision> {
    fun key(edge: RoleRelationship) = setOf(edge.first, edge.second)
    val old = before.associateBy(::key)
    val new = after.associateBy(::key)
    return (old.keys + new.keys).mapNotNull { pair ->
        val next = new[pair]
        val previous = old[pair]?.let { if (next == null) it else it.oriented(next.first) }
        if (previous == next) null else RelationshipRevision(now, previous, next)
    }
}

internal fun remapRelationshipHistory(
    history: List<RelationshipRevision>, original: List<Conversation>, copies: List<Conversation>
): List<RelationshipRevision> = history.mapNotNull { change ->
    fun remap(edge: RoleRelationship?): RoleRelationship? =
        edge?.let { remapBackupRelationships(listOf(it), original, copies).singleOrNull() }
    val before = remap(change.before)
    val after = remap(change.after)
    if (before == null && after == null) null else change.copy(before = before, after = after)
}

internal fun relationshipsAt(
    current: List<RoleRelationship>, history: List<RelationshipRevision>, time: Long
): List<RoleRelationship> = history.asReversed().filter { it.time > time }.fold(current) { rows, change ->
    updateRelationships(rows, change.before ?: change.edge.copy(label = ""))
}
