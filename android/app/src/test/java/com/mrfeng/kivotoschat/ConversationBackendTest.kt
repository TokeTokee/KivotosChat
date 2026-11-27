package com.mrfeng.kivotoschat

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ConversationBackendTest {
    @Test fun openClawRequestMatchesTheExistingTextBridgeAndRetainsTheLatestUserBatch() {
        val config = ApiConfig("https://bridge.example/v1", "fake", "openclaw/main")
        val messages = listOf(ApiMessage("system", "对话协议"), ApiMessage("user", "较早的资料".repeat(4000)),
            ApiMessage("assistant", "已收到"), ApiMessage("user", "本轮第一条"), ApiMessage("user", "本轮第二条"))
        val payload = JSONObject(openClawChatPayload(config, messages).toString(Charsets.UTF_8))
        assertEquals(setOf("model", "stream", "messages"), payload.keys().asSequence().toSet())
        assertEquals("openclaw/main", payload.getString("model"))
        assertFalse(payload.getBoolean("stream"))
        val rows = payload.getJSONArray("messages")
        assertEquals(1, rows.length())
        assertEquals("user", rows.getJSONObject(0).getString("role"))
        val content = rows.getJSONObject(0).getString("content")
        assertTrue(content.contains("对话协议") && content.contains("本轮第一条") && content.contains("本轮第二条"))
        assertFalse(content.contains("较早的资料"))
    }

    @Test fun aProviderRefusalIsNotAConnectionFailure() {
        assertTrue(backendConnectionFailure(ChatBackendOffline("网关离线")))
        assertTrue(backendConnectionFailure(IllegalArgumentException("原编号待确认", java.net.SocketTimeoutException())))
        assertFalse(backendConnectionFailure(ProviderRefusal("content_filter")))
        assertFalse(backendConnectionFailure(IllegalArgumentException("接口 HTTP 402")))
    }

    @Test fun relationProofMustMatchBothCurrentMessagesAndTheAllowedPair() {
        val root = JSONObject().put("relationshipUpdate", JSONObject().put("first", "a")
            .put("second", RELATIONSHIP_USER).put("label", "队友")
            .put("userEvidence", "一起组队").put("replyEvidence", "我们组队"))
        val people = setOf("a", RELATIONSHIP_USER)
        assertNotNull(proposedRelationshipUpdate(root, "我们一起组队。", "那我们组队。", people, "", emptyList()))
        assertNull(proposedRelationshipUpdate(root, "好的。", "那我们组队。", people, "", emptyList()))
        assertNull(proposedRelationshipUpdate(root, "我们一起组队。", "那我们组队。", setOf("b", RELATIONSHIP_USER), "", emptyList()))
        assertEquals("恋人", relationshipLinkLabel("恋人"))
        assertEquals("共同值日…", relationshipLinkLabel("共同值日的小伙伴"))
    }
}
