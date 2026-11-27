package com.mrfeng.kivotoschat

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject

class ChatWorkflowsTest {
    private val c=Conversation(name="助手",persona="",mode="dialogue",fileAssistantEnabled=true)
    private val goal="先搜索OpenClaw官方资料，然后整理成三点，最后生成Word报告"
    private val cfg=ApiConfig(baseUrl="https://example.com/assistant/v1",apiKey="fixture",model="openclaw/main")
    private fun plan()=localChatWorkflowIntent(c,goal)!!
    private fun bad(block:()->Unit){try{block();fail("Invalid plan accepted")}catch(_:IllegalArgumentException){}catch(_:org.json.JSONException){}}
    @Test fun explicitOrderedOperationsArePlannedWithoutAnInference(){
        val p=deterministicToolIntent(c,goal,false,false)!!
        assertEquals("workflow",p.kind);assertEquals(goal,p.goal)
        assertEquals(listOf("computer_web","text","computer_documents"),p.workflowSteps.map{it.kind})
        assertTrue(p.workflowSteps.last().output.endsWith(".docx"));assertTrue(c.assistantTasks.isEmpty())
    }
    @Test fun selfContainedCsvProductionUsesWorkflowWithoutResearchSources(){
        val request="先把 A=10、B=20 保存成 data.csv，再读取 CSV 绘制标题为「库存对比」的中文柱状图，输出 chart.png 和含合计的 summary.csv。用分步任务连续执行。"
        assertNull(researchChatCommand(request))
        val intent=deterministicToolIntent(c,request,true,false)!!
        assertEquals("python_workflow",intent.kind)
        assertEquals(2,intent.workflowSteps.size)
        assertTrue(intent.workflowSteps[1].goal.contains("chart.png"))
        assertEquals("analyze",researchChatCommand("/研读 比较这两份资料，用分步任务连续执行。")?.operation)
    }
    @Test fun ordinaryQuestionsNegationsAndDocumentSectionsAreNotSplit(){
        for(g in listOf("如何先搜索资料再生成Word报告","不要先搜索资料然后生成Word报告","比如先搜索资料再生成Word报告","她说“先搜索资料，再创建Word报告”","创建一份Word报告，包含第一章和第二章","爱你哦"))assertNull(localChatWorkflowIntent(c,g))
        assertNull(localChatWorkflowIntent(c.copy(mode="story"),goal))
        assertNull(localChatWorkflowIntent(c.copy(fileAssistantEnabled=false),goal))
    }
    @Test fun conjunctionsAreSplitAndAmbiguousFirstStepsReachTheModelInsteadOfSingleOfficeRouting(){
        assertEquals("workflow",localChatWorkflowIntent(c,"搜索OpenClaw官方资料并生成Word报告")?.kind)
        val uncertain="先弄清楚这份资料，然后生成Word报告"
        assertTrue(mayNeedWorkflowPlanning(uncertain))
        assertNull(deterministicToolIntent(c.copy(quickTaskRecognition=true),uncertain,false,false))
        assertFalse(mayNeedWorkflowPlanning("如何先查资料再生成Word报告"))
    }
    @Test fun mixedPythonAndOfficeCannotBecomeOneFakeComputerOperation(){
        val p=localChatWorkflowIntent(c,"先绘制一张柱状图，然后生成Word报告")!!
        assertEquals("staged_workflow",p.kind);assertTrue(p.pythonGoals.size>=2);assertTrue(p.workflowSteps.size>=2)
    }
    @Test fun modelPlanSurvivesQueueRoundTripAndRejectsHiddenOperations(){
        val p=plan();assertEquals(p,parseTaskIntent(taskIntentJson(p).toString()))
        val raw=taskIntentJson(p);raw.put("exec","run anything");bad{parseTaskIntent(raw.toString())}
        val badKind=taskIntentJson(p);badKind.getJSONArray("steps").getJSONObject(0).put("kind","shell");bad{parseTaskIntent(badKind.toString())}
        bad{parseTaskIntent(JSONObject().put("kind","text").put("goal","hello").put("title","隐藏规划").toString())}
    }
    @Test fun mixedWorkflowKeepsBackendOrderAndRoundTrips() {
        val text="先搜索OpenClaw官方资料，然后用Python整理数据成CSV，最后生成Word报告"
        val intent=localChatWorkflowIntent(c,text)!!
        assertEquals(listOf("computer_web","python","computer_documents"),intent.workflowSteps.map{it.kind})
        val (saved,_)=newChatWorkflowConversation(c,text,intent.workflowTitle,intent.workflowSteps,cfg,ChatMessage(text=text,mine=true,mode="dialogue"),"hermes")
        val restored=conversationsFromJson(conversationsToJson(listOf(saved))).single().assistantTasks
        assertEquals(listOf("openclaw","workshop-hermes","openclaw"),restored.map{it.executor})
        val python=restored[1]
        val filesOnly=python.copy(status="completed",remoteState="completed",remoteTaskId=python.id,result="已有图",toolReceipt="workshop-files-verified")
        assertFalse(workflowAutoStepSucceeded(filesOnly))
        assertTrue(workflowAutoStepSucceeded(filesOnly.copy(toolReceipt="workshop-text-verified")))
        val preceding=restored[0].copy(status="completed",remoteState="completed",remoteTaskId=restored[0].id,
            remoteEndpoint=restored[0].computerEndpoint,result="原网页资料",attempts=1)
        val ready=preparedWorkflowStep(listOf(preceding,python,restored[2]),python.id)
        val failed=ready.copy(status="failed",remoteTaskId=python.id,remoteEndpoint="1".repeat(64),attempts=1)
        assertThrows(IllegalArgumentException::class.java){resetFailedWorkflowPython(listOf(preceding,failed,restored[2]),failed)}
        val checked=failed.copy(toolReceipt="workshop-failed-no-files")
        val retry=resetFailedWorkflowPython(listOf(preceding,failed,restored[2]),checked)
        assertNotEquals(failed.id,retry.id)
        assertEquals(listOf(failed.id),retry.workflowPreviousAttempts)
        assertEquals(ready.input,preparedWorkflowStep(listOf(preceding,retry,restored[2]),retry.id).input)
        assertEquals(retry,tasksFromJson(tasksJson(listOf(retry))).single())
    }
    @Test fun invalidOutputAndInstructionLimitsStopBeforeTaskCreation(){
        val p=plan();bad{validateChatWorkflow("",p.workflowSteps)}
        bad{validateChatWorkflow(p.workflowTitle,p.workflowSteps.take(1))}
        val doc=p.workflowSteps.last();bad{validateChatWorkflow("报告",listOf(doc,doc))}
        bad{validateChatWorkflow("报告",listOf(doc.copy(output="../private.docx"),p.workflowSteps.first()))}
        bad{validateChatWorkflow("报告",listOf(doc.copy(goal="{{主题}}"),p.workflowSteps.first()))}
    }
    @Test fun savedPlanKeepsOriginalDataAndNeverRunsAndCannotReplaySameMessage(){
        val p=plan();val msg=ChatMessage(text=goal,mine=true,mode="dialogue")
        val (next,id)=newChatWorkflowConversation(c,goal,p.workflowTitle,p.workflowSteps,cfg,msg)
        assertTrue(next.assistantTasks.all{it.status=="queued"&&it.attempts==0&&it.remoteTaskId.isBlank()})
        assertTrue(next.assistantTasks.all{it.input.contains(goal)})
        assertEquals(id,chatWorkflowId(next.messages.last(),next));assertTrue(chatWorkflowProgress(next,id).contains("0/3"))
        bad{newChatWorkflowConversation(next,goal,p.workflowTitle,p.workflowSteps,cfg,msg)}
        assertEquals(3,next.assistantTasks.size)
        val restored=conversationsFromJson(conversationsToJson(listOf(next))).single()
        assertEquals(id,chatWorkflowId(restored.messages.last(),restored))
    }
    @Test fun planningCannotEnableDisabledCapabilitiesOrMisrouteOriginalMessage(){
        val p=plan();val msg=ChatMessage(text=goal,mine=true,mode="dialogue")
        bad{newChatWorkflowConversation(c.copy(disabledComputerCapabilities=setOf("documents")),goal,p.workflowTitle,p.workflowSteps,cfg,msg)}
        bad{newChatWorkflowConversation(c,goal,p.workflowTitle,p.workflowSteps,cfg,msg.copy(text="changed"))}
        bad{newChatWorkflowConversation(c.copy(mode="story"),goal,p.workflowTitle,p.workflowSteps,cfg,msg)}
    }
    @Test fun localSkillSuggestionsDoNotAutoApplyOrMutateTemplates(){
        val p=plan();val s=WorkflowSkill(name="官方资料报告",steps=p.workflowSteps)
        val current=c.copy(workflowSkills=listOf(s));assertEquals(listOf(s),suggestedWorkflowSkills(current,goal,p.workflowSteps))
        assertEquals(s,current.workflowSkills.single());assertTrue(current.assistantTasks.isEmpty())
    }
    @Test fun userSuppliedOfficeNameIsPreservedAndNotSilentlyReplaced(){
        val p=localChatWorkflowIntent(c,"先搜索OpenClaw官方资料，然后生成Word报告，保存为 report.docx")!!
        assertEquals("workflow",p.kind);assertEquals("report.docx",p.workflowSteps.last().output)
        assertTrue(p.workflowSteps.last().goal.contains("report.docx"))
    }
    @Test fun progressNeedsRealSuccessEvidenceNotJustCompletedText(){
        val p=plan();val (next,id)=newChatWorkflowConversation(c,goal,p.workflowTitle,p.workflowSteps,cfg,ChatMessage(text=goal,mine=true,mode="dialogue"))
        val unknown=next.copy(assistantTasks=next.assistantTasks.map{it.copy(status="completed",remoteState="unknown",result="助手说已完成")})
        assertTrue(chatWorkflowProgress(unknown,id).contains("结果待核对"));assertFalse(chatWorkflowProgress(unknown,id).contains("全部完成"))
        assertNull(chatWorkflowId(next.messages.last(),c))
    }
}
