package com.mrfeng.kivotoschat

import org.junit.Assert.*
import org.junit.Test

class MemoryReviewRegressionTest {
    private fun message(id:String,text:String,mine:Boolean=true)=ChatMessage(id=id,text=text,mine=mine,mode="dialogue",time=1000)
    private fun role()=Conversation(id="role",name="优香",persona="",mode="dialogue",memoryLearning=MemoryLearning(enabled=true,autoSave=true))
    @Test fun oldSeparationCannotInvalidateLaterRelationship() {
        val c=role().copy(messages=listOf(message("old","我们分手吧"),message("proposal","请和我结婚吧"),message("agreement","我愿意。",false)))
        val learned=learnLocalContinuity(c)
        assertEquals(1,learned.memories.count{it.autoKind=="role-relation"})
        val later=learnLocalContinuity(learned.copy(messages=learned.messages+message("new","晚上好")))
        assertTrue(later.pendingMemories.isEmpty())
        assertTrue(pendingMemoryConflicts(later).isEmpty())
        val separated=learnLocalContinuity(later.copy(messages=later.messages+message("after","我们分手吧")))
        assertTrue(separated.pendingMemories.isNotEmpty())
        assertTrue(pendingMemoryConflicts(separated).isNotEmpty())
    }
    @Test fun pendingCorrectionSuppressesAllMatchingOldMemories() {
        val a=MemoryEntry(id="a",topic="饮品偏好",text="用户每天都喝咖啡",keywords=listOf("咖啡"),origin="manual")
        val b=MemoryEntry(id="b",topic="早餐习惯",text="用户早餐必喝咖啡",keywords=listOf("咖啡"),origin="manual")
        val c=learnLocalContinuity(role().copy(memories=listOf(a,b),messages=listOf(message("correction","我不喝咖啡"))))
        assertEquals(1,c.pendingMemories.size)
        assertEquals(setOf("a","b"),pendingMemoryConflicts(c))
        assertTrue(selectRoleMemories(c,"咖啡").isEmpty())
    }
}
