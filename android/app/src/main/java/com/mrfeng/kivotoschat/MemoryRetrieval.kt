package com.mrfeng.kivotoschat

import java.util.Locale
import kotlin.math.ln

internal data class MemoryRecallDecision(val memory:MemoryEntry,val selected:Boolean,val reason:String,val score:Double=0.0,val promptText:String=memory.text)
private data class RankedMemory(val memory:MemoryEntry,val score:Double,val reason:String,val priority:Boolean)

// Local topic expansion, not a semantic embedding service. Exact source/mode checks happen first.
private val memoryDomains=listOf(
    listOf("早餐","午餐","晚餐","晚饭","吃什么","菜谱","饮食","口味","肥肉","瘦肉","香菜","辣","海鲜","素食"),
    listOf("饮料","饮品","喝什么","咖啡","奶茶","茶","无糖","牛奶"),
    listOf("游戏","手游","主机","攻略","碧蓝档案","蔚蓝档案","原神","星穹铁道"),
    listOf("音乐","听歌","歌曲","歌单","演唱会"),
    listOf("绘画","画画","插画","画图","绘图"),
    listOf("读书","书籍","小说","阅读"),
    listOf("宠物","猫咪","小猫","狗狗","小狗"),
    listOf("旅行","旅游","出游","景点","行程")
)
private fun memoryTokens(text:String):Set<String> = buildSet {
    val lower=text.lowercase(Locale.ROOT)
    Regex("[a-z0-9_]{2,}").findAll(lower).forEach{add(it.value)}
    Regex("[\\p{IsHan}]+").findAll(lower).forEach{m->if(m.value.length==1)add(m.value)else addAll(m.value.windowed(2))}
}.minus(setOf("老师","用户","我们","你们","这个","那个","什么","一下","原话","喜欢"))

internal fun compactRecallText(text:String,query:String):String {
    if(text.length<=300)return text
    val sentences=Regex("[^。！？.!?\\n]+[。！？.!?]*|[。！？.!?]+").findAll(text).map{it.value.trim()}.filter{it.isNotEmpty()}.toList()
    if(sentences.size<4)return text
    val q=memoryTokens(query)
    val keep=linkedSetOf(0,sentences.lastIndex)
    val matches=sentences.indices.filter{it !in keep}.map{it to memoryTokens(sentences[it]).intersect(q).size}
    val best=matches.maxOfOrNull{it.second} ?: 0
    if(best==0)return text
    keep.addAll(matches.filter{it.second==best}.map{it.first})
    val excerpt=keep.sorted().mapIndexed{index,i->(if(index>0 && i-1 !in keep)" … " else "")+sentences[i]}.joinToString("")
    return if(excerpt.length<text.length)excerpt else text
}
internal fun recallMemoryPlan(memories:List<MemoryEntry>,query:String,maxChars:Int=2400,maxCount:Int=8,compact:Boolean=true):List<MemoryRecallDecision> {
    require(maxChars>=0&&maxCount>=0)
    val q=query.lowercase(Locale.ROOT)
    val queryTerms=memoryTokens(q)
    val focus=q.substringAfterLast('\n').trim()
    val focusTerms=memoryTokens(focus)
    val eligible=memories.filter{it.enabled}
    val docs=eligible.associate{it.id to memoryTokens(it.topic+" "+it.text+" "+it.keywords.joinToString(" "))}
    // Count each term once per document, so a matching quote does not rescan the entire archive.
    val frequency=mutableMapOf<String,Int>()
    docs.values.forEach { terms->terms.forEach { term->if(term in queryTerms)frequency[term]=(frequency[term] ?: 0)+1 } }
    val ranked=eligible.map{m->
        val terms=docs.getValue(m.id)
        val hits=terms.intersect(queryTerms)
        val overlap=hits.sumOf{term->ln(1.0+(eligible.size+1.0)/(1+frequency.getValue(term)))*(if(term in focusTerms)3.0 else 1.0)}
        val keyword=m.keywords.count{q.contains(it.lowercase(Locale.ROOT))}
        val domain=memoryDomains.count{words->words.any{q.contains(it)}&&words.any{m.text.contains(it)||m.keywords.any{k->k.contains(it)}}}
        val address=m.autoKind=="explicit"&&normalizedTopic(m.topic)=="称呼"
        val priority=m.pinned||m.autoKind=="role-relation"||address
        val score=overlap+keyword*5.0+domain*2.0+m.keywords.count{it.isNotBlank() && focus.contains(it,true)}*8.0
        val reason=when {m.autoKind=="role-relation"->"角色约定";address->"稳定称呼";m.pinned->"置顶";keyword>0->"关键词命中";overlap>0->"正文相关";domain>0->"同类话题";else->"本轮话题未匹配"}
        RankedMemory(m,score,reason,priority)
    }
    val order=compareByDescending<RankedMemory>{it.score}.thenByDescending{it.memory.updatedAt}.thenBy{it.memory.id}
    val priority=ranked.filter{it.priority}.sortedWith(compareByDescending<RankedMemory>{it.memory.autoKind=="role-relation"}.thenByDescending{normalizedTopic(it.memory.topic)=="称呼"}.then(order))
    // Reserve capacity for topical memories when many unrelated entries are pinned.
    val askingForMemories=Regex("记得.{0,8}(哪些|什么)|记住了.{0,6}(哪些|什么)|说过什么|回顾.{0,6}(经历|记忆)|what do you remember",RegexOption.IGNORE_CASE).containsMatchIn(query.substringAfterLast('\n'))
    val recent=if(askingForMemories)ranked.sortedByDescending{it.memory.updatedAt}.take(3) else emptyList()
    val pool=(priority.take(minOf(4,maxCount))+ranked.filter{it.score>0}.sortedWith(order)+priority.drop(minOf(4,maxCount))+recent).distinctBy{it.memory.id}
    val selected=linkedMapOf<String,String>();val excerpts=mutableMapOf<String,String>();var used=0
    pool.forEach{r->val excerpt=if(compact)compactRecallText(r.memory.text,query) else r.memory.text
        excerpts[r.memory.id]=excerpt
        val cost=memoryLine(r.memory).length-r.memory.text.length+excerpt.length+1
        if(selected.size<maxCount&&used+cost<=maxChars){selected[r.memory.id]=if(!r.priority && r.score==0.0 && askingForMemories)"询问过往记忆，选用近期记录" else r.reason;used+=cost}}
    val byId=ranked.associateBy{it.memory.id}
    return memories.map{m->val r=byId[m.id];MemoryRecallDecision(m,m.id in selected,when {
        !m.enabled->"已关闭";m.id in selected->selected.getValue(m.id)
        r?.priority==true||(r?.score?:0.0)>0->"超过本轮条数或字符预算";else->"本轮话题未匹配"
    },r?.score?:0.0,excerpts[m.id]?:m.text)}.sortedWith(compareByDescending<MemoryRecallDecision>{it.selected}.thenBy{selected.keys.indexOf(it.memory.id)})
}

