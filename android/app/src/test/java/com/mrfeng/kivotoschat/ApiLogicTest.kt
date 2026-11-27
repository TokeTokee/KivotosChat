package com.mrfeng.kivotoschat

import org.junit.Assert.*
import org.junit.Test

class ApiLogicTest {
    @Test fun endpointsPreserveCustomRoutes() {
        assertEquals("https://example.com/v1/chat/completions", completionEndpoint(" https://example.com/v1/ "))
        assertEquals("https://example.com/custom/chat/completions", completionEndpoint("https://example.com/custom/chat/completions/"))
        assertEquals("https://example.com/v1/chat/completions", completionEndpoint("https://example.com"))
        assertEquals("https://example.com/chat/completions", completionEndpoint("https://example.com/chat/completions"))
        assertEquals("https://example.com/custom/chat/completions", completionEndpoint("https://example.com/custom/models/"))
    }
    @Test fun unsafeOrAmbiguousAddressesAreRejected() {
        listOf("http://example.com/v1", "https://key@example.com", "https://example.com?v=1", "https://example.com/#fragment", "example.com").forEach {
            try { completionEndpoint(it); fail("Accepted invalid address: $it") }
            catch (_: IllegalArgumentException) { }
        }
    }
    @Test fun historyStartsWithUserAndKeepsNewestMessage() {
        val history = listOf(ApiMessage("user", "old"), ApiMessage("assistant", "reply"), ApiMessage("user", "new"))
        assertEquals(listOf(ApiMessage("user", "new")), recentContext(history, 8))
        assertEquals(history, recentContext(history, 11))
    }
    @Test fun historyNeverSilentlyTruncatesLatestMessage() {
        try { recentContext(listOf(ApiMessage("user", "12345")), 4); fail("Expected rejection") }
        catch (_: IllegalArgumentException) { }
    }
    @Test fun historyIsLimitedToFortyMessages() {
        val history = List(50) { ApiMessage(if (it % 2 == 0) "user" else "assistant", "$it") }
        assertEquals(history.takeLast(40), recentContext(history))
    }
}
