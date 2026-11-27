package com.mrfeng.kivotoschat

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject

class CardRoutingTest {
    private fun card(name:String="新版")=parseCharacterCard(JSONObject().put("spec","chara_card_v2").put("data",JSONObject()
        .put("name",name).put("description","新角色设定").put("first_mes","新开场白").put("mes_example","卡内语气示例")).toString())
    private fun old()=Conversation(name="旧角色",persona="旧设定",greeting="旧开场白",messages=listOf(ChatMessage(text="旧聊天",mine=true,mode="story")),
        memories=listOf(MemoryEntry(topic="旧记忆",text="保留")),contextSummary="人工摘要",fileAssistantEnabled=true,quickTaskRecognition=true,
        rolePreferences=RolePreferences(address="小风",style="本会话风格",examples="已应用示例"),mode="story")
    private fun rejects(f:()->Unit){try{f();fail("invalid input accepted")}catch(_:Exception){}}

    @Test fun replacementKeepsSameRoleRecordsAndPermissionsWithoutReplayingGreeting() {
        val c=old();val k=card();val next=replaceCharacterCard(c,k,k.name,k.persona,k.greeting,false)
        assertEquals(c.id,next.id);assertEquals(c.messages,next.messages);assertEquals(c.memories,next.memories)
        assertEquals(c.contextSummary,next.contextSummary);assertTrue(next.fileAssistantEnabled);assertTrue(next.quickTaskRecognition)
        assertEquals(c.mode,next.mode);assertEquals(c.rolePreferences,next.rolePreferences)
        assertEquals(k.name,next.name);assertEquals(k.sourceJson,next.sourceCardJson)
        assertEquals(c.persona,next.previousCard!!.persona)
    }
    @Test fun clearExamplesOnlyChangesSelectedFieldAndArchivesOldPreferences() {
        val c=old();val k=card();val next=replaceCharacterCard(c,k,k.name,k.persona,k.greeting,true)
        assertEquals(c.rolePreferences.copy(examples=""),next.rolePreferences)
        assertEquals("已应用示例",next.previousCard!!.preferences.examples)
    }
    @Test fun rollbackRestoresCoreAndCanOptionallyRestoreOldPreferences() {
        val c=old();val k=card();val updated=replaceCharacterCard(c,k,k.name,k.persona,k.greeting,true)
        val core=restorePreviousCard(updated,false)
        assertEquals(c.persona,core.persona);assertEquals(c.name,core.name);assertEquals(c.greeting,core.greeting)
        assertEquals("",core.rolePreferences.examples);assertEquals(updated.persona,core.previousCard!!.persona)
        assertEquals(c.rolePreferences,restorePreviousCard(updated,true).rolePreferences)
        assertEquals(updated.persona,restorePreviousCard(core,false).persona)
        assertEquals(c.messages,core.messages)
    }
    @Test fun previousCardSurvivesConversationSerializationAndOnlyOneRevisionIsKept() {
        val c=old();val one=card("一版");val two=card("二版")
        val first=replaceCharacterCard(c,one,one.name,one.persona,one.greeting,false)
        val second=replaceCharacterCard(first,two,two.name,two.persona,two.greeting,false)
        assertEquals("一版",second.previousCard!!.name)
        assertEquals(second,conversationsFromJson(conversationsToJson(listOf(second))).single())
        assertNull(conversationsFromJson(conversationsToJson(listOf(c))).single().previousCard)
    }
    @Test fun snapshotDetectsChangedCardOrPreferencesButNotNewIncomingChat() {
        val c=old();val snapshot=cardSnapshot(c)
        assertTrue(sameCardConfiguration(c.copy(messages=c.messages+ChatMessage(text="后来消息",mine=false)),snapshot))
        assertFalse(sameCardConfiguration(c.copy(persona="被编辑"),snapshot))
        assertFalse(sameCardConfiguration(c.copy(rolePreferences=RolePreferences()),snapshot))
    }
    @Test fun exportedUpdatedCardPreservesNewRawFieldsAndEditedCore() {
        val k=card();val c=replaceCharacterCard(old(),k,"改名","编辑的新设定","编辑开场白",false)
        val result=parseCharacterCard(exportCharacterCard(c.name,c.persona,c.greeting,c.sourceCardJson))
        assertEquals("改名",result.name);assertEquals("编辑的新设定",result.persona);assertEquals("编辑开场白",result.greeting)
    }
    @Test fun invalidUpdateOrGroupReplacementLeavesSourceUnchanged() {
        val c=old();val k=card()
        rejects{replaceCharacterCard(c,k,"","x","",false)}
        rejects{replaceCharacterCard(c.copy(members=listOf(GroupMember("a","成员","设定"))),k,k.name,k.persona,k.greeting,false)}
        assertEquals("旧设定",c.persona);assertNull(c.previousCard)
        rejects{restorePreviousCard(c,false)}
    }
    @Test fun examplesDoNotOverwriteTheOriginalCardAndHaveExplicitExpressionBoundary() {
        val c=old();val modified=withRoleExample(c,RoleExample(title="示例",text="新语气"),false)
        assertEquals(c.persona,modified.persona);assertEquals(c.sourceCardJson,modified.sourceCardJson)
        assertTrue(rolePreferenceReference(modified.rolePreferences).contains("不改写身份"))
        assertTrue(card().persona.contains("卡内语气示例"))
    }
    @Test fun outreachDefaultsToDialogueEvenWhenUserIsViewingStory() {
        val c=old();val settings=OutreachSettings()
        assertEquals("dialogue",outreachDestination(c,settings))
        assertEquals("story",c.mode)
        assertEquals(c.messages,outreachContext(c,settings).messages)
        assertEquals("story",outreachDestination(c,settings.copy(targetMode="story")))
        assertEquals("story",outreachDestination(c,settings.copy(targetMode="follow")))
        assertEquals("dialogue",outreachDestination(c.copy(mode="dialogue"),settings.copy(targetMode="follow")))
    }
    @Test fun outreachPayloadUsesDestinationMemoryOriginWithoutChangingView() {
        val c=old().copy(rolePreferences=RolePreferences(memoryScope="current"),memories=listOf(
            MemoryEntry(topic="手机记忆",text="日常",origin="dialogue"),MemoryEntry(topic="剧情记忆",text="虚构",origin="story")))
        val payload=cloudRolePayload(c,OutreachSettings(targetMode="dialogue"),true)
        assertEquals("dialogue",payload.getString("mode"));assertEquals("dialogue",payload.getJSONObject("settings").getString("targetMode"))
        assertTrue(payload.getString("memories").contains("手机记忆"));assertFalse(payload.getString("memories").contains("剧情记忆"))
        assertEquals("story",c.mode)
    }
    @Test fun quotasAndUnansweredStreakRemainSharedAcrossDestinations() {
        val c=old().copy(messages=listOf(ChatMessage(text="第一次",mine=false,status="proactive",mode="dialogue",time=1),ChatMessage(text="第二次",mine=false,status="proactive",mode="story",time=2)))
        assertEquals(2,unansweredProactive(c.messages))
        for(target in listOf("dialogue","story","follow"))assertNotNull(proactivePlan(c,OutreachSettings(enabled=true,targetMode=target),100000000,12,0,0).blocked)
        rejects{validateOutreach(OutreachSettings(targetMode="both"))}
        assertTrue(outreachRoutingReference("dialogue").contains("不推进剧情"))
    }
}
