package com.mrfeng.kivotoschat

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

internal fun appendFailureNotice(rows:List<JSONObject>,notice:JSONObject):List<JSONObject> =
    (rows.filterNot {it.optString("id")==notice.getString("id")&&it.optString("owner")==notice.getString("owner")}+notice).takeLast(30)
internal fun matchingFailure(rows:List<JSONObject>,owner:String,mode:String)=rows.firstOrNull {it.optString("owner")==owner&&it.optString("mode")==mode}
internal class FinalFailureStore(context:Context) {
    private val prefs=context.getSharedPreferences("final-failure-notices-v1",Context.MODE_PRIVATE)
    fun read():List<JSONObject> = runCatching {val a=JSONArray(prefs.getString("rows","[]"));(0 until a.length()).map {a.getJSONObject(it)}}.getOrDefault(emptyList())
    fun put(owner:String,mode:String,id:String,title:String,message:String){check(prefs.edit().putString("rows",JSONArray(appendFailureNotice(read(),JSONObject().put("owner",owner).put("mode",mode).put("id",id).put("title",title).put("message",message.take(2000)))).toString()).commit())}
    fun dismiss(owner:String,id:String){check(prefs.edit().putString("rows",JSONArray(read().filterNot {it.optString("owner")==owner&&it.optString("id")==id}).toString()).commit())}
}
