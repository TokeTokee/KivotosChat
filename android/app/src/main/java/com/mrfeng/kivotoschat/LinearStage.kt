package com.mrfeng.kivotoschat

import org.json.JSONArray
import org.json.JSONObject

internal enum class StageAction { Write, QuickStart, Next, Choice, Auto, Prefetch, RetryPrefetch }
internal data class StageBufferInfo(val label:String,val issue:String="",val ready:Boolean=false,val timing:String="")
internal data class StageBeat(val frame:StageFrame,val reactions:List<String>,val heardBy:List<String>?=null,val reactionSpeakers:List<String>?=null){
    fun json():JSONObject=frame.json().put("reactionSpeakers",reactionSpeakers?.let{JSONArray(it)}).put("reactions",JSONArray(reactions)).put("heardBy",heardBy?.let{JSONArray(it)})
}
internal data class StageRoute(val anchor:String,val total:Int,val reactions:List<String>,val remaining:List<StageBeat>,val batch:String="",val short:Boolean=false,val direction:String="",val phoneStamp:String?=null,val reactionSpeakers:List<String>?=null){
    fun json():JSONObject=JSONObject().put("anchor",anchor).put("total",total).put("batch",batch).put("short",true.takeIf{short}).put("phoneStamp",phoneStamp).put("direction",direction.takeIf{short && it.isNotEmpty()})
        .put("reactionSpeakers",reactionSpeakers?.let{JSONArray(it)}).put("reactions",JSONArray(reactions)).put("remaining",JSONArray(remaining.map{it.json()}))
}
private fun stageReactions(rows:JSONArray):List<String>{
    require(rows.length()==0 || rows.length()==2)
    return (0 until rows.length()).map{(rows.get(it) as String).trim().also{s->require(s.length in 1..320)}}.also{require(it==it.distinct())}
}
private fun reactionSpeakers(obj:JSONObject):List<String>?{
    val rows=obj.optJSONArray("reactionSpeakers")?.takeIf{it.length()==2} ?: return null
    return (0 until 2).map{rows.opt(it) as? String ?: return null}.takeIf{names->names.all{it.isNotBlank() && it.length<=120}}
}
private fun readStageBeat(obj:JSONObject):StageBeat{
    val frame=requireNotNull(stageFrame(JSONObject(obj.toString()).put("linear",true)))
    val replies=stageReactions(if(obj.has("reactions"))obj.getJSONArray("reactions") else JSONArray())
    require(frame.choices.size==replies.size)
    val heard=obj.optJSONArray("heardBy")?.takeIf{frame.event!=null && it.length() in 1..3}?.let { a->
        (0 until a.length()).map{a.getString(it)}.takeIf{names->frame.speaker in names && names.all{it.length in 1..120}}
    }
    return StageBeat(frame,replies,heard,reactionSpeakers(obj))
}
internal fun readStageRoute(obj:JSONObject?):StageRoute?=runCatching{
    requireNotNull(obj)
    val anchor=obj.getString("anchor").also{require(it.matches(Regex("[a-zA-Z0-9_-]{1,80}")))}
    val count = obj.get("total") as Number
    val total = count.toInt().also { require(it in 3..60 && count.toDouble() == it.toDouble()) }
    val rows=obj.getJSONArray("remaining").also{require(it.length()<total)}
    val reactions=stageReactions(obj.getJSONArray("reactions")).also{require(rows.length()>0||it.isEmpty())}
    StageRoute(anchor,total,reactions,(0 until rows.length()).map{readStageBeat(rows.getJSONObject(it))},obj.optString("batch").takeIf{it.matches(Regex("[a-zA-Z0-9_-]{1,80}"))}.orEmpty(),obj.opt("short")==true,(obj.opt("direction") as? String).orEmpty().take(1000), (obj.opt("phoneStamp") as? String)?.takeIf{it.matches(Regex("off|p[0-9a-f]{1,8}"))},reactionSpeakers(obj))
}.getOrNull()
// Model output may represent the player choice as a separate beat. Persist only playable actor beats.
internal fun readStageChapter(raw:String,length:Int?=null,cast:Collection<String> = emptyList(),
    playerNames:Collection<String> = emptyList(),maxLines:Int?=null):List<StageBeat> {
    val doc=try{replyObject(raw)}catch(e:ReplyFormatException){
        if(e.stage=="角色正文JSON不完整或无法解析" && structuredReplyText(raw).startsWith("{"))throw StageScriptFormatError()
        throw e
    }
    val scene=doc.optJSONObject("scene")?:JSONObject()
    val input=runCatching{doc.getJSONArray("beats")}.getOrElse{
        throw IllegalArgumentException("线性剧情回复需要完整的 beats 数组。",it)
    }
    return try{
        playableChapter(scene,input,length,cast,playerNames,maxLines)
    }catch(e:IllegalArgumentException){throw StageScriptFormatError(e.message ?: "剧本字段无效。")}
     catch(e:IllegalStateException){throw StageScriptFormatError(e.message ?: "剧本字段无效。")}
     catch(e:org.json.JSONException){throw StageScriptFormatError("台词、选项或回应的字段类型不符。")}
}

