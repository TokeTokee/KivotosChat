package com.mrfeng.kivotoschat

import android.content.Context
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.view.descendants
import android.view.ViewGroup
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.json.*
import org.junit.*
import org.junit.Assert.*
import java.io.File

class ConsoleModeTest {
    @get:Rule val compose=createAndroidComposeRule<ComponentActivity>()

    @Test fun earlyButtonAndPatchedPanelSurviveSettingsAndThreeCloses(){
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val prefs=c.getSharedPreferences("chat-extensions-v1",Context.MODE_PRIVATE)
        val previous=prefs.getString("library",null)
        val ext=JSONObject().put("id","test").put("name","Console test").put("runtime","""
            export function activate(ctx){
              globalThis.register=fn=>ctx.onEvent(fn);
              globalThis.announce=()=>ctx.post('consoleButtons',['工具台']);
              globalThis.ack=(name,handled)=>ctx.post('buttonAck',{name,handled});
              globalThis.panel=()=>ctx.post('panel',{open:true,title:'Test'});
              globalThis.report=v=>ctx.post('draft',v);
            }
        """)
        val script=JSONObject().put("id","test-console").put("name","工具台").put("consoleMode",true).put("enabled",true)
            .put("content","""
                const instance=String(Math.random());
                announce();
                let installed=false;
                register(name=>{
                    if(name==='kivotos:panel-closed'){setTimeout(panel,180);return}
                    if(name!=='button:test-console:工具台')return;
                    ack(name,installed);
                    if(installed){panel();report(instance+'|'+innerHeight)}
                    else setTimeout(()=>{installed=true},150);
                });
            """)
        val room=Conversation(name="Test",persona="")
        val results=java.util.concurrent.CopyOnWriteArrayList<String>()
        var settings by mutableStateOf(false)
        try{
            prefs.edit().putString("library",JSONObject().put("extension",ext).put("scripts",JSONArray().put(script)).toString()).commit()
            compose.setContent{MaterialTheme{Column{
                ChatExtensionPanels(room,"Tester",ApiConfig(),{results.add(it)},{},{""},{})
                ScriptConsoleButton(room.id+":"+room.mode)
                if(settings)androidx.compose.ui.window.Dialog(onDismissRequest={settings=false}){
                    RequestPluginPage{settings=false}
                }
            }}}
            compose.waitUntil(10000){compose.onAllNodesWithText("工具台").fetchSemanticsNodes().isNotEmpty()}
            repeat(3){i->
                compose.onNodeWithText("工具台").performClick()
                compose.waitUntil(12000){results.size>i}
                assertTrue(results[i].substringAfter('|').toInt()>100)
                compose.runOnIdle{compose.activity.onBackPressedDispatcher.onBackPressed()}
                android.os.SystemClock.sleep(320)
                compose.waitUntil(6000){compose.runOnIdle{
                    (compose.activity.window.decorView as ViewGroup).descendants.filterIsInstance<WebView>().any{it.height in 1..8}
                }}
                assertEquals(i+1,results.size)
                if(i==0){
                    compose.runOnIdle{settings=true}
                    compose.onNodeWithText("导入扩展或酒馆脚本").assertExists()
                    compose.onNodeWithText("选择卸载…").performScrollTo().performClick()
                    compose.onNodeWithText("取消").performClick()
                    compose.runOnIdle{settings=false}
                }
            }
            assertEquals(1,results.map{it.substringBefore('|')}.distinct().size)
        }finally{prefs.edit().putString("library",previous).commit()}
    }

    @Test fun settingsKeepDestructiveActionsBehindConfirmationInBothThemes(){
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val prefs=c.getSharedPreferences("chat-extensions-v1",Context.MODE_PRIVATE)
        val plugs=c.getSharedPreferences("request-plugins-v1",Context.MODE_PRIVATE)
        val old=prefs.getString("library",null)
        val prior=prefs.getString("registry-backup",null)
        val oldRequests=plugs.getString("items",null)
        val ex=JSONObject().put("schema","kivotos.chat-extension.v1").put("id","ui").put("name","主题测试").put("version","1").put("runtime","export function activate(){}")
        val lib=installPanel(JSONObject().put("extension",ex),JSONObject().put("name","样本").put("id","one").put("content","void 0"))
        try{
            prefs.edit().putString("library",lib.toString()).putString("registry-backup",JSONObject().put("extension","ui").put("scripts",JSONArray()).put("registry",JSONObject()).toString()).commit()
            val manifest=JSONObject("""{"schema":"kivotos.plugin.v1","name":"请求样本","id":"local.fixture","version":"1","effects":{"traceFinish":true}}""")
            plugs.edit().putString("items",JSONArray().put(JSONObject().put("manifest",manifest).put("enabled",false)).toString()).commit()
            var dark by mutableStateOf(false)
            compose.setContent{MaterialTheme(colorScheme=if(dark)androidx.compose.material3.darkColorScheme() else androidx.compose.material3.lightColorScheme()){RequestPluginPage{}}}
            for(theme in listOf(false,true)){
                compose.runOnIdle{dark=theme}
                compose.onNodeWithText("酒馆助手与脚本").performScrollTo().performClick()
                for(name in listOf("选择卸载…","移除","恢复上次脚本树")){
                    compose.onNodeWithText(name).performScrollTo().performClick()
                    if(name=="选择卸载…")compose.onNodeWithText("确认卸载",substring=true).assertExists() else compose.onNodeWithText("确认").assertIsDisplayed()
                    compose.onNodeWithText("取消").performClick()
                }
                compose.onNodeWithText("请求插件").performScrollTo().performClick()
                compose.onNodeWithText("卸载").performScrollTo().performClick()
                compose.onNodeWithText("取消").performClick()
                compose.onNodeWithText("卸载").assertExists()
            }
        }finally{
            prefs.edit().putString("library",old).putString("registry-backup",prior).commit()
            plugs.edit().putString("items",oldRequests).commit()
        }
    }

