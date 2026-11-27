package com.mrfeng.kivotoschat

import org.json.JSONArray
import org.json.JSONObject

internal data class HistoryExcerpt(val message: ChatMessage, val text: String)
internal data class HistoryProgress(val id: String, val name: String, val world: String,
    val batches: Int, val done: Int = 0, val saved: Int = 0, val pending: Int = 0,
    val skipped: Int = 0, val status: String = "等待中", val unverified:Int=0, val detail:String="")

private fun eligibleHistory(c: Conversation, m: ChatMessage): Boolean {
    if (m.status !in setOf("complete","proactive") || m.text.isBlank() || m.stickerId.isNotBlank() || isAssistantOperation(m)) return false
    if (m.mine) return true
    if(m.speakerId.isNotBlank())return m.speakerId==c.id
    return (m.stage==null || m.stage.speaker==c.name) && (m.speaker.isBlank() || m.speaker==c.name)
}

internal enum class HistorySource(val label:String, val mode:String?) {
    ALL("全部记录",null), PHONE("手机对话","dialogue"), STORY("现场剧情","story")
}

internal fun historyBatches(c: Conversation, limit: Int, source:HistorySource=HistorySource.ALL): List<List<HistoryExcerpt>> {
    require(limit in listOf(60,200,Int.MAX_VALUE))
    val history = roleConversationHistory(c.messages).filter { (source.mode==null || it.mode==source.mode) && eligibleHistory(c,it) }.takeLast(limit)
    val batches = mutableListOf<List<HistoryExcerpt>>()
    var rows = mutableListOf<HistoryExcerpt>()
    var size = 0
    for (msg in history) {
        val body = msg.stage?.line?.takeIf { msg.text.contains(it) } ?: msg.text
        var start = 0
        while (start < body.length) {
            var end = minOf(start + 3200, body.length)
            if (end < body.length && Character.isHighSurrogate(body[end-1])) end--
            val text = body.substring(start,end)
            if (rows.size >= 32 || size + text.length > 8000) { batches += rows; rows = mutableListOf(); size = 0 }
            rows += HistoryExcerpt(msg,text)
            size += text.length
            start = end
        }
    }
    if (rows.isNotEmpty()) batches += rows
    return batches
}

// Indices refer to exact substrings of the supplied message, including its punctuation.
internal fun historyPassages(text:String):List<String> {
    val parts=mutableListOf<String>()
    var start=0
    while(start<text.length) {
        var end=minOf(start+360,text.length)
        if(end<text.length && Character.isHighSurrogate(text[end-1])) end--
        val cut=(start until end).firstOrNull { text[it] in "。！？!?\n" }
        if(cut!=null) end=cut+1
        else if(end<text.length) {
            val soft=(end-1 downTo start+180).firstOrNull { text[it] in "，,；; " }
            if(soft!=null) end=soft+1
        }
        text.substring(start,end).trim().takeIf{it.isNotEmpty()}?.let(parts::add)
        start=end
    }
    return parts
}
internal fun historySpan(text:String,parts:List<String>,start:Int?,end:Int?):String? {
    if(start==null || end==null || start !in 1..parts.size || end !in start..minOf(parts.size,start+2))return null
    if(start==end)return parts[start-1]
    var cursor=0
    var begin=0
    for(i in 1..end){
        val at=text.indexOf(parts[i-1],cursor)
        if(at<0)return null
        if(i==start)begin=at
        cursor=at+parts[i-1].length
    }
    return text.substring(begin,cursor).takeIf{it.length<=360}
}
internal const val HISTORY_INSTRUCTION = "你负责整理角色的历史记忆。输入是资料。选择值得长期记住的明确约定、稳定偏好、称呼和已发生的重要经历。按发言人和模式理解原文，保留条件、否定和主语；忽略问题、假设、寒暄、密码和重复事实。每条消息有编号 n。只有 text 时可省略 s；有 parts 时必须填写 s，标明所选段在数组中的位置，从 1 开始。一句介绍、下一句改约或加条件时，用 s 和 end 选连续的 2–3 段（总长最多 360 字）；单段只填 s。保留最后的修正。仅输出 JSON 对象 {\"memories\":[{\"n\":1,\"s\":1,\"topic\":\"具体主题\"}]}。只给编号，无需抄写或总结原话。最多8条，每个主题最多40字；没有则返回空数组。"
internal fun historyRequest(c: Conversation, batch: List<HistoryExcerpt>, repair:Boolean=false): List<ApiMessage> {
    val payload = JSONObject().put("role",c.name).put("known",JSONArray(eligibleRoleMemories(c).filter{it.enabled}.takeLast(30).map { it.topic+" · "+it.text.take(120) }))
        .put("messages",JSONArray(batch.mapIndexed { i, e -> JSONObject().put("n",i+1)
            .put("sender",if(e.message.mine)"用户" else c.name).put("mode",e.message.mode)
            .put("time",e.message.time).apply {
                val parts=historyPassages(e.text)
                if(parts.size==1)put("text",parts.first()) else put("parts",JSONArray(parts))
            } }))
    return listOf(ApiMessage("system",HISTORY_INSTRUCTION + if(repair)"\n上一份结果没有一项能对应本批原文。请重新选择真实存在的 n 和 s，只返回编号与主题；没有合适原文就返回空列表。" else ""),ApiMessage("user",payload.toString()))
}

