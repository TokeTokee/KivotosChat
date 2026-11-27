package com.mrfeng.kivotoschat

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ChatTaskSummaryTest {
    private val task=AssistantTask(id="task",name="结果",input="",instruction="",mode="dialogue",members=emptyList(),status="completed",chatLinked=true)
    private val receipt=ChatMessage(id="task-result",text="回执正文",mine=false,mode="dialogue")
    @Test fun onlyKnownCompletedTasksCollapse() {
        assertNotNull(completedChatTaskSummary(receipt,task,null))
        listOf("running","queued","failed","unknown","cancelled").forEach{assertNull(completedChatTaskSummary(receipt,task.copy(status=it),null))}
        assertNull(completedChatTaskSummary(receipt.copy(taskPending=true),task,null))
        assertNull(completedChatTaskSummary(receipt.copy(mine=true),task,null))
    }
    @Test fun mobileReceiptsUseStructuredStateNotSuccessWords() {
        val detail="mobile-tool:"+JSONObject().put("id","x").put("source","s").put("receiptState","complete").put("receiptTitle","图表").put("receiptFiles",2)
        assertEquals("图表",completedChatTaskSummary(receipt.copy(detail=detail),null,null)!!.title)
        assertNull(completedChatTaskSummary(receipt.copy(text="已完成",detail="mobile-tool:{\"id\":\"x\"}"),null,null))
        assertNull(completedChatTaskSummary(receipt.copy(text="状态查询未成功",detail=detail),null,null))
    }
    @Test fun refreshedMetadataPreservesOriginAndMissingJobIsNotCompleted() {
        val source="mobile-tool:"+JSONObject().put("id","x").put("source","s").put("origin",JSONObject().put("id","prior"))
        val updated=JSONObject(mobileReceiptDetail(source,JSONObject().put("state","complete").put("title","图表")).removePrefix("mobile-tool:"))
        assertEquals("prior",updated.getJSONObject("origin").getString("id"))
        val missing=mobileReceiptDetail("mobile-tool:"+updated,null)
        assertNull(completedChatTaskSummary(receipt.copy(detail=missing),null,null))
    }
}
