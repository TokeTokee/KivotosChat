package com.mrfeng.kivotoschat

import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28], qualifiers="w411dp-h891dp-xhdpi")
class ChapterNotebookTest {
    @get:Rule val compose = createComposeRule()
    private val first = Conversation(id="a", name="甲", persona="", messages=listOf(
        ChatMessage(id="x", mine=true, text="第二句", time=20, mode="dialogue"),
        ChatMessage(id="old", mine=false, text="撤回内容", time=1, status="withdrawn")))
    private val second = Conversation(id="b", name="乙", persona="", messages=listOf(
        ChatMessage(id="x", mine=false, text="第一句", time=10, speaker="群成员")))
    @Test fun exportsOnlyAvailableSourcesInThisWorldInTimeOrder() {
        val branch = first.copy(id="c",worldline=Worldline(id="elsewhere"))
        val lines = chapterLines(listOf(first,second,branch),BASE_WORLDLINE,"老师")
        assertEquals(listOf("b/x","a/x"),lines.map { it.key })
        assertEquals(listOf("群成员","老师"),lines.map { it.author })
        val text = chapterText(ChapterEntry("c","标题","批注",listOf("a/x","b/x","a/old"),10),"本",lines)
        assertTrue(text.indexOf("第一句") < text.indexOf("第二句"))
        assertTrue(text.contains("1 条原文已不可用")); assertFalse(text.contains("撤回内容"))
    }
    @Test fun selectSaveReadAndOpenSource() {
        var located = ""
        compose.setContent { MaterialTheme { ChapterNotebook(listOf(first, second), BASE_WORLDLINE, "老师",
            onOriginal = { room, msg -> located = room.id+"/"+msg.id }, close = {}) } }
        compose.waitUntil(10000) { compose.onAllNodes(hasText("新建手记") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("新建手记").performClick()
        compose.onNodeWithText("章节标题").performTextInput("周末")
        compose.waitUntil(10000) { compose.onAllNodesWithText("老师 · 第二句").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("老师 · 第二句").performScrollTo().performClick()
        compose.onNodeWithText("保存").performClick()
        compose.waitUntil(10000) { compose.onAllNodesWithText("查看原话").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("查看原话").performScrollTo().performClick()
        compose.runOnIdle { assertEquals("a/x", located) }
    }
}
