package com.mrfeng.kivotoschat
import org.junit.Assert.*
import org.junit.Test
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

class WorkflowSkillsTest {
    private fun chat()=Conversation(name="助手",persona="",mode="dialogue",fileAssistantEnabled=true)
    private val config=ApiConfig(baseUrl="https://example.com/assistant/v1",apiKey="fixture",model="openclaw/main")
    private fun rows()=newComputerWorkflow(chat(),"复核",listOf(ComputerWorkflowDraft("分析","分析新数据","text"),ComputerWorkflowDraft("结论","给出结论","text")),config,"OLD_PRIVATE_DATA").assistantTasks
        .map{it.copy(status="completed",remoteState="completed",remoteTaskId=UUID.randomUUID().toString(),remoteEndpoint=it.computerEndpoint,result="OLD_PRIVATE_RESULT",attempts=1)}
    private fun bad(block:()->Unit){try{block();fail("Invalid skill accepted")}catch(_:IllegalArgumentException){}}
    @Test fun successfulWorkflowProducesOnlyReusableRequirements(){
        val rows=rows();val s=workflowSkillFromTasks(rows,rows[0].workflowId,"数据复核")
        assertEquals(listOf("分析","结论"),s.steps.map{it.title});assertEquals("分析新数据",s.steps[0].goal)
        val json=workflowSkillsJson(listOf(s)).toString()
        assertFalse(json.contains("OLD_PRIVATE"));assertFalse(json.contains("example.com"));assertFalse(json.contains("fixture"))
    }
    @Test fun unknownAndFailedToolWorkflowsCannotBeSkills(){
        val rows=rows()
        for(row in listOf(rows[0].copy(status="interrupted"),rows[0].copy(remoteState="unknown"),rows[0].copy(toolReceipt="broken")))bad{workflowSkillFromTasks(listOf(row,rows[1]),row.workflowId,"bad")}
    }
    @Test fun officeOutputNamesAreFreshAndOldReferencesAreRewritten(){
        val s=WorkflowSkill(name="报告",steps=listOf(ComputerWorkflowDraft("生成","生成 old.docx","computer_documents","old.docx"),ComputerWorkflowDraft("查看","查看 old.docx","text")))
        val a=workflowSkillDrafts(s);val b=workflowSkillDrafts(s)
        assertNotEquals(a[0].output,b[0].output);assertTrue(validDocumentPath(a[0].output))
        assertTrue(a[1].goal.contains(a[0].output));assertFalse(a[1].goal.contains("old.docx"))
    }
    @Test fun conversationAndBackupRetainStepsButNotOldExecutionIdentity(){
        val rows=rows();val s=workflowSkillFromTasks(rows,rows[0].workflowId,"模板")
        val c=chat().copy(workflowSkills=listOf(s));val parsed=conversationsFromJson(conversationsToJson(listOf(c))).single()
        assertEquals(s,parsed.workflowSkills.single())
        val restored=restoreCopies(listOf(parsed),emptyMap()).single().workflowSkills.single()
        assertEquals(s.steps,restored.steps);assertNotEquals(s.id,restored.id);assertEquals("",restored.sourceWorkflow)
        val old=conversationsToJson(listOf(c));old.getJSONObject(0).remove("workflowSkills");assertTrue(conversationsFromJson(old).single().workflowSkills.isEmpty())
    }
    @Test fun reusedSkillsStillRequireCurrentCapabilityAndNeverStartAutomatically(){
        val s=WorkflowSkill(name="报告",steps=listOf(ComputerWorkflowDraft("复核","复核资料","text"),ComputerWorkflowDraft("报告","创建报告","computer_documents","old.docx")))
        val drafts=workflowSkillDrafts(s)
        bad{newComputerWorkflow(chat().copy(disabledComputerCapabilities=setOf("documents")),s.name,drafts,config)}
        val rows=newComputerWorkflow(chat(),s.name,drafts,config).assistantTasks
        assertTrue(rows.all{it.status=="queued"&&it.attempts==0&&it.remoteTaskId.isBlank()});assertTrue(rows.all{!it.input.contains("OLD_PRIVATE_DATA")})
    }
    @Test fun corruptOrOverCapacitySkillCollectionsAreRejected(){
        assertTrue(workflowSkillsFromJson(null).isEmpty())
        val s=WorkflowSkill(name="模板",steps=listOf(ComputerWorkflowDraft("一","整理","text"),ComputerWorkflowDraft("二","归纳","text")))
        val json=workflowSkillsJson(listOf(s));json.getJSONObject(0).put("version",2);bad{workflowSkillsFromJson(json)}
        bad{workflowSkillsFromJson(workflowSkillsJson(List(21){s.copy(id=UUID.randomUUID().toString())}))}
        bad{workflowSkillsFromJson(workflowSkillsJson(listOf(s,s)))}
    }
}
