package com.mrfeng.kivotoschat
import org.junit.Assert.*
import org.junit.Test
class ConversationModeTest {
    @Test fun legacyAndUnknownModesKeepStory() {
        assertEquals("story", normalizeMode(""))
        assertEquals("story", normalizeMode("unknown"))
        assertEquals("dialogue", normalizeMode("dialogue"))
    }
    @Test fun switchPreservesHistoryAndMemory() {
        val original = Conversation(name="角色", persona="设定",
            messages=listOf(ChatMessage(text="你好", mine=true)),
            memories=listOf(MemoryEntry(topic="称呼", text="老师")))
        val changed = original.copy(mode="dialogue")
        assertSame(original.messages, changed.messages)
        assertSame(original.memories, changed.memories)
        assertEquals(original.id, changed.id)
    }
}
