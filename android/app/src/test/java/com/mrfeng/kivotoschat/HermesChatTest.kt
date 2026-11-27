package com.mrfeng.kivotoschat
import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
class HermesChatTest {
    @Test fun attachmentKeepsCurrentTextAndSystemWhileDroppingOldTurns(){
        val rules=ApiMessage("system","角色和格式约定")
        val old=(1..30).flatMap { listOf(ApiMessage("user","旧消息$it"),ApiMessage("assistant","旧回复$it")) }
        val current=ApiMessage("user","请阅读文件\n"+"附件内容".repeat(9000))
        val closing=ApiMessage("system","保留输出约定")
        val result=fitHermesReply(listOf(rules)+old+current+closing)!!
        assertEquals(rules,result.first())
        assertEquals(listOf(current,closing),result.takeLast(2))
        assertTrue(result.size<=50)
        assertFalse(result.any{it.content=="旧消息1"})
        assertNotNull(hermesChatMessages(result))
        assertNull(fitHermesReply(listOf(rules,ApiMessage("user","X".repeat(60001)))))
    }
    @Test fun contextKeepsRoleMemoryAndMessageRoles(){
        val messages=listOf(ApiMessage("system","角色：测试角色；记忆：喜欢热茶"),ApiMessage("user","今天喝什么？"),ApiMessage("system","按JSON格式回复"))
        val data=hermesChatMessages(messages)
        assertEquals(3,data.length());assertTrue(data.getJSONObject(0).getString("content").contains("热茶"))
        assertEquals("user",data.getJSONObject(1).getString("role"))
    }
    @Test fun wholeContextIsNeverSilentlyTruncated(){
        try{hermesChatMessages(listOf(ApiMessage("system","x".repeat(60000)),ApiMessage("user","hi")));fail()}catch(_:IllegalArgumentException){}
        try{hermesChatMessages(listOf(ApiMessage("system","no user")));fail()}catch(_:IllegalArgumentException){}
    }
    @Test fun existingReplyProtocolAndMemoryCallbackUseSuppliedBackend()=runBlocking {
        var count=0;var callback=false
        val text=generateModeReply(ApiConfig(),listOf(ApiMessage("system","记忆：喜欢热茶"),ApiMessage("user","喝什么？")),"dialogue",ReplyControl(),memoryInstruction="可附带记忆候选",onMemoryData={callback=true},requester={_,messages,_,_->
            count++;val payload=hermesChatMessages(messages).toString();assertTrue(payload.contains("热茶"));assertTrue(payload.contains("记忆候选"));"{\"message\":\"要不要喝杯热茶？\"}"
        }){}
        assertEquals("要不要喝杯热茶？",text);assertEquals(1,count);assertTrue(callback)
    }
    @Test fun groupUsesSuppliedBackendAndPreservesSeparateSpeakers()=runBlocking {
        val c=Conversation(name="测试群",persona="测试",members=listOf(GroupMember("a","甲","喜欢热茶"),GroupMember("b","乙","说话简短")),messages=listOf(ChatMessage(text="请大家分别回答今天喝什么",mine=true,mode="dialogue")))
        var calls=0
        val replies=generateGroupReply(ApiConfig(),c,listOf(ApiMessage("user","请大家分别回答今天喝什么")),ReplyControl(),requester={_,messages,_,_->
            calls++;val payload=hermesChatMessages(messages).toString();assertTrue(payload.contains("喜欢热茶"));assertTrue(payload.contains("speakerId"))
            """{"messages":[{"speakerId":"a","text":"我想喝热茶。"},{"speakerId":"b","text":"温水就好。"}]}"""
        })
        assertEquals(1,calls);assertEquals(listOf("a","b"),replies.map{it.speakerId})
    }
    @Test fun readinessLabelsDoNotSuggestModelInference(){
        assertTrue(hermesReadyLabel("tools-enabled").contains("工具"))
        assertTrue(hermesReadyLabel("authentication-refused").contains("认证"))
        assertTrue(hermesReadyLabel("gateway-connection-or-response").contains("网关"))
    }
    @Test fun auxiliaryStagesCannotBeMistakenForRoleReplies(){
        assertTrue(hermesPhaseMatches(JSONObject(),"reply"))
        val summary=JSONObject().put("phase","summary")
        assertTrue(hermesPhaseMatches(summary,"summary"));assertFalse(hermesPhaseMatches(summary,"reply"))
        assertFalse(hermesPhaseMatches(JSONObject().put("phase","memory"),"reply"))
    }
    @Test fun summaryCacheCannotCrossUserAnchorOrChangedSource(){
        val cached=JSONObject().put("anchor","message-1").put("digest","source-1").put("raw","摘要")
        assertEquals("摘要",hermesSummaryResult(cached,"message-1","source-1"))
        assertNull(hermesSummaryResult(cached,"message-2","source-1"));assertNull(hermesSummaryResult(cached,"message-1","source-2"))
    }
    @Test fun hermesGroupToolRequestsRespectExistingSwitches(){
        val group=Conversation(name="群",persona="群",members=listOf(GroupMember("a","甲",""),GroupMember("b","乙","")))
        assertEquals("python",mobileToolFor(group,"dialogue","画一张曲线图",true,false));assertEquals("python",mobileToolFor(group,"dialogue","画一盒草莓牛奶并附CSV",true,false));assertEquals("python",mobileToolIntent("画一只猫"))
        assertNull(mobileToolFor(group,"dialogue","画一张曲线图",false,false))
        assertNull(mobileToolFor(group,"dialogue","不要画图",true,true))
        assertNull(mobileToolFor(group,"story","画一张曲线图",true,true))
        assertEquals("video",mobileToolFor(group,"dialogue","找几个猫咪视频",false,true))
    }
    @Test fun changedSummaryAndMemorySourcesCannotReuseOldResults(){
        val pending=JSONObject().put("digest","original")
        for(phase in listOf("summary","summaryDraft","memory")){
            assertTrue(hermesAuxiliarySourceMatches(pending,phase,"original"))
            assertFalse(hermesAuxiliarySourceMatches(pending,phase,"edited"))
        }
        assertTrue(hermesAuxiliarySourceMatches(JSONObject(),"reply","current-clock"))
    }
    @Test fun storyUsesSelectedBackendAndKeepsStateAsProposal()=runBlocking {
        var calls=0;var proposed:SceneProposal?=null;var phone="";var remembered=false
        val base=SceneState(location="街道")
        val text=generateModeReply(ApiConfig(),listOf(ApiMessage("system","出场角色：普拉娜；记忆：喜欢安静。"),ApiMessage("user","我们走进咖啡店。")),"story",ReplyControl(),onScene={proposed=parseSceneProposal(it.optJSONObject("sceneUpdate"),base)},onPhone={phone=it},onMemoryData={remembered=true},requester={_,messages,_,_->
            calls++;assertTrue(hermesChatMessages(messages).toString().contains("普拉娜"))
            """{"story":"普拉娜轻轻推开门，店里很安静。她给还在路上的老师发了一条短信。","phoneMessage":"我到了。","sceneUpdate":{"reason":"用户明确说走进咖啡店","changes":{"location":"咖啡店"}}}"""
        }){}
        assertEquals(1,calls);assertTrue(text.contains("推开门"));assertEquals("街道",base.location);assertEquals("咖啡店",proposed!!.next.location);assertEquals("我到了。",phone);assertTrue(remembered)
    }
    @Test fun sceneInspectionUsesSelectedBackendWithoutRewritingStory()=runBlocking {
        var calls=0;val base=SceneState(location="街道")
        val proposal=extractSceneUpdate(ApiConfig(),base,listOf(ChatMessage(text="我们去餐厅吧",mine=true,mode="story")),"她点了点头。",ReplyControl(),requester={_,messages,_,_->
            calls++;assertTrue(hermesChatMessages(messages).toString().contains("不继续写故事"));"""{"sceneUpdate":null}"""
        })
        assertNull(proposal);assertEquals("街道",base.location);assertEquals(1,calls)
    }
    @Test fun switchingModeCannotConsumeTheOtherModesPendingReply(){
        val old=JSONObject()
        assertTrue(hermesModeMatches(old,"reply","dialogue"));assertFalse(hermesModeMatches(old,"reply","story"))
        val story=JSONObject().put("mode","story")
        assertTrue(hermesModeMatches(story,"reply","story"));assertFalse(hermesModeMatches(story,"reply","dialogue"))
        assertFalse(hermesModeMatches(story,"summary","dialogue"))
    }
    @Test fun groupChatAndStoryUseTheirOwnReplyProtocols(){
        val c=Conversation(name="角色",persona="",mode="story")
        assertEquals("mode",hermesReplyRoute(c))
        assertEquals("group",hermesReplyRoute(c.copy(mode="dialogue",members=listOf(GroupMember("a","甲","")))))
    }
    @Test fun sceneResultNeverMatchesRoleOrMemoryPhase(){
        val scene=JSONObject().put("phase","scene")
        assertTrue(hermesPhaseMatches(scene,"scene"));assertFalse(hermesPhaseMatches(scene,"reply"));assertFalse(hermesPhaseMatches(scene,"memory"))
        assertFalse(hermesAuxiliarySourceMatches(JSONObject().put("digest","old"),"scene","changed"))
    }
}
