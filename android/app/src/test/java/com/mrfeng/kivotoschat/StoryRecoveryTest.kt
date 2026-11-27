package com.mrfeng.kivotoschat

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject
import kotlinx.coroutines.runBlocking
import java.time.LocalDate

class StoryRecoveryTest {
    private val c=Conversation(id="role",name="角色",persona="温柔",mode="story",messages=listOf(ChatMessage(id="u",text="窗外刚停雨。",mine=true)))
    private fun job(kind:String="advance",backend:String="hermes")=newLifeJob(c,UserProfile(),kind,"生日",null,"local",backend,"scope",LocalDate.of(2026,11,4))
    @Test fun unresolvedBirthdayDoesNotBlockStoryAdvance(){assertFalse(lifeBlocksRequest(job("greeting").put("state","unknown"),c.id,"advance"));assertFalse(lifeBlocksRequest(job("preview").put("state","waiting"),c.id,"revise"))}
    @Test fun sameStoryJobIsReusedRegardlessAdvanceOrRevision(){val j=job().put("state","waiting");assertTrue(lifeBlocksRequest(j,c.id,"advance"));assertTrue(lifeBlocksRequest(j,c.id,"revise"));assertFalse(lifeBlocksRequest(j,"other","advance"))}
    @Test fun completedFailedAndConflictedJobsDoNotBlockNewPlot(){for(state in listOf("done","failed","conflict","cancelled"))assertFalse(lifeBlocksRequest(job().put("state",state),c.id,"advance"))}
    @Test fun publishedChatRepairsStaleWaitingRecordByOriginalId(){val j=job().put("state","waiting").put("result","她打开窗户。");val updated=applyLifeJob(j,c);assertTrue(lifeAlreadyDelivered(j,updated));assertEquals(updated,applyLifeJob(j,updated));assertFalse(lifeAlreadyDelivered(j,c))}
    @Test fun unknownHermesCanStillBeQueriedWithoutNewSubmission(){assertTrue(lifeNeedsPolling(job().put("state","unknown").put("attempted",true)));assertFalse(lifeNeedsPolling(job(backend="api").put("state","unknown").put("attempted",true)))}
    @Test fun receivedApiRawCanBeRecoveredWithoutInference(){assertTrue(lifeNeedsPolling(job(backend="api").put("state","unknown").put("attempted",true).put("raw","{\"story\":\"原文\"}")))}
    @Test fun sourceAndIdentityErrorsAreTerminalInsteadOfPermanentWaiting(){val j=job().put("state","waiting").put("attempted",true);assertEquals("conflict",lifeFailureState(j,IllegalArgumentException("剧情来源已变化")));assertEquals("conflict",lifeFailureState(j,IllegalStateException("角色已移除")))}
    @Test fun transportTimeoutStaysQueryable(){val j=job().put("state","waiting").put("attempted",true);assertEquals("waiting",lifeFailureState(j,java.net.SocketTimeoutException()));assertEquals("waiting",lifeFailureState(j,IllegalArgumentException("服务器同步失败：HTTP 502")));assertEquals("unknown",lifeFailureState(job(backend="api").put("attempted",true),java.io.IOException()))}
    @Test fun remoteRunningHasItsOwnNonTerminalState(){assertEquals("waiting",lifeFailureState(job().put("attempted",true),LifeStillRunning("queued")));val j=job().put("state","waiting").put("remoteState","queued");assertTrue(lifeProgressText(j).contains("等待主电脑领取"))}
    @Test fun finishedRawFormattingErrorDoesNotRemainWaiting(){assertEquals("failed",lifeFailureState(job().put("raw","not JSON"),IllegalArgumentException("格式错误")))}
    @Test fun repeatedCheckOnlyGetsOriginalTaskAndAppliesOnce()=runBlocking{
        val j=job();val actions=mutableListOf<String>();var done=false
        val rpc:suspend(JSONObject)->JSONObject={body->actions+=body.getString("action");JSONObject().put("job",JSONObject().put("id",j.getString("remoteId")).put("thread","life:role").put("state",if(done)"completed"else"running").put("output","{\"story\":\"她伸手推开了窗户。\",\"sceneUpdate\":null}"))}
        try{hermesLifeOutput(j,listOf(ApiMessage("user","继续剧情")),{},rpc);fail()}catch(e:LifeStillRunning){assertEquals("running",e.remoteState)}
        done=true
        val raw=hermesLifeOutput(j,listOf(ApiMessage("user","继续剧情")),{},rpc)
        assertEquals(raw,hermesLifeOutput(j,listOf(ApiMessage("user","继续剧情")),{},rpc))
        assertEquals(listOf("hermes-chat-submit","hermes-get","hermes-get"),actions)
        val result=applyLifeJob(j.put("result","她伸手推开了窗户。"),c);assertEquals(result,applyLifeJob(j,result))
    }
}
