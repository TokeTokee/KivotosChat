package com.mrfeng.kivotoschat

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.runBlocking

class KnowledgeCloudTest {
    private val a=KnowledgeDoc(id="a",title="青岚计划",text="青岚计划预算240元。接待室在北门。",scope="dialogue")
    private val b=KnowledgeDoc(id="b",title="私人未授权",text="不应上传的标记",scope="both")
    private val c=Conversation(id="role",name="角色",persona="设定",knowledgeBook=KnowledgeBook(true,2400,listOf(a,b)),knowledgeCloud=KnowledgeCloud(true,setOf("a")))
    private fun rejects(block:()->Unit){try{block();fail("invalid accepted")}catch(_:IllegalArgumentException){}}
    @Test fun defaultOffDoesNotUploadAnyText() {
        val ctx=knowledgeCloudContext(c.copy(knowledgeCloud=KnowledgeCloud()))
        assertFalse(ctx.getBoolean("enabled"));assertEquals(0,ctx.getJSONArray("documents").length())
        assertFalse(ctx.toString().contains(a.text))
    }
    @Test fun onlyExplicitEnabledAllowlistIsUploadedWithoutPaths() {
        val ctx=knowledgeCloudContext(c);val doc=ctx.getJSONArray("documents").getJSONObject(0)
        assertEquals(setOf("id","title","text","scope"),doc.keys().asSequence().toSet())
        assertFalse(ctx.toString().contains(b.text));assertEquals("dialogue",doc.getString("scope"))
        assertEquals(0,knowledgeCloudContext(c.copy(knowledgeBook=c.knowledgeBook.copy(documents=listOf(a.copy(enabled=false),b)))).getJSONArray("documents").length())
    }
    @Test fun bookPauseCloudDisableAndGroupsSendClearProjection() {
        for(v in listOf(c.copy(knowledgeCloud=c.knowledgeCloud.copy(enabled=false)),c.copy(knowledgeBook=c.knowledgeBook.copy(enabled=false)),c.copy(members=listOf(GroupMember(id="other",name="他人",persona=""))))) {
            val ctx=knowledgeCloudContext(v);assertFalse(ctx.getBoolean("enabled"));assertEquals(0,ctx.getJSONArray("documents").length())
        }
    }
    @Test fun capacityFailsWholeUploadAndCanStillBeRevoked() {
        val large=c.copy(knowledgeBook=c.knowledgeBook.copy(documents=listOf(a.copy(text="中".repeat(100000)))))
        rejects{knowledgeCloudContext(large)}
        assertEquals(0,knowledgeCloudContext(large.copy(knowledgeCloud=KnowledgeCloud())).getJSONArray("documents").length())
    }
    @Test fun dirtyStateTracksSelectedContentAndRevocationOnly() {
        fun mark(next:Conversation)=markKnowledgeCloudSync(listOf(c),listOf(next),setOf(c.id)).single().knowledgeCloud.pending
        assertTrue(mark(c.copy(knowledgeBook=c.knowledgeBook.copy(documents=listOf(a.copy(text="新正文"),b)))))
        assertTrue(mark(c.copy(knowledgeBook=c.knowledgeBook.copy(enabled=false))))
        assertTrue(mark(c.copy(knowledgeCloud=c.knowledgeCloud.copy(enabled=false))))
        assertFalse(mark(c.copy(knowledgeBook=c.knowledgeBook.copy(documents=listOf(a,b.copy(text="其他修改"))))))
        assertFalse(mark(c.copy(knowledgeBook=c.knowledgeBook.copy(documents=listOf(a.copy(updatedAt=1,sourceName="新来源"),b)))))
    }
    @Test fun unownedAndUnselectedDocumentsDoNotStartSync() {
        assertFalse(markKnowledgeCloudSync(listOf(c),listOf(c.copy(knowledgeBook=KnowledgeBook())),emptySet()).single().knowledgeCloud.pending)
        val off=c.copy(knowledgeCloud=KnowledgeCloud())
        assertFalse(markKnowledgeCloudSync(listOf(off),listOf(off.copy(knowledgeBook=KnowledgeBook())),setOf(c.id)).single().knowledgeCloud.pending)
    }
    @Test fun addingNewDocumentDoesNotGrantItPermission() {
        val next=c.copy(knowledgeBook=upsertKnowledgeDoc(c.knowledgeBook,KnowledgeDoc(title="新笔记",text="新正文")))
        assertEquals(1,knowledgeCloudContext(next).getJSONArray("documents").length())
        assertFalse(markKnowledgeCloudSync(listOf(c),listOf(next),setOf(c.id)).single().knowledgeCloud.pending)
    }
    @Test fun storagePreservesPendingButRestoreCopiesRevokePermission() {
        val saved=c.copy(knowledgeCloud=c.knowledgeCloud.copy(pending=true,error="断网",syncedAt=100,retryAt=200))
        assertEquals(saved,conversationsFromJson(conversationsToJson(listOf(saved))).single())
        val restored=restoreCopies(listOf(saved),emptyMap()).single()
        assertEquals(KnowledgeCloud(),restored.knowledgeCloud)
        assertFalse(restored.knowledgeBook.enabled)
    }
    @Test fun oldBackupDefaultsOffAndWrongTypesAreRejected() {
        val data=conversationsToJson(listOf(c));data.getJSONObject(0).remove("knowledgeCloud")
        assertEquals(KnowledgeCloud(),conversationsFromJson(data).single().knowledgeCloud)
        val root=JSONObject().put("knowledgeCloud",knowledgeCloudJson(c.knowledgeCloud).put("enabled","true"))
        rejects{knowledgeCloudFromConversation(root)}
    }
    @Test fun revisionIsSensitiveToContentScopeAndBudgetAndHasNoAmbiguousFields() {
        val rev=knowledgeCloudContext(c).getString("revision")
        val changedBudget=c.copy(knowledgeBook=c.knowledgeBook.copy(budget=1000))
        val changedScope=c.copy(knowledgeBook=c.knowledgeBook.copy(documents=listOf(a.copy(scope="story"),b)))
        for(v in listOf(changedBudget,changedScope))assertNotEquals(rev,knowledgeCloudContext(v).getString("revision"))
        assertNotEquals(knowledgeCloudRevision(true,1000,JSONArray().put(JSONObject().put("id","ab").put("title","c").put("scope","both").put("text","文"))),knowledgeCloudRevision(true,1000,JSONArray().put(JSONObject().put("id","a").put("title","bc").put("scope","both").put("text","文"))))
    }
    @Test fun actualCloudPayloadContainsOnlyAuthorizedKnowledge() {
        val body=cloudRolePayload(c,OutreachSettings(),true).toString()
        assertTrue(body.contains(a.text));assertFalse(body.contains(b.text));assertFalse(body.contains("sourceName"))
    }
    @Test fun oldServerPreflightSendsNoKnowledgeBodyAndDoesNotRetry()=runBlocking {
        val requests=mutableListOf<Pair<String,String>>()
        try {
            cloudRoleExchange(ApiConfig(),c,OutreachSettings(),true,listOf(c),transport={_,path,body,_->requests+=path to body.toString();JSONObject().put("proactiveVersion",7)})
            fail("old server accepted")
        }catch(_:IllegalArgumentException){}
        assertEquals(listOf("/cloud/status"),requests.map {it.first});assertFalse(requests.single().second.contains(a.text))
    }
    @Test fun supportedServerReceivesAllowlistOnlyAfterMetadataPreflight()=runBlocking {
        val paths=mutableListOf<String>()
        val (payload,_)=cloudRoleExchange(ApiConfig(),c,OutreachSettings(),true,listOf(c),transport={_,path,body,_->paths+=path;if(path.endsWith("status"))JSONObject().put("proactiveVersion",8) else {assertFalse(body.toString().contains(b.text));JSONObject()}})
        assertEquals(listOf("/cloud/status","/cloud/sync"),paths);assertTrue(payload.toString().contains(a.text))
    }
    @Test fun pendingRevocationStillRequiresServerSupportAndSendsEmptyDocuments()=runBlocking {
        val off=c.copy(knowledgeCloud=c.knowledgeCloud.copy(enabled=false,pending=true))
        val (payload,_)=cloudRoleExchange(ApiConfig(),off,OutreachSettings(),true,listOf(off),transport={_,path,_,_->if(path.endsWith("status"))JSONObject().put("proactiveVersion",8) else JSONObject()})
        assertEquals(0,payload.getJSONObject("knowledgeContext").getJSONArray("documents").length())
    }
    @Test fun legacyRolesWithNoKnowledgeAuthorizationKeepExistingSyncPath()=runBlocking {
        val off=c.copy(knowledgeCloud=KnowledgeCloud());val paths=mutableListOf<String>()
        cloudRoleExchange(ApiConfig(),off,OutreachSettings(),true,listOf(off),transport={_,path,body,_->paths+=path;assertFalse(body.toString().contains(a.text));JSONObject()})
        assertEquals(listOf("/cloud/sync"),paths)
    }
    @Test fun wholePayloadLimitPreventsNginx413BeforeAnyTextUpload()=runBlocking {
        val large=c.copy(persona="设".repeat(28000),knowledgeBook=c.knowledgeBook.copy(documents=listOf(a.copy(text="中".repeat(55000)))))
        assertTrue(knowledgeCloudContext(large).toString().toByteArray(Charsets.UTF_8).size<MAX_CLOUD_KNOWLEDGE_BYTES)
        val paths=mutableListOf<String>()
        try {cloudRoleExchange(ApiConfig(),large,OutreachSettings(),true,listOf(large),transport={_,path,_,_->paths+=path;JSONObject().put("proactiveVersion",8)});fail("oversize payload sent")}catch(e:IllegalArgumentException){assertTrue(e.message.orEmpty().contains("240KB"))}
        assertEquals(listOf("/cloud/status"),paths)
    }
    @Test fun serverCitationCanResolveToExactLocalChunkAfterRoundTrip() {
        val recall=recallKnowledge(c.copy(mode="dialogue"),"青岚预算")
        val rows=knowledgeCitationsFromJson(knowledgeCitationsJson(knowledgeCitations(recall)))
        assertTrue(rows.isNotEmpty());assertNotNull(resolveKnowledgeCitation(c.knowledgeBook,rows.single()))
        assertNull(resolveKnowledgeCitation(c.knowledgeBook.copy(documents=listOf(a.copy(text="已变更"))),rows.single()))
    }
    @Test fun crossLanguageRetrievalFixtureUsesActualPhoneChunkerAndPayload() {
        val cases=JSONArray()
        val long="\u0085\u00a0"+("青岚预算240元😀，北门接待。\n".repeat(42))+"\n末尾更新：预算280元。"
        val docs=listOf(a,a.copy(id="long",title="长篇安排😀",text=long,scope="both"),b.copy(id="office",title="Office FAQ",text="Excel export uses UTF-8 CSV.\nPowerPoint uses PPTX.",scope="story"))
        val base=c.copy(knowledgeBook=KnowledgeBook(true,2400,docs),knowledgeCloud=KnowledgeCloud(true,docs.map {it.id}.toSet()))
        for(mode in listOf("dialogue","story"))for(budget in listOf(1000,2400,4000))for(query in listOf("青岚预算接待","Office Excel export","资料库有哪些资料","不存在的量子南瓜")) {
            val role=base.copy(mode=mode,knowledgeBook=base.knowledgeBook.copy(budget=budget));val r=recallKnowledge(role,query)
            assertTrue(r.characters<=budget)
            cases.put(JSONObject().put("context",knowledgeCloudContext(role)).put("mode",mode).put("query",query).put("citations",knowledgeCitationsJson(knowledgeCitations(r))).put("catalog",JSONArray(r.catalog)).put("characters",r.characters))
        }
        System.getenv("KIVOTOS_CLOUD_KNOWLEDGE_FIXTURE")?.let {java.io.File(it).writeText(cases.toString(2),Charsets.UTF_8)}
        assertEquals(24,cases.length())
    }
}
