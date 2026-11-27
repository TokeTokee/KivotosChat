package com.mrfeng.kivotoschat
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class ResultRecoveryTest {
    @Test fun httpEnvelopeErrorIsDifferentFromRoleSchemaError(){
        for(raw in listOf("<html>upstream error</html>","{\"error\":\"upstream failed\"}"))try{completionChoice(raw);fail()}catch(e:java.io.IOException){assertTrue(e.message!!.contains("接口未返回兼容的响应包"));assertFalse(e is ReplyFormatException)}
        assertEquals("stop",completionChoice("{\"choices\":[{\"finish_reason\":\"stop\"}]}").getString("finish_reason"))
    }
    @Test fun previewChecksOriginalFileIdentityAndBytes(){
        val bytes="original".toByteArray();val hash=java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it)}
        val v=JSONObject().put("name","结果.csv").put("sha256",hash).put("data",java.util.Base64.getEncoder().encodeToString(bytes))
        assertArrayEquals(bytes,workshopVerifiedBytes(v,"结果.csv",hash))
        for(name in listOf("别的.csv","../结果.csv"))try{workshopVerifiedBytes(v,name,hash);fail()}catch(_:IllegalArgumentException){}
        v.put("data",java.util.Base64.getEncoder().encodeToString("changed".toByteArray()));try{workshopVerifiedBytes(v,"结果.csv",hash);fail()}catch(_:IllegalArgumentException){}
    }
    private val group=Conversation(name="什亭之匣",persona="",mode="dialogue",members=listOf(GroupMember("a","阿罗娜",""),GroupMember("p","普拉娜","")))
    @Test fun malformedGroupDraftGetsOneRepairAndNoDraftMemory()=runBlocking{
        var calls=0;var memory:JSONObject?=null
        val request:ReplyRequest={cfg,messages,_,_->
            calls++;assertTrue(cfg.jsonOutput)
            if(calls==1)"{\"message\":\"老师好\",\"memories\":[\"bad\"]}" else {
                assertTrue(messages.first().content.contains("本轮仅允许"))
                "{\"messages\":[{\"speakerId\":\"a\",\"text\":\"老师好。\"},{\"speakerId\":\"p\",\"text\":\"收到。\"}]}"
            }
        }
        val replies=generateGroupReply(ApiConfig(),group,emptyList(),ReplyControl(),onMemoryData={memory=it},requester=request)
        assertEquals(2,calls);assertEquals(listOf("阿罗娜","普拉娜"),replies.map{it.speaker});assertFalse(memory!!.has("memories"))
    }
    @Test fun invalidRepairStopsAfterThreeRetriesWithUsefulCategory()=runBlocking{
        var calls=0
        val request:ReplyRequest={_,_,_,_->calls++;"{\"messages\":[{\"speakerId\":\"unknown\",\"text\":\"你好\"}]}"}
        try{generateGroupReply(ApiConfig(),group,emptyList(),ReplyControl(),requester=request);fail()}catch(e:ReplyFormatException){assertTrue(friendlyApiError(e).contains("最多3次修复"))}
        assertEquals(4,calls)
    }
    @Test fun networkFailureDoesNotTriggerFormatRepair()=runBlocking{
        var calls=0;val request:ReplyRequest={_,_,_,_->calls++;throw java.io.IOException("HTTP 503")}
        try{generateGroupReply(ApiConfig(),group,emptyList(),ReplyControl(),requester=request);fail()}catch(_:java.io.IOException){}
        assertEquals(1,calls)
    }
    @Test fun cancelledReplyDoesNotRepair()=runBlocking{
        var calls=0;val request:ReplyRequest={_,_,_,_->calls++;throw kotlinx.coroutines.CancellationException()}
        try{generateGroupReply(ApiConfig(),group,emptyList(),ReplyControl(),requester=request);fail()}catch(_:kotlinx.coroutines.CancellationException){}
        assertEquals(1,calls)
    }
    @Test fun fencesAndBomAreAcceptedButTrailingObjectsAreRejected(){
        assertEquals("你好",replyObject("\uFEFF```json\n{\"message\":\"你好\"}\n```").getString("message"))
        for(raw in listOf("{\"message\":\"a\"}{}","{\"message\":","[]"))try{replyObject(raw);fail(raw)}catch(_:ReplyFormatException){}
    }
    @Test fun taskLinkNeverUsesAnotherSource(){val link="mobile-tool:"+JSONObject().put("id","abc").put("source","server1");assertEquals("abc",mobileTaskId(link,"server1"));assertNull(mobileTaskId(link,"server2"));assertNull(mobileTaskId("mobile-tool:broken","server1"))}
    @Test fun queuedAndGeneratingExposeDifferentBottlenecks(){
        val j=JSONObject().put("id","f4632b62-0000-4000-8000-000000000000").put("title","绘图").put("state","queued")
        assertTrue(mobileJobMessage(j).contains("安卓后备未开启"));assertTrue(mobileJobMessage(j,androidRunning=true).contains("后备已开启"))
        val workers=JSONArray().put(JSONObject().put("kind","host").put("online",true))
        assertTrue(mobileJobMessage(j,workers).contains("主电脑执行器在线"))
        j.put("state","generating");assertTrue(mobileJobMessage(j).contains("还未交给执行器"));assertFalse(mobileJobMessage(j).contains("已生成"))
    }
    @Test fun failedTaskKeepsActualErrorAndOriginalId(){val j=JSONObject().put("id","f4632b62-0000-4000-8000-000000000000").put("title","绘图").put("state","failed").put("error","程序生成未完成：模型返回空正文");val text=mobileJobMessage(j);assertTrue(text.contains("f4632b62"));assertTrue(text.contains("空正文"))}
}
