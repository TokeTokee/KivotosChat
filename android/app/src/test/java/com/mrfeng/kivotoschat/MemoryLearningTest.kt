package com.mrfeng.kivotoschat

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import org.junit.Assert.*

class MemoryLearningTest {
    private fun message(id:String,text:String="我喜欢无糖乌龙茶",mode:String="dialogue",mine:Boolean=true,status:String="complete")=ChatMessage(id=id,text=text,mine=mine,mode=mode,status=status)
    private val base=Conversation(id="a",name="优香",persona="",mode="dialogue")
    private fun active()=configureMemoryLearning(base,true,4,autoSave=false)
    private fun ready()=active().copy(messages=(1..4).map {message("u$it")})
    private fun raw(source:String="u4",quote:String="我喜欢无糖乌龙茶",text:String="用户喜欢无糖乌龙茶")=JSONObject().put("message","老师，我明白了。")
        .put("memories",JSONArray().put(JSONObject().put("topic","饮品偏好").put("text",text).put("keywords",JSONArray(listOf("乌龙茶")))
            .put("evidence",JSONArray().put(JSONObject().put("messageId",source).put("quote",quote)))))
    private fun candidate(c:Conversation=ready()):MemoryCandidate=parseAutomaticMemories(raw(),planMemoryLearning(c)!!)!!.candidates.single()
    private fun rejected(block:()->Unit){try{block();fail("invalid operation accepted")}catch(_:Exception){}}

