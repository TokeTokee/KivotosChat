package com.mrfeng.kivotoschat

import org.json.JSONArray
import org.json.JSONObject

internal val syncGroups = linkedMapOf("world" to "世界线设置","profile" to "角色资料与会话设置","dialogue" to "手机对话","story" to "剧情与演出","memory" to "角色记忆","relationship" to "关系环","social" to "动态与评论","context" to "世界资料与收藏表情","files" to "共享文件","addons" to "酒馆脚本与资料（全部角色）")
internal data class SyncSelection(val groups:Set<String> = syncGroups.keys-"addons", val roles:Set<String>? = null) {
    fun json() = JSONObject().put("groups", JSONArray(groups.toList())).put("roles",roles?.let { JSONArray(it.sorted()) } ?: JSONObject.NULL)
    fun has(role:String) = roles == null || role=="local-user" || role in roles
}
internal data class SyncScope(val rev:String="", val source:String="merge", val phone:SyncSelection=SyncSelection(),val desktop:SyncSelection=SyncSelection(),val mirror:Boolean=false) {
    fun json() = JSONObject().put("rev",rev).put("source",source).put("mirror",mirror && source!="merge").put("phone",phone.json()).put("desktop",desktop.json())
    fun selection(side:String)=if(side=="phone")phone else desktop
    fun permits(side:String,key:String,value:JSONObject?,lane:String=""):Boolean {
        val sel=selection(side)
        if(source!="merge" && source!=side || sel.groups.isEmpty())return false
        val parts=key.split('/')
        val owner=parts.getOrElse(1){""}; val id=parts.getOrElse(2){""}
        return when(val kind=parts[0]){
            "transfer"->"dialogue" in sel.groups
            "reset"->sel.has(owner) && sel.groups.containsAll(listOf("dialogue","story","memory"))
            "pref"->"profile" in sel.groups && (owner=="base" || sel.has(owner))
            "calendar"->"profile" in sel.groups
            "addon"->sel.roles==null && "addons" in sel.groups
            "filepref"->"profile" in sel.groups && (if(owner=="global")id=="default" else owner=="room" && sel.has(id))
            "world"->true
            "room","grant"->sel.has(owner)
            "relationship"->"relationship" in sel.groups && sel.has(owner) && sel.has(id)
            "message"->{val m=value?.optString("mode")?:lane
                sel.has(owner) && (if(m in setOf("story","dialogue")) m in sel.groups else "story" in sel.groups && "dialogue" in sel.groups)}
            "chapter"->"story" in sel.groups && (sel.roles==null || value?.optJSONArray("refs")?.let{r->(0 until r.length()).all{sel.has(r.optString(it).substringBefore('/'))}}==true)
            "post","like","comment"->"social" in sel.groups && sel.has(id) && (kind!="like" || sel.has(parts.last())) && (kind!="comment" || value==null || sel.has(value.optString("author","local-user")))
            "media"->{
                val slot=value?.optString("slot") ?: lane.substringBefore('/')
                val actor=value?.optString("owner") ?: lane.substringAfter('/',"")
                if(slot.isEmpty()) sel.roles==null && sel.groups.containsAll(listOf("profile","context"))
                else sel.has(actor) && (if(slot=="avatar"||slot=="cover") "profile" else "context") in sel.groups
            }
            "wlore","wref","study"->"context" in sel.groups
            else->sel.has(owner) && (if(kind=="memory")"memory" else "context") in sel.groups
        }
    }
    fun allowsFile(side:String,room:String)=(source=="merge"||source==side)&&"files" in selection(side).groups && (selection(side).roles==null || room==TRANSFER_ID || room.isNotBlank() && selection(side).has(room))
    companion object {
        fun read(v:JSONObject?):SyncScope {
            if(v==null || !Regex("[0-9]{13}-[a-f0-9-]{36}").matches(v.optString("rev")) || v.optString("source") !in setOf("merge","phone","desktop"))return SyncScope()
            fun sel(k:String):SyncSelection {val s=v.getJSONObject(k);val g=s.getJSONArray("groups");val r=s.optJSONArray("roles")
                return SyncSelection((0 until g.length()).map(g::getString).filter(syncGroups::containsKey).toSet(),r?.let{(0 until it.length()).map(it::getString).toSet()})}
            return SyncScope(v.getString("rev"),v.getString("source"),sel("phone"),sel("desktop"),v.optBoolean("mirror")&&v.optString("source")!="merge")
        }
    }
}

internal fun mirrorRecord(key:String)=key.substringBefore('/') !in setOf("world","room","grant","filepref","addon")
