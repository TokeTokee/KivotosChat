package com.mrfeng.kivotoschat

import org.junit.Assert.*
import org.junit.Test

class FloorToolsTest {
    @Test fun deletingSelectedFloorsDropsSummaryMemoryAndReplyReference(){
        val first=ChatMessage(id="a",mine=true,text="removed",mode="dialogue")
        val answer=ChatMessage(id="b",mine=false,text="answer",replyToId="a",mode="dialogue")
        val scene=ChatMessage(id="c",mine=false,text="scene",mode="story")
        val c=Conversation(name="test",persona="",messages=listOf(first,answer,scene),contextSummary="手动保存的设定",automaticSummary="removed",summaryThroughId="a",memories=listOf(MemoryEntry(topic="test",text="removed",sourceIds=listOf("a"))))
        assertEquals(answer,c.latestReplyFloor("dialogue"))
        val kept=c.withoutFloors(setOf("a","c"))
        assertEquals(listOf(answer.copy(replyToId="")),kept.messages)
        assertTrue(kept.memories.isEmpty())
        assertTrue(kept.automaticSummary.isEmpty())
        assertEquals("手动保存的设定",kept.contextSummary)
        assertNull(kept.latestReplyFloor("story"))
    }
}
