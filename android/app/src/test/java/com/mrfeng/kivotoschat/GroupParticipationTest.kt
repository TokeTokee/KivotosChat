package com.mrfeng.kivotoschat
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
class GroupParticipationTest {
    private val members=listOf(GroupMember("a","阿罗娜",""),GroupMember("p","普拉娜",""))
    private fun group(text:String,people:List<GroupMember> = members)=Conversation(name="什亭之匣",persona="",mode="dialogue",members=people,messages=listOf(ChatMessage(text=text,mine=true,mode="dialogue")))
    private fun reply(ids:List<String>)=JSONObject().put("messages",JSONArray(ids.map{JSONObject().put("speakerId",it).put("text","你好。理解了。") })).toString()
    @Test fun twoMemberChatDefaultsToTwoDistinctVoices(){assertEquals(GroupTurnCount(2,2),groupTurnCount(members,listOf("今天好开心")))}
    @Test fun screenshotPhrasesRequireBoth(){for(text in listOf("抱抱你们两","抱抱你们俩","你们可以一起回复我们"))assertEquals(GroupTurnCount(2,2),groupTurnCount(members,listOf(text)))}
    @Test fun explicitSingleMentionKeepsOnlyThatMember(){val selected=groupReplyCandidates(members,listOf("@普拉娜 晚上好"));assertEquals(listOf(members[1]),selected);assertEquals(GroupTurnCount(1,1),groupTurnCount(selected,listOf("@普拉娜 晚上好")))}
    @Test fun explicitOnePersonAndNegativeCollectiveAreRespected(){for(text in listOf("只要一个人回复就好","一个人回复就好","你们不用一起回复"))assertEquals(GroupTurnCount(1,1),groupTurnCount(members,listOf(text)))}
    @Test fun allFiveCanReplyWhenExplicitlyRequested(){val all=(1..5).map{GroupMember("$it","角色$it","")};val plan=groupTurnCount(all,listOf("大家都回复我"));assertEquals(GroupTurnCount(5,5),plan);assertEquals(5,parseGroupReply(reply(all.map{it.id}),all,plan.minimum,plan.maximum).size)}
    @Test fun oneVoiceCannotStandInForTwo()=runBlocking{
        var calls=0
        val request:ReplyRequest={_,messages,_,_->calls++;if(calls==1)reply(listOf("a")) else {assertTrue(messages[1].content.contains("一起回复"));reply(listOf("a","p"))}}
        val result=generateGroupReply(ApiConfig(),group("一起回复"),emptyList(),ReplyControl(),requester=request)
        assertEquals(2,calls);assertEquals(listOf("a","p"),result.map{it.speakerId})
    }
    @Test fun validTwoVoicesUseOnlyOneRequest()=runBlocking{
        var calls=0;val request:ReplyRequest={_,_,_,_->calls++;reply(listOf("a","p"))}
        assertEquals(2,generateGroupReply(ApiConfig(),group("抱抱你们俩"),emptyList(),ReplyControl(),requester=request).size);assertEquals(1,calls)
    }
    @Test fun duplicateSpeakerCannotSatisfyTheCount(){try{parseGroupReply(reply(listOf("a","a")),members,2,2);fail()}catch(_:IllegalArgumentException){}}
}
