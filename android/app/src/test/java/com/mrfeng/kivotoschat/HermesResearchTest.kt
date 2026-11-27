package com.mrfeng.kivotoschat
import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject
import org.json.JSONArray
class HermesResearchTest {
    fun file(n:String,t:String)=JSONObject().put("name",n).put("text",t)
    @Test fun selectedSourcesAreImmutableInPayload(){val r=nativeSetRequest(JSONArray().put(file("a.txt","甲")).put(file("b.txt","乙")),"甲");assertEquals(2,r.getJSONArray("files").length());assertEquals("readset",r.getString("operation"))}
    @Test fun pathsDuplicateNamesAndBudgetAreRejected(){for(rows in listOf(JSONArray().put(file("../a.txt","x")),JSONArray().put(file("a.txt","x")).put(file("A.txt","y")),JSONArray().put(file("a.txt","x".repeat(12000))).put(file("b.txt","x".repeat(12000))).put(file("c.txt","x")))){try{nativeSetRequest(rows,"");fail()}catch(_:IllegalArgumentException){}}}
    @Test fun analysisUsesAllReturnedTextAndExplicitEvidenceBoundary(){
        val r=JSONObject().put("schema","kivotos-hermes-native-result-v1").put("operation","readset").put("modelCalled",false).put("documents",JSONArray().put(JSONObject().put("id","D1").put("content","x".repeat(6000)+"END_EVIDENCE")))
        val messages=nativeResearchMessages(r,"总结")
        assertTrue(messages.getJSONObject(1).getString("content").contains("END_EVIDENCE"));assertTrue(messages.getJSONObject(0).getString("content").contains("truncated"));assertFalse(messages.toString().contains("rolePreferences"))
    }
    @Test fun ordinaryOrUnverifiedResultCannotBeAnalyzedAsReadset(){try{nativeResearchMessages(JSONObject().put("schema","fake"),"总结");fail()}catch(_:IllegalArgumentException){}}
    @Test fun moduleSearchFindsResearchWithoutReplacingDataTools(){assertEquals("hermes-research",filterHubEntries("多资料研读").single().id);assertEquals("tools",filterHubEntries("CSV").single().id)}
}
