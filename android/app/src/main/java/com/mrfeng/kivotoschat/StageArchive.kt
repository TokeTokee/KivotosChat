package com.mrfeng.kivotoschat

internal data class ArchiveTurn(val id:String,val scene:Int,val frame:StageFrame,val answer:String?,val favorite:Boolean){
    val cast get()=frame.onStage ?: listOf(frame.speaker)
}

internal fun archiveTurns(messages:List<ChatMessage>):List<ArchiveTurn>{
    val answers=messages.filter{it.mode=="story" && it.mine && it.status=="complete"}.associateBy{it.id}
    var scene=0
    var place:String?=null
    return messages.mapNotNull{message->
        val frame=message.stage ?: return@mapNotNull null
        if(message.mine || message.mode!="story" || message.status !in setOf("complete","proactive"))return@mapNotNull null
        if(frame.place!=place){scene++;place=frame.place}
        ArchiveTurn(message.id,scene,frame,answers[message.replyToId]?.text,message.favorite)
    }
}

internal data class ArchiveMatch(val source:String,val excerpt:String)

internal fun archiveMatch(turn:ArchiveTurn,query:String):ArchiveMatch?{
    val term=query.trim()
    if(term.isEmpty())return null
    val fields=listOf(turn.frame.speaker to turn.frame.line,"我" to turn.answer.orEmpty(),
        "旁白" to turn.frame.narration,"发言人" to turn.frame.speaker,"地点" to turn.frame.place)+turn.cast.map{"在场" to it}
    for((label,text) in fields){
        val at=text.indexOf(term,ignoreCase=true)
        if(at<0)continue
        val end=at+term.length
        val before=text.offsetByCodePoints(at,-minOf(22,text.codePointCount(0,at)))
        val after=text.offsetByCodePoints(end,minOf(38,text.codePointCount(end,text.length)))
        return ArchiveMatch(label,(if(before>0)"…" else "")+text.substring(before,after)+(if(after<text.length)"…" else ""))
    }
    return null
}

internal fun filterArchive(rows:List<ArchiveTurn>,query:String,stars:Boolean):List<ArchiveTurn>{
    val term=query.trim()
    return rows.filter{turn->(!stars || turn.favorite) && (term.isEmpty() || archiveMatch(turn,term)!=null)}
}

internal fun writeStageScript(out:Appendable,world:String,room:String,rows:List<ArchiveTurn>){
    fun plain(text:String)=text.replace(Regex("""[\\`*_{}\[\]()<>#!|~&]""")){"\\"+it.value}
    out.appendLine("# "+plain(room)).appendLine().appendLine(plain(world)).appendLine()
    var scene=0
    for(turn in rows){
        if(scene!=turn.scene){scene=turn.scene;out.appendLine("## 第 "+scene+" 场 · "+plain(turn.frame.place)).appendLine()}
        turn.answer?.let{out.appendLine("**我**　"+plain(it)).appendLine()}
        out.appendLine(plain(turn.frame.narration)).appendLine()
        out.appendLine("**"+plain(turn.frame.speaker)+"**　"+plain(turn.frame.line)).appendLine()
    }
}


internal data class PlayedScene(val number:Int,val place:String,val cast:List<String>,val answer:String?,val speaker:String,val line:String) {
    fun recap() = buildString {
        append("第 ").append(number).append(" 场 · ").append(place).append(" · 画面中 ").append(cast.joinToString("、"))
        answer?.let { append("\n我　").append(it) }
        append("\n").append(speaker).append("　").append(line)
    }
}
internal fun stageQuotePrefix(text:String,limit:Int):String =
    text.take(limit).dropLastWhile { Character.isHighSurrogate(it) }

internal fun ArchiveTurn.directorExcerpt():String {
    fun clip(value:String,limit:Int)=if(value.length<=limit)value else stageQuotePrefix(value,limit-1)+"…"
    return "接续在"+frame.place+"发生的这段往事："+(answer?.let{"老师说「"+clip(it,220)+"」，"}?:"")+frame.speaker+"说「"+clip(frame.line,320)+"」。"
}
internal fun playedScenes(turns:List<ArchiveTurn>):List<PlayedScene> {
    fun excerpt(text:String,limit:Int):String {
        val flat=text.trim().replace(Regex("\\s+")," ")
        if(flat.codePointCount(0,flat.length)<=limit)return flat
        return flat.substring(0,flat.offsetByCodePoints(0,limit-1))+"…"
    }
    val last=turns.lastOrNull()?.scene ?: return emptyList()
    return turns.asReversed().takeWhile { it.scene>last-3 }.asReversed().groupBy { it.scene }.map { (number,rows)->
        val end=rows.last()
        PlayedScene(number,excerpt(end.frame.place,40),end.cast.take(3).map{excerpt(it,32)},
            rows.lastOrNull{!it.answer.isNullOrBlank()}?.answer?.let{excerpt(it,64)},excerpt(end.frame.speaker,32),excerpt(end.frame.line,80))
    }
}
