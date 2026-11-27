package com.mrfeng.kivotoschat

import java.io.ByteArrayOutputStream
import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CompanionExperienceTest {
    @Test fun appPreferencesRoundTripAndOldBackupsStillRead() {
        val preferences = AppPreferenceBackup(AppThemeMode.DARK, true, true, backgroundOnlineProactive = true)
        fun preview(value: AppPreferenceBackup?): BackupPreview {
            val bytes = ByteArrayOutputStream()
            writeChatBackup(bytes, JSONArray(), emptyList(), JSONArray(), JSONObject(),
                preferences = value) { null }
            return readChatBackup(bytes.toByteArray().inputStream())
        }
        assertEquals(preferences, preview(preferences).preferences)
        assertNull(preview(null).preferences)
        val old = preferences.json().apply { remove("backgroundOnlineProactive") }
        assertEquals(preferences.copy(backgroundOnlineProactive = false), readAppPreferenceBackup(old))
        assertNull(readAppPreferenceBackup(preferences.json().put("onlineProactive", "false")))
    }

    @Test fun leaseRequiresMatchingAcknowledgementAndUsesMonotonicTime() {
        val reply = JSONObject().put("presenceVersion", 1).put("online", true)
            .put("ids", JSONArray(listOf("a", "b"))).put("leaseSeconds", 90)
            .put("until", Long.MAX_VALUE)
        assertEquals(76_000L, verifiedPresenceExpiry(reply, listOf("b", "a"), true, 1_000))
        assertThrows(IllegalArgumentException::class.java) {
            verifiedPresenceExpiry(reply, listOf("a", "c"), true, 1_000)
        }
        assertThrows(IllegalArgumentException::class.java) {
            verifiedPresenceExpiry(reply, listOf("a", "b"), false, 1_000)
        }
        assertEquals(0L, verifiedPresenceExpiry(reply.put("online", false), listOf("a", "b"), false, 1_000))
    }

    @Test fun onlyConfirmedEligibleHostedRolesAreCountedAsTakenOver() {
        fun status(hosted: Boolean = true, acquired: Boolean = true, enabled: Boolean = true,
            muted: Boolean = false, supported: Boolean = true, global: Boolean = true) =
            presenceRoleState(supported, global, true, enabled, muted, true, hosted, acquired)
        assertEquals(PresenceRoleState.Acquired, status())
        assertEquals(PresenceRoleState.Local, status(hosted = false))
        assertEquals(PresenceRoleState.Waiting, status(acquired = false))
        assertEquals(PresenceRoleState.RoleOff, status(enabled = false))
        assertEquals(PresenceRoleState.Muted, status(muted = true))
        assertEquals(PresenceRoleState.Unsupported, status(supported = false))
        assertEquals(PresenceRoleState.GlobalOff, status(global = false))
    }

    @Test fun memoryPreviewReflectsCorrectionRemovalAndModeIsolation() {
        val preference = MemoryEntry(topic = "饮食", text = "午餐喜欢加香菜", origin = "dialogue",
            keywords = listOf("午餐"))
        val chat = Conversation(name = "测试角色", persona = "", mode = "dialogue",
            rolePreferences = RolePreferences(memoryScope = "current"))
        val saved = revisedMemoryConversation(chat, preference)
        assertEquals("午餐喜欢加香菜", roleMemoryRecallPlan(saved, "午餐吃什么").single { it.selected }.memory.text)
        assertTrue(roleMemoryRecallPlan(saved.copy(mode = "story"), "午餐吃什么").none { it.selected })
        val corrected = revisedMemoryConversation(saved, saved.memories.single().copy(text = "午餐请去掉香菜"))
        assertEquals("午餐请去掉香菜", roleMemoryRecallPlan(corrected, "午餐吃什么").single { it.selected }.memory.text)
        val forgotten = forgetLearnedMemory(corrected, preference.id)
        assertTrue(roleMemoryRecallPlan(forgotten, "午餐吃什么").none { it.selected })
    }

    @Test fun connectionDiagnosisUsesStatusWithoutEchoingProviderBody() {
        assertEquals("HTTP 401 · 检查此服务商的 API Key 是否填写正确且仍有效。",
            apiConnectionDiagnostic(RequestHttpError(401, "PRIVATE RESPONSE")))
        assertTrue(apiConnectionDiagnostic(IOException("HTTP 429: PRIVATE RESPONSE")).contains("频率"))
        assertTrue(apiConnectionDiagnostic(RequestHttpError(503, "PRIVATE RESPONSE")).contains("网关"))
        assertFalse(apiConnectionDiagnostic(RequestHttpError(503, "PRIVATE RESPONSE")).contains("PRIVATE"))
    }
}
