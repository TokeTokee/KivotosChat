package com.mrfeng.kivotoschat
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlinx.coroutines.runBlocking
import org.json.JSONObject

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28])
class HermesReplyDeliveryTest{
    private val members=listOf(GroupMember("a","阿罗娜",""),GroupMember("b","普拉娜",""))
    private val group=Conversation(id="group",name="什亭之匣",persona="",mode="dialogue",members=members)
    private val raw="""{"messages":[{"speakerId":"a","text":"今天有点想老师早点休息。"},{"speakerId":"b","text":"我也希望您留些休息时间。"}]}"""
    private fun record(text:String=raw,phase:String="reply")="Hermes模型正文 · $phase\n2026-11-02T15:15:52.624068Z\n$text"
    @Test fun screenshotShapedGroupReplyRestoresBothIdentities(){val rows=hermesRawMessages(group,"file",record());assertEquals(listOf("a","b"),rows.map{it.speakerId});assertEquals(listOf("阿罗娜","普拉娜"),rows.map{it.speaker});assertTrue(rows.all{it.mode=="dialogue"&&it.time==java.time.Instant.parse("2026-11-02T15:15:52.624068Z").toEpochMilli()})}
    @Test fun duplicateRestoreDoesNotDuplicateOrMoveToTheEnd(){val later=ChatMessage(text="后来的消息",mine=true,time=Long.MAX_VALUE);val c=group.copy(messages=listOf(later));val r=hermesRawMessages(c,"file",record());val once=mergeHermesRaw(c,r);val twice=mergeHermesRaw(once,r);assertEquals(3,twice.messages.size);assertEquals(later,twice.messages.last())}
    @Test fun alreadyDisplayedReplyIsNotInsertedAgainWithANewId(){val r=hermesRawMessages(group,"file",record());val c=group.copy(messages=r.map{it.copy(id="live-"+it.speakerId,time=it.time+1000)});assertEquals(c.messages,mergeHermesRaw(c,r).messages)}
    @Test fun unknownSpeakerIsNeverMappedToAnotherRole(){assertThrows(Exception::class.java){hermesRawMessages(group,"file",record(raw.replace("\"a\"","\"unknown\"")))}}
    @Test fun summaryCannotBecomeAChatReply(){assertThrows(Exception::class.java){hermesRawMessages(group,"file",record(phase="summary"))}}
    @Test fun groupDataCannotBeShownInASingleRoleOrStoryByGuessing(){assertThrows(Exception::class.java){hermesRawMessages(group.copy(members=emptyList()),"file",record())};assertThrows(Exception::class.java){hermesRawMessages(group.copy(mode="story"),"file",record())}}
    @Test fun singleAndStoryRepliesKeepTheirMode(){assertEquals("你好",hermesRawMessages(group.copy(members=emptyList()),"s",record("{\"message\":\"你好\"}")).single().text);assertEquals("story",hermesRawMessages(group.copy(mode="story"),"t",record("{\"story\":\"她走近桌旁。\",\"sceneUpdate\":null}")).single().mode)}
    @Test fun receivedHermesOutputIsReusedWithoutNetworkAndRetainedUntilChatSave()=runBlocking{
        val store=HermesChatStore(RuntimeEnvironment.getApplication());val cfg=ApiConfig(baseUrl="https://example.com",apiKey="x".repeat(40));val owner="cached-test"
        val p=JSONObject().put("scope",hermesConfigScope(cfg)).put("anchor","u").put("phase","reply").put("mode","dialogue").put("attempted",true).put("receivedOutput",raw).put("deliveryBlocked",true).put("body",JSONObject().put("id","original").put("thread",owner))
        store.save(owner,p)
        try{var callback="";val r=hermesChatReply(store,owner,"u",cfg,listOf(ApiMessage("user","原问题")),ReplyControl(),existingId="original",onText={callback=it});assertEquals(raw,r);assertEquals(raw,callback);assertEquals(raw,store.pending(owner)!!.getString("receivedOutput"))}finally{store.clear(owner)}
    }
    @Test fun cachedOutputStillChecksOriginalScopeAndAnchor()=runBlocking{
        val store=HermesChatStore(RuntimeEnvironment.getApplication());val cfg=ApiConfig(baseUrl="https://example.com",apiKey="x".repeat(40));val owner="wrong-test"
        store.save(owner,JSONObject().put("scope",hermesConfigScope(cfg)).put("anchor","old").put("phase","reply").put("attempted",true).put("receivedOutput",raw).put("body",JSONObject().put("id","original").put("thread",owner)))
        try{var failed=false;try{hermesChatReply(store,owner,"new",cfg,listOf(ApiMessage("user","问题")),ReplyControl(),onText={fail("wrong anchor callback")})}catch(_:IllegalArgumentException){failed=true};assertTrue(failed);assertNotNull(store.pending(owner))}finally{store.clear(owner)}
    }
}
