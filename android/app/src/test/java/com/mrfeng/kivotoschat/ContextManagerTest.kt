package com.mrfeng.kivotoschat

import org.junit.Assert.*
import org.junit.Test

class ContextManagerTest {
    private val now=1792900000000L
    private fun chat()=Conversation(name="助手",persona="",autoCompact=true,messages=(0..39).map {ChatMessage(text="消息$it "+"x".repeat(400),mine=it%2==0,mode=if(it%3==0)"story" else "dialogue")})
    private fun refuses(body:()->Unit){try{body();fail("Expected refusal")}catch(_:IllegalArgumentException){}}
    @Test fun defaultPolicyKeepsTheExistingThresholdAndRecentBoundary() {
        val c=chat();val plan=automaticCompactionPlan(c,now)!!
        assertEquals(12000,compactionTriggerChars(c));assertEquals(28,plan.sources.size)
        val next=applyAutomaticCompaction(c,plan,"已保留目标和未完成事项。",now)
        assertEquals(c.messages,next.messages);assertEquals(c.messages.takeLast(12),compactHistory(next));assertEquals(now,next.compactLastSuccessAt)
        assertTrue(effectiveSummary(next).contains("已保留目标"))
    }
    @Test fun configuredBudgetAndRecentCountControlTheActualPlan() {
        val c=chat();assertNull(automaticCompactionPlan(c.copy(contextBudgetChars=64000),now))
        assertEquals(20,automaticCompactionPlan(c.copy(contextKeepMessages=20),now)!!.sources.size)
        val stored=conversationsFromJson(conversationsToJson(listOf(c.copy(contextBudgetChars=32000,contextKeepMessages=20)))).single()
        assertEquals(32000,stored.contextBudgetChars);assertEquals(20,stored.contextKeepMessages)
    }
    @Test fun compressionNeverCrossesAnUnsubmittedMessageOrDropsTheCurrentUserInput() {
        val c=chat();val queued=c.messages[5].copy(status="queued")
        val changed=c.copy(messages=c.messages.mapIndexed {i,m->if(i==5)queued else m}+ChatMessage(text="当前明确要求",mine=true))
        val plan=automaticCompactionPlan(changed,now)!!
        assertFalse(plan.sources.any {it.id==queued.id});assertTrue(plan.sources.all {changed.messages.indexOf(it)<5})
        val next=applyAutomaticCompaction(changed,plan,"旧内容摘要",now)
        assertTrue(compactHistory(next).any {it.id==queued.id});assertEquals("当前明确要求",compactHistory(next).last().text)
    }
    @Test fun newlyAppendedMessagesAndManualMemoryArePreservedOnCommit() {
        val c=chat().copy(contextSummary="人工确认的摘要");val plan=automaticCompactionPlan(c,now)!!
        val incoming=ChatMessage(text="后来收到的消息",mine=true)
        val next=applyAutomaticCompaction(c.copy(messages=c.messages+incoming),plan,"模型摘要",now)
        assertEquals(incoming,next.messages.last());assertEquals("人工确认的摘要",next.contextSummary)
        assertEquals(c.messages.size+1,next.messages.size)
    }
    @Test fun changedSourceCursorOrConfigurationRefusesCommit() {
        val c=chat();val plan=automaticCompactionPlan(c,now)!!
        refuses{applyAutomaticCompaction(c.copy(messages=c.messages.mapIndexed {i,m->if(i==0)m.copy(text="修改过") else m}),plan,"摘要",now)}
        refuses{applyAutomaticCompaction(c.copy(autoCompact=false),plan,"摘要",now)}
        refuses{applyAutomaticCompaction(c.copy(summaryThroughId="other"),plan,"摘要",now)}
        refuses{applyAutomaticCompaction(c.copy(contextKeepMessages=20),plan,"摘要",now)}
        refuses{applyAutomaticCompaction(c.copy(id="other"),plan,"摘要",now)}
        val inserted=ChatMessage(text="刚同步到的早期消息",mine=true)
        refuses{applyAutomaticCompaction(c.copy(messages=c.messages.take(2)+inserted+c.messages.drop(2)),plan,"摘要",now)}
    }
    @Test fun failureRetainsBothOriginalHistoryAndSummaryWithABoundedRetryDelay() {
        val base=chat();val c=base.copy(automaticSummary="旧摘要",summaryThroughId=base.messages.first().id)
        val failed=recordCompactionFailure(c,now)
        assertEquals(c.messages,failed.messages);assertEquals(c.automaticSummary,failed.automaticSummary);assertEquals(c.summaryThroughId,failed.summaryThroughId)
        assertNull(automaticCompactionPlan(failed,now+119999));assertNotNull(automaticCompactionPlan(failed,now+120001))
        assertTrue(contextCompactionState(failed,now+10).description.contains("未成功"))
    }
    @Test fun anOversizedOldMessageIsNotSilentlySkippedOrPartiallyCommitted() {
        val c=chat();val large=ChatMessage(text="x".repeat(25000),mine=true)
        val blocked=c.copy(messages=listOf(large)+c.messages)
        assertNull(automaticCompactionPlan(blocked,now));assertTrue(contextCompactionState(blocked,now).description.contains("单条消息"))
        assertEquals(large,compactHistory(blocked).first())
    }
    @Test fun staleSummaryAndDuplicateSourceIdsCannotHideOriginalChat() {
        val c=chat().copy(automaticSummary="过期摘要",summaryThroughId="missing")
        assertEquals(c.messages,compactHistory(c));assertFalse(effectiveSummary(c).contains("过期摘要"))
        val plan=automaticCompactionPlan(c,now)!!
        refuses{applyAutomaticCompaction(c.copy(messages=listOf(c.messages.first())+c.messages),plan,"摘要",now)}
    }
}
