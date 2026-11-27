package com.mrfeng.kivotoschat

import android.content.Context
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28])
class RequestPluginsTest {
    private val context:Context get() = RuntimeEnvironment.getApplication()
    private val config=ApiConfig(baseUrl="https://api.deepseek.com",model="example",jsonOutput=true,chatPlugins=true)
    private fun import(text:String)=RequestPlugins.importManifest(text.toByteArray())
    private fun plugin(mode:String)=import("""{"schema":"kivotos.plugin.v1","id":"example.chat","name":"测试","version":"1","effects":{"nativeThinkingMode":"$mode","traceFinish":true}}""")
    @Test fun requestPatchesValidateUtf8AndCommitAtomically(){
        val exchange=PluginExchange("https://api.openai.com/v1/chat/completions")
        val fx=JSONObject().put("toolPatch",true).put("headerPatch",true)
        val body=JSONObject().put("model","test")
        val ok=JSONObject().put("top_k",32).put("presence_penalty",-2).put("frequency_penalty",2)
            .put("reasoning_effort","high").put("stop",org.json.JSONArray(listOf("🙂".repeat(64))))
            .put("extra_body",JSONObject().put("custom_option",true)).put("headers",JSONObject().put("X-Request-ID","ok"))
        exchange.patch(body,ok,fx)
        assertTrue(body.getBoolean("custom_option"));assertEquals("ok",exchange.headers.getString("x-request-id"))
        val old=body.toString()
        for(bad in listOf(JSONObject().put("top_k",0),JSONObject().put("extra_body",JSONObject().put("model","bad")),
            JSONObject().put("stop",org.json.JSONArray(listOf("🙂".repeat(65)))),
            JSONObject().put("messages",org.json.JSONArray().put(JSONObject().put("role","user").put("content","中".repeat(80001)))))){
            bad.put("temperature",0.3).put("headers",JSONObject().put("X-Request-ID","bad"))
            assertTrue(runCatching{exchange.patch(body,bad,fx)}.isFailure)
            assertEquals(old,body.toString());assertEquals("ok",exchange.headers.getString("x-request-id"))
        }
        assertEquals("前🙂后",mergeReplyText("前🙂","🙂后"))
    }
    @Test fun requestParameterAndToolLimits(){
        val fx=JSONObject().put("headerPatch",true).put("toolPatch",true)
        val exchange=PluginExchange("https://api.openai.com/v1/chat/completions")
        val body=JSONObject()
        fun field(name:String,value:Any)=JSONObject().put(name,value)
        fun reject(name:String,value:Any){
            val original=body.toString()
            assertTrue(name,runCatching{exchange.patch(body,field(name,value),fx)}.isFailure)
            assertEquals(original,body.toString())
        }
        val maxExtra=field("x","a".repeat(16376))
        assertEquals(16384,maxExtra.toString().toByteArray().size)
        exchange.patch(body,field("extra_body",maxExtra),fx)
        reject("extra_body",field("x","a".repeat(16377)))
        for(key in listOf("model","messages","stream","tools","tool_choice","n","api_key"))reject("extra_body",field(key,true))
        val many=JSONObject().apply{repeat(32){put("k$it",it)}}
        exchange.patch(body,field("extra_body",many),fx)
        reject("extra_body",many.put("overflow",true))
        exchange.patch(body,field("top_k",65536),fx)
        reject("top_k",65537)
        reject("stop",org.json.JSONArray(List(5){"x"}))
        reject("frequency_penalty",2.01)
        reject("presence_penalty",-2.01)
        reject("reasoning_effort","unknown")
        for(h in listOf("Cookie","Host","Content-Length","Authorization"))reject("headers",field(h,"x"))
        reject("headers",field("X-Request-ID","x".repeat(257)))
        val fn=field("name","sample")
        val tools=org.json.JSONArray().put(field("function",fn))
        fun call(raw:String)=field("type","function").put("function",field("name","sample").put("arguments",raw))
        val calls=org.json.JSONArray().put(call("{}"))
        assertEquals("{}",pluginOutput(calls,tools))
        for(raw in listOf("{","[]","{} trailing"))assertTrue(runCatching{pluginOutput(org.json.JSONArray().put(call(raw)),tools)}.isFailure)
        assertTrue(runCatching{pluginOutput(calls.put(call("{}")),tools)}.isFailure)
    }
    @Test fun treeMetadataNeedsUpdateGrantAndCanBeRolledBack(){
        val prefs=context.getSharedPreferences("chat-extensions-v1",0)
        val library=JSONObject().put("extension",JSONObject().put("id","fixture")).put("scripts",org.json.JSONArray())
        prefs.edit().putString("library",library.toString()).commit()
        val request=scriptRegistry(context,JSONObject().put("kind","registry.read"),false)
        request.put("kind","registry.write")
        request.getJSONObject("registry").put("order",JSONObject().put("global",org.json.JSONArray()))
        assertTrue(runCatching{scriptRegistry(context,request,false)}.isFailure)
        assertFalse(prefs.contains("registry-backup"))
        val committed=scriptRegistry(context,request,true)
        val backup=JSONObject(prefs.getString("registry-backup","")!!)
        assertFalse(backup.getJSONObject("registry").has("order"))
        committed.put("kind","registry.write").getJSONObject("registry").put("preset","test")
        scriptRegistry(context,committed,false)
        assertEquals(backup.toString(),prefs.getString("registry-backup",""))
    }
    @Test fun absentRequestPeersPreserveHistoryAndSerializedBytes(){
        val array=org.json.JSONArray().put(JSONObject().put("role","user").put("content","原文"))
        val body=JSONObject().put("model","fixture").put("messages",array).put("stream",true)
        val raw=body.toString()
        val turn=ChatRequestTurn("uninstalled-test",ReplyControl(),config,emptyList())
        kotlinx.coroutines.runBlocking{turn.before(body,PluginExchange(config.baseUrl))}
        assertSame(array,body.getJSONArray("messages"));assertEquals(raw,body.toString())
    }
    @Test fun personalImportAndChatLifecycle(){
        val manifest=plugin("allow")
        val id=manifest.getString("id")
        RequestPlugins.update(context,id,manifest)
        val payload=nativeJsonRequest(config)!!
        assertFalse(RequestPlugins.before(context,config,payload))
        RequestPlugins.update(context,id,enabled=true)
        assertTrue(RequestPlugins.before(context,config,payload))
        assertEquals("enabled",payload.getJSONObject("thinking").getString("type"))
        assertEquals("json_object",payload.getJSONObject("response_format").getString("type"))
        val replacement=plugin("forbid")
        RequestPlugins.update(context,id,replacement)
        assertTrue(RequestPlugins.before(context,config,payload))
        assertEquals("disabled",payload.getJSONObject("thinking").getString("type"))
        assertFalse(RequestPlugins.before(context,config.copy(chatPlugins=false),JSONObject()))
        assertFalse(RequestPlugins.before(context,config.copy(shortStageOutput=true),JSONObject()))
        RequestPlugins.update(context,id)
        assertTrue(RequestPlugins.rows(context).isEmpty())
    }
    @Test fun followsPresetAfterEarlierOverride(){
        val original=plugin("allow")
        val preset=plugin("preset").put("id","example.preset")
        for(m in listOf(original,preset)){
            RequestPlugins.update(context,m.getString("id"),m)
            RequestPlugins.update(context,m.getString("id"),enabled=true)
        }
        val payload=JSONObject().put("thinking",JSONObject().put("type","disabled"))
        RequestPlugins.before(context,config,payload)
        assertEquals("disabled",payload.getJSONObject("thinking").getString("type"))
        assertThrows(IllegalArgumentException::class.java){import("""{"nativeThinkingMode":"unknown"}""")}
        val invalid=JSONObject(original.toString())
        invalid.getJSONObject("effects").put("maxTokens",0)
        assertThrows(IllegalArgumentException::class.java){import(invalid.toString())}
    }
    @Test fun damagedRegistryDoesNotChangeOrdinaryReply(){
        val prefs=context.getSharedPreferences("request-plugins-v1",Context.MODE_PRIVATE)
        val body=JSONObject().put("max_tokens",4096)
        for(raw in listOf("{","[{\"enabled\":true,\"manifest\":{}}]")){
            prefs.edit().putString("items",raw).commit()
            assertFalse(RequestPlugins.before(context,config,body))
            assertEquals(4096,body.getInt("max_tokens"))
        }
    }
}
