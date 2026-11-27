package com.mrfeng.kivotoschat

// Metadata only: preserve a user's decision even if a model later changes a summary or quote.
internal data class MemorySourceBlock(val messageId:String,val subjects:List<String> = emptyList())
internal fun memorySourceBlocks(m:MemoryEntry)=m.sourceIds.map {MemorySourceBlock(it,m.subjects.sorted())}
internal fun memorySourceBlocked(c:Conversation,m:MemoryEntry)=memorySourceBlocks(m).any {it in c.memoryLearning.blockedSources}
internal fun suppressMemorySources(c:Conversation,m:MemoryEntry):Conversation {
    val blocks=(c.memoryLearning.blockedSources+memorySourceBlocks(m)).distinct().takeLast(4000)
    val next=c.copy(memoryLearning=c.memoryLearning.copy(blockedSources=blocks))
    return next.copy(pendingMemories=next.pendingMemories.filterNot {memorySourceBlocked(next,it.memory)})
}
internal fun pendingMemoryConflicts(c:Conversation):Set<String> = c.pendingMemories.filter {
    candidateEvidenceCurrent(c,it) && (c.rolePreferences.memoryScope=="all" || normalizeMemoryOrigin(it.memory.origin)=="manual" || normalizeMemoryOrigin(it.memory.origin)==normalizeMode(c.mode))
}
    .flatMap {memoryConflicts(c,it.memory).map {memory->memory.id}}.toSet()

internal fun revisedMemoryConversation(c:Conversation,value:MemoryEntry):Conversation {
    val previous=c.memories.firstOrNull {it.id==value.id}
    require(previous==null || previous.updatedAt==value.updatedAt){"这条记忆已在后台更新，请重新打开后核对；输入内容未清空。"}
    val edited=previous!=null && (previous.text!=value.text || previous.topic!=value.topic || previous.origin!=value.origin)
    val manual=if(edited)value.copy(autoKind="",subjects=emptyList(),autoEvidence=emptyList(),sourceVersions=emptyList())else value
    val saved=c.copy(memories=upsertMemory(c.memories,manual.copy(updatedAt=System.currentTimeMillis())))
    return if(edited)suppressMemorySources(saved,previous!!)else saved
}
