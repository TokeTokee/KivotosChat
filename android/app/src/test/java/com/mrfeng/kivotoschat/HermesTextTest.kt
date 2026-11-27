package com.mrfeng.kivotoschat
import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject
class HermesTextTest {
    @Test fun onlyCompletedPublishesText(){
        listOf("queued","running","unknown","failed","stopping").forEach{assertEquals("",hermesReply(JSONObject().put("state",it).put("output","not final")))}
        assertEquals("done",hermesReply(JSONObject().put("state","completed").put("output","done")))
    }
    @Test fun originalIdentityAndTextArePreserved(){
        val id="6427b4e0-946d-47e7-ab7f-51b0517c377d";val body=hermesSubmit(id,"role","question")
        assertEquals(id,body.getString("id"));assertEquals("question",body.getString("text"))
        assertFalse(body.has("memories"));assertFalse(body.has("persona"))
    }
    @Test fun invalidTaskIsNotSubmitted(){
        listOf("", "x".repeat(2001)).forEach{value->try{hermesSubmit("6427b4e0-946d-47e7-ab7f-51b0517c377d","role",value);fail()}catch(_:IllegalArgumentException){}}
    }
    @Test fun stoppingIsNotCancelled(){assertTrue(hermesActive("stopping"));assertTrue(hermesStateLabel("stopping").contains("等待确认"));assertFalse(hermesActive("completed"))}
    @Test fun connectionChangeSeparatesPendingIdentity(){
        val a=ApiConfig("https://one.example","a".repeat(40));val b=a.copy(baseUrl="https://two.example")
        assertNotEquals(hermesConfigScope(a),hermesConfigScope(b));assertNotEquals(hermesConfigScope(a),hermesConfigScope(a.copy(apiKey="b".repeat(40))))
        assertFalse(hermesConfigScope(a).contains(a.apiKey))
    }
    @Test fun invalidConnectionIsRejectedBeforeSavingSubmission(){
        listOf(ApiConfig(),ApiConfig("http://example.test","x".repeat(40)),ApiConfig("https://example.test/path","x".repeat(40))).forEach{
            try{hermesConfigScope(it);fail()}catch(_:IllegalArgumentException){}
        }
    }
}
