package com.mrfeng.kivotoschat

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject

class TaskProgressTest {
    private val now=1_700_000_000_000L
    private fun task()=AssistantTask(name="检查表格",input="只检查已指定文档",instruction="给出建议",mode="dialogue",members=emptyList(),kind="computer_desktop",executor="openclaw",chatLinked=true,remoteTaskId="17d150d6-a3a1-4102-b37f-d7f61e07c51e",remoteEndpoint="https://example.com/assistant/v1",remoteSubmittedAt=now-120_000,remoteCheckedAt=now-10_000,remoteState="running")
    @Test fun elapsedStartsAtSubmissionNotOldQueuedCreationAndNeverClaimsActions() {
        val t=task().copy(createdAt=now-86_400_000)
        val p=taskWaitPresentation(t,now,true)
        assertTrue(p.timing.contains("2分0秒"))
        assertTrue(p.title.contains("等待电脑最终回复"))
        assertTrue(p.guidance.contains("尚不能确认具体操作进度"))
        assertTrue(p.query.contains("10秒前"))
        assertFalse(p.title.contains("编辑中"))
    }
    @Test fun stoppedPhoneFreezesWaitButDoesNotClaimRemoteCancelledOrComplete() {
        val t=task().copy(status="interrupted")
        val first=taskWaitPresentation(t,now,false)
        val later=taskWaitPresentation(t,now+600_000,false)
        assertEquals(first.timing,later.timing)
        assertTrue(first.title.contains("手机未在等待"))
        assertTrue(first.query.contains("当前未自动查询"))
        assertTrue(first.guidance.contains("不会重新提交"))
    }
    @Test fun missingAndUnknownRemainUncertainAndLegacyNeverGetsInventedTime() {
        for(state in listOf("missing","unknown")) {
            val p=taskWaitPresentation(task().copy(status="interrupted",remoteState=state),now,false)
            assertTrue(p.guidance.contains("不能据此判断电脑未执行"))
            assertTrue(p.guidance.contains("复制重做可能重复操作"))
        }
        val old=task().copy(remoteSubmittedAt=0,remoteCheckedAt=0,remoteState="")
        assertTrue(taskWaitPresentation(old,now,false).timing.contains("没有记录"))
        assertTrue(taskWaitPresentation(old,now,false).query.contains("尚未成功查询"))
    }
    @Test fun pollingIsThrottledButNewEvidenceAndFinalOutcomePersistImmediately() {
        val t=task().copy(detail="桥接已接收任务，正在等待电脑最终结果。工具记录可反映进度；停止等待不会取消电脑操作。")
        val first=observedRemoteTask(t,RemoteTaskView("running"),true,now)
        assertEquals(t.remoteCheckedAt,first.remoteCheckedAt)
        assertEquals(t.attempts,first.attempts);assertEquals(t.remoteTaskId,first.remoteTaskId)
        assertEquals(now+6000,observedRemoteTask(first,RemoteTaskView("running"),true,now+6000).remoteCheckedAt)
        val evidence="""{"events":[{"seq":1}],"unavailable":false}"""
        val changed=observedRemoteTask(first,RemoteTaskView("running",receipt=evidence),true,now+1000)
        assertEquals(now+1000,changed.remoteCheckedAt);assertEquals(evidence,changed.toolReceipt)
        val done=observedRemoteTask(changed,RemoteTaskView("completed","真实结果"),true,now+2000)
        assertEquals("completed",done.status);assertEquals("真实结果",done.result)
        assertEquals(now+2000,done.remoteCheckedAt);assertEquals(t.remoteTaskId,done.remoteTaskId)
        assertTrue(taskWaitPresentation(done,now+500_000,false).timing.contains("计时已停止"))
        assertEquals(done,observedRemoteTask(done,RemoteTaskView("unknown"),false,now+600_000))
    }
    @Test fun timingSurvivesBackupAndOldDataDefaultsDoNotChangeIdentity() {
        val t=task()
        assertEquals(t,tasksFromJson(tasksJson(listOf(t))).single())
        val restored=restoreCopies(listOf(Conversation(name="角色",persona="",assistantTasks=listOf(t))),emptyMap()).single().assistantTasks.single()
        assertEquals(t.remoteTaskId,restored.remoteTaskId)
        assertEquals(t.remoteSubmittedAt,restored.remoteSubmittedAt)
        assertEquals(t.remoteCheckedAt,restored.remoteCheckedAt)
        assertEquals("interrupted",restored.status)
        val rows=tasksJson(listOf(t));val row=rows.getJSONObject(0)
        for(key in listOf("remoteSubmittedAt","remoteCheckedAt","remoteState")) row.remove(key)
        val old=tasksFromJson(rows).single()
        assertEquals(0L,old.remoteSubmittedAt);assertEquals(0L,old.remoteCheckedAt)
        assertEquals("",old.remoteState);assertEquals(t.remoteTaskId,old.remoteTaskId)
    }
    @Test fun invalidPersistedStateOrTimeCannotBecomeProgressEvidence() {
        for((key,value) in listOf("remoteState" to "editing_excel","remoteSubmittedAt" to -1,"remoteCheckedAt" to Long.MAX_VALUE)) {
            val rows=tasksJson(listOf(task()));rows.getJSONObject(0).put(key,value)
            try {tasksFromJson(rows);fail("Invalid progress metadata accepted")}catch(_:IllegalArgumentException){}
        }
    }
    @Test fun clockRollbackAndLongDurationsStayReadableWithoutNegativeCounters() {
        val p=taskWaitPresentation(task().copy(remoteSubmittedAt=now+1000,remoteCheckedAt=now+500),now,true)
        assertTrue(p.timing.endsWith("0秒"));assertFalse(p.query.contains("-"))
        assertEquals("1小时1分",taskDuration(3_660_000))
        assertEquals("0秒",taskDuration(-100))
    }
    @Test fun chatUpdatesKeepStableReceiptAndRoleRepliesPlainDuringPolling() {
        val t=task();val c=Conversation(name="角色",persona="",assistantTasks=listOf(t))
        val first=withTaskChat(c,t)
        val next=withTaskChat(first,observedRemoteTask(t,RemoteTaskView("running"),true,now))
        assertEquals(first.messages.map{it.id},next.messages.map{it.id})
        assertEquals(1,next.messages.size)
        assertEquals(t.id,taskForReceipt(next,next.messages.single())?.id)
        assertNull(taskMessagePresentation(ChatMessage(text="老师，已经开始处理了。",mine=false)))
    }
    @Test fun latestReceiptKeepsActionsVisibleAndResumedWaitDoesNotDisplayOldFailureAsCurrent() {
        val t=task();val c=Conversation(name="角色",persona="",assistantTasks=listOf(t))
        val running=withTaskChat(c,t)
        assertEquals(t.id+"-progress",taskWaitReceiptId(running,t))
        val interrupted=withTaskChat(running,t.copy(status="interrupted",detail="先前查询未确认"))
        assertEquals(t.id+"-result",taskWaitReceiptId(interrupted,t))
        val receipt=interrupted.messages.last()
        assertTrue(taskReceiptDisplayBody(t,receipt,"旧错误").contains("不会重新执行"))
        assertEquals("已返回",taskReceiptDisplayBody(t.copy(status="completed"),receipt,"已返回"))
        assertEquals("普通回应",taskReceiptDisplayBody(t,ChatMessage(text="",mine=false),"普通回应"))
        assertNull(taskWaitReceiptId(interrupted,t.copy(chatLinked=false)))
    }
}
