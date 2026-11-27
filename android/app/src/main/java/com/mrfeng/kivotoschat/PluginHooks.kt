package com.mrfeng.kivotoschat

import android.content.Context
import androidx.javascriptengine.IsolateStartupParameters
import androidx.javascriptengine.JavaScriptSandbox
import org.json.JSONObject
import org.json.JSONTokener
import org.json.JSONArray
import java.util.concurrent.TimeUnit

internal object PluginHooks {
    private var sandbox: JavaScriptSandbox? = null
    @Volatile var lastProblem = ""
        private set

    @Synchronized private fun evaluate(c:Context,script:String,event:JSONObject):Any? {
        check(JavaScriptSandbox.isSupported()){"当前系统 WebView 不支持脚本运行时"}
        val engine=sandbox ?: JavaScriptSandbox.createConnectedInstanceAsync(c.applicationContext)
            .get(5,TimeUnit.SECONDS).also{sandbox=it}
        try {
            val startup=IsolateStartupParameters()
            if(engine.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_ISOLATE_MAX_HEAP_SIZE))
                startup.setMaxHeapSizeBytes(16L*1024*1024)
            engine.createIsolate(startup).use { isolate ->
                val program= "const r=(function(event){'use strict';\n$script\n})($event); if(r && typeof r.then==='function') throw Error('async'); JSON.stringify(r ?? null)"
                val output=isolate.evaluateJavaScriptAsync(program).get(500,TimeUnit.MILLISECONDS)
                require(output.toByteArray().size<=900000){"返回值过大"}
                return JSONTokener(output).nextValue()
            }
        } catch(e:Exception){
            engine.close()
            sandbox=null
            throw e
        }
    }

    fun run(c:Context?,m:JSONObject,phase:String,event:JSONObject,accept:(JSONObject)->Unit){
        val code=m.optJSONObject("hooks")?.optString(phase)?.takeIf{it.isNotEmpty()} ?:return
        try {
            val result=evaluate(requireNotNull(c),code,event)
            if(result!=null && result!==JSONObject.NULL)accept(result as? JSONObject ?: error("需要 JSON 对象"))
        }catch(e:Exception){
            if(e is InterruptedException)Thread.currentThread().interrupt()
            val reason=when(e){
                is java.util.concurrent.TimeoutException -> "脚本或运行时初始化超时"
                is IllegalArgumentException, is IllegalStateException -> e.message?.take(100) ?: "返回值无效"
                else -> "脚本执行失败"
            }
            lastProblem="${m.optString("id")} · $phase · $reason"
        }
    }

    fun patch(body:JSONObject,values:JSONObject){
        for(key in values.keys()){
            val v=values.get(key)
            val ok=when(key){
                "temperature","top_p" -> v is Number && v.toDouble() in 0.0..(if(key=="top_p")1.0 else 2.0)
                "max_tokens" -> v is Number && v.toDouble()==v.toInt().toDouble() && v.toInt() in 1..32768
                "top_k" -> v is Number && v.toDouble()==v.toInt().toDouble() && v.toInt() in 1..65536
                "presence_penalty","frequency_penalty" -> v is Number && v.toDouble() in -2.0..2.0
                "reasoning_effort" -> v in listOf("low","medium","high")
                "stop" -> v is JSONArray && v.length()<=4 && (0 until v.length()).all { i ->
                    (v.opt(i) as? String)?.let{it.codePointCount(0,it.length) in 1..64}==true }
                "extra_body" -> v is JSONObject && v.length()<=32 && v.toString().toByteArray().size<=16384 && v.keys().asSequence().none {
                    it.lowercase() in setOf("model","messages","stream","tools","tool_choice","n","api_key","authorization","headers","cookie","url","extra_body","temperature","max_tokens","top_p","top_k","presence_penalty","frequency_penalty","reasoning_effort","stop") }
                "messages" -> if(v !is JSONArray || v.length() !in 1..100)false else {
                    var bytes=0
                    (0 until v.length()).all{i->
                        val row=v.optJSONObject(i)
                        val content=row?.opt("content") as? String
                        bytes+=content?.toByteArray()?.size?:0
                        row?.length()==2 && row.optString("role") in setOf("user","assistant","system") && content!=null && bytes<=240000
                    }
                }
                else -> false
            }
            require(ok){"请求补丁的字段或取值无效"}
        }
        values.keys().forEach{key->if(key=="extra_body"){
            val extras=values.getJSONObject(key)
            extras.keys().forEach{body.put(it,extras.get(it))}
        }else body.put(key,values.get(key))}
    }

    fun response(c:Context?,entries:List<JSONObject>,model:String,text:String,seq:Long=0,reasoning:String="",calls:JSONArray=JSONArray()):String{
        var current=text
        var currentReasoning=reasoning
        for(entry in entries){
            run(c,entry.getJSONObject("manifest"),"afterResponse",
                JSONObject().put("phase","afterResponse").put("model",model).put("text",current).put("reasoning",currentReasoning).put("toolCalls",calls).put("seq",seq)){patch->
                require(patch.length()>0 && patch.keys().asSequence().all{it=="text" || it=="reasoning"}){"回复补丁字段无效"}
                val next=patch.opt("text") as? String
                val note=patch.opt("reasoning") as? String
                require(!patch.has("text") || (!next.isNullOrBlank() && next.toByteArray().size<=200000)){"正文无效"}
                require(!patch.has("reasoning") || (note!=null && note.toByteArray().size<=200000)){"reasoning 无效"}
                if(next!=null)current=next
                if(note!=null)currentReasoning=note
            }
        }
        return current
    }
}
