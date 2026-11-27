package com.mrfeng.kivotoschat

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class WorkflowSkillSharingTest {
    private val skill=WorkflowSkill(name="复核模板",sourceWorkflow=UUID.randomUUID().toString(),revision=3,steps=listOf(ComputerWorkflowDraft("整理","整理 {{主题}}","text"),ComputerWorkflowDraft("输出","保存 {{主题}} 到 old.docx","computer_documents","old.docx")))
    private val source=Conversation(name="来源",persona="PRIVATE_SOURCE_PERSONA",workflowSkills=listOf(skill),messages=listOf(ChatMessage(text="PRIVATE_CHAT",mine=true)),fileAssistantEnabled=true)
    private val target=Conversation(name="目标",persona="TARGET_PERSONA",fileAssistantEnabled=false)
    private fun copy(all:List<Conversation> = listOf(source,target),shown:WorkflowSkill=skill,targetId:String=target.id,targetName:String=target.name,name:String=skill.name)=copyWorkflowSkillBetweenConversations(all,source.id,shown,targetId,targetName,name)
    private fun bad(block:()->Unit){try{block();fail("Invalid transfer accepted")}catch(_:IllegalArgumentException){}catch(_:IllegalStateException){}}
    @Test fun onlyTemplateCopiedWithFreshIdentityAndNoExecutionAuthority(){
        val all=copy();assertEquals(source,all[0]);val received=all[1].workflowSkills.single()
        assertEquals(skill.steps,received.steps);assertEquals(3,received.revision);assertEquals("",received.sourceWorkflow);assertNotEquals(skill.id,received.id)
        assertEquals(target,all[1].copy(workflowSkills=emptyList()))
        assertFalse(workflowSkillsJson(listOf(received)).toString().contains("PRIVATE"))
        assertFalse(all[1].fileAssistantEnabled);assertTrue(all[1].assistantTasks.isEmpty());assertTrue(all[1].messages.isEmpty())
    }
    @Test fun repeatedTransferCannotOverwriteAndFullTargetIsRetained(){
        val once=copy();bad{copy(once)}
        assertEquals(1,once[1].workflowSkills.size)
        val full=target.copy(workflowSkills=(1..20).map{skill.copy(id=UUID.randomUUID().toString(),name="模板$it")})
        bad{copy(listOf(source,full))};assertEquals(20,full.workflowSkills.size)
    }
    @Test fun staleOrDeletedSourceAndRenamedTargetAreRejected(){
        bad{copy(listOf(source.copy(workflowSkills=listOf(skill.copy(revision=4))),target))}
        bad{copy(listOf(source.copy(workflowSkills=emptyList()),target))}
        bad{copy(listOf(target))};bad{copy(listOf(source))}
        bad{copy(listOf(source,target.copy(name="改名")))}
        bad{copy(targetId=source.id,targetName=source.name)}
    }
    @Test fun copiesRemainIndependentAndBackupRoundTripPreservesNewTemplate(){
        val copied=copy(name="新名称")[1]
        val s=copied.workflowSkills.single();assertEquals("新名称",s.name)
        val changed=editedWorkflowSkill(s,s,"独立修改",s.steps.map{it.copy(goal=it.goal+" 核对来源。")})
        assertNotEquals(skill.steps,changed.steps);assertEquals("复核模板",source.workflowSkills.single().name)
        assertEquals(copied,conversationsFromJson(conversationsToJson(listOf(copied))).single())
        val a=workflowSkillDrafts(s,mapOf("主题" to "销售"));assertTrue(a[1].output.startsWith("skill-"))
        bad{copy(name=" ")};bad{copy(name="字".repeat(61))}
    }
}
