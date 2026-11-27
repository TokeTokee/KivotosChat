package com.mrfeng.kivotoschat

import kotlinx.coroutines.*
import org.json.*
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import kotlin.random.Random

class LivingRhythmTest {
    private fun c()=Conversation(id="room",name="朋友群",persona="",mode="dialogue",members=listOf(GroupMember("a","阿罗娜","活泼"),GroupMember("b","普拉娜","安静")),interaction=InteractionSettings(kind="group",enabled=true,rounds=1,gapMs=0,continuous=true,idleMinSeconds=60,idleMaxSeconds=60))
    private fun event(who:String="a",text:String="我先去喝点水，过会儿聊你刚才说的那本书。")=JSONObject().put("speakerId",who).put("text",text).put("afterMs",0)
    private fun raw()=JSONObject().put("events",JSONArray().put(event()).put(event("b","好，我先整理一下刚才的想法。"))).put("pace","slow").put("continue",false)
    private fun lifeRaw()=raw().put("followUps",JSONArray().put(JSONObject().put("speakerId","a").put("topic","那本书后来怎么样了").put("sourceEvent",0).put("afterMinutes",2)))
        .put("presence",JSONArray().put(JSONObject().put("speakerId","a").put("state","away").put("note","去喝口水").put("sourceEvent",0).put("minutes",2)))
    private fun parse(j:JSONObject,c:Conversation=c())=parseInteractionPlan(j.toString(),c,interactionRoster(c,emptyList()))
    private fun populated():Conversation{val c=c();val p=parse(lifeRaw());val r=newInteractionRecord(c,"api","s",0);return applyInteractionBeat(c,r,p,0)}
    @Test fun lowFrequencyPublishesAcrossTimeInsteadOfOnlySleepingAfterBurst(){val c=c();val p=parse(raw());val j=newInteractionRecord(c,"api","s",0);assertEquals(20000L,interactionBeatWait(j,c.interaction,p,0,1000,Random(1)));assertEquals("slow",j.getString("state"));assertEquals(21000L,j.getLong("nextAt"));j.remove("waitingBeat");assertEquals(20000L,interactionBeatWait(j,c.interaction,p,1,22000,Random(1)));assertEquals(1000L,interactionNextPause(c.interaction,p,900))}
    @Test fun resumeHonorsOriginalDeadlineInsteadOfAddingAnotherFullWait(){val c=c();val p=parse(raw());val j=newInteractionRecord(c,"api","s",0);interactionBeatWait(j,c.interaction,p,0,1000);val restored=JSONObject(j.toString());assertEquals(5000L,interactionBeatWait(restored,c.interaction,p,0,16000));assertEquals(0L,interactionBeatWait(restored,c.interaction,p,0,25000))}
    @Test fun livelyModeKeepsActualTypingGap(){val c=c();val p=parse(raw().put("pace","lively").put("continue",true));val j=newInteractionRecord(c,"api","s",0);assertEquals(0L,interactionBeatWait(j,c.interaction,p,0,1000));assertEquals("playing",j.getString("state"));assertEquals(3000L,interactionNextPause(c.interaction,p,10))}
    @Test fun changingSpeakerLeavesMoreRoomThanSameSpeakerFollowup() {
        val settings = c().interaction.copy(gapMs = 1200)
        val plan = InteractionPlan(emptyList(), listOf(
            InteractionBeat("a", "say", "第一句", delayMs = 300),
            InteractionBeat("a", "say", "补一句", delayMs = 300),
            InteractionBeat("b", "say", "我接着说", delayMs = 300)
        ), true, 3000, "", pace = "lively")
        val row = JSONObject()
        val first = interactionBeatWait(row, settings, plan, 0, 1000, Random(4))
        val same = interactionBeatWait(row, settings, plan, 1, 2000, Random(4))
        val other = interactionBeatWait(row, settings, plan, 2, 3000, Random(4))
        assertTrue(first < same)
        assertTrue(same < other)
        assertEquals(other - 150L, interactionBeatWait(row, settings, plan, 2, 3150, Random(42)))
        assertEquals(300L, interactionBeatWait(JSONObject(), settings.copy(kind = "world"), plan, 2, 3000))
    }
    @Test fun finiteModeKeepsItsOriginalRoundBudget(){val c=c().copy(interaction=c().interaction.copy(continuous=false));val p=parse(raw(),c);val j=newInteractionRecord(c,"api","s",0);assertEquals(0L,interactionBeatWait(j,c.interaction,p,0,1000));assertNull(interactionNextPause(c.interaction,p,0))}
    @Test fun legacyContinueFalseMeansSparseConversation(){assertTrue(interactionSlow(parse(raw().also{it.remove("pace")})))}
    @Test fun emptyPlanNeverGeneratesFakeFallbackMessages(){val c=c();val p=parse(raw().put("events",JSONArray()));assertTrue(p.beats.isEmpty());repeat(50){assertTrue(interactionNextPause(c.interaction,p,it)!! == 60000L)}}
    @Test fun sparsePlanActuallyLimitsMessagesAndDropsUnpublishedPrivateEffects(){val c=c().copy(interaction=c().interaction.copy(slowMessages=1));val j=lifeRaw().put("privateMessages",JSONArray().put(JSONObject().put("speakerId","b").put("text","刚才那件事还好吗").put("sourceEvents",JSONArray().put(1))));val p=parse(j,c);assertEquals(1,p.beats.size);assertTrue(p.privateMessages.isEmpty());assertEquals(1,p.followUps.size)}
    @Test fun directUserAnswerIsNotSilentlyTruncatedByTheSparseLimit(){val c=c().copy(messages=listOf(ChatMessage(text="请完整说完你们的想法",mine=true,mode="dialogue")),interaction=c().interaction.copy(slowMessages=1));assertEquals(2,parse(raw(),c).beats.size)}
    @Test fun newSettingsAreBackwardCompatibleAndPersist(){val c=c();val old=interactionJson(c.interaction);listOf("slowMessages","livingLinks","topics","presence").forEach{old.remove(it)};val s=interactionFromJson(old);assertEquals(3,s.slowMessages);assertTrue(s.livingLinks);assertTrue(s.topics.isEmpty());assertEquals(c.interaction,interactionFromJson(interactionJson(c.interaction)))}
    @Test fun plannedLifeFieldsSurvivePlaybackJournal(){val p=parse(lifeRaw());assertEquals(p,planFromJson(planJson(p)))}
    @Test fun topicAndPresenceOnlyAppearAfterSourceWasPublished(){val c=c();val p=parse(lifeRaw());val r=newInteractionRecord(c,"api","s",0);assertTrue(applyInteractionLife(c,r,p,0).interaction.topics.isEmpty());val next=applyInteractionBeat(c,r,p,0);assertEquals(1,next.interaction.topics.size);assertEquals(1,next.interaction.presence.size);assertEquals(next,applyInteractionBeat(next,r,p,0))}
    @Test fun topicSourceRetainsActualPublishedMessage(){val c=populated();val t=supportedInteractionTopics(c).single();assertEquals(c.messages.single().id,t.source);assertTrue(interactionLifeReference(c,t.due).contains("那本书"));assertTrue(interactionLifeReference(c,t.due).contains("\"ready\":true"))}
    @Test fun editingOrWithdrawingSourceRemovesItFromModelReference(){val c=populated();val edited=c.copy(messages=c.messages.map{it.copy(text="改掉了这段原话")});assertTrue(supportedInteractionTopics(edited).isEmpty());assertNull(currentInteractionPresence(edited,"a"));assertTrue(supportedInteractionTopics(c.copy(messages=c.messages.map{it.copy(status="withdrawn")})).isEmpty())}
    @Test fun deletedActorsDoNotKeepGhostTopics(){val c=populated();assertTrue(supportedInteractionTopics(c.copy(members=c.members.filterNot{it.id=="a"})).isEmpty())}
    @Test fun presenceExpiresWithoutBlockingFutureSpeech(){val c=populated();val p=c.interaction.presence.single();assertEquals("暂离",interactionPresenceLabel(c,"a",p.until-1));assertEquals("可参与",interactionPresenceLabel(c,"a",p.until));val plan=parse(raw().put("events",JSONArray().put(event("a","回来啦，你们聊到哪了？"))),c);assertEquals("a",plan.beats.single().actor)}
    @Test fun anotherCharacterCannotAssignPrivateStateToSomeoneWhoDidNotSayIt(){val c=c();val j=lifeRaw();j.getJSONArray("presence").getJSONObject(0).put("speakerId","b");j.getJSONArray("followUps").getJSONObject(0).put("speakerId","b");val result=applyInteractionBeat(c,newInteractionRecord(c,"api","s",0),parse(j),0);assertTrue(result.interaction.presence.isEmpty());assertTrue(result.interaction.topics.isEmpty())}
    @Test fun optionalBadLifeMetadataCannotDestroyValidDialogue(){val j=raw().put("presence",JSONArray().put(JSONObject().put("speakerId","unknown"))).put("followUps",JSONArray().put("wrong-shape"));val p=parse(j);assertEquals(2,p.beats.size);assertTrue(p.presence.isEmpty());assertTrue(p.followUps.isEmpty())}
    @Test fun lifeToggleDisablesCollectionWithoutRemovingConversation(){val c=c().copy(interaction=c().interaction.copy(livingLinks=false));val p=parse(lifeRaw(),c);assertTrue(p.presence.isEmpty());assertTrue(p.followUps.isEmpty());assertEquals(2,p.beats.size)}
    @Test fun callbacksOnlyCompleteAfterDueTimeAndActualPublication(){var c=populated();val t=c.interaction.topics.single();c=c.copy(interaction=c.interaction.copy(topics=listOf(t.copy(due=0))));val j=raw().put("events",JSONArray().put(event("a","你刚才说的那本书后来怎么样了？").put("followUpId",t.id)));val plan=parse(j,c);val next=applyInteractionBeat(c,newInteractionRecord(c,"api","s",1),plan,0);assertEquals(next.messages.last().id,next.interaction.topics.single().completedBy);assertEquals(t.source,interactionCallbackSource(next,next.messages.last().id)!!.source);assertNull(interactionCallbackSource(next,"unrelated"))}
    @Test fun earlyMentionDoesNotMarkFutureCallbackComplete(){val c=populated();val t=c.interaction.topics.single();val plan=parse(raw().put("events",JSONArray().put(event().put("followUpId",t.id))),c);val next=applyInteractionBeat(c,newInteractionRecord(c,"api","s",1),plan,0);assertEquals("",next.interaction.topics.single().completedBy)}
    @Test fun unrelatedSpeakerCannotCompleteSomebodyElsesPromise(){var c=populated();val t=c.interaction.topics.single();c=c.copy(interaction=c.interaction.copy(topics=listOf(t.copy(due=0))));val plan=parse(raw().put("events",JSONArray().put(event("b").put("followUpId",t.id))),c);assertEquals("",plan.beats.single().followUpId)}
    @Test fun importsRemapTopicAndPresenceActorsTogether(){val c=populated();val restored=restoreCopies(listOf(c),emptyMap()).single();val actor=restored.members.first{it.name=="阿罗娜"}.id;assertEquals(actor,restored.interaction.topics.single().actor);assertEquals(actor,restored.interaction.presence.single().actor);assertEquals(1,supportedInteractionTopics(restored).size)}
    @Test fun copyingWithoutHistoryDoesNotCopyUnrelatedLifeContents(){val c=populated();val copy=duplicateRole(c,"新群",includeContext=false);assertTrue(copy.interaction.topics.isEmpty());assertTrue(copy.interaction.presence.isEmpty())}
    @Test fun copyingWithHistoryRemapsEvidenceInsteadOfUsingOriginalMessages(){val c=populated();val copy=duplicateRole(c,"群副本",includeContext=true);assertNotEquals(c.interaction.topics.single().source,copy.interaction.topics.single().source);assertEquals(1,supportedInteractionTopics(copy).size)}
    @Test fun lowFrequencyDirectorReferencesDuePublicTopicsButNotPrivateReplies(){val c=populated();val privateRole=Conversation(id="a",name="阿罗娜",persona="",messages=listOf(ChatMessage(text="PRIVATE_ONLY",mine=true)));val prompt=interactionMessages(c,listOf(privateRole),UserProfile(),1,sparse=true).joinToString{it.content};assertTrue(prompt.contains("话题线索"));assertTrue(prompt.contains("上一段话题已经降温"));assertFalse(prompt.contains("PRIVATE_ONLY"))}
    @Test fun slowPlaybackCanBePausedBeforePublication()=runBlocking{
        var c=c();val waiting=CompletableDeferred<Unit>();var status=""
        val runner=InteractionRunner(this,DeliveryJobStore(Files.createTempDirectory("slow-pause").toFile()),{c},{listOf(c)},{UserProfile()},{true},{"api"},{"s"},{_,f->c=f(c)},
            {_,_,_,_->raw().toString()},{status=it.optString("state")},sleep={waiting.complete(Unit);awaitCancellation()})
        runner.start(c.id);waiting.await();assertEquals("slow",status);runner.stop(c.id);delay(1);assertTrue(c.messages.isEmpty());assertFalse(runner.active(c.id));runner.close()
    }
}
