package com.mrfeng.kivotoschat

import org.junit.Assert.*
import org.junit.Test

class MemoryLogicTest {
    private fun entry(topic: String, text: String, pinned: Boolean = false, enabled: Boolean = true,
        keywords: List<String> = emptyList(), time: Long = 1) = MemoryEntry(
        id = topic, topic = topic, text = text, pinned = pinned, enabled = enabled, keywords = keywords,
        createdAt = time, updatedAt = time)

    @Test fun disabledPinnedMemoriesAreNeverSelected() {
        val memory = entry("称呼", "叫我老师", pinned = true, enabled = false)
        assertTrue(selectMemories(listOf(memory), "老师").isEmpty())
    }
    @Test fun unrelatedFactsAreNotInserted() {
        assertTrue(selectMemories(listOf(entry("宠物", "有一只猫")), "讲解微积分").isEmpty())
    }
    @Test fun chineseKeywordsRecallFactsAcrossDifferentWording() {
        val memory = entry("饮品偏好", "喜欢无糖乌龙茶", keywords = listOf("饮料", "口味"))
        assertEquals(listOf(memory), selectMemories(listOf(memory), "帮我选一杯饮料"))
    }
    @Test fun englishMatchingIsCaseInsensitive() {
        val memory = entry("Editor", "Uses Vim", keywords = listOf("VIM"))
        assertEquals(listOf(memory), selectMemories(listOf(memory), "configure vim"))
    }
    @Test fun pinnedFactsHavePriorityEvenWithoutMatchingQuery() {
        val normal = entry("饮品", "喝咖啡", keywords = listOf("咖啡"))
        val pinned = entry("称呼", "叫我老师", pinned = true)
        assertEquals(listOf(pinned, normal), selectMemories(listOf(normal, pinned), "咖啡"))
    }
    @Test fun budgetAndCountAreBothEnforcedWithoutTruncation() {
        val entries = (1..10).map { entry("主题$it", "说明".repeat(10), pinned = true) }
        val budget = entries.take(2).sumOf { memoryLine(it).length + 1 }
        val chosen = selectMemories(entries, "", maxChars = budget, maxCount = 2)
        assertEquals(2, chosen.size)
        assertTrue(chosen.sumOf { memoryLine(it).length + 1 } <= budget)
        assertTrue(selectMemories(entries, "", maxChars = 0).isEmpty())
        assertTrue(selectMemories(entries, "", maxCount = 0).isEmpty())
    }
    @Test fun replacementPreservesOneRecordAndRemovesOldFact() {
        val old = entry("饮品偏好", "喜欢咖啡")
        val updated = old.copy(text = "现在不喝咖啡")
        assertEquals(listOf(updated), upsertMemory(listOf(old), updated))
    }
    @Test fun duplicateTopicCannotSilentlyOverwriteExistingEntry() {
        val old = entry(" Drink Preference ", "coffee")
        try {
            upsertMemory(listOf(old), entry("drink preference", "tea").copy(id = "new"))
            fail("Expected conflict")
        } catch (_: IllegalArgumentException) { }
    }
    @Test fun updatingDoesNotTouchOtherMemories() {
        val a = entry("称呼", "老师")
        val b = entry("宠物", "猫")
        assertEquals(listOf(a.copy(pinned = true), b), upsertMemory(listOf(a, b), a.copy(pinned = true)))
    }
    @Test fun emptyAndOversizedFactsAreRejected() {
        listOf(entry("", "内容"), entry("主题", " "), entry("主题", "字".repeat(501))).forEach {
            try { validateMemory(it); fail("Expected invalid memory") }
            catch (_: IllegalArgumentException) { }
        }
    }
    @Test fun exactUserQuoteIsAccepted() {
        assertTrue(evidenceIsSupported(listOf(MemoryEvidence("u1", "喜欢无糖茶")), mapOf("u1" to "我喜欢无糖茶，别加糖。")))
    }
    @Test fun inventedQuotesAndUnknownSourcesAreRejected() {
        val sources = mapOf("u1" to "我喜欢茶")
        assertFalse(evidenceIsSupported(listOf(MemoryEvidence("u1", "我喜欢咖啡")), sources))
        assertFalse(evidenceIsSupported(listOf(MemoryEvidence("assistant1", "我喜欢茶")), sources))
    }
    @Test fun evidenceCannotBeEmptyOrTriviallyShort() {
        assertFalse(evidenceIsSupported(emptyList(), mapOf("u1" to "我喜欢茶")))
        assertFalse(evidenceIsSupported(listOf(MemoryEvidence("u1", "我")), mapOf("u1" to "我喜欢茶")))
    }
    @Test fun everyCitedSourceMustBeSupported() {
        assertFalse(evidenceIsSupported(listOf(MemoryEvidence("u1", "喜欢茶"), MemoryEvidence("u2", "喜欢咖啡")), mapOf("u1" to "喜欢茶")))
    }
}
