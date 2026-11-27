package com.mrfeng.kivotoschat

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal data class InteractionTopic(val id:String,val actor:String,val text:String,val source:String,val hash:String,val due:Long,val completedBy:String="")
internal data class InteractionPresence(val actor:String,val state:String,val note:String,val source:String,val hash:String,val until:Long)
internal data class PlannedTopic(val actor:String,val text:String,val source:Int,val minutes:Int)
internal data class PlannedPresence(val actor:String,val state:String,val note:String,val source:Int,val minutes:Int)
internal fun topicJson(t:InteractionTopic)=JSONObject().put("id",t.id).put("actor",t.actor).put("text",t.text).put("source",t.source).put("hash",t.hash).put("due",t.due).put("completedBy",t.completedBy)
internal fun presenceJson(p:InteractionPresence)=JSONObject().put("actor",p.actor).put("state",p.state).put("note",p.note).put("source",p.source).put("hash",p.hash).put("until",p.until)
internal fun readInteractionTopics(rows:JSONArray?)=rows?.let{a->(0 until minOf(a.length(),30)).mapNotNull{i->runCatching{a.getJSONObject(i).let{InteractionTopic(it.getString("id"),it.getString("actor"),it.getString("text").take(240),it.getString("source"),it.getString("hash"),it.getLong("due"),it.optString("completedBy"))}}.getOrNull()}} ?: emptyList()
internal fun readInteractionPresence(rows:JSONArray?)=rows?.let{a->(0 until minOf(a.length(),60)).mapNotNull{i->runCatching{a.getJSONObject(i).let{InteractionPresence(it.getString("actor"),it.getString("state"),it.optString("note").take(120),it.getString("source"),it.getString("hash"),it.getLong("until"))}}.getOrNull()}} ?: emptyList()
private fun lifeSource(c:Conversation,id:String,hash:String)=c.messages.any{it.id==id&&it.status in setOf("complete","proactive","context")&&researchHash(it.text.toByteArray())==hash}
internal fun supportedInteractionTopics(c:Conversation)=c.interaction.topics.filter{t->interactionRoster(c,emptyList()).any{it.id==t.actor}&&lifeSource(c,t.source,t.hash)}
internal fun interactionCallbackSource(c:Conversation,messageId:String):InteractionTopic? {
    val topic=c.interaction.topics.firstOrNull{it.completedBy==messageId} ?: return null
    return topic.takeIf{interactionRoster(c,emptyList()).any{it.id==topic.actor}&&lifeSource(c,it.source,it.hash)}
}
internal fun currentInteractionPresence(c:Conversation,actor:String,now:Long=System.currentTimeMillis())=c.interaction.presence.lastOrNull{it.actor==actor&&it.until>now&&lifeSource(c,it.source,it.hash)}
internal fun interactionPresenceLabel(c:Conversation,actor:String,now:Long=System.currentTimeMillis()):String=currentInteractionPresence(c,actor,now)?.let{when(it.state){"busy"->"忙着";"listening"->"在听";"away"->"暂离";else->"在线"}} ?: "可参与"
internal fun interactionLifeReference(c:Conversation,now:Long=System.currentTimeMillis()):String {
    if(!c.interaction.livingLinks)return ""
    val topics=supportedInteractionTopics(c).filter{it.completedBy.isBlank()}.sortedBy{it.due}.take(12)
    val rows=JSONArray(topics.map{topicJson(it).put("ready",it.due<=now)})
    return "\n公开话题线索（只来自本会话实际已发布原文）：$rows。到时可自然提起，不保证约定发生了；用事件的followUpId标记真正接续的话题。没到时不急着追问，不机械点名提醒。\n"
}
internal fun parsePlannedTopics(root:JSONObject,actors:Set<String>,size:Int):List<PlannedTopic> = root.optJSONArray("followUps")?.let{a->(0 until minOf(a.length(),4)).mapNotNull{i->runCatching{val j=a.getJSONObject(i);val id=j.getString("speakerId");val src=j.getInt("sourceEvent");val text=j.getString("topic").trim().take(240);if(id !in actors||src !in 0 until size||text.isBlank())null else PlannedTopic(id,text,src,j.optInt("afterMinutes",5).coerceIn(1,1440))}.getOrNull()}} ?: emptyList()
internal fun parsePlannedPresence(root:JSONObject,actors:Set<String>,size:Int):List<PlannedPresence> = root.optJSONArray("presence")?.let{a->(0 until minOf(a.length(),8)).mapNotNull{i->runCatching{val j=a.getJSONObject(i);val id=j.getString("speakerId");val src=j.getInt("sourceEvent");val state=j.getString("state");if(id !in actors||src !in 0 until size||state !in setOf("here","busy","listening","away"))null else PlannedPresence(id,state,j.optString("note").take(120),src,j.optInt("minutes",3).coerceIn(1,120))}.getOrNull()}} ?: emptyList()
internal fun applyInteractionLife(c:Conversation,record:JSONObject,plan:InteractionPlan,index:Int,now:Long=System.currentTimeMillis()):Conversation {
    if(!c.interaction.livingLinks)return c
    val messageId=record.getString("id")+"-beat-"+index
    val message=c.messages.firstOrNull{it.id==messageId} ?: return c
    val hash=researchHash(message.text.toByteArray());var topics=c.interaction.topics
    val callback=plan.beats[index].followUpId
    if(callback.isNotBlank())topics=topics.map{if(it.id==callback&&it.actor==plan.beats[index].actor&&it.due<=now&&lifeSource(c,it.source,it.hash))it.copy(completedBy=messageId)else it}
    plan.followUps.forEachIndexed{i,t->if(t.source==index&&t.actor==message.speakerId){
        val id=UUID.nameUUIDFromBytes((record.getString("id")+":topic:$i").toByteArray()).toString()
        if(topics.none{it.id==id||it.actor==t.actor&&it.text==t.text&&it.completedBy.isBlank()})topics=topics+InteractionTopic(id,t.actor,t.text,messageId,hash,now+t.minutes*60000L)
    }}
    var presence=c.interaction.presence
    if(c.interaction.kind!="world")plan.presence.filter{it.source==index&&it.actor==message.speakerId}.forEach{p->
        presence=presence.filterNot{it.actor==p.actor}
        if(p.state!="here")presence=presence+InteractionPresence(p.actor,p.state,p.note,messageId,hash,now+p.minutes*60000L)
    }
    return c.copy(interaction=c.interaction.copy(topics=topics.takeLast(30),presence=presence.takeLast(60)))
}
internal fun plannedTopicsJson(rows:List<PlannedTopic>)=JSONArray(rows.map{JSONObject().put("speakerId",it.actor).put("topic",it.text).put("sourceEvent",it.source).put("afterMinutes",it.minutes)})
internal fun plannedPresenceJson(rows:List<PlannedPresence>)=JSONArray(rows.map{JSONObject().put("speakerId",it.actor).put("state",it.state).put("note",it.note).put("sourceEvent",it.source).put("minutes",it.minutes)})
