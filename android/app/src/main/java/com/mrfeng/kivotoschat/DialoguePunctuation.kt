package com.mrfeng.kivotoschat

/** Punctuation alone is not evidence of role-play narration. */
internal fun dialogueHasStageDirection(text:String):Boolean {
    if(Regex("(?m)^\\s*旁白[：:]").containsMatchIn(text))return true
    val action=Regex("^(?:(?:她|他|我|阿罗娜|普拉娜)?(?:轻轻|微微|缓缓|悄悄|温柔地|开心地|笑着|一边)*)?(?:微笑|点头|摇头|推开门|推门|走近|靠近|抱住|拥抱|摸头|抬头|低头|眨眼|挥手|叹气|脸红|坐下|起身|转身|笑了|笑着|轻笑|smiles?|nods?|hugs?)(?:[，,。！! ].*)?$",RegexOption.IGNORE_CASE)
    val spans=Regex("[（(]([^）)\\r\\n]{1,160})[）)]|(?<!\\*)\\*([^*\\r\\n]{1,160})\\*(?!\\*)|＊([^＊\\r\\n]{1,160})＊")
    return spans.findAll(text).any{m->
        val body=m.groupValues.drop(1).firstOrNull{it.isNotEmpty()}?.trim().orEmpty()
        body=="旁白" || body=="动作" || body.startsWith("旁白：") || body.startsWith("旁白:") || body.startsWith("动作：") || body.startsWith("动作:") || action.matches(body)
    }
}
internal fun mayRecoverPunctuationBlockedReply(c:Conversation,record:org.json.JSONObject,source:String):Boolean {
    if(c.mode!="dialogue" || record.optString("mode","dialogue")!="dialogue" || !recoverableHermesReply(c,record,source) || !record.optBoolean("deliveryBlocked") || record.optBoolean("punctuationRecoveryAttempted"))return false
    if(!record.optString("deliveryError").contains("回复仍包含动作或旁白"))return false
    val raw=record.optString("receivedOutput");if(raw.isBlank())return false
    return runCatching{
        if(c.members.isEmpty())parseDialogueReply(raw) else parseGroupReply(raw,c.members,1,c.members.size)
    }.isSuccess
}
