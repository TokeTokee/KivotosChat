package com.mrfeng.kivotoschat

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class HistoryRebuildTest {
    private val source=ChatMessage(id="tea",text="周四闭馆，我们约好周五去还书。",mine=false,mode="story")
    private val role=Conversation(id="reader",name="向导",persona="",messages=listOf(source))
    private fun raw(vararg rows:Pair<Int,String>)=JSONObject().put("memories",JSONArray(rows.map { (n,q) ->
        JSONObject().put("topic","还书约定").put("n",n).put("quote",q)
    })).toString()
    @Test fun rejectedRowsIdentifyTheBrokenReferenceAndRetainVerifiedRows(){
        val batch=historyBatches(role,60).single()
        val errors=mutableListOf<String>()
        val result=historyCandidates("""{"memories":[{"n":4,"s":1,"topic":"日期"},{"n":1,"s":88,"topic":"日期"},{"n":1,"quote":"无此原文","topic":"日期"},{"n":1,"s":1,"topic":"约定"}]}""",batch){errors.add(it)}
        assertEquals(1,result.candidates.size)
        assertEquals(3,result.rejected)
        assertTrue(errors[0].contains("候选 1 · 消息编号"))
        assertTrue(errors[1].contains("有效段号"))
        assertTrue(errors[2].contains("引文"))
        assertEquals(0,historyCandidates("""{"memories":[]}""",batch){fail(it)}.rejected)
    }
    @Test fun numberedEvidenceUsesOriginalTextAndSkipsUnknownIndices() {
        val c=role.copy(messages=listOf(source.copy(text="你好！我不喝茶，明天也不喝。")))
        val batch=historyBatches(c,60).single()
        val payload=JSONObject(historyRequest(c,batch).last().content).getJSONArray("messages").getJSONObject(0)
        assertEquals("我不喝茶，明天也不喝。",payload.getJSONArray("parts").getString(1))
        val result=historyCandidates("""{"memories":[{"n":"1","s":2,"topic":"饮品"},{"n":1,"s":99,"topic":"未知"}]}""",batch)
        assertEquals(1,result.rejected)
        assertEquals("我不喝茶，明天也不喝。",result.candidates.single().evidence.single().quote)
        assertEquals("我不喝茶，明天也不喝。",historyCandidates(raw(1 to "我不喝茶,明天也不喝。"),batch).candidates.single().evidence.single().quote)
        assertEquals(1,historyCandidates(raw(1 to "我喝茶"),batch).rejected)
        val long="😀".repeat(310)+"。"
        assertEquals(long,historyPassages(long).joinToString(""))
        assertTrue(historyPassages(long).all{it.length<=360})
    }
    @Test fun historyQuoteIsAttributedPersistedAndDeduplicated() {
        val batch=historyBatches(role,60).single()
        val parsed=historyCandidates(raw(1 to "约好周五去还书",2 to "捏造"),batch)
        assertEquals(1,parsed.rejected)
        val stored=mergeHistoryBatch(role,parsed,batch)
        assertEquals("剧情中角色说过：约好周五去还书",stored.memories.single().text)
        assertTrue(automaticProofCurrent(stored,stored.memories.single()))
        assertEquals(stored,mergeHistoryBatch(stored,parsed,batch))
        assertEquals(stored,conversationsFromJson(conversationsToJson(listOf(stored))).single())
        assertTrue(mergeHistoryBatch(role.copy(messages=listOf(source.copy(text="原文已编辑"))),parsed,batch).memories.isEmpty())
        val removed=forgetLearnedMemory(stored,stored.memories.single().id)
        assertTrue(mergeHistoryBatch(removed,parsed,batch).memories.isEmpty())
    }
    @Test fun reviewOnlyAndManualConflictsPreserveExistingFacts(){
        val batch=historyBatches(role,60).single()
        val parsed=historyCandidates(raw(1 to "约好周五去还书"),batch)
        val manual=MemoryEntry(topic="还书约定",text="另有约定",pinned=true)
        val conflict=mergeHistoryBatch(role.copy(memories=listOf(manual)),parsed,batch)
        assertEquals(listOf(manual),conflict.memories)
        assertEquals(1,conflict.pendingMemories.size)
        val off=mergeHistoryBatch(role.copy(memoryLearning=MemoryLearning(autoSave=false)),parsed,batch)
        assertTrue(off.memories.isEmpty());assertTrue(candidateEvidenceCurrent(off,off.pendingMemories.single()))
    }
    @Test fun implicitPassageNeedsExactlyOneSourceAndNoConflictingSelector(){
        val result="""{"memories":[{"n":1,"topic":"还书"}]}"""
        val one=historyBatches(role,60).single()
        assertEquals(source.text,historyCandidates(result,one).candidates.single().evidence.single().quote)
        assertEquals(1,historyCandidates(result.replace("\"topic\"","\"s\":0,\"topic\""),one).rejected)
        assertEquals(1,historyCandidates(result.replace("\"topic\"","\"quote\":\"明天放假\",\"topic\""),one).rejected)
        val multi=historyBatches(role.copy(messages=listOf(source.copy(text="先回家。明天还书。"))),60).single()
        assertEquals(1,historyCandidates(result,multi).rejected)
    }
    @Test fun scopedHistoryLimitsOnlyEligibleMessagesInThatMode(){
        val mixed=(1..66).flatMap{n->listOf(source.copy(id="s"+n),source.copy(id="d"+n,mode="dialogue"))}
        val c=role.copy(messages=mixed)
        val story=historyBatches(c,60,HistorySource.STORY).flatten()
        val phone=historyBatches(c,60,HistorySource.PHONE).flatten()
        assertEquals((7..66).map{"s"+it},story.map{it.message.id})
        assertEquals((7..66).map{"d"+it},phone.map{it.message.id})
        assertEquals(132,historyBatches(c,Int.MAX_VALUE).flatten().size)
    }
    @Test fun historyRangeIsBoundedAndExcludesOtherSpeakersAndTasks(){
        val lines=(1..65).map{source.copy(id="m"+it,text="记录"+it)}
        val c=role.copy(messages=lines+source.copy(speakerId="someone")+source.copy(text="任务",detail="mobile-tool:done"))
        val batches=historyBatches(c,60)
        assertEquals(60,batches.flatten().size);assertEquals("m6",batches.first().first().message.id)
        val long=role.copy(messages=listOf(source.copy(text="长句".repeat(5200))))
        assertEquals(long.messages.single().text,historyBatches(long,Int.MAX_VALUE).flatten().joinToString(""){it.text})
    }
}
