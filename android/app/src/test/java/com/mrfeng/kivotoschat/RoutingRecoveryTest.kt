package com.mrfeng.kivotoschat
import org.junit.Test
import org.junit.Assert.*
class RoutingRecoveryTest {
    private val c=Conversation(name="角色",persona="",mode="dialogue",fileAssistantEnabled=true,quickTaskRecognition=true)
    @Test fun screenshotRequestTakesMobilePathBeforeOldTaskAnalysis(){val tool=mobileToolFor(c,"dialogue","没有工具你们用python创造一个",true,true);assertEquals("python",tool);assertEquals("mobile",outgoingMessagePath(false,tool,true,true))}
    @Test fun multiCharacterConversationUsesOneMobileRoute(){val group=c.copy(name="什亭之匣",members=listOf(GroupMember("a","阿罗娜",""),GroupMember("p","普拉娜","")));val tool=mobileToolFor(group,"dialogue","没有工具你们用python创造一个",true,true);assertEquals("python",tool);assertEquals("mobile",outgoingMessagePath(false,tool,true,true))}
    @Test fun explicitCommandsStillUseExistingConfirmation(){assertEquals("command",outgoingMessagePath(true,"python",true,true))}
    @Test fun disabledToolPreservesTaskAnalysis(){assertNull(mobileToolFor(c,"dialogue","用python画一张",false,true));assertEquals("analyze",outgoingMessagePath(false,null,true,false))}
    @Test fun ordinaryChatAndNegativeRequestsDoNotExecute(){assertNull(mobileToolFor(c,"dialogue","别用Python创造工具",true,true));assertNull(mobileToolFor(c,"dialogue","Python是什么",true,true));assertEquals("chat",outgoingMessagePath(false,null,false,false))}
    @Test fun storyModeDoesNotTurnNarrationIntoRealTasks(){assertNull(mobileToolFor(c,"story","用python画一张",true,true))}
    @Test fun uppercasePythonWorks(){for(text in listOf("你们用PYTHON创造一个工具","你们用Python\n创造一个工具"))assertEquals("python",mobileToolIntent(text))}
    @Test fun nativeJsonIsOnlyEnabledForStructuredOfficialRequests(){val cfg=ApiConfig("https://api.deepseek.com","","deepseek-v4-pro",false,jsonOutput=true);assertEquals("json_object",nativeJsonRequest(cfg)!!.getJSONObject("response_format").getString("type"));assertNull(nativeJsonRequest(cfg.copy(jsonOutput=false)));assertNull(nativeJsonRequest(cfg.copy(baseUrl="https://example.com/v1")))}
    @Test fun currentVersionChangeIsExplicitAndOriginalHashSurvives(){val v=DocumentInspection("报告.docx",100,"a".repeat(64),"e618f08e-cc7c-4583-8c12-d300d8f89717",1,originalSha256="b".repeat(64),originalSize=90);assertTrue(v.versionChanged);assertFalse(v.copy(sha256="b".repeat(64)).versionChanged)}
    @Test fun approvedCurrentVersionRecordRoundTrips(){val record=DocumentOpenRecord("e618f08e-cc7c-4583-8c12-d300d8f89717","报告.docx","a".repeat(64),sourceSha256="b".repeat(64),currentSize=100);assertEquals(record,parseDocumentOpenRecord(documentOpenJson(record)))}
    @Test fun changedRecordWithoutCurrentSizeIsRejected(){val record=DocumentOpenRecord("e618f08e-cc7c-4583-8c12-d300d8f89717","报告.docx","a".repeat(64),sourceSha256="b".repeat(64));assertNull(parseDocumentOpenRecord(documentOpenJson(record)))}
}
