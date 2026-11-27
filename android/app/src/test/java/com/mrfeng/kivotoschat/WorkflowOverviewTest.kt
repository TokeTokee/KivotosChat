package com.mrfeng.kivotoschat

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

class WorkflowOverviewTest {
    private val source="fixture-source"
    private val c=Conversation(name="助手",persona="",mode="dialogue",fileAssistantEnabled=true)
    private fun registered():Pair<Conversation,String>{val p=localChatWorkflowIntent(c,"先绘制一张图，然后生成Word报告")!!;val id=UUID.randomUUID().toString();return registerStagedMessage(c,id,source,p,p.pythonGoals,ChatMessage(text=p.goal,mine=true,mode="dialogue")) to id}
    @Test fun missingRemoteRecordIsUnknownAndDoesNotMeanNotExecuted(){
        val (saved,id)=registered();val rows=flowOverviewRows(saved,source,null)
        assertEquals("未核对",rows.single().state);assertEquals(id,rows.single().id)
        assertTrue(flowOverviewRows(saved,"other-source",null).isEmpty())
    }
    @Test fun completedProductionRequiresHandoffAndDoesNotCompleteQueuedComputerSteps(){
        val (saved,id)=registered();val remote=JSONArray().put(JSONObject().put("id",id).put("state","complete"))
        assertEquals("需交接",flowOverviewRows(saved,source,remote).single().state)
        val p=stagedFlowLink(saved,source,id)!!.intent
        val config=ApiConfig(baseUrl="https://example.test/assistant/v1",apiKey="fixture",model="openclaw/main")
        val next=newComputerWorkflow(saved,p.workflowTitle,p.workflowSteps,config)
        val attached=attachStagedComputerFlow(next,source,id,next.assistantTasks.last().workflowId)
        assertTrue(flowOverviewRows(attached,source,remote).all{it.state=="待确认"})
    }
    @Test fun serverRowsFromUnlinkedChatsAreNotListed(){
        val (saved,id)=registered();val rows=JSONArray().put(JSONObject().put("id",id).put("state","blocked")).put(JSONObject().put("id",UUID.randomUUID().toString()).put("state","running"))
        val result=flowOverviewRows(saved,source,rows);assertEquals(1,result.size);assertEquals("需处理",result.single().state)
    }
    @Test fun malformedOrDuplicateServerStatusCannotSilentlyReplaceTheOriginalState(){
        val (saved,id)=registered()
        val duplicate=JSONArray().put(JSONObject().put("id",id).put("state","complete")).put(JSONObject().put("id",id).put("state","running"))
        try{flowOverviewRows(saved,source,duplicate);fail("Duplicate accepted")}catch(_:IllegalArgumentException){}
        val malformed=JSONArray().put(JSONObject().put("id",id).put("state",7))
        try{flowOverviewRows(saved,source,malformed);fail("Non-text state accepted")}catch(_:IllegalArgumentException){}
        assertEquals("未核对",flowOverviewRows(saved,source,null).single().state)
    }
}
