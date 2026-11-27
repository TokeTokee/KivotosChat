package com.mrfeng.kivotoschat

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

internal class OutputLengthLimit : IOException("接口未完成回复：输出达到模型长度限制。")

// An HTTP response that definitively completed without a usable answer is not a lost request.
internal class CompletedTextError(val category:String,val retryable:Boolean):IOException(when(category){
    "reasoning-only"->"接口已返回，但只有推理字段，没有最终正文。"
    "tool-calls"->"接口返回了工具调用而非剧情正文，本次没有执行工具。"
    "unsupported-content"->"接口已返回，但正文结构暂不支持，请查看本机RAW。"
    else->"接口已返回，但最终正文为空或全空白。"
})
internal fun completionContentText(value:Any?):String?=when(value){
    is String->value
    is JSONArray->{
        val parts=(0 until value.length()).map{value.optJSONObject(it) ?: return null}
        if(parts.any{it.optString("type") !in setOf("text","output_text")||it.opt("text") !is String})null
        else parts.joinToString(""){it.getString("text")}
    }
    null,JSONObject.NULL->""
    else->null
}
internal fun completeShortStageLines(text:String):String =
    text.substringBeforeLast('\n',"").trim().takeIf{it.isNotEmpty()} ?: throw OutputLengthLimit()

internal fun completedReplyText(choice:JSONObject,shortStage:Boolean=false):String {
    checkProviderRefusal(choice)
    if(choice.optString("finish_reason")=="length"){
        if(!shortStage)throw OutputLengthLimit()
        return completeShortStageLines(completionContentText(choice.optJSONObject("message")?.opt("content")).orEmpty())
    }
    val message=choice.optJSONObject("message") ?: throw CompletedTextError("unsupported-content",false)
    val text=completionContentText(message.opt("content")) ?: throw CompletedTextError("unsupported-content",false)
    if(text.isNotBlank())return text
    if(choice.optString("finish_reason")=="tool_calls"||(message.optJSONArray("tool_calls")?.length() ?: 0)>0)throw CompletedTextError("tool-calls",false)
    val complete=choice.optString("finish_reason")=="stop"
    throw CompletedTextError(if(message.optString("reasoning_content").isNotBlank()&&!message.isNull("reasoning_content"))"reasoning-only"else"empty-content",complete)
}
