package com.mrfeng.kivotoschat

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DesktopTaskReadinessTest {
    private val now=1700000000000L
    private fun ready()=JSONObject().put("schema","kivotos-screen-view-v1").put("source","pc-plugin").put("action","status").put("configured",true).put("connected",true).put("controlEnabled",true).put("viewEnabled",false).put("controlExpiresAt",now+60000)
    private fun task()=AssistantTask(name="软件",input="",instruction="打开记事本写建议计划但不保存",mode="dialogue",members=emptyList(),executor="openclaw",kind="computer_desktop",status="queued",attempts=0)
    private fun rejected(block: ()->Unit){try{block();fail("Expected denial")}catch(_:IllegalArgumentException){}}
    @Test fun controlWorksWithoutPhoneViewingButViewingAloneDoesNotAuthorizeControl() {
        requireDesktopControlReady(ready(),now)
        rejected {requireDesktopControlReady(ready().put("viewEnabled",true).put("controlEnabled",false),now)}
    }
    @Test fun offlineUnboundExpiredAndMalformedStatusCannotSubmit() {
        for(raw in listOf(ready().put("configured",false),ready().put("connected",false),ready().put("controlExpiresAt",now),ready().put("controlExpiresAt",now+1800001),ready().put("controlExpiresAt","1700000060000"),ready().put("controlEnabled","true"),ready().put("source","model"),ready().put("action","frame")))rejected {requireDesktopControlReady(raw,now)}
    }
    @Test fun onlyNewDesktopSubmissionProbesAndResumingNeverNeedsANewControlGrant()=runBlocking {
        var calls=0
        val probe:suspend ()->JSONObject={calls++;ready()}
        preflightDesktopTask(task(),true,probe,{now});assertEquals(1,calls)
        preflightDesktopTask(task().copy(remoteTaskId="existing"),false,probe,{now})
        preflightDesktopTask(task().copy(kind="computer_files"),true,probe,{now})
        preflightDesktopTask(task().copy(executor="direct"),true,probe,{now});assertEquals(1,calls)
        rejected {runBlocking {preflightDesktopTask(task().copy(remoteTaskId="existing"),true,probe,{now})}};assertEquals(1,calls)
    }
    @Test fun desktopPayloadPreservesOriginalCreativeRequestAndCharacterData() {
        val original=task().copy(originalRequest="在记事本写你们今天的建议计划",characterStyle="阿罗娜活泼，普拉娜冷静。")
        val outer=JSONObject(openClawTaskPayload(original));val content=outer.getJSONArray("messages").getJSONObject(0).getString("content")
        val data=JSONObject(content.removePrefix(DESKTOP_TASK_PROMPT))
        assertEquals(original.originalRequest,data.getString("originalRequest"));assertEquals(original.characterStyle,data.getString("characterStyle"));assertEquals(original.instruction,data.getString("task"))
        assertTrue(DESKTOP_TASK_PROMPT.contains("尚未保存"));assertTrue(DESKTOP_START_GUIDANCE.contains("不调用未开放"))
    }
}
