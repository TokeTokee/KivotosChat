package com.mrfeng.kivotoschat

import org.junit.Assert.*
import org.junit.Test

class MemoryJsonTest {
    @Test fun provenanceRoundTripsAndLegacyRemainsUnknown() {
        val entry = MemoryEntry(topic = "经历", text = "剧情中去过海边", origin = "story")
        val json = memoriesToJson(listOf(entry))
        assertEquals(entry, memoriesFromJson(json).single())
        json.getJSONObject(0).remove("origin")
        assertEquals("unknown", memoriesFromJson(json).single().origin)
        json.getJSONObject(0).put("origin", "invented")
        assertEquals("unknown", memoriesFromJson(json).single().origin)
        assertEquals("- [剧情经历] 经历：剧情中去过海边",memoryLine(entry))
    }
    @Test fun sourceModeDeterminesOriginInsteadOfModelClaim() {
        val response = """{"memories":[{"topic":"饮品","text":"喜欢茶","origin":"dialogue","evidence":[{"messageId":"s","quote":"喜欢茶"},{"messageId":"d","quote":"喜欢茶"}]}]}"""
        val story = ChatMessage(id="s", text="喜欢茶", mine=true, mode="story")
        val dialogue = ChatMessage(id="d", text="喜欢茶", mine=true, mode="dialogue")
        assertEquals("mixed", parseMemoryCandidates(response, listOf(story, dialogue)).candidates.single().memory.origin)
        assertEquals("story", inferMemoryOrigin(listOf(story)))
        assertEquals("dialogue", inferMemoryOrigin(listOf(dialogue)))
        assertEquals("unknown", inferMemoryOrigin(emptyList()))
        assertTrue(parseMemoryCandidates(response, listOf(story.copy(status="context"), dialogue)).candidates.isEmpty())
    }
    @Test fun oldChatFormatHasEmptyMemoryList() { assertTrue(memoriesFromJson(null).isEmpty()) }
    @Test fun memoryMetadataRoundTrips() {
        val m = MemoryEntry(topic = "饮品", text = "乌龙茶", keywords = listOf("茶"), pinned = true,
            enabled = false, sourceIds = listOf("u1"), createdAt = 123, updatedAt = 456)
        assertEquals(listOf(m), memoriesFromJson(memoriesToJson(listOf(m))))
    }
    @Test fun candidatesRequireUserSourcesAndExactQuotes() {
        val response = """{"memories":[{"topic":"饮品","text":"喜欢茶","keywords":["茶"],"evidence":[{"messageId":"u1","quote":"我喜欢茶"}]},{"topic":"宠物","text":"养猫","evidence":[{"messageId":"a1","quote":"你养猫"}]}]}"""
        val result = parseMemoryCandidates(response, listOf(ChatMessage(id = "u1", text = "我喜欢茶", mine = true), ChatMessage(id = "a1", text = "你养猫", mine = false)))
        assertEquals(1, result.candidates.size); assertEquals(1, result.rejected)
        assertEquals(listOf("u1"), result.candidates.single().memory.sourceIds)
    }
    @Test fun fencedEmptyCandidatesAreAccepted() {
        assertTrue(parseMemoryCandidates("```json\n{\"memories\":[]}\n```", emptyList()).candidates.isEmpty())
    }
}
