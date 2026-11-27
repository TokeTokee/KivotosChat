package com.mrfeng.kivotoschat
import org.junit.Test
import org.junit.Assert.*
class SharedEventsTest {
    @Test fun aiDraftValidatesIdentitySourceAndDoesNotPublish() {
        val raw="""{"event":{"text":"约好去餐厅","planned":true,"participants":["a"],"knownBy":["a"],"sources":["m"]}}"""
        val draft=parseEventDraft(raw,a,listOf(message))!!
        assertTrue(draft.planned)
        assertTrue(a.sharedEvents.isEmpty())
        assertTrue(visibleSharedEvents(listOf(a,b),b).isEmpty())
        assertNull(parseEventDraft("""{"event":null}""",a,listOf(message)))
        for(bad in listOf(raw.replace("[\"m\"]","[\"unknown\"]"),raw.replace("[\"a\"]","[\"b\"]"),raw.replace("true","\"true\""))) {
            try {parseEventDraft(bad,a,listOf(message));fail("Bad proposal") } catch(_:Exception) { }
        }
        val mixed=a.copy(messages=listOf(message.copy(mode="dialogue"),message.copy(id="s",mode="story")),mode="dialogue")
        assertEquals(listOf("m"),eventDraftSources(mixed).map {it.id})
    }
    @Test fun topicRetrievalFindsOlderEventsButNeverBypassesKnowledge() {
        val old=event().copy(id="old",text="在餐厅一起吃拉面",createdAt=1)
        val newer=(2L..7L).map { event().copy(id="new$it",text="在图书馆看书",createdAt=it) }
        val secret=event().copy(id="secret",text="餐厅拉面餐厅拉面",knownBy=setOf("a"),createdAt=99)
        val owner=a.copy(sharedEvents=listOf(old)+newer+secret)
        assertEquals(listOf("old"),visibleSharedEvents(listOf(owner,b),b,"还记得餐厅的拉面吗").map { it.second.id })
        assertEquals(4,visibleSharedEvents(listOf(owner,b),b,"完全无关内容").size)
        assertEquals("new7",visibleSharedEvents(listOf(owner,b),b).first().second.id)
        assertTrue(visibleSharedEvents(listOf(owner,b),stranger,"餐厅拉面").isEmpty())
        assertFalse(sharedEventReference(listOf(owner,b),b,"餐厅拉面").contains("secret"))
        assertTrue(eventQueryTerms("API").contains("api"))
    }
    @Test fun evidenceViewerResolvesOnlyChosenOwnerAndKeepsMissingExplicit() {
        val first=ChatMessage(id="first",text="原文",mine=true,time=1)
        val second=ChatMessage(id="second",text="答复",mine=false,time=2)
        val owner=a.copy(messages=listOf(second,first))
        val rows=eventSourceRows(owner,setOf("second","first","lost"))
        assertEquals(listOf(first,second),rows.messages)
        assertEquals(setOf("lost"),rows.missing)
        assertEquals(setOf("first"),eventSourceRows(null,setOf("first")).missing)
        assertTrue(eventSourceRows(b,setOf("first")).messages.isEmpty())
        assertEquals("优香",eventRoleNames(setOf("a"),listOf(a,b),owner))
        assertEquals("无",eventRoleNames(emptySet(),listOf(a,b),owner))
        assertTrue(eventRoleNames(setOf("deleted"),listOf(a,b),owner).contains("已删除角色"))
    }
    @Test fun knowledgeBrowserShowsAllAllowedEventsAndFiltersWithoutChangingPermissions() {
        val events=(1..7).map {event().copy(id="e$it",text="餐厅记录$it",planned=it%2==0,createdAt=it.toLong())}
        val secret=event().copy(id="hidden",text="餐厅秘密",knownBy=setOf("a"))
        val owner=a.copy(sharedEvents=events+secret)
        val all=listOf(owner,b,stranger)
        assertEquals(7,filterKnownEvents(all,b,"",null).size)
        assertEquals(4,visibleSharedEvents(all,b).size)
        assertEquals(3,filterKnownEvents(all,b,"餐厅",true).size)
        assertEquals(listOf("e7"),filterKnownEvents(all,b,"记录7",false).map {it.second.id})
        assertTrue(filterKnownEvents(all,b,"秘密",null).isEmpty())
        assertTrue(filterKnownEvents(all,stranger,"",null).isEmpty())
    }
    @Test fun batchDraftsKeepPlansSeparateAndRejectInvalidWholeBatch() {
        val item="""{"text":"约好明天吃饭","planned":true,"participants":["a"],"knownBy":["a"],"sources":["m"]}"""
        val occurred=item.replace("约好明天吃饭","今天一起到达餐厅").replace("true","false")
        val drafts=parseEventDrafts("{\"events\":[$item,$occurred]}",a,listOf(message))
        assertEquals(2,drafts.size)
        assertTrue(drafts[0].planned)
        assertFalse(drafts[1].planned)
        assertNotEquals(drafts[0].id,drafts[1].id)
        assertTrue(a.sharedEvents.isEmpty())
        assertTrue(parseEventDrafts("{\"events\":[]}",a,listOf(message)).isEmpty())
        assertEquals(1,parseEventDrafts("{\"event\":$item}",a,listOf(message)).size)
        val third=item.replace("约好明天吃饭","下周去图书馆")
        assertEquals(3,parseEventDrafts("{\"events\":[$item,$occurred,$third]}",a,listOf(message)).size)
        for(raw in listOf("{\"events\":[$item,$occurred,$third,$item]}","{\"events\":[$item,$item]}",
            "{\"events\":[$item,null]}","{\"events\":[$item,${occurred.replace("[\"m\"]","[\"unknown\"]")}]}",
            "{\"events\":[$item,${occurred.replace("[\"a\"]","[\"unknown\"]")}]}")) {
            try {parseEventDrafts(raw,a,listOf(message));fail("Invalid batch accepted") } catch(_:Exception) { }
        }
    }
    @Test fun reviewingOneDraftPreservesOtherDraftsAndConversations() {
        val first=event().copy(id="first")
        val second=event().copy(id="second")
        val drafts=listOf("a" to first,"a" to second,"b" to first)
        assertEquals(listOf("a" to second,"b" to first),removeEventDraft(drafts,"a","first"))
        assertEquals(drafts,removeEventDraft(drafts,"missing","first"))
        val confirmed=saveSharedEvent(a,first)
        assertEquals(listOf(first),confirmed.sharedEvents)
        assertEquals(3,drafts.size)
    }
    @Test fun promptExplicitlyGivesInformedCharacterKnowledgeWithoutClaimingParticipation() {
        val owner=saveSharedEvent(a,event())
        val all=listOf(owner,b,stranger)
        fun record(target: Conversation): org.json.JSONObject {
            val prompt=sharedEventReference(all,target,"什么时候在餐厅")
            return org.json.JSONArray(prompt.substringAfter("<用户确认的共同事件>").substringBefore("</用户确认的共同事件>")).getJSONObject(0)
        }
        val informed=record(b).getJSONArray("currentCharacterKnowledge")
        assertEquals(1,informed.length())
        assertEquals("b",informed.getJSONObject(0).getString("id"))
        assertEquals("已被告知",informed.getJSONObject(0).getString("knowledge"))
        assertEquals("亲历",record(owner).getJSONArray("currentCharacterKnowledge").getJSONObject(0).getString("knowledge"))
        assertEquals("a",record(b).getJSONArray("participants").getJSONObject(0).getString("id"))
        val group=b.copy(members=listOf(GroupMember("a","优香",""),GroupMember("b","诺亚","")))
        val knowledge=record(group).getJSONArray("currentCharacterKnowledge")
        assertEquals(2,knowledge.length())
        assertEquals("亲历",knowledge.getJSONObject(0).getString("knowledge"))
        assertEquals("已被告知",knowledge.getJSONObject(1).getString("knowledge"))
        assertTrue(sharedEventReference(all,stranger,events=listOf(owner.id to event())).isEmpty())
        assertEquals(1,eventAudience(b.copy(mode="dialogue",sceneCast=listOf(GroupMember("x","陌生人","")))).size)
        assertTrue(sharedEventReference(all,b.copy(mode="story",sceneCast=listOf(GroupMember("x","陌生人","")))).isEmpty())
    }
    @Test fun completingPlanRequiresNewEvidenceAndReplacesSameEvent() {
        val plan=event().copy(text="旧计划：明天去餐厅",planned=true)
        val owner=saveSharedEvent(a,plan)
        try {saveSharedEvent(owner,plan.copy(text="已吃饭",planned=false));fail("Missing new evidence") } catch(_:IllegalArgumentException) { }
        val arrived=message.copy(id="new",text="我们已吃完饭",mode="dialogue")
        val updated=saveSharedEvent(owner.copy(messages=owner.messages+arrived),plan.copy(text="实际已在餐厅吃饭",planned=false,sources=setOf("m","new")),now=12345)
        val saved=updated.sharedEvents.single()
        assertEquals(plan.id,saved.id)
        assertFalse(saved.planned)
        assertEquals(listOf(plan),saved.history)
        assertEquals(12345L,saved.updatedAt)
        val prompt=sharedEventReference(listOf(updated,b),b)
        assertTrue(prompt.contains("实际已在餐厅吃饭"))
        assertFalse(prompt.contains("旧计划：明天去餐厅"))
        assertEquals(updated,conversationsFromJson(conversationsToJson(listOf(updated))).single())
    }
    @Test fun correctionsKeepBoundedHistoryAndLatestKnowledgeOnly() {
        var owner=saveSharedEvent(a,event())
        repeat(12) { n -> owner=saveSharedEvent(owner,owner.sharedEvents.single().copy(text="修订$n"),now=n.toLong()) }
        val current=owner.sharedEvents.single()
        assertEquals(10,current.history.size)
        assertTrue(current.history.all {it.history.isEmpty()})
        assertEquals("修订1",current.history.first().text)
        assertEquals(owner,saveSharedEvent(owner,current,now=999))
        val restricted=saveSharedEvent(owner,current.copy(knownBy=setOf("a")))
        assertTrue(visibleSharedEvents(listOf(restricted,b),b).isEmpty())
        val restored=restoreCopies(listOf(restricted,b),emptyMap())
        val event=restored[0].sharedEvents.single()
        assertTrue(event.history.all {it.id==event.id && "a" !in it.knownBy && "b" !in it.knownBy})
        assertTrue(event.history.any {restored[1].id in it.knownBy})
        assertTrue(visibleSharedEvents(restored,restored[1]).isEmpty())
        assertEquals(restored,conversationsFromJson(conversationsToJson(restored)))
    }
    @Test fun legacyEventsLoadWithoutHistoryAndNestedHistoryIsRejected() {
        val rows=sharedEventsJson(listOf(event()))
        val row=rows.getJSONObject(0)
        row.remove("updatedAt");row.remove("history")
        val legacy=sharedEventsFromJson(rows).single()
        assertTrue(legacy.history.isEmpty())
        assertEquals(legacy.createdAt,legacy.updatedAt)
        val nested=org.json.JSONObject(row.toString()).put("history",org.json.JSONArray().put(org.json.JSONObject(row.toString())))
        row.put("history",org.json.JSONArray().put(nested))
        try {sharedEventsFromJson(rows);fail("Nested history") } catch(_:IllegalArgumentException) { }
    }
    @Test fun reviewedDraftCanReplacePlanWithoutPublishingAnotherEvent() {
        val plan=event().copy(planned=true,text="约好吃饭")
        val owner=saveSharedEvent(a,plan).copy(messages=a.messages+message.copy(id="later",mode="dialogue"))
        val draft=event().copy(id="draft",text="已经吃完饭",sources=setOf("later"),knownBy=setOf("a"),mode="dialogue")
        val updated=saveReviewedEvent(owner,draft,plan)
        val saved=updated.sharedEvents.single()
        assertEquals(plan.id,saved.id)
        assertEquals(plan.mode,saved.mode)
        assertEquals(plan.createdAt,saved.createdAt)
        assertEquals(listOf(plan),saved.history)
        assertEquals(setOf("a"),saved.knownBy)
        assertEquals(setOf("later"),saved.sources)
        assertTrue(visibleSharedEvents(listOf(updated,b),b).isEmpty())
        val drafts=listOf("a" to draft,"a" to draft.copy(id="other"))
        assertEquals("other",removeEventDraft(drafts,"a",draft.id).single().second.id)
        assertEquals(2,saveReviewedEvent(owner,draft,null).sharedEvents.size)
        for(changed in listOf(owner.copy(sharedEvents=emptyList()),owner.copy(sharedEvents=listOf(plan.copy(text="已经改过"))))) {
            try {saveReviewedEvent(changed,draft,plan);fail("Stale overwrite") } catch(_:IllegalArgumentException) { }
        }
    }
    @Test fun fullEventStoreStillAllowsDraftForReplacementButRejectsNewSave() {
        val full=a.copy(sharedEvents=(1..50).map {event().copy(id="e$it")})
        val raw="""{"event":{"text":"更新的餐厅经历","planned":false,"participants":["a"],"knownBy":["a"],"sources":["m"]}}"""
        val draft=parseEventDraft(raw,full,listOf(message))!!
        assertEquals(50,saveReviewedEvent(full,draft,full.sharedEvents.first()).sharedEvents.size)
        try {saveReviewedEvent(full,draft,null);fail("Exceeded limit") } catch(_:IllegalArgumentException) { }
    }
    @Test fun pendingDraftsSurviveStorageAndBackupWithoutBecomingSharedMemory() {
        val draft=event()
        val owner=a.copy(pendingEvents=listOf(draft,draft.copy(id="second")))
        val loaded=conversationsFromJson(conversationsToJson(listOf(owner,b)))
        assertEquals(owner,loaded.first())
        assertTrue(visibleSharedEvents(loaded,b).isEmpty())
        val restored=restoreCopies(loaded,emptyMap())
        val recovered=restored.first().pendingEvents.first()
        assertNotEquals(draft.id,recovered.id)
        assertEquals(setOf(restored[0].id,restored[1].id),recovered.knownBy)
        assertEquals(draft.sources,recovered.sources)
        assertTrue(visibleSharedEvents(restored,restored[1]).isEmpty())
        val confirmed=confirmEventDraft(owner,draft,null,draft.id)
        assertEquals(listOf("second"),confirmed.pendingEvents.map {it.id})
        assertEquals(listOf(draft),confirmed.sharedEvents)
        assertEquals(confirmed,conversationsFromJson(conversationsToJson(listOf(confirmed))).single())
        try {confirmEventDraft(confirmed,draft,null,draft.id);fail("Already processed") } catch(_:IllegalArgumentException) { }
    }
    @Test fun pendingDraftReplacementIsOneConversationUpdateAndLegacyLoadsEmpty() {
        val plan=event().copy(planned=true)
        val draft=event().copy(id="draft",sources=setOf("new"))
        val owner=a.copy(sharedEvents=listOf(plan),pendingEvents=listOf(draft),messages=a.messages+message.copy(id="new"))
        val confirmed=confirmEventDraft(owner,draft,plan,draft.id)
        assertTrue(confirmed.pendingEvents.isEmpty())
        assertEquals(plan.id,confirmed.sharedEvents.single().id)
        assertEquals(listOf(plan),confirmed.sharedEvents.single().history)
        val legacy=conversationsToJson(listOf(owner));legacy.getJSONObject(0).remove("pendingEvents")
        assertTrue(conversationsFromJson(legacy).single().pendingEvents.isEmpty())
        try {pendingEventsFromJson(sharedEventsJson(List(4) {event()}));fail("Too many drafts") } catch(_:IllegalArgumentException) { }
    }
    @Test fun relatedDraftSuggestionsRankEvidenceAndStayWithinOwner() {
        val draft=event().copy(id="draft",text="在餐厅吃拉面",sources=setOf("new"))
        val exact=draft.copy(id="exact",sources=setOf("different"))
        val source=draft.copy(id="source",text="准备出门",planned=true)
        val related=draft.copy(id="related",text="约好在餐厅吃拉面",sources=setOf("old"))
        val unrelated=draft.copy(id="unrelated",text="图书馆读书",sources=setOf("other"))
        val c=a.copy(sharedEvents=listOf(unrelated,related,source,exact),pendingEvents=listOf(draft))
        val matches=relatedEventCandidates(c,draft)
        assertEquals(listOf("exact","source","related"),matches.map {it.event.id})
        assertTrue(matches[0].exactText)
        assertEquals(1,matches[1].sharedSources)
        assertTrue(matches[2].sharedTerms>=2)
        assertTrue(relatedEventCandidates(b,draft).isEmpty())
        assertEquals(4,c.sharedEvents.size)
        assertEquals(listOf(draft),c.pendingEvents)
        assertTrue(relatedEventCandidates(a.copy(sharedEvents=listOf(unrelated)),draft).isEmpty())
        assertEquals(3,relatedEventCandidates(c.copy(sharedEvents=List(8) {exact.copy(id="e$it")}),draft).size)
    }
    private val message=ChatMessage(id="m",text="我们到了餐厅",mine=true)
    private val a=Conversation(id="a",name="优香",persona="",messages=listOf(message))
    private val b=Conversation(id="b",name="诺亚",persona="")
    private val stranger=Conversation(id="x",name="其他人",persona="")
    private fun event()=SharedEvent(text="2026年10月17日，优香与老师在餐厅吃饭，后来告知诺亚。",planned=false,participants=setOf("a"),knownBy=setOf("a","b"),sources=setOf("m"),mode="story")
    @Test fun visibilityWorksAcrossModesAndRequiresEveryGroupOrSceneMemberToKnow() {
        val owner=saveSharedEvent(a,event());val all=listOf(owner,b,stranger)
        assertEquals(1,visibleSharedEvents(all,b.copy(mode="dialogue")).size)
        assertEquals(1,visibleSharedEvents(all,b.copy(mode="story")).size)
        assertTrue(visibleSharedEvents(all,stranger).isEmpty())
        val group=Conversation(id="g",name="群",persona="",members=listOf(GroupMember("a","优香",""),GroupMember("b","诺亚","")))
        assertEquals(1,visibleSharedEvents(all,group).size)
        assertTrue(visibleSharedEvents(all,group.copy(members=group.members+GroupMember("x","其他人",""))).isEmpty())
        assertTrue(visibleSharedEvents(all,b.copy(mode="story",sceneCast=listOf(GroupMember("x","其他人","")))).isEmpty())
        assertTrue(sharedEventReference(all,stranger).isEmpty())
        assertTrue(visibleSharedEvents(listOf(a,b),b).isEmpty())
    }
    @Test fun sourceAndKnowledgeValidationAndPlanLabel() {
        for(e in listOf(event().copy(sources=setOf("unknown")),event().copy(knownBy=setOf("b")),event().copy(text=""))) {
            try { saveSharedEvent(a,e);fail("Invalid event") } catch(_:IllegalArgumentException) { }
        }
        val owner=saveSharedEvent(a,event().copy(planned=true))
        assertTrue(sharedEventReference(listOf(owner,b),b).contains("计划，未确认发生"))
        assertEquals(owner,conversationsFromJson(conversationsToJson(listOf(owner))).single())
    }
    @Test fun restoreIsolatesKnownRolesAndPreservesSourceMessages() {
        val original=saveSharedEvent(a,event())
        val restored=restoreCopies(listOf(original,b),emptyMap())
        val e=restored[0].sharedEvents.single()
        assertEquals(setOf(restored[0].id,restored[1].id),e.knownBy)
        assertEquals(setOf(restored[0].id),e.participants)
        assertEquals(setOf("m"),e.sources)
        assertNotEquals(original.sharedEvents.single().id,e.id)
        assertEquals(1,visibleSharedEvents(restored,restored[1]).size)
        assertTrue(visibleSharedEvents(restored,b).isEmpty())
    }
}
