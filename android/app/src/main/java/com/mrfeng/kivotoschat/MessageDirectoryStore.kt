package com.mrfeng.kivotoschat

import android.content.Context
import org.json.JSONArray

/** Hiding a card never removes its conversation. A new incoming message makes it visible again. */
internal class MessageDirectoryStore(context:Context) {
    private val prefs=context.getSharedPreferences("message-directory-hidden-v1",0)
    fun hide(c:Conversation) {
        val incoming=c.messages.filter{!it.mine}.map{it.id}
        check(prefs.edit().putString(c.id,JSONArray(incoming).toString()).commit())
    }
    fun restore(id:String){check(prefs.edit().remove(id).commit())}
    fun hidden(c:Conversation):Boolean {
        val raw=prefs.getString(c.id,null) ?: return false
        val known=runCatching{val a=JSONArray(raw);List(a.length()){a.getString(it)}.toSet()}.getOrDefault(emptySet())
        return c.messages.none{!it.mine&&it.status !in setOf("streaming","queued","withdrawn")&&it.id !in known}
    }
}
