package com.mrfeng.kivotoschat

import org.junit.Assert.*
import org.junit.Test

class SettingsAndAffinityRegressionTest {
    @Test fun legacyMixedWorkflowCannotBecomeGroupDialogueOrAQuote() {
        val ordinary = ChatMessage(id = "chat", mine = true, text = "晚上好", mode = "dialogue")
        val request = ordinary.copy(id = "request", text = "/混合流程")
        val receipt = ordinary.copy(id = "workflow-f", mine = false, detail = "dependent-workflow:{}", text = "已完成")
        val invented = ordinary.copy(id = "reply", mine = false, replyToId = request.id, text = "我去拿杯子")
        val later = ordinary.copy(id = "later", text = "你今天还好吗")
        val rows = listOf(ordinary, request, receipt, invented, later)
        assertEquals(listOf(ordinary, later), roomSceneHistory(rows, "dialogue"))
        assertFalse(visibleChatQuotes(rows, "dialogue").containsKey(invented.id))
    }

    @Test fun affinityRoundTripsOnBaseAndIsOffInNewBranches() {
        val role = Conversation(name = "岁", persona = "", affinityScore = 82, worldline = Worldline(affinityEnabled = true))
        val saved = conversationsFromJson(conversationsToJson(listOf(role))).single()
        assertEquals(82, saved.affinityScore)
        assertTrue(worldlines(listOf(saved)).single().affinityEnabled)
        assertTrue(affinityReference(saved).contains("82/100"))
        assertEquals("", affinityReference(saved.copy(worldline = Worldline())))
        val branch = prepareWorldlineBranch(saved.worldline, "新线", listOf(saved), emptyList(), WorldlineInheritance())
        assertFalse(branch.worldline.affinityEnabled)
        assertNull(branch.conversations.single().affinityScore)
    }

    @Test fun modelScoreValidationAndContextScope() {
        val role = Conversation(name = "岁", persona = "", worldline = Worldline(affinityEnabled = true), messages = listOf(
            ChatMessage(mine = true, text = "正文", mode = "dialogue"),
            ChatMessage(mine = false, text = "剧情反馈", mode = "story"),
            ChatMessage(mine = true, text = "秘密任务", mode = "dialogue").asAssistantOperation(),
            ChatMessage(mine = false, text = "第三个角色", mode = "story", speaker = "他人", speakerId = "other")))
        val body = affinityReviewMessages(role).last().content
        assertTrue(body.contains("正文") && body.contains("剧情反馈"))
        assertFalse(body.contains("秘密任务") || body.contains("第三个角色"))
        assertThrows(IllegalArgumentException::class.java) { affinityReviewMessages(role.copy(worldline = Worldline())) }
        assertEquals(72, parseAffinitySuggestion("""{"score":72,"reason":"近期主动分享"}""").score)
        listOf("101", "0", "7.5", "\"50\"").forEach { invalid ->
            assertThrows(IllegalArgumentException::class.java) {
                parseAffinitySuggestion("""{"score":$invalid,"reason":"说明"}""")
            }
        }
    }

    @Test fun settingsSearchRecognizesMultipleTermsAndRoleActionsRespectScope() {
        val role = Conversation(name = "岁", persona = "", mode = "dialogue")
        val sections = conversationSettings(role, busy = false, batchSeconds = 3)
        assertTrue(sections.any { (group, entries) -> entries.any { matchesSetting("连发 批量", group, it) } })
        assertTrue(sections.flatMap { it.second }.any { it.id == "role-avatar" && it.enabled })
        assertFalse(sections.flatMap { it.second }.any { it.id == "group-settings" })
    }
}
