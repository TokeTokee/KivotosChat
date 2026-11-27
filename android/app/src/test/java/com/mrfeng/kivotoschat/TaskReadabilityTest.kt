package com.mrfeng.kivotoschat
import org.junit.Test
import org.junit.Assert.*

class TaskReadabilityTest {
    private val job="17d150d6-a3a1-4102-b37f-d7f61e07c51e"
    private val source=DesktopDocumentSource("季度预算.xlsx","a".repeat(64),1024,"https://example.com/assistant/v1",job)
    private fun review()=AssistantTask(name="检查",input="参考",instruction="核对",mode="dialogue",members=emptyList(),status="completed",kind="computer_desktop",executor="openclaw",result="报告",remoteTaskId=job,remoteEndpoint=source.endpoint,desktopSource=desktopDocumentSourceJson(source))
    @Test fun reviewFilterUsesStructuredSourceRatherThanNamesOrAssistantClaims() {
        val r=review();val pending=r.copy(id="pending",status="queued")
        val generic=r.copy(id="generic",desktopSource="",name="文档检查成功",result="已检查季度预算.xlsx")
        val draft=r.copy(id="draft",desktopSource=desktopDocumentSourceJson(source.copy(workMode="draft_edit")))
        val docs=r.copy(id="docs",kind="computer_documents",desktopSource="")
        val found=filteredTasks(listOf(r,pending,generic,draft,docs),"","review").map{it.id}.toSet()
        assertEquals(setOf(r.id,pending.id),found)
        assertFalse(canReviewDraftFollowup(pending));assertTrue(canReviewDraftFollowup(r))
    }
    @Test fun searchingOriginalDocumentNameWorksWithoutCopyingItIntoTaskTitleOrInput() {
        val r=review()
        assertEquals(listOf(r),filteredTasks(listOf(r),"季度预算","all"))
        assertEquals(listOf(r),filteredTasks(listOf(r),"XLSX","review"))
        assertTrue(filteredTasks(listOf(r),"另一个文档","all").isEmpty())
    }
    @Test fun labelsDoNotTurnUnconfirmedRemoteOperationsIntoFailureOrSuccess() {
        val r=review()
        for(state in listOf("unknown","missing","running")) {
            val uncertain=r.copy(status="interrupted",remoteState=state)
            assertEquals("结果待确认",taskReadableStatus(uncertain))
        }
        assertEquals("已返回结果",taskReadableStatus(r))
        assertEquals("检查并给建议",taskReadableType(r))
        assertEquals("桌面操作",taskReadableType(r.copy(desktopSource="")))
    }
    @Test fun unavailableNextStepsExplainMissingRequirementsWithoutGrantingNewAuthority() {
        val r=review()
        assertTrue(taskNextStepHint(r)!!.contains("另行确认"))
        assertTrue(taskNextStepHint(r.copy(status="interrupted"))!!.contains("原编号"))
        assertTrue(taskNextStepHint(r.copy(status="queued",remoteTaskId=""))!!.contains("待办"))
        assertTrue(taskNextStepHint(r.copy(status="interrupted",remoteTaskId=""))!!.contains("没有可查询"))
        assertTrue(taskNextStepHint(r.copy(desktopSource=""))!!.contains("没有关联"))
        assertTrue(taskNextStepHint(r.copy(desktopSource=desktopDocumentSourceJson(source.copy(workMode="draft_edit"))))!!.contains("已经是草稿"))
        assertTrue(taskNextStepHint(r.copy(kind="computer_documents",desktopSource=""))!!.contains("先在下方打开"))
        assertFalse(canReviewDraftFollowup(r.copy(remoteEndpoint="https://other.example/v1")))
        assertTrue(taskNextStepHint(r.copy(remoteEndpoint="https://other.example/v1"))!!.contains("不一致"))
    }
}