    @Test fun oldDataDefaultsOnAndPendingCandidatesSurviveSerialization() {
        val c=ready().copy(pendingMemories=listOf(candidate()))
        assertEquals(c,conversationsFromJson(conversationsToJson(listOf(c))).single())
        val old=conversationsToJson(listOf(base));old.getJSONObject(0).remove("pendingMemories");old.getJSONObject(0).remove("memoryLearning")
        val loaded=conversationsFromJson(old).single()
        assertTrue(loaded.pendingMemories.isEmpty());assertTrue(loaded.memoryLearning.enabled)
    }
    @Test fun legacyDefaultsMigrateButOptOutAndReviewOnlySurvive() {
        fun legacy(s:MemoryLearning):MemoryLearning {
            val json=memoryLearningJson(s);json.remove("defaultsVersion")
            return memoryLearningFromConversation(JSONObject().put("memoryLearning",json))
        }
        assertTrue(legacy(MemoryLearning(enabled=false)).enabled)
        assertFalse(legacy(configureMemoryLearning(base,false,8).memoryLearning).enabled)
        assertFalse(legacy(MemoryLearning(autoSave=false)).autoSave)
        val off=MemoryLearning(enabled=false)
        assertEquals(off,memoryLearningFromConversation(JSONObject().put("memoryLearning",memoryLearningJson(off))))
    }
    @Test fun askingForPastFactsCanRecallWithoutKeywordOverlap() {
        val fact=MemoryEntry(topic="色彩",text="紫罗兰")
        assertTrue(selectMemories(listOf(fact),"天气怎样").isEmpty())
        assertEquals(fact,selectMemories(listOf(fact),"你还记得哪些事情？").single())
        assertTrue(selectMemories(listOf(fact.copy(enabled=false)),"你还记得哪些事情？").isEmpty())
    }
    @Test fun deliveredStageAndVerbatimUserFactReachRecallWithSources() {
        val frame=StageFrame("图书馆","library",base.name,"calm","","下次在书架旁集合。",emptyList(),listOf(base.name),true)
        val line=ChatMessage(id="played",text=frame.body(),mine=false,mode="story",speakerId=base.id,stage=frame)
        val c=base.copy(messages=listOf(line))
        val learned=learnPlayedScene(c,line)
        assertEquals(listOf("played"),selectRoleMemories(learned.copy(mode="story"),"图书馆").single().sourceIds)
        assertEquals(1,learnPlayedScene(learned,line).memories.size)
        assertTrue(learnPlayedScene(c,line.copy(speakerId="another")).memories.isEmpty())
        assertTrue(selectRoleMemories(learned.copy(messages=emptyList()),"图书馆").isEmpty())
        val src=message("user","我每周三去图书馆当志愿者。")
        val raw=MemoryCandidate(MemoryEntry(topic="固定活动",text="推测的信息",sourceIds=listOf(src.id),origin="dialogue"),listOf(MemoryEvidence(src.id,src.text)))
        val fact=applyLearnedCandidates(base.copy(messages=listOf(src)),listOf(raw)).memories.single()
        assertEquals(src.text,fact.text)
        val pages=promptPages("中😀文".repeat(800))
        assertEquals("中😀文".repeat(800),pages.joinToString(""))
        assertTrue(pages.all{!Character.isLowSurrogate(it.first()) && !Character.isHighSurrogate(it.last())})
    }
    @Test fun enablingStartsAfterCurrentHistoryAndCountsModesIndependently() {
        val historical=base.copy(memoryLearning=MemoryLearning(enabled=false),messages=listOf(message("old"),message("story-old",mode="story")))
        val enabled=configureMemoryLearning(historical,true,4)
        assertNull(planMemoryLearning(enabled))
        val current=enabled.copy(messages=enabled.messages+(1..4).map {message("new$it")})
        assertNotNull(planMemoryLearning(current))
        assertNull(planMemoryLearning(current.copy(mode="story")))
        assertEquals("old",current.memoryLearning.dialogueThrough)
        assertEquals("story-old",current.memoryLearning.storyThrough)
    }
    @Test fun syntheticAssistantInterruptedAndQueuedMessagesDoNotReachThreshold() {
        val c=active().copy(messages=listOf(message("one"),message("two",mine=false),message("three",status="context"),message("four",status="queued"),message("five",status="interrupted")))
        assertEquals(1,memoryLearningFreshSources(c).size);assertNull(planMemoryLearning(c))
        val response=raw(source="four")
        assertTrue(parseMemoryCandidates(response.toString(),c.messages).candidates.isEmpty())
    }
    @Test fun automaticPlanHasBoundedSourcesAndRemainingQueueSlots() {
        val many=ready().copy(messages=(1..40).map {message("u$it","字".repeat(4000))})
        val plan=planMemoryLearning(many)!!
        assertEquals(4,plan.sources.size);assertTrue(plan.sources.all {it.text.length==4000});assertEquals("u4",plan.sources.last().id)
        val pending=(1..11).map {candidate().let {c->c.copy(memory=c.memory.copy(id="c$it",topic="主题$it"))}}
        assertEquals(1,planMemoryLearning(ready().copy(pendingMemories=pending))!!.limit)
        assertNull(planMemoryLearning(ready().copy(pendingMemories=pending+candidate())))
    }
    @Test fun candidateGenerationNeverActivatesLongTermMemoryBeforeConfirmation() {
        val c=ready();val plan=planMemoryLearning(c)!!;val parsed=parseAutomaticMemories(raw(),plan)!!
        val updated=finishMemoryLearning(c,plan,parsed,now=100)
        assertEquals(1,updated.pendingMemories.size);assertTrue(updated.memories.isEmpty())
        assertTrue(selectRoleMemories(updated,"乌龙茶").isEmpty());assertTrue(updated.sharedEvents.isEmpty())
        assertEquals("u4",updated.memoryLearning.dialogueThrough);assertEquals(100L,updated.memoryLearning.checkedAt)
        assertNull(planMemoryLearning(updated))
    }
    @Test fun exactQuotesAndOwnerSourcesAreRequired() {
        val p=planMemoryLearning(ready())!!
        assertTrue(parseAutomaticMemories(raw(source="other-role"),p)!!.candidates.isEmpty())
        assertTrue(parseAutomaticMemories(raw(quote="伪造的说法"),p)!!.candidates.isEmpty())
        val invalid=candidate().copy(evidence=emptyList())
        assertFalse(candidateEvidenceCurrent(ready(),invalid))
        assertTrue(mergeMemoryCandidates(ready(),listOf(invalid)).pendingMemories.isEmpty())
    }
    @Test fun malformedOptionalMetadataDoesNotInvalidateOrdinaryDialogueText() {
        val c=ready();val p=planMemoryLearning(c)!!
        val data=JSONObject().put("message","老师，好的。").put("memories","invalid")
        assertEquals("老师，好的。",parseDialogueReply(data.toString()))
        rejected{parseAutomaticMemories(data,p)}
        val finished=finishMemoryLearning(c,p,null,"invalid-optional-memory",now=100)
        assertTrue(finished.pendingMemories.isEmpty());assertTrue(finished.memoryLearning.notice.contains("未跳过"))
        assertNotNull(planMemoryLearning(finished))
    }
    @Test fun omittedMetadataKeepsUncheckedSourcesAndValidEmptyArrayAdvances() {
        val c=ready();val p=planMemoryLearning(c)!!
        assertNull(parseAutomaticMemories(JSONObject().put("message","正常回复"),p))
        val updated=finishMemoryLearning(c,p,null,now=100)
        assertTrue(updated.memoryLearning.notice.contains("未返回"));assertNotNull(planMemoryLearning(updated))
        val new=updated.copy(messages=updated.messages+(5..8).map {message("u$it")})
        assertEquals((1..8).map{"u$it"},planMemoryLearning(new)!!.sources.map {it.id})
        assertNull(planMemoryLearning(finishMemoryLearning(c,p,CandidateResult(emptyList(),0),now=100)))
        assertEquals("",new.memoryLearning.storyThrough)
    }
    @Test fun changedSettingsOrSourceCannotCommitAStaleAutomaticPlan() {
        val c=ready();val p=planMemoryLearning(c)!!;val parsed=parseAutomaticMemories(raw(),p)
        val disabled=configureMemoryLearning(c,false,4)
        assertEquals(disabled,finishMemoryLearning(disabled,p,parsed))
        val altered=c.copy(messages=c.messages.filterNot {it.id=="u4"})
        assertEquals(altered,finishMemoryLearning(altered,p,parsed))
        assertEquals(c.copy(mode="story"),finishMemoryLearning(c.copy(mode="story"),p,parsed))
    }
    @Test fun duplicateFactsAreSkippedButChangedFactsRemainReviewable() {
        val c=ready();val first=candidate();val with=mergeMemoryCandidates(c,listOf(first,first))
        assertEquals(1,with.pendingMemories.size)
        val changed=first.copy(memory=first.memory.copy(id="changed",text="用户现在更喜欢另一种茶"))
        assertEquals(2,mergeMemoryCandidates(with,listOf(changed)).pendingMemories.size)
        assertTrue(mergeMemoryCandidates(c.copy(memories=listOf(first.memory)),listOf(first)).pendingMemories.isEmpty())
        assertTrue(c.memories.isEmpty())
    }
    @Test fun dialogueAndStoryFactsAreNotSilentlyDeduplicatedAsOneReality() {
        val original=candidate();val story=original.memory.copy(origin="story")
        val c=ready().copy(memories=listOf(story))
        assertEquals(1,mergeMemoryCandidates(c,listOf(original)).pendingMemories.size)
        assertEquals("dialogue",original.memory.origin)
    }
    @Test fun confirmationAtomicallyConsumesOnlySelectedCandidateAndCanReplaceOldFact() {
        val current=ready();val first=candidate();val second=first.copy(memory=first.memory.copy(id="second",topic="另一个主题"))
        val c=current.copy(pendingMemories=listOf(first,second))
        val saved=confirmMemoryCandidate(c,first.memory.id,first.memory)
        assertEquals(listOf(first.memory.copy(autoEvidence=first.evidence,sourceVersions=listOf(memorySourceVersion(current.messages.last().text)))),saved.memories);assertEquals(listOf(second),saved.pendingMemories)
        val forgotten=forgetLearnedMemory(saved,first.memory.id)
        assertTrue(mergeMemoryCandidates(forgotten,listOf(first.copy(memory=first.memory.copy(id="regenerated")))).pendingMemories.none{it.memory.id=="regenerated"})
        val dismissed=dismissLearnedCandidate(c,first.memory.id)
        assertTrue(mergeMemoryCandidates(dismissed,listOf(first.copy(memory=first.memory.copy(id="again")))).pendingMemories.none{it.memory.id=="again"})
        val old=first.memory.copy(id="old",text="旧的饮品偏好")
        val replacement=confirmMemoryCandidate(c.copy(memories=listOf(old)),first.memory.id,first.memory.copy(id="old"))
        assertEquals(1,replacement.memories.size);assertEquals(first.memory.text,replacement.memories.single().text)
        rejected{confirmMemoryCandidate(c,"gone",first.memory)}
    }
    @Test fun expiredProofCannotBeConfirmedButCanBeRetainedForHumanInspection() {
        val first=candidate();val c=ready().copy(messages=emptyList(),pendingMemories=listOf(first))
        assertFalse(candidateEvidenceCurrent(c,first));rejected{confirmMemoryCandidate(c,first.memory.id,first.memory)}
        assertEquals(c,conversationsFromJson(conversationsToJson(listOf(c))).single())
        assertTrue(c.memories.isEmpty())
    }
    @Test fun separateRoleQueuesDoNotBlockOrLeakToEachOther() {
        val one=ready().copy(pendingMemories=listOf(candidate()))
        val two=ready().copy(id="b",name="诺亚")
        val read=conversationsFromJson(conversationsToJson(listOf(one,two)))
        assertEquals(1,read[0].pendingMemories.size);assertTrue(read[1].pendingMemories.isEmpty())
        assertNotNull(planMemoryLearning(read[1]));assertFalse(cloudRolePayload(read[0],OutreachSettings(),true).getString("memories").contains(candidate().memory.text))
    }
    @Test fun backupRestoresPendingProofAndLearningPreference() {
        val c=ready().copy(pendingMemories=listOf(candidate()))
        val output=ByteArrayOutputStream()
        writeChatBackup(output,conversationsToJson(listOf(c)),emptyList(),JSONArray(),JSONObject(),image={null})
        val backup=readChatBackup(ByteArrayInputStream(output.toByteArray()))
        assertEquals(c.pendingMemories,backup.conversations.single().pendingMemories)
        val restored=restoreCopies(backup.conversations,emptyMap()).single()
        assertTrue(restored.memoryLearning.enabled);assertFalse(restored.memoryLearning.autoSave);assertEquals(1,restored.pendingMemories.size)
        assertFalse(restoreCopies(listOf(c.copy(memoryLearning=MemoryLearning(enabled=false))),emptyMap()).single().memoryLearning.enabled)
        assertNotEquals(c.pendingMemories.single().memory.id,restored.pendingMemories.single().memory.id)
        assertTrue(candidateEvidenceCurrent(restored,restored.pendingMemories.single()))
        assertTrue(restored.memories.isEmpty())
    }
    @Test fun persistedBoundsAndEvidenceConsistencyAreStrict() {
        val first=candidate()
        rejected{pendingMemoriesJson(List(13){first.copy(memory=first.memory.copy(id="$it"))})}
        rejected{pendingMemoriesJson(listOf(first,first))}
        rejected{pendingMemoriesJson(listOf(first.copy(evidence=emptyList())))}
        val bad=pendingMemoriesJson(listOf(first));bad.getJSONObject(0).getJSONObject("memory").put("sourceIds",JSONArray(listOf("wrong")))
        rejected{pendingMemoriesFromJson(bad)}
        rejected{memoryLearningJson(MemoryLearning(interval=1))}
        rejected{memoryLearningJson(MemoryLearning(notice="x".repeat(401)))}
        rejected{pendingMemoriesFromConversation(JSONObject().put("pendingMemories","invalid"))}
    }
    @Test fun optionalInstructionPreservesReplySchemaAndProvidesOnlyUserEvidence() {
        val c=ready().copy(messages=ready().messages+message("ai","角色编造的事情",mine=false))
        val p=planMemoryLearning(c)!!;val instruction=memoryLearningPrompt(c,p)
        assertTrue(instruction.contains("保持message/story/messages等原字段不变"))
        assertTrue(instruction.contains("我喜欢无糖乌龙茶"));assertFalse(instruction.contains("角色编造的事情"))
        assertTrue(instruction.contains("由用户审核"));assertTrue(instruction.contains("不重试本轮聊天"))
        assertEquals("",memoryLearningPrompt(c,null))
    }
    @Test fun storyPlansKeepTheirOriginAndDoNotAdvanceDialogueCursor() {
        val c=active().copy(mode="story",messages=(1..4).map {message("u$it",mode="story")})
        val p=planMemoryLearning(c)!!;val parsed=parseAutomaticMemories(raw(),p)!!
        assertEquals("story",parsed.candidates.single().memory.origin)
        val updated=finishMemoryLearning(c,p,parsed)
        assertEquals("u4",updated.memoryLearning.storyThrough);assertEquals("",updated.memoryLearning.dialogueThrough)
        assertTrue(updated.memories.isEmpty())
    }
}
