package com.mrfeng.kivotoschat

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject

class RoleExperienceTest {
    private fun c()=Conversation(id="role",name="普拉娜",persona="{{char}}称呼{{USER}}。",contextSummary="人工摘要",greeting="你好")
    private fun memory(id:String,origin:String,enabled:Boolean=true)=MemoryEntry(id=id,topic="游戏$id",text="游戏设定$id",origin=origin,pinned=true,enabled=enabled)
    private fun rejects(action:()->Unit){try{action();fail("invalid input accepted")}catch(_:IllegalArgumentException){}}

    @Test fun legacyConversationKeepsOriginalDefaultsAndPrompt() {
        assertEquals(RolePreferences(),rolePreferencesFromConversation(JSONObject()))
        assertEquals("",rolePreferenceReference(RolePreferences()))
        assertEquals("普拉娜称呼老师。",rolePersona(c()))
    }
    @Test fun preferencesAreSavedWithoutMutatingCardHistoryOrMemory() {
        val old=c().copy(sourceCardJson="{\"original\":true}",messages=listOf(ChatMessage(text="旧聊天",mine=true)),memories=listOf(memory("a","manual")))
        val updated=old.copy(rolePreferences=RolePreferences(address="小风",style="自然简短",examples="示例，不是事实",memoryScope="current"))
        val restored=conversationsFromJson(conversationsToJson(listOf(updated))).single()
        assertEquals(updated,restored)
        assertEquals(old.persona,restored.persona);assertEquals(old.sourceCardJson,restored.sourceCardJson)
        assertEquals(old.messages,restored.messages);assertEquals(old.memories,restored.memories)
        assertEquals(old.contextSummary,restored.contextSummary)
    }
    @Test fun addressSubstitutionIsLiteralAndDoesNotOverwriteOldText() {
        val next=c().copy(rolePreferences=RolePreferences(address="小风$"))
        assertEquals("普拉娜称呼小风$。",rolePersona(next))
        assertEquals("{{char}}称呼{{USER}}。",next.persona)
        assertEquals("你好",next.greeting)
    }
    @Test fun settingsBelongToTheirOwnConversation() {
        val one=c().copy(rolePreferences=RolePreferences(address="搭档"))
        val two=c().copy(id="other")
        val restored=conversationsFromJson(conversationsToJson(listOf(one,two)))
        assertEquals("搭档",restored[0].rolePreferences.address)
        assertEquals(RolePreferences(),restored[1].rolePreferences)
    }
    @Test fun originFilteringIsExplicitAndPinnedCannotBypassIt() {
        val all=c().copy(mode="dialogue",memories=listOf(memory("d","dialogue"),memory("s","story"),memory("m","mixed"),memory("u","unknown"),memory("manual","manual")))
        assertEquals(5,eligibleRoleMemories(all).size)
        val filtered=all.copy(rolePreferences=RolePreferences(memoryScope="current"))
        assertEquals(setOf("d","manual"),selectRoleMemories(filtered,"").map {it.id}.toSet())
        assertEquals(setOf("s","manual"),selectRoleMemories(filtered.copy(mode="story"),"").map {it.id}.toSet())
        assertEquals(5,filtered.memories.size)
    }
    @Test fun disabledMemoriesRemainExcludedAndBudgetStillApplies() {
        val chat=c().copy(memories=(0..20).map {memory(it.toString(),"manual",it!=0)})
        assertFalse(selectRoleMemories(chat,"游戏").any {it.id=="0"})
        assertTrue(selectRoleMemories(chat,"游戏").size<=8)
        assertTrue(selectRoleMemories(chat,"游戏").sumOf {memoryLine(it).length+1}<=2400)
    }
    @Test fun roleReferencesDistinguishExamplesFromActualExperienceAndTools() {
        val text=rolePreferenceReference(RolePreferences(relationship="熟悉的搭档",examples="只是示例",replyLength="short"))
        assertTrue(text.contains("不是发生过的对话"));assertTrue(text.contains("不据此新增记忆"));assertTrue(text.contains("1至3句"))
        assertTrue(text.contains("应用的对话/剧情模式规则优先"))
    }
    @Test fun invalidSettingsAndMalformedPersistenceAreRejected() {
        listOf(RolePreferences(address="a".repeat(25)),RolePreferences(style="a".repeat(401)),RolePreferences(relationship="a".repeat(401)),
            RolePreferences(examples="a".repeat(1201)),RolePreferences(replyLength="infinite"),RolePreferences(memoryScope="typo")).forEach {rejects{validateRolePreferences(it)}}
        rejects{rolePreferencesFromConversation(JSONObject().put("rolePreferences","invalid"))}
        rejects{rolePreferencesFromConversation(JSONObject().put("rolePreferences",JSONObject().put("address",true)))}
    }
    @Test fun cloudPayloadCarriesPreferencesAndOnlyAllowedMemoryOrigins() {
        val chat=c().copy(mode="dialogue",rolePreferences=RolePreferences(address="小风",style="随意一点",memoryScope="current"),
            memories=listOf(memory("日常","dialogue"),memory("剧情","story"),memory("混合","mixed")))
        val payload=cloudRolePayload(chat,OutreachSettings(dailyLimit=100,maxUnanswered=10),true)
        assertEquals("小风",payload.getJSONObject("rolePreferences").getString("address"))
        assertEquals("普拉娜称呼小风。",payload.getString("persona"))
        assertTrue(payload.getString("memories").contains("游戏日常"))
        assertFalse(payload.getString("memories").contains("游戏剧情"))
        assertFalse(payload.getString("memories").contains("游戏混合"))
        assertEquals(100,payload.getJSONObject("settings").getInt("limit"))
        assertEquals(10,payload.getJSONObject("settings").getInt("maxUnanswered"))
    }
    @Test fun largerAttemptLimitsAreAllowedButStillBounded() {
        validateOutreach(OutreachSettings(dailyLimit=100,maxUnanswered=10))
        rejects{validateOutreach(OutreachSettings(dailyLimit=101))}
        rejects{validateOutreach(OutreachSettings(maxUnanswered=11))}
        assertEquals(12,outreachPreset("companion",OutreachSettings()).dailyLimit)
        assertEquals(30,outreachPreset("active",OutreachSettings()).dailyLimit)
    }
}
