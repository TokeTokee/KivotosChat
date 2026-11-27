package com.mrfeng.kivotoschat

import android.content.Context
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/** Optional native hook acceptance, with the request hook fixture supplied by the tester. */
class ScriptWireAcceptanceTest {
    @Test fun capturesActualScriptRequests() {
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val sample=File(c.cacheDir,"acceptance-hook.json")
        assumeTrue(sample.isFile)
        val script=JSONObject(sample.readText())
        val ext=JSONObject(File(c.cacheDir,"tavern-helper-test.json").readText())
        val prefs=c.getSharedPreferences("chat-extensions-v1",Context.MODE_PRIVATE)
        val digest=MessageDigest.getInstance("SHA-256")
        for(part in listOf(ext.getString("runtime"),script.getString("id"),script.getString("content"))){digest.update(part.toByteArray());digest.update(0)}
        val key="grant:"+android.util.Base64.encodeToString(digest.digest(),android.util.Base64.NO_WRAP)+":request"
        val previous=prefs.getString("library",null)
        val grant=prefs.getBoolean(key,false)
        val result=JSONObject()
        val oldWait=prefs.getInt("hook-wait-ms",4500)
        val checkTimeout=script.optString("content").contains("验收超时")
        if(checkTimeout){ ChatRuntime.get(c);prefs.edit().putInt("hook-wait-ms",6000).commit() }
        try{
            for(phase in listOf("baseline","enabled","truncate","tool","timeout","off").filter{it!="timeout"||checkTimeout}){
                val on=phase !in listOf("baseline","off")
                prefs.edit().putString("library",JSONObject().put("extension",ext).put("scripts",JSONArray().put(script.put("enabled",on))).toString()).putBoolean(key,true).commit()
                val room=Conversation(name="Tester",persona="Test persona")
                val replies=when(phase){
                    "truncate"->listOf("length" to "先到","stop" to "了")
                    "tool"->listOf("tool_calls" to "")
                    else->listOf("stop" to "桩回复：已收到。")
                }.map{(reason,text)->
                    val message=JSONObject().put("role","assistant").put("content",text)
                    if(reason=="tool_calls")message.put("tool_calls",JSONArray().put(JSONObject().put("id","call_1").put("type","function").put("function",JSONObject().put("name","submit_story_output").put("arguments",JSONObject().put("response","工具正文").toString()))))
                    "application/json" to JSONObject().put("id","stub").put("model","stub-model").put("choices",JSONArray().put(JSONObject().put("index",0).put("finish_reason",reason).put("message",message))).toString()
                }
                ExtensionModelFixture(File(c.cacheDir,"tavern-model-test.p12"),replies).use{fixture->
                    try{ActivityScenario.launch(ComponentActivity::class.java).use{screen->
                        screen.onActivity{activity->activity.setContent{ChatExtensionPanels(room,"用户",fixture.config,{},{},{""},{},onRecords={q->
                            if(q.optString("kind")=="book.read")scriptWorldBook(room.worldBook) else JSONObject().put("rows",JSONArray())
                        })}}
                        val id=room.id+":"+room.mode
                        if(on){
                            val until=SystemClock.elapsedRealtime()+25000
                            while(ChatRequestPeers.inRoom(id).isEmpty()&&SystemClock.elapsedRealtime()<until)SystemClock.sleep(100)
                            check(ChatRequestPeers.inRoom(id).isNotEmpty()){"脚本未注册请求钩子"}
                        }
                        val reply=runBlocking{generateReply(fixture.config.copy(chatPlugins=true,model="stub-model"),listOf(ApiMessage("system","Test persona"),ApiMessage("user",if(phase=="timeout")"验收超时" else "验收一条")),ReplyControl().apply{requestRoom=id}){}}
                        // Use the production serializer in a unique test directory, without touching the user's conversations.
                        val directory=File(c.cacheDir,"wire-rooms-"+room.id).also{check(it.mkdir())}
                        try {
                            val isolated=object:android.content.ContextWrapper(c){override fun getFilesDir():File=directory}
                            val saved=runBlocking {
                                val store=ChatStore(isolated)
                                store.save(listOf(room.copy(messages=listOf(ChatMessage(text=reply,mine=false,mode=room.mode)))))
                                ChatStore(isolated).load().single().messages.single().text
                            }
                            assertEquals(reply,saved)
                            result.put(phase,saved)
                        } finally { directory.deleteRecursively() }
                    }}catch(e:Exception){result.put(phase,JSONObject().put("error",e.toString()))}
                    File(c.cacheDir,"wire-"+phase+".jsonl").writeText(fixture.wireBodies.joinToString("\n"){String(it,Charsets.UTF_8)})
                    File(c.cacheDir,"wire-results.json").writeText(result.toString(2))
                }
            }
            assertEquals("先到了",result.optString("truncate"))
            assertEquals("工具正文",result.optString("tool"))
            if(checkTimeout){
                assertEquals("桩回复：已收到。",result.getString("timeout"))
                val exported=requestDiagnosticExport()
                File(c.cacheDir,"wire-diagnostics.json").writeText(exported.toString(2))
                val turns=exported.getJSONArray("turns")
                check((0 until turns.length()).map(turns::getJSONObject).any{it.optString("dropReason")=="timeout"&&it.getJSONObject("timings").getLong("waitMs")>=6400&&it.isNull("error")})
            }
        }finally{prefs.edit().putString("library",previous).putBoolean(key,grant).putInt("hook-wait-ms",oldWait).commit()}
    }

