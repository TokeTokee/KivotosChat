package com.mrfeng.kivotoschat

import kotlinx.coroutines.*
import org.json.*
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class GroupLifeTest {
    private fun role(id:String)=Conversation(id=id,name="角色$id",persona="自己的角色设定")
    private fun group()=newGroup("朋友群",listOf(role("a"),role("b"))).copy(id="group",interaction=InteractionSettings(kind="group",enabled=true,rounds=1,gapMs=0),messages=listOf(ChatMessage(id="user1",text="我今天有点疲惫",mine=true,mode="dialogue")))
    private fun raw()=JSONObject().put("events",JSONArray().put(JSONObject().put("speakerId","a").put("text","今天先慢一点也可以呀").put("afterMs",0)).put(JSONObject().put("speakerId","b").put("text","嗯，我们也可以先聊点轻松的").put("afterMs",0)))
        .put("privateMessages",JSONArray().put(JSONObject().put("speakerId","a").put("text","刚才在群里听你说有点累，想私下问问你还好吗？").put("reason","老师在群里提到疲惫，想私下关心").put("sourceEvents",JSONArray().put(0).put(1)).put("afterSeconds",10)))
    private fun fixture():Triple<Conversation,InteractionPlan,JSONObject>{val c=group();val r=newInteractionRecord(c,"api","source",0);val p=parseInteractionPlan(raw().toString(),c,interactionRoster(c,emptyList()));var actual=c;p.beats.indices.forEach{actual=applyInteractionBeat(actual,r,p,it)};return Triple(actual,p,r)}
    private fun job():Pair<Conversation,JSONObject>{val (c,p,r)=fixture();return c to newGroupPrivateJob(c,r,p,0,100000)}
    @Test fun fiftyMemberGroupsCanBeCreatedAndBackedUp(){val c=newGroup("大群",(1..50).map{role("$it")});assertEquals(50,c.members.size);assertEquals(c.members,conversationsFromJson(conversationsToJson(listOf(c))).single().members)}
    @Test fun fiftyMemberSettingsAndEditingDoNotReduceRoster(){val c=newGroup("大群",(1..50).map{role("$it")});assertEquals(50,interactionRoster(c,emptyList()).size);assertEquals(50,membersFromJson(membersToJson(c.members)).size)}
    @Test fun largeGroupPromptCompactsCardsInsteadOfRemovingMembers(){val c=newGroup("大群",(1..50).map{role("$it").copy(persona="个".repeat(6000))}).copy(interaction=InteractionSettings(kind="group",enabled=true));val prompt=interactionMessages(c,emptyList(),UserProfile(),0).first().content;assertTrue(prompt.length<64000);assertTrue(prompt.contains("角色50"));assertTrue(groupPromptMembers(c.members).toString().length<25000)}
    @Test fun sixtyInterleavedBeatsAreAllowed(){val c=group().copy(interaction=group().interaction.copy(beats=60));val rows=JSONArray((0 until 60).map{JSONObject().put("speakerId",if(it%2==0)"a"else"b").put("text","这是第${it}条接话").put("afterMs",0)});val p=parseInteractionPlan(JSONObject().put("events",rows).toString(),c,interactionRoster(c,emptyList()));assertEquals(60,p.beats.size)}
    @Test fun privatePlanAndSettingsSurviveRoundTrip(){val (c,p,_)=fixture();assertEquals(p,planFromJson(planJson(p)));assertEquals(c.interaction,interactionFromJson(interactionJson(c.interaction)))}
    @Test fun privateMessageNeedsPublishedGroupEvidence(){val c=group();val p=parseInteractionPlan(raw().toString(),c,interactionRoster(c,emptyList()));assertThrows(NoSuchElementException::class.java){newGroupPrivateJob(c,newInteractionRecord(c,"api","source",0),p,0,0)}}
    @Test fun privatePlanCannotReferenceAnUnrelatedEvent(){val c=group();val j=raw();j.getJSONArray("privateMessages").getJSONObject(0).put("sourceEvents",JSONArray().put(7));assertThrows(IllegalArgumentException::class.java){parseInteractionPlan(j.toString(),c,interactionRoster(c,emptyList()))}}
    @Test fun privatePlanHonorsGroupSwitch(){val c=group().copy(interaction=group().interaction.copy(linkPrivate=false));assertThrows(IllegalArgumentException::class.java){parseInteractionPlan(raw().toString(),c,interactionRoster(c,emptyList()))}}
    @Test fun privateJobHasStableIdAndIndependentQuota(){val (c,p,r)=fixture();val first=newGroupPrivateJob(c,r,p,0,1000);val again=newGroupPrivateJob(c,r,p,0,2000);assertEquals(first.getString("id"),again.getString("id"));assertFalse(first.getBoolean("usesOutreachQuota"));assertEquals(11000,first.getLong("due"))}
    @Test fun privateDeliveryIsIdempotentAndDoesNotWriteGroupText(){val(c,j)=job();val all=listOf(c,role("a"),role("b"));val once=applyGroupPrivate(j,all,120000);val twice=applyGroupPrivate(j,once,130000);assertEquals(once,twice);assertEquals(1,twice.first{it.id=="a"}.messages.size);assertEquals(c.messages,twice.first{it.id==c.id}.messages)}
    @Test fun editedGroupSourceInvalidatesUnsentPrivate(){val(c,j)=job();val changed=c.copy(messages=c.messages.map{if(it.id=="user1")it.copy(text="我已经改了原话")else it});assertFalse(validGroupPrivateSource(j,listOf(changed,role("a"))))}
    @Test fun withdrawnGroupSourceInvalidatesUnsentPrivate(){val(c,j)=job();assertFalse(validGroupPrivateSource(j,listOf(c.copy(messages=c.messages.map{it.copy(status="withdrawn")}),role("a"))))}
    @Test fun deletedRecipientIsNotSilentlyRecreated(){val(c,j)=job();assertFalse(validGroupPrivateSource(j,listOf(c,role("b"))))}
    @Test fun removedMemberCannotPrivatelyActOnOldGroupPlan(){val(c,j)=job();assertFalse(validGroupPrivateSource(j,listOf(c.copy(members=c.members.filterNot{it.id=="a"}),role("a"))))}
    @Test fun privateReplyContextRetainsExactGroupProvenance(){val(c,j)=job();val next=applyGroupPrivate(j,listOf(c,role("a")),120000);val dm=next.first{it.id=="a"};val text=linkedGroupPrivateReference(dm,next);assertTrue(text.contains("我今天有点疲惫"));assertEquals(c.id,groupPrivateData(dm.messages.single())!!.getString("sourceGroup"))}
    @Test fun directorNeverReceivesPrivateReplyContent(){val(c,j)=job();var next=applyGroupPrivate(j,listOf(c,role("a"),role("b")),120000);next=next.map{if(it.id=="a")it.copy(messages=it.messages+ChatMessage(text="PRIVATE_RESPONSE_SECRET",mine=true,time=130000,mode="dialogue"))else it};val prompt=interactionMessages(c,next,UserProfile(),1).joinToString{it.content};assertFalse(prompt.contains("PRIVATE_RESPONSE_SECRET"));assertTrue(groupPrivateStatus(c,interactionRoster(c,next).first(),next).getBoolean("userResponded"))}
    @Test fun connectionCountsReflectActualGroupExchanges(){val(c,_,_)=fixture();val peers=groupConnections(c,"a");assertEquals("b",peers.getJSONObject(0).getString("peerId"));assertEquals(1,peers.getJSONObject(0).getInt("adjacentExchanges"));assertEquals(0,groupConnections(c,"unknown").length())}
    @Test fun privateProvenanceRemapsWhenRolesAreImported(){val(c,j)=job();val next=applyGroupPrivate(j,listOf(c,role("a")),120000);val detail=remapGroupPrivateDetail(next.last().messages.single().detail,mapOf("a" to "new-a",c.id to "new-group"));val d=groupPrivateData(next.last().messages.single().copy(detail=detail))!!;assertEquals("new-a",d.getString("actor"));assertEquals("new-group",d.getString("sourceGroup"))}
    @Test fun privateQueueSurvivesProcessStorageReload(){val(c,j)=job();val dir=Files.createTempDirectory("private-jobs").toFile();DeliveryJobStore(dir).put(j);val loaded=DeliveryJobStore(dir).rows().single();assertEquals(j.toString(),loaded.toString());assertTrue(validGroupPrivateSource(loaded,listOf(c,role("a"))))}
    @Test fun privateGapOnlySpacesSameGroupRoleAndCanBeZero(){val(c,j)=job();val sent=applyGroupPrivate(j,listOf(c,role("a")),120000).last();assertEquals(420000L,groupPrivateDue(c,j,sent));assertEquals(120000L,groupPrivateDue(c.copy(interaction=c.interaction.copy(privateGapMinutes=0)),j,sent));assertEquals(j.getLong("due"),groupPrivateDue(c,j,role("a")))}
    @Test fun recoveryBackoffIsBoundedWithoutEndingSession(){assertEquals(15000,interactionRecoveryDelay(1));assertEquals(300000,interactionRecoveryDelay(100))}
    @Test fun largeGroupOutputBudgetDoesNotChangeNormalChatBudget(){val cfg=ApiConfig("https://api.deepseek.com","","deepseek-v4-pro",jsonOutput=true);assertEquals(4096,nativeJsonRequest(cfg)!!.getInt("max_tokens"));assertEquals(8192,nativeJsonRequest(cfg.copy(responseTokens=interactionResponseTokens(20)))!!.getInt("max_tokens"));assertTrue(interactionResponseTokens(60)>8192);assertTrue(interactionResponseTokens(1000)<=16384)}
    @Test fun unknownApiDraftIsNotResubmittedButSavedPlanCanResume(){val c=group();val j=newInteractionRecord(c,"api","s",0).put("attempted",true);assertFalse(interactionDraftCanResume(c,j,"s"));j.put("plan",JSONObject());assertTrue(interactionDraftCanResume(c,j,"s"));assertFalse(interactionDraftCanResume(c,j,"changed"))}
    @Test fun hermesUnknownKeepsOriginalIdUntilTerminalState(){val c=group();val j=newInteractionRecord(c,"hermes","s",0).put("attempted",true);assertTrue(interactionDraftCanResume(c,j,"s"));j.put("remoteState","failed");assertFalse(interactionDraftCanResume(c,j,"s"))}
    @Test fun recoveryDoesNotRepeatAlreadyPublishedBeat()=runBlocking{
        var c=group().copy(interaction=group().interaction.copy(continuous=true,idleMinSeconds=10,idleMaxSeconds=10));var failOnce=true;var requests=0
        val runner=InteractionRunner(this,DeliveryJobStore(Files.createTempDirectory("beat-recover").toFile()),{c},{listOf(c)},{UserProfile()},{true},{"api"},{"s"},{_,f->c=f(c)},
            {_,_,_,_->requests++;JSONObject(raw().toString()).also{it.remove("privateMessages")}.toString()},{},sleep={ms->if(ms==1000L)throw CancellationException("test done")},afterBeat={_,_,i->if(i==0&&failOnce){failOnce=false;throw java.io.IOException("save interruption")}})
        runner.start(c.id);while(runner.active(c.id))delay(1);assertEquals(1,requests);assertEquals(3,c.messages.size);assertEquals(2,c.messages.filterNot{it.mine}.map{it.id}.distinct().size);assertEquals(1,runner.latest(c.id)!!.getInt("recoveryCount"));runner.close()
    }
    @Test fun manualPauseCancelsRecoveryLoop()=runBlocking{
        val c=group().copy(interaction=group().interaction.copy(continuous=true));val waiting=CompletableDeferred<Unit>();var calls=0
        val runner=InteractionRunner(this,DeliveryJobStore(Files.createTempDirectory("pause-recovery").toFile()),{c},{listOf(c)},{UserProfile()},{true},{"api"},{"s"},{_,_->},
            {_,_,_,_->calls++;throw java.io.IOException("offline")},{},sleep={waiting.complete(Unit);awaitCancellation()})
        runner.start(c.id);waiting.await();runner.stop(c.id);delay(1);assertFalse(runner.active(c.id));assertEquals(1,calls);assertEquals("paused",runner.latest(c.id)!!.getString("state"));runner.close()
    }
    @Test fun pendingUserTaskWaitsWithoutGeneratingAnotherPlan()=runBlocking{
        var c=group();var ready=false;var calls=0;var taskWaits=0;c=c.copy(interaction=c.interaction.copy(continuous=true,idleMinSeconds=10,idleMaxSeconds=10))
        val runner=InteractionRunner(this,DeliveryJobStore(Files.createTempDirectory("task-yield").toFile()),{c},{listOf(c)},{UserProfile()},{true},{"api"},{"s"},{_,f->c=f(c)},
            {_,_,_,_->calls++;JSONObject(raw().toString()).also{it.remove("privateMessages")}.toString()},{},sleep={ms->if(ms==5000L){taskWaits++;ready=true}else if(ms==1000L)throw CancellationException("done")},canPlan={ready})
        runner.start(c.id);while(runner.active(c.id))delay(1);assertEquals(1,taskWaits);assertEquals(1,calls);runner.close()
    }
}
