package com.mrfeng.kivotoschat

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject
import java.util.UUID

class StagedWorkflowsTest {
    private val c=Conversation(name="助手",persona="",mode="dialogue",fileAssistantEnabled=true)
    private val goal="先绘制一张正弦曲线，然后生成Word文字报告"
    private val source="fixture-source"
    private val cfg=ApiConfig(baseUrl="https://example.test/assistant/v1",apiKey="fixture",model="openclaw/main")
    private fun plan()=localChatWorkflowIntent(c,goal)!!
    private fun registered(id:String=UUID.randomUUID().toString()):Pair<Conversation,String>{val p=plan();return registerStagedMessage(c,id,source,p,p.pythonGoals,ChatMessage(text=goal,mine=true,mode="dialogue")) to id}
    private fun bad(block:()->Unit){try{block();fail("Invalid staged plan accepted")}catch(_:IllegalArgumentException){}catch(_:IllegalStateException){}catch(_:org.json.JSONException){}}
    @Test fun mixedPrefixPlansTwoDistinctEnginesWithoutCreatingTasks(){
        val p=plan();assertEquals("staged_workflow",p.kind);validateStagedWorkflow(p)
        assertEquals(2,p.pythonGoals.size);assertTrue(p.pythonGoals.first().contains("CSV"))
        assertTrue(p.workflowSteps.none{it.kind in mobileRouteKinds});assertTrue(c.assistantTasks.isEmpty())
    }
    @Test fun reverseOrderAndEmbeddingRequestsRemainClarifications(){
        assertEquals(listOf("computer_documents","python"),localChatWorkflowIntent(c,"先生成Word报告，然后绘制一张图")?.workflowSteps?.map{it.kind})
        assertEquals("clarify",localChatWorkflowIntent(c,"先绘制一张图，然后生成带图Word报告")?.kind)
    }
    @Test fun structuredPlanRoundTripsAndUnknownExecutableFieldsAreRejected(){
        val p=plan();assertEquals(p,parseTaskIntent(taskIntentJson(p).toString()))
        val json=taskIntentJson(p).put("exec","hidden");bad{parseTaskIntent(json.toString())}
        val malformed=taskIntentJson(p);malformed.getJSONArray("pythonGoals").put(0,JSONObject().put("command","no"));bad{parseTaskIntent(malformed.toString())}
    }
    @Test fun registrationPersistsOriginalAndPlanAndNoComputerAuthority(){
        val (saved,id)=registered();val parsed=conversationsFromJson(conversationsToJson(listOf(saved))).single()
        val link=stagedFlowLink(parsed,source,id)!!
        assertEquals(goal,link.intent.goal);assertEquals("",link.computerFlow)
        assertTrue(saved.assistantTasks.isEmpty());assertEquals(goal,saved.messages.first().text)
        assertNull(stagedFlowLink(parsed,"other-source",id));assertNull(stagedFlowLink(parsed,source,UUID.randomUUID().toString()))
    }
    @Test fun restoredOrCopiedConversationsCannotInheritTheStageLink(){
        val (saved,id)=registered();val restored=restoreCopies(listOf(saved),emptyMap()).single()
        assertNull(stagedFlowLink(restored,source,id));assertNull(stagedFlowLink(saved.copy(id=UUID.randomUUID().toString()),source,id))
        assertNotNull(stagedFlowLink(saved,source,id))
    }
    @Test fun originalRegistrationAndSecondStageAreNotSilentlyDuplicated(){
        val (saved,id)=registered();val p=plan()
        bad{registerStagedMessage(saved,id,source,p,p.pythonGoals,ChatMessage(text=goal,mine=true,mode="dialogue"))}
        val withComputer=newComputerWorkflow(saved,p.workflowTitle,p.workflowSteps,cfg,"verified snapshot fixture")
        val computer=withComputer.assistantTasks.last().workflowId
        val attached=attachStagedComputerFlow(withComputer,source,id,computer)
        assertEquals(computer,stagedFlowLink(attached,source,id)?.computerFlow)
        assertEquals(computer,chatWorkflowId(attached.messages.last(),attached))
        bad{attachStagedComputerFlow(attached,source,id,computer)}
        assertEquals(withComputer.assistantTasks,attached.assistantTasks)
    }
    @Test fun wrongSourceOwnerAndAbsentComputerGroupCannotAttach(){
        val (saved,id)=registered();val computer=UUID.randomUUID().toString()
        bad{attachStagedComputerFlow(saved,source,id,computer)}
        bad{attachStagedComputerFlow(saved,"other",id,computer)}
        bad{attachStagedComputerFlow(saved.copy(id="other-owner"),source,id,computer)}
    }
    @Test fun invalidOrOversizePlansAreRejectedBeforeSaving(){
        val p=plan();bad{validateStagedWorkflow(p.copy(pythonGoals=listOf("one")))}
        bad{validateStagedWorkflow(p.copy(pythonGoals=listOf("same","same")))}
        bad{validateStagedWorkflow(p.copy(pythonGoals=(1..5).map{"$it"+"字".repeat(1300)}))}
        bad{validateStagedWorkflow(p.copy(workflowSteps=p.workflowSteps.map{it.copy(kind="python")}))}
    }
}
