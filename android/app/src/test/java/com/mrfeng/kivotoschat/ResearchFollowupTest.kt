package com.mrfeng.kivotoschat

import org.junit.Test
import org.junit.Assert.*
import org.json.JSONObject
import org.json.JSONArray
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CancellationException

class ResearchFollowupTest {
    private class Harness {
        val cfg=ApiConfig(baseUrl="https://example.test",apiKey="a".repeat(40));var scope=hermesConfigScope(cfg)
        var rows=emptyList<JSONObject>();val sent=mutableListOf<JSONObject>();val projections=mutableListOf<JSONObject>();var evidenceCount=0
        var onEvidence:((JSONObject)->Unit)?=null;var onPublish:((JSONObject)->Unit)?=null
        var handler:suspend (JSONObject)->JSONObject={JSONObject()}
        val engine=ResearchChatEngine({rows.map{JSONObject(it.toString())}},{rows=it.map{r->JSONObject(r.toString())}},{_,b->sent+=JSONObject(b.toString());handler(b)},{scope},{r,_->evidenceCount++;onEvidence?.invoke(r)},{r->projections+=r;onPublish?.invoke(r)})
        fun parent():JSONObject {
            val request=nativePageRequest(JSONArray().put(JSONObject().put("name","合同.txt").put("text","验收30天\n费用120")),"",1)
            val r=engine.register("arona",scope,"比较合同的费用与风险",request,true,"original-message")
            val result=JSONObject().put("schema","kivotos-hermes-native-result-v1").put("operation","readset").put("modelCalled",false)
                .put("documents",JSONArray().put(JSONObject().put("id","D1").put("name","合同.txt").put("sha256","a".repeat(64)).put("content","1|验收30天\n2|费用120")))
            val done=JSONObject(r.toString()).put("stage","done").put("readResult",result).put("answer","旧分析：费用120[D1:2]")
                .put("analysisJob",JSONObject().put("id",r.getString("analysisId")).put("state","completed").put("output","旧分析：费用120[D1:2]"))
            rows=rows.map{if(it.getString("id")==r.getString("id"))done else it};return done
        }
        fun follow(parent:JSONObject,report:Boolean=false)=engine.registerFollowup("arona",scope,parent.getString("id"),"哪一条风险最大？","new-message",report)
        fun count(action:String)=sent.count{it.optString("action")==action}
        fun response(r:JSONObject,output:String="追问答案[D1:1]")=JSONObject().put("job",JSONObject().put("id",r.getString("analysisId")).put("kind","chat").put("state","completed").put("output",output))
    }
    @Test fun explicitFollowupRoutesWithoutTakingOrdinaryChat(){
        for(q in listOf("追问刚才资料：哪一条风险最大？","基于这份资料，列出行动清单","/追问资料 核对费用"))assertEquals("followup",researchChatCommand(q)?.operation)
        assertEquals("research",goalToolRoute("追问刚才资料：核对费用")?.kind)
        assertNull(researchFollowupQuestion("不要追问刚才资料：核对费用"));assertNull(researchFollowupQuestion("如何追问刚才资料：核对费用"))
        assertNull(researchChatCommand("你觉得哪一条风险最大？"))
    }
    @Test fun newIdentityRetainsOriginalReadAndDeepCopiesSources(){
        val h=Harness();val parent=h.parent();val r=h.follow(parent)
        assertNotEquals(parent.getString("id"),r.getString("id"));assertNotEquals(parent.getString("analysisId"),r.getString("analysisId"))
        assertEquals(parent.getString("readId"),r.getString("readId"));assertEquals("analysis-ready",r.getString("stage"))
        parent.getJSONObject("readResult").getJSONArray("documents").getJSONObject(0).put("content","changed")
        assertTrue(h.engine.row(r.getString("id"))!!.getJSONObject("readResult").toString().contains("验收30天"))
    }
    @Test fun foreignOwnerAndServerNeverReuseSource(){
        val h=Harness();val p=h.parent()
        assertTrue(runCatching{h.engine.registerFollowup("plana",h.scope,p.getString("id"),"问题","m")}.isFailure)
        h.scope="other";assertTrue(runCatching{h.follow(p)}.isFailure)
    }
    @Test fun failedMissingOrMalformedSourceCannotBeFollowed(){
        val h=Harness();val p=h.parent()
        for(stage in listOf("reading","failed","unknown","cancelled"))assertFalse(researchCanFollowup(JSONObject(p.toString()).put("stage",stage)))
        val bad=JSONObject(p.toString());bad.remove("readResult");assertFalse(researchCanFollowup(bad))
        assertFalse(researchCanFollowup(JSONObject(p.toString()).put("readResult",JSONObject())))
    }
    @Test fun startsOnlyNewAnalysisNeverRereadsOriginal()=runBlocking {
        val h=Harness();val r=h.follow(h.parent());h.engine.tick(h.cfg,setOf("arona"))
        assertEquals(1,h.count("hermes-chat-submit"));assertEquals(0,h.count("hermes-native-submit"));assertEquals(0,h.count("hermes-get"));assertEquals(1,h.evidenceCount)
        h.handler={b->if(b.optString("action")=="hermes-get")h.response(r)else JSONObject()};h.engine.tick(h.cfg,setOf("arona"))
        assertEquals("done",h.engine.row(r.getString("id"))!!.getString("stage"));assertEquals(1,h.count("hermes-chat-submit"))
    }
    @Test fun ambiguousSubmissionOnlyQueriesAndNeverRetries()=runBlocking {
        val h=Harness();val r=h.follow(h.parent());h.handler={error("offline")};h.engine.tick(h.cfg,setOf("arona"));h.engine.tick(h.cfg,setOf("arona"))
        assertEquals(1,h.count("hermes-chat-submit"));assertTrue(h.engine.row(r.getString("id"))!!.optBoolean("analysisSubmitted"))
        assertEquals(r.getString("analysisId"),h.sent.first{it.optString("action")=="hermes-get"}.getString("id"))
    }
    @Test fun cancelledPostKeepsDurableAdmissionMarker()=runBlocking {
        val h=Harness();val r=h.follow(h.parent());h.handler={throw CancellationException()}
        try{h.engine.tick(h.cfg,setOf("arona"));fail()}catch(_:CancellationException){}
        assertEquals("analysis-submitting",h.engine.row(r.getString("id"))!!.getString("stage"))
        h.handler={error("not found")};h.engine.tick(h.cfg,setOf("arona"));assertEquals(1,h.count("hermes-chat-submit"))
    }
    @Test fun cancelledBeforeSubmissionDoesNotStopOriginalRead()=runBlocking {
        val h=Harness();val p=h.parent();val r=h.follow(p);val stopped=h.engine.markStop(r.getString("id"))
        h.engine.stopMarked(stopped,h.cfg);h.engine.queryOnly(r.getString("id"),h.cfg);h.engine.tick(h.cfg,setOf("arona"))
        assertTrue(h.sent.isEmpty());assertEquals("done",h.engine.row(p.getString("id"))!!.getString("stage"));assertEquals("cancelled",h.engine.row(r.getString("id"))!!.getString("stage"))
    }
    @Test fun stoppingDuringEvidencePreparationPreventsPost()=runBlocking {
        val h=Harness();val r=h.follow(h.parent());h.onEvidence={h.engine.markStop(it.getString("id"))};h.engine.tick(h.cfg,setOf("arona"))
        assertEquals(0,h.count("hermes-chat-submit"));assertEquals("cancelled",h.engine.row(r.getString("id"))!!.getString("stage"))
    }
    @Test fun sourceSwitchDuringEvidencePreparationPreventsPost()=runBlocking {
        val h=Harness();h.follow(h.parent());h.onEvidence={h.scope="other"};h.engine.tick(h.cfg,setOf("arona"));assertEquals(0,h.count("hermes-chat-submit"))
    }
    @Test fun projectionStopBeforePostDoesNotCallModel()=runBlocking {
        val h=Harness();h.follow(h.parent());h.onPublish={r->if(r.getString("stage")=="analysis-submitting")h.engine.markStop(r.getString("id"))};h.engine.tick(h.cfg,setOf("arona"));assertEquals(0,h.count("hermes-chat-submit"))
    }
    @Test fun evidenceFailureEndsWaitingAndDoesNotCallModel()=runBlocking {
        val h=Harness();val r=h.follow(h.parent());h.onEvidence={error("disk full")};h.engine.tick(h.cfg,setOf("arona"));h.engine.tick(h.cfg,setOf("arona"))
        assertEquals(0,h.count("hermes-chat-submit"));assertEquals("failed",h.engine.row(r.getString("id"))!!.getString("stage"));assertEquals(1,h.evidenceCount)
    }
    @Test fun previousAnalysisIsReferenceAndLatestQuestionStaysExplicit(){
        val h=Harness();val r=h.follow(h.parent());val m=researchAnalysisMessages(r,r.getJSONObject("readResult"))
        val body=JSONObject(m.getJSONObject(1).getString("content"))
        assertTrue(body.getString("question").endsWith("哪一条风险最大？"));assertTrue(body.getString("previousAnalysis").contains("旧分析"))
        assertFalse(m.getJSONObject(0).getString("content").contains("旧分析：费用120"));assertTrue(m.getJSONObject(0).getString("content").contains("不是原文事实"))
    }
    @Test fun previousAnalysisIsBoundedAndMarkedWhenClipped(){
        val h=Harness();val p=h.parent();h.rows=h.rows.map{JSONObject(it.toString()).put("answer","字".repeat(6500))}
        val r=h.follow(p);assertEquals(6000,r.getString("previousAnalysis").length);assertTrue(r.getBoolean("previousAnalysisTruncated"))
    }
    @Test fun parentRemovalDoesNotDeleteAlreadyConfirmedChildEvidence()=runBlocking {
        val h=Harness();val p=h.parent();val r=h.follow(p);h.rows=h.rows.filterNot{it.getString("id")==p.getString("id")};h.engine.tick(h.cfg,setOf("arona"));assertEquals(1,h.count("hermes-chat-submit"));assertTrue(h.engine.row(r.getString("id"))!!.has("readResult"))
    }
    @Test fun completedAnalysisRefreshQueriesAnalysisNotOriginalRead()=runBlocking {
        val h=Harness();val p=h.parent();h.handler={h.response(p,"新核对的分析[D1:2]")};h.engine.queryOnly(p.getString("id"),h.cfg)
        assertEquals(p.getString("analysisId"),h.sent.single().getString("id"));assertEquals("新核对的分析[D1:2]",h.engine.row(p.getString("id"))!!.getString("answer"))
    }
    @Test fun legacyUnknownAnalysisUsesRecordedPhase(){assertTrue(researchAnalysisQuery(JSONObject().put("stage","unknown").put("lastPhase","analyzing")));assertFalse(researchAnalysisQuery(JSONObject().put("stage","done").put("analyze",false)))}
    @Test fun automaticReportUsesNewAnalysisAndOriginalSource(){
        val h=Harness();val p=h.parent();val r=h.follow(p,true);assertTrue(r.getBoolean("artifactRequested"));assertEquals("pending",r.getString("artifactState"));assertEquals(p.getString("readId"),r.getString("readId"))
        val envelope=JSONObject().put("sourceId",r.getString("readId")).put("question",r.getString("question")).put("result",r.getJSONObject("readResult"))
        val done=JSONObject(r.toString()).put("stage","done").put("analysisJob",h.response(r).getJSONObject("job"))
        assertEquals(r.getJSONObject("readResult").toString(),validateResearchDelivery(done,envelope).toString())
    }
    @Test fun activeLimitAppliesToFollowupToo(){val h=Harness();val p=h.parent();repeat(6){h.follow(p)};assertTrue(runCatching{h.follow(p)}.isFailure)}
    @Test fun searchCoverageAndCountsSurviveFollowup(){
        val h=Harness();val p=h.parent();val search=JSONObject(p.toString());val result=search.getJSONObject("readResult")
        result.put("searchScope","selected-copy-full-text");result.getJSONArray("documents").getJSONObject(0).put("scanComplete",false).put("matchCount",20).put("shownMatches",3)
        h.rows=listOf(search);val r=h.follow(search)
        val doc=r.getJSONObject("readResult").getJSONArray("documents").getJSONObject(0)
        assertFalse(doc.getBoolean("scanComplete"));assertEquals(20,doc.getInt("matchCount"))
        assertTrue(researchAnalysisMessages(r,result).getJSONObject(0).getString("content").contains("不能断言全文无命中"))
    }
}