private fun playableChapter(scene:JSONObject,input:JSONArray,length:Int?,cast:Collection<String>,
    playerNames:Collection<String>,maxLines:Int?):List<StageBeat> {
    require(input.length() in 3..122){"本段拍数超出范围。"}
    val rows=JSONArray()
    val directions=mutableListOf<String>()
    val changes=mutableMapOf<String,Any>()
    for(index in 0 until input.length()){
        val row=when(val entry=input.get(index)){
            is JSONObject -> entry
            is JSONArray -> {
                require(entry.length()==2 && (entry.opt(0) as? String)?.isNotBlank()==true &&
                    (entry.opt(1) as? String)?.isNotBlank()==true){"第 ${index+1} 拍的简写需要角色名和台词。"}
                JSONObject().put("speaker",entry.getString(0)).put("line",entry.getString(1))
            }
            else -> error("剧本中有一拍缺少台词。")
        }
        val name=(row.opt("speaker") as? String)?.trim().orEmpty()
        val narrator=name.isBlank() || name !in cast && name.lowercase() in setOf("旁白","narrator")
        if(narrator && (row.optJSONArray("choices")?.length()?:0)==0 && (row.optJSONArray("reactions")?.length()?:0)==0){
            val text=listOf("narration","line").mapNotNull{row.opt(it) as? String}.filter{it.isNotBlank()}
            require(text.isNotEmpty()){"独立旁白缺少正文。"}
            directions.addAll(text)
            for(key in listOf("place","backdrop","onStage"))if(!row.isNull(key))changes[key]=row.get(key)
        }else{
            for((key,value) in changes)if(row.isNull(key))row.put(key,value)
            if(directions.isNotEmpty()){
                (row.opt("narration") as? String)?.takeIf{it.isNotBlank()}?.let{directions.add(it)}
                row.put("narration",directions.joinToString("\n"))
            }
            rows.put(row);directions.clear();changes.clear()
        }
    }
    require(directions.isEmpty()){"末尾旁白缺少承接台词。"}
    require(rows.length() in 3..61){"本段拍数超出范围。"}
    val aliases=(playerNames+listOf("老师","我","用户","Sensei")).map{it.trim().lowercase()}.filter{it.isNotEmpty()}.toSet()
    fun player(name:String)=name !in cast && name.lowercase() in aliases
    val beats=mutableListOf<StageBeat>()
    var checkpoint=false
    for(i in 0 until rows.length()){
        val tag="第 ${i+1} 拍"
        val row=rows.optJSONObject(i) ?: error("$tag 缺少台词对象。")
        val inherited=row.isNull("onStage")
        for(key in listOf("place","backdrop","onStage")){
            if(!row.isNull(key))scene.put(key,row.get(key)) else if(scene.has(key))row.put(key,scene.get(key))
        }
        if(!row.has("v"))row.put("v",1)
        if(row.optString("mood") !in stageMoods)row.put("mood","calm")
        if(row.optString("backdrop") !in setOf("cafe","studio","library"))row.put("backdrop","studio")
        if(row.isNull("narration"))row.remove("narration")
        val inheritedCast=row.optJSONArray("onStage")
        val actor=row.optString("speaker").trim()
        if(inherited && inheritedCast!=null && actor in cast && (0 until inheritedCast.length()).none{inheritedCast.optString(it)==actor}){
            val visible=if(inheritedCast.length()<3)JSONArray(inheritedCast.toString()).put(actor) else JSONArray().put(actor)
            row.put("onStage",visible);scene.put("onStage",visible)
        }
        if(row.isNull("choices"))row.put("choices",JSONArray())
        val speaker=(row.opt("speaker") as? String)?.trim().orEmpty()
        val options=row.optJSONArray("choices") ?: error("$tag 缺少 choices 数组。")
        if(options.optJSONObject(0)!=null){
            val lines=JSONArray()
            val answers=JSONArray()
            require(options.length()==2){"$tag 需要两个可选回答。"}
            for(n in 0..1){
                val option=options.optJSONObject(n)
                val answer=option?.optJSONArray("reactions")
                require(option?.opt("line") is String && answer?.length()==1 && answer.opt(0) is String){"$tag 每个选项需要一条台词和一句对应回应。"}
                lines.put(option!!.getString("line"))
                answers.put(answer!!.getString(0))
            }
            val parallel=row.optJSONArray("reactions")
            require(!row.has("reactions") || parallel!=null && (parallel.length()==0 || parallel.toString()==answers.toString())){"$tag 有两组不一致的选项回应。"}
            row.put("choices",lines).put("reactions",answers)
        }
        require(!row.has("onStage") || row.optJSONArray("onStage")!=null){"$tag 出场名单格式有误。"}
        row.optJSONArray("onStage")?.let{array->
            val actors=JSONArray()
            for(n in 0 until array.length()){
                val name=(array.opt(n) as? String)?.trim() ?: error("$tag 的出场名单包含无效名字。")
                if(!player(name))actors.put(name)
            }
            row.put("onStage",actors)
        }
        val prompt=row.getJSONArray("choices")
        if(prompt.length()>0){
            require(!checkpoint && i+1<rows.length()){"$tag 的选项需要唯一，且后面要有角色接话。"}
            checkpoint=true
            val next=rows.optJSONObject(i+1)?.optString("speaker")?.trim().orEmpty()
            val responses=row.optJSONArray("reactions")
            require(prompt.length()==2 && responses?.length()==2 && next.isNotEmpty() && !player(next)){"$tag 需要两个选项、两句回应和下一位发言角色。"}
            for(n in 0..1){
                val reply=(responses!!.opt(n) as? String)?.trim() ?: error("$tag 的回应需要是文字。")
                val prefix=listOf("$next：","$next:").firstOrNull{reply.startsWith(it)}
                if(prefix!=null)responses.put(n,reply.removePrefix(prefix).trim())
            }
        }
        if(player(speaker)){
            val previous=beats.lastOrNull()
            require(prompt.length()==2 && previous!=null && previous.frame.place==row.optString("place").trim()){
                "$tag 把玩家写成了角色；选项应接在同一场景的角色台词后。"
            }
            row.optJSONArray("onStage")?.let{a->for(n in 0 until a.length()){
                val name=a.getString(n)
                require(cast.isEmpty() || name in cast){"$tag 的「$name」不在本段可出场角色名单中。"}
            }}
            val combined=previous.frame.json().put("choices",prompt).put("reactions",row.getJSONArray("reactions"))
            beats[beats.lastIndex]=runCatching{readStageBeat(combined)}.getOrElse{throw IllegalArgumentException("$tag 的两个选项或回应无效。",it)}
        }else{
            beats+=runCatching{readStageBeat(row)}.getOrElse{throw IllegalArgumentException("$tag 的角色、台词、出场名单或选项格式有误。",it)}
        }
    }
    require(checkpoint){"本段没有可供玩家选择的两句回答。"}
    val range=3..(maxLines ?: length?.let{stageLengths[it].last} ?: 60)
    require(beats.size in range){"本段需要 ${range.first}～${range.last} 句角色台词，实际有 ${beats.size} 句。"}
    return beats
}

