package com.mrfeng.kivotoschat

internal data class PhoneHandoff(val rows:List<ChatMessage>,val stamp:String,val hasPlans:Boolean=false) {
    fun stale(route:StageRoute?,shownAt:Long):Boolean {
        if(route==null)return false
        return route.phoneStamp?.let{it!=stamp} ?: (hasPlans || rows.any{it.time>shownAt})
    }
}

private val phonePlanWords=Regex("改到|改在|改约|换到|换个地方|改成|推迟|提前到|延期|取消|不去了|不用来了|约好|约在|碰头|会合|汇合|见面|等你|等您|到门口|到了|带过来|带过去|说定|instead|reschedul|cancel|meet",RegexOption.IGNORE_CASE)
internal const val PHONE_HANDOFF_GUIDANCE="手机记录是双方当时说过的话。按时间理解约定和后来的更改；提议要看对方有没有答应，取消后不继续赴旧约。答应出发和实际到场是两件事。只让收信人知道私聊内容，现场人物按当时所见接话。"

internal fun phoneHandoff(room:Conversation,enabled:Boolean):PhoneHandoff {
    if(!enabled)return PhoneHandoff(emptyList(),"off")
    val phone=roomSceneHistory(room.messages,"story").filter{m->m.mode=="dialogue" && m.status in setOf("complete","proactive","scene-phone") &&
        !m.taskPending && m.stickerId.isBlank() && m.text.isNotBlank() && m.text!="[图片]" && m.text!="[表情]"}
        .sortedWith(compareBy<ChatMessage>{it.time}.thenBy{it.id})
    val selected=linkedMapOf<String,ChatMessage>()
    fun keep(m:ChatMessage?){if(m!=null)selected[m.id]=m}
    phone.takeLast(4).forEach(::keep)
    val indexed=phone.withIndex()
    val recentPlans=indexed.asSequence().drop((phone.size-80).coerceAtLeast(0)).filter{phonePlanWords.containsMatchIn(it.value.text)}.toList().takeLast(2)
    val bookmarks=phone.indices.reversed().asSequence().filter{phone[it].favorite}.take(2).map{IndexedValue(it,phone[it])}.toList()
    for((i,m) in (recentPlans+bookmarks).distinctBy{it.index}){
        keep(m)
        val response=phone.getOrNull(i+1)
        if(response!=null && response.mine!=m.mine && (response.replyToId==m.id || response.replyToId.isBlank() && response.time-m.time<=30L*60*1000))keep(response)
    }
    val rows=selected.values.sortedWith(compareBy<ChatMessage>{it.time}.thenBy{it.id})
    // Same UTF-16 hash on Android and Windows, used only to compare local script inputs.
    val key=rows.joinToString("\n"){listOf(it.id,it.time,if(it.mine)1 else 0,it.text).joinToString("|")}
    return PhoneHandoff(rows,"p"+key.hashCode().toUInt().toString(16))
}
