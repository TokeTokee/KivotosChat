package com.mrfeng.kivotoschat

import org.junit.Test
import org.junit.Assert.*
import org.json.JSONObject
import org.json.JSONArray
import kotlinx.coroutines.runBlocking

class NativeSearchTest {
    private fun files()=JSONArray().put(JSONObject().put("name","合同.txt").put("text","条款\n违约金"))
    private fun result()=JSONObject().put("schema","kivotos-hermes-native-result-v1").put("operation","readset").put("modelCalled",false)
        .put("searchScope","selected-copy-full-text").put("documents",JSONArray().put(JSONObject().put("id","D1").put("name","合同.txt").put("sha256","a".repeat(64))
            .put("content","301|违约金期限").put("matchCount",1).put("shownMatches",1).put("scanComplete",true).put("truncated",true)))
    private fun job(r:JSONObject)=JSONObject().put("kind","native-search").put("state","completed").put("output",r.toString())
    @Test fun naturalRequestChoosesFullSearch(){
        val c=researchChatCommand("在这份资料全文查找，关键词：违约金")!!
        assertTrue(c.fullSearch);assertEquals("违约金",c.keywords)
        assertTrue(researchChatCommand("全文检索这份资料，关键词：验收")!!.fullSearch)
        assertNull(researchChatCommand("搜索资料"))
    }
    @Test fun pageReadKeepsItsOwnScope(){assertFalse(researchChatCommand("只读取资料，从第201行开始")!!.fullSearch)}
    @Test fun fullSearchHasNoHiddenOffsetOrPath(){val r=nativeSearchRequest(files(),"违约金");assertEquals(setOf("operation","files","keywords"),r.keys().asSequence().toSet());assertEquals("searchset",r.getString("operation"))}
    @Test fun blankOrExcessTermsRejected(){for(k in listOf(""," ","a b c d e f g"))assertTrue(runCatching{nativeSearchRequest(files(),k)}.isFailure)}
    @Test fun serverAndPcMustBothSupportSearch(){
        for(s in listOf(JSONObject(),JSONObject().put("nativeSearchVersion",1).put("worker",JSONObject().put("linkVersion",5))))assertTrue(runCatching{requireNativeSearchSupport(s)}.isFailure)
        requireNativeSearchSupport(JSONObject().put("nativeSearchVersion",1).put("worker",JSONObject().put("linkVersion",6)))
    }
    @Test fun searchResultsRetainNativeCitationLines(){val r=researchReadResult(job(result()))!!;assertTrue(researchCitations("期限见[D1:301]",r).single().located);assertTrue(researchReadSummary(r).contains("可见命中1行"))}
    @Test fun malformedCountsOrScopeCannotPassAsFullSearch(){
        val bad=result();bad.getJSONArray("documents").getJSONObject(0).put("shownMatches",3);assertNull(researchReadResult(job(bad)))
        assertNull(researchReadResult(job(result().put("searchScope","returned-native-pages"))))
    }
    @Test fun searchWaitingExplainsVersionInsteadOfTextGateway(){assertTrue(researchWaitingLabel(JSONObject().put("state","queued").put("kind","native-search"),JSONObject().put("connected",true).put("linkVersion",5)).contains("v6"))}
    @Test fun completedSearchSubmitsAnalysisOnceAndReusesOriginalId()=runBlocking{
        val cfg=ApiConfig(baseUrl="https://example.test",apiKey="a".repeat(40));val scope=hermesConfigScope(cfg)
        var rows=emptyList<JSONObject>();val sent=mutableListOf<JSONObject>();var readId="";var evidence=0
        val engine=ResearchChatEngine({rows},{rows=it},{_,b->
            sent+=b
            when(b.getString("action")){
                "hermes-get"->JSONObject().put("job",job(result()).put("id",readId))
                else->JSONObject()
            }
        },{scope},{_,_->evidence++},{})
        val r=engine.register("owner",scope,"全文查找资料",nativeSearchRequest(files(),"违约金"),true,"message")
        readId=r.getString("id");engine.submit(readId,cfg);engine.submit(readId,cfg);engine.tick(cfg,setOf("owner"))
        assertEquals(1,sent.count{it.optString("action")=="hermes-native-submit"});assertEquals(1,sent.count{it.optString("action")=="hermes-chat-submit"});assertEquals(1,evidence)
        assertEquals("analyzing",engine.row(readId)!!.getString("stage"))
    }
    @Test fun autoReportUsesBoundedSearchEvidence(){val prompt=nativeResearchMessages(result(),"说明条款").getJSONObject(0).getString("content");assertTrue(prompt.contains("scanComplete=false"));assertTrue(prompt.contains("已选文本副本"))}
}
