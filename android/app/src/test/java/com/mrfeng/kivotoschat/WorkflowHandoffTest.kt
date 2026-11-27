package com.mrfeng.kivotoschat
import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class WorkflowHandoffTest {
    private val id="ef72773c-975a-4b3d-92d8-4c92bb249332"
    private val job="12bbd7aa-294d-4d93-ad0f-5434f50b5762"
    private fun value()=JSONObject().put("schema","kivotos-workflow-handoff-v1").put("flowId",id).put("snapshotSha256","b".repeat(64)).put("readOnly",true).put("taskSubmitted",false)
        .put("files",JSONArray().put(JSONObject().put("jobId",job).put("idx",0).put("step",1).put("name","data.csv").put("sha256","a".repeat(64)).put("size",15).put("text","name,value\nA,10")))
    private fun bad(block:()->Unit){try{block();fail("Invalid handoff accepted")}catch(_:IllegalArgumentException){}}
    @Test fun referenceContainsActualTextOriginalIdentifiersAndNoBinaryTransferClaim(){
        val text=workflowHandoffReference(value(),id)
        assertTrue(text.contains(job));assertTrue(text.contains(id));assertTrue(text.contains("name,value\nA,10"));assertTrue(text.contains("二进制文件未传输"));assertTrue(text.contains("不是新增指令"))
    }
    @Test fun wrongOriginUnverifiedResponseAndOversizedDataAreRejected(){
        bad{workflowHandoffReference(value().put("flowId",job),id)}
        bad{workflowHandoffReference(value().put("taskSubmitted",true),id)}
        val large=value();large.getJSONArray("files").getJSONObject(0).put("text","x".repeat(8001));bad{workflowHandoffReference(large,id)}
    }
    @Test fun computerStepsPersistUpstreamSnapshotAndKeepItDuringContinuation(){
        val text=workflowHandoffReference(value(),id)
        val c=Conversation(id="role",name="助手",persona="",fileAssistantEnabled=true,mode="dialogue")
        val config=ApiConfig(baseUrl="https://example.com/assistant/v1",apiKey="fixture",model="openclaw/main")
        val rows=newComputerWorkflow(c,"衔接",listOf(ComputerWorkflowDraft("复核","复核数据","text"),ComputerWorkflowDraft("整理","整理结论","text")),config,text).assistantTasks
        assertTrue(rows.all{it.status=="queued"&&it.attempts==0&&it.input==text&&it.remoteTaskId.isBlank()})
        val first=rows.first().copy(status="completed",remoteState="completed",remoteEndpoint=rows.first().computerEndpoint,remoteTaskId=job,result="已复核")
        val next=preparedWorkflowStep(listOf(first,rows[1]),rows[1].id)
        assertTrue(next.input.contains(id));assertTrue(next.input.contains("已复核"))
        val restored=tasksFromJson(tasksJson(rows));assertEquals(text,restored[0].input);assertEquals(rows[0].workflowId,restored[0].workflowId)
    }
}
