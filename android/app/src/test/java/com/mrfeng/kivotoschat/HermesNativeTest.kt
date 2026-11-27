package com.mrfeng.kivotoschat
import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject
class HermesNativeTest {
    @Test fun nativeToolsHaveOneSearchableModuleAndKeepExistingDataEntry(){
        assertEquals("hermes-native",filterHubEntries("原生资料").single().id)
        assertEquals("制作与产物",hubEntries.single{it.id=="hermes-native"}.group)
        assertEquals("tools",filterHubEntries("CSV").single().id)
    }
    @Test fun readonlyPayloadContainsOnlySelectedText(){
        val r=nativeReadRequest("资料.csv","name,value\nA,10")
        assertEquals("read",r.getString("operation"));assertEquals(3,r.length());assertFalse(r.has("path"));assertFalse(r.has("execute"))
    }
    @Test fun rejectsFilesystemPathsBinaryAndOversize(){
        listOf("../a.txt","C:\\a.txt","a/b.txt","a.txt:ads","a.exe").forEach{try{nativeReadRequest(it,"x");fail()}catch(_:IllegalArgumentException){}}
        try{nativeReadRequest("a.txt","x".repeat(12001));fail()}catch(_:IllegalArgumentException){}
    }
    @Test fun skillNamesCannotBeInstructionsOrAbsolutePaths(){
        assertEquals("creative/illustration",nativeSkillRequest("creative/illustration").getString("name"))
        listOf("../auth","/tmp","x;run","C:\\file").forEach{try{nativeSkillRequest(it);fail()}catch(_:IllegalArgumentException){}}
    }
    @Test fun installationDoesNotMeanOnlineOrEnabled(){
        val catalog=JSONObject().put("ready",true).put("checkedAt",1000)
        val worker=JSONObject().put("connected",false).put("nativeCatalog",catalog)
        assertFalse(nativeReady(worker,1001));worker.put("connected",true)
        assertTrue(nativeReady(worker,1001));assertFalse(nativeReady(worker,1200))
        catalog.put("ready",false);assertFalse(nativeReady(worker,1001))
    }
    @Test fun textBackendAndNativeLibraryReadinessAreIndependent(){
        val w=JSONObject().put("connected",true).put("ready",false).put("nativeCatalog",JSONObject().put("ready",true).put("checkedAt",1000))
        assertTrue(nativeReady(w,1001));assertFalse(w.getBoolean("ready"))
    }
    @Test fun onlyVerifiedCompletedNativeOutputIsDisplayed(){
        val result=JSONObject().put("schema","kivotos-hermes-native-result-v1").put("modelCalled",false).put("content","valid")
        val job=JSONObject().put("kind","native").put("state","completed").put("output",result.toString())
        assertNotNull(nativeResult(job))
        listOf("running","unknown","failed","cancelled").forEach{job.put("state",it);assertNull(nativeResult(job))}
        job.put("state","completed").put("kind","text");assertNull(nativeResult(job))
    }
    @Test fun invalidEnvelopeDoesNotBecomeSuccess(){
        val job=JSONObject().put("kind","native").put("state","completed")
        listOf("plain text","{}","{\"schema\":\"kivotos-hermes-native-result-v1\",\"modelCalled\":true}").forEach{job.put("output",it);assertNull(nativeResult(job))}
    }
}
