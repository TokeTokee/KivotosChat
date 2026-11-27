package com.mrfeng.kivotoschat

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class QuickTaskAnalysisTest {
    private val c=Conversation(name="测试",persona="",mode="dialogue",fileAssistantEnabled=true,quickTaskRecognition=true)
    @Test fun ordinaryClassificationDoesNotNeedEmptyOptionalFields(){
        assertEquals(TaskIntent("chat"),parseTaskIntent("{\"kind\":\"chat\"}"))
        assertEquals(TaskIntent("chat"),parseTaskIntent("{\"kind\":\"CHAT\",\"goal\":null,\"reason\":null}"))
    }
    @Test fun bomAndCodeFenceUseSharedParser(){assertEquals("chat",parseTaskIntent("\uFEFF```json\n{\"kind\":\"chat\"}\n```").kind)}
    @Test fun taskCannotOmitExecutableGoal(){
        for(raw in listOf("{\"kind\":\"computer_files\"}","{\"kind\":\"chat\",\"goal\":{}}","{\"kind\":\"shell\",\"goal\":\"run\"}","{\"kind\":\"chat\"}{}")){
            try{parseTaskIntent(raw);fail(raw)}catch(_:Exception){}
        }
    }
    @Test fun actualQuickPathRequestsJsonAndRepairsMissingKind()=runBlocking {
        var calls=0
        val value=generateTaskIntent(ApiConfig(model="classifier"),c,"创建一个txt写入测试",ReplyControl()){cfg,messages,_,_->
            calls++;assertTrue(cfg.jsonOutput);assertFalse(cfg.streaming);assertEquals(20000,cfg.readTimeoutMs)
            assertTrue(messages.any {it.content.contains("创建一个txt写入测试")})
            if(calls==1)"{\"message\":\"ok\"}"else"{\"kind\":\"computer_files\",\"goal\":\"创建一个txt写入测试\"}"
        }
        assertEquals(2,calls);assertEquals("computer_files",value.kind)
    }
    @Test fun capturedPythonWorkflowWithDuplicateReasonUsesDependentFlow():Unit=runBlocking {
        val original="先把 A=10、B=20 保存成 CSV，再读取 CSV 画中文柱状图并输出汇总 CSV。用分步任务连续执行。"
        val raw="""{"kind":"workflow","title":"CSV保存与中文柱状图绘制流程","goal":"先保存CSV，再画图和汇总。","reason":"用户明确要求分步连续执行。","steps":[{"title":"保存CSV","goal":"把A=10、B=20保存为data.csv。","kind":"python","output":""},{"title":"画图","goal":"读取data.csv，用matplotlib绘制中文柱状图，保存bar.png。","kind":"python","output":""},{"title":"汇总","goal":"根据上一步数据输出summary.csv。","kind":"python","output":""}],"reason":"按实际工具选择。"}"""
        var calls=0
        val intent=generateTaskIntent(ApiConfig(),c,original,ReplyControl()){_,_,_,_->calls++;raw}
        assertEquals(1,calls)
        assertEquals("python_workflow",intent.kind)
        assertEquals("用户明确要求分步连续执行。",intent.reason)
        assertEquals(intent,parseTaskIntent(taskIntentJson(intent).toString()))
        val goals=workflowGoals(pythonWorkflowEditorText(intent))
        assertEquals(3,goals.size)
        assertTrue(goals[0].contains("A=10、B=20"))
        assertTrue(goals[1].contains("Pillow"))
        assertTrue(goals[1].contains("供下一步读取"))
        assertFalse(goals[2].contains("供下一步读取"))
        val message=ChatMessage(text=original,mine=true,mode="dialogue")
        val id=java.util.UUID.randomUUID().toString()
        val saved=registerChatPythonWorkflow(c,id,"fixture",message)
        assertEquals(original,saved.messages.first().text)
        assertEquals(id,workflowLinkId(saved.messages.last().detail,"fixture"))
        assertThrows(IllegalArgumentException::class.java){registerChatPythonWorkflow(saved,id,"fixture",message)}
    }

    @Test fun namedPythonArtifactsReachReviewAndKeepRequiredCsvForTheNextStep():Unit=runBlocking {
        val original="先把 A=10、B=20 保存成 CSV，再读取 CSV 画中文柱状图并输出汇总 CSV，用分步任务连续执行。"
        val raw="""{"kind":"python_workflow","goal":"$original","reason":"纯Python依赖流程","title":"CSV保存与中文柱状图汇总流程","steps":[{"title":"保存数据","goal":"将A=10、B=20两行数据以UTF-8编码保存为data.csv文件","kind":"python","output":"data.csv"},{"title":"绘制中文柱状图","goal":"读取data.csv，使用Pillow绘制中文柱状图，输出chart.png","kind":"python","output":"chart.png"},{"title":"输出汇总CSV","goal":"读取data.csv计算汇总，输出summary.csv","kind":"python","output":"summary.csv"}]}"""
        var attempts=0
        val result=generateTaskIntent(ApiConfig(),c,original,ReplyControl()){_,_,_,_->attempts++;raw}
        assertEquals(1,attempts)
        assertEquals("python_workflow",result.kind)
        assertEquals(listOf("data.csv","chart.png","summary.csv"),result.workflowSteps.map{it.output})
        val restored=parseTaskIntent(taskIntentJson(result).toString())
        assertEquals(result,restored)
        val goals=workflowGoals(pythonWorkflowEditorText(restored))
        assertTrue(goals[0].contains("文件名为 data.csv"))
        assertTrue(goals[1].contains("文件名为 chart.png"))
        assertTrue(goals[1].contains("还要使用 data.csv"))
        assertTrue(goals[1].contains("按原名原样一并输出"))
        assertTrue(goals[2].contains("文件名为 summary.csv"))
        assertEquals("",parseTaskIntent(raw.replace(",\"output\":\"data.csv\"","")).workflowSteps.first().output)
        assertThrows(IllegalArgumentException::class.java){
            parseTaskIntent(raw.replace("\"output\":\"data.csv\"","\"output\":\"../data.csv\""))
        }
    }

    @Test fun duplicateRoutingFieldsAreRejectedAndPythonCannotSelectComputerSteps(){
        for(raw in listOf("""{"kind":"chat","kind":"computer_files","goal":"write"}""",
            """{"kind":"python_workflow","title":"两步","goal":"测试","reason":"","steps":[{"title":"做图","goal":"画图","kind":"python","output":""},{"title":"控制桌面","goal":"点击","kind":"computer_desktop","output":""}]}""")){
            assertThrows(IllegalArgumentException::class.java){parseTaskIntent(raw)}
        }
    }

    @Test fun malformedOutputStopsAfterThreeRetries()=runBlocking {
        var calls=0
        try{generateTaskIntent(ApiConfig(),c,"hello",ReplyControl()){_,_,_,_->calls++;"{}"};fail()}
        catch(e:ReplyFormatException){assertTrue(e.message!!.contains("快速任务分析"))}
        assertEquals(4,calls)
    }
    @Test fun explicitProviderRefusalDoesNotRetryOrInventChat()=runBlocking {
        var calls=0
        try{generateTaskIntent(ApiConfig(),c,"hello",ReplyControl()){_,_,_,_->calls++;throw ProviderRefusal("content_filter")};fail()}catch(_:ProviderRefusal){}
        assertEquals(1,calls)
    }
    @Test fun cancellationDoesNotBecomeAFormatRepair()=runBlocking {
        var calls=0
        try{generateTaskIntent(ApiConfig(),c,"hello",ReplyControl().apply {stop()}){_,_,_,_->calls++;"{}"};fail()}catch(_:kotlinx.coroutines.CancellationException){}
        assertEquals(0,calls)
    }
    @Test fun wrongFollowupTargetCannotSurviveValidation()=runBlocking {
        var calls=0
        try{generateTaskIntent(ApiConfig(),c,"继续打开",ReplyControl()){_,_,_,_->calls++;"{\"kind\":\"followup\",\"goal\":\"继续打开\",\"reason\":\"\",\"followupAction\":\"query_task\",\"taskId\":\"00000000-0000-4000-8000-000000000000\"}"};fail()}
        catch(_:ReplyFormatException){}
        assertEquals(4,calls)
    }
    @Test fun validUnsupportedReasonRemainsVisible()=runBlocking {
        val result=generateTaskIntent(ApiConfig(),c,"请求",ReplyControl()){_,_,_,_->"{\"kind\":\"unsupported\",\"reason\":\"该操作无法执行\"}"}
        assertEquals("unsupported",result.kind);assertEquals("该操作无法执行",result.reason)
    }
    @Test fun networkTimeoutIsNotMisreportedAsBadJson()=runBlocking {
        var calls=0
        try{generateTaskIntent(ApiConfig(),c,"hello",ReplyControl()){_,_,_,_->calls++;throw java.net.SocketTimeoutException()};fail()}catch(_:java.net.SocketTimeoutException){}
        assertEquals(1,calls)
    }
}
