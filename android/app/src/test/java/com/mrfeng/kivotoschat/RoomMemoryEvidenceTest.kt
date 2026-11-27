package com.mrfeng.kivotoschat

import org.junit.Assert.*
import org.junit.Test

class RoomMemoryEvidenceTest {
    private fun role()=Conversation(id="a",name="优香",persona="",mode="dialogue",memoryLearning=MemoryLearning(enabled=true,autoSave=true))
    private fun room()=Conversation(id="r",name="群聊",persona="",mode="dialogue",members=listOf(GroupMember("a","优香","")),interaction=InteractionSettings(kind="group",blendMemories=true))
    @Test fun withdrawnAutomaticMemoryIsExcludedFromRoomInputAfterReload() {
        val learned=learnLocalContinuity(role().copy(messages=listOf(ChatMessage(id="source",text="我喜欢咖啡",mine=true,mode="dialogue"))))
        assertEquals(1,learned.memories.size)
        val withdrawn=projectWithdrawals(listOf(learned),setOf("source"),emptySet()).single()
        val reloaded=conversationsFromJson(conversationsToJson(listOf(withdrawn))).single()
        assertTrue(selectRoleMemories(reloaded,"咖啡").isEmpty())
        assertEquals(0,roomMemoryInput(room(),listOf(reloaded,room())).selected)
    }
    @Test fun otherRoomsAlsoCheckProofWhileValidManualMemoriesKeepBothModes() {
        val original=learnLocalContinuity(room().copy(memoryLearning=MemoryLearning(enabled=true,autoSave=true),messages=listOf(ChatMessage(id="old",text="我喜欢咖啡",mine=true,mode="dialogue"))))
        val withdrawn=projectWithdrawals(listOf(original),setOf("old"),emptySet()).single()
        val target=room().copy(id="target")
        assertEquals(0,roomMemoryInput(target,listOf(role(),withdrawn,target)).selected)
        val valid=role().copy(memories=listOf(MemoryEntry(topic="对话习惯",text="喜欢茶",origin="dialogue"),MemoryEntry(topic="剧情经历",text="虚构旅行",origin="story"),MemoryEntry(topic="手动资料",text="喜欢音乐",origin="manual")))
        assertEquals(3,roomMemoryInput(target,listOf(valid,target)).selected)
    }
}
