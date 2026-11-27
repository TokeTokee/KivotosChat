package com.mrfeng.kivotoschat

import org.junit.Assert.*
import org.junit.Test

class MemoryReliabilityTest {
    private fun base()=Conversation(id="role",name="角色",persona="",mode="dialogue",memoryLearning=MemoryLearning(enabled=true))
    private fun user(id:String,text:String)=ChatMessage(id=id,text=text,mine=true,mode="dialogue")
    private fun saved():Conversation=learnLocalContinuity(base().copy(messages=listOf(user("old","我喜欢喝咖啡"))))
    private fun paraphrase(c:Conversation,topic:String="日常口味")=MemoryCandidate(MemoryEntry(id="alternative",topic=topic,text="用户偏好咖啡",sourceIds=listOf("old"),origin="dialogue"),listOf(MemoryEvidence("old","喜欢喝咖啡")))
    @Test fun forgottenSourceCannotReappearThroughAParaphrasedCandidate(){
        val c=saved();assertEquals(1,c.memories.size)
        val pending=c.copy(pendingMemories=listOf(paraphrase(c)))
        val forgotten=forgetLearnedMemory(pending,c.memories.single().id)
        assertTrue(forgotten.memories.isEmpty());assertTrue(forgotten.pendingMemories.isEmpty())
        assertFalse(candidateEvidenceCurrent(forgotten,paraphrase(c)))
        assertTrue(applyLearnedCandidates(forgotten,listOf(paraphrase(c))).pendingMemories.isEmpty())
        assertTrue(learnLocalContinuity(forgotten).memories.isEmpty())
    }
    @Test fun correctionProtectsTheReplacementFromOldChatExtraction(){
        val c=saved();val original=c.memories.single()
        val changed=revisedMemoryConversation(c,original.copy(text="用户现在只喝茶",topic="饮品"))
        assertEquals("用户现在只喝茶",changed.memories.single().text)
        val scanned=applyLearnedCandidates(learnLocalContinuity(changed),listOf(paraphrase(c)))
        assertEquals(1,scanned.memories.size);assertTrue(scanned.pendingMemories.isEmpty())
    }
    @Test fun aNewUserMessageCanBeLearnedAgainAfterForgetting(){
        val c=saved();val forgotten=forgetLearnedMemory(c,c.memories.single().id)
        val next=learnLocalContinuity(forgotten.copy(messages=forgotten.messages+user("new","我喜欢喝咖啡")))
        assertEquals(listOf("new"),next.memories.single().sourceIds)
    }
    @Test fun unresolvedCorrectionDoesNotRecallTheOldStatement(){
        val c=saved();val pending=learnLocalContinuity(c.copy(messages=c.messages+user("correction","我不喜欢喝咖啡")))
        assertEquals(1,pending.pendingMemories.size)
        assertTrue(selectRoleMemories(pending,"想喝点什么").isEmpty())
        assertTrue(roleMemoryRecallPlan(pending,"咖啡").single().reason.contains("待审核"))
        val candidate=pending.pendingMemories.single()
        val approved=confirmMemoryCandidate(pending,candidate.memory.id,candidate.memory.copy(id=c.memories.single().id))
        assertTrue(selectRoleMemories(approved,"咖啡").single().text.contains("不喜欢"))
        assertTrue(learnLocalContinuity(approved).pendingMemories.isEmpty())
    }
    @Test fun ignoringAConflictAllowsTheStillSavedMemoryAgain(){
        val c=saved();val pending=learnLocalContinuity(c.copy(messages=c.messages+user("correction","我不喜欢喝咖啡")))
        val ignored=dismissLearnedCandidate(pending,pending.pendingMemories.single().memory.id)
        assertTrue(selectRoleMemories(ignored,"咖啡").single().text.contains("我喜欢"))
    }
    @Test fun sourceBlocksSurviveJsonAndBackupAndDoNotLeakAcrossRoles(){
        val c=saved();val forgotten=forgetLearnedMemory(c,c.memories.single().id)
        val json=conversationsToJson(listOf(forgotten));val restored=conversationsFromJson(json).single()
        assertEquals(forgotten.memoryLearning.blockedSources,restored.memoryLearning.blockedSources)
        val copy=restoreCopies(listOf(forgotten),emptyMap()).single()
        assertTrue(learnLocalContinuity(copy,explicit=true).memories.isEmpty())
        assertFalse(candidateEvidenceCurrent(restored,paraphrase(c)))
        assertTrue(candidateEvidenceCurrent(c,paraphrase(c)))
    }
    @Test fun forgettingOneGroupMemberDoesNotBlockAnotherMembersProof(){
        val m=MemoryEntry(topic="约定",text="事实",sourceIds=listOf("user","reply"),subjects=listOf("p"))
        val c=suppressMemorySources(base(),m)
        assertTrue(memorySourceBlocked(c,m));assertFalse(memorySourceBlocked(c,m.copy(subjects=listOf("a"))))
        val group=c.copy(members=listOf(GroupMember("p","普拉娜","")))
        val restored=restoreCopies(listOf(group),emptyMap()).single()
        assertEquals(listOf(restored.members.single().id),restored.memoryLearning.blockedSources.first().subjects)
    }
    @Test fun staleEditorCannotOverwriteANewerSavedEntry(){
        val c=saved();val old=c.memories.single()
        try{revisedMemoryConversation(c.copy(memories=listOf(old.copy(updatedAt=old.updatedAt+1))),old.copy(text="旧草稿"));fail()}catch(_:IllegalArgumentException){}
    }
    @Test fun oldBackupsWithoutBlocksContinueToLoad(){
        val data=conversationsToJson(listOf(base()));data.getJSONObject(0).getJSONObject("memoryLearning").remove("blockedSources")
        assertTrue(conversationsFromJson(data).single().memoryLearning.blockedSources.isEmpty())
    }
    @Test fun storyCandidateDoesNotHideDialogueMemoryUnderCurrentModePolicy(){
        val c=saved().copy(rolePreferences=saved().rolePreferences.copy(memoryScope="current"))
        val story=user("story","我不喜欢喝咖啡").copy(mode="story")
        val candidate=MemoryCandidate(MemoryEntry(topic=c.memories.single().topic,text="剧情中不喜欢咖啡",origin="story",sourceIds=listOf(story.id)),listOf(MemoryEvidence(story.id,story.text)))
        val pending=c.copy(messages=c.messages+story,pendingMemories=listOf(candidate))
        assertTrue(candidateEvidenceCurrent(pending,candidate));assertEquals(1,selectRoleMemories(pending,"咖啡").size)
    }
}
