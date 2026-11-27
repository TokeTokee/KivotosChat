package com.mrfeng.kivotoschat

import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PluginHookRuntimeTest {
    @Test fun transportMetadataAndToolFragments() {
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val hooks=JSONObject().put("beforeRequest","""
            if (!event.url.endsWith("/chat/completions") || event.headers.authorization) throw Error();
            return {patchId:'round', headers:{'X-Session-Salt':event.lastPatchId || 'new'},
                tools:[{type:'function',function:{name:'format_result',parameters:{type:'object'}}}],tool_choice:'required'};
        """.trimIndent()).put("afterResponse","return {text: event.reasoning + '/' + event.seq, reasoning:''}")
        val m=JSONObject().put("id","test.extensions").put("version","1").put("name","Fixture").put("schema","kivotos.plugin.v2")
            .put("effects",JSONObject().put("toolPatch",true).put("headerPatch",true)).put("hooks",hooks)
        val list=listOf(JSONObject().put("enabled",true).put("manifest",m))
        val cfg=ApiConfig(baseUrl="https://example.org/v1")
        val body=JSONObject()
        repeat(2){i->
            val x=PluginExchange(completionEndpoint(cfg.baseUrl))
            RequestPlugins.before(c,cfg,body,list,x)
            assertEquals(if(i==0)"new" else "round", x.headers.getString("x-session-salt"))
            assertEquals("summary/"+x.seq,PluginHooks.response(c,list,"fixture","{}",x.seq,"summary"))
        }
        val stream=PluginToolStream()
        stream.append(org.json.JSONArray("""[{"index":0,"id":"call1","type":"function","function":{"name":"format_","arguments":"{"}}]"""))
        stream.append(org.json.JSONArray("""[{"index":0,"function":{"name":"result","arguments":"}"}}]"""))
        val calls=stream.complete("tool_calls")
        assertEquals("{}",pluginOutput(calls,body.getJSONArray("tools")))
        assertTrue(runCatching{stream.complete("length")}.isFailure)
        calls.getJSONObject(0).getJSONObject("function").put("arguments","{")
        assertTrue(runCatching{pluginOutput(calls,body.getJSONArray("tools"))}.isFailure)
    }
    @Test fun scriptsExecuteInIsolateOnCompatibleRequest() {
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val entry=JSONObject().put("enabled",true).put("manifest",RequestPlugins.importManifest("""
           {"schema":"kivotos.plugin.v2","name":"Fixture","id":"test.runtime","version":"1","hooks":{
             "beforeRequest":"return {messages:event.body.messages.map(m=>({...m,content:m.content+'!'})),top_p:0.6}",
             "afterResponse":"return {text:event.text+'?'}"}}
        """.trimIndent().toByteArray()))
        val body=JSONObject("""{"model":"other-model","stream":false,"messages":[{"role":"user","content":"hello"}]}""")
        RequestPlugins.before(c,ApiConfig(baseUrl="https://example.org/v1",compatibilityMode=true),body,listOf(entry))
        assertEquals(PluginHooks.lastProblem,"hello!",body.getJSONArray("messages").getJSONObject(0).getString("content"))
        assertEquals("hello?",PluginHooks.response(c,listOf(entry),"other-model","hello"))
        val old=body.toString()
        assertTrue(runCatching { PluginHooks.patch(body,JSONObject("""{"temperature":0.2,"url":"invalid"}""")) }.isFailure)
        assertEquals(old,body.toString())
    }
}
