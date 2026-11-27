package com.mrfeng.kivotoschat

internal fun draftKey(id: String, mode: String): String = "${id.length}:$id:${normalizeMode(mode)}"
internal fun draftFor(drafts: Map<String, String>, id: String, mode: String): String = drafts[draftKey(id, mode)].orEmpty()
internal fun hasConversationDraft(drafts: Map<String, String>, id: String): Boolean =
    listOf("dialogue", "story").any { draftFor(drafts, id, it).isNotBlank() }
internal fun clearConversationDrafts(drafts: Map<String, String>, ids: Set<String>): Map<String, String> =
    drafts - ids.flatMap { listOf(draftKey(it,"dialogue"), draftKey(it,"story")) }.toSet()

internal fun backupDrafts(chats: List<Conversation>, drafts: Map<String, String>): org.json.JSONArray = org.json.JSONArray().apply {
    chats.forEach { c -> listOf("dialogue", "story").forEach { mode ->
        val text = draftFor(drafts, c.id, mode)
        if (text.isNotEmpty()) put(org.json.JSONObject().put("role",c.id).put("mode",mode).put("text",text))
    } }
}
internal fun readBackupDrafts(rows: org.json.JSONArray, chats: List<Conversation>): Map<String,String> {
    require(rows.length() <= chats.size * 2) { "备份草稿条数异常。" }
    val ids = chats.map { it.id }.toSet()
    val result = mutableMapOf<String,String>()
    for (i in 0 until rows.length()) {
        val row=rows.getJSONObject(i)
        val id=row.getString("role"); val mode=row.getString("mode")
        require(id in ids && mode in listOf("dialogue","story") && row.get("text") is String) { "备份草稿归属或格式无效。" }
        val key=draftKey(id,mode)
        require(key !in result) { "备份草稿重复。" }
        result[key]=row.getString("text")
    }
    return result
}
internal fun restoreDrafts(source: List<Conversation>, restored: List<Conversation>, drafts: Map<String,String>): Map<String,String> {
    require(source.size == restored.size)
    return buildMap {
        source.zip(restored).forEach { (old, new) -> listOf("dialogue","story").forEach { mode ->
            val text=draftFor(drafts,old.id,mode)
            if (text.isNotEmpty()) put(draftKey(new.id,mode),text)
        } }
    }
}
