package com.mrfeng.kivotoschat
import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject
class ConnectionOutreachTest {
    @Test fun reconnectPinsTargetAndRejectsArbitraryCommands(){
        val id="7cfb010e-c23c-4b98-b687-faa7728f3db5"
        assertEquals("private",reconnectPayload("private",id).getString("target"))
        listOf("shell","HOST",";restart").forEach{try{reconnectPayload(it,id);fail()}catch(_:IllegalArgumentException){}}
    }
    @Test fun missingBalanceIsNotDisplayedAsZero(){
        assertEquals("未读取",outreachRemaining(null,"remainingAttempts"));assertEquals("未读取",outreachRemaining(JSONObject(),"remainingAttempts"))
        assertEquals("0",outreachRemaining(JSONObject().put("remainingAttempts",0),"remainingAttempts"))
    }
    @Test fun countdownDoesNotBecomeNegative(){
        assertTrue(outreachCountdown(-30).contains("等待调度"));assertEquals("1小时1分",outreachCountdown(3661));assertEquals("1分30秒",outreachCountdown(90))
    }
    @Test fun receiverPairingDoesNotConfuseComputers(){
        assertTrue(workshopPairCommand("https://example.com","abcdefghijklmnop","private").endsWith("-Environment private"))
        assertFalse(workshopPairCommand("https://example.com","abcdefghijklmnop").contains("-Environment"))
        try{workshopPairCommand("https://example.com","abcdefghijklmnop","shell");fail()}catch(_:IllegalArgumentException){}
        assertTrue(desktopEnvironmentLabel("private").contains("副电脑"))
    }
}
