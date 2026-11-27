package com.mrfeng.kivotoschat

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class WorkflowRunControlsTest {
    private val c=Conversation(name="助手",persona="",mode="dialogue",fileAssistantEnabled=true)
    private val cfg=ApiConfig(baseUrl="https://example.test/assistant/v1",apiKey="fixture",model="openclaw/main")
    private fun rows()=newComputerWorkflow(c,"测试",listOf(ComputerWorkflowDraft("一","先整理资料","text"),ComputerWorkflowDraft("二","再归纳结论","text")),cfg).assistantTasks
    private fun success(t:AssistantTask)=t.copy(status="completed",attempts=1,remoteState="completed",remoteTaskId=UUID.randomUUID().toString(),remoteEndpoint=t.computerEndpoint,result="已核对结果")
    private fun bad(block:()->Unit){try{block();fail("Invalid run approved")}catch(_:IllegalArgumentException){}}
    @Test fun checkedSaveProducesOnlyTheNewPinnedQueuedPlan(){
        val tasks=rows();val approved=workflowSaveApproval(tasks,tasks[0].workflowId,true)
        assertEquals(tasks,approved);assertTrue(approved.all{it.attempts==0&&it.status=="queued"&&it.remoteTaskId.isBlank()})
        assertEquals("确认保存并连续执行",workflowSaveButton(true))
    }
    @Test fun uncheckedSaveDoesNotGrantAContinuation(){
        val tasks=rows();assertTrue(workflowSaveApproval(tasks,tasks[0].workflowId,false).isEmpty())
        assertTrue(tasks.all{it.status=="queued"&&it.attempts==0});assertEquals("仅保存步骤，不执行",workflowSaveButton(false))
    }
    @Test fun approvalCannotReplaySubmittedOrUnknownSteps(){
        val tasks=rows()
        for(state in listOf("unknown","running")){
            val changed=listOf(tasks[0].copy(remoteTaskId=UUID.randomUUID().toString(),remoteState=state),tasks[1])
            bad{workflowSaveApproval(changed,tasks[0].workflowId,true)}
        }
    }
    @Test fun changedRequirementsOrComputerInvalidateSavedApproval(){
        val tasks=rows();val approved=workflowSaveApproval(tasks,tasks[0].workflowId,true)
        bad{acceptedComputerWorkflowPlan(listOf(tasks[0].copy(instruction="已变化"),tasks[1]),approved)}
        bad{acceptedComputerWorkflowPlan(tasks.map{it.copy(computerEndpoint="https://other.test/assistant/v1")},approved)}
    }
    @Test fun pauseKeepsCurrentResultAndResumeOnlyApprovesUnsubmittedRemainder(){
        val tasks=rows();val run=WorkflowContinuation(workflowSaveApproval(tasks,tasks[0].workflowId,true))
        val running=listOf(tasks[0].copy(status="running",remoteState="running",remoteTaskId=UUID.randomUUID().toString()),tasks[1])
        run.stop();assertNull(run.next(running))
        val finished=listOf(success(tasks[0]),tasks[1]);assertNull(run.next(finished))
        val approved=workflowSaveApproval(finished,tasks[0].workflowId,true)
        assertEquals(listOf(tasks[1]),approved)
        val resumed=WorkflowContinuation(approved).next(finished)!!
        assertEquals(tasks[1].id,resumed.id);assertTrue(resumed.input.contains("已核对结果"))
        assertEquals(1,finished[0].attempts);assertEquals(0,finished[1].attempts)
    }
}
