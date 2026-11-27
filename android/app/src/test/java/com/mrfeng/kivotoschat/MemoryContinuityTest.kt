package com.mrfeng.kivotoschat
import org.json.JSONObject
import org.json.JSONArray
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class MemoryContinuityTest {
    private val people=listOf(GroupMember("a","阿罗娜（Arona）",""),GroupMember("p","普拉娜（Plana）",""))
    private fun user(id:String,text:String,mode:String="dialogue")=ChatMessage(id=id,text=text,mine=true,time=100,mode=mode)
    private fun voice(id:String,person:String="p",text:String="老师，我愿意。不是因为其他角色已经答应。")=ChatMessage(id=id,text=text,mine=false,time=200,mode="dialogue",speakerId=person,speaker=people.first{it.id==person}.name)
    private fun chat()=configureMemoryLearning(Conversation(id="g",name="什亭之匣",persona="",mode="dialogue",members=people),true,4,true)
    private fun proposal()=chat().copy(messages=listOf(user("u","普拉娜，请和我结婚吧"),voice("p-reply"),voice("a-reply","a","我们都听到了。")))
    @Test fun screenshotAgreementHasBothOriginalSourcesAndOnlyCorrectParticipant(){
        val c=learnLocalContinuity(proposal());val m=c.memories.single()
        assertEquals(listOf("p"),m.subjects);assertEquals(listOf("u","p-reply"),m.sourceIds);assertEquals("role-relation",m.autoKind);assertTrue(m.text.contains("伴侣"));assertTrue(m.text.contains("普拉娜"));assertTrue(automaticProofCurrent(c,m));assertTrue(c.pendingMemories.isEmpty())
    }
    @Test fun anotherRoleCannotAcceptOnHerBehalf(){val c=proposal().copy(messages=listOf(user("u","普拉娜，请和我结婚吧"),voice("a","a","我愿意。")));assertTrue(learnLocalContinuity(c).memories.isEmpty())}
    @Test fun proposalAloneIsNotACompletedAgreement(){assertTrue(learnLocalContinuity(chat().copy(messages=listOf(user("u","普拉娜，请和我结婚吧")))).memories.isEmpty())}
    @Test fun assistantAloneCannotInventAnAgreement(){assertTrue(learnLocalContinuity(chat().copy(messages=listOf(voice("p")))).memories.isEmpty())}
    @Test fun conditionalQuotationRefusalAndListeningAreNotConsent(){for(text in listOf("如果你再问，我愿意。","我不愿意。","我无法确认这段关系。","我愿意听你说。")){assertTrue(learnLocalContinuity(proposal().copy(messages=listOf(user("u","普拉娜，请和我结婚吧"),voice("p",text=text)))).memories.isEmpty())}}
    @Test fun hypotheticalsAndQuotedRequestsAreNotProposals(){for(text in listOf("假如我对普拉娜说请和我结婚会怎样","普拉娜说“和我结婚”是什么意思")){assertTrue(learnLocalContinuity(chat().copy(messages=listOf(user("u",text),voice("p")))).memories.isEmpty())}}
    @Test fun groupPluralProposalRequiresEachPersonsOwnAcceptance(){val c=chat().copy(messages=listOf(user("u","你们两位请和我结婚吧"),voice("p"),voice("a","a","我也愿意。")));assertEquals(setOf("p","a"),learnLocalContinuity(c).memories.flatMap{it.subjects}.toSet())}
    @Test fun interruptedReplyDoesNotBecomeProof(){val c=proposal().copy(messages=listOf(user("u","普拉娜，请和我结婚吧"),voice("p").copy(status="interrupted")));assertTrue(learnLocalContinuity(c).memories.isEmpty())}
    @Test fun newUserTurnStopsOldPairing(){val c=proposal().copy(messages=listOf(user("u","普拉娜，请和我结婚吧"),user("next","你愿意帮忙看文档吗"),voice("p")));assertTrue(learnLocalContinuity(c).memories.isEmpty())}
    @Test fun relationshipIsRecalledForOrdinaryGreetingsAndAfterHistoryCompaction(){val c=learnLocalContinuity(proposal()).copy(autoCompact=true,automaticSummary="无关摘要",summaryThroughId="a-reply");assertEquals(1,selectRoleMemories(c,"早上好").size);assertTrue(compactHistory(c).isEmpty())}
    @Test fun missingOrChangedOriginalProofStopsRecall(){val c=learnLocalContinuity(proposal());assertTrue(selectRoleMemories(c.copy(messages=c.messages.filterNot{it.id=="p-reply"}),"结婚").isEmpty());assertTrue(selectRoleMemories(c.copy(messages=c.messages.map{if(it.id=="p-reply")it.copy(text="我不愿意。")else it}),"结婚").isEmpty())}
    @Test fun repeatedScanDoesNotDuplicateAndDisabledEntryStaysDisabled(){val c=learnLocalContinuity(proposal());assertEquals(c.memories,learnLocalContinuity(c).memories);val off=c.copy(memories=c.memories.map{it.copy(enabled=false)});assertFalse(learnLocalContinuity(off).memories.single().enabled);assertTrue(selectRoleMemories(off,"结婚").isEmpty())}
    @Test fun deletionAndIgnoreArePersistedAndDoNotResurrect(){val c=learnLocalContinuity(proposal());val gone=forgetLearnedMemory(c,c.memories.single().id);val restored=conversationsFromJson(conversationsToJson(listOf(gone))).single();assertTrue(learnLocalContinuity(restored).memories.isEmpty());val pending=learnLocalContinuity(proposal().copy(memoryLearning=proposal().memoryLearning.copy(autoSave=false)));val ignored=dismissLearnedCandidate(pending,pending.pendingMemories.single().memory.id);assertTrue(learnLocalContinuity(ignored).pendingMemories.isEmpty())}
    @Test fun candidateOnlyModeRemainsAvailable(){val c=proposal().copy(memoryLearning=proposal().memoryLearning.copy(autoSave=false));val result=learnLocalContinuity(c);assertTrue(result.memories.isEmpty());assertEquals(1,result.pendingMemories.size);assertTrue(candidateEvidenceCurrent(result,result.pendingMemories.single()))}
    @Test fun automaticallySavedRelationsSurviveSerializationAndBackupRemapping(){val c=learnLocalContinuity(proposal());assertEquals(c,conversationsFromJson(conversationsToJson(listOf(c))).single());val restored=restoreCopies(listOf(c),emptyMap()).single();assertEquals(c.memoryLearning.enabled,restored.memoryLearning.enabled);assertNotEquals(c.memories.single().subjects,restored.memories.single().subjects);assertTrue(automaticProofCurrent(restored,restored.memories.single()))}
    @Test fun memberRenameDoesNotEraseHistoricalProof(){val c=learnLocalContinuity(proposal());val renamed=c.copy(members=c.members.map{if(it.id=="p")it.copy(name="新名字")else it});assertTrue(automaticProofCurrent(renamed,renamed.memories.single()))}
    @Test fun explicitPreferenceAndAddressSaveImmediatelyFromExactWords(){val c=chat().copy(messages=listOf(user("u","我不吃肥肉"),user("v","以后叫我老师")));val result=learnLocalContinuity(c);assertEquals(2,result.memories.size);assertTrue(result.memories.all{it.autoKind=="explicit"&&it.autoEvidence.size==1});assertTrue(result.memories.any{it.text.contains("我不吃肥肉")})}
    @Test fun questionHypotheticalCredentialAndAssistantPreferenceNeverAutosave(){for(text in listOf("我喜欢咖啡吗？","如果我喜欢咖啡","他说我喜欢咖啡","我喜欢密码123456789")){assertTrue(learnLocalContinuity(chat().copy(messages=listOf(user("u",text)))).memories.isEmpty())};assertTrue(learnLocalContinuity(chat().copy(messages=listOf(voice("p",text="我喜欢咖啡")))).memories.isEmpty())}
    @Test fun conflictingNewPreferenceIsQueuedInsteadOfOverwriting(){val c=learnLocalContinuity(chat().copy(messages=listOf(user("u","我喜欢咖啡"))));val result=learnLocalContinuity(c.copy(messages=c.messages+user("v","我不喜欢咖啡")));assertEquals(c.memories,result.memories);assertEquals(1,result.pendingMemories.size)}
    @Test fun explicitRelationshipChangeWaitsForReviewAndOldAgreementDoesNotReappear(){
        val c=learnLocalContinuity(proposal());val changed=learnLocalContinuity(c.copy(messages=c.messages+user("change","普拉娜，我们分手吧")))
        assertEquals(c.memories,changed.memories);val candidate=changed.pendingMemories.single()
        val approved=confirmMemoryCandidate(changed,candidate.memory.id,candidate.memory.copy(id=c.memories.single().id))
        assertTrue(approved.memories.single().text.contains("结束"));assertTrue(learnLocalContinuity(approved).pendingMemories.isEmpty())
    }
    @Test fun oneRoleCorrectionDoesNotChangeOtherRole(){val c=chat().copy(messages=listOf(user("u","你们两位请和我结婚吧"),voice("p"),voice("a","a","我愿意。")));val known=learnLocalContinuity(c);val change=learnLocalContinuity(known.copy(messages=known.messages+user("x","普拉娜，我们分手吧")));assertEquals(2,change.memories.size);assertEquals(listOf("p"),change.pendingMemories.single().memory.subjects)}
    @Test fun existingManualFactStillRequiresReviewBeforeOverlapChange(){val c=chat().copy(memories=listOf(MemoryEntry(topic="饮品偏好",text="用户不喝咖啡",origin="manual")),messages=listOf(user("u","我喜欢咖啡")));val result=learnLocalContinuity(c);assertEquals(c.memories,result.memories);assertEquals(1,result.pendingMemories.size)}
    @Test fun storyPreferenceKeepsOriginalWordingAndOrigin(){val c=chat().copy(mode="story",messages=listOf(user("u","我喜欢咖啡","story")));val m=learnLocalContinuity(c).memories.single();assertEquals("story",m.origin);assertEquals("用户原话：我喜欢咖啡",m.text);assertEquals(m,memoriesFromJson(memoriesToJson(listOf(m.copy(text="在虚构剧情中，用户原话：我喜欢咖啡")))).single())}
    @Test fun oldChatRepairWorksWhileNormalAutoLearningIsDisabled(){val c=proposal().copy(memoryLearning=MemoryLearning(enabled=false));assertTrue(learnLocalContinuity(c).memories.isEmpty());assertEquals(1,learnLocalContinuity(c,2000,true).memories.size)}
    @Test fun missingFieldRecoveryMakesOneStructuredBoundedRequest()=runBlocking{
        val c=chat().copy(messages=(1..4).map{user("u$it","这是一条普通消息")});val p=planMemoryLearning(c)!!;var calls=0
        val request:ReplyRequest={cfg,messages,_,_->calls++;assertTrue(cfg.jsonOutput);assertFalse(cfg.streaming);assertEquals(15000,cfg.readTimeoutMs);assertTrue(messages.first().content.contains("不可省略"));"{\"memories\":[]}"}
        assertTrue(recoverAutomaticMemories(ApiConfig(),c,p,ReplyControl(),request).candidates.isEmpty());assertEquals(1,calls)
    }
    @Test fun invalidRecoveryRetainsUncheckedSourcesAndThrottlesFutureRecovery(){val c=chat().copy(messages=(1..4).map{user("u$it","普通消息")});val p=planMemoryLearning(c)!!;val result=finishMemoryLearning(c,p,null,"memory-recovery-incomplete",now=1000,recoveryAt=999);assertEquals(999,result.memoryLearning.recoveryAt);assertNotNull(planMemoryLearning(result));assertEquals("",result.memoryLearning.dialogueThrough)}
}
