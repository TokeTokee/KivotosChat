package com.mrfeng.kivotoschat

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SharedKnowledgeTest {
    private val event=SharedEvent(id="e",text="一起到星海餐厅吃饭",planned=false,participants=setOf("a"),knownBy=setOf("a","b"),sources=setOf("proof"),mode="story",createdAt=1)
    private val a=Conversation(id="a",name="优香",persona="",messages=listOf(ChatMessage(id="proof",text="不应上传的原私聊",mine=true)),sharedEvents=listOf(event))
    private val b=Conversation(id="b",name="诺亚",persona="")
    private val x=Conversation(id="x",name="陌生角色",persona="")
    private fun row(target:Conversation=b.copy(cloudSharedEvents=true))=sharedCloudProjection(listOf(a,target,x),target).records.getJSONObject(0)
    private fun rejected(block:()->Unit){try{block();fail("invalid change accepted")}catch(_:IllegalArgumentException){}}

    @Test fun knowledgeOnlyRevisionPreservesFactAndProofEvenAfterSourceRemoval() {
        val missingProof=a.copy(messages=emptyList())
        val changed=reviseEventKnowledge(missingProof,event,setOf("a","b","x"),10).sharedEvents.single()
        assertEquals(event.copy(knownBy=setOf("a","b","x"),updatedAt=10,history=listOf(event)),changed)
        assertEquals(missingProof,reviseEventKnowledge(missingProof,event,event.knownBy))
        assertTrue(sharedEventReference(listOf(a.copy(sharedEvents=listOf(changed)),x),x).contains("已被告知"))
    }
    @Test fun staleEditsAndRemovingParticipantAreRejected() {
        rejected {reviseEventKnowledge(a,event,setOf("b"))}
        rejected {reviseEventKnowledge(a.copy(sharedEvents=emptyList()),event,setOf("a"))}
        rejected {reviseEventKnowledge(a,event.copy(text="old"),setOf("a"))}
    }
    @Test fun metadataRevisionHistoryIsBoundedAndNonrecursive() {
        var current=a
        repeat(15){n->val e=current.sharedEvents.single();current=reviseEventKnowledge(current,e,if(n%2==0)setOf("a") else setOf("a","b"),n+10L)}
        val e=current.sharedEvents.single()
        assertEquals(10,e.history.size)
        assertTrue(e.history.all {it.history.isEmpty()})
        assertEquals(event.text,e.text)
    }
    @Test fun defaultIsLocalOnlyAndUnknownRoleGetsNoSummary() {
        assertEquals(0,sharedCloudProjection(listOf(a,b),b).records.length())
        assertEquals(0,sharedCloudProjection(listOf(a,x),x.copy(cloudSharedEvents=true)).records.length())
        assertFalse(b.cloudSharedEvents)
    }
    @Test fun cloudProjectionContainsAuthorizedSummaryAndNotPrivateProofOrKnowledgeLists() {
        val r=row()
        assertEquals(event.text,r.getString("text"))
        assertEquals("已被告知",r.getJSONObject("audiences").getJSONArray("dialogue").getJSONObject(0).getString("knowledge"))
        assertEquals("亲历",row(a.copy(cloudSharedEvents=true)).getJSONObject("audiences").getJSONArray("dialogue").getJSONObject(0).getString("knowledge"))
        for(secret in listOf("knownBy","sources","history","proof","不应上传的原私聊"))assertFalse(r.toString().contains(secret))
    }
    @Test fun sceneAudienceRequiresEveryoneToKnowButPrivateDialogueStillWorks() {
        val target=b.copy(cloudSharedEvents=true,sceneCast=listOf(GroupMember("x","陌生角色","")))
        val audiences=row(target).getJSONObject("audiences")
        assertTrue(audiences.has("dialogue"));assertFalse(audiences.has("story"))
        val informed=reviseEventKnowledge(a,event,setOf("a","b","x"))
        val next=sharedCloudProjection(listOf(informed,target,x),target).records.getJSONObject(0).getJSONObject("audiences")
        assertEquals(2,next.getJSONArray("story").length())
        val group=target.copy(members=listOf(GroupMember("b","诺亚","")))
        assertEquals(0,sharedCloudProjection(listOf(informed,group),group).records.length())
    }
    @Test fun plansUsePlannedParticipationAndNeverClaimAlreadyExperienced() {
        val planned=event.copy(planned=true)
        assertEquals("计划参与",eventKnowledgeLabel(planned,"a"))
        assertEquals("未授权知情",eventKnowledgeLabel(planned,"x"))
        val target=a.copy(sharedEvents=listOf(planned),cloudSharedEvents=true)
        val r=sharedCloudProjection(listOf(target,b),target).records.getJSONObject(0)
        assertTrue(r.getBoolean("planned"))
        assertEquals("计划参与",r.getJSONObject("audiences").getJSONArray("story").getJSONObject(0).getString("knowledge"))
    }
    @Test fun projectionUsesCurrentRevisionAndWithdrawalDropsRecord() {
        val revoked=reviseEventKnowledge(a,event,setOf("a"),10)
        assertEquals(0,sharedCloudProjection(listOf(revoked,b),b.copy(cloudSharedEvents=true)).records.length())
        assertEquals(0,sharedCloudProjection(listOf(a.copy(sharedEvents=emptyList()),b),b.copy(cloudSharedEvents=true)).records.length())
        val target=b.copy(cloudSharedEvents=true)
        val newer=reviseEventKnowledge(a,event,setOf("a","b","x"),20)
        assertEquals(20,sharedCloudProjection(listOf(newer,target),target).records.getJSONObject(0).getLong("updatedAt"))
    }
    @Test fun boundedProjectionPrefersRecentUpdatesAndReportsOmissions() {
        val owner=a.copy(sharedEvents=(1..20).map {event.copy(id="e$it",updatedAt=it.toLong())})
        val target=b.copy(cloudSharedEvents=true)
        val p=sharedCloudProjection(listOf(owner,target),target)
        assertEquals(20,p.eligible);assertEquals(12,p.records.length());assertEquals(8,p.omitted)
        assertEquals("e20",p.records.getJSONObject(0).getString("eventId"))
        val large=owner.copy(sharedEvents=owner.sharedEvents.map {it.copy(text="文".repeat(1500))})
        val bounded=sharedCloudProjection(listOf(large,target),target)
        assertTrue(bounded.records.toString().toByteArray(Charsets.UTF_8).size<=MAX_SHARED_CLOUD_BYTES)
        assertTrue(bounded.omitted>8)
    }
    @Test fun revocationAtomicallyMarksOptedInCloudRecipientsIncludingNowIneligibleOnes() {
        val target=b.copy(cloudSharedEvents=true)
        val before=listOf(a,target,x)
        val revoked=reviseEventKnowledge(a,event,setOf("a"),10)
        val next=markSharedEventSync(before,listOf(revoked,target,x),setOf("b","x"))
        assertTrue(next[1].sharedEventSyncPending)
        assertFalse(next[2].sharedEventSyncPending)
        assertFalse(next[2].cloudSharedEvents)
        assertEquals(0,sharedCloudProjection(next,next[1]).records.length())
        val removed=markSharedEventSync(before,listOf(target,x),setOf("b"))
        assertTrue(removed[0].sharedEventSyncPending)
    }
    @Test fun flagOffStillQueuesRemoteClearAndOrdinaryMessagesDoNotDirtySummary() {
        val target=b.copy(cloudSharedEvents=true)
        val before=listOf(a,target)
        assertTrue(markSharedEventSync(before,listOf(a,b),setOf("b"))[1].sharedEventSyncPending)
        val ordinary=a.copy(messages=a.messages+ChatMessage(text="new",mine=true))
        assertFalse(markSharedEventSync(before,listOf(ordinary,target),setOf("b"))[1].sharedEventSyncPending)
        assertFalse(markSharedEventSync(before,listOf(a.copy(sharedEvents=emptyList()),target),emptySet())[1].sharedEventSyncPending)
    }
    @Test fun pendingAndErrorSurviveSaveButRestoredCopiesDoNotInheritCloudAccess() {
        val target=b.copy(cloudSharedEvents=true,sharedEventSyncPending=true,sharedEventSyncError="网络未确认",sharedEventSyncAt=10,sharedEventSyncRetryAt=20)
        val roundtrip=conversationsFromJson(conversationsToJson(listOf(a,target)))
        assertEquals(target,roundtrip[1])
        assertTrue(sharedEventSyncStatus(roundtrip[1]).contains("待确认"))
        val restored=restoreCopies(roundtrip,emptyMap())[1]
        assertFalse(restored.cloudSharedEvents);assertFalse(restored.sharedEventSyncPending)
        assertEquals("",restored.sharedEventSyncError);assertEquals(0,restored.sharedEventSyncAt)
    }
    @Test fun legacyDataDefaultsOffAndActualCloudPayloadProjectsAcrossConversations() {
        val raw=conversationsToJson(listOf(b))
        for(key in listOf("cloudSharedEvents","sharedEventSyncPending","sharedEventSyncError","sharedEventSyncAt","sharedEventSyncRetryAt"))raw.getJSONObject(0).remove(key)
        assertFalse(conversationsFromJson(raw).single().cloudSharedEvents)
        val target=b.copy(cloudSharedEvents=true)
        val payload=cloudRolePayload(target,OutreachSettings(),true,listOf(a,target,x))
        assertEquals(1,payload.getJSONArray("sharedEventContext").length())
        assertFalse(payload.toString().contains("不应上传的原私聊"))
        assertEquals(0,cloudRolePayload(b,OutreachSettings(),true,listOf(a,b)).getJSONArray("sharedEventContext").length())
    }
}
