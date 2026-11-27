package com.mrfeng.kivotoschat

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** UI gestures only, no real conversation, credentials, network or submission. */
class ModeSwitchExperienceTest {
    @get:Rule val compose=createComposeRule()
    @Test fun clickTogglesWhileLongPressOnlyOpensChoice(){
        var mode by mutableStateOf("dialogue");var switches=0;var choices=0
        compose.setContent{MaterialTheme{ModeSwitchButton(mode,switch={switches++;mode=otherChatMode(mode)},choose={choices++})}}
        compose.onNodeWithContentDescription(modeSwitchDescription("dialogue")).performClick()
        compose.runOnIdle{assertEquals("story",mode);assertEquals(1,switches)}
        compose.onNodeWithContentDescription(modeSwitchDescription("story")).performTouchInput{longClick()}
        compose.runOnIdle{assertEquals("story",mode);assertEquals(1,switches);assertEquals(1,choices)}
        compose.onNodeWithContentDescription(modeSwitchDescription("story")).performClick()
        compose.runOnIdle{assertEquals("dialogue",mode);assertEquals(2,switches)}
    }
    @Test fun dismissingChoiceLeavesCurrentMode(){
        var mode by mutableStateOf("story");var open by mutableStateOf(true)
        compose.setContent{MaterialTheme{if(open)ModePickerDialog(mode,select={mode=it;open=false},close={open=false})}}
        compose.onNodeWithText("剧情 · 当前").assertIsDisplayed()
        compose.onNodeWithText("关闭").performClick()
        compose.runOnIdle{assertFalse(open);assertEquals("story",mode)}
    }
}
