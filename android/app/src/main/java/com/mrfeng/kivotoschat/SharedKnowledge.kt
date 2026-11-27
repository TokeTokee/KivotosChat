package com.mrfeng.kivotoschat

import org.json.JSONArray
import org.json.JSONObject

internal const val MAX_SHARED_CLOUD_BYTES=12*1024
internal fun reviseEventKnowledge(c:Conversation,expected:SharedEvent,known:Set<String>,now:Long=System.currentTimeMillis()):Conversation {
    require(c.sharedEvents.firstOrNull {it.id==expected.id}==expected) { "事件已变化，请重新打开知情管理。" }
    require(known.isNotEmpty() && known.size<=200 && known.containsAll(expected.participants)) { "亲历/计划参与角色必须保持知情；要纠正参与者请更新事件。" }
    if(known==expected.knownBy)return c
    val updated=expected.copy(knownBy=known,updatedAt=now,history=(expected.history+expected.copy(history=emptyList())).takeLast(10))
    return c.copy(sharedEvents=c.sharedEvents.map {if(it.id==expected.id)updated else it})
}
internal fun eventKnowledgeLabel(e:SharedEvent,id:String):String=when {
    id !in e.knownBy->"未授权知情"
    id in e.participants && e.planned->"计划参与"
    id in e.participants->"亲历"
    else->"已被告知"
}
internal fun sharedEventSyncChanged(before:List<Conversation>,after:List<Conversation>):Boolean {
    fun relevant(rows:List<Conversation>)=rows.map {listOf(it.id,it.name,it.members.map {a->a.id to a.name},it.sceneCast.map {a->a.id to a.name},it.sharedEvents)}
    return relevant(before)!=relevant(after)
}
internal fun markSharedEventSync(before:List<Conversation>,after:List<Conversation>,owned:Set<String>):List<Conversation> {
    val changed=sharedEventSyncChanged(before,after)
    return after.map {c->
        val old=before.firstOrNull {it.id==c.id}
        val changedFlag=old!=null && old.cloudSharedEvents!=c.cloudSharedEvents
        if(c.id in owned && (changedFlag || changed && c.cloudSharedEvents))c.copy(sharedEventSyncPending=true,sharedEventSyncError="",sharedEventSyncRetryAt=0) else c
    }
}
internal data class SharedCloudProjection(val records:JSONArray,val eligible:Int,val omitted:Int)
internal fun sharedCloudProjection(all:List<Conversation>,target:Conversation):SharedCloudProjection {
    if(!target.cloudSharedEvents || target.members.isNotEmpty())return SharedCloudProjection(JSONArray(),0,0)
    val pool=inWorldline(all,target).filterNot {it.id==target.id}+target
    val sorted=pool.flatMap {owner->owner.sharedEvents.map {owner to it}}.sortedWith(compareByDescending<Pair<Conversation,SharedEvent>>{it.second.updatedAt}.thenBy {it.first.id+it.second.id})
    var records=JSONArray();var eligible=0
    sorted.forEach {(owner,e)->
        val audiences=JSONObject()
        for(mode in listOf("dialogue","story")) {
            val audience=eventAudience(target.copy(mode=mode))
            if(audience.isNotEmpty() && e.knownBy.containsAll(audience.map {it.id})) {
                audiences.put(mode,JSONArray(audience.map {actor->JSONObject().put("id",actor.id).put("name",actor.name).put("knowledge",eventKnowledgeLabel(e,actor.id))}))
            }
        }
        if(audiences.length()==0)return@forEach
        eligible++
        val participants=JSONArray(e.participants.sorted().map {id->JSONObject().put("id",id).put("name",pool.firstOrNull {it.id==id}?.name ?: (target.members+target.sceneCast).firstOrNull {it.id==id}?.name ?: "已删除角色")})
        val row=JSONObject().put("ownerId",owner.id).put("eventId",e.id).put("text",e.text).put("planned",e.planned)
            .put("sourceMode",e.mode).put("createdAt",e.createdAt).put("updatedAt",e.updatedAt).put("participants",participants).put("audiences",audiences)
        val trial=JSONArray(records.toString()).put(row)
        if(records.length()<12 && trial.toString().toByteArray(Charsets.UTF_8).size<=MAX_SHARED_CLOUD_BYTES)records=trial
    }
    return SharedCloudProjection(records,eligible,eligible-records.length())
}
internal fun sharedEventSyncStatus(c:Conversation):String=when {
    c.sharedEventSyncPending->"云端待确认。"+c.sharedEventSyncError
    c.cloudSharedEvents && c.sharedEventSyncAt>0->"本角色可知摘要已同步；后续修订仍需更新。"
    c.cloudSharedEvents->"尚未确认云端同步。"
    else->"服务器共同事件参考未开启。"
}
