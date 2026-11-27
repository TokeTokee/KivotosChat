package com.mrfeng.kivotoschat

import org.junit.Test
import org.junit.Assert.*

class MemoryWorkbenchTest {
    private fun memory(id:String,text:String,pinned:Boolean=false)=MemoryEntry(id=id,topic=id,text=text,pinned=pinned,updatedAt=1)
    private val base=Conversation(id="test",name="测试",persona="",mode="dialogue")
    @Test fun foodTopicRecallsDietWithoutExactWords() {
        val rows=listOf(memory("饮食","用户不吃肥肉"),memory("音乐","用户喜欢听交响乐"))
        assertEquals(listOf("饮食"),selectMemories(rows,"今天晚饭吃什么").map{it.id})
    }
    @Test fun manyPinsLeaveRoomForRelevantPreference() {
        val rows=(1..12).map{memory("pin$it","无关记录$it",true)}+memory("饮食","不吃肥肉")
        val plan=recallMemoryPlan(rows,"晚餐推荐")
        assertTrue(plan.single{it.memory.id=="饮食"}.selected)
        assertEquals(8,plan.count{it.selected})
        assertTrue(plan.any{it.reason=="超过本轮条数或字符预算"})
    }
    @Test fun disabledAndBudgetNeverBecomeSelected() {
        val rows=listOf(memory("large","字".repeat(1000),true),memory("off","晚饭",true).copy(enabled=false))
        assertTrue(recallMemoryPlan(rows,"晚饭",maxChars=50).none{it.selected})
        assertEquals("已关闭",recallMemoryPlan(rows,"晚饭").single{it.memory.id=="off"}.reason)
    }
    @Test fun inspectorUsesSameSelectionAsPrompt() {
        val rows=listOf(memory("food","不吃肥肉"),memory("drink","无糖奶茶"))
        assertEquals(selectMemories(rows,"晚饭").map{it.id},recallMemoryPlan(rows,"晚饭").filter{it.selected}.map{it.memory.id})
    }
    @Test fun backlogIsProcessedInOrderWithoutSkippingOldMessages() {
        var c=configureMemoryLearning(base,true,4,autoSave=false).copy(messages=(1..30).map{ChatMessage(id="u$it",text="完整消息$it",mine=true,mode="dialogue",status="complete")})
        val first=planMemoryLearning(c)!!
        assertEquals("u1",first.sources.first().id);assertEquals("u12",first.sources.last().id)
        c=finishMemoryLearning(c,first,CandidateResult(emptyList(),0))
        assertEquals("u13",planMemoryLearning(c)!!.sources.first().id)
    }
    @Test fun oversizeSourceIsExplainedInsteadOfSilentlyConsumed() {
        val c=configureMemoryLearning(base,true,4).copy(messages=(1..4).map{ChatMessage(id="u$it",text="字".repeat(16001),mine=true,mode="dialogue",status="complete")})
        val plan=planMemoryLearning(c)!!
        assertEquals("u1",plan.sources.single().id)
        assertTrue(memoryLearningPrompt(c,plan).contains("字".repeat(16000)))
        assertFalse(memoryLearningPrompt(c,plan).contains("字".repeat(16001)))
        assertEquals("u1",finishMemoryLearning(c,plan,CandidateResult(emptyList(),0)).memoryLearning.dialogueThrough)
        assertTrue(memoryLearningHealth(c).contains("前16000"))
    }
    @Test fun hubHasSearchableStableEntries() {
        assertEquals(hubEntries.size,filterHubEntries("").size)
        assertEquals("connection",filterHubEntries("复连").single().id)
        assertEquals("tools",filterHubEntries("CSV").single().id)
        assertTrue(filterHubEntries("记忆","任务与电脑").isEmpty())
    }
}
