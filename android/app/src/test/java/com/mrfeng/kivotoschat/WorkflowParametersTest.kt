package com.mrfeng.kivotoschat

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class WorkflowParametersTest {
    private fun skill()=WorkflowSkill(name="参数模板",steps=listOf(
        ComputerWorkflowDraft("整理 {{主题}}","根据 {{主题}} 整理，关注 {{focus_2}}。","text"),
        ComputerWorkflowDraft("复核","复核 {{主题}} 的结论。","text")))
    private fun bad(block:()->Unit){try{block();fail("Invalid template accepted")}catch(_:IllegalArgumentException){}}

    @Test fun namesAreSharedAcrossStepsAndSupportChineseAndEnglish(){
        assertEquals(listOf("主题","focus_2"),workflowSkillParameterNames(skill()))
        assertEquals(emptyList<String>(),workflowParameterNames("普通正文 {一个括号} 和 JSON {}"))
    }
    @Test fun malformedAndNestedMarkersCannotSilentlyRemainInTasks(){
        for(s in listOf("{{}}","{{主题}","{{ 主题 }}","{{1topic}}","{{{主题}}}","{{主题{{重点}}}}","{{"+"长".repeat(21)+"}}"))bad{workflowParameterNames(s)}
        bad{validateWorkflowSkill(skill().copy(steps=listOf(ComputerWorkflowDraft("一",(1..9).joinToString{"{{p$it}}"},"text"),skill().steps[1])))}
        bad{validateWorkflowSkill(skill().copy(steps=listOf(ComputerWorkflowDraft("一","生成报告","computer_documents","{{主题}}.docx"),skill().steps[1])))}
    }
    @Test fun parametersRequireExactKeysAndBoundedNonRecursiveValues(){
        val good=mapOf("主题" to "销售","focus_2" to "金额")
        for(m in listOf(emptyMap(),good-"主题",good+("unknown" to "多余"),good+("主题" to " "),good+("主题" to "a\nb"),good+("主题" to "{{重点}}"),good+("主题" to "a".repeat(301))))bad{workflowSkillDrafts(skill(),m)}
        val rows=workflowSkillDrafts(skill(),mapOf("主题" to "  C:\\项目\u0024金额  ","focus_2" to "(总额)"))
        assertEquals("整理 C:\\项目\u0024金额",rows[0].title)
        assertTrue(rows[0].goal.contains("关注 (总额)"));assertTrue(rows.none{it.goal.contains("{{")})
    }
    @Test fun expandedTitlesAndGoalsAreValidatedWithoutTruncation(){
        bad{workflowSkillDrafts(skill(),mapOf("主题" to "a".repeat(60),"focus_2" to "金额"))}
        val s=skill().copy(steps=listOf(ComputerWorkflowDraft("一","{{主题}}".repeat(4),"text"),skill().steps[1]))
        bad{workflowSkillDrafts(s,mapOf("主题" to "a".repeat(300)))}
    }
    @Test fun officePreviewHasFreshNamesAndChecksWholeInstructionBudget(){
        val s=WorkflowSkill(name="报告",steps=listOf(ComputerWorkflowDraft("创建","主题 {{主题}}，保存到 old.docx","computer_documents","old.docx"),ComputerWorkflowDraft("核对","核对 old.docx 的 {{主题}}","text")))
        val rows=workflowSkillDrafts(s,mapOf("主题" to "销售"))
        assertTrue(rows[0].output.startsWith("skill-"));assertTrue(rows[1].goal.contains(rows[0].output));assertFalse(rows[0].goal.contains("old.docx"))
        assertNotEquals(rows[0].output,workflowSkillDrafts(s,mapOf("主题" to "销售"))[0].output)
        val tooLong=s.copy(steps=listOf(s.steps[0].copy(goal="字".repeat(940)+"{{主题}}"),s.steps[1]))
        bad{workflowSkillDrafts(tooLong,mapOf("主题" to "a".repeat(25)))}
    }
    @Test fun editingVersionsTemplateAndDoesNotCarrySuccessfulProofOrChangeTools(){
        val s=skill().copy(sourceWorkflow=UUID.randomUUID().toString())
        val changed=editedWorkflowSkill(s,s,"新版",s.steps.map{it.copy(goal=it.goal+" 核对来源。")})
        assertEquals(s.id,changed.id);assertEquals(2,changed.revision);assertEquals("",changed.sourceWorkflow)
        assertEquals(1,s.revision);assertTrue(s.sourceWorkflow.isNotBlank())
        bad{editedWorkflowSkill(s,s,s.name,s.steps.map{it.copy(kind="computer_desktop")})}
        bad{editedWorkflowSkill(s,s,s.name,s.steps.map{it.copy(output="new.docx")})}
    }
    @Test fun deletedOrNewerTemplatesRejectStalePreviewsAndEdits(){
        val s=skill();requireCurrentWorkflowSkill(s,s)
        bad{requireCurrentWorkflowSkill(null,s)}
        bad{requireCurrentWorkflowSkill(s.copy(revision=2),s)}
        bad{editedWorkflowSkill(s.copy(revision=2),s,s.name,s.steps)}
    }
    @Test fun backupKeepsTemplateAndRevisionButNotFilledValuesOrOriginAuthority(){
        val s=skill().copy(revision=2,sourceWorkflow=UUID.randomUUID().toString())
        workflowSkillDrafts(s,mapOf("主题" to "本次秘密主题","focus_2" to "金额"))
        val json=workflowSkillsJson(listOf(s))
        assertFalse(json.toString().contains("本次秘密主题"));assertTrue(json.toString().contains("{{主题}}"))
        assertEquals(s,workflowSkillsFromJson(json).single())
        val c=Conversation(name="助手",persona="",workflowSkills=listOf(s))
        val restored=restoreCopies(listOf(c),emptyMap()).single().workflowSkills.single()
        assertEquals(2,restored.revision);assertEquals(s.steps,restored.steps);assertEquals("",restored.sourceWorkflow);assertNotEquals(s.id,restored.id)
        json.getJSONObject(0).remove("revision");assertEquals(1,workflowSkillsFromJson(json).single().revision)
    }
}
