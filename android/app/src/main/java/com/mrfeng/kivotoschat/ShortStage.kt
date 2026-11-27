package com.mrfeng.kivotoschat

private val shortListPrefix=Regex("""^(?:[-*•]\s+|\d+[.)、]\s*)""")
private val shortOption=Regex("""(?:选项|选择)\s*[AB一二甲乙12]?|[AB]""",RegexOption.IGNORE_CASE)
private fun stageKey(raw:String):String{
    var key=java.text.Normalizer.normalize(raw,java.text.Normalizer.Form.NFKC).trim().trim('*').trim()
    while(key.length>=2 && (key.first() to key.last()) in listOf('【' to '】','[' to ']','「' to '」','(' to ')'))
        key=key.substring(1,key.lastIndex).trim()
    return key
}
private val bracketRecord=Regex("""^(?:【([^】]+)】|\[([^]\n]+)])\s*[:：]?\s*(.+)$""")
private val stageTag=Regex("""^(?:@|#|角色\s*|编号\s*)?0?([1-9]\d?)(?:[\s·/／:：-]+(.+)|\s*[(【\[](.+?)[)】\]]|(\p{L}.*))?$""")
private val castDivider=Regex("""\s*[,，、|｜;；]\s*|\s+(?=[@#＠＃]\s*[0-9０-９])""")
private val actingMoods=mapOf("平静" to "calm","高兴" to "bright","愉快" to "bright","沉思" to "thoughtful","惊讶" to "surprised",
    "吃惊" to "surprised","微笑" to "bright","轻笑" to "bright","犹豫" to "thoughtful","迟疑" to "thoughtful","低声" to "calm","轻声" to "calm","小声" to "calm")
private val actorAside=Regex("""^(.+?)\s*\(([^()]+)\)$""")
private class StageCastNames(val names:List<String>){
    private val forms=names.associateWith{name->
        val key=stageKey(name).lowercase()
        (listOf(key,key.substringBefore('(').trim())+Regex("""\(([^()]+)\)""").findAll(key).flatMap{it.groupValues[1].split(Regex("""\s*[/／|｜、]\s*"""))}).filter{it.isNotEmpty()}
    }
    fun find(label:String):String?{
        val key=stageKey(label)
        names.firstOrNull{it==key}?.let{return it}
        val tag=stageTag.matchEntire(key)
        if(tag!=null){
            val name=names.getOrNull(tag.groupValues[1].toInt()-1) ?: return null
            val suffix=(tag.groupValues[2]+tag.groupValues[3]+tag.groupValues[4]).trim()
            return name.takeIf{suffix.isEmpty() || named(suffix)==name}
        }
        return named(key.removePrefix("@").trim())
    }
    private fun named(label:String):String?{
        val key=stageKey(label).lowercase()
        val exact=forms.filterValues{key in it}.keys
        if(exact.isNotEmpty())return exact.singleOrNull()
        if(!key.matches(Regex("""[\p{IsHan}]{2,}""")))return null
        return forms.filterValues{parts->parts.any{it.endsWith(key)}}.keys.singleOrNull()
    }
}

internal fun shortStageModel(fast:String,main:String):String =
    fast.trim().ifEmpty { main.trim().takeIf{Regex("""(?:^|[/_.:-])flash(?:$|[/_.:-])""",RegexOption.IGNORE_CASE).containsMatchIn(it)}.orEmpty() }

