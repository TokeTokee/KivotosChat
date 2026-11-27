package com.mrfeng.kivotoschat

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject

class OnlinePresenceTest {
    private val now=java.time.Instant.parse("2026-11-14T04:00:00Z").toEpochMilli()
    private fun role()=Conversation(id="r",name="角色",persona="",mode="dialogue",messages=(1..120).map{ChatMessage(id="$it",text="主动消息$it",mine=false,status="proactive",mode="dialogue",time=now-36000000)})
    @Test fun onlineHasNoDailyOrUnansweredCeilingButOfflineRetainsLimits() {
        val s=OnlineOutreachSettings(minMinutes=1,maxMinutes=1)
        assertTrue(onlineProactivePlan(role(),s,now,12,0,0,false).due(now))
        val offline=s.asOutreach().copy(dailyLimit=2,maxUnanswered=2)
        assertNotNull(proactivePlan(role(),offline,now,12,0,500).blocked)
    }
    @Test fun onlineStillHonorsSwitchQuietHoursDraftAndMinimumPacing() {
        val s=OnlineOutreachSettings(minMinutes=1,maxMinutes=1)
        assertNotNull(onlineProactivePlan(role(),s.copy(enabled=false),now,12,0,0,false).blocked)
        assertNotNull(onlineProactivePlan(role(),s,now,23,0,0,false).blocked)
        assertNotNull(onlineProactivePlan(role(),s,now,12,0,0,true).blocked)
        assertFalse(onlineProactivePlan(role().copy(messages=listOf(role().messages.last().copy(time=now))),s,now,12,0,0,false).due(now))
    }
    @Test fun lowIntensityDoesOnePlanningRoundWithoutEnablingManualMode() {
        val c=Conversation(id="g",name="群",persona="",mode="dialogue",members=listOf(GroupMember("a","甲",""),GroupMember("b","乙","")))
        assertTrue(lowIntensityEligible(c))
        val effective=lowIntensityConversation(c)
        assertFalse(c.interaction.enabled)
        assertEquals(2,effective.interaction.beats)
        assertEquals(0,effective.interaction.messageLimit)
        assertNull(interactionNextPause(effective.interaction,InteractionPlan(emptyList(),emptyList(),false,1000,""),0))
        assertEquals("online-low:g",interactionThread(JSONObject().put("owner","g").put("lane","online-low")))
        assertTrue(lowIntensitySourceCurrent(c,c))
        assertFalse(lowIntensitySourceCurrent(c,c.copy(messages=listOf(ChatMessage(text="新发言",mine=false)))))
        assertFalse(lowIntensitySourceCurrent(c,c.copy(persona="新设定")))
        assertFalse(lowIntensitySourceCurrent(c,c.copy(mode="story")))
    }
}
