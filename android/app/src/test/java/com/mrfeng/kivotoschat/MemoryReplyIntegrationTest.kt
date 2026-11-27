package com.mrfeng.kivotoschat

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class MemoryReplyIntegrationTest {
    private val chat=configureMemoryLearning(Conversation(id="a",name="优香",persona="",mode="dialogue"),true,4).copy(messages=(1..4).map {ChatMessage(id="u$it",text="我喜欢无糖茶",mine=true,mode="dialogue")})
    private fun memories()=JSONArray().put(JSONObject().put("topic","饮品偏好").put("text","用户喜欢无糖茶").put("evidence",JSONArray().put(JSONObject().put("messageId","u4").put("quote","我喜欢无糖茶"))))

    @Test fun dialogueAttachesCandidatesInTheSingleExistingReplyCall()=runBlocking {
        val plan=planMemoryLearning(chat)!!;var calls=0;var shown="";var candidate:CandidateResult?=null
        val request:ReplyRequest={config,messages,_,_->calls++;assertEquals(ApiConfig().streaming,config.streaming);assertTrue(messages.last().content.contains("memories"));assertEquals(1,Regex("\"u4\"").findAll(messages.joinToString("\n"){it.content}).count());JSONObject().put("message","老师，我知道了。").put("memories",memories()).toString()}
        val reply=generateModeReply(ApiConfig(),emptyList(),"dialogue",ReplyControl(),memoryInstruction=memoryLearningPrompt(chat,plan),onMemoryData={candidate=parseAutomaticMemories(it,plan)},requester=request){shown=it}
        assertEquals(1,calls);assertEquals("老师，我知道了。",reply);assertEquals(reply,shown)
        assertEquals(1,candidate!!.candidates.size);assertTrue(chat.memories.isEmpty())
    }
    @Test fun badOptionalMemoryCallbackDoesNotRepairOrDiscardValidChat()=runBlocking {
        var calls=0
        val request:ReplyRequest={_,_,_,_->calls++;"{\"message\":\"老师，好的。\",\"memories\":\"invalid\"}"}
        val reply=generateModeReply(ApiConfig(),emptyList(),"dialogue",ReplyControl(),onMemoryData={it.getJSONArray("memories")},requester=request){}
        assertEquals("老师，好的。",reply);assertEquals(1,calls)
    }
    @Test fun storyAndGroupDeliverMetadataWithoutAddingAnotherModelRequest()=runBlocking {
        var calls=0;var metadata=0
        val storyRequest:ReplyRequest={_,_,_,_->calls++;JSONObject().put("story","她点了点头。").put("phoneMessage","").put("sceneUpdate",JSONObject.NULL).put("memories",memories()).toString()}
        val story=generateModeReply(ApiConfig(),emptyList(),"story",ReplyControl(),memoryInstruction="可附加memories",onMemoryData={metadata++;assertEquals(1,it.getJSONArray("memories").length())},requester=storyRequest){}
        assertEquals("她点了点头。",story);assertEquals(1,calls)
        val group=chat.copy(members=listOf(GroupMember("b","阿罗娜",""),GroupMember("c","普拉娜","")))
        val groupRequest:ReplyRequest={_,messages,_,_->calls++;assertTrue(messages.last().content.contains("memories"));JSONObject().put("messages",JSONArray().put(JSONObject().put("speakerId","b").put("text","老师，我明白啦。")).put(JSONObject().put("speakerId","c").put("text","收到。"))).put("memories",memories()).toString()}
        val reply=generateGroupReply(ApiConfig(),group,emptyList(),ReplyControl(),memoryInstruction="可附加memories",onMemoryData={metadata++},requester=groupRequest)
        assertEquals(2,calls);assertEquals(2,metadata);assertEquals(listOf("阿罗娜","普拉娜"),reply.map{it.speaker})
    }
    @Test fun existingDialogueRepairDoesNotCollectRejectedDraftMemoriesOrMakeAnExtraExtractionCall()=runBlocking {
        var calls=0;var received:JSONObject?=null
        val request:ReplyRequest={_,_,_,_->calls++;if(calls==1)JSONObject().put("message","（点头）老师好。").put("memories",memories()).toString() else "{\"message\":\"老师好。\"}"}
        val reply=generateModeReply(ApiConfig(),emptyList(),"dialogue",ReplyControl(),onMemoryData={received=it},requester=request){}
        assertEquals(2,calls);assertEquals("老师好。",reply);assertFalse(received!!.has("memories"))
    }
}
