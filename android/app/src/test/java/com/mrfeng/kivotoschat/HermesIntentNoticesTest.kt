package com.mrfeng.kivotoschat

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class HermesIntentNoticesTest {
    private fun notice(owner:String="a",mode:String="dialogue",id:String="one")=JSONObject().put("owner",owner).put("mode",mode).put("id",id).put("title","未完成").put("message","error")
    @Test fun failureRemainsScopedToItsConversationAndMode(){
        val rows=listOf(notice())
        assertNull(matchingFailure(rows,"b","dialogue"));assertNull(matchingFailure(rows,"a","story"))
        assertEquals("one",matchingFailure(rows,"a","dialogue")!!.getString("id"))
    }
    @Test fun noticePayloadSurvivesSerialization(){
        val original=notice();val reloaded=JSONObject(original.toString())
        assertEquals("error",matchingFailure(listOf(reloaded),"a","dialogue")!!.getString("message"))
    }
    @Test fun repeatedFailureOfSameOriginalDoesNotFloodDialogs(){
        val rows=appendFailureNotice(listOf(notice()),notice().put("message","latest"))
        assertEquals(1,rows.size);assertEquals("latest",rows.single().getString("message"))
    }
    @Test fun noticeRetentionDoesNotGrowUnbounded(){
        var rows=emptyList<JSONObject>()
        repeat(40){rows=appendFailureNotice(rows,notice(id=it.toString()))}
        assertEquals(30,rows.size);assertEquals("10",rows.first().getString("id"))
    }
    @Test fun analysisCannotBeRecoveredAsACharacterReply(){
        val record=JSONObject().put("phase","intent").put("mode","dialogue")
        assertTrue(hermesPhaseMatches(record,"intent"));assertFalse(hermesPhaseMatches(record,"reply"))
        assertFalse(hermesModeMatches(record,"intent","story"))
        assertEquals("快速任务分析",hermesPhaseLabel("intent"))
    }
    @Test fun changedAnalysisSourceCannotReuseOldClassification(){
        val record=JSONObject().put("phase","intent").put("digest","old")
        assertTrue(hermesAuxiliarySourceMatches(record,"intent","old"))
        assertFalse(hermesAuxiliarySourceMatches(record,"intent","changed"))
    }
    @Test fun hermesClassifierUsesExistingRequestProtocolWithoutNewFormatJobs()=runBlocking {
        var calls=0
        val c=Conversation(name="A",persona="",mode="dialogue",fileAssistantEnabled=true,quickTaskRecognition=true)
        val result=generateTaskIntent(ApiConfig(),c,"在电脑写一个txt",ReplyControl(),repairRetries=0){_,messages,_,_->
            calls++;assertTrue(messages.any {it.content.contains("在电脑写一个txt")})
            "{\"kind\":\"computer_files\",\"goal\":\"在电脑写一个txt\"}"
        }
        assertEquals(1,calls);assertEquals("computer_files",result.kind)
    }
    @Test fun malformedHermesResultDoesNotTriggerAnotherPaidSubmission()=runBlocking {
        var calls=0
        val c=Conversation(name="A",persona="",mode="dialogue",fileAssistantEnabled=true,quickTaskRecognition=true)
        try{generateTaskIntent(ApiConfig(),c,"写txt",ReplyControl(),repairRetries=0){_,_,_,_->calls++;"{}"};fail()}catch(_:ReplyFormatException){}
        assertEquals(1,calls)
    }
}
