package com.mrfeng.kivotoschat

import kotlinx.coroutines.*
import org.junit.Test
import org.junit.Assert.*
import org.json.JSONObject
import org.json.JSONArray

class SystemChecksTest {
    @Test fun modelsProbePreservesConfiguredPrefixAndNeverUsesCompletionEndpoint() {
        assertEquals("https://example.com/vendor/v1/models",chatModelsCheckEndpoint("https://example.com/vendor/v1/chat/completions"))
        assertEquals("https://api.deepseek.com/models",chatModelsCheckEndpoint("https://api.deepseek.com"))
        try{chatModelsCheckEndpoint("https://user:secret@example.com");fail("embedded credentials allowed")}catch(_:IllegalArgumentException){}
    }
    @Test fun oneFailedEnvironmentDoesNotHideOtherResults()=runBlocking {
        val probes=listOf<Pair<String,suspend ()->String>>("cloud" to suspend {"ready"},"host" to suspend {error("private-token-must-not-leak")},"guest" to suspend {"unconfigured"})
        val result=collectSystemChecks(probes)
        assertEquals(listOf("cloud","host","guest"),result.map{it.title})
        assertEquals("未确认",result[1].status);assertEquals("ready",result[0].detail);assertEquals("unconfigured",result[2].detail)
        assertFalse(result.joinToString().contains("private-token"))
    }
    @Test fun probesRunConcurrentlyAndRespectParentCancellation()=runBlocking {
        val gate=CompletableDeferred<Unit>();var entered=0
        val task=async{collectSystemChecks((1..4).map{n->"$n" to suspend {entered++;if(entered==4)gate.complete(Unit);gate.await();"ok"}})}
        assertEquals(4,withTimeout(2000){task.await()}.size)
        val started=CompletableDeferred<Unit>()
        val cancelled=async{collectSystemChecks(listOf("cancel" to suspend {started.complete(Unit);awaitCancellation()}))}
        started.await();cancelled.cancelAndJoin();assertTrue(cancelled.isCancelled)
    }
    @Test fun combinedPermissionRequestStillRequiresComputerApprovalAndAllowsPartialGrant() {
        val p=desktopAccessRequest("request",desktopAccessScopes("both"),"session")
        assertEquals(setOf("view","control"),(0 until p.getJSONArray("scopes").length()).map{p.getJSONArray("scopes").getString(it)}.toSet())
        assertFalse(p.has("confirm"))
        val r=JSONObject().put("schema","kivotos-desktop-access-v1").put("source","pc-plugin").put("action","status").put("id",p.getString("id")).put("state","approved").put("mode","session").put("expiresAt",1000L).put("scopes",p.getJSONArray("scopes")).put("approvedScopes",JSONArray(listOf("view")))
        assertEquals(1,desktopAccessResult(r,p).getJSONArray("approvedScopes").length())
    }
    @Test fun reconnectPayloadDoesNotSwitchEnvironmentsGrantAccessOrRetryTasks() {
        for(kind in listOf("host","private")){
            val p=reconnectPayload(kind,"12345678-1234-4234-8234-123456789012")
            assertEquals(setOf("action","target","id"),p.keys().asSequence().toSet())
            assertEquals(kind,p.getString("target"));assertEquals("connection-request",p.getString("action"))
        }
    }
}
