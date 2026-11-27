package com.mrfeng.kivotoschat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import android.content.Context
import org.json.JSONObject

internal val contextKinds=setOf("reset","pref","transfer","calendar","wlore","wref","lore","reference","review","study","media")
internal fun nativeLoreValue(e:WorldEntry)=JSONObject().put("id",e.id).put("title",e.title)
    .put("keys",if(e.constant)"" else e.keys.joinToString(",")).put("text",e.content).put("enabled",e.enabled)
    .put("secondary",e.secondary.joinToString(",")).put("selective",e.selective).put("caseSensitive",e.caseSensitive)
    .put("scope",e.scope).put("priority",e.priority)
private fun terms(s:String)=s.split(Regex("[,，、;\n]+")).map(String::trim).filter(String::isNotEmpty)
internal fun importedLore(o:JSONObject)=WorldEntry(o.getString("id"),o.getString("title"),o.getString("text"),terms(o.optString("keys")),
    terms(o.optString("secondary")),o.optString("keys").isBlank()&&o.optString("secondary").isBlank(),o.optBoolean("selective"),
    o.optBoolean("caseSensitive"),o.getBoolean("enabled"),o.optInt("priority",100),o.optString("scope","both"),"file")
internal fun nativeDocValue(d:KnowledgeDoc,enabled:Boolean)=JSONObject().put("id",d.id).put("name",d.title).put("text",d.text)
    .put("enabled",enabled&&d.enabled).put("scope",d.scope)
