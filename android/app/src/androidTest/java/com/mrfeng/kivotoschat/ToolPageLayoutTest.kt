package com.mrfeng.kivotoschat

import android.graphics.Bitmap
import androidx.compose.runtime.*
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import com.mrfeng.kivotoschat.ui.theme.KivotosChatTheme
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ToolPageLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun chatToolsRemainReadableInLightAndDarkThemes() {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val context = instrument.targetContext
        val room = Conversation(name = "测试员", persona = "")
        lateinit var vm: ChatViewModel
        instrument.runOnMainSync { vm = ChatRuntime.get(context) }
        var dark by mutableStateOf(false)
        var page by mutableIntStateOf(0)
        compose.setContent {
            KivotosChatTheme(darkTheme = dark) {
                key(page, dark) {
                    when (page) {
                        0 -> WifiAssistantDialog(vm, room = room.id) {}
                        1 -> WifiWorkspaceFolder(vm, room.id) {}
                        2 -> QqRouteEditor(vm, room, null) {}
                        3 -> OfficeCopyEditDialog(vm, room.id, {})
                        4 -> DeviceSyncPage(vm) {}
                    }
                }
            }
        }
        val titles = listOf("Wi-Fi 文件助手", "共享工作文件夹", "绑定 QQ 会话到测试员", "编辑现有 Office 副本", "功能档位")
        for (night in listOf(false, true)) {
            for ((index, title) in titles.withIndex()) {
                compose.runOnIdle { dark = night; page = index }
                compose.onNodeWithText(title).assertIsDisplayed()
                compose.waitForIdle()
                if (InstrumentationRegistry.getArguments().getString("screens") == "true") {
                    // Compose can be idle while Android is still fading between dialog windows.
                    android.os.SystemClock.sleep(600)
                    val bitmap = instrument.uiAutomation.takeScreenshot()
                    val dir = File(context.getExternalFilesDir(null), "tool-layout").apply { mkdirs() }
                    val file = File(dir, "$index-" + (if (night) "dark" else "light") + ".png")
                    try {
                        file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                    } finally { bitmap.recycle() }
                }
                if(index == 0) {
                    compose.onNodeWithText("打开共享工作文件夹").performScrollTo().performClick()
                    compose.onNodeWithText("共享工作文件夹").assertIsDisplayed()
                    compose.onNodeWithText("刷新").assertIsDisplayed()
                }
            }
        }
    }
}
