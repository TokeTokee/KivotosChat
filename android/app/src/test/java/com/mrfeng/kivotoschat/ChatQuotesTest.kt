package com.mrfeng.kivotoschat

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ChatQuotesTest {
    private val original = ChatMessage(id = "original", text = "我带了地图", mine = false, speaker = "优香", mode = "dialogue")
    private val reply = ChatMessage(text = "从哪出发？", mine = true, replyToId = original.id, mode = "dialogue")

    @Test fun quoteUsesOnlyAnAvailableMessageFromTheSameMode() {
        val room = Conversation(name = "群聊", persona = "", messages = listOf(original))
        assertTrue(quotedChatInput(room, reply).contains("优香"))
        assertTrue(quotedChatInput(room, reply).contains(original.text))
        assertEquals(reply.text, quotedChatInput(room.copy(messages = listOf(original.copy(status = "withdrawn"))), reply))
        assertNull(chatQuoteTarget(mapOf(original.id to original.copy(mode = "story")), reply))
        assertFalse(canQuoteChatMessage(original.copy(detail = "interaction:whisper")))
    }

    @Test fun eachCharacterMayShowOnlyOneQuotePerOriginalInDialogue() {
        val sticker = original.copy(id = "sticker", text = "", mine = true, stickerId = "tired")
        fun line(id: String, speaker: String, target: String = sticker.id) =
            original.copy(id = id, speakerId = speaker, replyToId = target, detail = "interaction:say")
        val first = line("a1", "a")
        val repeated = line("a2", "a")
        val manual = reply.copy(id = "manual", replyToId = sticker.id)
        val rows = listOf(original, sticker, first, repeated, line("b1", "b"), line("a3", "a", original.id), manual)
        val quotes = visibleChatQuotes(rows, "dialogue")
        assertEquals(setOf("a1", "b1", "a3", "manual"), quotes.keys)
        assertEquals(first.replyToId, repeated.replyToId)
        assertEquals(sticker, quotes["a1"])
        assertTrue("a2" in visibleChatQuotes(rows.map { it.copy(mode = "story") }, "story"))
    }

    @Test fun quoteIsDispatchedAloneAndRetainsItsOriginalId() {
        fun row(id: String) = JSONObject().put("role", "room").put("mode", "dialogue")
            .put("id", id).put("text", reply.text).put("time", 1L)
        val before = row("before")
        val quoted = row("quoted").put("quoteId", original.id)
        val after = row("after")
        assertEquals(listOf(before), dispatchableBatch(listOf(before, quoted, after), emptySet()))
        assertEquals(listOf(quoted), dispatchableBatch(listOf(quoted, after), emptySet()))
        assertEquals(original.id, queuedChatMessage(quoted).replyToId)
    }
}