internal fun roleMemoryRecallPlan(c:Conversation,query:String):List<MemoryRecallDecision> {
    if(c.memories.isEmpty())return emptyList()
    val index=c.messages.associateBy{it.id}
    val conflicts=pendingMemoryConflicts(c)
    val skipped=mutableListOf<MemoryRecallDecision>()
    val valid=c.memories.filter { m->
        val reason=memoryExclusion(c,m,conflicts,index::get)
        if(reason!=null)skipped+=MemoryRecallDecision(m,false,reason)
        reason==null
    }
    return recallMemoryPlan(valid,query,compact=c.compactMemory)+skipped
}

internal fun memoryLearningHealth(c:Conversation):String {
    val s=c.memoryLearning;val fresh=memoryLearningFreshSources(c)
    return when {
        !s.enabled->"自动整理未开启，已保存记忆仍可召回"
        c.pendingMemories.size>=12->"待审核已满12条，定期提取暂停；明确原话仍可本地保存"
        (fresh.firstOrNull()?.text?.length ?: 0)>16000->"本轮只整理超长消息的前16000字，再继续后续消息"
        fresh.size>=s.interval->"待检查${fresh.size}条；下次正常回复从最早未检查处继续"
        else->"新消息${fresh.size}/${s.interval}条；达到间隔后检查"
    }
}

internal fun memoryConflicts(c:Conversation,m:MemoryEntry):List<MemoryEntry> = c.memories.filter{old->old.id!=m.id&&(
    normalizedTopic(old.topic)==normalizedTopic(m.topic)||
    m.autoKind=="role-relation"&&old.autoKind=="role-relation"&&old.subjects==m.subjects||
    m.autoKind=="explicit"&&m.keywords.any{word->old.text.contains(word,true)||old.keywords.any{it.equals(word,true)}})}

internal fun memoryConflict(c:Conversation,m:MemoryEntry):MemoryEntry? = memoryConflicts(c,m).firstOrNull()

internal fun candidateMemoryKey(c:MemoryCandidate)=learnedMemoryKey(c.memory.copy(autoEvidence=c.evidence))
