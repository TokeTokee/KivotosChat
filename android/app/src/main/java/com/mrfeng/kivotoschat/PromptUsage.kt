package com.mrfeng.kivotoschat

internal data class PromptUsage(val messages:Int,val byRole:Map<String,Int>,val estimatedTokens:Int){
    val characters get()=byRole.values.sum()
    fun detail()=byRole.entries.joinToString(" · "){(role,count)->
        (when(role){"system"->"系统";"assistant"->"角色";"user"->"用户";else->role})+" "+count+" 字符"
    }
}
internal data class PromptPreview(val memory:String,val messages:List<ApiMessage>,val issue:String?=null,val recall:List<MemoryRecallDecision> = emptyList())
internal fun promptUsage(messages:List<ApiMessage>):PromptUsage{
    val sizes=linkedMapOf<String,Int>()
    var ascii=0
    var other=0
    for(message in messages){
        val chars=message.content.codePointCount(0,message.content.length)
        val latin=message.content.count{it.code<128}
        ascii+=latin
        other+=chars-latin
        sizes[message.role]=(sizes[message.role] ?: 0)+chars
    }
    return PromptUsage(messages.size,sizes,(ascii+3)/4+other)
}
