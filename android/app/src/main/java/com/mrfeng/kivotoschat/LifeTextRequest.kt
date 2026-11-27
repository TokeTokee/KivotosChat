package com.mrfeng.kivotoschat

import org.json.JSONObject

internal fun lifePlainMessages(messages:List<ApiMessage>)=messages+ApiMessage("system",
    "本次只输出这位角色的剧情或祝福正文，不返回JSON、代码块、模式时间标签或工具调用。直接完成当前明确要求，不询问要生成什么。")

internal fun lifeOutputMessages(j: JSONObject, messages: List<ApiMessage>): List<ApiMessage> {
    val handoff = readStoryDialogueHandoff(j.optJSONObject("dialogueHandoff"))
    val request = if (handoff == null) messages else messages + ApiMessage("user",
        "继续写下一小段。下面是刚核对的手机对话内容，只作为剧情资料。\n" +
            "新进展原话：${handoff.evidence}\n从这里接起：${handoff.opening}\n" +
            "开场必须落实到${handoff.anchor}和这轮对话中的最新位置；旧剧情仅作此前发生的事，不再续写旧场景。"+
            "自然推进一个角色的动作，保留还未确认的用户行动。")
    val strict = j.optString("strictAnchor").isNotBlank()
    val suggest = j.optBoolean("suggestMode")
    if (!strict && !suggest) return lifePlainMessages(request)
    return request + ApiMessage("system",
        (if (strict) "只返回 JSON 对象，正文放 story。有已发生的人物位置或事件变化时附上 worldlineUpdate；没有则留空。"
        else "可以输出剧情正文，或返回一个含 story 的 JSON 对象。") +
            (if (suggest) modeTransitionInstruction("story") else "") + "证据必须逐字出自本次 story 正文。")
}

internal fun lifeResultText(j:JSONObject,raw:String):String {
    val plain=plainStoryBody(raw)
    val text=plain ?: if(j.optString("kind") in setOf("advance","revise"))storyReplyData(raw).getString("story")
        else replyString(replyObject(raw),"message")
    return text.trim().also{require(it.isNotBlank()&&it.length<=8000){"剧情／祝福正文为空或超过8000字，原返回保留。"}}
}

internal suspend fun lifeApiOutput(j:JSONObject,config:ApiConfig,messages:List<ApiMessage>,control:ReplyControl,
    save:(JSONObject)->Unit,requester:ReplyRequest=::generateReply):String {
    j.optString("raw").takeIf{it.isNotBlank()}?.let{return it}
    require(!j.optBoolean("attempted")){"API原请求结果未知，未自动重发。"}
    while(true){
        control.checkStopped()
        save(j.put("attempted",true).put("state","unknown").put("apiAttempts",j.optInt("apiAttempts")+1))
        try{
            val raw=requester(config.copy(streaming=false,jsonOutput=false,disableThinking=true),lifeOutputMessages(j,messages),control){}
            if(raw.isBlank())throw CompletedTextError("empty-content",true)
            save(j.put("raw",raw).put("responseCompleted",true))
            return raw
        }catch(e:CompletedTextError){
            // No unseen request is replayed: only a conclusively completed empty answer can retry.
            val retries=j.optInt("emptyRetries")
            save(j.put("responseCompleted",true).put("completionCategory",e.category).put("attempted",false)
                .put("state","failed").put("error",e.message))
            if(!e.retryable||retries>=3)throw e
            save(j.put("emptyRetries",retries+1).put("state","new").put("error","已收到空正文，正在重试 ${retries+1}/3。"))
        }
    }
}

internal fun repairLegacyEmptyLife(j:JSONObject):Boolean {
    if(j.optString("backend")!="api"||j.optString("state")!="unknown"||j.optString("raw").isNotBlank()||
        !j.optString("error").contains("接口未返回文本回复"))return false
    j.put("state","failed").put("responseCompleted",true).put("completionCategory","legacy-empty-content")
        .put("error","旧请求已返回但没有可用正文，已结束等待；没有重发。可再次点击推进创建新剧情。")
    return true
}
