package com.mrfeng.kivotoschat

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.net.SocketTimeoutException

class InteractionEmptyResponseTest {
    private val config=ApiConfig("https://api.deepseek.com","fixture-key","deepseek-v4-pro",jsonOutput=true)
    private fun room()=Conversation(id="group",name="朋友群",persona="",mode="dialogue",members=listOf(GroupMember("a","阿罗娜","开朗"),GroupMember("b","普拉娜","冷静")),interaction=InteractionSettings(kind="group",enabled=true))
    private fun answer()=JSONObject().put("events",JSONArray().put(JSONObject().put("speakerId","a").put("text","刚才说到那本书，我们接着聊吧。"))).toString()
    @Test fun interactionDisablesProviderJsonWithoutChangingGlobalPreferences(){val cfg=interactionApiConfig(config,20);assertFalse(cfg.jsonOutput);assertTrue(config.jsonOutput);assertFalse(cfg.streaming);assertTrue(cfg.disableThinking);assertEquals(180000,cfg.readTimeoutMs);val options=nativeJsonRequest(cfg)!!;assertFalse(options.has("response_format"));assertEquals("disabled",options.getJSONObject("thinking").getString("type"))}
    @Test fun otherStructuredFeaturesKeepExistingJsonMode(){assertEquals("json_object",nativeJsonRequest(config)!!.getJSONObject("response_format").getString("type"))}
    @Test fun whitespaceSubstitutionFixtureBecomesPublishableWithoutProviderJson()=runBlocking{
        val c=room();val j=newInteractionRecord(c,"api","source",0);val cfg=interactionApiConfig(config,20);var calls=0
        val raw=interactionOutput(j,interactionMessages(c,emptyList(),UserProfile(),0),ReplyControl(),{},api={_,_->
            calls++;val content=if(nativeJsonRequest(cfg)!!.has("response_format"))"   "else answer()
            completedReplyText(JSONObject().put("finish_reason","stop").put("message",JSONObject().put("content",content)))
        },rpc={error("not Hermes")})
        val p=parseInteractionPlan(raw,c,interactionRoster(c,emptyList()));val published=applyInteractionBeat(c,j,p,0)
        assertEquals(1,calls);assertEquals(1,published.messages.size);assertTrue(published.messages.single().text.contains("那本书"));assertEquals("prompt-json",j.getString("requestFormat"))
    }
    @Test fun completedEmptyRetryChangesPromptAndPreservesUserInput()=runBlocking{
        val c=room();val messages=interactionMessages(c,emptyList(),UserProfile(),0);val j=newInteractionRecord(c,"api","source",0);val attempts=mutableListOf<List<ApiMessage>>()
        val raw=interactionOutput(j,messages,ReplyControl(),{},api={request,_->attempts+=request;if(attempts.size==1)throw CompletedTextError("empty-content",true)else answer()},rpc={error("not Hermes")})
        assertEquals(2,attempts.size);assertEquals(messages,attempts.first());assertEquals(messages,attempts.last().take(messages.size));assertTrue(attempts.last().last().content.contains("上一份请求已经结束"));assertEquals(answer(),raw)
    }
    @Test fun reasoningIsNeverPromotedToCharacterSpeech(){val choice=JSONObject().put("finish_reason","stop").put("message",JSONObject().put("content","").put("reasoning_content","HIDDEN_REASONING"));try{completedReplyText(choice);fail()}catch(e:CompletedTextError){assertEquals("reasoning-only",e.category);assertFalse(e.message!!.contains("HIDDEN_REASONING"))}}
    @Test fun unknownTimeoutNeverBecomesAnEmptyResponseRetry()=runBlocking{val j=newInteractionRecord(room(),"api","source",0);var calls=0;try{interactionOutput(j,emptyList(),ReplyControl(),{},api={_,_->calls++;throw SocketTimeoutException("fixture")},rpc={error("not Hermes")});fail()}catch(_:SocketTimeoutException){};assertEquals(1,calls);assertTrue(j.getBoolean("attempted"))}
    @Test fun retryLimitAndOriginalModelBoundaryRemainIntact()=runBlocking{val j=newInteractionRecord(room(),"api","source",0);var calls=0;try{interactionOutput(j,emptyList(),ReplyControl(),{},api={_,_->calls++;throw CompletedTextError("empty-content",true)},rpc={error("not Hermes")});fail()}catch(_:CompletedTextError){};assertEquals(4,calls);assertEquals(3,j.getInt("emptyRetries"))}
}