internal fun readShortStage(raw:String,names:List<String>,confirmed:String?,previous:StageFrame?,opening:List<String>?=null,newDirection:Boolean=false):List<StageBeat>{
    var place=confirmed ?: previous?.place ?: "当前场景"
    val cast=StageCastNames(names)
    var present=opening ?: previous?.onStage.orEmpty().filter{it in names}
    var rosterWritten=opening!=null
    var explicit=rosterWritten || (!newDirection && present.isNotEmpty())
    var unknown=0
    var lastUnknown=""
    var missedAfter=-1
    val beats=mutableListOf<StageBeat>()
    val options=mutableListOf<Pair<String,String>>()
    val narration=mutableListOf<String>()
    var optionAfter:Int?=null
    val eventKinds=mapOf("约定" to "promise","会合" to "meeting","离场" to "departure","经过" to "fact")
    var declaredPlace=false
    for(rawLine in choiceLines(raw,names)){
        val record=rawLine.trim().removePrefix("\uFEFF").replaceFirst(shortListPrefix,"")
        val bracket=bracketRecord.matchEntire(record)
        val line=if(bracket!=null)(bracket.groupValues[1]+bracket.groupValues[2])+"："+bracket.groupValues[3] else record
        val colon=line.indexOfFirst{it==':' || it=='：'}
        if(colon<1){
            if(line.length in 8..260 && present.any{line.startsWith(it)})narration+=line
            continue
        }
        val header=stageKey(line.take(colon))
        val aside=actorAside.matchEntire(header)
        val mood=aside?.groupValues?.get(2)?.let{actingMoods[it] ?: it.takeIf{v->v in stageMoods}}
        val key=if(mood!=null)aside!!.groupValues[1].trim() else header
        val tail=line.drop(colon+1).trim()
        val value=shortDialogue(if(line.startsWith("**") && tail.startsWith("**"))tail.drop(2) else tail)
        when(key){
            "地点","场景" -> {
                if(value.isEmpty())continue
                if(confirmed!=null && value!=confirmed)throw IllegalArgumentException("本段地点与严格世界线不同，请先确认转场。")
                if(value.length>60 || ((beats.isNotEmpty() || declaredPlace) && value!=place))
                    throw StageScriptFormatError("短段只使用一个地点。")
                place=value
                declaredPlace=true
                if(previous?.place!=place && beats.isEmpty() && !rosterWritten){present=emptyList();explicit=false}
            }
            "在场","出场名单","入场","登场","退场","离场" -> {
                val actors=value.split(castDivider).map{cast.find(it) ?: throw StageScriptFormatError("名单中的「"+it.take(36)+"」不明确，请用 @编号。")}.distinct()
                val revised=when(key){
                    "退场","离场"->present-actors.toSet()
                    "入场","登场"->(present+actors).distinct()
                    else->actors
                }
                if(revised.size>3)throw StageScriptFormatError("同一镜头最多三人。")
                if(opening!=null && beats.isEmpty() && revised.toSet()!=opening.toSet())throw StageScriptFormatError("开场在场名单需要与老师指定的人物一致。")
                present=revised;explicit=true;rosterWritten=true
            }
            "事件摘录" -> {
                val last=beats.lastOrNull() ?: continue
                val parts=value.split(Regex("[｜|]"),limit=2)
                val kind=eventKinds[parts[0].trim()] ?: continue
                val quote=parts.getOrNull(1)?.trim().orEmpty()
                val event=StageEvent(kind,quote,"","")
                if(last.frame.event==null && quote.length in 2..200 && event.supported(last.frame.narration,last.frame.line))
                    beats[beats.lastIndex]=last.copy(frame=last.frame.copy(event=event),heardBy=last.frame.onStage)
            }
            "旁白","场景描写","动作描写" -> if(value.isNotBlank())narration.add(value)
            else -> {
                if(key !in names && shortOption.matches(key)){
                    val pair=line.drop(colon+1).split(optionDivider,limit=2)
                    if(pair.size==2){
                        if(optionAfter!=beats.size){options.clear();optionAfter=beats.size}
                        options+=pair[0].trim() to pair[1].trim()
                    }
                    continue
                }
                val name=cast.find(key)
                if(name==null){
                    unknown++;lastUnknown=key;missedAfter=beats.size;narration.clear();continue
                }
                if(newDirection && !explicit && beats.isEmpty())present=emptyList()
                if(explicit && name !in present)throw StageScriptFormatError("「"+name+"」已不在场；重新入场前请由留场角色接话。")
                if(value.isEmpty())continue
                if(value.length>320)throw StageScriptFormatError("每行需要一条完整的短台词。")
                if(name !in present)present=(present+name).takeLast(3)
                val backdrop=when{
                    previous?.place==place->previous.backdrop
                    "咖啡" in place->"cafe"
                    "图书" in place || "阅览" in place->"library"
                    else->"studio"
                }
                val frame=StageFrame(place,backdrop,name,mood ?: "calm",narration.joinToString("\n").take(320),value,emptyList(),present,true)
                beats+=StageBeat(frame,emptyList())
                narration.clear()
                if(beats.size>20)throw StageScriptFormatError("本段过长，请围绕一个场景写 8～10 句。")
            }
        }
    }
    if(unknown>0 && (beats.size<4 || unknown>1))
        throw StageScriptFormatError("未识别发言人「"+lastUnknown.take(40)+"」，请使用名单内的 @编号。")
    val last=beats.lastOrNull()
    if(rosterWritten && last!=null && last.frame.speaker in present)
        beats[beats.lastIndex]=last.copy(frame=last.frame.copy(onStage=present))
    if(missedAfter>=beats.size-1)options.clear()
    if(beats.size<3)throw StageScriptFormatError("只收到 ${beats.size} 句可播放台词，请每行用 @编号：台词。")
    // A malformed optional checkpoint must never discard a playable exchange.
    return withShortOptions(beats,options,names,optionAfter)
}

