package com.mrfeng.kivotoschat

import android.content.Context
import android.util.JsonReader
import android.util.JsonToken
import org.json.JSONArray
import org.json.JSONObject
import java.io.StringReader

internal val defaultReviewPhrases=listOf("我无法","无法协助","无法满足","无法生成","无法参与","不能提供","抱歉，我","作为(一个)?AI","安全准则","内容政策","I can't","I cannot","I won't","I'm sorry","I am unable","as an AI","content policy","safety guidelines")
internal fun clampReviewRetries(value:Int)=value.coerceIn(0,5)
internal data class ReviewConfig(val enabled:Boolean=true,val maxRetries:Int=1,val minChars:Int=600,val phrases:List<String> = defaultReviewPhrases)
internal class LocalRefusalRecorded(message:String="回复已存入本机会话拒绝记录。"):Exception(message)

internal suspend fun executeWithRefusalRetry(
    config:ReviewConfig,
    checkStopped:()->Unit,
    runAttempt:suspend (Int)->String,
    finishReason:()->String,
    responseModel:()->String,
    promptBytes:()->Int,
    onRefused:(JSONObject)->Unit,
    onBeforeRetry:suspend (Int,Int)->Unit = { _, _ -> },
):String {
    val maxRetries=if(config.enabled) clampReviewRetries(config.maxRetries) else 0
    for(attempt in 1..maxRetries+1){
        checkStopped()
        val raw=runAttempt(attempt)
        checkStopped()
        val reason=finishReason()
        if(reason=="tool_calls") return raw
        val message=plainChatText(raw)
        val matched=matchedReviewPhrase(message,reason,config)
        if(matched==null) return raw
        onRefused(JSONObject().put("at",System.currentTimeMillis())
            .put("model",responseModel()).put("finishReason",reason).put("matched",matched)
            .put("text",message).put("promptBytes",promptBytes()).put("attempt",attempt))
        if(attempt>maxRetries){
            val note=if(maxRetries>0) "已自动重试 $maxRetries 次仍命中拒绝短语，已存入本机会话拒绝记录。" else "回复已存入本机会话拒绝记录。"
            throw LocalRefusalRecorded(note)
        }
        onBeforeRetry(attempt,maxRetries)
    }
    throw LocalRefusalRecorded()
}

internal fun plainChatText(raw:String):String {
    val text=raw.trim()
    if(!text.startsWith('{') || !text.endsWith('}')) return raw
    return runCatching {
        JsonReader(StringReader(text)).use { reader ->
            reader.skipValue()
            require(reader.peek()==JsonToken.END_DOCUMENT)
        }
        val value=JSONObject(text)
        listOf("response","message").firstNotNullOfOrNull{key->(value.opt(key) as? String)?.trim()?.takeIf{it.isNotEmpty()}} ?: raw
    }.getOrDefault(raw)
}

internal fun matchedReviewPhrase(text:String,finish:String,config:ReviewConfig):String? {
    if(!config.enabled || !finish.trim().equals("stop",ignoreCase=true)) return null
    val count=text.codePointCount(0,text.length)
    val part=if(count<config.minChars || count<=200) text else text.substring(0,text.offsetByCodePoints(0,200))
    return config.phrases.firstOrNull { phrase ->
        phrase.isNotBlank() && if(phrase=="作为(一个)?AI") part.contains("作为AI",true)||part.contains("作为一个AI",true) else part.contains(phrase,true)
    }
}

internal class OrdinaryReviewStore(context:Context) {
    val prefs=context.getSharedPreferences("local-reply-review",Context.MODE_PRIVATE)
    fun config()=ReviewConfig(prefs.getBoolean("enabled",true),clampReviewRetries(prefs.getInt("max-retries",1)),prefs.getInt("threshold",600),prefs.getString("phrases",null)?.lines()?.filter{it.isNotBlank()}?:defaultReviewPhrases)
    fun key(room:String)="rows:$room"
    fun rows(room:String):List<JSONObject>{
        val values=JSONArray(prefs.getString(key(room),null)?:"[]")
        return (0 until values.length()).map{values.getJSONObject(it)}
    }
    fun save(room:String,values:List<JSONObject>){
        val edit=prefs.edit()
        if(values.isEmpty())edit.remove(key(room)) else edit.putString(key(room),JSONArray(values.takeLast(50)).toString())
        edit.apply()
    }
    fun record(room:String,row:JSONObject)=save(room,rows(room)+row)
}
