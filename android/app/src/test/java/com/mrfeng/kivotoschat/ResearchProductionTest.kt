package com.mrfeng.kivotoschat

import org.junit.Test
import org.junit.Assert.*
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CancellationException
import java.util.UUID

class ResearchProductionTest{
    private val cfg=ApiConfig(baseUrl="https://example.test",apiKey="a".repeat(40))
    private val source=hermesConfigScope(cfg)
    private fun files(text:String="name,value\nA,10\nB,20")=JSONArray().put(JSONObject().put("name","data.csv").put("text",text))
    private fun run(state:String="done",backend:String="cloud",target:String="android"):JSONObject{
        val read=UUID.randomUUID().toString();val analysis=UUID.randomUUID().toString();val input=files()
        val result=JSONObject().put("schema","kivotos-hermes-native-result-v1").put("operation","readset").put("modelCalled",false).put("documents",JSONArray().put(JSONObject().put("id","D1").put("name","data.csv").put("sha256",researchHash(input.getJSONObject(0).getString("text").toByteArray())).put("content","1|name,value\n2|A,10\n3|B,20")))
        return newResearchFlow("role",source,"分析CSV资料后绘制中文柱状图并附汇总CSV",read,analysis).put("stage",state).put("request",nativePageRequest(input,"",1)).put("readResult",result).put("analysisJob",JSONObject().put("id",analysis).put("state","completed").put("output","A为10，B为20，总计30。[D1:2-3]")).put("production",newResearchProduction("分析CSV资料后绘制中文柱状图并附汇总CSV",backend,target))
    }
    private fun evidence(r:JSONObject)=JSONObject().put("sourceId",r.getString("readId")).put("result",r.getJSONObject("readResult"))
    private inner class Harness(r:JSONObject=run()){
        var current=JSONObject(r.toString());var scope=source;var allowed:String?=null
        val sent=mutableListOf<JSONObject>();val messages=mutableListOf<JSONObject>();var starts=0
        var handler:suspend (JSONObject)->JSONObject={JSONObject()};var duringEvidence:(()->Unit)?=null;var onPublish:((JSONObject)->Unit)?=null
        val engine=ResearchProductionEngine({listOf(JSONObject(current.toString()))},{id,change->require(current.getString("id")==id&&current.getString("scope")==scope);val r=JSONObject(current.toString());change(r);current=r;JSONObject(r.toString())},{_,request->sent+=JSONObject(request.toString());handler(request)},{scope},{allowed},{r->duringEvidence?.invoke();evidence(r)},{r->messages+=JSONObject(r.toString());onPublish?.invoke(r)},{starts++})
        val id get()=current.getString("id");val pid get()=current.getJSONObject("production").getString("id")
        fun state()=current.getJSONObject("production").getString("state")
        fun posts()=sent.count{it.getString("action")=="create"}
    }
    @Test fun compoundDataGoalRoutesToResearchThenProduction(){val command=researchChatCommand("分析这份CSV资料后绘制中文柱状图，附汇总CSV")!!;assertTrue(command.production);assertEquals("analyze",command.operation);assertEquals("research",goalToolRoute("分析这份CSV资料后绘制中文柱状图，附汇总CSV")?.kind)}
    @Test fun simpleDrawingKeepsExistingPythonRoute(){assertFalse(researchChatCommand("比较资料")!!.production);assertEquals("python",goalToolRoute("读取CSV数据生成图表")?.kind)}
    @Test fun negationStoryAndReadOnlyAreNotProductionAuthority(){assertNull(researchChatCommand("不要分析资料再生成图表"));assertFalse(researchChatCommand("只读取资料无需分析，绘制图表")?.production ?: false);assertNull(researchChatIntent(Conversation(name="a",persona="a",mode="story"),"分析资料后生成图表"))}
    @Test fun originalDataIsPassedWithoutLinePrefixOrTruncation(){val r=run();val inputs=researchProductionInputs(r,evidence(r));assertEquals("name,value\nA,10\nB,20",inputs.getJSONObject(0).getString("text"));assertTrue(inputs.getJSONObject(1).getString("text").contains(r.getString("analysisId")))}
    @Test fun changedOriginalDataIsNotPassedToExecutor(){val r=run();r.getJSONObject("request").getJSONArray("files").getJSONObject(0).put("text","name,value\nA,999");assertThrows(IllegalArgumentException::class.java){researchProductionInputs(r,evidence(r))}}
    @Test fun oversizedRawInputIsRefusedInsteadOfClipped(){assertThrows(IllegalArgumentException::class.java){validateResearchProductionFiles(files("x".repeat(4501)))}}
    @Test fun fiveSourcesCannotSilentlyDropOneForReference(){val a=JSONArray();repeat(5){a.put(JSONObject().put("name","a$it.txt").put("text","x"))};assertThrows(IllegalArgumentException::class.java){validateResearchProductionFiles(a)}}
    @Test fun longAnalysisReferenceIsExplicitlyPartial(){val r=run();r.getJSONObject("analysisJob").put("output","a".repeat(1600));assertTrue(researchProductionInputs(r,evidence(r)).getJSONObject(1).getString("text").contains("参考已截取"))}
    @Test fun initialRequestPinsBackendAndTarget(){val r=run(backend="hermes",target="auto");val request=researchProductionRequest(r,evidence(r));assertEquals("hermes",request.getString("generationBackend"));assertEquals("auto",request.getString("executionTarget"));assertTrue(request.getString("prompt").contains("不联网"));assertEquals(r.getJSONObject("production").getString("id"),request.getString("id"))}
    @Test fun unfinishedAnalysisNeverSubmitsProduction()=runBlocking{val h=Harness(run("analyzing"));h.engine.tick(cfg,setOf("role"));assertEquals(0,h.posts());assertEquals(0,h.starts)}
    @Test fun failedAnalysisClosesPendingProduction()=runBlocking{val h=Harness(run("failed"));h.engine.tick(cfg,setOf("role"));assertEquals("cancelled",h.state());assertEquals(0,h.posts())}
    @Test fun confirmedAnalysisSubmitsOnceAndThenOnlyQueries()=runBlocking{val h=Harness();h.handler={JSONObject().put("jobs",JSONArray())};h.engine.tick(cfg,setOf("role"));h.engine.tick(cfg,setOf("role"));assertEquals(1,h.posts());assertEquals(1,h.starts);assertEquals("querying",h.state());assertTrue(h.sent.last().getJSONArray("ids").getString(0)==h.pid)}
    @Test fun lostCreateReplyNeverCreatesAnotherProgram()=runBlocking{val h=Harness();h.handler={error("lost response")};h.engine.tick(cfg,setOf("role"));h.engine.tick(cfg,setOf("role"));assertEquals(1,h.posts());assertTrue(h.current.getJSONObject("production").getBoolean("submitted"))}
    @Test fun cancellationPreservesSubmissionMarker()=runBlocking{val h=Harness();h.handler={throw CancellationException()};try{h.engine.tick(cfg,setOf("role"));fail()}catch(_:CancellationException){};assertTrue(h.current.getJSONObject("production").getBoolean("submitted"));assertEquals("submitting",h.state())}
    @Test fun restartedSubmittingRecordIsOnlyQueried()=runBlocking{val h=Harness();h.current.getJSONObject("production").put("submitted",true).put("state","submitting");h.handler={JSONObject().put("jobs",JSONArray())};h.engine.tick(cfg,setOf("role"));assertEquals(0,h.posts());assertEquals("mobile-status",h.sent.single().getString("action"))}
    @Test fun disabledPermissionPausesWithoutChangingDataOrBackend()=runBlocking{val h=Harness();h.allowed="permission off";h.engine.tick(cfg,setOf("role"));assertEquals("blocked",h.state());assertEquals(0,h.posts());h.allowed=null;h.engine.tick(cfg,setOf("role"));assertEquals(0,h.posts());h.engine.resumeLocal(h.id);h.engine.tick(cfg,setOf("role"));assertEquals(1,h.posts())}
    @Test fun stopDuringEvidenceLookupRevokesCreate()=runBlocking{val h=Harness();h.duringEvidence={h.engine.stopLocal(h.id)};h.engine.tick(cfg,setOf("role"));assertEquals(0,h.posts());assertEquals("cancelled",h.state())}
    @Test fun stopDuringSubmissionProjectionRevokesCreate()=runBlocking{val h=Harness();h.onPublish={if(it.getJSONObject("production").getString("state")=="submitting")h.engine.stopLocal(h.id)};h.engine.tick(cfg,setOf("role"));assertEquals(0,h.posts());assertEquals("cancelled",h.state())}
    @Test fun permissionChangeDuringProjectionRevokesCreate()=runBlocking{val h=Harness();h.onPublish={h.allowed="changed"};h.engine.tick(cfg,setOf("role"));assertEquals(0,h.posts());assertEquals("blocked",h.state());assertTrue(h.current.getJSONObject("production").getBoolean("submitted"))}
    @Test fun blockedMarkedRequestResumesAsQueryNeverCreate()=runBlocking{val h=Harness();h.current.getJSONObject("production").put("submitted",true).put("state","blocked");h.engine.resumeLocal(h.id);h.handler={JSONObject().put("jobs",JSONArray())};h.engine.tick(cfg,setOf("role"));assertEquals(0,h.posts());assertEquals("mobile-status",h.sent.single().getString("action"))}
    @Test fun serverChangePreventsAllNetworkOperations()=runBlocking{val h=Harness();h.scope="other";h.engine.tick(cfg,setOf("role"));assertTrue(h.sent.isEmpty())}
    @Test fun deletedConversationDoesNotStartCreation()=runBlocking{val h=Harness();h.engine.tick(cfg,emptySet());assertTrue(h.sent.isEmpty())}
    @Test fun foreignJobCannotCompleteOriginalProduction()=runBlocking{val h=Harness();h.current.getJSONObject("production").put("submitted",true).put("state","querying");h.handler={JSONObject().put("jobs",JSONArray().put(JSONObject().put("id",UUID.randomUUID().toString()).put("state","complete")))};h.engine.tick(cfg,setOf("role"));assertEquals("querying",h.state())}
    @Test fun completedWithoutFilesIsNotARealDelivery()=runBlocking{val h=Harness();h.current.getJSONObject("production").put("submitted",true).put("state","querying");h.handler={JSONObject().put("jobs",JSONArray().put(JSONObject().put("id",h.pid).put("state","complete").put("files",JSONArray())))};h.engine.tick(cfg,setOf("role"));assertEquals("failed",h.state())}
    @Test fun actualFileListCompletesProductionWithOriginalId()=runBlocking{val h=Harness();h.current.getJSONObject("production").put("submitted",true).put("state","querying");h.handler={JSONObject().put("jobs",JSONArray().put(JSONObject().put("id",h.pid).put("state","complete").put("files",JSONArray().put(JSONObject().put("name","chart.png")).put(JSONObject().put("name","summary.csv")))))};h.engine.tick(cfg,setOf("role"));assertEquals("complete",h.state());assertEquals(h.pid,h.current.getJSONObject("production").getJSONObject("job").getString("id"))}
    @Test fun partialProductListRetainsFilesWithoutClaimingFullDelivery()=runBlocking{for(name in listOf("chart.png","summary.csv")){val h=Harness();h.current.getJSONObject("production").put("submitted",true).put("state","querying");h.handler={JSONObject().put("jobs",JSONArray().put(JSONObject().put("id",h.pid).put("state","complete").put("files",JSONArray().put(JSONObject().put("name",name)))))};h.engine.tick(cfg,setOf("role"));assertEquals("failed",h.state());assertEquals(name,h.current.getJSONObject("production").getJSONObject("job").getJSONArray("files").getJSONObject(0).getString("name"));assertEquals(0,h.posts())}}
    @Test fun stopSendsCancelToExactProductionIdOnly()=runBlocking{val h=Harness();h.current.getJSONObject("production").put("submitted",true).put("state","running");h.engine.stopLocal(h.id);h.engine.stopRemote(h.id,cfg);assertEquals("cancel",h.sent.single().getString("action"));assertEquals(h.pid,h.sent.single().getString("id"));assertEquals(0,h.posts())}
}
