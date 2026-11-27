package com.mrfeng.kivotoschat

import org.json.JSONArray
import org.json.JSONObject

internal val stageMoods = mapOf("calm" to "平静", "bright" to "愉快", "thoughtful" to "沉思", "surprised" to "惊讶")

internal data class StageFrame(val place:String,val backdrop:String,val speaker:String,val mood:String,
    val narration:String,val line:String,val choices:List<String>,val onStage:List<String>?=null,val linear:Boolean=false,val event:StageEvent?=null,val motion:String?=null,val transition:String?=null) {
    fun json()=JSONObject().put("v",1).put("place",place).put("backdrop",backdrop).put("speaker",speaker)
        .put("motion",motion).put("transition",transition).put("event",event?.json()).put("linear",true.takeIf{linear}).put("onStage",onStage?.let{JSONArray(it)}).put("mood",mood).put("narration",narration).put("line",line).put("choices",JSONArray(choices))
    fun body()=(if(narration.isEmpty()) "" else narration+"\n\n")+speaker+"：「"+line+"」"
}

internal fun stageFrame(data:JSONObject?):StageFrame? = runCatching {
    requireNotNull(data)
    require((data.opt("v") as? Number)?.toDouble()==1.0)
    fun text(value:Any?,limit:Int)=(value as? String)?.trim()?.takeIf{it.length in 1..limit} ?: error("无效演出字段")
    val choices=data.getJSONArray("choices")
    val linear=data.opt("linear")==true
    require(choices.length()==2 || (linear && choices.length()==0))
    val speaker=text(data.opt("speaker"),120)
    val cast=if(!data.has("onStage"))null else data.getJSONArray("onStage").let { a ->
        require(a.length() in 1..3)
        (0 until a.length()).map { text(a.opt(it),120) }.also { require(it.distinct()==it && speaker in it) }
    }
    StageFrame(text(data.opt("place"),60),text(data.opt("backdrop"),10).also{require(it in setOf("cafe","studio","library"))},
        speaker,text(data.opt("mood"),12).also{require(it in stageMoods)},
        if(linear && (!data.has("narration") || data.opt("narration")=="")) "" else text(data.opt("narration"),320),text(data.opt("line"),320),
        (0 until choices.length()).map{text(choices.opt(it),120)}.also{require(it.distinct()==it)},cast,linear,stageEvent(data.optJSONObject("event"),data.optString("narration"),data.optString("line")),
        data.optString("motion").takeIf{it in setOf("left","right","hop","nod")},data.optString("transition").takeIf{it in setOf("cut","fade")})
}.getOrNull()

internal class StageFrameFormatError(reason:String):IllegalArgumentException(reason)
internal fun decodeStage(raw:String,names:Collection<String>,place:String?):StageFrame {
    val data=try{replyObject(raw)}catch(e:ReplyFormatException){throw StageFrameFormatError(e.stage)}
    // Older/custom providers sometimes omit presentation defaults.
    if(!data.has("v"))data.put("v",1)
    if(!data.has("backdrop"))data.put("backdrop","studio")
    if(!data.has("mood"))data.put("mood","calm")
    val choices=data.optJSONArray("choices")
    if(choices==null || choices.length()!=2 || choices.optString(0).trim()==choices.optString(1).trim())
        throw StageFrameFormatError("本幕需要两句不同的老师台词（choices）。")
    val frame=stageFrame(data)?.takeUnless{it.linear}
        ?: throw StageFrameFormatError("请检查本幕的地点、说话者、在场名单、旁白、台词和镜头字段。")
    if((frame.onStage?:listOf(frame.speaker)).any{it !in names})
        throw StageFrameFormatError("本幕有人不在可出场角色名单中。speaker 和 onStage 请使用 cast 中的原名。")
    return validateStage(frame,names,place)
}
internal fun validateStage(scene:StageFrame,names:Collection<String>,place:String?):StageFrame {
    (scene.onStage?:listOf(scene.speaker)).firstOrNull{it !in names}?.let{name->
        throw IllegalArgumentException("「$name」不在本段可出场角色名单中，请核对角色或确认入场。")
    }
    require(place.isNullOrBlank()||scene.place==place){"本幕地点与严格世界线不同，请先确认转场。"}
    return scene
}

internal fun Conversation.stageAnchor()=messages.lastOrNull{it.mode=="story" && it.status in setOf("complete","proactive") && !it.taskPending}?.id.orEmpty()

internal fun stagePortraits(data:JSONObject?):Map<String,String> = stageMoods.keys.mapNotNull { mood ->
    data?.optJSONObject(mood)?.optString("stageImageId")?.takeIf(::validStickerId)?.let{mood to it}
}.toMap()
internal fun stagePortraitsJson(map:Map<String,String>)=JSONObject().apply{
    map.forEach{(key,id)->if(key in stageMoods && validStickerId(id))put(key,JSONObject().put("stageImageId",id))}
}

