package com.mrfeng.kivotoschat
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class MessagingTest {
    private val c=Conversation(id="role",name="测试角色",persona="身份设定",messages=listOf(ChatMessage(text="手机私人聊天绝不能发布",mine=true)),memories=listOf(MemoryEntry(topic="偏好",text="确认过的偏好")))
    private fun route(value:Conversation=c,kind:String="private",users:String="",refs:Boolean=false)=qqRoutePayload(value,"route","20000",kind,users,true,50,refs,0)
    private fun rejects(block:()->Unit){try{block();fail("invalid accepted")}catch(_:IllegalArgumentException){}}
    @Test fun defaultPublishIncludesPersonaAndPreferencesButNeverPhoneHistory() {
        val payload=route();val profile=payload.getJSONObject("profile")
        assertEquals("身份设定",profile.getString("persona"));assertEquals("",profile.getString("memories"))
        assertFalse(profile.has("messages"));assertFalse(payload.toString().contains("手机私人聊天"))
        assertFalse(profile.getJSONObject("knowledgeContext").getBoolean("enabled"));assertFalse(profile.getJSONObject("worldBook").getBoolean("enabled"))
    }
    @Test fun privateBindingAllowlistIsExactlyTheChosenPeer() {
        assertEquals(listOf("20000"),qqAllowedUsers("private","20000","30000,40000"))
        assertEquals("20000",route().getJSONArray("allowedUsers").getString(0))
    }
    @Test fun groupRequiresExplicitMembersAndNormalizesSeparators() {
        assertEquals(listOf("20000","30000","40000"),qqAllowedUsers("group","50000","20000，30000 40000,20000"))
        rejects{route(kind="group")};rejects{qqAllowedUsers("group","50000",(10000..10020).joinToString(","))}
    }
    @Test fun invalidIdsAndModesCannotBecomeAnOutboundDestination() {
        for(id in listOf("0","1234","https://example.com","20000/../send_group_msg","20000\n","2000000000000000"))rejects{qqAllowedUsers("private",id,"")}
        rejects{qqAllowedUsers("channel","20000","20000")}
    }
    @Test fun groupSourceConversationCannotPublishItsCastAsOneAccount() {
        rejects{route(c.copy(members=listOf(GroupMember("other","其他角色",""))))}
    }
    @Test fun explicitReferencesAreStillLimitedToApprovedContext() {
        val withRefs=route(refs=true).getJSONObject("profile")
        assertTrue(withRefs.getString("memories").contains("确认过的偏好"))
        assertFalse(withRefs.toString().contains("手机私人聊天"))
    }
    @Test fun locallyAvailableButUnselectedNotesAreNeverPublished() {
        val note=KnowledgeDoc(id="note",title="私人笔记",text="未允许上传的笔记正文")
        val value=c.copy(knowledgeBook=KnowledgeBook(true,2400,listOf(note)))
        assertFalse(route(value,refs=true).toString().contains(note.text))
        val allowed=value.copy(knowledgeCloud=KnowledgeCloud(true,setOf("note")))
        assertTrue(route(allowed,refs=true).toString().contains(note.text))
        assertFalse(route(allowed,refs=false).toString().contains(note.text))
    }
    @Test fun payloadCarriesAnExplicitRevisionAndQuotaAndNoTools() {
        val body=qqRoutePayload(c,"route","20000","private","",false,200,true,3)
        assertEquals(3,body.getInt("expectedRevision"));assertEquals(200,body.getInt("dailyLimit"));assertFalse(body.getBoolean("enabled"))
        assertFalse(body.has("tools"));assertFalse(body.has("apiKey"));rejects{qqRoutePayload(c,"route","20000","private","",true,201,false,0)}
    }
    @Test fun uncertainDeliveryIsNotDisplayedAsSuccess() {
        assertTrue(qqDeliveryLabel("unknown").contains("未确认"));assertFalse(qqDeliveryLabel("unknown").contains("已确认"))
        assertTrue(qqDeliveryLabel("sent").contains("协议端已确认"));assertTrue(qqDeliveryLabel("failed").contains("已停止"))
    }
    @Test fun independentRepeatedBindingsDoNotReusePhoneMessagesOrIdentifiers() {
        val p=route();val copy=JSONObject(p.toString())
        assertFalse(copy.getJSONObject("profile").has("messages"));assertEquals("role",copy.getString("roleId"));assertEquals("route",copy.getString("id"))
        assertEquals(c.messages.single().text,"手机私人聊天绝不能发布")
    }
    @Test fun imagePublicationRequiresAnExplicitBindingOptionAndRetryCountIsBounded() {
        val defaults=route();assertFalse(defaults.getBoolean("mediaEnabled"));assertEquals(2,defaults.getInt("generationRetries"))
        val enabled=qqRoutePayload(c,"route","20000","private","",true,100,false,1,true,3)
        assertTrue(enabled.getBoolean("mediaEnabled"));assertEquals(3,enabled.getInt("generationRetries"))
        rejects{qqRoutePayload(c,"route","20000","private","",true,100,false,1,true,4)}
    }
    @Test fun retryingAndServiceNoticesAreDistinguishedFromCharacterReplies() {
        assertTrue(qqDeliveryLabel("retrying").contains("重试"))
        assertTrue(qqRecordDeliveryLabel("sent","fallback-generation").contains("未生成角色回答"))
        assertTrue(qqRecordDeliveryLabel("sent","vision").contains("协议端已确认"))
        assertTrue(qqRecordDeliveryLabel("unknown","fallback-generation").contains("未确认"))
    }
    @Test fun expressionSendingDefaultsOffAndFrequencyIsBounded() {
        val body=route();assertFalse(body.getBoolean("faceSending"));assertFalse(body.getBoolean("stickerSending"));assertEquals(3,body.getInt("expressionEvery"))
        val enabled=qqRoutePayload(c,"route","20000","private","",true,100,false,1,true,2,true,true,5)
        assertTrue(enabled.getBoolean("faceSending"));assertTrue(enabled.getBoolean("stickerSending"));assertEquals(5,enabled.getInt("expressionEvery"))
        rejects{qqRoutePayload(c,"route","20000","private","",true,100,false,1,true,2,true,true,0)}
    }
    @Test fun stickerUploadPublishesOnlyTheChosenBytesAndBinding() {
        val bytes=byteArrayOf(1,2,3)
        val body=qqStickerPayload("route",2," 开心 ","happy",bytes)
        assertEquals("route",body.getString("routeId"));assertEquals(2,body.getInt("revision"));assertEquals("开心",body.getString("label"))
        assertArrayEquals(bytes,java.util.Base64.getDecoder().decode(body.getString("data")))
        assertFalse(body.has("profile"));assertFalse(body.has("messages"));assertFalse(body.has("url"))
    }
    @Test fun stickerUploadRejectsUnknownMoodsAndOversizedOrEmptyImages() {
        rejects{qqStickerPayload("route",2,"图片","unknown",byteArrayOf(1))}
        rejects{qqStickerPayload("route",2,"图片","smile",byteArrayOf())}
        rejects{qqStickerPayload("route",2,"图片","smile",ByteArray(141*1024))}
    }
    @Test fun automaticCollectionIsOptInAndRequiresImageReading() {
        assertFalse(route().getBoolean("stickerCollect"))
        val enabled=qqRoutePayload(c,"route","20000","private","",true,100,false,1,true,2,true,true,3,true)
        assertTrue(enabled.getBoolean("stickerCollect"));assertFalse(enabled.toString().contains("手机私人聊天"))
        rejects{qqRoutePayload(c,"route","20000","private","",true,100,false,1,false,2,true,true,3,true)}
    }
    @Test fun qqProactiveIsIndependentAndOffByDefault() {
        val options=route().getJSONObject("proactive")
        assertFalse(options.getBoolean("enabled"));assertEquals(60,options.getInt("min"));assertEquals(5,options.getInt("limit"))
        assertFalse(options.has("messages"));assertFalse(options.has("apiKey"))
    }
    @Test fun proactiveGroupNeedsSeparateConsentAndSupportsOvernightWindow() {
        val p=QqProactiveOptions(enabled=true,min=1,max=2,start=22,end=6)
        rejects{qqProactiveJson(p,"group")}
        assertTrue(qqProactiveJson(p.copy(groupConsent=true),"group").getBoolean("groupConsent"))
        assertTrue(qqProactiveJson(p,"private").getBoolean("enabled"))
    }
    @Test fun proactiveIntervalsAndSpendingBoundsAreValidated() {
        rejects{qqProactiveJson(QqProactiveOptions(min=0),"private")}
        rejects{qqProactiveJson(QqProactiveOptions(min=60,max=30),"private")}
        rejects{qqProactiveJson(QqProactiveOptions(start=9,end=9),"private")}
        rejects{qqProactiveJson(QqProactiveOptions(limit=101),"private")}
        rejects{qqProactiveJson(QqProactiveOptions(maxUnanswered=11),"private")}
    }
    @Test fun visualCollectionRequiresSeparateOptInAndItsPrerequisites() {
        assertFalse(route().getBoolean("stickerVisualCollect"))
        val body=qqRoutePayload(c,"route","20000","private","",true,100,false,1,mediaEnabled=true,stickerCollect=true,stickerVisualCollect=true)
        assertTrue(body.getBoolean("stickerVisualCollect"))
        rejects{qqRoutePayload(c,"route","20000","private","",true,100,false,1,mediaEnabled=true,stickerVisualCollect=true)}
    }
    @Test fun turnOptionsArePerBindingAndPreserveLegacyImmediateReplyByDefault() {
        val defaults=route().getJSONObject("turns")
        assertEquals(0,defaults.getInt("mergeSeconds"));assertFalse(defaults.getBoolean("judgeEnabled"));assertFalse(defaults.getBoolean("multiSend"))
        val body=qqRoutePayload(c,"route","20000","private","",true,100,false,1,turns=QqTurnOptions(4,true,true,3,2))
        assertEquals(4,body.getJSONObject("turns").getInt("mergeSeconds"));assertEquals(2,body.getJSONObject("turns").getInt("gapSeconds"))
        assertFalse(body.toString().contains("手机私人聊天"))
    }
    @Test fun indefiniteWaitAndUnboundedSegmentSettingsCannotBePublished() {
        rejects{qqTurnJson(QqTurnOptions(0,true))};rejects{qqTurnJson(QqTurnOptions(31))}
        rejects{qqTurnJson(QqTurnOptions(maxParts=9))};rejects{qqTurnJson(QqTurnOptions(gapSeconds=0))}
        assertEquals(30,qqTurnJson(QqTurnOptions(30,true,true,5,5)).getInt("mergeSeconds"))
    }
    @Test fun partialAndMergedMessagesAreNotDisplayedAsWholeReplySuccess() {
        assertTrue(qqDeliveryLabel("partial").contains("部分"));assertFalse(qqDeliveryLabel("partial").contains("已确认"))
        assertTrue(qqDeliveryLabel("merged").contains("合并"));assertTrue(qqDeliveryLabel("pending").contains("等待"))
    }
    @Test fun qqMemoryNeedsSeparateConsentAndDoesNotPublishPhoneHistory() {
        assertFalse(route().getJSONObject("memory").getBoolean("enabled"))
        rejects{qqMemoryJson(QqMemoryOptions(autoUse=true))}
        val value=qqRoutePayload(c,"route","20000","private","",true,100,false,1,memory=QqMemoryOptions(true,true))
        assertTrue(value.getJSONObject("memory").getBoolean("autoUse"));assertFalse(value.toString().contains("手机私人聊天"))
    }
    @Test fun manualQqMemoryEditCarriesSeparateSourceAndMemoryRevisions() {
        val r=route().put("revision",3)
        val item=JSONObject().put("id","a".repeat(32)).put("revision",5).put("sender","20000")
        val edit=qqMemorySavePayload(r,item,"20000"," 宠物 "," 猫叫小雪 ","profile",3)
        assertEquals(5,edit.getInt("memoryRevision"));assertEquals(3,edit.getInt("revision"));assertEquals("猫叫小雪",edit.getString("text"))
        assertFalse(edit.has("source_quote"));assertFalse(edit.has("profile"));assertFalse(edit.has("messages"))
        rejects{qqMemorySavePayload(r,item,"30000","宠物","猫叫小雪","profile",3)}
    }
    @Test fun qqMemoryManualInputBoundsAndAccountScopeAreCheckedBeforePublishing() {
        val r=route();rejects{qqMemorySavePayload(r,null,"20000","x".repeat(41),"正文","note",1)}
        rejects{qqMemorySavePayload(r,null,"20000","主题","x".repeat(241),"note",1)}
        rejects{qqMemorySavePayload(r,null,"20000","主题","正文","unknown",1)}
        val body=qqMemorySavePayload(r,null,"20000","主题","正文","note",1)
        assertEquals("",body.getString("memoryId"));assertEquals(0,body.getInt("memoryRevision"))
    }

    @Test fun topicContextIsSeparateAndOffUnlessExplicitlyEnabled() {
        assertFalse(route().getJSONObject("context").getBoolean("enabled"))
        val body=qqRoutePayload(c,"route","20000","private","",true,100,false,1,contextEnabled=true)
        assertTrue(body.getJSONObject("context").getBoolean("enabled"));assertFalse(body.getJSONObject("memory").getBoolean("enabled"))
        assertFalse(body.toString().contains("手机私人聊天"))
    }
    @Test fun topicRemovalRequiresTheExactLoadedBindingAndContextEpoch() {
        val r=route();val state=JSONObject().put("routeId","route").put("revision",3).put("epoch",9)
        val item=JSONObject().put("id","a".repeat(64))
        val body=qqContextAction("context-remove",r,state,item)
        assertEquals(3,body.getInt("revision"));assertEquals(9,body.getInt("epoch"));assertEquals(item.getString("id"),body.getString("topicId"))
        rejects{qqContextAction("context-clear",r,null)}
        rejects{qqContextAction("context-clear",r,JSONObject(state.toString()).put("routeId","other"))}
        assertFalse(qqContextAction("context-list",r,null).has("epoch"))
    }
    @Test fun automaticMemoryModeDoesNotConfusePendingWithActive() {
        assertTrue(qqMemoryModeLabel(false,false).contains("关闭"))
        assertTrue(qqMemoryModeLabel(true,false).contains("待审核"))
        assertTrue(qqMemoryModeLabel(true,true).contains("直接启用"))
    }

    @Test fun qqRemindersAreIndependentAndNeedSeparateGroupConsent() {
        assertFalse(route().getJSONObject("reminders").getBoolean("enabled"))
        rejects{qqReminderJson(QqReminderOptions(true,false),"group")}
        assertTrue(qqReminderJson(QqReminderOptions(true,true),"group").getBoolean("enabled"))
        assertTrue(qqReminderJson(QqReminderOptions(true,false),"private").getBoolean("enabled"))
    }
    @Test fun reminderSaveUsesPreviewedTimeAndIdempotencyKeyWithoutPhoneHistory() {
        val r=route();val state=JSONObject().put("routeId","route").put("revision",2)
        val preview=JSONObject().put("routeId","route").put("revision",2).put("due",1793000600).put("sender","20000").put("text","检查报告").put("kind","reminder")
        val body=qqReminderSavePayload(r,state,null,preview,"request-once")
        assertEquals(1793000600.0,body.getDouble("due"),0.0);assertEquals("request-once",body.getString("requestId"));assertFalse(body.has("messages"));assertFalse(body.has("profile"))
        rejects{qqReminderSavePayload(r,state,null,JSONObject(preview.toString()).put("sender","30000"),"request-once")}
    }
    @Test fun reminderMutationsCarryItemRevisionAndCannotCrossBinding() {
        val r=route();val state=JSONObject().put("routeId","route").put("revision",4)
        val item=JSONObject().put("id","a".repeat(32)).put("revision",7)
        val body=qqReminderMutation("reminder-cancel",r,state,item)
        assertEquals(7,body.getInt("itemRevision"));assertEquals(4,body.getInt("revision"))
        rejects{qqReminderMutation("reminder-cancel",r,JSONObject(state.toString()).put("routeId","other"),item)}
    }

    @Test fun thumbnailCacheScopeIncludesServerCredentialRouteAndContentIdentity() {
        val id="a".repeat(64);val key=qqThumbnailCacheKey("https://one","secret","route",id)
        assertEquals(64,key.length);assertFalse(key.contains("secret"))
        assertNotEquals(key,qqThumbnailCacheKey("https://two","secret","route",id))
        assertNotEquals(key,qqThumbnailCacheKey("https://one","other","route",id))
        assertNotEquals(key,qqThumbnailCacheKey("https://one","secret","other",id))
    }
    @Test fun thumbnailSourceChecksActualImageDigestAndBinding() {
        val bytes="GIF89a-test-source".toByteArray();val id=qqThumbDigest(bytes)
        val response=JSONObject().put("routeId","route").put("stickerId",id).put("data",java.util.Base64.getEncoder().encodeToString(bytes))
        assertArrayEquals(bytes,qqThumbnailSource(response,"route",id))
        rejects{qqThumbnailSource(response,"other",id)}
        rejects{qqThumbnailSource(JSONObject(response.toString()).put("data",java.util.Base64.getEncoder().encodeToString("different".toByteArray())),"route",id)}
    }
    @Test fun thumbnailRequestsCannotUsePathsOrExceedImageByteBudget() {
        rejects{qqThumbnailCacheKey("https://one","token","route","../private")}
        val id="a".repeat(64);val response=JSONObject().put("routeId","route").put("stickerId",id).put("data","a".repeat(1400001))
        rejects{qqThumbnailSource(response,"route",id)}
    }
    @Test fun hermesBindingIsExplicitAndDoesNotPublishPhoneHistory(){
        val value=qqRoutePayload(c,"route","20000","private","",true,50,false,0,replyBackend="hermes")
        assertEquals("hermes",value.getString("replyBackend"));assertFalse(value.toString().contains("手机私人聊天"))
        assertEquals("deepseek",route().getString("replyBackend"))
    }
    @Test fun unknownBackendCannotBeSaved(){
        rejects{qqRoutePayload(c,"route","20000","private","",true,50,false,0,replyBackend="other")}
    }
    @Test fun helperAndWaitingStatusNeverPretendToBeHermesReply(){
        assertTrue(qqBackendName("cloud-vision").contains("识图"))
        val state=JSONObject().put("backend","hermes").put("jobId","12345678-original").put("state","waiting-capacity")
        val text=qqHermesRecordLabel(state);assertTrue(text.contains("12345678"));assertTrue(text.contains("队列"));assertFalse(text.contains("已收到最终回复"))
    }
}
