package com.mrfeng.kivotoschat
import org.json.JSONObject
import org.json.JSONTokener
import java.io.IOException

internal class ReplyFormatException(val stage:String):IOException("回复格式校验失败：$stage。已保留原消息；未执行任何工具。")

private val jsonFence = Regex("""```(?:json|application/json)?""", RegexOption.IGNORE_CASE)
internal fun structuredReplyText(raw:String):String {
    val text=raw.trim().removePrefix("\uFEFF").trim()
    if(text.startsWith("{") || text.startsWith("[") || !text.contains("```"))return text
    if(text.length>=6 && text.startsWith("```") && text.endsWith("```") && !text.contains('\n')){
        val inner=text.substring(3,text.length-3).trimStart().removePrefix("json").trim()
        if(inner.startsWith("{") || inner.startsWith("["))return inner
    }
    val lines=text.lines()
    val marks=lines.indices.filter{lines[it].trimStart().startsWith("```")}
    if(marks.size!=2)return text
    val (open,close)=marks
    if(!jsonFence.matches(lines[open].trim()) || lines[close].trim()!="```")return text
    if((lines.take(open)+lines.drop(close+1)).any{it.contains('{') || it.contains('[')})return text
    return lines.subList(open+1,close).joinToString("\n").trim()
}
internal fun replyObject(raw:String):JSONObject {
    val text=structuredReplyText(raw)
    return try{val parser=JSONTokener(text);val obj=parser.nextValue() as? JSONObject ?: throw ReplyFormatException("角色正文需要JSON对象");if(parser.nextClean()!='\u0000')throw ReplyFormatException("角色正文JSON后存在额外内容");obj}
    catch(e:ReplyFormatException){throw e}catch(_:org.json.JSONException){throw ReplyFormatException("角色正文JSON不完整或无法解析")}
}
internal fun replyString(data:JSONObject,key:String):String = (data.opt(key) as? String) ?: throw ReplyFormatException("角色正文缺少文字字段$key")
