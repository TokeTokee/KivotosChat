package com.mrfeng.kivotoschat

import org.junit.Test
import org.junit.Assert.*
import org.json.JSONObject
import org.json.JSONArray
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CancellationException
import java.util.UUID

internal class ContinuationFixture{
    val cfg=ApiConfig(baseUrl="https://example.test",apiKey="a".repeat(40));val source=hermesConfigScope(cfg)
    val id=UUID.randomUUID().toString();val child=UUID.randomUUID().toString()
    val ref=ChatSourceRef("workshop",id,"role",source,"原图表与CSV",1)
    val text="名称,值\nA,10\nB,20\n合计,30"
    val png=requireNotNull(javaClass.getResourceAsStream("/workflow-report-chart.png")).readBytes()
    fun file(name:String,bytes:ByteArray,idx:Int)=JSONObject().put("name",name).put("idx",idx).put("size",bytes.size).put("sha256",researchHash(bytes))
    val job=JSONObject().put("id",id).put("state","complete").put("title","图表").put("files",JSONArray().put(file("图表.png",png,0)).put(file("汇总.csv",text.toByteArray(),1)))
    val requests=mutableListOf<JSONObject>()
    suspend fun rpc(config:ApiConfig,body:JSONObject):JSONObject{
        requests+=JSONObject(body.toString())
        return when(body.getString("action")){
            "job"->JSONObject().put("jobs",JSONArray().put(job))
            "continuation-inputs"->JSONObject().put("id",id).put("readOnly",true).put("taskCreated",false).put("inputs",JSONArray().put(JSONObject().put("name","data.csv").put("text","name,value\nA,10\nB,20")))
            "artifact"->{val image=body.getInt("idx")==0;val bytes=if(image)png else text.toByteArray();JSONObject().put("name",if(image)"图表.png"else"汇总.csv").put("sha256",researchHash(bytes)).put("data",java.util.Base64.getEncoder().encodeToString(bytes))}
            else->error("Unexpected action")
        }
    }
    fun data()=JSONObject().put("origin",ref.json()).put("job",job)
    fun prepared()=JSONObject().put("id",UUID.randomUUID().toString()).put("owner","role").put("scope",source).put("mode","dialogue").put("goal","根据这份汇总画折线图，附CSV").put("inputs",JSONArray().put(JSONObject().put("name","汇总.csv").put("text",text))).put("origin",ref.json()).put("action","create").put("backend","hermes").put("target","auto")
}
class ChatContinuationTest{
    @Test fun naturalFollowupRoutesWithoutToolName(){for(q in listOf("把刚才的研读做成图表，并附CSV","用上次的CSV改成折线图","根据之前的数据继续计算占比"))assertEquals("continue-create",researchChatCommand(q)?.operation)}
    @Test fun existingProductsCanBeCollectedAsWord(){assertEquals("continue-report",researchChatCommand("把刚才的图表和CSV整理成Word")?.operation);assertEquals("research",goalToolRoute("把刚才的图表和CSV整理成Word")?.kind)}
    @Test fun oldResearchWordExportIsPreserved(){assertEquals("export-word",researchChatCommand("把刚才研读结果做成Word")?.operation)}
    @Test fun negationQuotesAndHowToDoNotAuthorizeFollowup(){for(q in listOf("不要用刚才数据继续画图","如何把刚才的产物整理成Word","他说“用上次CSV继续制作”","假如把之前数据继续生成图表"))assertNull(chatContinuationOperation(q))}
    @Test fun ordinaryReactionIsStillChat(){assertNull(chatContinuationOperation("你觉得刚才的图表怎么样"));assertNull(chatContinuationOperation("上次的数据很有意思"))}
    @Test fun storyDoesNotRunContinuation(){assertNull(researchChatIntent(Conversation(name="角色",persona="",mode="story"),"用上次CSV改成折线图"))}
    @Test fun targetsAreRestrictedToOwnerModeAndScope(){val f=ContinuationFixture();val m=ChatMessage(text="工具",mine=false,mode="dialogue",detail="mobile-tool:"+JSONObject().put("id",f.id).put("source",companionSourceKey(f.cfg)));val c=Conversation(id="role",name="角色",persona="",mode="dialogue",messages=listOf(m));assertEquals(listOf(f.id),continuationTargets(c,emptyList(),f.source,companionSourceKey(f.cfg)).map{it.id});assertTrue(continuationTargets(c.copy(mode="story"),emptyList(),f.source,companionSourceKey(f.cfg)).isEmpty());assertTrue(continuationTargets(c,emptyList(),f.source,"other").isEmpty())}
    @Test fun duplicateTaskReceiptsDoNotCreateDuplicateTargets(){val f=ContinuationFixture();val m=ChatMessage(text="工具",mine=false,mode="dialogue",detail="mobile-tool:"+JSONObject().put("id",f.id).put("source","mobile"));val c=Conversation(id="role",name="角色",persona="",mode="dialogue",messages=listOf(m,m.copy(id="other")));assertEquals(1,continuationTargets(c,emptyList(),f.source,"mobile").size)}
    @Test fun originLinkCannotJumpAcrossOwnerOrServer(){val f=ContinuationFixture();val detail="mobile-tool:"+JSONObject().put("id",f.child).put("source","mobile").put("origin",f.ref.json());assertEquals(f.ref,continuationOrigin(detail,"role",f.source,"mobile"));assertNull(continuationOrigin(detail,"other",f.source,"mobile"));assertNull(continuationOrigin(detail,"role","other","mobile"));assertNull(continuationOrigin(detail,"role",f.source,"changed"))}
    @Test fun distinctSameNamedSourcesAreNotCollapsedOrGuessed(){val f=ContinuationFixture();val ms=(0..19).map{i->ChatMessage(text="同名",mine=false,mode="dialogue",time=i.toLong(),detail="mobile-tool:"+JSONObject().put("id",UUID.randomUUID().toString()).put("source","mobile"))};val c=Conversation(id="role",name="角色",persona="",mode="dialogue",messages=ms);assertEquals(20,continuationTargets(c,emptyList(),f.source,"mobile").size)}
    @Test fun preparedDataCannotBeReboundToAnotherTarget(){val f=ContinuationFixture();assertTrue(continuationDataMatches(f.data(),f.ref));assertFalse(continuationDataMatches(f.data(),f.ref.copy(id=f.child)));assertFalse(continuationDataMatches(f.data(),f.ref.copy(owner="other")));assertFalse(continuationDataMatches(f.data(),f.ref.copy(scope="other")))}
    @Test fun inputChoiceKeepsOriginalTextExactly(){val d=JSONObject().put("inputs",JSONArray().put(JSONObject().put("name","a.csv").put("text","a,b\n1,2"))).put("artifacts",JSONArray().put(JSONObject().put("name","b.csv").put("text","a,b\n3,4")));assertEquals("a,b\n3,4",continuationChoices(d,false,setOf(0)).getJSONObject(0).getString("text"));assertEquals(2,continuationChoices(d,true,setOf(0)).length())}
    @Test fun noInputIsNotImplicitPermissionToFabricate(){assertThrows(IllegalArgumentException::class.java){continuationChoices(JSONObject().put("inputs",JSONArray()).put("artifacts",JSONArray()),false,emptySet())}}
    @Test fun duplicateNamesCannotOverwriteEachOther(){val a=JSONArray().put(JSONObject().put("name","A.csv").put("text","a"));val d=JSONObject().put("inputs",a).put("artifacts",JSONArray().put(JSONObject().put("name","a.CSV").put("text","b")));assertThrows(IllegalArgumentException::class.java){continuationChoices(d,true,setOf(0))}}
    @Test fun dataLimitDoesNotSilentlyTruncate(){val d=JSONObject().put("inputs",JSONArray().put(JSONObject().put("name","a.txt").put("text","x".repeat(6001)))).put("artifacts",JSONArray());assertThrows(IllegalArgumentException::class.java){continuationChoices(d,true,emptySet())}}
    @Test fun editedOrForeignInputsAreRejectedAtSubmissionBoundary(){val f=ContinuationFixture();val d=JSONObject().put("inputs",f.prepared().getJSONArray("inputs")).put("artifacts",JSONArray());validateContinuationSelection(d,d.getJSONArray("inputs"));assertThrows(IllegalArgumentException::class.java){validateContinuationSelection(d,JSONArray().put(JSONObject().put("name","汇总.csv").put("text","made up")))}}
    @Test fun preparingTextProductsUsesReadActionsAndVerifiedBytes()=runBlocking{val f=ContinuationFixture();val d=prepareWorkshopContinuation(f.cfg,f.ref,{f.source},true,f::rpc);assertEquals(f.text,d.getJSONArray("artifacts").getJSONObject(0).getString("text"));assertEquals(1,d.getJSONArray("inputs").length());assertTrue(f.requests.all{it.getString("action") in setOf("job","continuation-inputs","artifact")});assertEquals(3,f.requests.size);assertTrue(d.getJSONArray("skipped").getString(0).contains("图表.png"))}
    @Test fun preparingReportDoesNotDownloadOrCallModelYet()=runBlocking{val f=ContinuationFixture();prepareWorkshopContinuation(f.cfg,f.ref,{f.source},false,f::rpc);assertEquals(listOf("job"),f.requests.map{it.getString("action")})}
    @Test fun incompleteOrUnknownOriginalDoesNotCreateAReplacement()=runBlocking{for(state in listOf("running","unknown","failed")){val f=ContinuationFixture();f.job.put("state",state);try{prepareWorkshopContinuation(f.cfg,f.ref,{f.source},true,f::rpc);fail()}catch(_:IllegalArgumentException){};assertEquals(listOf("job"),f.requests.map{it.getString("action")})}}
    @Test fun anotherReturnedJobCannotBeUsedAsSource()=runBlocking{val f=ContinuationFixture();f.job.put("id",f.child);try{prepareWorkshopContinuation(f.cfg,f.ref,{f.source},true,f::rpc);fail()}catch(_:IllegalStateException){};assertEquals(1,f.requests.size)}
    @Test fun changedBytesAreNeverPassedForward()=runBlocking{val f=ContinuationFixture();try{prepareWorkshopContinuation(f.cfg,f.ref,{f.source},true){c,b->f.rpc(c,b).also{if(b.getString("action")=="artifact")it.put("data",java.util.Base64.getEncoder().encodeToString("changed".toByteArray()))}};fail()}catch(_:IllegalArgumentException){}}
    @Test fun changedServerDuringFetchStopsPreparation()=runBlocking{val f=ContinuationFixture();var source=f.source;try{prepareWorkshopContinuation(f.cfg,f.ref,{source},true){c,b->f.rpc(c,b).also{source="other"}};fail()}catch(_:IllegalArgumentException){};assertEquals(1,f.requests.size)}
    @Test fun repairSourceUsesActualArtifactChild()=runBlocking{val f=ContinuationFixture();f.job.put("displayState","repaired");f.job.getJSONArray("files").getJSONObject(1).put("jobId",f.child);prepareWorkshopContinuation(f.cfg,f.ref,{f.source},true,f::rpc);assertEquals(f.child,f.requests.last().getString("id"))}
    private class SubmissionHarness{
        val f=ContinuationFixture();val prepared=f.prepared();val records=mutableMapOf<String,JSONObject>();val calls=mutableListOf<JSONObject>();val stages=mutableListOf<String>()
        var source=f.source;var issue:String?=null;var starts=0;var failSave=false
        var publish:suspend(JSONObject)->Unit={stages+=it.getString("state")}
        var call:suspend(JSONObject)->JSONObject={JSONObject()}
        val submitter=ChatContinuationSubmitter(load={records[it]},put={if(failSave)error("save failed");records[it.getString("id")]=JSONObject(it.toString())},source={source},permission={issue},publish={publish(it)},rpc={_,body->calls+=JSONObject(body.toString());call(body)},executor={starts++})
    }
    @Test fun markerPrecedesAnyModelSubmission()=runBlocking{val h=SubmissionHarness();h.call={b->assertTrue(h.records.getValue(b.getString("id")).getBoolean("submitted"));assertEquals("submitting",h.records.getValue(b.getString("id")).getString("state"));JSONObject()};h.submitter.submit(h.f.cfg,h.prepared);assertEquals(1,h.calls.size);assertEquals(1,h.starts);assertEquals(listOf("submitting","querying"),h.stages)}
    @Test fun repeatingOriginalIdDoesNotPostAgain()=runBlocking{val h=SubmissionHarness();h.submitter.submit(h.f.cfg,h.prepared);h.submitter.submit(h.f.cfg,h.prepared);assertEquals(1,h.calls.size)}
    @Test fun lostResponseDoesNotTriggerAnotherCreate()=runBlocking{val h=SubmissionHarness();h.call={error("lost")};h.submitter.submit(h.f.cfg,h.prepared);h.submitter.submit(h.f.cfg,h.prepared);assertEquals(1,h.calls.size);assertTrue(h.records.values.single().getString("error").contains("原编号"))}
    @Test fun changedPayloadCannotReuseAnOldId()=runBlocking{val h=SubmissionHarness();h.submitter.submit(h.f.cfg,h.prepared);try{h.submitter.submit(h.f.cfg,JSONObject(h.prepared.toString()).put("goal","different"));fail()}catch(_:IllegalArgumentException){};assertEquals(1,h.calls.size)}
    @Test fun cancellationAfterMarkerOnlyAllowsQueryOnReturn()=runBlocking{val h=SubmissionHarness();h.call={throw CancellationException()};try{h.submitter.submit(h.f.cfg,h.prepared);fail()}catch(_:CancellationException){};h.call={JSONObject()};h.submitter.submit(h.f.cfg,h.prepared);assertEquals(1,h.calls.size)}
    @Test fun failedPersistenceCannotStartExecutorOrRequest()=runBlocking{val h=SubmissionHarness();h.failSave=true;try{h.submitter.submit(h.f.cfg,h.prepared);fail()}catch(_:IllegalStateException){};assertTrue(h.calls.isEmpty());assertEquals(0,h.starts)}
    @Test fun permissionChangeWhilePublishingRevokesPost()=runBlocking{val h=SubmissionHarness();h.publish={h.issue="revoked"};h.submitter.submit(h.f.cfg,h.prepared);assertTrue(h.calls.isEmpty());assertTrue(h.records.values.single().getBoolean("submitted"))}
    @Test fun serverChangeWhilePublishingRevokesPost()=runBlocking{val h=SubmissionHarness();h.publish={h.source="other"};h.submitter.submit(h.f.cfg,h.prepared);assertTrue(h.calls.isEmpty())}
    @Test fun stopDuringPublicationIsRetainedAndPreventsCreate()=runBlocking{val h=SubmissionHarness();h.publish={r->if(r.getString("state")=="submitting")h.records[r.getString("id")]=JSONObject(r.toString()).put("state","cancelled")};val saved=h.submitter.submit(h.f.cfg,h.prepared);assertEquals("cancelled",saved.getString("state"));assertTrue(h.calls.isEmpty())}
    @Test fun mutableCallerDataCannotChangeFrozenRequest()=runBlocking{val h=SubmissionHarness();h.publish={h.prepared.getJSONArray("inputs").getJSONObject(0).put("text","changed")};h.submitter.submit(h.f.cfg,h.prepared);assertEquals(h.f.text,h.calls.single().getJSONArray("inputs").getJSONObject(0).getString("text"))}
    @Test fun anotherOwnersSourceCannotBeSubmitted()=runBlocking{val h=SubmissionHarness();h.prepared.getJSONObject("origin").put("owner","other");try{h.submitter.submit(h.f.cfg,h.prepared);fail()}catch(_:IllegalArgumentException){};assertTrue(h.calls.isEmpty())}
}
