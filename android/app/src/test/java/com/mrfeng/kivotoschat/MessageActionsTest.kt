package com.mrfeng.kivotoschat

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class MessageActionsTest {
    private val user=ChatMessage(id="u",text="原话",mine=true,mode="dialogue")
    private val reply=ChatMessage(id="r",text="回复",mine=false,replyToId="u",mode="dialogue")
    private fun chat(messages:List<ChatMessage>)=Conversation(id="c",name="C",persona="",messages=messages)
    @Test fun withdrawalDropsLateReplyAndRemovesOriginalFromHistory(){
        val projected=projectWithdrawals(listOf(chat(listOf(user,reply))),setOf("u"),setOf("u")).single()
        assertEquals(listOf("u"),projected.messages.map {it.id})
        assertEquals("withdrawn",projected.messages.single().status)
        assertTrue(compactHistory(projected).isEmpty())
    }
    @Test fun withdrawalDoesNotTouchOtherConversationOrTurn(){
        val next=reply.copy(id="next",replyToId="next-u")
        val other=chat(listOf(reply.copy(id="other",replyToId="else"))).copy(id="b")
        val projected=projectWithdrawals(listOf(chat(listOf(user,reply,next)),other),setOf("u"),setOf("u"))
        assertEquals(listOf("u","next"),projected.first().messages.map {it.id})
        assertEquals(other,projected.last())
    }
    @Test fun alreadySavedOldSnapshotCannotResurrectWithdrawnReply(){
        val stale=listOf(chat(listOf(user,reply)))
        val first=projectWithdrawals(stale,setOf("u"),setOf("u"))
        assertEquals(first,projectWithdrawals(stale,setOf("u"),setOf("u")))
        assertEquals(first,projectWithdrawals(first,setOf("u"),setOf("u")))
    }
    @Test fun legacyRepliesAreAssociatedWithoutTouchingProactiveOrNextTurn(){
        val old=reply.copy(replyToId="")
        val proactive=old.copy(id="p",status="proactive")
        val c=chat(listOf(user,old,proactive,user.copy(id="second"),old.copy(id="next")))
        assertEquals(listOf("r"),associatedReplies(c,user,setOf("u")).map {it.id})
    }
    @Test fun groupAllRepliesAreDiscardedForOriginalTurn(){
        val c=chat(listOf(user,reply,reply.copy(id="r2",speakerId="p")))
        assertEquals(2,associatedReplies(c,user,setOf("u")).size)
        assertTrue(projectWithdrawals(listOf(c),setOf("u"),setOf("u")).single().messages.all {it.mine})
    }
    @Test fun explicitRefusalIsNotRetried()=runBlocking {
        var calls=0
        try {structuredAttempts(ReplyControl(),3,{_,_->calls++;throw ProviderRefusal("content_filter")},{it});fail()}catch(e:ProviderRefusal){assertTrue(e.message!!.contains("content_filter"))}
        assertEquals(1,calls)
    }
    @Test fun malformedJsonGetsAtMostThreeRetries()=runBlocking {
        var calls=0
        try {structuredAttempts(ReplyControl(),3,{_,_->calls++;"{"},::replyObject);fail()}catch(_:ReplyFormatException){}
        assertEquals(4,calls)
    }
    @Test fun successfulRepairDoesNotGenerateExtraCalls()=runBlocking {
        var calls=0
        val result=structuredAttempts(ReplyControl(),3,{_,_->calls++;if(calls==2)"{\"message\":\"原拒绝说明\"}"else"{"},::parseDialogueReply)
        assertEquals(2,calls);assertEquals("原拒绝说明",result.first)
    }
    @Test fun cancelledRequestNeverRepairs()=runBlocking {
        var calls=0;val control=ReplyControl().apply {stop()}
        try {structuredAttempts(control,3,{_,_->calls++;"{}"},::replyObject);fail()}catch(_:kotlinx.coroutines.CancellationException){}
        assertEquals(0,calls)
    }
    @Test fun refusalFieldIsClassifiedBeforeEmptyContent(){
        try{checkProviderRefusal(JSONObject("{\"message\":{\"content\":null,\"refusal\":\"无法完成这项请求\"}}"));fail()}catch(_:ProviderRefusal){}
        checkProviderRefusal(JSONObject("{\"message\":{\"content\":\"正文\",\"refusal\":null},\"finish_reason\":\"stop\"}"))
    }
    @Test fun plainRefusalIsShownWithoutRewritingItsMeaning()=runBlocking {
        var calls=0
        val reply=generateModeReply(ApiConfig(),emptyList(),"dialogue",ReplyControl(),requester={_,_,_,_->calls++;"抱歉，我无法完成这个请求。"}){}
        assertEquals("抱歉，我无法完成这个请求。",reply);assertEquals(1,calls)
    }
    @Test fun truncatedStructuresCannotMasqueradeAsPlainText(){
        for(raw in listOf("{\"message\":","[{}","```json\n{","<html>error"))assertNull(plainReplyBody(raw))
    }
    @Test fun policyErrorEnvelopeIsNotMisreportedAsMissingChoices(){
        try{completionChoice("{\"error\":{\"code\":\"content_policy_violation\",\"message\":\"generation refused\"}}");fail()}catch(_:ProviderRefusal){}
    }
}
