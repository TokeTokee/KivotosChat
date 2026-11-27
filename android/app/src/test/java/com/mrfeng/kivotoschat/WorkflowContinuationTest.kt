package com.mrfeng.kivotoschat

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class WorkflowContinuationTest {
    private val config=ApiConfig(baseUrl="https://example.test/assistant-vm/v1",apiKey="local-test-only",model="openclaw/main")
    private fun chat(auto:Boolean=false)=Conversation(name="助手",persona="",mode="dialogue",fileAssistantEnabled=true,autoDeleteOldTasks=auto)
    private fun group(c:Conversation=chat(),count:Int=3)=newComputerWorkflow(c,"测试",(1..count).map {ComputerWorkflowDraft("步骤$it","整理这一步要求。","text")},config)
    private fun done(t:AssistantTask)=t.copy(status="completed",attempts=1,remoteTaskId=java.util.UUID.randomUUID().toString(),remoteEndpoint=t.computerEndpoint,remoteState="completed",result="实际结果${t.workflowStep}")
    private fun refuse(body:()->Unit){try{body();fail("Expected refusal")}catch(_:IllegalArgumentException){}}
    private fun old(n:Int)=AssistantTask(id="old$n",name="旧任务",input="参考资料",instruction="整理",mode="dialogue",members=emptyList(),status="completed",createdAt=100000L+n)
    @Test fun oneAcceptedPlanAdvancesOnlyAfterEachSuccessfulPersistedResult() {
        var tasks=group().assistantTasks
        val approved=acceptedComputerWorkflowPlan(tasks,computerWorkflowPlan(tasks,tasks.first().workflowId))
        val run=WorkflowContinuation(approved);val ids=mutableListOf<String>()
        repeat(3){i->
            val next=run.next(tasks)!!;assertEquals(i+1,next.workflowStep);ids+=next.id
            if(i>0)assertTrue(next.input.contains("实际结果1"))
            tasks=tasks.map {if(it.id==next.id)done(next) else it}
        }
        assertNull(run.next(tasks));assertEquals(3,ids.distinct().size)
    }
    @Test fun submittedRunningUnknownAndFailedStepsNeverDispatchAgain() {
        val tasks=group().assistantTasks
        for(state in listOf("running","interrupted","failed")) {
            val changed=tasks.mapIndexed {i,t->if(i==0)done(t).copy(status=state,remoteState="unknown") else t}
            refuse{WorkflowContinuation(tasks).next(changed)}
            refuse{computerWorkflowPlan(changed,tasks.first().workflowId)}
        }
    }
    @Test fun stoppedControllerCannotAdvanceWhenALateResultArrives() {
        val tasks=group().assistantTasks;val run=WorkflowContinuation(tasks)
        run.next(tasks);run.stop()
        assertNull(run.next(listOf(done(tasks.first()))+tasks.drop(1)))
        val restored=tasksFromJson(tasksJson(listOf(done(tasks.first()).copy(status="running"))+tasks.drop(1))).map(::recoverTask)
        refuse{computerWorkflowPlan(restored,tasks.first().workflowId)}
    }
    @Test fun wholePlanConfirmationIsBoundToTheDisplayedContent() {
        val tasks=group().assistantTasks;val shown=computerWorkflowPlan(tasks,tasks.first().workflowId)
        val changed=tasks.mapIndexed {i,t->if(i==1)t.copy(instruction="另一项操作") else t}
        refuse{acceptedComputerWorkflowPlan(changed,shown)}
        refuse{WorkflowContinuation(shown).next(changed.mapIndexed {i,t->if(i==0)done(t) else t})}
        val changedSource=tasks.map {it.copy(computerEndpoint="https://other.test/v1")}
        refuse{acceptedComputerWorkflowPlan(changedSource,shown)}
    }
    @Test fun fileWritesNeedTheCorrectTaskReceiptAndWriteReadback() {
        val t=done(group().assistantTasks.first()).copy(kind="computer_files")
        fun evidence(events:JSONArray)=JSONObject().put("schema","kivotos-tool-receipt-v1").put("source","pc-plugin").put("id",t.remoteTaskId).put("agent","filework").put("storageOk",true).put("events",events)
        val read=JSONObject().put("tool","read").put("status","returned")
        val write=JSONObject().put("tool","write").put("status","returned")
        assertFalse(workflowAutoStepSucceeded(t))
        assertFalse(workflowAutoStepSucceeded(t.copy(toolReceipt=evidence(JSONArray().put(read).put(write)).toString())))
        write.put("observed",JSONObject().put("sha256","a".repeat(64)).put("size",12))
        val receipt=evidence(JSONArray().put(read).put(write))
        assertTrue(workflowAutoStepSucceeded(t.copy(toolReceipt=receipt.toString())))
        assertFalse(workflowAutoStepSucceeded(t.copy(toolReceipt=JSONObject(receipt.toString()).put("id",java.util.UUID.randomUUID().toString()).toString())))
        assertFalse(workflowAutoStepSucceeded(t.copy(toolReceipt=JSONObject(receipt.toString()).put("truncated",true).toString())))
        val incomplete=JSONObject(receipt.toString());incomplete.getJSONArray("events").put(JSONObject().put("tool","read").put("status","started"))
        assertFalse(workflowAutoStepSucceeded(t.copy(toolReceipt=incomplete.toString())))
        write.getJSONObject("observed").put("sha256","invalid")
        assertFalse(workflowAutoStepSucceeded(t.copy(toolReceipt=evidence(JSONArray().put(write)).toString())))
    }
    @Test fun knownToolFailuresHaltTheSequenceEvenIfTheModelReturnsText() {
        val tasks=group().assistantTasks;val first=done(tasks.first()).copy(toolReceipt=JSONObject().put("events",JSONArray().put(JSONObject().put("status","tool_failed"))).toString())
        assertFalse(workflowAutoStepSucceeded(first))
        refuse{WorkflowContinuation(tasks).next(listOf(first)+tasks.drop(1))}
    }
    @Test fun automaticCleanupMakesEnoughRoomForTheWholeNewWorkflow() {
        val full=chat(true).copy(assistantTasks=(1..20).map(::old))
        val next=group(full)
        assertEquals(20,next.assistantTasks.size)
        assertFalse(next.assistantTasks.any {it.id in setOf("old1","old2","old3")})
        assertEquals(3,next.assistantTasks.count {it.workflowId.isNotBlank()})
        assertEquals(20,full.assistantTasks.size)
        refuse{group(full.copy(autoDeleteOldTasks=false))}
    }
    @Test fun completedWorkflowsAreCleanedAsOneGroupForBothInsertionPaths() {
        val completed=group().assistantTasks.map(::done).mapIndexed {i,t->t.copy(createdAt=i.toLong())}
        val full=chat(true).copy(assistantTasks=completed+(1..17).map(::old))
        val single=withAddedTask(full,old(100))
        assertFalse(single.assistantTasks.any {it.workflowId==completed.first().workflowId})
        assertEquals(18,single.assistantTasks.size)
        val batch=group(full,2)
        assertFalse(batch.assistantTasks.any {it.workflowId==completed.first().workflowId})
        assertEquals(19,batch.assistantTasks.size)
    }
    @Test fun activeWorkflowAndUnknownResultsAreNeverEvictedForSpace() {
        val active=group().assistantTasks.mapIndexed {i,t->t.copy(createdAt=i.toLong())}
        val full=chat(true).copy(assistantTasks=active+(1..17).map(::old))
        val next=group(full,2)
        assertTrue(active.all {a->next.assistantTasks.any {it.id==a.id}})
        assertFalse(next.assistantTasks.any {it.id in setOf("old1","old2")})
        val blocked=full.copy(assistantTasks=active+(1..17).map {old(it).copy(executor="openclaw",status="interrupted")})
        refuse{group(blocked,2)};assertEquals(20,blocked.assistantTasks.size)
    }
    @Test fun invalidNewWorkflowDoesNotCommitVirtualCleanup() {
        val full=chat(true).copy(assistantTasks=(1..20).map(::old))
        refuse{newComputerWorkflow(full,"无效",listOf(ComputerWorkflowDraft("一步","操作","text"),ComputerWorkflowDraft("二步","","text")),config)}
        assertEquals((1..20).map {"old$it"},full.assistantTasks.map {it.id})
    }
    @Test fun oldCompletedGroupFragmentsCanBeCleanedButUnknownOpenProtectsTheWholeGroup() {
        val completed=group().assistantTasks.map(::done).mapIndexed {i,t->t.copy(createdAt=i.toLong())}
        val fragment=completed.drop(1)
        val oldHistory=chat(true).copy(assistantTasks=fragment+(1..18).map(::old))
        val next=group(oldHistory,2)
        assertFalse(next.assistantTasks.any {it.workflowId==completed.first().workflowId})
        val open=documentOpenJson(DocumentOpenRecord(java.util.UUID.randomUUID().toString(),"report.docx","a".repeat(64)))
        val guarded=chat(true).copy(assistantTasks=completed.mapIndexed {i,t->if(i==1)t.copy(documentOpenRecord=open) else t}+(1..17).map(::old))
        val safe=group(guarded,2)
        assertTrue(completed.all {old->safe.assistantTasks.any {it.id==old.id}})
    }
}