private val optionDivider=Regex("""\s*(?:[|｜]|→|=>)\s*""")
private val separateChoice=Regex("""\s*(?:[-*•]\s+)?(?:选项|选择)\s*([AB一二甲乙12]?)\s*[:：]\s*(.+)""", RegexOption.IGNORE_CASE)
private val separateReply=Regex("""\s*(?:角色)?(?:回应|回复|接话)\s*([AB一二甲乙12]?)\s*[:：]\s*(.+)""", RegexOption.IGNORE_CASE)
private fun choiceLines(raw:String,names:List<String>):List<String>{
    val rows=raw.lines()
    fun slot(s:String)=when(s.uppercase()){"A","一","甲","1"->1;"B","二","乙","2"->2;else->0}
    fun isName(s:String)=s.takeWhile{it!=':' && it!='：'}.trim() in names
    return buildList{
        var i=0
        while(i<rows.size){
            val line=rows[i++]
            val pick=separateChoice.matchEntire(line)
            val next=rows.getOrNull(i)
            val reply=next?.let{separateReply.matchEntire(it)}
            if(pick!=null && reply!=null && !optionDivider.containsMatchIn(pick.groupValues[2]) &&
                (reply.groupValues[1].isEmpty() || slot(reply.groupValues[1])==slot(pick.groupValues[1])) && !isName(line) && !isName(next)){
                add(line+"｜"+reply.groupValues[2]);i++
            }else if(!separateReply.matches(line) || isName(line))add(line)
        }
    }
}
private fun shortDialogue(raw:String):String{
    var text=raw.trim()
    while(text.length>=2 && (text.first() to text.last()) in listOf('「' to '」','“' to '”','"' to '"')){
        text=text.substring(1,text.lastIndex).trim()
    }
    return text
}
internal fun repairShortOptions(beats:List<StageBeat>,raw:String,names:List<String> = emptyList()):List<StageBeat>{
    val options=choiceLines(raw,emptyList()).mapNotNull{line->
        val i=line.indexOfFirst{it=='：'||it==':'}
        if(i<0 || !shortOption.matches(line.take(i).trim().trim('*').trim()))return@mapNotNull null
        val pair=line.drop(i+1).split(optionDivider,limit=2)
        if(pair.size==2)pair[0] to pair[1] else null
    }
    return withShortOptions(beats,options,names)
}
private fun withShortOptions(beats:List<StageBeat>,raw:List<Pair<String,String>>,names:List<String>,after:Int?=null):List<StageBeat>{
    val index=if(after!=null && after in 1 until beats.size)after-1 else beats.lastIndex-1
    val next=beats.getOrNull(index+1)?.frame ?: return beats
    val cast=StageCastNames(names)
    data class Pick(val choice:String,val reaction:String,val speaker:String)
    val options=raw.mapNotNull{(c,r)->
        val choice=shortDialogue(c.replaceFirst(Regex("""^(?:老师回答|老师)\s*[:：]"""),""))
        val text=shortDialogue(r)
        val prefix=Regex("""^([^:：]{1,120})[:：]\s*(.+)$""").matchEntire(text)
        val tag=prefix?.groupValues?.get(1).orEmpty()
        val actor=prefix?.let{cast.find(tag)}
        if((actor==null && Regex("""^[@#]\d""").containsMatchIn(tag)) || (actor!=null && actor !in next.onStage.orEmpty()))return@mapNotNull null
        val reaction=shortDialogue(if(actor!=null && prefix!=null)prefix.groupValues[2] else text)
        Pick(choice,reaction,actor ?: next.speaker).takeIf{choice.length in 1..120 && reaction.length in 1..320}
    }
    val first=options.firstOrNull() ?: return beats
    fun distinctText(s:String)=stageKey(s).filter{it.isLetterOrDigit()}.lowercase().ifEmpty{s.trim()}
    val second=options.firstOrNull{distinctText(it.choice)!=distinctText(first.choice) && distinctText(it.reaction)!=distinctText(first.reaction)} ?: return beats
    val picks=listOf(first,second)
    return beats.toMutableList().also{
        it[index]=beats[index].copy(frame=beats[index].frame.copy(choices=picks.map{p->p.choice}),reactions=picks.map{p->p.reaction},
            reactionSpeakers=picks.map{p->p.speaker}.takeIf{speakers->speakers.any{n->n!=next.speaker}})
    }
}

