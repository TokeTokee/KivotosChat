package com.mrfeng.kivotoschat

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.net.SocketTimeoutException

class LifeTextRequestTest {
    private fun job(kind:String="advance")=JSONObject().put("kind",kind).put("backend","api").put("state","new")
    private val config=ApiConfig("https://api.deepseek.com","fake-test-key","deepseek-v4-pro")
    private val messages=listOf(ApiMessage("system","你是一位角色。"),ApiMessage("user","继续下一段。"))
    private fun choice(content:Any?=JSONObject.NULL,reason:String="stop")=JSONObject().put("message",JSONObject().put("content",content)).put("finish_reason",reason)
    private fun empty(c:JSONObject):CompletedTextError=try{completedReplyText(c);error("expected empty result")}catch(e:CompletedTextError){e}

    @Test fun lifeUsesPlainCompletionAndDisablesOfficialThinkingWithoutJson()=runBlocking {
        val j=job();var calls=0
        val text=lifeApiOutput(j,config,messages,ReplyControl(),{},requester={cfg,request,_,_->
            calls++;assertFalse(cfg.streaming);assertFalse(cfg.jsonOutput);assertTrue(cfg.disableThinking)
            val extra=nativeJsonRequest(cfg)!!;assertFalse(extra.has("response_format"));assertEquals("disabled",extra.getJSONObject("thinking").getString("type"))
            assertEquals(messages,request.take(2));assertTrue(request.last().content.contains("不返回JSON"));"她推开窗，让雨后的风吹了进来。"
        })
        assertEquals(1,calls);assertEquals(text,j.getString("raw"));assertEquals(text,lifeResultText(j,text))
    }
    @Test fun nativePlainOptionsNeverLeakToOtherProvider(){assertNull(nativeJsonRequest(config.copy(baseUrl="https://example.com/v1",disableThinking=true)));assertNull(nativeJsonRequest(config));assertTrue(nativeJsonRequest(config.copy(jsonOutput=true))!!.has("response_format"))}
    @Test fun completeWhitespaceIsClassifiedInsteadOfLostRequest(){val e=empty(choice("  \n  "));assertEquals("empty-content",e.category);assertTrue(e.retryable);assertEquals("failed",lifeFailureState(job().put("attempted",true),e))}
    @Test fun emptyAndRefusalDiagnosticsRemainVisible(){for(e in listOf(CompletedTextError("empty-content",true),CompletedTextError("reasoning-only",true),CompletedTextError("unsupported-content",false),ProviderRefusal("declined")))assertEquals(e.message,friendlyApiError(e))}
    @Test fun reasoningOnlyNeverBecomesDisplayedStory(){val c=choice().also{it.getJSONObject("message").put("reasoning_content","private reasoning")};val e=empty(c);assertEquals("reasoning-only",e.category);assertFalse(e.message!!.contains("private reasoning"));assertTrue(e.retryable)}
    @Test fun arrayTextContentIsReadInOrder(){val parts=JSONArray().put(JSONObject().put("type","text").put("text","她打开窗。\n")).put(JSONObject().put("type","output_text").put("text","雨停了。"));assertEquals("她打开窗。\n雨停了。",completedReplyText(choice(parts)))}
    @Test fun mixedContentIsNotSilentlyDiscarded(){val parts=JSONArray().put(JSONObject().put("type","image_url").put("image_url","secret"));val e=empty(choice(parts));assertEquals("unsupported-content",e.category);assertFalse(e.retryable);assertFalse(e.message!!.contains("secret"))}
    @Test fun toolCallsAreNotRetriedOrExecuted(){val c=choice(reason="tool_calls");c.getJSONObject("message").put("tool_calls",JSONArray().put(JSONObject().put("id","x")));val e=empty(c);assertEquals("tool-calls",e.category);assertFalse(e.retryable)}
    @Test fun providerRefusalIsPreservedBeforeContentParsing(){val c=choice("  ");c.getJSONObject("message").put("refusal","declined");try{completedReplyText(c);fail()}catch(e:ProviderRefusal){assertTrue(e.message!!.contains("declined"))}}
    @Test fun outputLimitIsNotMisreportedAsEmpty(){try{completedReplyText(choice("partial","length"));fail()}catch(e:java.io.IOException){assertFalse(e is CompletedTextError);assertTrue(e.message!!.contains("长度限制"))}}
    @Test fun completedEmptyRetriesUpToThreeThenPublishesOneResult()=runBlocking {
        val j=job();var calls=0
        val result=lifeApiOutput(j,config,messages,ReplyControl(),{},requester={_,_,_,_->calls++;if(calls<=3)throw CompletedTextError("empty-content",true);"她拿起了桌上的信。"})
        assertEquals(4,calls);assertEquals(3,j.getInt("emptyRetries"));assertEquals(4,j.getInt("apiAttempts"));assertEquals("她拿起了桌上的信。",result)
        assertEquals(result,lifeApiOutput(j,config,messages,ReplyControl(),{},requester={_,_,_,_->error("must reuse") }))
    }
    @Test fun fourEmptyResponsesEndAsFailureAndDoNotRemainUnknown()=runBlocking {
        val j=job();var calls=0
        try{lifeApiOutput(j,config,messages,ReplyControl(),{},requester={_,_,_,_->calls++;throw CompletedTextError("empty-content",true)});fail()}catch(e:CompletedTextError){assertEquals("failed",lifeFailureState(j,e))}
        assertEquals(4,calls);assertEquals("failed",j.getString("state"));assertFalse(j.getBoolean("attempted"));assertFalse(lifeBlocksRequest(j.put("owner","a"),"a","advance"));assertFalse(lifeNeedsPolling(j))
    }
    @Test fun retryBudgetSurvivesProcessResume()=runBlocking {
        val j=job().put("emptyRetries",2);var calls=0
        try{lifeApiOutput(j,config,messages,ReplyControl(),{},requester={_,_,_,_->calls++;throw CompletedTextError("empty-content",true)});fail()}catch(_:CompletedTextError){}
        assertEquals(2,calls);assertEquals(3,j.getInt("emptyRetries"))
    }
    @Test fun timeoutAfterEmptyRetryIsNotReplayed()=runBlocking {
        val j=job();var calls=0
        try{lifeApiOutput(j,config,messages,ReplyControl(),{},requester={_,_,_,_->calls++;if(calls==1)throw CompletedTextError("empty-content",true)else throw SocketTimeoutException()});fail()}catch(e:SocketTimeoutException){assertEquals("unknown",lifeFailureState(j,e))}
        assertEquals(2,calls);assertTrue(j.getBoolean("attempted"))
        try{lifeApiOutput(j,config,messages,ReplyControl(),{},requester={_,_,_,_->calls++;"wrong"});fail()}catch(_:IllegalArgumentException){}
        assertEquals(2,calls)
    }
    @Test fun refusalHasNoAutomaticRetry()=runBlocking {
        val j=job();var calls=0
        try{lifeApiOutput(j,config,messages,ReplyControl(),{},requester={_,_,_,_->calls++;throw ProviderRefusal("no")});fail()}catch(e:ProviderRefusal){assertEquals("failed",lifeFailureState(j,e))}
        assertEquals(1,calls)
    }
    @Test fun unsupportedEnvelopeHasNoAutomaticRetry()=runBlocking {
        var calls=0;try{lifeApiOutput(job(),config,messages,ReplyControl(),{},requester={_,_,_,_->calls++;throw CompletedTextError("unsupported-content",false)});fail()}catch(_:CompletedTextError){}
        assertEquals(1,calls)
    }
    @Test fun stoppingPreventsAnyAdditionalAttempt()=runBlocking {
        val control=ReplyControl();var calls=0
        try{lifeApiOutput(job(),config,messages,control,{},requester={_,_,_,_->calls++;control.stop();throw CompletedTextError("empty-content",true)});fail()}catch(_:CancellationException){}
        assertEquals(1,calls)
    }
    @Test fun legacyEmptyUnknownEndsWithoutResubmission(){val j=job().put("state","unknown").put("attempted",true).put("error","接口未返回文本回复，请检查模型和接口兼容性。");assertTrue(repairLegacyEmptyLife(j));assertEquals("failed",j.getString("state"));assertFalse(repairLegacyEmptyLife(j))}
    @Test fun legacyRepairNeverTouchesRealTimeoutHermesOrSavedText(){for(j in listOf(job().put("state","unknown").put("error","timeout"),job().put("backend","hermes").put("state","unknown").put("error","接口未返回文本回复"),job().put("state","unknown").put("error","接口未返回文本回复").put("raw","saved")))assertFalse(repairLegacyEmptyLife(j))}
    @Test fun existingStructuredDraftStillReadsWithoutAnotherInference(){assertEquals("她走向门口。",lifeResultText(job(),"{\"story\":\"她走向门口。\",\"sceneUpdate\":null}"));assertEquals("生日快乐，老师。",lifeResultText(job("preview"),"{\"message\":\"生日快乐，老师。\"}"))}
    @Test fun plainBlessingMustStillMatchItsOccasion(){val j=job("preview");validateLifeContent(j,lifeResultText(j,"祝老师生日快乐。"));try{validateLifeContent(j,lifeResultText(j,"你要继续聊餐厅吗？"));fail()}catch(_:IllegalArgumentException){}}
}