internal fun queuedStage(route:StageRoute?,anchor:String,frame:StageFrame?,action:StageAction,line:String):List<StageBeat>?{
    if(action==StageAction.Write)return null
    if(route==null || route.anchor!=anchor || frame?.linear!=true || route.remaining.isEmpty()){
        require(action!=StageAction.Auto){"本段的自动阅读已停止。"}
        require(action!=StageAction.Choice){"这个选项已过期，请从当前台词继续。"}
        return null
    }
    if(action==StageAction.Next || action==StageAction.Auto){
        require(frame.choices.isEmpty()){"请先选择台词，或写下自己的回答。"}
        return route.remaining
    }
    val i=frame.choices.indexOf(line)
    val reaction=route.reactions.getOrNull(i) ?: error("这个选项已过期，请从当前台词继续。")
    val next=route.remaining.first()
    val speaker=route.reactionSpeakers?.getOrNull(i)?.takeIf{route.short && it!=next.frame.speaker && it in next.frame.onStage.orEmpty()}
    if(speaker!=null)return listOf(next.copy(frame=next.frame.copy(speaker=speaker,line=reaction,mood="calm",event=null),heardBy=null))+route.remaining.drop(1)
    val event=next.frame.event?.takeIf{it.supported(next.frame.narration,reaction)}
    return listOf(next.copy(frame=next.frame.copy(line=reaction,event=event)))+route.remaining.drop(1)
}
