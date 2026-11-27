package com.mrfeng.kivotoschat

import java.net.URI

// Preserve provider-specific paths; never silently insert /v1 into custom routes.
internal fun completionEndpoint(value: String): String {
    val uri = try { URI(value.trim()) } catch (_: Exception) {
        throw IllegalArgumentException("接口地址格式不正确。")
    }
    require(uri.scheme.equals("https", true) && !uri.host.isNullOrBlank()) { "请填写完整的 HTTPS 接口地址。" }
    require(uri.userInfo == null && uri.rawQuery == null && uri.rawFragment == null) { "接口地址不能带用户名、查询参数或片段。" }
    val path = (uri.rawPath ?: "").trimEnd('/')
    val suffix = when {
        path.endsWith("/chat/completions") -> path
        path.endsWith("/models") -> path.removeSuffix("/models") + "/chat/completions"
        path.isEmpty() && !uri.host.equals("api.deepseek.com", true) -> "/v1/chat/completions"
        else -> "$path/chat/completions"
    }
    return "https://${uri.rawAuthority}$suffix"
}

data class ApiMessage(val role: String, val content: String, @Transient val promptSections:List<Pair<String,String>>?=null, @Transient val cardPromptSource:String?=null)

// Recent history is a bounded context, not yet long-term memory.
internal fun recentContext(messages: List<ApiMessage>, maxChars: Int = 16000): List<ApiMessage> {
    require(maxChars > 0)
    val chosen = mutableListOf<ApiMessage>()
    var size = 0
    for (m in messages.asReversed()) {
        if (chosen.isEmpty() && m.content.length > maxChars) {
            throw IllegalArgumentException("这条消息太长，请拆分后发送（当前上下文预算 $maxChars 字符）。")
        }
        if (size + m.content.length > maxChars || chosen.size >= 40) break
        chosen.add(m); size += m.content.length
    }
    val chronological=chosen.asReversed()
    val firstUser=chronological.indexOfFirst { it.role=="user" }.let { if(it<0)chronological.size else it }
    return chronological.filterIndexed { index,message -> index>=firstUser || message.role=="system" }
}


