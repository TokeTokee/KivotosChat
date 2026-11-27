package com.mrfeng.kivotoschat
import org.junit.Test
import org.junit.Assert.*
class TaskManagementTest {
    private fun task(n: Int,status: String="completed",executor: String="direct")=AssistantTask(id="t$n",name="任务$n",input="原文",instruction="整理",mode="dialogue",members=emptyList(),status=status,createdAt=n.toLong(),executor=executor,kind="text",attempts=if(status=="queued") 0 else 1)
    private fun chat(auto: Boolean=false)=Conversation(id="c",name="助手",persona="",fileAssistantEnabled=true,autoDeleteOldTasks=auto,assistantTasks=(1..20).map {task(it)})
    @Test fun automaticCleanupIsOptInAndOnlyOccursOnNewInsertion() {
        val c=chat();try {withAddedTask(c,task(21));fail()} catch(_:IllegalArgumentException) {}
        val enabled=c.copy(autoDeleteOldTasks=true);assertEquals(20,enabled.assistantTasks.size)
        val next=withAddedTask(enabled,task(21,"queued"))
        assertEquals(20,next.assistantTasks.size);assertFalse(next.assistantTasks.any {it.id=="t1"});assertEquals("t21",next.assistantTasks.last().id)
        val updated=withAddedTask(enabled,task(20).copy(result="结果更新"))
        assertEquals(20,updated.assistantTasks.size);assertTrue(updated.assistantTasks.any {it.id=="t1"})
    }
    @Test fun cleanupProtectsRunningAndUnconfirmedRemoteTasksAndUsesOldestTimestamp() {
        val c=chat(true).copy(assistantTasks=listOf(task(1,"running"),task(2,"interrupted","openclaw"))+(3..20).reversed().map {task(it)})
        val next=withAddedTask(c,task(21))
        assertTrue(next.assistantTasks.any {it.id=="t1"});assertTrue(next.assistantTasks.any {it.id=="t2"});assertFalse(next.assistantTasks.any {it.id=="t3"})
        val protected=c.copy(assistantTasks=(1..20).map {task(it,"running")})
        try {withAddedTask(protected,task(21));fail()} catch(_:IllegalArgumentException) {}
    }
    @Test fun batchDeleteUsesIdsPreservesChatAndDoesNotDeleteRunningTasks() {
        val c=chat().copy(messages=listOf(ChatMessage(text="历史回执",mine=false)))
        val result=withoutSelectedTasks(c,setOf("t2","t5"))
        assertEquals(18,result.assistantTasks.size);assertEquals(c.messages,result.messages);assertEquals(20,c.assistantTasks.size)
        try {withoutSelectedTasks(c.copy(assistantTasks=c.assistantTasks+task(21,"running")),setOf("t2","t21"));fail()} catch(_:IllegalArgumentException) {}
        assertTrue(c.assistantTasks.any {it.id=="t2"})
    }
    @Test fun settingPersistsAndLegacyDefaultsOffAndNewTaskBuildersHonorIt() {
        val c=chat(true);assertEquals(c,conversationsFromJson(conversationsToJson(listOf(c))).single())
        val old=conversationsToJson(listOf(c));old.getJSONObject(0).remove("autoDeleteOldTasks")
        assertFalse(conversationsFromJson(old).single().autoDeleteOldTasks)
        assertEquals("queued",queuedTextTask(c,"新任务","整理","资料").status)
        assertEquals(20,c.assistantTasks.size)
    }
}