internal fun importedDoc(o:JSONObject)=KnowledgeDoc(o.getString("id"),o.getString("name"),o.getString("text"),o.optString("scope","both"),o.getBoolean("enabled"),"设备同步",0)
internal object DeviceContinuity {
    var shared:Map<String,String> by androidx.compose.runtime.mutableStateOf(emptyMap())
        private set
    fun load(c:Context){
        shared=c.getSharedPreferences("device-continuity-v1",0).all.mapNotNull{(k,v)->(v as? String)?.let{k to it}}.toMap()
        if("calendar/base/profile" !in shared && c.getSharedPreferences("user-profile-v1",0).contains("body")){
            val profile=runCatching{readUserProfile(c)}.getOrNull()?:return
            save(c,shared+("calendar/base/profile" to profile.calendarSyncRow()))
        }
    }
    @Synchronized fun save(c:Context,next:Map<String,String>){
        val edit=c.getSharedPreferences("device-continuity-v1",0).edit()
        (shared.keys-next.keys).forEach(edit::remove)
        next.forEach{(k,v)->if(shared[k]!=v)edit.putString(k,v)}
        check(edit.commit());shared=next
    }
    fun restoreLegacyBooks(c:Context){
        val next=shared.toMutableMap()
        val books=shared.filterKeys{it.startsWith("wlore/")||it.startsWith("lore/")}.entries.groupBy{it.key.substringBeforeLast('/')}
        for(rows in books.values){
            val entries=rows.map{it.key to JSONObject(it.value)}
            if(entries.none{it.second.optBoolean("enabled",true)})for((key,e) in entries)next[key]=e.put("enabled",true).toString()
        }
        if(next!=shared)save(c,next)
    }
    fun migrateGroupBooks(c:Context,rooms:List<Conversation>) {
        val done=c.getSharedPreferences("world-book-inheritance-v1",0)
        val next=shared.toMutableMap()
        val worlds=rooms.filterNot{it.temporary}.groupBy{it.worldline.id}.filterKeys{!done.contains(it)}
        if(worlds.isEmpty())return
        for((world,members) in worlds){
            val group=members.singleOrNull{it.members.isNotEmpty()&&currentWorldEntries(it).isNotEmpty()}
            if(group!=null&&records("wlore",world).isEmpty())for(e in currentWorldEntries(group))
                next["wlore/"+world+"/"+e.id]=nativeLoreValue(e).toString()
        }
        if(next!=shared)save(c,next)
        done.edit().apply{worlds.keys.forEach{putBoolean(it,true)}}.apply()
    }
    fun records(kind:String,scope:String)=shared.filterKeys { it.startsWith("$kind/$scope/") }.values.map(::JSONObject)
}
internal fun contextRows(state:DeviceRows):List<SyncRow> = buildList {
    for(r in state.room){
        for(review in nativeReviews(r)){val key="review/${r.id}/"+review.getString("id");if(key !in state.shared)add(SyncRow(key,review))}
        for(e in r.worldBook.entries)add(SyncRow("lore/${r.id}/${e.id}",nativeLoreValue(e)))
        for(d in r.knowledgeBook.documents)add(SyncRow("reference/${r.id}/${d.id}",nativeDocValue(d,r.knowledgeBook.enabled)))
    }
    val owners=state.room.associateBy{it.id}
    val lines=worldlines(owners.values.toList()).map{it.id}.toSet()
    for(r in state.room)if(r.contextResetAt>0)add(SyncRow("reset/"+r.id+"/history",JSONObject().put("id","history").put("at",r.contextResetAt)))
    state.shared.forEach{(k,v)->
        val (kind,scope)=k.split('/')
        if(kind !in contextKinds)return@forEach
        if(kind in setOf("pref","transfer","calendar")&&scope=="base"){add(SyncRow(k,JSONObject(v)));return@forEach}
        if((if(kind in setOf("pref","lore","reference","review"))scope in owners else scope in lines)){
            val o=JSONObject(v)
            val visible=if(kind!="media")true else when(o.getString("slot")){
                "avatar","cover"->(o.optString("slot")=="avatar"&&o.optString("owner")=="local-user"&&o.optString("item")=="local-user")||owners[o.getString("owner")]?.worldline?.id==scope
                "message"->owners[o.getString("owner")]?.takeIf{it.worldline.id==scope}?.messages?.any{it.id==o.getString("item")&&it.status!="withdrawn"}==true
                "post"->(if(o.getString("owner")=="local-user")state.userPosts[scope] else owners[o.getString("owner")]?.takeIf{it.worldline.id==scope}?.moments)?.any{it.id==o.getString("item")}==true
                else->true
            }
            if(visible)add(SyncRow(k,o))
        }
    }
}
internal fun mergeContext(state:DeviceRows,events:List<SyncEvent>,worlds:Set<String>):DeviceRows{
    if(events.isEmpty())return state
    val shared=state.shared.toMutableMap()
    val rooms=state.room.associateByTo(linkedMapOf()){it.id}
    events.forEach { e->
        val (kind,scope,id)=e.key.split('/')
        val o=e.value
        require(o==null||o.getString("id")==id)
        if(kind=="reset"){
            require(id=="history")
            if(o!=null){val r=requireNotNull(rooms[scope]);val at=o.getLong("at");require(at>0)
                if(at>r.contextResetAt)rooms[scope]=r.withResetContext(at)}
            return@forEach
        }
        if(kind in setOf("pref","transfer","calendar")){
            require(scope=="base" || kind=="pref" && scope in rooms && id in setOf("actorOnline","actorOffline","actorMemory","actorPosts"))
            if(kind=="pref" && id=="actorMemory"){
                val r=requireNotNull(rooms[scope])
                rooms[scope]=r.copy(memoryLearning=r.memoryLearning.copy(enabled=o?.getBoolean("learning")?:true,autoSave=o?.getBoolean("autoSave")?:true),
                    autoCompact=o?.getBoolean("compactContext")?:true,compactMemory=o?.getBoolean("compactMemory")?:true)
            }
            if(o==null)shared.remove(e.key) else{
                if(kind=="transfer")require(o.getString("text").length<=32000 && o.getLong("at")>=0)
                else if(kind=="pref")require(if(scope=="base")id in sharedPreferenceNames && o.has("v") else o.isNull("custom") || o.opt("custom") is JSONObject)
                else require(id=="profile" && o.has("birthday") && o.has("festivalGreetingByIntensity"))
                shared[e.key]=o.toString()
            }
            return@forEach
        }
        if(kind=="wlore"||kind=="wref"||kind=="review"||kind=="study"||kind=="media"){
            require((if(kind=="review")scope in rooms else scope in worlds)||o==null)
            if(o==null){
                shared.remove(e.key)
                if(kind=="review")rooms[scope]?.let{r->rooms[scope]=r.copy(pendingMemories=r.pendingMemories.filterNot{it.memory.id==id})}
            } else {
                when(kind){
                    "media"->validatePreview(o)
                    "wlore"->importedLore(o)
                    "wref"->importedDoc(o)
                    "study"->require(o.getString("stage")=="complete"&&o.getString("answer").length<=64000&&o.getString("question").length<=8000&&o.getJSONArray("quotes").length()<=15)
                    "review"->require(o.getString("kind") in setOf("relationship","memory","affinity","scene","mode")&&o.getString("quote").length<=3000)
                }
                shared[e.key]=o.toString()
            }
        }else{
            val r=rooms[scope]?:if(o==null)return@forEach else error("等待会话记录")
            shared.remove(e.key)
            rooms[scope]=if(kind=="lore"){
                val old=r.worldBook
                val keep=old.entries.filterNot{it.id==id}
                val enabled=old.enabled
                val book=old.copy(enabled=enabled,entries=keep+listOfNotNull(o?.let(::importedLore)))
                if(runCatching{worldBookJson(book)}.isSuccess)r.copy(worldBook=book)
                else { requireNotNull(o);shared[e.key]=o.toString();r.copy(worldBook=old.copy(entries=keep)) }
            }else{
                val old=r.knowledgeBook
                val keep=old.documents.filterNot{it.id==id}
                val enabled=old.enabled||o?.optBoolean("enabled")==true
                val book=old.copy(enabled=enabled,documents=keep.map{if(!old.enabled&&enabled)it.copy(enabled=false) else it}+listOfNotNull(o?.let(::importedDoc)))
                if(runCatching{knowledgeBookJson(book)}.isSuccess)r.copy(knowledgeBook=book)
                else { requireNotNull(o);shared[e.key]=o.toString();r.copy(knowledgeBook=old.copy(documents=keep)) }
            }
        }
    }
    return state.copy(room=rooms.values.toList(),shared=shared)
}
