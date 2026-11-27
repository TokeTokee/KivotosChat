package com.mrfeng.kivotoschat

/** Looking inside supplied material must not become a public-media search. */
internal fun localDocumentLookup(text:String):Boolean =
    !Regex("历史版本|快照|备份记录").containsMatchIn(text) &&
    Regex("里面|文中|文件中|附件中|这份文件|这份资料|这个文件|这段文本").containsMatchIn(text) &&
    Regex("找|查|检索|搜索|有没有|有没|是否包含").containsMatchIn(text) &&
    !Regex("(?:到|去|在)(?:网上|网络上|B站上|b站上)|上网(?:找|搜)").containsMatchIn(text)
internal fun localDocumentLookupTerm(text:String):String = if(localDocumentLookup(text))
    Regex("(?:关于|有关)[\\s：:]*([^，。；\\n]{1,40}?)(?:的)?(?:规则|条款|规定|要求|说明|内容)").find(text)?.groupValues?.get(1)?.trim()?.removeSuffix("的").orEmpty()
    else ""
internal fun allowAutomaticMediaWithAttachments(kind:String,files:List<ChatAttachment>,query:String):Boolean =
    kind !in setOf("image","video") || files.isEmpty() || Regex("(?:到|去|在)(?:网上|网络上|B站上|b站上)|上网(?:找|搜)").containsMatchIn(query)
internal fun hermesPendingStatus(record:org.json.JSONObject,observation:HermesTaskObservation?):String {
    val id=record.getJSONObject("body").optString("id").take(8)
    val state=observation?.takeIf{it.id==record.getJSONObject("body").optString("id")}?.state
    val label=when {
        record.optBoolean("deliveryBlocked")->"正文显示未完成，请核对已收到的原回复"
        record.optString("receivedOutput").isNotBlank()||state=="completed"->"正文已收到，正在核对并放回原会话"
        state=="queued"->"已排队，等待主电脑领取"
        state in setOf("failed","cancelled","expired","interrupted")->"原任务${hermesStateLabel(state!!)}，请核对详情"
        state in setOf("unavailable","unknown")->"连接或结果未确认，正在只读核对"
        !record.optBoolean("attempted")->"请求已保存，尚未确认提交"
        else->"等待Hermes原回复，正在自动核对"
    }
    return "$label · $id"
}
