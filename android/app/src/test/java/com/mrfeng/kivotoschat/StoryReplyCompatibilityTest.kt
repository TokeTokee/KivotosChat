package com.mrfeng.kivotoschat

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class StoryReplyCompatibilityTest {
    private val prefix="[剧情模式 · 2026-11-01T17:59:18.515+08:00[Asia/Shanghai]] "
    @Test fun capturedCompleteProviderEnvelopeIsDisplayedOnceWithoutHistoryLabel()=runBlocking {
        for(body in listOf("优香见你眼睛都快睁不开，连忙放下手里的单据。","优香没有马上拒绝，她低头看了看桌上还没理完的文件。")){
            val raw=JSONObject().put("choices",JSONArray().put(JSONObject().put("message",JSONObject().put("role","assistant").put("content",prefix+body)).put("finish_reason","stop"))).toString()
            val choice=completionChoice(raw);checkProviderRefusal(choice)
            var calls=0;var shown="";var phone=0;var scene:JSONObject?=null
            val reply=generateModeReply(ApiConfig(),emptyList(),"story",ReplyControl(),onPhone={phone++},onScene={scene=it},requester={cfg,_,_,_->assertTrue(cfg.jsonOutput);calls++;choice.getJSONObject("message").getString("content")}){shown=it}
            assertEquals(body,reply);assertEquals(body,shown);assertEquals(1,calls);assertEquals(0,phone);assertTrue(scene!!.isNull("sceneUpdate"))
            assertFalse(scene!!.has("memories"));assertFalse(scene!!.has("castUpdate"))
        }
    }
    @Test fun ordinaryStoryAndPlainRefusalKeepTheirExactMeaningWithoutMetadata()=runBlocking {
        for(body in listOf("她看了看你，轻声说：先休息一下。","抱歉，我无法继续这个请求。")){
            var calls=0
            val reply=generateModeReply(ApiConfig(),emptyList(),"story",ReplyControl(),requester={_,_,_,_->calls++;body}){}
            assertEquals(body,reply);assertEquals(1,calls)
        }
    }
    @Test fun validJsonPreservesExplicitMetadataAndOnlyStripsLeadingKnownHistoryTag(){
        val raw=JSONObject().put("story",prefix+"她在纸上写下[剧情模式]，并提到2026-11-01。").put("phoneMessage","我到了。").put("sceneUpdate",JSONObject().put("reason","用户明确确认")).put("memories",JSONArray()).toString()
        val data=storyReplyData(raw)
        assertEquals("她在纸上写下[剧情模式]，并提到2026-11-01。",data.getString("story"))
        assertEquals("我到了。",data.getString("phoneMessage"));assertTrue(data.has("memories"));assertTrue(data.get("sceneUpdate") is JSONObject)
    }
    @Test fun malformedJsonArraysMarkupCodeAndUnknownLabelsStillRequireRepair(){
        for(raw in listOf("{\"story\":","[{\"story\":\"x\"}]","}","]","```json\n{","<html>error","[剧情模式 · broken] 正文",prefix+"{\"story\":","null","true","\"quoted json\"","正文\u0000","字".repeat(200001))){
            assertNull(plainStoryBody(raw))
        }
        assertEquals("她笑了。",plainStoryBody("[剧情模式] 她笑了。"))
        assertNull(plainStoryBody("[对话模式] 她笑了。"))
    }
    @Test fun storyRepairUsesPreviousDraftAndDoesNotRepeatOriginalGeneration()=runBlocking {
        var calls=0;val original=listOf(ApiMessage("user","ORIGINAL_USER_TURN"))
        val reply=generateModeReply(ApiConfig(),original,"story",ReplyControl(),requester={_,messages,_,_->
            calls++
            if(calls==1){assertTrue(messages.any{it.content=="ORIGINAL_USER_TURN"});"{\"story\":"}
            else{assertTrue(messages.any{it.content.contains("previousDraftForFormatOnly")&&it.content.contains("story")});assertTrue(messages.first().content.contains("不重新创作"));assertFalse(messages.any{it.content=="ORIGINAL_USER_TURN"});"{\"story\":\"她点了点头。\",\"sceneUpdate\":null}"}
        }){}
        assertEquals(2,calls);assertEquals("她点了点头。",reply)
    }
    @Test fun repairBudgetStillStopsAfterThreeRepairs()=runBlocking {
        var calls=0
        try{generateModeReply(ApiConfig(),emptyList(),"story",ReplyControl(),requester={_,_,_,_->calls++;"{\"story\":"}){};fail("Invalid story accepted")}
        catch(_:ReplyFormatException){}
        assertEquals(4,calls)
    }
    @Test fun optionalPhoneAndSceneFailureCannotDiscardCompleteStory()=runBlocking {
        var phones=0;var memories=0;var calls=0
        val raw="""{"story":"她点了点头。","phoneMessage":"（旁白）我到了。","sceneUpdate":"invalid"}"""
        val reply=generateModeReply(ApiConfig(),emptyList(),"story",ReplyControl(),onPhone={phones++},onScene={throw IllegalArgumentException("bad optional scene")},onMemoryData={memories++},requester={_,_,_,_->calls++;raw}){}
        assertEquals("她点了点头。",reply);assertEquals(0,phones);assertEquals(1,memories);assertEquals(1,calls)
    }
    @Test fun providerRefusalAndCancellationNeverTriggerFormatRepair()=runBlocking {
        var calls=0
        try{generateModeReply(ApiConfig(),emptyList(),"story",ReplyControl(),requester={_,_,_,_->calls++;throw ProviderRefusal("content_filter")}){};fail()}
        catch(_:ProviderRefusal){}
        assertEquals(1,calls)
        val control=ReplyControl().apply{stop()}
        try{generateModeReply(ApiConfig(),emptyList(),"story",control,requester={_,_,_,_->calls++;"正文"}){};fail()}
        catch(_:CancellationException){}
        assertEquals(1,calls)
    }
    @Test fun storyCompatibilityDoesNotWeakenDialogueOrTaskJsonContracts()=runBlocking {
        try{generateModeReply(ApiConfig(),emptyList(),"dialogue",ReplyControl(),repairRetries=0,requester={_,_,_,_->prefix+"她靠了过来。"}){};fail()}
        catch(_:ReplyFormatException){}
        try{parseTaskIntent(prefix+"她靠了过来。");fail()}catch(_:ReplyFormatException){}
        try{storyReplyData("{\"message\":\"错误模式字段\"}");fail()}catch(_:ReplyFormatException){}
    }
    @Test fun metadataCancellationStillStopsTheReply()=runBlocking {
        var shown=false
        try{generateModeReply(ApiConfig(),emptyList(),"story",ReplyControl(),onScene={throw CancellationException("stop")},requester={_,_,_,_->"她点了点头。"}){shown=true};fail()}
        catch(_:CancellationException){}
        assertFalse(shown)
    }
}
