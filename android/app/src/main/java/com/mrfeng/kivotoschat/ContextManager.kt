package com.mrfeng.kivotoschat

private const val COMPACTION_RETRY_MS=120000L
internal fun readContextBudget(value:Int)=if(value in 4000..1000000)value else 16000
internal fun readContextKeep(value:Int)=if(value in 6..32)value else 12
internal fun compactionTriggerChars(c:Conversation)=readContextBudget(c.contextBudgetChars)*3/4
private fun compactionMessages(c:Conversation)=compactHistory(c).filter {it.status !in setOf("context","queued","streaming") && it.text.isNotBlank()}
internal data class ContextCompactionState(val characters:Long,val description:String)
internal fun contextCompactionState(c:Conversation,now:Long=System.currentTimeMillis()):ContextCompactionState {
    val rows=compactionMessages(c);val chars=rows.sumOf {it.text.length.toLong()}
    val message=when {
        !c.autoCompact->"自动压缩已关闭；原聊天仍受请求历史预算限制。"
        c.automaticSummary.isNotBlank() && c.messages.none {it.id==c.summaryThroughId}->"旧摘要定位已失效，当前使用原聊天；下次符合条件时重新总结。"
        c.compactLastError.isNotBlank() && now-c.compactLastAttemptAt in 0 until COMPACTION_RETRY_MS->"上次压缩未成功，短暂等待后再尝试；原上下文已保留。"
        chars<compactionTriggerChars(c)->"尚未达到自动压缩触发范围。"
        rows.size<=readContextKeep(c.contextKeepMessages)->"当前消息都在最近保留范围内，暂不压缩。"
        (rows.firstOrNull()?.text?.length ?: 0)>24000->"较早的单条消息超过压缩输入预算，暂不自动越过；可手动整理摘要。"
        automaticSources(c,now).isEmpty()->"可压缩的较早消息不足，先保留原上下文。"
        else->"下一次聊天请求前会尝试压缩较早消息。"
    }
    return ContextCompactionState(chars,message)
}
internal data class AutomaticCompactionPlan(val conversationId:String,val cursor:String,val previousSummary:String,val sources:List<ChatMessage>,val budget:Int,val keep:Int)
internal fun automaticCompactionPlan(c:Conversation,now:Long=System.currentTimeMillis()):AutomaticCompactionPlan? {
    val rows=automaticSources(c,now)
    if(rows.isEmpty())return null
    return AutomaticCompactionPlan(c.id,c.summaryThroughId,c.automaticSummary,rows,c.contextBudgetChars,c.contextKeepMessages)
}
internal fun applyAutomaticCompaction(c:Conversation,plan:AutomaticCompactionPlan,summary:String,now:Long):Conversation {
    require(c.id==plan.conversationId && c.autoCompact && c.summaryThroughId==plan.cursor && c.automaticSummary==plan.previousSummary && c.contextBudgetChars==plan.budget && c.contextKeepMessages==plan.keep) {"摘要来源或设置已变化。"}
    require(summary.trim().length in 1..2000 && plan.sources.isNotEmpty() && plan.sources.map {it.id}.distinct().size==plan.sources.size)
    require(plan.sources.all {source->c.messages.count {it.id==source.id}==1 && c.messages.first {it.id==source.id}==source}) {"摘要源消息已变化。"}
    val active=compactHistory(c);val end=active.indexOfFirst {it.id==plan.sources.last().id}
    require(end>=0 && active.take(end+1).none {it.status in setOf("queued","streaming")} && active.take(end+1).filter {it.status!="context" && it.text.isNotBlank()}==plan.sources) {"摘要范围内出现新消息，请保留原上下文。"}
    return c.copy(automaticSummary=summary.trim(),summaryThroughId=plan.sources.last().id,compactLastAttemptAt=now,compactLastSuccessAt=now,compactLastError="")
}
internal fun recordCompactionFailure(c:Conversation,now:Long):Conversation=c.copy(compactLastAttemptAt=now,compactLastError="自动压缩未成功，原聊天和原摘要已保留；两分钟后再尝试。")
internal fun automaticSources(c:Conversation,now:Long):List<ChatMessage> {
    if(!c.autoCompact || (c.compactLastError.isNotBlank() && now-c.compactLastAttemptAt in 0 until COMPACTION_RETRY_MS))return emptyList()
    val rows=compactionMessages(c);val keep=readContextKeep(c.contextKeepMessages)
    if(rows.sumOf {it.text.length.toLong()}<compactionTriggerChars(c) || rows.size<=keep)return emptyList()
    val all=compactHistory(c)
    val firstRetained=rows[rows.size-keep]
    val boundary=all.indexOfFirst {it.id==firstRetained.id}
    if(boundary<0)return emptyList()
    val older=all.take(boundary).takeWhile {it.status !in setOf("queued","streaming")}.filter {it.status!="context" && it.text.isNotBlank()}
    var chars=0
    return older.take(80).takeWhile {chars+=it.text.length;chars<=24000}.takeIf {it.sumOf {m->m.text.length}>=2000}.orEmpty()
}

internal fun summaryTranscript(room:Conversation,messages:List<ChatMessage>):org.json.JSONObject {
    val actors=linkedMapOf<Pair<String,String>,Int>()
    val rows=org.json.JSONArray()
    messages.forEach { message->
        val name=if(message.mine)"用户" else message.speaker.ifBlank{if(room.members.isEmpty())room.name else "身份未确认"}
        val id=if(message.mine)"local-user" else messageActorId(room,message)
        val actor=actors.getOrPut(id to name){actors.size}
        rows.put(org.json.JSONArray(listOf(message.time,message.mode,actor,message.text)))
    }
    val speakers=org.json.JSONArray()
    actors.keys.forEach{(id,name)->speakers.put(org.json.JSONArray(listOf(id,name)))}
    return org.json.JSONObject().put("actors",speakers).put("messages",rows)
}
