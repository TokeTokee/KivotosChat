package com.mrfeng.kivotoschat

import org.json.JSONObject

internal data class StageEvent(val kind:String,val quote:String,val target:String,val label:String) {
    fun json()=JSONObject().put("kind",kind).put("quote",quote).put("target",target).put("label",label)
    fun supported(narration:String,line:String)=quote.isNotBlank() && (quote in narration || quote in line)
}

internal fun stageEvent(value:JSONObject?,narration:String,line:String):StageEvent? {
    if(value==null)return null
    val event=StageEvent(value.optString("kind"),value.optString("quote").trim(),value.optString("target"),value.optString("label").trim())
    return event.takeIf{it.kind in setOf("meeting","departure","promise","relationship","fact") && it.quote.length in 2..200 &&
        it.label.length<=40 && it.target.length<=120 && it.supported(narration,line)}
}

internal fun stageReview(frame:StageFrame,actor:Conversation,cast:List<Conversation>,live:Conversation,rows:List<Conversation>,revision:String,heardBy:List<String>?=null):StoryRecord? {
    val witnesses=cast.filter{it.name in (heardBy ?: frame.onStage ?: listOf(frame.speaker))}.map{it.id}.toSet()
    val local=if(live.strictSceneEnabled())strictStoryRecord(null,live,rows,frame.body(),revision) else null
    val event=frame.event?.takeIf{it.supported(frame.narration,frame.line)}?:return local
    if(event.kind=="relationship"){
        val target=if(event.target=="local-user")RELATIONSHIP_USER else cast.firstOrNull{it.name==event.target && it.id in witnesses}?.id
        if(target==null || target==actor.id || event.label.isBlank())return local
        val edge=RoleRelationship(actor.id,target,event.label,source=event.quote)
        return StoryRecord("proposed",revision,event.quote,witnesses=witnesses,relation=edge,moves=local?.moves.orEmpty())
    }
    return StoryRecord("proposed",revision,event.quote,fact=frame.speaker+" · "+event.quote,moves=local?.moves.orEmpty(),witnesses=witnesses)
}
