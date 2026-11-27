package com.mrfeng.kivotoschat
import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject
class QqQuickControlsTest {
    private val id="7cfb010e-c23c-4b98-b687-faa7728f3db5"
    private fun route()=JSONObject().put("id","route").put("revision",7).put("controlStatus",JSONObject().put("version",1).put("day","2026-10-27"))
    @Test fun quotaResetPinsBindingScopeRevisionAndBeijingDay(){val p=qqQuickControlPayload(route(),"quota-reset",id,"events");assertEquals("route",p.getString("routeId"));assertEquals(7,p.getInt("revision"));assertEquals("2026-10-27",p.getString("day"));assertEquals("events",p.getString("scope"));assertEquals(id,p.getString("requestId"))}
    @Test fun noResetForRealAccountFundsOrUnknownScope(){listOf("wallet","all","account-money").forEach{try{qqQuickControlPayload(route(),"quota-reset",id,it);fail()}catch(_:IllegalArgumentException){}}}
    @Test fun permissionShortcutContainsNoRoleOrMemoryReplacement(){val p=qqQuickControlPayload(route(),"python-permission",id,enabled=true);assertTrue(p.getBoolean("enabled"));assertFalse(p.has("profile"));assertFalse(p.has("day"));assertFalse(p.has("apiKey"))}
    @Test fun oldServerCannotReceiveUnsupportedShortcut(){val r=route();r.remove("controlStatus");try{qqQuickControlPayload(r,"python-permission",id);fail()}catch(_:IllegalArgumentException){}}
    @Test fun discoveryPreviewCannotOpenLocalOrArbitraryLinks(){listOf("file:///etc/passwd","https://127.0.0.1/a","https://example.com/a","https://user:pass@www.bilibili.com/video/BV1234567890","https://www.bilibili.com/video/BV1234567890?redirect=x").forEach{assertFalse(it,validDiscoveryLink(it))};assertTrue(validDiscoveryLink("https://www.bilibili.com/video/BV1234567890"));assertTrue(validDiscoveryLink("https://commons.wikimedia.org/wiki/File:Cat.jpg"))}
}
