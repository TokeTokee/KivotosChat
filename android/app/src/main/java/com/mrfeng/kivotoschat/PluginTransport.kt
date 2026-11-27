package com.mrfeng.kivotoschat

import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicLong

internal class PluginExchange(val url:String, val seq:Long=sequence.incrementAndGet()) {
    companion object { private val sequence=AtomicLong() }
    val headers=JSONObject()
    fun patch(body:JSONObject, patch:JSONObject, effects:JSONObject):String? {
        val plain=JSONObject()
        val pending=JSONObject()
        val tools=patch.optJSONArray("tools") ?: body.optJSONArray("tools")
        val choice=patch.opt("tool_choice")?.takeUnless { it === JSONObject.NULL } ?: body.opt("tool_choice")?.takeUnless { it === JSONObject.NULL }
        if(patch.has("tools") || patch.has("tool_choice")){
            require(effects.optBoolean("toolPatch") && (!patch.has("tools") || patch.opt("tools") is JSONArray)){"需要有效的 tools 与 toolPatch"}
            require(tools!=null && tools.length() in 1..16 && tools.toString().toByteArray().size<=32768){"工具定义无效"}
            val names=mutableSetOf<String>()
            for(i in 0 until tools.length()){
                val t=tools.getJSONObject(i)
                val f=t.getJSONObject("function")
                val name=f.opt("name") as? String
                require(t.optString("type")=="function" && name!=null && name.matches(Regex("[A-Za-z0-9_-]{1,64}")) &&
                    names.add(name) && f.optJSONObject("parameters")?.optString("type")=="object"){"工具定义无效"}
            }
            require(choice==null || choice in listOf("none","auto","required") || (choice is JSONObject &&
                choice.optString("type")=="function" && choice.optJSONObject("function")?.optString("name") in names)){"tool_choice 无效"}
        }
        if(patch.has("headers")){
            require(effects.optBoolean("headerPatch")){"需要 headerPatch"}
            val h=patch.getJSONObject("headers")
            for(k in h.keys()){
                val v=h.opt(k) as? String
                require(k.lowercase() in setOf("x-session-salt","x-effort-level","effort-level","effort_level","x-request-id") &&
                    v!=null && v.length in 1..256 && v.all{it.code in 32..126}){"请求头无效"}
                pending.put(k.lowercase(),v)
            }
        }
        val id=if(patch.has("patchId")) (patch.opt("patchId") as? String)?.takeIf{it.isNotEmpty()&&it.toByteArray().size<=128} ?: error("patchId 无效") else null
        for(k in patch.keys())if(k !in setOf("tools","tool_choice","headers","patchId"))plain.put(k,patch.get(k))
        val prior=body.opt("reasoning_effort")
        PluginHooks.patch(body,plain)
        if(plain.has("reasoning_effort") && runCatching{java.net.URI(url).host?.lowercase()}.getOrNull() !in setOf("api.openai.com","api.deepseek.com","openrouter.ai"))
            body.put("reasoning_effort",prior)
        for(k in listOf("tools","tool_choice"))if(!patch.isNull(k))body.put(k,patch.get(k))
        pending.keys().forEach{headers.put(it,pending.get(it))}
        return id
    }
}

internal fun pluginOutput(calls:JSONArray, tools:JSONArray?):String{
    require(calls.length()==1 && tools!=null){"需要一个完整的结构化返回"}
    val call=calls.getJSONObject(0)
    val f=call.getJSONObject("function")
    require(call.optString("type")=="function" && (0 until tools.length()).any{
        tools.getJSONObject(it).getJSONObject("function").opt("name")==f.opt("name")
    }){"接口返回了未声明的工具"}
    val raw=f.opt("arguments") as? String ?: error("工具返回缺少参数")
    require(raw.toByteArray().size<=200000){"工具返回过长"}
    android.util.JsonReader(raw.reader()).use { reader ->
        require(reader.peek()==android.util.JsonToken.BEGIN_OBJECT){"工具参数需要 JSON 对象"}
        reader.skipValue()
        require(reader.peek()==android.util.JsonToken.END_DOCUMENT){"工具参数存在多余内容"}
    }
    return raw
}

internal class PluginToolStream(private val allowMultiple:Boolean=false) {
    private class Call {val name=StringBuilder();val args=StringBuilder();val id=StringBuilder();var type=""}
    private val calls=sortedMapOf<Int,Call>()
    private var bytes=0
    fun append(parts:JSONArray){
        for(i in 0 until parts.length()){
            val part=parts.getJSONObject(i);val n=part.optInt("index",0)
            require(n in 0..(if(allowMultiple)15 else 0)){"工具索引无效"}
            val call=calls.getOrPut(n){Call()}
            (part.opt("id") as? String)?.let(call.id::append)
            (part.opt("type") as? String)?.takeIf{it.isNotEmpty()}?.let{call.type=it}
            val f=part.optJSONObject("function")
            (f?.opt("name") as? String)?.let(call.name::append)
            (f?.opt("arguments") as? String)?.let{bytes+=it.toByteArray().size;call.args.append(it)}
            require(bytes<=200000 && call.name.length<=64 && call.id.length<=512){"工具响应过长"}
        }
    }
    fun complete(finish:String):JSONArray{
        if(calls.isEmpty()&&finish!="tool_calls")return JSONArray()
        require(finish=="tool_calls"&&calls.isNotEmpty()&&calls.lastKey()==calls.size-1){"工具调用未完整结束"}
        return JSONArray(calls.values.map{c->JSONObject().put("type",c.type).put("id",c.id.toString())
            .put("function",JSONObject().put("name",c.name.toString()).put("arguments",c.args.toString()))})
    }
}
