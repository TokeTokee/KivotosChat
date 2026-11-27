package com.mrfeng.kivotoschat
import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject
import org.json.JSONArray
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CancellationException
class ResearchProgressTest {
    val readId=UUID.randomUUID().toString();val analysisId=UUID.randomUUID().toString()
    fun flow(stage:String="reading")=newResearchFlow("role","server", "比较资料",readId,analysisId).put("stage",stage)
    fun read(state:String="completed"):JSONObject {
        val r=JSONObject().put("schema","kivotos-hermes-native-result-v1").put("operation","readset").put("modelCalled",false).put("documents",JSONArray().put(JSONObject().put("id","D1").put("sha256","a".repeat(64)).put("content","1|成本120")))
        return JSONObject().put("id",readId).put("kind","native-page").put("state",state).put("output",r.toString())
    }
    fun analysis(state:String="completed",output:String="分析结果")=JSONObject().put("id",analysisId).put("kind","chat").put("state",state).put("output",output)
    @Test fun analysisListFailureCannotHideReadResults()=runBlocking{
        var readShown=false;val failures=mutableListOf<String>()
        researchRefreshPair({JSONObject()},{error("network")},{readShown=true},{fail()},{phase,_->failures+=phase})
        assertTrue(readShown);assertEquals(listOf("分析"),failures)
    }
    @Test fun readListFailureStillRetrievesAnalysis()=runBlocking{
        var analysisShown=false
        researchRefreshPair({error("network")},{JSONObject()},{fail()},{analysisShown=true},{_,_->})
        assertTrue(analysisShown)
    }
    @Test fun cancellationIsNotMisreportedAsNetworkFailure()=runBlocking{
        try{researchRefreshPair({throw CancellationException()},{fail();JSONObject()},{},{},{_,_->fail()});fail()}catch(_:CancellationException){}
    }
    @Test fun queriedOriginalOutsideRecentWindowIsRetainedAndFresh(){
        val old=read("running");val latest=read();assertEquals("completed",researchMergeJobs(listOf(old),listOf(latest)).single().getString("state"))
        assertEquals(readId,researchMergeJobs(emptyList(),listOf(latest)).single().getString("id"))
    }
    @Test fun offlineAndOldWorkerReasonsAreDifferent(){
        val job=read("queued")
        assertTrue(researchWaitingLabel(job,JSONObject()).contains("上线"))
        assertTrue(researchWaitingLabel(job,JSONObject().put("connected",true).put("linkVersion",4)).contains("v5"))
    }
    @Test fun nativeAndModelReadinessAreIndependent(){
        val w=JSONObject().put("connected",true).put("linkVersion",5).put("ready",false).put("nativeCatalog",JSONObject().put("ready",true))
        assertTrue(researchWaitingLabel(read("queued"),w).contains("领取"));assertTrue(researchWaitingLabel(analysis("queued"),w).contains("文字网关"))
    }
    @Test fun completeVerifiedReadMayAdvanceOnce(){assertEquals("prepare-analysis",researchFlowAction(flow(),read(),null))}
    @Test fun uncertainOrUnfinishedReadDoesNotAdvance(){
        assertEquals("wait",researchFlowAction(flow(),null,null));assertEquals("wait",researchFlowAction(flow(),read("running"),null));assertEquals("unknown",researchFlowAction(flow(),read("unknown"),null))
    }
    @Test fun invalidOrFailedReadNeverStartsAnalysis(){
        assertEquals("failed",researchFlowAction(flow(),read("failed"),null));assertEquals("failed",researchFlowAction(flow(),read().put("output","{}"),null))
    }
    @Test fun durableSubmissionMarkerNeverCausesAnotherSubmission(){
        assertEquals("wait",researchFlowAction(flow("analysis-submitting"),null,null));assertEquals("wait",researchFlowAction(flow("analyzing"),null,analysis("queued")))
    }
    @Test fun stopRaceNeverStartsNextStep(){assertEquals("cancelled",researchFlowAction(flow("stopping-read"),read(),null))}
    @Test fun completedEmptyAnalysisIsNotSuccess(){assertEquals("failed",researchFlowAction(flow("analyzing"),null,analysis(output="")))}
    @Test fun onlyMatchingOriginalAnalysisMayComplete(){
        assertEquals("done",researchFlowAction(flow("analyzing"),null,analysis()))
        try{researchFlowAction(flow("analyzing"),null,analysis().put("id",UUID.randomUUID().toString()));fail()}catch(_:IllegalArgumentException){}
    }
    @Test fun endedFlowsCannotRestart(){for(stage in listOf("done","failed","cancelled","unknown"))assertEquals("none",researchFlowAction(flow(stage),read(),analysis()))}
    @Test fun absentSourceHashIsNotValidEvidence(){val job=read();val r=JSONObject(job.getString("output"));r.getJSONArray("documents").getJSONObject(0).remove("sha256");assertNull(researchReadResult(job.put("output",r.toString())))}
    @Test fun stopWhileSavingEvidenceRevokesNextSubmission(){assertTrue(researchMaySubmitAnalysis(flow()));assertFalse(researchMaySubmitAnalysis(flow("stopping-read")));assertFalse(researchMaySubmitAnalysis(flow("unknown")));assertFalse(researchMaySubmitAnalysis(flow("analysis-submitting")))}
}
