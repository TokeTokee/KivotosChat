package com.mrfeng.kivotoschat

internal data class StageAppearance(
    val roomId:String, val room:String, val message:ChatMessage, val frame:StageFrame, val answer:String
){
    fun excerpt():String = buildString {
        append("在").append(frame.place).append("，")
        if(answer.isNotEmpty()) append("老师：「").append(stageQuotePrefix(answer,120)).append("」；")
        append(frame.speaker).append("：「").append(stageQuotePrefix(frame.line,180)).append("」")
    }
}

// Read delivered lines by stable speaker ID. The original room owns the evidence,
// so edits, revocations and restoring an old world do not leave orphaned copies.
internal fun stageAppearances(all:List<Conversation>,actor:Conversation):List<StageAppearance>{
    if(actor.temporary || !relationshipRole(actor) || !actor.memoryLearning.enabled || !actor.memoryLearning.autoSave)return emptyList()
    val uniqueName=all.count { it.worldline.id==actor.worldline.id && relationshipRole(it) && it.name==actor.name }==1
    fun spoke(message:ChatMessage):Boolean {
        if(message.speakerId.isNotBlank())return message.speakerId==actor.id
        return uniqueName && message.stage?.speaker==actor.name && (message.speaker.isBlank() || message.speaker==actor.name)
    }
    return buildList {
        for(room in all){
            if(room.id==actor.id || room.worldline.id!=actor.worldline.id || room.temporary || !room.allowRoleLookup || !relationshipRole(room))continue
            val spoken=room.messages.filter{m->m.stage!=null && spoke(m) && !m.mine && m.mode=="story" && m.status=="complete" && !m.taskPending}
            if(spoken.isEmpty())continue
            val links=spoken.mapNotNull{it.replyToId.takeIf(String::isNotBlank)}.toSet()
            val answers=if(links.isEmpty())emptyMap() else room.messages.filter{it.id in links && it.mine && it.mode=="story" && it.status=="complete" && !it.taskPending}.associateBy{it.id}
            for(msg in spoken){
                val frame=msg.stage ?: continue
                if(frame.line.isBlank() || !msg.text.contains(frame.line) || frame.onStage?.contains(frame.speaker)==false)continue
                add(StageAppearance(room.id,room.name,msg,frame,answers[msg.replyToId]?.takeIf{it.time<=msg.time}?.text.orEmpty()))
            }
        }
    }.sortedByDescending{it.message.time}
}

internal fun guestStageReference(all:List<Conversation>,actor:Conversation,query:String):String{
    if(actor.mode!="story" && actor.rolePreferences.memoryScope=="current")return ""
    val appearances=stageAppearances(all,actor)
    if(appearances.isEmpty())return ""
    val memories=appearances.map { row->MemoryEntry(id=row.roomId+":"+row.message.id,topic=row.frame.place,text=row.excerpt(),
        keywords=listOf(row.frame.place),origin="story",updatedAt=row.message.time) }
    val selected=recallMemoryPlan(memories,query.takeLast(1200),780,2,actor.compactMemory).filter{it.selected}
    return if(selected.isEmpty())"" else selected.joinToString("\n",prefix="\n曾在其他会话亲口说过的台词：\n"){it.promptText}
}
