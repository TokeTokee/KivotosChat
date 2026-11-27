package com.mrfeng.kivotoschat

import org.junit.Assert.*
import org.junit.Test

class LongHistoryMemoryTest {
    private val role = Conversation(id="guide", name="向导", persona="", mode="dialogue")
    private fun phone(id:String,text:String,at:Long=1L) =
        ChatMessage(id=id,time=at,mine=true,text=text,mode="dialogue",status="complete")

    @Test fun approvedEvidenceTracksBothSourceBodiesAcrossReloadAndManualRevision() {
        val first=phone("a","我周五去书店。")
        val second=phone("b","我周五带上借书证。")
        val c=role.copy(messages=listOf(first,second))
        val evidence=listOf(MemoryEvidence("a","去书店"),MemoryEvidence("b","带上借书证"))
        val entry=MemoryEntry(id="books",topic="还书约定",text="周五去书店还书",origin="dialogue",sourceIds=listOf("a","b"))
        val pending=mergeMemoryCandidates(c,listOf(MemoryCandidate(entry,evidence)))
        val stored=confirmMemoryCandidate(pending,"books",entry)
        val loaded=conversationsFromJson(conversationsToJson(listOf(stored))).single()
        assertEquals(listOf("books"),selectRoleMemories(loaded,"还书约定").map{it.id})
        val edited=loaded.copy(messages=listOf(first,second.copy(text=second.text+"更正，我把证件弄丢了。")))
        assertEquals("原文依据已变化",roleMemoryRecallPlan(edited,"还书约定").single().reason)
        assertTrue(selectRoleMemories(edited,"还书约定").isEmpty())
        val stalePending=pending.copy(messages=edited.messages)
        assertTrue(runCatching{confirmMemoryCandidate(stalePending,"books",entry)}.isFailure)
        val manual=revisedMemoryConversation(edited,edited.memories.single().copy(text="借书证已经找回"))
        assertEquals("借书证已经找回",selectRoleMemories(manual,"还书约定").single().text)
        val legacy=loaded.copy(memories=listOf(loaded.memories.single().copy(sourceVersions=emptyList())),messages=listOf(first))
        assertTrue(selectRoleMemories(legacy,"还书约定").isEmpty())
    }

    @Test fun oldRelevantMemoryBeatsRecentNoiseAndInspectorMatchesSendOrder() {
        val notes=(1..220).map{MemoryEntry(id="n"+it,topic="n"+it,text="noise"+it,updatedAt=it.toLong())}
        val old=MemoryEntry(id="rare",topic="香菜",text="我不吃香菜",keywords=listOf("香菜"),updatedAt=1)
        val pinned=notes.takeLast(7).map{it.copy(pinned=true)}
        val c=role.copy(memories=listOf(old)+notes.dropLast(7)+pinned)
        val plan=roleMemoryRecallPlan(c,"晚饭可以放香菜吗")
        assertTrue(plan.take(5).any{it.selected&&it.memory.id=="rare"})
        assertEquals(selectRoleMemories(c,"晚饭可以放香菜吗").map{it.id},plan.filter{it.selected}.map{it.memory.id})
        assertTrue(plan.count{it.selected}<=8)
        val plain=c.copy(memories=notes)
        assertTrue(selectRoleMemories(plain,"彗星").isEmpty())
        assertEquals(3,selectRoleMemories(plain,"还记得什么").size)
    }

    @Test fun historyRangeUsesOnlyContiguousOriginalTextAndKeepsCorrections() {
        val source="收到。收到。  周五去书店。\n改到周六。"
        val parts=historyPassages(source)
        assertEquals("收到。  周五去书店。\n改到周六。",historySpan(source,parts,2,4))
        assertNull(historySpan(source,parts,1,4))
        assertNull(historySpan(source,parts,null,2))
        val long="甲".repeat(200)+"。"+"乙".repeat(200)+"。"
        assertNull(historySpan(long,historyPassages(long),1,2))
    }

    @Test fun correctedSourceCanBeRebuiltFromTheSameMessageWithoutSavingAnInflightResult() {
        val source=phone("meeting","周五去书店。")
        val initial=role.copy(messages=listOf(source))
        val batch=historyBatches(initial,60).single()
        val raw="""{"memories":[{"n":1,"s":1,"topic":"还书约定"}]}"""
        val original=historyCandidates(raw,batch)
        val saved=mergeHistoryBatch(initial,original,batch)
        assertEquals(1,saved.memories.size)
        val corrected=saved.copy(messages=listOf(source.copy(text=source.text+"改到周六。")))
        assertTrue(selectRoleMemories(corrected,"还书约定").isEmpty())
        assertEquals(corrected,mergeHistoryBatch(corrected,original,batch))
        val fresh=historyBatches(corrected,60).single()
        val parsed=historyCandidates("""{"memories":[{"n":1,"s":1,"end":2,"topic":"还书约定"}]}""",fresh)
        val pending=mergeHistoryBatch(corrected,parsed,fresh)
        val candidate=pending.pendingMemories.single()
        val updated=confirmMemoryCandidate(pending,candidate.memory.id,candidate.memory.copy(id=saved.memories.single().id))
        assertTrue(selectRoleMemories(updated,"还书约定").single().text.endsWith("改到周六。"))
        assertFalse(memorySourceBlocked(updated,updated.memories.single()))
    }

    @Test fun oldBookmarksStillReachStoryRequestsAfterHundredsOfMessages() {
        val messages=(0..420).map{i->phone("p"+i,"日常"+i,i.toLong()+1).copy(favorite=i in listOf(1,2,3))}
        val c=role.copy(messages=messages)
        val ids=phoneHandoff(c,true).rows.map{it.id}
        assertTrue("p2" in ids && "p3" in ids && "p1" !in ids && "p420" in ids)
        assertTrue(phoneHandoff(c,false).rows.isEmpty())
    }
}
