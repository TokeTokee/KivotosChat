package com.mrfeng.kivotoschat

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ToolRoutingTest {
    private val c=Conversation(name="助手",persona="",mode="dialogue",fileAssistantEnabled=true)
    private fun kind(q:String)=goalToolRoute(q)?.kind
    @Test fun goalsChooseRealToolsWithoutTheirNames(){
        assertEquals("python",kind("帮我画个小猫"))
        assertEquals("python",kind("合并这些CSV数据并按类别汇总"))
        assertEquals("computer_documents",kind("帮我做一份Excel文件，整理本月支出"))
        assertEquals("computer_documents",kind("生成一份PPT介绍项目"))
        assertEquals("computer_desktop",kind("打开记事本，输入测试内容"))
        assertEquals("computer_desktop",kind("打开刚才的docx文件"))
        assertEquals("computer_web",kind("搜索一下太阳能的最新研究并给来源"))
        assertEquals("research",kind("读取这个PDF并提取要点"))
        assertEquals("computer_files",kind("在工作目录创建一个txt写入计划"))
        assertEquals("computer_snapshots",kind("查询这个文件的历史版本"))
    }
    @Test fun officeAndWebDoNotGetStolenByGenericGeneration(){
        assertEquals("computer_documents",kind("创建Word文件，记录CSV数据的结果"))
        assertEquals("computer_web",kind("搜索网页并提取CSV数据"))
        assertEquals("image",kind("找几张猫咪壁纸"))
        assertEquals("video",kind("给我推荐B站的绘画视频"))
    }
    @Test fun explanationsAndQuotedOperationsAreNotTasks(){
        for(q in listOf("如何制作Excel文件", "怎么画一只猫", "不要生成图表", "不用Python画图", "只给代码画图", "假设打开Word会怎么样", "她说“生成Word文件”是什么意思", "今天的云真好看", "你喜欢画画吗"))assertNull(q,kind(q))
    }
    @Test fun stopAndRestoreAreNeverConvertedToNewExecution(){assertNull(kind("恢复文件的快照"));assertNull(kind("停止之前的任务"))}
    @Test fun routingDoesNotEnableAnyPermission(){
        assertEquals("clarify",deterministicToolIntent(c,"画一只猫",false,true)?.kind)
        assertEquals("clarify",deterministicToolIntent(c.copy(fileAssistantEnabled=false),"生成Excel",true,true)?.kind)
        val disabled=withAssistantCapability(c,"research",false)
        assertEquals("clarify",deterministicToolIntent(disabled,"搜索太阳能资料",true,true)?.kind)
        assertNull(deterministicToolIntent(c.copy(mode="story"),"画个猫",true,true))
        assertEquals("python",deterministicToolIntent(c,"画一盒牛奶",true,false)?.kind)
    }
    @Test fun oversizedInputsAreNotSilentlyCut(){
        val result=deterministicToolIntent(c,"生成CSV数据"+"x".repeat(1000),true,true)
        assertEquals("clarify",result?.kind);assertTrue(result!!.reason.contains("1000"))
        assertNull(mobileToolFor(c,"dialogue","生成CSV数据"+"x".repeat(1000),true,true))
    }
    @Test fun existingResultsStayOnTheirOriginalReadOnlyQueryPath(){
        val t=AssistantTask(name="原任务",input="",instruction="生成",mode="dialogue",members=emptyList(),kind="computer_documents",executor="openclaw",status="interrupted",remoteTaskId=java.util.UUID.randomUUID().toString(),remoteEndpoint="https://example.com/assistant/v1")
        val conversation=c.copy(assistantTasks=listOf(t))
        val intent=deterministicToolIntent(conversation,"查询刚才任务的结果",true,true)!!
        assertEquals("followup",intent.kind);assertEquals("query_task",intent.followupAction);assertEquals(t.id,intent.taskId)
        validateFollowupSuggestion(conversation,intent)
        assertNull(existingToolFollowup(c,"查询刚才任务的结果"))
    }
    @Test fun mixedOfficeRequirementsAreExplainedBeforeExecution(){
        val result=deterministicToolIntent(c,"生成一份含图表的Word报告",true,true)!!
        assertEquals("clarify",result.kind);assertTrue(result.reason.contains("依赖流程"))
    }
    @Test fun theMobileEntryReusesTheSamePriorityAndModeBoundary(){
        assertNull(mobileToolFor(c,"dialogue","生成Excel数据文件",true,true))
        assertEquals("python",mobileToolFor(c,"dialogue","画个猫",true,true))
        assertNull(mobileToolFor(c,"story","画个猫",true,true))
        assertNull(mobileToolFor(c,"dialogue","画个猫",false,true))
    }
    @Test fun modelCanSelectAMobileToolFromTheSameDynamicCatalog()= runBlocking {
        var called=false
        val ref=toolRoutingReference(c,true,false)
        val intent=generateTaskIntent(ApiConfig(),c,"把刚才那组按分类算一下",ReplyControl(),routingReference=ref){_,messages,_,_->
            called=true
            assertTrue(messages.any {it.role=="system" && it.content==ref})
            assertTrue(messages.last().content.contains("把刚才那组按分类算一下"))
            assertTrue(ref.contains("本会话尚未允许公开素材检索"))
            """{"kind":"python","goal":"汇总已提供数据","reason":"需要计算并返回数据文件"}"""
        }
        assertTrue(called);assertEquals("python",intent.kind)
    }
    @Test fun modelToolKindsStillRequireAGoalAndRejectUnknownCommands(){
        for(raw in listOf("""{"kind":"python"}""","""{"kind":"exec","goal":"anything"}""")) {
            try{parseTaskIntent(raw);fail(raw)}catch(_:IllegalArgumentException){}
        }
        assertEquals("image",parseTaskIntent("""{"kind":"image","goal":"星空壁纸"}""").kind)
    }
    @Test fun navigationHasOneHomePerFeatureAndSearchStillFindsIt(){
        assertEquals(hubEntries.size,hubEntries.map {it.id}.distinct().size)
        assertTrue(hubEntries.all {it.group in hubGroups})
        assertEquals("connection",filterHubEntries("复连").single().id)
        assertEquals("tools",filterHubEntries("CSV").single().id)
        assertEquals("role",filterHubEntries("称呼").single().id)
        assertEquals("context",hubEntries.single {it.id=="context"}.id)
        assertEquals("角色与记忆",hubEntries.single {it.id=="context"}.group)
    }
}