    @Test fun selectiveRemovalPreservesTheOtherScriptAndSupportsDetachedCleanup(){
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val prefs=c.getSharedPreferences("chat-extensions-v1",Context.MODE_PRIVATE)
        val old=prefs.getString("library",null)
        val ext=JSONObject().put("schema","kivotos.chat-extension.v1").put("id","ui").put("name","兼容层").put("version","1").put("runtime","export function activate(){}")
        var lib=JSONObject().put("extension",ext)
        for(id in listOf("one","two"))lib=installPanel(lib,JSONObject().put("name",id).put("id",id).put("content","void 0"))
        fun saved()=JSONObject(prefs.getString("library","{}")!!)
        fun open(){compose.onNodeWithText("选择卸载…").performScrollTo().performClick()}
        fun check(i:Int){compose.onAllNodes(isToggleable() and hasAnyAncestor(isDialog()))[i].performClick()}
        fun confirm(){compose.onNodeWithText("确认卸载",substring=true).performClick();compose.waitForIdle()}
        try{
            prefs.edit().putString("library",lib.toString()).commit()
            compose.setContent{MaterialTheme{RequestPluginPage{}}}
            compose.onNodeWithText("酒馆助手与脚本").performScrollTo().performClick()
            open();check(0);check(3);confirm()
            compose.waitUntil(5000){saved().getJSONArray("scripts").length()==1}
            assertTrue(saved().has("extension"));assertEquals("two",saved().getJSONArray("scripts").getJSONObject(0).getString("name"))
            open();check(1);confirm()
            compose.waitUntil(5000){saved().optJSONObject("extension")==null}
            assertEquals(1,saved().getJSONArray("scripts").length())
            open();compose.onNodeWithText("全选脚本").performClick();confirm()
            compose.waitUntil(5000){saved().getJSONArray("scripts").length()==0}
        }finally{prefs.edit().putString("library",old).commit()}
    }

    @Test fun originalScriptKeepsItsBrowserAndSendsOnlyProviderFields(){
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val sample=File(c.cacheDir,"upstream-console.json")
        val manifest=File(c.cacheDir,"tavern-helper-test.json")
        Assume.assumeTrue(sample.exists()&&manifest.exists())
        val ext=JSONObject(manifest.readText())
        val lib=installPanel(JSONObject().put("extension",ext),JSONObject(sample.readText()))
        val script=lib.getJSONArray("scripts").getJSONObject(0).put("enabled",true).put("consoleMode",true)
        val prefs=c.getSharedPreferences("chat-extensions-v1",Context.MODE_PRIVATE)
        val saved=prefs.getString("library",null)
        val permission="grant:"+grantSignature(ext,script)+":request"
        val old=prefs.getBoolean(permission,false)
        val room=Conversation(name="Console",persona="")
        val label=script.getJSONObject("button").getJSONArray("buttons").getJSONObject(0).getString("name")
        val id=room.id+":"+room.mode
        fun web()=(compose.activity.window.decorView as ViewGroup).descendants.filterIsInstance<WebView>().first()
        try{
            prefs.edit().putString("library",lib.toString()).putBoolean(permission,true).commit()
            ChatRuntime.get(c)
            val reply="""{"choices":[{"message":{"role":"assistant","content":"已收到"},"finish_reason":"stop"}]}"""
            ExtensionModelFixture(File(c.cacheDir,"tavern-model-test.p12"),listOf("application/json" to reply)).use{fixture->
                compose.setContent{MaterialTheme{Column{
                    ChatExtensionPanels(room,"Tester",fixture.config,{},{},{""},{},onRecords={JSONObject().put("rows",JSONArray())})
                    ScriptConsoleButton(id)
                }}}
                compose.waitUntil(25000){compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()}
                val original=compose.runOnIdle{web()}
                repeat(3){
                    compose.onNodeWithText(label).performClick()
                    compose.waitUntil(10000){compose.runOnIdle{original.height>300}}
                    compose.runOnIdle{compose.activity.onBackPressedDispatcher.onBackPressed()}
                    compose.waitUntil(10000){compose.runOnIdle{original.height in 1..8}}
                    compose.runOnIdle{assertSame(original,web());assertTrue(original.isAttachedToWindow)}
                }
                compose.waitUntil(35000){compose.runOnIdle{ChatRequestPeers.inRoom(id).isNotEmpty()}}
                val text=runBlocking{
                    val request=async(Dispatchers.IO){
                        generateReply(fixture.config.copy(chatPlugins=true,streaming=false),listOf(ApiMessage("system","Test persona"),ApiMessage("user","你好")),ReplyControl().apply{requestRoom=id}){}
                    }
                    // Drive the Compose test clock while the native/WebView request callbacks are pending.
                    compose.waitUntil(45000){request.isCompleted}
                    request.await()
                }
                assertTrue(text.isNotBlank())
                val body=fixture.sent.single()
                assertTrue("wire keys="+body.keys().asSequence().toList()+"; "+requestTrace.takeLast(6)+"; "+prefs.getString("last-script-diagnostic",""),body.optJSONArray("tools")?.toString()?.contains("submit_story_output")==true);assertFalse(body.has("type"));assertFalse(body.has("kivotos_native_turn"))
            }
        }finally{prefs.edit().putString("library",saved).putBoolean(permission,old).commit()}
    }
}