    @Test fun verifiesPanelResizeAndBack() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val sample = File(context.cacheDir, "panel-ui.json")
        assumeTrue(sample.isFile)
        val script = JSONObject(sample.readText()).put("enabled", true)
        val extension = JSONObject(File(context.cacheDir, "tavern-helper-test.json").readText())
        val prefs = context.getSharedPreferences("chat-extensions-v1", Context.MODE_PRIVATE)
        val previous = prefs.getString("library", null)
        val room = Conversation(name="UI fixture",persona="")
        val reports = java.util.concurrent.CopyOnWriteArrayList<JSONObject>()
        val output = JSONArray()
        fun waitFor(stage: String, turn: Int): JSONObject {
            val end = SystemClock.elapsedRealtime() + 25000
            while (SystemClock.elapsedRealtime() < end) {
                reports.firstOrNull { it.optString("stage")==stage && it.optInt("turn")==turn }?.let { return it }
                SystemClock.sleep(60)
            }
            error("Missing panel observation $stage/$turn")
        }
        try {
            prefs.edit().putString("library",JSONObject().put("extension",extension).put("scripts",JSONArray().put(script)).toString()).commit()
            ActivityScenario.launch(ComponentActivity::class.java).use { screen ->
                screen.onActivity { activity -> activity.setContent {
                    ChatExtensionPanels(room,"Tester",ApiConfig(),{ value -> runCatching {
                        val entry=JSONObject(value)
                        reports.add(entry)
                        File(context.cacheDir,"panel-trace.jsonl").appendText(entry.toString()+"\n")
                    } },{},{""},{},
                        onRecords={ JSONObject().put("rows",JSONArray()) })
                } }
                val initial=waitFor("inline",0)
                for (turn in 1..3) {
                    val opened = waitFor("open",turn)
                    screen.onActivity { activity -> activity.onBackPressedDispatcher.onBackPressed() }
                    val closed = waitFor("closed",turn)
                    output.put(JSONObject().put("open",opened).put("closed",closed))
                    assertEquals(initial.getString("instance"),closed.getString("instance"))
                    check(opened.getInt("height")>closed.getInt("height"))
                    assertEquals(false,closed.getBoolean("visible"))
                }
                val monitor=waitFor("resources",3)
                File(context.cacheDir,"wire-panel.json").writeText(JSONObject().put("inline",initial).put("cycles",output).put("monitor",monitor).toString(2))
                // The WebView origin panel.invalid is supplied by loadDataWithBaseURL.
                val hosts=monitor.getJSONArray("outboundHosts")
                for(i in 0 until hosts.length()) {
                    val host=hosts.getString(i).lowercase()
                    check(host=="panel.invalid") { "Unexpected external resource origin: "+host }
                }
            }
        } finally { prefs.edit().putString("library",previous).commit() }
    }
}
