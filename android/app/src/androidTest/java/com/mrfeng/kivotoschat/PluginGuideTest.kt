package com.mrfeng.kivotoschat

import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test

class PluginGuideTest {
    private val device=InstrumentationRegistry.getInstrumentation().uiAutomation

    private fun awaitText(text:String):AccessibilityNodeInfo {
        val deadline=SystemClock.uptimeMillis()+10000
        while(SystemClock.uptimeMillis()<deadline){
            fun find(node:AccessibilityNodeInfo):AccessibilityNodeInfo?{
                if(node.isVisibleToUser && listOf(node.text,node.contentDescription).any{it?.let{label-> if(text=="返回")label.toString()==text else label.contains(text)}==true})return node
                for(i in 0 until node.childCount)node.getChild(i)?.let{find(it)}?.let{return it}
                return null
            }
            device.rootInActiveWindow?.let{find(it)}?.let{return it}
            SystemClock.sleep(100)
        }
        error("未找到 $text")
    }

    private fun clickText(text:String){
        var node:AccessibilityNodeInfo?=awaitText(text)
        while(node!=null){
            if(node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK))return
            node=node.parent
        }
        error("$text 无点击入口")
    }

    @Test fun openAndReturnToPluginAssistant(){
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario->
            scenario.onActivity { it.setContent { RequestPluginPage {} } }
            clickText("插件接入说明")
            awaitText("example.chat-budget")
            clickText("返回")
            awaitText("导入插件")
        }
    }
}
