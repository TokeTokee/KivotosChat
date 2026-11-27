package com.mrfeng.kivotoschat

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ApiProfilesTest {
    private val legacy = JSONObject("""{"baseUrl":"https://api.deepseek.com","apiKey":"fake-a","model":"deepseek-v4-pro","streaming":false,"intentModel":"deepseek-flash"}""")

    @Test fun legacyProfilePreservesCredentialsAndExistingBehavior() {
        val saved = decodeApiProfiles(legacy)
        assertEquals("existing", saved.activeId)
        assertEquals("fake-a", saved.active.apiKey)
        assertEquals("deepseek-flash", saved.active.intentModel)
        assertFalse(saved.active.streaming)
        assertFalse(saved.active.compatibilityMode)
    }

    @Test fun switchingProfilesKeepsTheMatchingAddressKeyAndAdvancedSettings() {
        val first = decodeApiProfiles(legacy).profiles.single()
        val second = ApiProfile("custom", "自定义", ApiConfig("https://example.com/vendor/v1", "fake-b", "other", compatibilityMode = true))
        val encoded = encodeApiProfiles(ApiProfiles(second.id, listOf(first, second)))
        val reopened = decodeApiProfiles(JSONObject(encoded.toString()))
        assertEquals(first.config, reopened.profiles.first().config)
        assertEquals(second.config, reopened.active)
        assertEquals("fake-b", encoded.getString("apiKey"))
        assertNull(nativeJsonRequest(reopened.active.copy(baseUrl = first.config.baseUrl, jsonOutput = true, disableThinking = true)))
        assertNotNull(nativeJsonRequest(first.config.copy(jsonOutput = true)))
    }
}
