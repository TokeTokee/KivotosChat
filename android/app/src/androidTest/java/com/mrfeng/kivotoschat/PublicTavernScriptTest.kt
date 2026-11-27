package com.mrfeng.kivotoschat

import android.content.Context
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicReference

class PublicTavernScriptTest {
    @Test fun importedScriptsOperateOnNativeFloorsAndWorldbook() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val manifest=File(context.cacheDir,"tavern-helper-test.json")
        val sample=File(context.cacheDir,"tavern-public-samples.js")
        val range=File(context.cacheDir,"tavern-public-range.js")
        assumeTrue("Supply the published plugin and upstream script fixtures", manifest.isFile && sample.isFile && range.isFile)
        val prefs=context.getSharedPreferences("chat-extensions-v1",Context.MODE_PRIVATE)
        val previous=prefs.getString("library",null)
        val script=JSONObject().put("id","public-tests").put("name","公开样本").put("enabled",true).put("content",sample.readText())
        val rangeDriver="""
            ;const timer=setInterval(()=>{
                const text=parent.document.querySelector('#send_textarea')?.value;
                const name=text==='qa-range'?'显示区间':text==='qa-restore'?'恢复默认':'';
                if(!name || (name==='显示区间' && !SillyTavern.chat.some(floor=>floor.mes==='additional visible floor')))return;
                const button=[...document.querySelectorAll('main button')].find(b=>b.textContent===name);
                if(!button)return;
                clearInterval(timer);
                (async()=>{
                    if(name==='恢复默认'){await triggerSlash('/setinput range restored');button.click();return}
                    button.click();
                    for(let i=0;i<100;i++){
                        const dialog=document.querySelector('dialog[open]');
                        if(dialog){
                            dialog.querySelector('textarea').value='0-0';
                            dialog.querySelector('button[data-result="1"]').click();
                            const reset=setInterval(()=>{
                                if(parent.document.querySelector('#send_textarea')?.value!=='qa-restore')return;
                                clearInterval(reset);
                                triggerSlash('/setinput range restored').then(()=>[...document.querySelectorAll('main button')].find(b=>b.textContent==='恢复默认').click());
                            },50);return;
                        }
                        await new Promise(r=>setTimeout(r,25));
                    }
                })();
            },60);
        """.trimIndent()
        val rangeScript=JSONObject().put("id","public-range").put("name","公开显示区间").put("enabled",true)
            .put("content",range.readText()+"\n"+rangeDriver)
        val provider=JSONObject().put("id","card-provider").put("sourceId","card-provider").put("name","库存服务").put("cardOwner","Public QA").put("cardGroup","qa-card").put("enabled",true)
            .put("content","const marker={bag:{coins:12}};marker.self=marker;await initializeGlobal('CardInventoryQA',marker);globalThis.sameCardBag=marker;")
        script.put("sourceId","public-tests").put("cardOwner","Public QA").put("cardGroup","qa-card")
        val library=JSONObject().put("extension",JSONObject(manifest.readText())).put("scripts",JSONArray().put(script).put(provider).put(rangeScript))
        val result=AtomicReference("")
        val trace=java.util.concurrent.ConcurrentLinkedDeque<String>()
        val operations=java.util.concurrent.ConcurrentLinkedDeque<String>()
        var draft by mutableStateOf("")
        var room by mutableStateOf(Conversation(name="Public QA",persona="",messages=listOf(ChatMessage(text="initial",mine=false))))
        try {
            prefs.edit().putString("library",library.toString()).commit()
            ActivityScenario.launch(ComponentActivity::class.java).use { screen ->
                screen.onActivity { activity ->
                    activity.setContent {
                        ChatExtensionPanels(room,"Sensei",ApiConfig(),{if(it.startsWith("QA step"))trace.add(it) else{draft=it;result.set(it)}},{},nativeDraft={draft},onSubmitDraft={},onRecords={ patch ->
                            operations.add(patch.optString("kind")+"/"+patch.optString("op"))
                            when(patch.getString("kind")){
                                "book.read" -> scriptWorldBook(room.worldBook)
                                "book.write" -> {room=room.copy(worldBook=applyScriptWorldBook(room.worldBook,patch));scriptWorldBook(room.worldBook)}
                                "characters.read" -> JSONObject().put("id",room.id).put("data",JSONObject().put("name",room.name)).put("avatar","").put("revision","1")
                                "characters.list" -> JSONObject().put("rows",JSONArray().put(JSONObject().put("id",room.id).put("name",room.name)))
                                else -> {room=applyChatScriptEdit(room,patch);JSONObject().put("rows",chatScriptRows(room,"Sensei"))}
                            }
                        })
                    }
                }
                fun collect(view:android.view.View) {
                    if(view is android.webkit.WebView)view.webChromeClient=object:android.webkit.WebChromeClient(){
                        override fun onConsoleMessage(message:android.webkit.ConsoleMessage):Boolean {
                            if(message.message().startsWith("Kivotos QA")||message.messageLevel()==android.webkit.ConsoleMessage.MessageLevel.ERROR)trace.add(message.message().take(480))
                            return true
                        }
                    }
                    if(view is android.view.ViewGroup)for(i in 0 until view.childCount)collect(view.getChildAt(i))
                }
                val end=SystemClock.elapsedRealtime()+65000
                while(result.get().isEmpty() && SystemClock.elapsedRealtime()<end){screen.onActivity{collect(it.window.decorView)};SystemClock.sleep(250)}
                assertEquals("Trace: "+trace.toList().takeLast(25)+" Operations: "+operations.toList().takeLast(14), "Public samples passed", result.get())
                assertEquals(listOf("second"),room.messages.filterNot{it.status in setOf("withdrawn","revoked")}.map{it.text})
                screen.onActivity{room=room.copy(messages=room.messages+ChatMessage(text="additional visible floor",mine=true))}
                val ids=room.messages.map{it.id}
                val roomKey=room.id+":"+room.mode
                screen.onActivity{draft="qa-range"}
                fun awaitRange(label:String,check:()->Boolean){
                    val until=SystemClock.elapsedRealtime()+15000
                    var ok=false
                    while(!ok && SystemClock.elapsedRealtime()<until){screen.onActivity{ok=check()};if(!ok)SystemClock.sleep(80)}
                    org.junit.Assert.assertTrue(label,ok)
                }
                awaitRange("StageDog selects only floor zero on the native timeline"){scriptRanges(roomKey)==listOf(setOf(ids.first()))}
                assertEquals(ids,room.messages.map{it.id})
                screen.onActivity{draft="qa-restore"}
                awaitRange("StageDog restores the native timeline"){draft=="range restored" && scriptRanges(roomKey).isEmpty()}
                assertEquals(ids,room.messages.map{it.id})
            }
        } finally {prefs.edit().putString("library",previous).commit()}
    }
}
