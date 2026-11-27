package com.mrfeng.kivotoschat

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class RegistryValueTest {
    @Test fun portableTreePreservesBoundRowsAndRejectsDuplicateIds() {
        val row=JSONObject().put("id","one").put("name","role").put("enabled",true).put("cardGroup","role:1").put("content","example")
        val ext=JSONObject().put("id","native").put("name","Native").put("schema","kivotos.chat-extension.v1").put("runtime","runtime")
        val tree=JSONObject().put("schema","kivotos.script-tree.v1").put("extension",ext).put("scripts",JSONArray().put(row)).put("registry",JSONObject().put("preset","night"))
        val restored=readScriptTree(tree)
        assertEquals("role:1",restored.getJSONArray("scripts").getJSONObject(0).getString("cardGroup"))
        assertEquals("night",restored.getJSONObject("registry").getString("preset"))
        tree.getJSONArray("scripts").put(JSONObject(row.toString()))
        assertTrue(runCatching{readScriptTree(tree)}.isFailure)
    }

    @Test fun registryComparisonPreservesJsonTypesAndPresence() {
        val value=JSONObject().put("items",JSONArray().put("one"))
        assertTrue(sameRegistryValue(value,JSONObject(value.toString()),"items"))
        assertFalse(sameRegistryValue(value,JSONObject().put("items",value.get("items").toString()),"items"))
        assertFalse(sameRegistryValue(JSONObject(),JSONObject().put("items",JSONObject.NULL),"items"))
    }
}
