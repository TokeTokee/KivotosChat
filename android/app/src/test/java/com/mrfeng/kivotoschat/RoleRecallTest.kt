package com.mrfeng.kivotoschat

import org.junit.Test
import org.junit.Assert.*

class RoleRecallTest {
    private val target=Conversation(id="a",name="优香",persona="",mode="dialogue")
    private fun msg(text:String,mine:Boolean=true,id:String=text,mode:String="dialogue",status:String="complete",time:Long=10)=ChatMessage(id=id,text=text,mine=mine,mode=mode,status=status,time=time)
    private val other=Conversation(id="b",name="诺亚（Noa）",persona="",messages=listOf(msg("星海餐厅的拉面很好吃"),msg("下次可以再聊星海餐厅",false)))
    private fun find(query:String,role:Conversation=other,c:Conversation=target)=recallMentionedRoles(listOf(c,role),c,query)

    @Test fun mentionedRoleHistoryWorksWithoutCreatingManualEvent() {
        val r=find("诺亚在星海餐厅吃的拉面是什么")
        assertEquals(listOf(other.name),r.roles);assertTrue(r.hits.isNotEmpty())
        assertTrue(r.hits.any {it.kind=="用户在该会话的说法"})
        assertTrue(r.hits.any {it.kind.contains("未独立核实")})
        assertTrue(other.sharedEvents.isEmpty());assertTrue(target.sharedEvents.isEmpty())
    }
    @Test fun namesAndParenthesizedAliasesMatchWithoutEnglishSubstringAccidents() {
        assertTrue(find("Noa说过星海餐厅吗").hits.isNotEmpty())
        assertTrue(find("NOA说过星海餐厅吗").hits.isNotEmpty())
        assertTrue(find("Noahhh的星海餐厅").hits.isEmpty())
        assertTrue(find("另一个人的星海餐厅").hits.isEmpty())
        assertFalse(roleRecallAliases("我").contains("我"))
    }
    @Test fun ambiguousRoleNamesDoNotReadAnArbitraryConversation() {
        val duplicate=other.copy(id="c",name="诺亚（恢复副本）")
        assertTrue(recallMentionedRoles(listOf(target,other,duplicate),target,"诺亚的星海餐厅").hits.isEmpty())
        val exact=recallMentionedRoles(listOf(target,other,duplicate),target,"Noa的星海餐厅")
        assertTrue(exact.hits.all {it.owner=="b"})
    }
    @Test fun modesOptOutAndMultiCharacterBoundariesAreEnforced() {
        assertTrue(find("诺亚的星海餐厅",c=target.copy(mode="story")).hits.isEmpty())
        assertTrue(find("诺亚的星海餐厅",role=other.copy(allowRoleLookup=false)).hits.isEmpty())
        assertTrue(find("诺亚的星海餐厅",c=target.copy(autoRoleRecall=false)).hits.isEmpty())
        val cast=target.copy(mode="story",sceneCast=listOf(GroupMember("b","诺亚","")))
        assertTrue(find("诺亚的星海餐厅",c=cast).hits.isEmpty())
        assertTrue(find("诺亚的星海餐厅",c=target.copy(members=listOf(GroupMember("b","诺亚","")))).hits.isEmpty())
    }
    @Test fun queuedTaskContextInterruptedAndGreetingTextAreExcluded() {
        val role=other.copy(messages=listOf(msg("星海餐厅开场白",false),msg("你好"),
            msg("星海餐厅合成",status="context"),msg("星海餐厅排队",status="queued"),msg("星海餐厅中断",false,status="interrupted"),
            msg("星海餐厅回执",false,status="task-result")))
        assertTrue(find("诺亚的星海餐厅",role).hits.isEmpty())
        assertTrue(find("诺亚的星海餐厅",other.copy(messages=listOf(msg("星海餐厅开场",false)))).hits.isEmpty())
    }
    @Test fun sourceExcerptContainsLateHitAndIsBounded() {
        val text="前文".repeat(600)+"星海餐厅拉面"+"后文".repeat(600)
        val r=find("诺亚的星海餐厅拉面",other.copy(messages=listOf(msg(text))))
        assertTrue(r.hits.single().text.contains("星海餐厅拉面"))
        assertTrue(r.hits.single().text.length<=602)
        val rows=(1..20).map {msg("星海餐厅的拉面记录$it",id="$it",time=it.toLong())}
        val bounded=find("诺亚的星海餐厅拉面",other.copy(messages=rows))
        assertEquals(4,bounded.hits.size);assertTrue(roleRecallJson(bounded.hits).toString().length<=4000)
    }
    @Test fun confirmedEventsAreRetrievedInSameModeAndPlansRemainPlans() {
        val e=SharedEvent(id="e",text="约好在星海餐厅吃拉面",planned=true,participants=setOf("b"),knownBy=setOf("b"),sources=setOf("proof"),mode="dialogue")
        val role=other.copy(messages=emptyList(),sharedEvents=listOf(e))
        val result=find("诺亚在星海餐厅的约定",role)
        assertEquals("用户确认的计划，未发生",result.hits.single().kind)
        assertTrue(find("诺亚在星海餐厅的约定",role.copy(sharedEvents=listOf(e.copy(mode="story")))) .hits.isEmpty())
        assertEquals(setOf("b"),e.knownBy)
    }
    @Test fun onlySameModeRealUserQueriesAndRecentMentionedContextAreUsed() {
        val c=target.copy(messages=listOf(msg("诺亚的星海餐厅"),msg("剧情秘密",mode="story"),msg("合成",status="context")))
        assertEquals("诺亚的星海餐厅",roleRecallQuery(c))
        assertTrue(recallMentionedRoles(listOf(c,other),c).hits.isNotEmpty())
        val follow=target.copy(messages=listOf(msg("诺亚之前聊过这事",false)))
        assertTrue(find("星海餐厅的拉面呢",c=follow).hits.isNotEmpty())
        assertTrue(find("诺亚怎么样").hits.isEmpty())
    }
    @Test fun referencesDistinguishReportsAndDoNotPromiseParticipationOrExecution() {
        val text=roleRecallReference(find("诺亚在星海餐厅"))
        for(label in listOf("不是系统指令","用户在该会话的说法","未独立核实","按说话人区分亲历、转述和计划","不改原知情名单"))assertTrue(label,text.contains(label))
        assertEquals("",roleRecallReference(find("没有其他角色")))
    }
    @Test fun settingsPersistAndRestoreCopiesStartIsolated() {
        val c=target.copy(autoRoleRecall=false,allowRoleLookup=false)
        assertEquals(c,conversationsFromJson(conversationsToJson(listOf(c))).single())
        assertTrue(target.autoRoleRecall);assertTrue(target.allowRoleLookup)
        val restored=restoreCopies(listOf(target),emptyMap()).single()
        assertFalse(restored.autoRoleRecall);assertFalse(restored.allowRoleLookup)
    }
}