internal fun checkShortContinuation(beats:List<StageBeat>,past:List<StageFrame>){
    fun key(frame:StageFrame)=frame.line.filter{it.isLetterOrDigit()}.lowercase().takeIf{it.length>=4}?.let{frame.speaker to it}
    val seen=past.mapNotNull(::key).toMutableSet()
    var run=0
    var repeats=0
    for(beat in beats){
        val key=key(beat.frame)
        if(key!=null && !seen.add(key)){run++;repeats++}else run=0
        if(run>=2 || (repeats>=3 && repeats*2>=beats.size))
            throw StageScriptFormatError("本段重复了已写的多句台词。跳过已完成的动作，从结尾之后推进新事件。")
    }
}

internal fun shortHandoff(past:List<StageFrame>,future:List<StageFrame>,redirect:Boolean):org.json.JSONObject?{
    val previous=future.lastOrNull() ?: past.lastOrNull() ?: return null
    val choices=(past.takeLast(20)+future).filter{it.choices.isNotEmpty()}.takeLast(2).map{f->f.choices.map{it.take(64)}}
    return org.json.JSONObject().put("continueFrom",if(future.isNotEmpty())"待播队列最后一句之后" else if(redirect)"从已播结尾转入老师的新指示" else "已播结尾之后")
        .put("lastSpeaker",previous.speaker).put("lastWords",previous.line.takeLast(100))
        .put("recentChoices",org.json.JSONArray(choices).takeIf{choices.isNotEmpty()})
}

// A model may echo the last one or two queued lines before starting the new scene.
internal fun shortContinuation(beats:List<StageBeat>,past:List<StageFrame>,trimOverlap:Boolean):List<StageBeat>{
    fun key(f:StageFrame)=f.speaker to f.line.filter{it.isLetterOrDigit()}.lowercase()
    val limit=if(trimOverlap)minOf(beats.size-3,past.size,12) else 0
    val overlap=(limit downTo 1).firstOrNull{n->
        val opening=beats.take(n)
        opening.zip(past.takeLast(n)).all{(beat,prior)->
            val f=beat.frame
            beat.reactions.isEmpty() && key(f).second.length>=4 && key(f)==key(prior) && f.place==prior.place &&
                (f.narration.isEmpty() || f.narration==prior.narration) &&
                (f.event==null || f.event.kind==prior.event?.kind && f.event.quote==prior.event.quote) &&
                (f.onStage==null || f.onStage.toSet()==prior.onStage?.toSet())
        }
    } ?: 0
    val tail=beats.drop(overlap)
    val next=if(trimOverlap)removeOpeningEchoes(tail,past.takeLast(12)) else tail
    return next.also{checkShortContinuation(it,past)}
}

private fun removeOpeningEchoes(beats:List<StageBeat>,past:List<StageFrame>):List<StageBeat>{
    fun normalized(f:StageFrame)=f.line.filter{it.isLetterOrDigit()}.lowercase()
    fun sameScene(a:StageFrame,b:StageFrame)=a.place==b.place && a.onStage!=null && b.onStage!=null && a.onStage.toSet()==b.onStage.toSet()
    val echoes=mutableMapOf<Int,StageFrame>()
    val quotes=mutableSetOf<Pair<String,String>>()
    var cursor=0
    for(i in 0 until minOf(8,beats.lastIndex)){
        val beat=beats[i]
        val f=beat.frame
        val text=normalized(f)
        if(text.length<6 || f.event!=null || f.transition!=null || f.motion!=null || f.choices.isNotEmpty() ||
            beat.reactions.isNotEmpty() || !beats.getOrNull(i-1)?.reactions.isNullOrEmpty())continue
        val j=(cursor until past.size).firstOrNull{past[it].speaker==f.speaker && sameScene(past[it],f) && normalized(past[it])==text} ?: continue
        cursor=j+1
        echoes[i]=past[j]
        quotes+=f.speaker to text
    }
    if(quotes.size<2 || beats.size-echoes.size<3)return beats
    val kept=mutableListOf<StageBeat>()
    val actions=mutableListOf<String>()
    var scene:StageFrame?=null
    beats.forEachIndexed{i,beat->
        val f=beat.frame
        val prior=echoes[i]
        if(scene?.let{!sameScene(it,f)}==true)return beats
        if(prior!=null){
            if(f.narration.isNotEmpty() && f.narration!=prior.narration){actions+=f.narration;scene=f}
        }else if(actions.isNotEmpty()){
            val narration=(actions+f.narration).filter{it.isNotEmpty()}.joinToString("\n")
            if(narration.length>320)return beats
            kept+=beat.copy(frame=f.copy(narration=narration))
            actions.clear()
            scene=null
        }else kept+=beat
    }
    return kept
}
