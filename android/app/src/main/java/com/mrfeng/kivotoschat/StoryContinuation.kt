package com.mrfeng.kivotoschat

internal fun storyOverlap(candidate:String,previous:String):Double {
    fun normalized(s:String)=s.filter{it.isLetterOrDigit()}.lowercase()
    val a=normalized(candidate);val b=normalized(previous)
    if(a.isEmpty()||b.isEmpty())return 0.0
    if(a==b)return 1.0
    if(a.length<40||b.length<40)return 0.0
    val left=a.windowed(8).toSet();val right=b.windowed(8).toSet()
    return left.intersect(right).size.toDouble()/minOf(left.size,right.size).coerceAtLeast(1)
}
internal fun repeatedStory(text:String,c:Conversation)=c.messages.filter{!it.mine&&it.mode=="story"&&it.status !in setOf("withdrawn","streaming","queued")}.takeLast(4).any{storyOverlap(text,it.text)>=0.68}
internal fun storyContinuationInstruction(c:Conversation, includeDialogue:Boolean=false):String {
    val last=c.messages.lastOrNull{!it.mine&&it.mode=="story"&&it.status !in setOf("withdrawn","streaming","queued")}?.text.orEmpty()
    if (includeDialogue) return LINKED_STORY_GUIDANCE + " 顺着最近的进展写接下来新发生的一小段，给用户留出回应位置。"
    return "从最新一段的最后一个动作或对话之后向前推进，只写接下来新发生的事。不要重述上一段、重复开场、重新返回已到达的地点或反复整理相同文件。每次加入一个符合当前情境的小变化或具体行动，给用户留出回应位置。保持人物性格与地点连续，不替用户决定重要行为。\n最新段落结尾（承接它，不要改写它）："+last.takeLast(1200)
}

internal fun prepareStoryCorrection(j:org.json.JSONObject,text:String,c:Conversation,
    repairReason: String = "这份草稿重复了刚刚的剧情，请舍弃它。"):Boolean {
    if(j.optString("kind")!="advance"||j.optInt("storyRepairs")!=0)return false
    j.put("storyRepairs",1).put("rejectedStory",text).put("remoteId",java.util.UUID.randomUUID().toString()).put("attempted",false).put("state","new").put("nextCheck",0)
    j.remove("raw");j.remove("body")
    j.getJSONArray("messages").put(org.json.JSONObject().put("role","assistant").put("content",text)).put(org.json.JSONObject().put("role","user").put("content",repairReason+storyContinuationInstruction(c, j.optBoolean("linkedHistory"))+"直接写下一件新发生的小事，不复述这段草稿。"))
    return true
}
