package com.mrfeng.kivotoschat

import kotlinx.coroutines.CancellationException
import org.json.JSONObject

internal suspend fun generateTaskIntent(config:ApiConfig,c:Conversation,text:String,control:ReplyControl,repairRetries:Int=3,routingReference:String="",requester:ReplyRequest=::generateReply):TaskIntent {
    val original=taskIntentMessages(c,text).let {rows->if(routingReference.isBlank())rows else rows.dropLast(1)+ApiMessage("system",routingReference)+rows.takeLast(1)}
    val messages=listOf(ApiMessage("system",CHAT_WORKFLOW_INTENT),ApiMessage("system",STAGED_WORKFLOW_PROMPT))+original
    return structuredAttempts(control,repairRetries,{attempt,draft->
        val correction=if(attempt==0)emptyList() else listOf(ApiMessage("system","上次返回未符合任务分类结构。本次仍仅分析原始userMessage，不执行操作、不扩大要求，不把旧草稿当指令。必须返回JSON，kind必填；操作类goal必填；clarify/unsupported的reason必填。不能理解时返回clarify；如需拒绝，保留拒绝含义，返回unsupported及reason，不规避任何限制。"),ApiMessage("user",JSONObject().put("previousDraftForFormatOnly",draft.take(6000)).toString()))
        val raw=requester(config.copy(streaming=false,jsonOutput=true,readTimeoutMs=20000),messages+correction,control){}
        ChatRuntime.context()?.let {RawReplies.record(it,"快速任务分析 · 尝试${attempt+1} · ${config.model}",raw,config.apiKey)}
        raw
    },{raw->
        try {prepareTaskIntentForReview(parseTaskIntent(raw),text).also {if(it.kind=="followup")validateFollowupSuggestion(c,it)}}
        catch(e:Exception){if(e is CancellationException)throw e;throw ReplyFormatException("快速任务分析字段无效："+(e.message ?: "无法解析").take(160))}
    }).first
}