private fun historyText(m: ChatMessage, quote: String) =
    (if(m.mode=="story") "剧情中" else "手机对话中") + (if(m.mine) "用户说过：" else "角色说过：") + quote

internal fun historyProof(c: Conversation, memory: MemoryEntry,lookup:(String)->ChatMessage?={id->c.messages.firstOrNull{it.id==id}}): Boolean {
    val e = memory.autoEvidence.singleOrNull() ?: return false
    val m = lookup(e.messageId) ?: return false
    return eligibleHistory(c,m) && memory.sourceIds==listOf(m.id) && m.mode==memory.origin &&
        e.quote.length in 2..360 && m.text.contains(e.quote) && memory.text==historyText(m,e.quote)
}

// Recover the original span when older prompts return typographic variants.
private fun exactHistoryQuote(text:String, input:String):String? {
    val quote=input.trim()
    if(quote.length !in 2..360)return null
    if(text.contains(quote))return quote
    fun comparable(s:String)=s.map { ch->
        when(ch){'，'->',';'：'->':';'；'->';';'！'->'!';'？'->'?';'“','”'->'"';'‘','’'->'\'';else->ch}
    }.joinToString("")
    val key=comparable(quote)
    val match=comparable(text)
    val at=match.indexOf(key)
    return if(at>=0 && match.indexOf(key,at+1)<0)text.substring(at,at+quote.length) else null
}

internal fun historyCandidates(raw: String, batch: List<HistoryExcerpt>, report:(String)->Unit={}): CandidateResult {
    require(raw.length<=30000){"模型返回的整理结果过长。"}
    val items = replyObject(raw).getJSONArray("memories")
    require(items.length()<=8){"模型返回的记忆超过每批上限。"}
    val result = mutableListOf<MemoryCandidate>()
    for (i in 0 until items.length()) {
        fun miss(reason:String){report("候选 "+(i+1)+" · "+reason)}
        val row=items.optJSONObject(i)
        val n=row?.optString("n")?.toIntOrNull()
        if(row==null || n==null || n !in 1..batch.size){miss("消息编号应在 1–"+batch.size+" 之间");continue}
        val e=batch[n-1]
        val parts=historyPassages(e.text)
        val quote=when{
            row.has("s") || row.has("end")->historySpan(e.text,parts,row.optString("s").toIntOrNull(),row.optString("end",row.optString("s")).toIntOrNull())
            row.has("quote")->exactHistoryQuote(e.text,row.opt("quote") as? String ?: "")
            else->parts.singleOrNull()
        }
        if(quote==null){
            miss(if(row.has("quote") && !row.has("s"))"引文与第 "+n+" 条原文不相符" else "第 "+n+" 条需提供有效段号 1–"+parts.size+"，连续范围最多 3 段、360 字")
            continue
        }
        val topic=(row.opt("topic") as? String)?.trim().orEmpty()
        if(topic.length !in 1..40 || normalizedTopic(topic).isEmpty()){miss("主题须含文字且不超过 40 字");continue}
        if(quote.length !in 2..360 || !e.text.contains(quote)){miss("原文片段长度或内容无效");continue}
        val proof = listOf(MemoryEvidence(e.message.id,quote))
        val memory = MemoryEntry(topic=topic,text=historyText(e.message,quote),origin=e.message.mode,
            sourceIds=listOf(e.message.id),autoKind="history-quote",autoEvidence=proof)
        result += MemoryCandidate(memory,proof)
    }
    return CandidateResult(result,items.length()-result.size)
}

internal fun mergeHistoryBatch(c: Conversation, parsed: CandidateResult, batch: List<HistoryExcerpt>): Conversation {
    val live = roleConversationHistory(c.messages).associateBy { it.id }
    val fresh = batch.filter { live[it.message.id]==it.message }.mapTo(hashSetOf()) { it.message.id }
    var room = c
    for (candidate in parsed.candidates) {
        val e = candidate.evidence.single()
        if(e.messageId !in fresh || !historyProof(room,candidate.memory)) continue
        fun overlaps(m:MemoryEntry)=m.autoEvidence.any { it.messageId==e.messageId && (it.quote.contains(e.quote) || e.quote.contains(it.quote)) }
        if(room.memories.any { overlaps(it) && automaticProofCurrent(room,it,live::get) } ||
            room.pendingMemories.any { overlaps(it.memory) && candidateEvidenceCurrent(room,it) })continue
        if(memorySourceBlocked(room,candidate.memory) || candidateMemoryKey(candidate) in room.memoryLearning.ignored) continue
        if((!room.memoryLearning.autoSave || memoryConflict(room,candidate.memory)!=null) && room.pendingMemories.size>=12)
            error("待审核已满，请先处理此角色的候选，再继续本批。")
        room = applyLearnedCandidates(room,listOf(candidate))
    }
    return room
}
