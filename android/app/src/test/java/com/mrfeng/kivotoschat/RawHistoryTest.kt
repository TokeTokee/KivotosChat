package com.mrfeng.kivotoschat

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28])
class RawHistoryTest {
    @get:Rule val compose=createComposeRule()
    @Test fun viewerCanSwitchFromResponseToActualRequest() {
        val c=RuntimeEnvironment.getApplication()
        RawReplies.clear(c,true)
        RawReplies.clear(c)
        RawReplies.record(c,"样本回复","model output")
        RawReplies.record(c,"样本请求","sent messages",sent=true)
        compose.setContent {RawReplyDialog{}}
        compose.waitUntil(10000){compose.onAllNodesWithText("样本回复",substring=true).fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("发送的请求").performClick()
        compose.waitUntil(10000){compose.onAllNodesWithText("样本请求",substring=true).fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("样本请求",substring=true).performClick()
        compose.onNodeWithText("sent messages",substring=true).assertExists()
        compose.onNodeWithText("样本回复",substring=true).assertDoesNotExist()
    }
    @Test fun requestAndResponseRetentionAndClearingAreIndependent() {
        val c=RuntimeEnvironment.getApplication()
        RawReplies.clear(c,true)
        RawReplies.clear(c)
        RawReplies.record(c,"HTTP 200","provider response")
        repeat(15){RawReplies.record(c,"POST #$it","private-key / $it","private-key",sent=true)}
        val requests=RawReplies.read(c,true)
        assertEquals(12,requests.size)
        assertTrue(requests.all{it.second.contains("[API KEY HIDDEN]")&&!it.second.contains("private-key")})
        RawReplies.clear(c,true)
        assertTrue(RawReplies.read(c,true).isEmpty())
        assertTrue(RawReplies.read(c).single().second.endsWith("provider response"))
    }
}
