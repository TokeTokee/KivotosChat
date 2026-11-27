package com.mrfeng.kivotoschat

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

internal data class ChatReading(val anchor:String,val offset:Int,val through:String)
internal fun readingJson(r:ChatReading)=JSONObject().put("anchor",r.anchor).put("offset",r.offset).put("through",r.through)
internal fun readingFromJson(raw:String)=runCatching{JSONObject(raw).let{ChatReading(it.getString("anchor"),it.optInt("offset").coerceAtLeast(0),it.getString("through"))}}.getOrNull()
internal fun unreadSince(messages:List<ChatMessage>,r:ChatReading?):Int {
    if(r==null)return 0
    val index=messages.indexOfFirst{it.id==r.through};if(index<0)return 0
    return messages.drop(index+1).count{!it.syncedHistory&&!it.mine&&it.status in setOf("complete","proactive","context")&&(it.text.isNotBlank()||it.stickerId.isNotBlank()||it.attachments.isNotEmpty())}
}
// Looking up an old quote or rereading history must never make previously seen messages new again.
internal fun advanceChatReading(previous: ChatReading?, current: ChatReading, messages: List<ChatMessage>): ChatReading {
    if (previous == null) return current
    val previousIndex = messages.indexOfFirst { it.id == previous.through }
    val currentIndex = messages.indexOfFirst { it.id == current.through }
    return if (previousIndex > currentIndex) previous else current
}

internal data class ChatNavigation(val reading: ChatReading? = null, val quote: String? = null)

internal class ChatReadingStore(context:Context){
    private val prefs=context.getSharedPreferences("chat-reading-v1",0)
    private fun key(scope:String)=researchHash(scope.toByteArray())
    fun read(scope:String)=readingFromJson(prefs.getString(key(scope),"").orEmpty())
    fun save(scope:String,r:ChatReading){prefs.edit().putString(key(scope),readingJson(r).toString()).apply()}

    fun quote(scope: String): String? = prefs.getString("quote:" + key(scope), null)

    fun saveQuote(scope: String, id: String?) {
        prefs.edit().putString("quote:" + key(scope), id).apply()
    }

    fun backup(chats: List<Conversation>): JSONArray = JSONArray().apply {
        for (chat in chats) for (mode in listOf("dialogue", "story")) {
            val scope = chat.id + ":" + mode
            val reading = read(scope)
            val quote = quote(scope)
            if (reading != null || quote != null) {
                put(JSONObject().put("role", chat.id).put("mode", mode)
                    .put("reading", reading?.let(::readingJson)).put("quote", quote))
            }
        }
    }

    fun restore(source: List<Conversation>, restored: List<Conversation>, states: Map<String, ChatNavigation>) {
        for ((original, copy) in source.zip(restored)) for (mode in listOf("dialogue", "story")) {
            val state = states[original.id + ":" + mode] ?: continue
            val scope = copy.id + ":" + mode
            state.reading?.let { save(scope, it) }
            state.quote?.let { saveQuote(scope, it) }
        }
    }
}

internal fun readBackupChatNavigation(rows: JSONArray, chats: List<Conversation>): Map<String, ChatNavigation> {
    require(rows.length() <= chats.size * 2) { "备份阅读位置条数异常。" }
    val byId = chats.associateBy { it.id }
    return buildMap {
        for (i in 0 until rows.length()) {
            val row = rows.getJSONObject(i)
            val role = row.getString("role")
            val mode = row.getString("mode")
            val chat = byId[role]
            require(chat != null && mode in listOf("dialogue", "story")) { "备份阅读位置归属无效。" }
            val scope = role + ":" + mode
            require(!containsKey(scope)) { "备份阅读位置重复。" }
            val byMessage = chat.messages.filter { it.mode == mode && it.status != "context" }.associateBy { it.id }
            val reading = row.optJSONObject("reading")?.toString()?.let(::readingFromJson)
                ?.takeIf { it.anchor in byMessage && it.through in byMessage }
            val quote = row.optString("quote").takeIf { byMessage[it]?.let(::canQuoteChatMessage) == true }
            put(scope, ChatNavigation(reading, quote))
        }
    }
}
