package com.mrfeng.kivotoschat
import org.junit.Test
import org.junit.Assert.*
import org.json.JSONObject
class AttachmentLookupTest {
    @Test fun screenshotRequestSearchesSuppliedDocument(){
        val c=researchChatCommand("找一下里面有没关于bilibili的规则")!!
        assertEquals("analyze",c.operation);assertEquals("bilibili",c.keywords);assertTrue(c.fullSearch)
        assertEquals("research",goalToolRoute("找一下里面有没关于bilibili的规则")?.kind)
    }
    @Test fun fileLookupDoesNotBecomePublicVideo(){assertEquals("B站",localDocumentLookupTerm("查一下文件中关于B站的条款"));assertFalse(localDocumentLookup("去网上找关于bilibili的视频"));assertEquals("video",goalToolRoute("去网上找bilibili的视频")?.kind)}
    @Test fun attachmentNeverSilentlyIgnoredByMediaAutoRoute(){val f=listOf(ChatAttachment("a.txt","规则"));assertFalse(allowAutomaticMediaWithAttachments("video",f,"找bilibili规则"));assertTrue(allowAutomaticMediaWithAttachments("video",f,"去网上找bilibili的视频"));assertTrue(allowAutomaticMediaWithAttachments("python",f,"处理数据"));assertTrue(allowAutomaticMediaWithAttachments("video",emptyList(),"找视频"))}
    @Test fun queuedCompletedAndBlockedStatesStayVisible(){
        val r=JSONObject().put("body",JSONObject().put("id","12345678-original")).put("attempted",true)
        assertTrue(hermesPendingStatus(r,HermesTaskObservation("12345678-original","queued",1)).contains("等待主电脑领取"))
        assertTrue(hermesPendingStatus(r,HermesTaskObservation("12345678-original","completed",1)).contains("正文已收到"))
        assertTrue(hermesPendingStatus(r.put("deliveryBlocked",true),null).contains("显示未完成"))
    }
    @Test fun staleObservationCannotDescribeDifferentTask(){val r=JSONObject().put("body",JSONObject().put("id","new-task")).put("attempted",true);assertFalse(hermesPendingStatus(r,HermesTaskObservation("old-task","completed",1)).contains("已收到"))}
}
