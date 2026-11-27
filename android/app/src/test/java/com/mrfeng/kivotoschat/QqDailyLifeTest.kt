package com.mrfeng.kivotoschat

import org.junit.Assert.*
import org.junit.Test

class QqDailyLifeTest {
    private fun rejects(block:()->Unit){try {block();fail("invalid options accepted")}catch(_:IllegalArgumentException){}}
    @Test fun contactTimesAreFixedWidthAndReadable() {
        assertEquals("09.30",contactTimeLabel(570));assertEquals("00.00",contactTimeLabel(0));assertEquals("23.59",contactTimeLabel(1439));rejects{contactTimeLabel(1440)}
    }
    @Test fun minuteWindowsSupportSameHourAndMidnight() {
        assertTrue(contactWindowContains(9*60+30,9*60+15,9*60+45));assertFalse(contactWindowContains(9*60+45,9*60+15,9*60+45))
        assertTrue(contactWindowContains(5,23*60+30,15));assertFalse(contactWindowContains(15,23*60+30,15))
    }
    @Test fun localAndQqMinuteSettingsValidateAndSerialize() {
        val options=QqProactiveOptions(start=9,end=9,startMinute=15,endMinute=45)
        assertEquals(15,qqProactiveJson(options,"private").getInt("startMinute"))
        val local=OutreachSettings(startHour=9,endHour=9,startMinute=15,endMinute=45)
        validateOutreach(local);assertTrue(outreachWindow(local,9,30));assertFalse(outreachWindow(local,9,45))
        rejects{validateOutreach(local.copy(endMinute=15))};rejects{qqProactiveJson(options.copy(startMinute=60),"private")}
    }
    @Test fun dailyEventsAreOptInAndHaveBoundedKnownKinds() {
        assertFalse(qqEventJson(QqEventOptions()).getBoolean("enabled"))
        val value=qqEventJson(QqEventOptions(true,3,50,listOf("image","video"),"猫，游戏"))
        assertEquals(2,value.getJSONArray("kinds").length());assertEquals(3,value.getInt("limit"))
        rejects{qqEventJson(QqEventOptions(kinds=emptyList()))};rejects{qqEventJson(QqEventOptions(kinds=listOf("run-command")))};rejects{qqEventJson(QqEventOptions(limit=11))}
    }
    @Test fun randomExtraZeroKeepsOriginalSingleGenerationPathAvailable() {
        assertEquals(0,qqTurnJson(QqTurnOptions()).getInt("randomExtra"))
        val options=qqTurnJson(QqTurnOptions(multiSend=true,maxParts=8,randomExtra=4))
        assertEquals(8,options.getInt("maxParts"));assertEquals(4,options.getInt("randomExtra"))
        rejects{qqTurnJson(QqTurnOptions(randomExtra=5))}
    }
    @Test fun localProactiveUsesMinuteBoundariesBeforeAttemptReservation() {
        val c=Conversation(name="role",persona="persona")
        val s=OutreachSettings(enabled=true,startHour=9,endHour=9,startMinute=30,endMinute=45)
        val before=proactivePlan(c,s,10000000,9,0,0,minute=29);val during=proactivePlan(c,s,10000000,9,0,0,minute=30)
        assertNotNull(before.blocked);assertNull(during.blocked)
    }
}
