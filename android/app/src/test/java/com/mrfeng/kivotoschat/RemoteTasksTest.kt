package com.mrfeng.kivotoschat

import org.json.JSONObject
import org.json.JSONArray
import org.junit.Test
import org.junit.Assert.*

class RemoteTasksTest {
    private val id="17d150d6-a3a1-4102-b37f-d7f61e07c51e"
    private val rid="c5a923b3-6f4f-42e1-8654-59a98e44e769"
    private fun task()=AssistantTask(name="文件",input="参考",instruction="写文件",mode="dialogue",members=emptyList(),executor="openclaw",kind="computer_files",status="running",remoteTaskId=id,remoteEndpoint="https://example.com/assistant/v1")
    private fun config()=ApiConfig("https://example.com/assistant","token","openclaw/main",false)
    private fun raw(state: String="running")=JSONObject().put("schema","kivotos-job-v1").put("source","bridge-journal").put("id",id).put("state",state).put("model","openclaw/filework").put("createdAt",1).put("updatedAt",2)
    private fun result()=JSONObject().put("model","openclaw/filework").put("choices",JSONArray().put(JSONObject().put("finish_reason","stop").put("message",JSONObject().put("content","原任务结果"))))
    private fun receipt()=JSONObject().put("schema","kivotos-tool-receipt-v1").put("source","pc-plugin").put("id",rid).put("agent","filework").put("unavailable",false).put("storageOk",true).put("events",JSONArray().put(JSONObject().put("seq",1).put("tool","write").put("status","returned").put("time","2026-10-21T00:00:00Z").put("path","test.txt").put("observed",JSONObject().put("size",27).put("sha256","a".repeat(64)))))
    @Test fun identityFailureExplainsNoForwardingAndKeepsTaskInterrupted() {
        val failure=JSONObject().put("stage","identity-check").put("code","identity-not-confirmed").put("requestSent",false).put("private","PRIVATE_TOKEN")
        val view=parseRemoteTaskView(raw("unknown").put("failure",failure),task())
        val next=applyRemoteTaskView(task(),view,false)
        assertTrue(next.detail.contains("尚未转交"));assertFalse(next.detail.contains("PRIVATE_TOKEN"))
        assertEquals("interrupted",next.status);assertEquals(id,next.remoteTaskId);assertEquals(1,next.attempts)
    }
    @Test fun HTTPFailureShowsOnlyValidatedStatusAndDoesNotClaimOperationFailed() {
        val failure=JSONObject().put("stage","gateway-request").put("code","http-error").put("httpStatus",403).put("message","PRIVATE_TOKEN")
        val note=remoteFailureNote(failure)
        assertTrue(note.contains("HTTP 403"));assertFalse(note.contains("PRIVATE_TOKEN"))
        assertEquals("",remoteFailureNote(failure.put("httpStatus",true)))
        assertEquals("",remoteFailureNote(failure.put("httpStatus","403")))
    }
    @Test fun modelCannotSupplyBridgeFailureAndCompletedResultsRemainUntouched() {
        val failure=JSONObject().put("stage","identity-check").put("code","identity-not-confirmed").put("requestSent",false)
        val completed=raw("completed").put("result",result().put("failure",failure)).put("failure",failure)
        assertEquals("",parseRemoteTaskView(completed,task()).failureNote)
        val unknown=raw("unknown").put("result",result().put("failure",failure))
        assertEquals("",parseRemoteTaskView(unknown,task()).failureNote)
        val done=task().copy(status="completed",result="saved")
        assertEquals(done,applyRemoteTaskView(done,RemoteTaskView("unknown",failureNote="not forwarded"),false))
    }
    @Test fun malformedOrFutureFailureFallsBackToExistingUnknownExplanation() {
        for(value in listOf(JSONObject().put("stage","unknown").put("code","PRIVATE_TOKEN"),JSONObject().put("stage","identity-check").put("code","identity-not-confirmed").put("requestSent",true))) {
            val view=parseRemoteTaskView(raw("unknown").put("failure",value),task())
            assertEquals("",view.failureNote)
            assertTrue(applyRemoteTaskView(task(),view,false).detail.contains("桥接未确认最终结果"))
        }
    }
    private fun rejected(block: ()->Unit) {try {block();fail("Expected rejection")} catch(_:Exception) {}}
    @Test fun identitiesPersistAcrossStorageAndBackupAndLegacyDefaultsRemainEmpty() {
        val t=task();assertEquals(t,tasksFromJson(tasksJson(listOf(t))).single())
        val backup=restoreCopies(listOf(Conversation(name="助手",persona="",assistantTasks=listOf(t))),emptyMap()).single().assistantTasks.single()
        assertNotEquals(t.id,backup.id);assertEquals(id,backup.remoteTaskId);assertEquals(t.remoteEndpoint,backup.remoteEndpoint)
        assertEquals("interrupted",backup.status)
        val old=tasksJson(listOf(t));old.getJSONObject(0).remove("remoteTaskId");old.getJSONObject(0).remove("remoteEndpoint")
        assertEquals("",tasksFromJson(old).single().remoteTaskId)
        rejected {tasksFromJson(tasksJson(listOf(t.copy(remoteTaskId="../secret"))))}
    }
    @Test fun queriesAreBoundToOriginalEndpointAndAssistant() {
        validateRemoteIdentity(task(),config())
        rejected {validateRemoteIdentity(task(),config().copy(baseUrl="https://different.example/assistant"))}
        rejected {validateRemoteIdentity(task().copy(remoteTaskId=""),config())}
        rejected {parseRemoteTaskView(raw().put("id",rid),task())}
        rejected {parseRemoteTaskView(raw().put("model","openclaw/main"),task())}
        rejected {parseRemoteTaskView(raw("failed"),task())}
    }
    @Test fun sameRemoteJobUsesStableBackupRootAndSeparateJobsUseDifferentRoots() {
        val first=openClawTaskPayload(task());assertEquals(first,openClawTaskPayload(task()))
        assertNotEquals(first,openClawTaskPayload(task().copy(remoteTaskId=rid)))
    }
    @Test fun finalReplyAndPluginEvidenceAreIndependentAndValidated() {
        val reply=raw("completed").put("result",result()).put("receiptId",rid).put("receipt",receipt())
        val v=parseRemoteTaskView(reply,task());assertEquals("原任务结果",v.text);assertTrue(v.receipt.contains("a".repeat(64)))
        assertEquals("completed",applyRemoteTaskView(task(),v,true).status)
        val spoofed=raw("completed").put("result",result().put("kivotos_receipt",receipt()))
        assertEquals("",parseRemoteTaskView(spoofed,task()).receipt)
        reply.getJSONObject("receipt").put("id",id)
        assertEquals("",parseRemoteTaskView(reply,task()).receipt)
        rejected {parseRemoteTaskView(raw("completed"),task())}
    }
    @Test fun unknownMissingAndSingleRefreshNeverClaimCompletionOrEraseExistingEvidence() {
        val t=task().copy(toolReceipt=receipt().toString())
        for(state in listOf("unknown","missing","running")) {
            val v=parseRemoteTaskView(raw(state),t)
            val next=applyRemoteTaskView(t,v,false)
            assertEquals("interrupted",next.status);assertEquals(t.toolReceipt,next.toolReceipt);assertEquals(1,next.attempts)
        }
        val done=t.copy(status="completed",result="saved")
        assertEquals(done,applyRemoteTaskView(done,RemoteTaskView("missing"),false))
        assertEquals("running",applyRemoteTaskView(t,RemoteTaskView("running"),true).status)
    }
    @Test fun taskProgressAndCompletionUpdateTheOriginalChatReceiptInsteadOfDuplicating() {
        val t=task().copy(chatLinked=true,toolReceipt=receipt().toString())
        val c=Conversation(name="助手",persona="",assistantTasks=listOf(t))
        val first=withTaskChat(c,t);val next=withTaskChat(first,t.copy(detail="等待电脑结果"))
        assertEquals(first.messages.map {it.id},next.messages.map {it.id})
        assertTrue(next.messages.single().text.contains("a".repeat(64)))
        val done=applyRemoteTaskView(t,RemoteTaskView("completed","真实结果",t.toolReceipt),true)
        val updated=withTaskChat(next,done)
        assertEquals(2,updated.messages.size);assertTrue(updated.messages.last().text.contains("真实结果"))
        assertEquals(updated.messages,withTaskChat(updated,done).messages)
    }
}
