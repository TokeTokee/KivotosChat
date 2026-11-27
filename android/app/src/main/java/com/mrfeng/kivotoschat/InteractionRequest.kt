package com.mrfeng.kivotoschat

/** Request structured text without provider-side JSON whitespace substitution. */
internal fun interactionApiConfig(config:ApiConfig,beats:Int)=config.copy(streaming=false,jsonOutput=false,disableThinking=true,readTimeoutMs=180000,responseTokens=interactionResponseTokens(beats))
internal fun interactionRequestMessages(messages:List<ApiMessage>,emptyRetries:Int):List<ApiMessage> {
    if(emptyRetries==0)return messages
    return messages+ApiMessage("system","上一份请求已经结束，但没有可用正文。本次直接返回一个完整JSON对象，用events数组填写角色发言，speakerId必须来自名单，text放实际正文。可选元数据没有则省略。不要只输出空格，也不要输出推理过程；如不能回答，应保留正常的拒绝说明，不改写原意。")
}
