package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Isolated Compose state only: no ChatViewModel, credentials, network, or real task submission. */
class ToolExperienceTest {
    @get:Rule val compose=createComposeRule()
    @Test fun mentionJumpOverridesBottomFollowingAndStaysAtOriginalMessage(){
        var messages by mutableStateOf((0..20).map{ChatMessage(id="mention-$it",text="原消息$it",mine=false)})
        var focus by mutableStateOf<String?>(null)
        lateinit var state:LazyListState
        var reached=""
        compose.setContent{MaterialTheme{
            state=rememberLazyListState()
            ChatTimeline(messages,state,Modifier.fillMaxSize(),focusMessageId=focus,onFocusReached={reached=it;focus=null},empty={Text("空")}){Text(it.text,Modifier.height(160.dp))}
        }}
        compose.waitUntil(10000){!state.canScrollBackward}
        compose.runOnIdle{focus="mention-2"}
        compose.waitUntil(10000){reached=="mention-2"&&state.firstVisibleItemIndex==timelineIndex(2,messages.size)}
        compose.runOnIdle{messages=messages+ChatMessage(id="new-at-end",text="另一个新消息",mine=false)}
        compose.waitForIdle()
        compose.runOnIdle{assertEquals(timelineIndex(2,messages.size),state.firstVisibleItemIndex)}
    }
    @Test fun newMessagesFollowOnlyWhenAlreadyAtBottom() {
        var messages by mutableStateOf((0..15).map {ChatMessage(id="test-$it",text="消息$it",mine=false)})
        lateinit var state:LazyListState
        compose.setContent {MaterialTheme {
            state=rememberLazyListState()
            ChatTimeline(messages,state,Modifier.fillMaxSize(),empty={Text("空")}) {message->
                Text(message.text,Modifier.fillMaxWidth().height(if(message.text.length>40)1200.dp else 160.dp))
            }
        }}
        compose.waitUntil(10000){!state.canScrollBackward && state.layoutInfo.totalItemsCount==17}
        compose.runOnIdle {messages=messages+ChatMessage(id="new-1",text="第一条新消息",mine=false)}
        compose.waitUntil(10000){!state.canScrollBackward && state.layoutInfo.totalItemsCount==18}
        compose.onNodeWithContentDescription("回到最新消息").assertDoesNotExist()
        compose.onNodeWithContentDescription("聊天消息").performTouchInput {swipeDown()}
        compose.waitForIdle()
        compose.onNodeWithContentDescription("回到最新消息").assertIsDisplayed()
        var oldIndex=0
        compose.runOnIdle {oldIndex=state.firstVisibleItemIndex;messages=messages+ChatMessage(id="new-2",text="第二条新消息",mine=false)}
        compose.waitForIdle()
        compose.runOnIdle {assertEquals(oldIndex+1,state.firstVisibleItemIndex);assertTrue(state.canScrollBackward)}
        compose.onNodeWithContentDescription("回到最新消息").performClick()
        compose.waitUntil(10000){!state.canScrollBackward}
        compose.onNodeWithContentDescription("回到最新消息").assertDoesNotExist()
        // A growing final reply also follows the bottom anchor, rather than its bubble's start.
        compose.runOnIdle {messages=messages.dropLast(1)+messages.last().copy(text="增长后的流式回复".repeat(100))}
        compose.waitForIdle()
        compose.runOnIdle {assertFalse(state.canScrollBackward)}
    }
    @Test fun hubSearchAndSectionsNavigateWithoutASubmission() {
        var destination=""
        compose.setContent {MaterialTheme {AssistantHubDialog("测试角色",0,0,emptySet(),{}, {}, {destination=it})}}
        compose.onNodeWithText("按目标选工具").performClick()
        compose.runOnIdle {assertEquals("routing",destination)}
        compose.onNode(hasSetTextAction()).performTextInput("复连")
        compose.onNodeWithText("电脑连接与复连").performClick()
        compose.runOnIdle {assertEquals("connection",destination)}
        compose.onNodeWithText("制作与素材").assertDoesNotExist()
    }
}
