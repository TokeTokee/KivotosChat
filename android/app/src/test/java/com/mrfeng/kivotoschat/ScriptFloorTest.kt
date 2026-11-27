package com.mrfeng.kivotoschat

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ScriptFloorTest {
    @Test fun hideAndNarratorSurviveNativePromptAndDeviceRoundTrip() {
        val room=Conversation(id="r",name="Tester",persona="",mode="dialogue")
        val edits=JSONArray().put(JSONObject().put("role","system").put("name","旁白").put("text","可见场景"))
            .put(JSONObject().put("role","user").put("name","我").put("text","排除的内容").put("hidden",true))
        val next=applyChatScriptEdit(room,JSONObject().put("op","append").put("changes",edits))
        assertEquals(2,chatScriptRows(next,"我").length())
        val history=sharedContext(next.messages)
        assertEquals("system",history.single().role)
        assertFalse(history.single().content.contains("排除的内容"))
        val wire=syncRows(DeviceRows(listOf(next),emptyList())).filter{it.key.startsWith("message/")}
        val target=mergeDeviceRows(DeviceRows(listOf(room),emptyList()),wire.map{SyncEvent(it.key,1L,"desktop",it.value)},JSONObject()).room.single()
        assertTrue(target.messages.single{it.text=="可见场景"}.scriptSystem)
        val hidden=target.messages.single{it.text=="排除的内容"}
        assertTrue(hidden.scriptHidden)
        val show=JSONObject().put("id",hidden.id).put("before",hidden.text).put("beforeHidden",true).put("hidden",false)
        val revealed=applyChatScriptEdit(target,JSONObject().put("op","replace").put("changes",JSONArray().put(show)))
        assertFalse(revealed.messages.single{it.id==hidden.id}.scriptHidden)
    }
}
