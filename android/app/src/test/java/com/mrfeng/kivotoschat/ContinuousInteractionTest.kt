package com.mrfeng.kivotoschat

import kotlinx.coroutines.*
import org.json.*
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class ContinuousInteractionTest {
    private fun c()=Conversation(id="room",name="群",persona="",mode="dialogue",members=listOf(GroupMember("a","阿罗娜","开朗"),GroupMember("b","普拉娜","冷静")),interaction=InteractionSettings(kind="group",enabled=true,rounds=1,gapMs=0,idleMinSeconds=10,idleMaxSeconds=10))
    private fun raw(text:String="一起聊聊吧",empty:Boolean=false)=JSONObject().put("events",JSONArray().also{if(!empty)it.put(JSONObject().put("speakerId","a").put("kind","say").put("text",text).put("afterMs",0))}).put("continue",false).toString()
    @Test fun finiteInteractionDoesNotRequireTeacherResponseBetweenRounds(){val cfg=c().interaction.copy(rounds=3);val p=parseInteractionPlan(raw(),c(),interactionRoster(c(),emptyList()));assertNotNull(interactionNextPause(cfg,p,0));assertNotNull(interactionNextPause(cfg,p,1));assertNull(interactionNextPause(cfg,p,2))}
    @Test fun continuousModeIgnoresRoundLimitAndModelWait(){val cfg=c().interaction.copy(continuous=true);val p=parseInteractionPlan(raw(),c(),interactionRoster(c(),emptyList()));assertEquals(1000L,interactionNextPause(cfg,p,1000))}
    @Test fun activeConversationKeepsItsNaturalShortPause(){val p=InteractionPlan(emptyList(),listOf(InteractionBeat("a","say","嗯")),true,3000,"");assertEquals(3000L,interactionNextPause(c().interaction.copy(continuous=true),p,9999))}
    @Test fun emptyPlanCannotCreateATightInferenceLoop(){val p=InteractionPlan(emptyList(),emptyList(),true,1000,"");val cfg=c().interaction.copy(continuous=true,idleMinSeconds=20,idleMaxSeconds=60);repeat(100){assertTrue(interactionNextPause(cfg,p,it)!! in 20000..60000)}}
    @Test fun oldSettingsGainBackgroundSupportWithoutAutoContinuousStart(){val j=interactionJson(c().interaction);j.remove("background");j.remove("continuous");val s=interactionFromJson(j);assertTrue(s.background);assertFalse(s.continuous)}
    @Test fun continuousAndIdleSettingsSurviveSerialization(){val s=c().interaction.copy(continuous=true,background=false,idleMinSeconds=40,idleMaxSeconds=500);assertEquals(s,interactionFromJson(interactionJson(s)))}
    @Test fun invalidIntervalsCannotBreakIdleScheduling(){assertThrows(IllegalArgumentException::class.java){interactionFromJson(interactionJson(c().interaction).put("idleMaxSeconds",5))}}
    @Test fun continuousRunnerTalksAgainWithoutAnyNewUserMessage()=runBlocking{
        var room=c().copy(interaction=c().interaction.copy(continuous=true));var calls=0;var rests=0
        val store=DeliveryJobStore(Files.createTempDirectory("continuous").toFile())
        val runner=InteractionRunner(this,store,{room},{listOf(room)},{UserProfile()},{true},{"api"},{"source"},{_,f->room=f(room)},
            {_,_,_,_->calls++;raw("第${calls}个角色自己的话题")},{},sleep={ms->if(ms==1000L&&++rests>=3)throw CancellationException("test end")})
        runner.start(room.id);while(runner.active(room.id))delay(1)
        assertEquals(3,calls);assertEquals(3,room.messages.size);assertTrue(room.messages.none{it.mine});assertEquals("cooldown",runner.latest(room.id)!!.getString("state"));runner.close()
    }
    @Test fun boundedRunnerAlsoContinuesAfterModelChoosesAQuietPause()=runBlocking{
        var room=c().copy(interaction=c().interaction.copy(rounds=2));var calls=0
        val runner=InteractionRunner(this,DeliveryJobStore(Files.createTempDirectory("bounded").toFile()),{room},{listOf(room)},{UserProfile()},{true},{"api"},{"source"},{_,f->room=f(room)},{_,_,_,_->calls++;raw("话题$calls")},{},sleep={})
        runner.start(room.id);while(runner.active(room.id))delay(1);assertEquals(2,calls);assertEquals("done",runner.latest(room.id)!!.getString("state"));runner.close()
    }
    @Test fun draftHoldsPlanningAndPlaybackWithoutLosingAFiniteRound() = runBlocking {
        var room = c()
        var drafting = true
        var calls = 0
        val waiting = mutableListOf<Pair<Int, Int>>()
        val runner = InteractionRunner(
            this, DeliveryJobStore(Files.createTempDirectory("draft-held-interaction").toFile()),
            { room }, { listOf(room) }, { UserProfile() }, { true }, { "api" }, { "source" },
            { _, transform -> room = transform(room) },
            { _, _, _, _ -> calls++; drafting = true; raw() },
            { if (it.optString("state") == "waiting-input") waiting += calls to room.messages.size },
            sleep = { if (it == 300L) drafting = false }, hasDraft = { _, mode -> mode == "dialogue" && drafting }
        )
        runner.start(room.id)
        withTimeout(5000) { while (runner.active(room.id)) delay(1) }
        assertEquals(listOf(0 to 0, 1 to 0), waiting)
        assertEquals(1, room.messages.size)
        assertEquals("done", runner.latest(room.id)?.getString("state"))
    }

    @Test fun backgroundEligibilityDoesNotPausePlayback()=runBlocking{
        var room=c();var foreground=true
        val runner=InteractionRunner(this,DeliveryJobStore(Files.createTempDirectory("background").toFile()),{room},{listOf(room)},{UserProfile()},{foreground||room.interaction.background},{"api"},{"source"},{_,f->room=f(room);foreground=false},
            {_,_,_,_->JSONObject(raw()).put("events",JSONArray().put(JSONObject().put("speakerId","a").put("text","第一句").put("afterMs",0)).put(JSONObject().put("speakerId","b").put("text","接一句").put("afterMs",0))).toString()},{},sleep={})
        runner.start(room.id);while(runner.active(room.id))delay(1);assertEquals(2,room.messages.size);assertEquals("done",runner.latest(room.id)!!.getString("state"));runner.close()
    }
    @Test fun continuousTechnicalFailureBacksOffAndRecoversWithoutUserInput()=runBlocking{
        var room=c().copy(interaction=c().interaction.copy(continuous=true));var calls=0
        val waits=mutableListOf<Long>();val states=mutableListOf<String>()
        val runner=InteractionRunner(this,DeliveryJobStore(Files.createTempDirectory("failure").toFile()),{room},{listOf(room)},{UserProfile()},{true},{"api"},{"source"},{_,f->room=f(room)},
            {_,_,_,_->calls++;if(calls==1)throw java.io.IOException("network-timeout")else raw("网络恢复了，接着聊")},{states+=it.optString("state")},sleep={ms->waits+=ms;if(ms==1000L)throw CancellationException("test end")})
        runner.start(room.id);while(runner.active(room.id))delay(1);assertEquals(2,calls);assertTrue("recovering" in states);assertTrue(15000L in waits);assertEquals(1,room.messages.size);assertEquals(1,runner.latest(room.id)!!.getInt("recoveryCount"));assertEquals("network-timeout",runner.latest(room.id)!!.getString("lastError"));runner.close()
    }
    @Test fun billingRejectionPausesContinuousInteractionAndSurvivesReload() = runBlocking {
        val room = c().let { it.copy(interaction = it.interaction.copy(continuous = true)) }
        val store = DeliveryJobStore(Files.createTempDirectory("payment").toFile())
        var calls = 0
        val runner = InteractionRunner(this, store, { room }, { listOf(room) }, { UserProfile() },
            { true }, { "api" }, { "source" }, { _, _ -> },
            { _, _, _, _ -> calls++; throw RequestHttpError(402, "余额不足") },
            {}, sleep = { fail("402 should not schedule recovery") })
        runner.start(room.id)
        withTimeout(1000) { while (runner.active(room.id)) delay(1) }
        assertEquals(1, calls)
        assertEquals("paused", runner.latest(room.id)?.optString("state"))
        val record = store.rows().single()
        assertTrue(interactionPaymentBlocked(record))
        assertFalse(interactionDraftCanResume(room, record, "source"))
        assertTrue(interactionPaymentBlocked(JSONObject().put("state", "recovering")
            .put("error", "HTTP 402：请求被拒绝")))
    }

    @Test fun activityLifetimeWrapsTheWholeSession()=runBlocking{
        var room=c();val activity=mutableListOf<Boolean>()
        val runner=InteractionRunner(this,DeliveryJobStore(Files.createTempDirectory("lifetime").toFile()),{room},{listOf(room)},{UserProfile()},{true},{"api"},{"source"},{_,f->room=f(room)},{_,_,_,_->raw()},{},activity={_,active->activity+=active},sleep={})
        runner.start(room.id);while(runner.active(room.id))delay(1);assertEquals(listOf(true,false),activity);runner.close()
    }
    @Test fun plannerAllowsCharactersOwnTopicsAndUserMentions(){val text=interactionMessages(c().copy(interaction=c().interaction.copy(continuous=true)),emptyList(),UserProfile(),30).joinToString{it.content};assertTrue(text.contains("不要求老师回复"));assertTrue(text.contains("聊共同兴趣"));assertTrue(text.contains("mentionUser"));assertTrue(text.contains("没有总轮次上限"))}
    @Test fun explicitUserMentionIsPublishedAndSourceMemoryRemainsValid(){val room=c();val j=JSONObject(raw()).getJSONArray("events").getJSONObject(0).put("mentionUser",true);val p=parseInteractionPlan(JSONObject().put("events",JSONArray().put(j)).toString(),room,interactionRoster(room,emptyList()));val result=applyInteractionBeat(room,newInteractionRecord(room,"api","s",0),p,0);assertTrue(result.messages.single().mentionsUser);assertTrue(result.messages.single().text.startsWith("@老师"));assertEquals(1,supportedInteractionMemories(result).size)}
    @Test fun userTargetIsNotMistakenForAnUnknownCharacter(){val room=c();val j=JSONObject(raw()).getJSONArray("events").getJSONObject(0).put("targets",JSONArray().put("user"));val p=parseInteractionPlan(JSONObject().put("events",JSONArray().put(j)).toString(),room,interactionRoster(room,emptyList()));assertTrue(p.beats.single().mentionsUser)}
    @Test fun mentionFlagSurvivesConversationAndPlanBackups(){val room=c();val message=ChatMessage(text="有件事想问你",mine=false,mentionsUser=true);assertTrue(conversationsFromJson(conversationsToJson(listOf(room.copy(messages=listOf(message))))).single().messages.single().mentionsUser);val p=InteractionPlan(interactionRoster(room,emptyList()),listOf(InteractionBeat("a","say","老师",mentionsUser=true)),false,1000,"");assertEquals(p,planFromJson(planJson(p)))}
    @Test fun onlyCompletedOldPlanningLogsAreTrimmed(){val store=DeliveryJobStore(Files.createTempDirectory("trim").toFile());repeat(5){i->store.put(newInteractionRecord(c(),"api","s",i).put("state","done").put("plan",JSONObject()).put("created",i))};val pending=newInteractionRecord(c(),"api","s",6).put("state","paused").put("attempted",true);store.put(pending);store.trimCompletedPlanning(2);assertEquals(3,store.rows().size);assertTrue(store.rows().any{it.getString("id")==pending.getString("id")})}
    @Test fun conclusivelyCompletedEmptyRepliesCanRetryThreeTimes()=runBlocking{val j=newInteractionRecord(c(),"api","source",0);var calls=0;val output=interactionOutput(j,emptyList(),ReplyControl(),{},api={_,_->calls++;if(calls<4)throw CompletedTextError("empty-content",true)else"done"},rpc={error("wrong backend")});assertEquals("done",output);assertEquals(4,calls);assertEquals(3,j.getInt("emptyRetries"))}
    @Test fun unknownNetworkFailuresAreNeverPaidRetries()=runBlocking{val j=newInteractionRecord(c(),"api","source",0);var calls=0;try{interactionOutput(j,emptyList(),ReplyControl(),{},api={_,_->calls++;throw java.io.IOException("unknown network result")},rpc={error("wrong backend")});fail()}catch(_:java.io.IOException){};assertEquals(1,calls);assertTrue(j.getBoolean("attempted"));assertEquals(0,j.optInt("emptyRetries"))}

    @Test fun quotesCanReachEarlierBeatsAndPublicHistoryOnly() {
        val public = ChatMessage(id = "past", text = "发现一只猫", mine = false, mode = "dialogue")
        val whisper = public.copy(id = "secret", detail = "interaction:whisper")
        val withdrawn = public.copy(id = "withdrawn", status = "withdrawn")
        val c = c().copy(messages = listOf(public, whisper, withdrawn))
        val events = JSONArray()
            .put(JSONObject().put("speakerId", "a").put("text", "它趴在贩卖机上").put("replyMessageId", public.id))
            .put(JSONObject().put("speakerId", "b").put("text", "它可真会挑地方").put("replyEvent", 0))
            .put(JSONObject().put("speakerId", "a").put("text", "我也觉得").put("replyEvent", 3).put("replyMessageId", whisper.id))
        val plan = parseInteractionPlan(JSONObject().put("events", events).toString(), c, interactionRoster(c, emptyList()))
        val restored = planFromJson(planJson(plan))
        val row = newInteractionRecord(c, "api", "source", 0)
        val published = restored.beats.indices.fold(c) { room, index -> applyInteractionBeat(room, row, restored, index) }
        assertEquals(listOf(public.id, row.getString("id") + "-beat-0", ""), published.messages.takeLast(3).map { it.replyToId })
        assertEquals(listOf(public.id), interactionQuoteHistory(c).map { it.id })
    }
}
