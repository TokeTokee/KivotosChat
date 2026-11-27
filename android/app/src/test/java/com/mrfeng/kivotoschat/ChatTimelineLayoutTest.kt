package com.mrfeng.kivotoschat

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28],qualifiers="w411dp-h891dp-xhdpi")
class ChatTimelineLayoutTest {
    @get:Rule val compose=createComposeRule()
    @Test fun composerAnimationMovesLatestMessageEveryFrameWithoutDeferredScroll() {
        var expanded by mutableStateOf(false)
        lateinit var state:LazyListState
        val rows=(0..30).map{ChatMessage(id="m$it",text="消息$it",mine=false)}
        compose.setContent { MaterialTheme {
            val panel by animateDpAsState(if(expanded)240.dp else 0.dp,tween(300))
            state=rememberLazyListState()
            Column(Modifier.fillMaxSize()) {
                ChatTimeline(rows,state,Modifier.weight(1f),empty={}){Text(it.text,Modifier.height(70.dp))}
                Spacer(Modifier.fillMaxWidth().height(panel))
            }
        } }
        compose.waitForIdle()
        val before=compose.onNodeWithText("消息30").fetchSemanticsNode().boundsInRoot.bottom
        compose.mainClock.autoAdvance=false
        compose.runOnIdle{expanded=true}
        compose.mainClock.advanceTimeByFrame();compose.waitForIdle()
        compose.mainClock.advanceTimeByFrame();compose.waitForIdle()
        compose.mainClock.advanceTimeBy(120);compose.waitForIdle()
        val middle=compose.onNodeWithText("消息30").fetchSemanticsNode().boundsInRoot.bottom
        compose.mainClock.advanceTimeBy(240);compose.waitForIdle()
        val after=compose.onNodeWithText("消息30").fetchSemanticsNode().boundsInRoot.bottom
        assertTrue("Latest message must move during the animation: $before -> $middle -> $after, index=${state.firstVisibleItemIndex}, viewport=${state.layoutInfo.viewportEndOffset}",middle<before-10)
        assertTrue(after<middle)
        compose.runOnIdle{assertFalse(state.canScrollBackward);assertEquals(0,state.firstVisibleItemIndex)}
        compose.mainClock.autoAdvance=true
    }
    @Test fun readingMarkerDisappearsWhenHistoryAnchorEntersViewport() {
        val readingKey = "anchor-visible-test"
        val rows = (0..30).map { ChatMessage(id = "m$it", text = "消息$it", mine = false) }
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        ChatReadingStore(context).save(readingKey, ChatReading("m1", 0, "m2"))
        val label = "↑ 28 条新消息 · 上次读到这里"
        compose.setContent { MaterialTheme {
            ChatTimeline(rows, rememberLazyListState(), Modifier.fillMaxSize(), readingKey = readingKey, empty = {}) {
                Text(it.text, Modifier.height(100.dp))
            }
        } }
        compose.onNodeWithText(label).assertIsDisplayed()
        compose.onNodeWithContentDescription("聊天消息").performScrollToKey("m1")
        compose.onNodeWithText("消息1").assertIsDisplayed()
        compose.onNodeWithText(label).assertDoesNotExist()
    }

    @Test fun readingHistoryDoesNotJumpWhenNewMessageArrives() {
        var rows by mutableStateOf((0..30).map{ChatMessage(id="m$it",text="消息$it",mine=false)})
        lateinit var state:LazyListState
        compose.setContent { MaterialTheme {state=rememberLazyListState();ChatTimeline(rows,state,Modifier.fillMaxSize(),empty={}){Text(it.text,Modifier.height(120.dp))}} }
        compose.onNodeWithContentDescription("聊天消息").performTouchInput{swipeDown()}
        compose.waitForIdle()
        var anchor:Any?=null
        compose.runOnIdle{assertTrue(state.canScrollBackward);anchor=state.layoutInfo.visibleItemsInfo.first().key;rows=rows+ChatMessage(id="new",text="新消息",mine=false)}
        compose.waitForIdle()
        compose.runOnIdle{assertEquals(anchor,state.layoutInfo.visibleItemsInfo.first().key)}
        compose.onNodeWithContentDescription("回到最新消息").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("新消息").assertIsDisplayed()
        compose.runOnIdle{assertFalse(state.canScrollBackward)}
    }
}
