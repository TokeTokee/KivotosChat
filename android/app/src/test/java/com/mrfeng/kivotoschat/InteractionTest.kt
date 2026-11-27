package com.mrfeng.kivotoschat

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.*
import java.nio.file.Files

class InteractionTest {
    private val a=InteractionActor("a","阿罗娜","开朗",present=true)
    private val b=InteractionActor("b","普拉娜","冷静",present=true)
    private fun group()=Conversation(id="g",name="群",persona="",mode="dialogue",members=listOf(GroupMember(a.id,a.name,a.persona),GroupMember(b.id,b.name,b.persona)),interaction=InteractionSettings(kind="group",enabled=true,rounds=1,gapMs=0,actors=listOf(a,b)))
    private fun world()=group().copy(id="w",name="世界",members=emptyList(),mode="story",interaction=group().interaction.copy(kind="world"))
    private fun event(id:String,text:String="我想到了一个办法。",kind:String="say",targets:List<String> = emptyList())=JSONObject().put("speakerId",id).put("text",text).put("kind",kind).put("afterMs",0).put("targets",JSONArray(targets))
    private fun raw(vararg rows:JSONObject)=JSONObject().put("events",JSONArray(rows.toList())).put("continue",false).toString()
    private fun parse(c:Conversation,vararg rows:JSONObject)=parseInteractionPlan(raw(*rows),c,interactionRoster(c,emptyList()))
    private fun record(c:Conversation)=newInteractionRecord(c,"api","s",0)
    @Test fun groupAllowsInterleavedRepeatSpeakers(){val p=parse(group(),event("a"),event("b"),event("a"));assertEquals(listOf("a","b","a"),p.beats.map{it.actor})}
    @Test fun displayNameFallbackRequiresOneMatchAndPreservesOnlyPriorReferences(){
        val second=event("b").apply{remove("speakerId");put("speaker",b.name);put("replyEvent","0")}
        val plan=parse(group(),event("a"),second)
        assertEquals(b.id,plan.beats[1].actor);assertEquals(0,plan.beats[1].replyEvent)
        assertEquals(-1,parse(group(),event("a"),second.put("replyEvent","1")).beats[1].replyEvent)
        assertTrue(runCatching{parseInteractionPlan(raw(second),group(),listOf(a.copy(name=b.name),b))}.isFailure)
        assertTrue(runCatching{parse(group(),second.put("speakerId","unknown"))}.isFailure)
        val row=JSONObject().put("speaker",a.name).put("text","我到了。")
        val message=JSONObject().put("messages",JSONArray().put(row)).toString()
        assertEquals(a.id,parseGroupReply(message,group().members).single().speakerId)
    }
    @Test fun groupDoesNotRequireEveryMember(){assertEquals(1,parse(group(),event("b")).beats.size)}
    @Test fun directorCanWaitWithoutInventingDialogue(){val p=parse(group());assertTrue(p.beats.isEmpty());assertFalse(p.continues)}
    @Test fun groupCannotInsertActions(){assertThrows(IllegalArgumentException::class.java){parse(group(),event("a","她转身离开。","act"))}}
    @Test fun unknownSpeakerRejected(){assertThrows(IllegalArgumentException::class.java){parse(group(),event("user"))}}
    @Test fun absentActorMustEnterFirst(){val c=world().copy(interaction=world().interaction.copy(actors=listOf(a,b.copy(present=false))));assertThrows(IllegalArgumentException::class.java){parse(c,event("b"))}}
    @Test fun entrySpeechExitSequenceIsValid(){val c=world().copy(interaction=world().interaction.copy(actors=listOf(a,b.copy(present=false))));assertEquals(3,parse(c,event("b","走进房间。","enter"),event("b"),event("b","离开房间。","exit")).beats.size)}
    @Test fun exitedCharacterCannotKeepSpeaking(){assertThrows(IllegalArgumentException::class.java){parse(world(),event("a","走了。","exit"),event("a"))}}
    @Test fun repeatedEntryCannotDuplicateCharacter(){assertThrows(IllegalArgumentException::class.java){parse(world(),event("a","来了。","enter"))}}
    @Test fun narratorIsAllowedOnlyInWorldScene(){assertEquals("scene",parse(world(),event("narrator","远处响起铃声。","scene")).beats.single().kind);assertThrows(IllegalArgumentException::class.java){parse(group(),event("narrator","铃声。","scene"))}}
    @Test fun whisperNeedsActualRecipients(){assertThrows(IllegalArgumentException::class.java){parse(world(),event("a","秘密。","whisper"))}}
    @Test fun whisperCannotTargetAnAbsentCharacter(){val c=world().copy(interaction=world().interaction.copy(actors=listOf(a,b.copy(present=false))));assertThrows(IllegalArgumentException::class.java){parse(c,event("a","秘密。","whisper",listOf("b")))}}
    @Test fun npcMayEnterAndReturn(){val c=world();val j=JSONObject(raw(event("npc:shop","推门进来。","enter"),event("npc:shop","欢迎。"))).put("newCharacters",JSONArray().put(JSONObject().put("id","npc:shop").put("name","店员").put("persona","忙碌的店员")));assertEquals(3,parseInteractionPlan(j.toString(),c,listOf(a,b)).actors.size)}
    @Test fun npcCannotReplaceExistingRole(){val j=JSONObject(raw()).put("newCharacters",JSONArray().put(JSONObject().put("id","a").put("name","冒名").put("persona","")));assertThrows(IllegalArgumentException::class.java){parseInteractionPlan(j.toString(),world(),listOf(a,b))}}
    @Test fun libraryCandidateHasNoPrivateHistory(){val privateRole=Conversation(id="c",name="爱丽丝",persona="勇敢",messages=listOf(ChatMessage(text="PRIVATE_SECRET",mine=true)));val c=world();val roster=interactionRoster(c,listOf(privateRole));assertFalse(roster.last().present);val text=interactionMessages(c,listOf(privateRole),UserProfile(),0).joinToString{it.content};assertFalse(text.contains("PRIVATE_SECRET"));assertTrue(text.contains("爱丽丝"))}
    @Test fun noLibraryMeansNoNewLibraryActors(){val c=world().copy(interaction=world().interaction.copy(allowLibrary=false));assertEquals(2,interactionRoster(c,listOf(Conversation(name="x",persona=""))).size)}
    @Test fun worldIsNotOfferedAsAnOrdinaryCharacter(){assertEquals(2,interactionRoster(world(),listOf(world().copy(id="other"))).size)}
    @Test fun playedBeatHasStableIdentityAndCanApplyOnlyOnce(){val c=group();val r=record(c);val p=parse(c,event("a"));val once=applyInteractionBeat(c,r,p,0);assertEquals(once,applyInteractionBeat(once,r,p,0));assertEquals("a",once.messages.single().speakerId)}
    @Test fun newInputVersionBlocksOldBeats(){val c=group();assertThrows(IllegalArgumentException::class.java){applyInteractionBeat(c.copy(interaction=c.interaction.copy(version=1)),record(c),parse(c,event("a")),0)}}
    @Test fun removedMemberCannotBecomeNarrator(){val c=group();assertThrows(IllegalArgumentException::class.java){applyInteractionBeat(c.copy(members=c.members.take(1)),record(c),parse(c,event("b")),0)}}
    @Test fun entryOnlyBecomesPresentWhenPublished(){val c=world().copy(interaction=world().interaction.copy(actors=listOf(a,b.copy(present=false))));val p=parse(c,event("a"),event("b","进门。","enter"));val first=applyInteractionBeat(c,record(c),p,0);assertFalse(first.interaction.actors.last().present);assertTrue(applyInteractionBeat(first,record(c),p,1).interaction.actors.last().present)}
    @Test fun whisperMemoryIsForParticipantsOnly(){val c=world().copy(interaction=world().interaction.copy(actors=listOf(a,b,InteractionActor("c","路人",""))));val updated=applyInteractionBeat(c,record(c),parse(c,event("a","秘密暗号。","whisper",listOf("b"))),0);assertEquals(setOf("a","b"),updated.interaction.memories.single().observers.toSet());val prompt=interactionMessages(updated,emptyList(),UserProfile(),0);assertFalse(prompt.filter{it.role=="assistant"}.any{it.content.contains("秘密暗号")})}
    @Test fun differentLocationsDoNotGrantOmniscience(){val c=world().copy(interaction=world().interaction.copy(actors=listOf(a.copy(location="屋内"),b.copy(location="街道"))));val updated=applyInteractionBeat(c,record(c),parse(c,event("a")),0);assertEquals(listOf("a"),updated.interaction.memories.single().observers)}
    @Test fun editedSourceInvalidatesPerceptionMemory(){val c=group();val d=applyInteractionBeat(c,record(c),parse(c,event("a")),0);assertEquals(1,supportedInteractionMemories(d).size);assertTrue(supportedInteractionMemories(d.copy(messages=d.messages.map{it.copy(text="改过")})).isEmpty())}
    @Test fun deletedSourceInvalidatesPerceptionMemory(){val c=group();val d=applyInteractionBeat(c,record(c),parse(c,event("a")),0);assertTrue(supportedInteractionMemories(d.copy(messages=emptyList())).isEmpty())}
    @Test fun settingsAndPerceptionsSurviveBackupSerialization(){val c=world();val d=applyInteractionBeat(c,record(c),parse(c,event("a")),0);assertEquals(d,conversationsFromJson(conversationsToJson(listOf(d))).single())}
    @Test fun legacyConversationDefaultsToNormalChat(){val c=conversationsFromJson(JSONArray().put(JSONObject().put("id","old").put("name","old").put("persona","").put("messages",JSONArray()))).single();assertFalse(interactionEnabled(c))}
    @Test fun copyWithoutContextDoesNotCopyWitnessedEvents(){val c=world();val d=applyInteractionBeat(c,record(c),parse(c,event("a")),0);assertTrue(duplicateRole(d,"副本").interaction.memories.isEmpty())}
    @Test fun copyWithContextKeepsValidRemappedSources(){val c=world();val d=applyInteractionBeat(c,record(c),parse(c,event("a")),0);val copy=duplicateRole(d,"副本",true);assertEquals(1,supportedInteractionMemories(copy).size);assertNotEquals(d.messages.single().id,copy.messages.single().id)}
    @Test fun restoreRemapsAllWitnessesToRestoredActors(){val c=world();val d=applyInteractionBeat(c,record(c),parse(c,event("a")),0);val restored=restoreCopies(listOf(d),emptyMap()).single();assertEquals(restored.interaction.actors.map{it.id}.toSet(),restored.interaction.memories.single().observers.toSet());assertFalse("a" in restored.interaction.memories.single().observers)}
    @Test fun planPersistenceRetainsOrderAndTiming(){val p=parse(group(),event("a"),event("b"),event("a"));assertEquals(p,planFromJson(planJson(p)))}
    @Test fun promptAsksForInterleavingAndUserAgency(){val text=interactionMessages(world(),emptyList(),UserProfile(),0).first().content;assertTrue(text.contains("A→B→A→C→B"));assertTrue(text.contains("不替用户"));assertTrue(text.contains("不能凭空听见"))}
    @Test fun dialoguePromptDoesNotAllowNarration(){assertTrue(interactionMessages(group(),emptyList(),UserProfile(),0).first().content.contains("kind只能say"))}
    @Test fun apiUnknownSubmissionIsNeverAutomaticallyReplayed()=runBlocking{val c=group();val j=record(c).put("attempted",true);var calls=0;try{interactionOutput(j,emptyList(),ReplyControl(),{},api={_,_->calls++;""},rpc={JSONObject()});fail()}catch(_:IllegalArgumentException){};assertEquals(0,calls)}
    @Test fun hermesResumeQueriesTheOriginalIdWithoutSubmit()=runBlocking{val j=newInteractionRecord(group(),"hermes","s",0).put("attempted",true);val actions=mutableListOf<String>();val result=interactionOutput(j,emptyList(),ReplyControl(),{},api={_,_->error("wrong backend")},rpc={p->actions+=p.getString("action");JSONObject().put("job",JSONObject().put("id",j.getString("remoteId")).put("thread",interactionThread(j)).put("state","completed").put("output","saved"))});assertEquals("saved",result);assertEquals(listOf("hermes-get"),actions)}
    @Test fun hermesWrongThreadCannotPublish()=runBlocking{val j=newInteractionRecord(group(),"hermes","s",0).put("attempted",true);try{interactionOutput(j,emptyList(),ReplyControl(),{},api={_,_->""},rpc={JSONObject().put("job",JSONObject().put("id",j.getString("remoteId")).put("thread","other").put("state","completed").put("output","x"))});fail()}catch(_:IllegalArgumentException){}}
    @Test fun runnerStopsAtOneRoundBudget()=runBlocking{var c=group();val root=Files.createTempDirectory("interaction").toFile();var calls=0;val runner=InteractionRunner(this,DeliveryJobStore(root),{c},{listOf(c)},{UserProfile()},{true},{"api"},{"s"},{_,f->c=f(c)},{_,_,_,_->calls++;raw(event("a"),event("b"),event("a"))},{})
        runner.start(c.id);while(runner.active(c.id))delay(10);assertEquals(1,calls);assertEquals(listOf("a","b","a"),c.messages.map{it.speakerId});assertEquals("done",runner.latest(c.id)!!.getString("state"));runner.close()}
    @Test fun cursorResumeDoesNotRegenerateOrDuplicateFirstBeat()=runBlocking{var c=group();val r=record(c);val p=parse(c,event("a"),event("b"));c=applyInteractionBeat(c,r,p,0);val store=DeliveryJobStore(Files.createTempDirectory("interaction").toFile());store.put(r.put("plan",planJson(p)).put("cursor",1).put("state","paused"));var calls=0
        val runner=InteractionRunner(this,store,{c},{listOf(c)},{UserProfile()},{true},{"api"},{"s"},{_,f->c=f(c)},{_,_,_,_->calls++;error("should use saved plan")},{})
        runner.start(c.id,true);while(runner.active(c.id))delay(10);assertEquals(0,calls);assertEquals(2,c.messages.size);assertEquals(listOf("a","b"),c.messages.map{it.speakerId});runner.close()}
    @Test fun worldMessagesUseTheirOwnRoleAvatar(){val c=world().copy(avatarId="world-icon");val m=ChatMessage(text="好。",mine=false,detail="interaction:say",speakerId="a",avatarId="arona-icon");assertEquals("arona-icon",chatMessageAvatar(c,m))}
    @Test fun worldCannotBeImportedAsAGroupMember(){assertThrows(IllegalArgumentException::class.java){newGroup("错误群",listOf(world(),Conversation(name="普通",persona="")))}}
    @Test fun largeRoleCardsAreBoundedBeforeSavingPlans(){val c=group().copy(members=group().members.map{it.copy(persona="长".repeat(15000))});val roster=interactionRoster(c,emptyList());assertTrue(roster.all{it.persona.length==6000});val p=parseInteractionPlan(raw(event("a")),c,roster);assertEquals(p,planFromJson(planJson(p)))}
    @Test fun lastAssistantEventsRemainInNextRoundWithoutNewUser(){val c=world().copy(messages=listOf(ChatMessage(text="未结束的讨论",mine=false,speaker="阿罗娜",mode="story")));assertTrue(interactionMessages(c,emptyList(),UserProfile(),1).any{it.role=="assistant"&&it.content.contains("未结束的讨论")})}
    @Test fun explicitKnownSharedEventsJoinDirectorContext(){val c=group();val e=SharedEvent(text="共同约定去看星星",planned=true,participants=setOf("a","b"),knownBy=setOf("a","b"),sources=setOf("source"),mode="dialogue");val source=Conversation(name="记录",persona="",sharedEvents=listOf(e));assertTrue(interactionMessages(c,listOf(source,c),UserProfile(),0).first().content.contains("共同约定去看星星"))}
    @Test fun unwitnessedSharedEventIsNotLeakedToGroup(){val c=group();val e=SharedEvent(text="ONLY_A_KNOWS",planned=false,participants=setOf("a"),knownBy=setOf("a"),sources=setOf("source"),mode="dialogue");val source=Conversation(name="记录",persona="",sharedEvents=listOf(e));assertFalse(interactionMessages(c,listOf(source,c),UserProfile(),0).first().content.contains("ONLY_A_KNOWS"))}
    @Test fun frontendOffNormalGroupStaysNormal(){assertFalse(interactionEnabled(group().copy(interaction=InteractionSettings())));assertTrue(interactionEnabled(group()))}
    @Test fun cancellationDuringPlanningPublishesNothing()=runBlocking{var c=group();var entered=false;val store=DeliveryJobStore(Files.createTempDirectory("interaction").toFile())
        val runner=InteractionRunner(this,store,{c},{listOf(c)},{UserProfile()},{true},{"api"},{"s"},{_,f->c=f(c)},{_,_,_,_->entered=true;delay(10000);raw(event("a"))},{})
        runner.start(c.id);while(!entered)delay(1);runner.stop(c.id);delay(10);assertTrue(c.messages.isEmpty());assertEquals("paused",runner.latest(c.id)!!.getString("state"));runner.close()}
    @Test fun switchingSourceDuringGenerationDoesNotPublishOldOutput()=runBlocking{var c=group();var source="s";val store=DeliveryJobStore(Files.createTempDirectory("interaction").toFile())
        val runner=InteractionRunner(this,store,{c},{listOf(c)},{UserProfile()},{true},{"api"},{source},{_,f->c=f(c)},{_,_,_,_->source="new-scope";raw(event("a"))},{})
        runner.start(c.id);while(runner.active(c.id))delay(1);assertTrue(c.messages.isEmpty());assertEquals("paused",runner.latest(c.id)!!.getString("state"));runner.close()}
    @Test fun foregroundExitPausesBeforeAnotherPublishedBeat()=runBlocking{var c=group();var foreground=true;val store=DeliveryJobStore(Files.createTempDirectory("interaction").toFile())
        val runner=InteractionRunner(this,store,{c},{listOf(c)},{UserProfile()},{foreground},{"api"},{"s"},{_,f->c=f(c);foreground=false},{_,_,_,_->raw(event("a"),event("b"))},{})
        runner.start(c.id);while(runner.active(c.id))delay(1);assertEquals(1,c.messages.size);assertEquals(1,runner.latest(c.id)!!.getInt("cursor"));runner.close()}
    @Test fun malformedCompletedResponseCanRepairButUnknownDoesNotReplay()=runBlocking{var c=group();var calls=0;val store=DeliveryJobStore(Files.createTempDirectory("interaction").toFile())
        val runner=InteractionRunner(this,store,{c},{listOf(c)},{UserProfile()},{true},{"api"},{"s"},{_,f->c=f(c)},{j,_,_,save->calls++;val value=if(calls==1)"not-json"else raw(event("a"));save(j.put("raw",value));value},{})
        runner.start(c.id);while(runner.active(c.id))delay(1);assertEquals(2,calls);assertEquals(1,c.messages.size);assertEquals(1,runner.latest(c.id)!!.getInt("repairs"));runner.close()}
    @Test fun restartOffersSavedPlaybackInsteadOfAutomaticGeneration(){val c=group();val store=DeliveryJobStore(Files.createTempDirectory("interaction").toFile());store.put(record(c).put("state","playing").put("plan",planJson(parse(c,event("a")))));val scope=CoroutineScope(SupervisorJob());var calls=0
        val runner=InteractionRunner(scope,store,{c},{listOf(c)},{UserProfile()},{true},{"api"},{"s"},{_,_->},{_,_,_,_->calls++;""},{})
        assertEquals("paused",runner.latest(c.id)!!.getString("state"));assertEquals(0,calls);assertFalse(runner.active(c.id));runner.close();scope.cancel()}
    @Test fun resumeOfSupersededTurnNeverStartsANewRequest()=runBlocking{val old=group();var c=old.copy(interaction=old.interaction.copy(version=2));val store=DeliveryJobStore(Files.createTempDirectory("interaction").toFile());store.put(record(old).put("state","paused"));var calls=0
        val runner=InteractionRunner(this,store,{c},{listOf(c)},{UserProfile()},{true},{"api"},{"s"},{_,f->c=f(c)},{_,_,_,_->calls++;raw(event("a"))},{})
        runner.start(c.id,true);while(runner.active(c.id))delay(1);assertEquals(0,calls);assertTrue(c.messages.isEmpty());assertTrue(runner.latest(c.id)!!.getString("error").contains("新输入"));runner.close()}
    @Test fun npcSlotsRemainAvailableWithLargeRoleLibrary(){val candidates=(1..100).map{Conversation(id="candidate$it",name="角色$it",persona="")};val c=world();val roster=interactionRoster(c,candidates);assertEquals(57,roster.size);assertEquals(3,60-roster.size)}
    @Test fun refreshedGroupMemberUsesCurrentNameAndAvatar(){val c=group();val p=parse(c,event("a"));val renamed=c.copy(members=c.members.map{if(it.id=="a")it.copy(name="新名称",avatarId="new-avatar")else it});val d=applyInteractionBeat(renamed,record(renamed),p,0);assertEquals("新名称",d.messages.single().speaker);assertEquals("new-avatar",d.messages.single().avatarId)}
    @Test fun continuationNeverExceedsRoundBudget()=runBlocking{var c=group().copy(interaction=group().interaction.copy(rounds=2));var calls=0;val store=DeliveryJobStore(Files.createTempDirectory("interaction").toFile())
        val runner=InteractionRunner(this,store,{c},{listOf(c)},{UserProfile()},{true},{"api"},{"s"},{_,f->c=f(c)},{_,_,_,_->calls++;JSONObject(raw(event("a","第${calls}个想法"))).put("continue",true).put("waitSeconds",1).toString()},{})
        runner.start(c.id);while(runner.active(c.id))delay(10);assertEquals(2,calls);assertEquals(2,c.messages.size);assertEquals("done",runner.latest(c.id)!!.getString("state"));runner.close()}
}
