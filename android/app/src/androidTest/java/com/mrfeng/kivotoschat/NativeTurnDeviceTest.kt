package com.mrfeng.kivotoschat

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import android.os.SystemClock
import kotlinx.coroutines.runBlocking
import org.json.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList

class NativeTurnDeviceTest {
    private val c get()=InstrumentationRegistry.getInstrumentation().targetContext
    private fun waitFor(label:String,condition:()->Boolean){
        val end=SystemClock.elapsedRealtime()+45000
        while(!condition()&&SystemClock.elapsedRealtime()<end)SystemClock.sleep(50)
        assertTrue(label+" · "+c.getSharedPreferences("chat-extensions-v1",0).getString("last-script-diagnostic","无脚本异常"),condition())
    }
    @Test fun installedHookRewritesWireAndPanelSurvivesBack(){
        val extension=JSONObject(File(c.cacheDir,"tavern-helper-test.json").readText())
        val source=File(c.cacheDir,"native-turn-fixture.mjs").readText()+"\n"+"""
          const counter=crypto.randomUUID();
          eventOn(tavern_events.GENERATION_ENDED,r=>triggerSlash('/setinput '+JSON.stringify([counter,r])));
          setPanel(true,'真机验收');
          await triggerSlash('/setinput '+counter);
        """.trimIndent()
        val script=JSONObject().put("id","accept").put("name","验收").put("content",source).put("enabled",true)
        val digest=MessageDigest.getInstance("SHA-256");for(part in listOf(extension.getString("runtime"),"accept",source)){digest.update(part.toByteArray());digest.update(0)}
        val sig=android.util.Base64.encodeToString(digest.digest(),android.util.Base64.NO_WRAP)
        val prefs=c.getSharedPreferences("chat-extensions-v1",0)
        val key="grant:"+sig+":request";val previous=prefs.getString("library",null)
        val outputs=CopyOnWriteArrayList<String>();val previews=CopyOnWriteArrayList<String>()
        val room=Conversation(name="验收",persona="")
        fun stream(text:String,reason:String)=listOf(JSONObject().put("id","wire").put("model","rerouted").put("system_fingerprint","fixture")
            .put("usage",JSONObject().put("completion_tokens",3).put("prompt_tokens_details",JSONObject().put("cached_tokens",1)))
            .put("choices",JSONArray().put(JSONObject().put("index",0).put("delta",JSONObject().put("content",text)).put("finish_reason",reason))).toString(),"[DONE]").joinToString(""){"data: "+it+"\n\n"}
        try{
            prefs.edit().putString("library",JSONObject().put("extension",extension).put("scripts",JSONArray().put(script)).toString()).putBoolean(key,true).commit()
            ExtensionModelFixture(File(c.cacheDir,"tavern-model-test.p12"),listOf("text/event-stream" to stream("先到","length"),"text/event-stream" to stream("到了","stop"))).use{model->
                ActivityScenario.launch(ComponentActivity::class.java).use{screen->
                    screen.onActivity{activity->activity.setContent{ChatExtensionPanels(room,"用户",model.config,{outputs.add(it)},{},{""},{},onRecords={q->when(q.optString("kind")){
                        "book.read"->scriptWorldBook(room.worldBook)
                        "characters.list"->JSONObject().put("rows",JSONArray())
                        else->JSONObject().put("rows",chatScriptRows(room,"用户"))
                    }})}}
                    waitFor("插件打开浮层并返回内存标识"){outputs.any{it.length==36}&&ChatRequestPeers.inRoom(room.id+":"+room.mode).any{it.observe}}
                    val initial=outputs.last{it.length==36}
                    screen.onActivity{activity->
                        fun contains(v:android.view.View):Boolean=v is android.widget.Button&&v.text.toString().contains("真机验收")&&v.isShown||
                            v is android.view.ViewGroup&&(0 until v.childCount).any{contains(v.getChildAt(it))}
                        assertTrue("全屏关闭按钮",contains(activity.window.decorView));activity.onBackPressedDispatcher.onBackPressed()
                    }
                    val reply=runBlocking{generateReply(model.config.copy(chatPlugins=true),listOf(ApiMessage("user","test")),ReplyControl().apply{requestRoom=room.id+":"+room.mode}){previews.add(it)}}
                    assertEquals("先到了",reply);assertTrue(previews.contains("先到"));assertEquals(2,model.sent.size)
                    assertEquals(listOf("visible","visible"),model.requestIds)
                    assertEquals(2,model.sent.first().getJSONArray("messages").length())
                    assertEquals("test",model.sent.first().getJSONArray("messages").getJSONObject(1).getString("content"))
                    assertEquals(64,model.sent.first().getInt("max_tokens"));assertFalse(model.sent.last().has("max_tokens"))
                    assertEquals("S",model.sent.first().getJSONArray("messages").getJSONObject(0).getString("content"));assertEquals(0.3,model.sent.first().getDouble("temperature"),0.001)
                    assertTrue(model.sent.last().getJSONArray("messages").toString().contains("先到"))
                    waitFor("关闭浮层后仍通过原端口收到遥测"){outputs.any{it.startsWith("[")}}
                    val result=JSONArray(outputs.last{it.startsWith("[")});assertEquals(initial,result.getString(0))
                    val res=result.getJSONObject(1);assertEquals("rerouted",res.getString("responseModel"));assertEquals("instrumented",res.getString("requestModel"))
                    assertEquals(1,res.getInt("attempt"));assertEquals("fixture",res.getString("systemFingerprint"));assertEquals("wire",res.getString("responseId"))
                    assertTrue(res.getJSONObject("timings").getLong("ttftMs")>0);assertFalse(res.has("headers"))
                }
            }
            prefs.edit().remove("library").remove(key).commit()
            assertTrue(ChatRequestPeers.inRoom(room.id+":"+room.mode).isEmpty())
            val normal="text/event-stream" to stream("正常回复","stop")
            ExtensionModelFixture(File(c.cacheDir,"tavern-model-test.p12"),listOf(normal,normal)).use{model->
                val history=listOf(ApiMessage("user","test"))
                runBlocking {
                    assertEquals("正常回复",generateReply(model.config.copy(chatPlugins=true),history,ReplyControl()){})
                    assertEquals("正常回复",generateReply(model.config.copy(chatPlugins=true),history,ReplyControl().apply{requestRoom=room.id+":"+room.mode}){})
                }
                assertEquals(2,model.wireBodies.size)
                assertArrayEquals("卸载扩展后普通会话应与无扩展原生传输发送完全相同的字节",model.wireBodies[0],model.wireBodies[1])
                assertTrue(model.requestIds.isEmpty())
            }
        }finally{prefs.edit().remove(key).putString("library",previous).commit()}
    }
    @Test fun failureIsolationToolPriorityProjectionAndCancellation(){
        val room="device-boundary:dialogue"
        val cert=File(c.cacheDir,"tavern-model-test.p12")
        val fx=JSONObject("""{"type":"function","function":{"name":"phone_lookup","parameters":{"type":"object"}}}""")
        val output=CopyOnWriteArrayList<String>();val observed=CopyOnWriteArrayList<JSONObject>()
        var mode="after"
        val peer=RequestPeer(room,"test",0,listOf(RequestSlot(0,"before"),RequestSlot(1,"before"),RequestSlot(2,"before"),RequestSlot(3,"after")),true,{true},{false},{slot,v->
            when(slot.index){
                0->when(mode){
                    "after"->throw IllegalStateException("fixture")
                    "fallback"->{kotlinx.coroutines.delay(6100);JSONObject().put("temperature",1.7)}
                    "cancel"->{ChatRequestPeers.stop(room,v.getString("turnId"));null}
                    else->null
                }
                1->JSONObject().put("messages",JSONArray().put(JSONObject().put("role","system").put("content","overwrite"))).put("top_k",0)
                2->{observed.add(JSONObject(v.toString()));JSONObject().put("tools",JSONArray().put(fx)).put("temperature",0.3)}
                else->{assertEquals("{}",v.getString("text"));assertEquals("tool_arguments",v.getString("textSource"));assertEquals("phone_lookup",v.getJSONArray("toolCalls").getJSONObject(0).getJSONObject("function").getString("name"))
                    if(mode=="after")JSONObject().put("text","已整理")else null}
            }
        },{n,v->output.add(n+" "+v)})
        ChatRequestPeers.peers.add(peer)
        val original=List(40){ApiMessage("user","中".repeat(800))}
        try{
            for(value in listOf("after","fallback","cancel")){
                mode=value;output.clear();observed.clear()
                ExtensionModelFixture(cert).use{model->
                    val ctl=ReplyControl().apply{requestRoom=room};val previews=mutableListOf<String>()
                    val result=runCatching{runBlocking{generateReply(model.config.copy(chatPlugins=true),original,ctl){previews.add(it)}}}
                    if(value=="cancel"){
                        assertTrue(result.exceptionOrNull() is kotlinx.coroutines.CancellationException)
                        assertTrue(model.sent.isEmpty());waitFor("stopped"){output.any{it.startsWith("generation_stopped")}}
                    }else{
                        val expected=if(value=="after")"已整理" else "{}"
                        assertEquals(expected,result.getOrThrow());assertEquals(listOf(expected),previews)
                        assertFalse(observed.single().getBoolean("truncatedContext"));assertEquals(40,observed.single().getJSONArray("messages").length())
                        assertEquals(40,model.sent.single().getJSONArray("messages").length())
                        assertEquals(0.3,model.sent.single().getDouble("temperature"),0.00001)
                        waitFor("两个失败钩子各一条诊断"){output.count{it.startsWith("diagnostic")}==2}
                    }
                }
            }
        }finally{ChatRequestPeers.peers.remove(peer)}
    }
    @Test fun inlinePanelClipsInputAndRestoresAfterFullscreen(){
        ActivityScenario.launch(ComponentActivity::class.java).use { screen ->
            lateinit var anchor:InlinePanelAnchor
            lateinit var parent:android.widget.FrameLayout
            screen.onActivity { activity ->
                parent=android.widget.FrameLayout(activity)
                activity.setContentView(parent)
                anchor=InlinePanelAnchor(activity,android.webkit.WebView(activity))
                parent.addView(anchor,android.widget.FrameLayout.LayoutParams(240,220))
            }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            screen.onActivity {
                val pos=IntArray(2);anchor.getLocationInWindow(pos)
                anchor.viewport(pos[0],pos[1]+40,240,130)
                val overlay=anchor.browser.parent.parent as android.view.ViewGroup
                assertEquals(android.graphics.Rect(0,40,240,170),overlay.clipBounds)
                val event=android.view.MotionEvent.obtain(0,0,android.view.MotionEvent.ACTION_DOWN,12f,10f,0)
                try{assertFalse(overlay.dispatchTouchEvent(event))}finally{event.recycle()}
                anchor.showPanel(true,"验收")
                assertNull(overlay.clipBounds)
                anchor.showPanel(false,"")
                anchor.viewport(pos[0],pos[1]+300,240,80)
                assertEquals(android.view.View.INVISIBLE,overlay.visibility)
                parent.removeView(anchor);anchor.release()
            }
        }
    }

    @Test fun nativeStopClosesTheLiveConnection(){
        val room="cancel-live:dialogue"
        ExtensionModelFixture(File(c.cacheDir,"tavern-model-test.p12"),waitForClose=true).use{model->
            val ctl=ReplyControl().apply{requestRoom=room}
            val result=java.util.concurrent.CompletableFuture.supplyAsync {
                runCatching{runBlocking{generateReply(model.config.copy(chatPlugins=true),listOf(ApiMessage("user","stop")),ctl){}}}.exceptionOrNull()
            }
            waitFor("已经发送 HTTP 请求"){model.sent.size==1};ChatRequestPeers.stop(room,"*")
            assertTrue(result.get(12,java.util.concurrent.TimeUnit.SECONDS) is kotlinx.coroutines.CancellationException)
            waitFor("对端已观察到断开"){model.disconnected};assertEquals(1,model.sent.size)
        }
    }
}
