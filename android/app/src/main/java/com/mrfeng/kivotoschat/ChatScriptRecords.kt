package com.mrfeng.kivotoschat

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

private val hiddenStatuses = setOf("withdrawn", "revoked", "pending", "streaming", "error", "context")
internal fun chatScriptRows(room: Conversation, user: String): JSONArray {
    val visible = room.messages.filter { it.mode == room.mode && it.status !in hiddenStatuses }
    return JSONArray(visible.sortedWith(ChatOrder.comparator).map { row ->
        JSONObject().put("id", row.id).put("name", if (row.mine) user else row.speaker.ifBlank { room.name })
            .put("text", row.text).put("mine", row.mine).put("system",row.scriptSystem).put("hidden",row.scriptHidden)
    })
}

private fun JSONObject.field(key: String, max: Int, allowEmpty: Boolean = false): String {
    val value = get(key)
    require(value is String && value.length <= max && (allowEmpty || value.isNotBlank())) { "字段 $key 无效" }
    return value
}

internal fun applyChatScriptEdit(room: Conversation, request: JSONObject): Conversation {
    if(request.getString("op")=="rotate"){
        val visible=room.messages.filter{it.mode==room.mode && it.status !in hiddenStatuses}.sortedWith(ChatOrder.comparator)
        val begin=request.getInt("begin");val middle=request.getInt("middle");val end=request.getInt("end")
        require(begin in 0..middle && middle<=end && end<=visible.size)
        val ids=request.getJSONArray("ids")
        require(ids.length()==end-begin && (begin until end).all{visible[it].id==ids.getString(it-begin)}){"楼层已经变化"}
        if(begin==middle||middle==end)return room
        val order=visible.take(begin)+visible.subList(middle,end)+visible.subList(begin,middle)+visible.drop(end)
        val touched=visible.subList(begin,end).mapTo(mutableSetOf()){it.turn?.at?:it.time}
        val moved=order.mapIndexed{i,r->val at=visible[i].turn?.at?:visible[i].time
            if(at in touched)r.copy(turn=ChatTurn("th-slot-"+i.toString().padStart(12,'0'),at)) else r}
        val displayed=visible.mapTo(hashSetOf()){it.id};var pos=0
        return room.copy(messages=room.messages.map{if(it.id in displayed)moved[pos++] else it})
    }
    val changes = request.getJSONArray("changes")
    require(changes.length() <= 200) { "一次最多修改 200 个楼层" }
    val op = request.getString("op")
    if (op == "append") {
        val next = room.messages.toMutableList()
        for (i in 0 until changes.length()) {
            val row = changes.getJSONObject(i)
            val role = row.getString("role")
            require(role in setOf("user","assistant","system")) { "消息身份无效" }
            val id = UUID.randomUUID().toString()
            val now = System.currentTimeMillis()
            next += ChatMessage(id = id, mode = room.mode, detail = if(chatHtmlPatternForTrust(row.optString("text")))scriptFloorStamp(row.getString("text")) else "", text = row.field("text", 24000),
                scriptHidden = if(row.has("hidden"))row.get("hidden") as Boolean else false,scriptSystem = role=="system",mine = role == "user", speaker = row.field("name", 200, true), time = now,
                turn = ChatOrder.next(id, next, emptyList(), now))
        }
        val appended=room.copy(messages=next)
        if(request.opt("before") is String && changes.length()>0){
            val visible=next.filter{it.mode==room.mode&&it.status !in hiddenStatuses}.sortedWith(ChatOrder.comparator)
            val begin=visible.indexOfFirst{it.id==request.getString("before")};require(begin>=0){"插入位置已变化"}
            return applyChatScriptEdit(appended,JSONObject().put("op","rotate").put("begin",begin).put("middle",visible.size-changes.length())
                .put("end",visible.size).put("ids",JSONArray(visible.drop(begin).map{it.id})))
        }
        return appended
    }
    require(op == "replace" || op == "delete") { "未知楼层操作" }
    val edits = (0 until changes.length()).map(changes::getJSONObject).associateBy { it.field("id",160) }.toMutableMap()
    require(edits.size == changes.length()) { "重复的楼层" }
    val next = room.messages.map { row ->
        val edit = edits.remove(row.id) ?: return@map row
        require(row.mode == room.mode && row.status !in hiddenStatuses && edit.getString("before") == row.text) { "记录已变化，请重新读取当前会话" }
        if (op == "replace") {
            val role=if(row.scriptSystem)"system" else if(row.mine)"user" else "assistant"
            require((!edit.has("beforeHidden") || edit.get("beforeHidden")==row.scriptHidden) &&
                (!edit.has("beforeRole") || edit.get("beforeRole")==role)){"楼层属性已变化"}
            val newRole=if(edit.has("role"))edit.getString("role") else role
            require(newRole in setOf("system","assistant","user"))
            row.copy(text=if(edit.has("text"))edit.field("text",24000) else row.text,
                scriptHidden=if(edit.has("hidden"))edit.get("hidden") as Boolean else row.scriptHidden,
                mine=newRole=="user",scriptSystem=newRole=="system")
        }
        else row.copy(status = "withdrawn", text = "", attachments = emptyList(), stickerId = "", favorite = false)
    }
    require(edits.isEmpty()) { "记录已变化，请重新读取当前会话" }
    return room.copy(messages = next)
}

internal fun scriptWorldBook(book: WorldBook): JSONObject {
    val entries = JSONArray(book.entries.map { e ->
        JSONObject().put("id",e.id).put("name",e.title).put("content",e.content).put("enabled",e.enabled)
            .put("keys",JSONArray(e.keys)).put("secondary",JSONArray(e.secondary)).put("selective",e.selective)
            .put("constant",e.constant).put("order",e.priority)
    })
    return JSONObject().put("revision", worldBookJson(book).toString()).put("entries", entries)
}

internal fun applyScriptWorldBook(book: WorldBook, patch: JSONObject): WorldBook {
    require(worldBookJson(book).toString() == patch.getString("revision")) { "世界书已变化，请重新读取" }
    val entries = patch.getJSONArray("entries")
    require(entries.length() <= MAX_WORLD_BOOK_ENTRIES)
    val original = book.entries.associateBy { it.id }
    val next = book.copy(entries = (0 until entries.length()).map { i ->
        val e = entries.getJSONObject(i)
        fun keys(field: String): List<String> {
            val a = e.getJSONArray(field)
            return (0 until a.length()).map { a.get(it) as String }
        }
        val id = e.field("id",100)
        (original[id] ?: WorldEntry(id=id, title="",content="")).copy(
            title=e.field("name",80),content=e.field("content",2400),enabled=e.get("enabled") as Boolean,
            keys=keys("keys"),secondary=keys("secondary"),selective=e.get("selective") as Boolean,
            constant=e.get("constant") as Boolean,priority=e.get("order") as Int)
    })
    worldBookJson(next)
    return next
}