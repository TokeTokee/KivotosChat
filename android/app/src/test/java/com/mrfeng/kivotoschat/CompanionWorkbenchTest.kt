package com.mrfeng.kivotoschat

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CompanionWorkbenchTest {
    private fun route()=JSONObject().put("id","route-private").put("roleId","role-private").put("kind","private").put("peer","2314697022").put("enabled",true).put("revision",3)
        .put("attemptsToday",2).put("dailyLimit",100).put("mediaEnabled",true).put("stickerSending",true).put("includeReferences",false)
        .put("memory",JSONObject().put("enabled",true).put("autoUse",false)).put("memoryStatus",JSONObject().put("active",2).put("candidates",1))
        .put("context",JSONObject().put("enabled",true)).put("contextStatus",JSONObject().put("count",3))
        .put("turns",JSONObject().put("mergeSeconds",4).put("multiSend",true))
        .put("stickerStatus",JSONObject().put("total",3).put("automatic",2).put("pending",1))
        .put("proactive",JSONObject().put("enabled",false)).put("proactiveStatus",JSONObject().put("reason","未开启"))
        .put("reminders",JSONObject().put("enabled",true)).put("reminderStatus",JSONObject().put("draft",1).put("scheduled",2).put("unknown",0))
    private fun protocol()=JSONObject().put("messagingVersion",6).put("qqStickerVersion",2).put("qqTurnsVersion",1).put("qqMemoryVersion",1).put("qqContextVersion",1).put("qqProactiveVersion",1).put("qqRemindersVersion",2)
    @Test fun featureCatalogKeepsAllSelectedChannelsAndManagementTargets() {
        val rows=companionQqFeatures(route(),protocol())
        assertEquals(companionFeatureIds,rows.map {it.id}.toSet());assertEquals(9,rows.size)
        assertEquals("reminders",rows.first {it.id=="reminders"}.action);assertTrue(rows.all {it.test.isNotBlank()})
    }
    @Test fun absentServerMetadataIsUnknownRatherThanAnOffSwitch() {
        val rows=companionQqFeatures(route(),null);assertTrue(rows.all {it.state=="接口状态未读取" && !it.supported})
        val r=route().put("memory",JSONObject()).put("turns",JSONObject())
        val features=companionQqFeatures(r,protocol())
        assertEquals("设置状态未读取",features.first {it.id=="memory"}.state)
        assertFalse(features.first {it.id=="memory"}.detail.contains("已关闭"))
        assertNull(features.first {it.id=="turns"}.enabled)
    }
    @Test fun oldReminderProtocolDoesNotPretendQuickConfirmationIsSupported() {
        val feature=companionQqFeatures(route(),protocol().put("qqRemindersVersion",1)).first {it.id=="reminders"}
        assertEquals("服务端需升级",feature.state);assertFalse(feature.supported)
    }
    @Test fun intentionallyDisabledFeaturesAreNotReportedAsErrors() {
        val r=route().put("enabled",false).put("stickerSending",false).put("memoryStatus",JSONObject()).put("reminderStatus",JSONObject()).put("stickerStatus",JSONObject())
        assertTrue(companionQqAttention(r).isEmpty())
        assertEquals("未开启",companionQqFeatures(r,protocol()).first {it.id=="proactive"}.state)
    }
    @Test fun pendingItemsPointToTheCorrectExistingManagementPages() {
        val rows=companionQqAttention(route()).associateBy {it.id}
        assertEquals("memory",rows.getValue("memory-candidates").action);assertEquals("reminders",rows.getValue("reminder-draft").action);assertEquals("stickers",rows.getValue("sticker-pending").action)
        assertTrue(rows.values.none {it.problem})
    }
    @Test fun uncertainReminderIsNotDuplicatedAsTheSameLastDeliveryWarning() {
        val r=route().put("reminderStatus",JSONObject().put("unknown",2)).put("last",JSONObject().put("state","unknown").put("delivery_kind","scheduled-reminder"))
        val warnings=companionQqAttention(r).filter {it.problem};assertEquals(1,warnings.size);assertEquals("reminder-unknown",warnings.single().id)
    }
    @Test fun deliveredFallbackIsAnIssueNotASuccessfulCharacterReply() {
        val r=route().put("last",JSONObject().put("state","sent").put("delivery_kind","fallback-generation"))
        val warning=companionQqAttention(r).first {it.id=="delivery"};assertTrue(warning.problem);assertTrue(warning.text.contains("未生成角色回答"))
    }
    @Test fun countsDoNotTurnMissingMalformedOrFractionalValuesIntoZero() {
        assertNull(companionCount(null,"n"));assertNull(companionCount(JSONObject().put("n","4"),"n"));assertNull(companionCount(JSONObject().put("n",true),"n"))
        assertNull(companionCount(JSONObject().put("n",-1),"n"));assertNull(companionCount(JSONObject().put("n",1.5),"n"))
        assertEquals(4,companionCount(JSONObject().put("n",4),"n"))
    }
    @Test fun sourceTrackingSeparatesCredentialsAndRejectsOldServerState() {
        val a=ApiConfig(baseUrl="https://one.test",apiKey="private-key-a");val b=a.copy(apiKey="private-key-b")
        val key=companionSourceKey(a);assertFalse(key.contains("private-key"));assertNotEquals(key,companionSourceKey(b))
        assertEquals(key,companionSourceKey(a.copy(baseUrl="https://one.test/")))
        val state=JSONObject().put("routes",JSONArray());assertSame(state,companionTrustedState(state,key,key));assertNull(companionTrustedState(state,key,companionSourceKey(b)));assertNull(companionTrustedState(state,"",key))
    }
    @Test fun snapshotAgeAndClockRollbackAreVisible() {
        assertTrue(companionSnapshotLabel(0,1000).contains("尚未读取"))
        assertTrue(companionSnapshotLabel(2000,1000).contains("需重新核对"))
        assertTrue(companionSnapshotLabel(1000,400000).contains("较早"))
        assertTrue(companionSnapshotLabel(1000,2000).contains("当时状态"))
    }
    @Test fun reviewScopeSeparatesRoleCopiesServersAndBindings() {
        val key=companionReviewScope("role","server","route")
        assertNotEquals(key,companionReviewScope("copy","server","route"));assertNotEquals(key,companionReviewScope("role","other","route"));assertNotEquals(key,companionReviewScope("role","server","other"))
    }
    @Test fun changedPublicationOrProtocolRequiresReviewButDailyCountsDoNot() {
        val r=route();val basis=companionReviewBasis(r,protocol(),"server","memory")
        assertEquals(basis,companionReviewBasis(JSONObject(r.toString()).put("attemptsToday",9),protocol(),"server","memory"))
        assertNotEquals(basis,companionReviewBasis(JSONObject(r.toString()).put("revision",4),protocol(),"server","memory"))
        assertNotEquals(basis,companionReviewBasis(r,protocol().put("qqMemoryVersion",2),"server","memory"))
        assertNotEquals(basis,companionReviewBasis(r,protocol().put("companionBehaviorVersion",2),"server","memory"))
    }
    @Test fun manualReviewRoundtripNeverDefaultsCorruptInputToPassed() {
        val review=CompanionReview("passed","a".repeat(64),1000)
        assertEquals(review,companionReviewFromJson(companionReviewJson(review).toString()))
        for(raw in listOf(null,"broken","{}","{\"status\":\"passed\",\"basis\":\"bad\",\"time\":1000}"))assertNull(companionReviewFromJson(raw))
    }
    @Test fun staleManualPassIsNotPresentedAsCurrentAcceptance() {
        val review=CompanionReview("passed","a".repeat(64),1000)
        assertEquals("手动标记通过",companionReviewLabel(review,review.basis));assertTrue(companionReviewLabel(review,"b".repeat(64)).contains("需复核"))
        assertEquals("暂不使用",companionReviewLabel(review.copy(status="skipped"),review.basis));assertEquals("待验证",companionReviewLabel(null,review.basis))
    }
    @Test fun statusReportWhitelistExcludesChatPersonaCredentialsAddressesAndRawErrors() {
        val r=route().put("name","private-role-name").put("profile",JSONObject().put("persona","private-persona").put("memories","private-memory"))
            .put("messages",JSONArray().put("private-chat")).put("apiKey","private-key").put("last",JSONObject().put("state","unknown").put("error","private-error-body"))
        val report=companionStatusReport(listOf(r),protocol().put("url","https://private.example"),1000,"secret-source","private-owner",emptyMap(),2000)
        for(secret in listOf("2314697022","private-role-name","private-persona","private-memory","private-chat","private-key","private-error-body","private.example","secret-source","private-owner","route-private"))assertFalse(secret,report.contains(secret))
        assertTrue(report.contains("****7022"));assertTrue(report.contains("待确认1"));assertTrue(report.contains("待验证"))
    }
    @Test fun reportDoesNotInheritAnotherRolesPassedMarks() {
        val r=route();val source="source";val basis=companionReviewBasis(r,protocol(),source,"chat")
        val foreign=companionReviewScope("other-role",source,r.getString("id"))+":chat"
        val report=companionStatusReport(listOf(r),protocol(),1000,source,"role",mapOf(foreign to CompanionReview("passed",basis,1000)),2000)
        assertFalse(report.contains("手动标记通过"));assertTrue(report.contains("待验证"))
    }
    @Test fun unreadReportDoesNotClaimAnEmptyAccountOrAWorkingInterface() {
        val report=companionStatusReport(emptyList(),null,0,"source","role",emptyMap(),2000)
        assertTrue(report.contains("没有已读取"));assertTrue(report.contains("未读取"));assertFalse(report.contains("手动标记通过"))
    }
}
