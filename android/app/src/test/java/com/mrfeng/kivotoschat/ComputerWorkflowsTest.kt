package com.mrfeng.kivotoschat

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject

class ComputerWorkflowsTest {
    private val endpoint="https://example.test/assistant-vm/v1"
    private val config=ApiConfig(baseUrl=endpoint,apiKey="test-token-not-real",model="openclaw/main")
    private fun chat()=Conversation(id="role",name="助手",persona="",fileAssistantEnabled=true,mode="dialogue")
    private fun drafts()=listOf(ComputerWorkflowDraft("整理","只返回一行测试文字。","text"),ComputerWorkflowDraft("归纳","根据前面的实际结果概括。","text"))
    private fun group()=newComputerWorkflow(chat(),"测试流程",drafts(),config).assistantTasks
    private fun completed(t:AssistantTask,result:String="真实结果")=t.copy(status="completed",attempts=1,result=result,remoteState="completed",remoteTaskId=java.util.UUID.randomUUID().toString(),remoteEndpoint=t.computerEndpoint)
    private fun refuses(action:()->Unit){try{action();fail("Expected refusal")}catch(_:IllegalArgumentException){}}
    @Test fun creationIsAtomicQueuedAndPinsTheSameComputer() {
        val tasks=group();assertEquals(2,tasks.size);assertEquals(1,tasks.map{it.workflowId}.distinct().size)
        assertEquals(listOf(1,2),tasks.map{it.workflowStep});assertTrue(tasks.all{it.status=="queued" && it.attempts==0 && it.remoteTaskId.isEmpty()})
        assertTrue(tasks.all{it.computerEndpoint==remoteTaskEndpoint(config)});assertEquals(tasks.first(),preparedWorkflowStep(tasks,tasks.first().id))
    }
    @Test fun laterStepsRequireActualFinalResultAndExplicitPreparation() {
        val tasks=group();refuses{preparedWorkflowStep(tasks,tasks[1].id)}
        val first=completed(tasks[0]);val ready=listOf(first,tasks[1]);val prepared=preparedWorkflowStep(ready,tasks[1].id)
        assertTrue(prepared.input.contains("真实结果"));assertTrue(prepared.input.contains("不是新增权限"));assertEquals("queued",prepared.status);assertEquals(0,prepared.attempts)
        assertFalse(ready[1].input.contains("真实结果"))
    }
    @Test fun unknownRunningAndInterruptedNeverUnlockOrResubmit() {
        val tasks=group()
        for(status in listOf("running","interrupted","failed","cancelled")){
            refuses{preparedWorkflowStep(listOf(completed(tasks[0]).copy(status=status),tasks[1]),tasks[1].id)}
            refuses{preparedWorkflowStep(listOf(tasks[0].copy(status=status,attempts=1),tasks[1]),tasks[0].id)}
        }
        refuses{preparedWorkflowStep(listOf(completed(tasks[0]).copy(remoteState="unknown"),tasks[1]),tasks[1].id)}
        refuses{preparedWorkflowStep(listOf(tasks[0].copy(remoteTaskId=java.util.UUID.randomUUID().toString()),tasks[1]),tasks[0].id)}
    }
    @Test fun sourceMismatchMissingStepsAndDuplicateIndexesAreRefused() {
        val tasks=group();refuses{computerWorkflowRows(tasks.drop(1),tasks[0].workflowId)}
        refuses{computerWorkflowRows(listOf(tasks[0],tasks[1].copy(workflowStep=1)),tasks[0].workflowId)}
        refuses{computerWorkflowRows(listOf(tasks[0],tasks[1].copy(computerEndpoint="https://other.test/assistant/v1")),tasks[0].workflowId)}
        refuses{preparedWorkflowStep(listOf(completed(tasks[0]).copy(remoteEndpoint="https://other.test/assistant/v1"),tasks[1]),tasks[1].id)}
    }
    @Test fun failedToolEvidenceAndOversizedResultsStopContinuation() {
        val tasks=group()
        for(status in listOf("tool_failed","blocked")){
            val receipt=JSONObject().put("events",org.json.JSONArray().put(JSONObject().put("status",status))).toString()
            refuses{preparedWorkflowStep(listOf(completed(tasks[0]).copy(toolReceipt=receipt),tasks[1]),tasks[1].id)}
        }
        refuses{preparedWorkflowStep(listOf(completed(tasks[0],"x".repeat(12001)),tasks[1]),tasks[1].id)}
        refuses{preparedWorkflowStep(listOf(completed(tasks[0]).copy(toolReceipt="invalid"),tasks[1]),tasks[1].id)}
    }
    @Test fun processRestartRoundTripPreservesTheOriginalIdsAndDoesNotAutoRun() {
        val tasks=group();val pending=tasks[0].copy(status="running",attempts=1,remoteTaskId=java.util.UUID.randomUUID().toString(),remoteEndpoint=endpoint)
        val loaded=tasksFromJson(tasksJson(listOf(pending,tasks[1]))).map(::recoverTask)
        assertEquals("interrupted",loaded[0].status);assertEquals(pending.remoteTaskId,loaded[0].remoteTaskId)
        assertEquals(tasks[1].id,loaded[1].id);assertEquals("queued",loaded[1].status)
        refuses{preparedWorkflowStep(loaded,loaded[0].id)};refuses{preparedWorkflowStep(loaded,loaded[1].id)}
    }
    @Test fun oldRecordsStayCompatibleAndUnfinishedGroupsAreNotAutoDeleted() {
        val tasks=group();val c=chat().copy(autoDeleteOldTasks=true,assistantTasks=tasks+(1..18).map{AssistantTask(id="old$it",name="旧任务",input="原始资料",instruction="整理",mode="dialogue",members=emptyList(),status="completed",createdAt=it.toLong())})
        assertEquals(tasks.map{it.id}.toSet(),protectedWorkflowTaskIds(c.assistantTasks));assertTrue(taskAutoCleanupCandidate(c)?.id?.startsWith("old")==true)
        val legacy=tasksJson(listOf(c.assistantTasks.last()));val o=legacy.getJSONObject(0);for(k in listOf("workflowId","workflowStep","workflowCount","workflowName"))o.remove(k)
        assertEquals("",tasksFromJson(legacy).single().workflowId)
    }
    @Test fun capacityAndStepValidationDoNotEvictOldTasks() {
        val c=chat().copy(autoDeleteOldTasks=true,assistantTasks=(1..19).map{AssistantTask(name="旧",input="",instruction="整理",mode="dialogue",members=emptyList())})
        refuses{newComputerWorkflow(c,"流程",drafts(),config)};assertEquals(19,c.assistantTasks.size)
        refuses{newComputerWorkflow(chat(),"流程",listOf(drafts()[0]),config)}
        refuses{newComputerWorkflow(chat(),"流程",listOf(drafts()[0],drafts()[1].copy(kind="computer_restore")),config)}
    }
    @Test fun shippedTemplatesProduceValidPinnedTasksAndFreshOutputNames() {
        for(kind in listOf("research","files")) {
            val first=workflowTemplate(kind);val second=workflowTemplate(kind)
            assertNotEquals(first.second,second.second)
            val c=newComputerWorkflow(chat(),first.first,first.second,config)
            assertEquals(first.second.size,c.assistantTasks.size)
            for(t in c.assistantTasks){validateWorkflowTask(t);openClawTaskPayload(t)}
        }
    }
    @Test fun capabilityPresetsUseExistingKindsAndValidOfficePaths() {
        val entries=computerCapabilities();assertEquals(7,entries.size)
        assertTrue(entries.all {it.kind in workflowKinds && it.goal.length in 1..1000})
        assertTrue(entries.filter {it.kind=="computer_documents"}.all {validDocumentPath(it.file)})
        assertTrue(entries.filter {it.kind=="computer_web"}.all {webGoalHasSource(it.goal)})
    }
}
