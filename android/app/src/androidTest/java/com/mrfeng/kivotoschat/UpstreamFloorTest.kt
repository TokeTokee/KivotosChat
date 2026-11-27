package com.mrfeng.kivotoschat

import android.content.Context
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.*
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import org.json.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class UpstreamFloorTest {
    @Test fun promptTemplateRendersInsideActualChatBubble() = exercise(false)
    @Test fun originalMvuInventoryOpensAndWritesVariables() = exercise(true)

    private fun exercise(mvu:Boolean) {
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        val cache=File(ctx.cacheDir,"tavern-floor-fixtures.json")
        val manifest=File(ctx.cacheDir,"tavern-helper-test.json")
        assumeTrue(cache.isFile && manifest.isFile)
        val fixture=JSONObject(cache.readText())
        val msg=ChatMessage(text=if(mvu)fixture.getString("card") else "Initial floor",mine=false)
        val room=Conversation(name="公开卡验收",persona="",messages=listOf(msg))
        val key=room.id+":"+room.mode
        val prefs=ctx.getSharedPreferences("chat-extensions-v1",Context.MODE_PRIVATE)
        val previous=prefs.getString("library",null)
        val shared=JSONArray(listOf("chat-extension-shared","tavern-helper","message",key)).toString()
        val draft=AtomicReference("")
        try {
            val library=JSONObject().put("extension",JSONObject(manifest.readText())).put("scripts",fixture.getJSONArray(if(mvu)"mvu" else "ejs"))
            prefs.edit().putString("library",library.toString()).putString(shared,JSONObject().put(msg.id,fixture.getJSONObject("variables")).toString()).commit()
            ActivityScenario.launch(ComponentActivity::class.java).use { screen->
                screen.onActivity { act->act.setContent { Column {
                    if(mvu)ChatExtensionPanels(room,"Sensei",ApiConfig(),{draft.set(it)},{},{draft.get()},{},onRecords={records(room,it)},messageViewId=msg.id)
                    for(card in scriptFrames(key,msg,"render_after"))RichCardFloor(card)
                    ChatExtensionPanels(room,"Sensei",ApiConfig(),{draft.set(it)},{},{draft.get()},{},onRecords={records(room,it)})
                } } }
                var ok=false
                val limit=SystemClock.elapsedRealtime()+45000
                while(!ok && SystemClock.elapsedRealtime()<limit && !draft.get().startsWith("Error ")){
                    screen.onActivity { ok=if(mvu) draft.get()=="MVU ready" else scriptFrames(key,msg,"render_after").any{it.title=="Collapsible Status Bar (click to show)" && it.html.contains("Affection: 37")} }
                    if(!ok)SystemClock.sleep(120)
                }
                assertTrue("Upstream "+(if(mvu)"MVU" else "EJS")+" draft="+draft.get(),ok)
            }
        } finally {prefs.edit().putString("library",previous).remove(shared).commit()}
    }
    private fun records(room:Conversation,q:JSONObject):JSONObject=when(q.optString("kind")){
        "book.read"->scriptWorldBook(room.worldBook)
        "characters.list"->JSONObject().put("rows",JSONArray().put(JSONObject().put("id",room.id).put("name",room.name)))
        "characters.read"->JSONObject().put("id",room.id).put("data",JSONObject().put("name",room.name)).put("avatar","").put("revision","1")
        else -> JSONObject().put("rows",chatScriptRows(room,"Sensei"))
    }
}
