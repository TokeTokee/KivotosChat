package com.mrfeng.kivotoschat

import org.json.JSONObject

internal class LifeStillRunning(val remoteState:String):IllegalStateException("原任务："+hermesStateLabel(remoteState))
internal fun lifeLane(kind:String)=if(kind in setOf("advance","revise"))"story"else"greeting"
internal fun lifeAlreadyDelivered(j:JSONObject,c:Conversation):Boolean=if(j.optString("kind")=="revise")
    j.optString("result").isNotBlank()&&c.messages.any{it.id==j.optString("target")&&it.text==j.optString("result")}
    else c.messages.any{it.id==j.optString("id")&&!it.mine}
internal fun lifeNeedsPolling(j:JSONObject)=j.optString("state") in setOf("new","waiting")||
    (j.optString("state")=="unknown"&&(j.optString("raw").isNotBlank()||j.optString("backend")=="hermes"&&j.optBoolean("attempted")))
internal fun lifeBlocksRequest(j:JSONObject,owner:String,kind:String)=j.optString("owner")==owner&&lifeLane(j.optString("kind"))==lifeLane(kind)&&j.optString("state") in setOf("new","waiting","unknown")
internal fun lifeFailureState(j:JSONObject,e:Exception):String=when{
    e is StrictStoryViolation -> "conflict"
    e is CompletedTextError||e is ProviderRefusal->"failed"
    j.optString("result").isNotBlank()->"conflict"
    j.optString("raw").isNotBlank()->"failed"
    j.optString("state")=="failed"->"failed"
    e is LifeStillRunning->"waiting"
    j.optBoolean("attempted")&&(e.message.orEmpty().contains("HTTP ")||e is java.io.IOException)->if(j.optString("backend")=="hermes")"waiting"else"unknown"
    e is IllegalArgumentException||e is IllegalStateException->"conflict"
    j.optString("backend")=="hermes"&&j.optBoolean("attempted")->"waiting"
    j.optBoolean("attempted")->"unknown"
    else->"failed"
}
internal fun lifeProgressText(j:JSONObject):String {
    val label=when(j.optString("kind")){"advance"->"剧情推进";"revise"->"剧情修订";"preview"->"祝福预览";else->"节日祝福"}
    val state=if(j.optString("state")=="waiting"&&j.optString("remoteState").isNotBlank())hermesStateLabel(j.optString("remoteState"))else lifeDisplayState(j)
    return "$label · $state · "+j.optString("id").take(8)+j.optString("error").takeIf{it.isNotBlank()}?.let{"\n$it"}.orEmpty()
}
