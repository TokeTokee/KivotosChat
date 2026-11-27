package com.mrfeng.kivotoschat

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CancellationException
import java.util.UUID

class HermesRefreshTest{
    private val cfg=ApiConfig(baseUrl="https://example.com",apiKey="x".repeat(40))
    private val source=hermesConfigScope(cfg)
    private fun record(owner:String="role",mode:String="dialogue",phase:String="reply")=JSONObject().put("scope",source).put("anchor","user1").put("mode",mode).put("phase",phase).put("attempted",true).put("body",JSONObject().put("action","hermes-chat-submit").put("thread",owner).put("id",UUID.randomUUID().toString()))
    private fun conversation(mode:String="dialogue")=Conversation(id="role",name="角色",persona="设定",messages=listOf(ChatMessage(id="user1",text="你好",mine=true,mode=mode)))
    private inner class Harness(count:Int=1){
        val records=(0 until count).associate{(if(it==0)"role"else"role$it") to record(if(it==0)"role"else"role$it")}.toMutableMap()
        var scope=source;var ready=true;var now=1000L;var jobState="running"
        val requests=mutableListOf<JSONObject>();val observations=mutableListOf<Pair<String,HermesTaskObservation>>();val delivered=mutableListOf<String>()
        var query:suspend(JSONObject)->JSONObject={body->JSONObject().put("job",JSONObject().put("id",body.getString("id")).put("thread",body.getString("thread")).put("state",jobState).put("output","{\"message\":\"你好\"}"))}
        var receive:suspend(HermesPendingTask,JSONObject)->Unit={task,_->delivered+=task.owner;records.remove(task.owner);Unit}
        val poller=HermesPendingPoller(
            rows={records.map{HermesPendingTask(it.key,JSONObject(it.value.toString()))}},current={records[it]},source={scope},available={ready},
            rpc={_,body->requests+=JSONObject(body.toString());query(body)},observe={owner,v->observations+=owner to v},deliver={task,job->receive(task,job)},clock={now})
        suspend fun tick(){poller.tick(cfg)}
    }
    @Test fun taskPollingIsFastWhileActiveAndSlowsWhileIdle(){assertEquals(3000L,taskRefreshDelay(true));assertEquals(12000L,taskRefreshDelay(false))}
    @Test fun repeatedConnectionFailuresBackOffButRemainBounded(){assertEquals(6000L,taskRefreshDelay(true,1));assertEquals(12000L,taskRefreshDelay(true,2));assertEquals(24000L,taskRefreshDelay(true,10))}
    @Test fun originalResumeCannotCreateAfterPendingWasRemoved(){assertFalse(originalHermesRequestMatches(null,"id"));val p=record();assertTrue(originalHermesRequestMatches(p,p.getJSONObject("body").getString("id")));p.put("attempted",false);assertFalse(originalHermesRequestMatches(p,p.getJSONObject("body").getString("id")))}
    @Test fun wrongOriginalIdNeverMatches(){assertFalse(originalHermesRequestMatches(record(),UUID.randomUUID().toString()))}
    @Test fun changedModeOrPhaseIsNotSamePending(){val p=record();assertFalse(sameHermesPending(JSONObject(p.toString()).put("mode","story"),p));assertFalse(sameHermesPending(JSONObject(p.toString()).put("phase","memory"),p))}
    @Test fun changedOwnerScopeOrAnchorIsNotSamePending(){val p=record();for(key in listOf("scope","anchor"))assertFalse(sameHermesPending(JSONObject(p.toString()).put(key,"changed"),p));val other=JSONObject(p.toString());other.getJSONObject("body").put("thread","other");assertFalse(sameHermesPending(other,p))}
    @Test fun bothDialogueAndStoryRepliesCanReturnToOriginalMode(){for(mode in listOf("dialogue","story"))assertTrue(recoverableHermesReply(conversation(mode),record(mode=mode),source))}
    @Test fun completedReplyIsNotInsertedTwice(){val c=conversation();val done=ChatMessage(text="已回复",mine=false,mode="dialogue",replyToId="user1");assertFalse(recoverableHermesReply(c.copy(messages=c.messages+done),record(),source))}
    @Test fun interruptedPartialDoesNotBlockOriginalRecovery(){val c=conversation();assertTrue(recoverableHermesReply(c.copy(messages=c.messages+ChatMessage(text="部分",mine=false,mode="dialogue",status="interrupted",replyToId="user1")),record(),source))}
    @Test fun laterUserMessageCannotReceiveOldReply(){val c=conversation();assertFalse(recoverableHermesReply(c.copy(messages=c.messages+ChatMessage(id="user2",text="新问题",mine=true,mode="dialogue")),record(),source))}
    @Test fun withdrawnOrMissingAnchorDoesNotRecover(){val c=conversation();assertFalse(recoverableHermesReply(c.copy(messages=c.messages.map{it.copy(status="withdrawn")}),record(),source));assertFalse(recoverableHermesReply(c.copy(messages=emptyList()),record(),source))}
    @Test fun otherPhasesAreNotRoleReplies(){for(phase in listOf("intent","summary","memory","toolPlan","artifactReview"))assertFalse(recoverableHermesReply(conversation(),record(phase=phase),source))}
    @Test fun wrongConversationOrSourceDoesNotRecover(){assertFalse(recoverableHermesReply(conversation().copy(id="other"),record(),source));assertFalse(recoverableHermesReply(conversation(),record(),"other"))}
    @Test fun unattemptedWorkIsNeverSubmittedByPoller()=runBlocking{val h=Harness();h.records.values.single().put("attempted",false);h.tick();assertTrue(h.requests.isEmpty())}
    @Test fun foregroundOrBusyGatePreventsPolling()=runBlocking{val h=Harness();h.ready=false;h.tick();assertTrue(h.requests.isEmpty())}
    @Test fun wrongServerPreventsPolling()=runBlocking{val h=Harness();h.scope="other";h.tick();assertTrue(h.requests.isEmpty())}
    @Test fun pollingUsesGetForExactOriginalIdOnly()=runBlocking{val h=Harness();val id=h.records.values.single().getJSONObject("body").getString("id");h.tick();h.now+=3000;h.tick();assertEquals(2,h.requests.size);assertTrue(h.requests.all{it.getString("action")=="hermes-get"&&it.getString("id")==id&&it.length()==3});assertTrue(h.delivered.isEmpty())}
    @Test fun completedOriginalIsDeliveredOnce()=runBlocking{val h=Harness();h.jobState="completed";h.tick();h.now+=3000;h.tick();assertEquals(listOf("role"),h.delivered);assertEquals(1,h.requests.size)}
    @Test fun terminalFailureCanBeResolvedWithoutResubmission()=runBlocking{val h=Harness();h.jobState="failed";h.tick();assertEquals(listOf("role"),h.delivered);assertEquals("hermes-get",h.requests.single().getString("action"))}
    @Test fun unknownResultIsOnlyObserved()=runBlocking{val h=Harness();h.jobState="unknown";h.tick();assertTrue(h.delivered.isEmpty());assertEquals("unknown",h.observations.single().second.state);assertEquals(1,h.records.size)}
    @Test fun foreignIdAndThreadAreRejected()=runBlocking{for(field in listOf("id","thread")){val h=Harness();h.jobState="completed";val original=h.query;h.query={b->original(b).also{it.getJSONObject("job").put(field,"foreign")}};h.tick();assertTrue(h.delivered.isEmpty());assertEquals("unavailable",h.observations.single().second.state)}}
    @Test fun changedServerDuringGetCannotPublishOldResult()=runBlocking{val h=Harness();val original=h.query;h.query={b->original(b).also{h.scope="changed"}};h.jobState="completed";h.tick();assertTrue(h.delivered.isEmpty());assertTrue(h.observations.isEmpty())}
    @Test fun replacedPendingDuringGetCannotReceiveOldReply()=runBlocking{val h=Harness();val original=h.query;h.query={b->original(b).also{h.records["role"]=record()}};h.jobState="completed";h.tick();assertTrue(h.delivered.isEmpty());assertTrue(h.observations.isEmpty())}
    @Test fun backgroundTransitionDuringGetDefersDelivery()=runBlocking{val h=Harness();val original=h.query;h.query={b->original(b).also{h.ready=false}};h.jobState="completed";h.tick();assertTrue(h.delivered.isEmpty());assertEquals("completed",h.observations.single().second.state)}
    @Test fun networkFailureKeepsOriginalAndBacksOff()=runBlocking{val h=Harness();h.query={error("offline")};h.tick();h.now+=3000;h.tick();assertEquals(1,h.requests.size);assertEquals(1,h.records.size);h.now+=3000;h.tick();assertEquals(2,h.requests.size);assertTrue(h.requests.all{it.getString("action")=="hermes-get"})}
    @Test fun returningToForegroundChecksImmediatelyDespiteOldBackoff()=runBlocking{val h=Harness();h.query={error("offline")};h.tick();h.poller.foregroundWake();h.tick();assertEquals(2,h.requests.size);assertTrue(h.requests.all{it.getString("action")=="hermes-get"})}
    @Test fun queryCancellationIsNotTurnedIntoFailure()=runBlocking{val h=Harness();h.query={throw CancellationException()};try{h.tick();fail()}catch(_:CancellationException){};assertTrue(h.observations.isEmpty());assertEquals(1,h.records.size)}
    @Test fun multipleOwnersArePolledFairlyInBoundedBatches()=runBlocking{val h=Harness(3);h.tick();assertEquals(2,h.requests.size);h.now+=3000;h.tick();assertEquals(setOf("role","role1","role2"),h.requests.map{it.getString("thread")}.toSet())}
    @Test fun deliveryStartingBusyWorkStopsOtherDeliveries()=runBlocking{val h=Harness(2);h.jobState="completed";h.receive={task,_->h.delivered+=task.owner;h.ready=false};h.tick();assertEquals(1,h.requests.size);assertEquals(1,h.delivered.size)}
}
