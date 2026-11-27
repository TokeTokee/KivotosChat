package com.mrfeng.kivotoschat
import org.junit.Test
import org.junit.Assert.*
class TaskClarificationTest {
    @Test fun supplementPreservesExactOriginalAndMultipleRounds() {
        val original="在电脑上写一下你们的计划\n保留两人的不同口吻。"
        val first=supplementTaskRequest(original," 文件名是计划.txt ")
        val second=supplementTaskRequest(first,"内容写明上午和下午安排")
        assertTrue(second.startsWith(original));assertTrue(second.contains("文件名是计划.txt"));assertTrue(second.endsWith("内容写明上午和下午安排"))
        assertEquals(original,supplementTaskRequest(original,"补充").substringBefore("\n\n补充要求："))
    }
    @Test fun supplementRejectsEmptyOrOversizedInputWithoutTruncatingRequirements() {
        for(addition in listOf(" ","x".repeat(2001))) try {supplementTaskRequest("原话",addition);fail()} catch(_:IllegalArgumentException) {}
        try {supplementTaskRequest("原".repeat(15999),"补充");fail()} catch(_:IllegalArgumentException) {}
        assertEquals("原文\n\n补充要求：中文与\"原样文字\"",supplementTaskRequest("原文","中文与\"原样文字\""))
    }
}
