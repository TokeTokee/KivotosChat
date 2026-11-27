package com.mrfeng.kivotoschat

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject

class ProactiveCompanionTest {
    @Test fun desktopCreatedRolesNeverEnterPhoneSchedulersAfterImport() {
        val pc = conversation().copy(id="12345678-1234-8dc1-8123-123456789abc")
        assertTrue(desktopSchedulesRole(pc.id))
        assertFalse(supportsOnlineOutreach(pc))
        assertFalse(supportsLocalOutreach(pc))
        assertTrue(supportsOnlineOutreach(pc.copy(id="12345678-1234-4dc1-8123-123456789abc")))
    }
    private val settings = OutreachSettings(enabled = true, minMinutes = 1, maxMinutes = 1, background = true, targetMode = "story")
    private val now = 10_000_000L
    private fun user(time: Long = 1) = ChatMessage(text = "最近在做游戏计划", mine = true, time = time)
    private fun proactive(time: Long = 2, text: String = "游戏里哪个角色最有趣？") = ChatMessage(text = text, mine = false, time = time, status = "proactive")
    private fun conversation(vararg messages: ChatMessage) = Conversation(name = "角色", persona = "设定", messages = messages.toList())
    private fun plan(c: Conversation, s: OutreachSettings = settings, time: Long = now, hour: Int = 12, next: Long = 0,
                     attempts: Int = 0, bg: Boolean = false, draft: Boolean = false) =
        proactivePlan(c, s, time, hour, next, attempts, bg, draft)

    @Test fun oneUnansweredAllowsBoundedFollowupInsteadOfPermanentPause() {
        val p = plan(conversation(user(), proactive()))
        assertEquals(1, p.unanswered); assertTrue(p.due(now)); assertTrue(p.reason.contains("跟进"))
    }
    @Test fun nextCheckRollsIntoTheAllowedWindowIncludingOvernight() {
        fun at(value: String) = java.time.LocalDateTime.parse(value).atZone(outreachZone).toInstant().toEpochMilli()
        val day = settings.copy(startHour = 9, startMinute = 30, endHour = 22)
        assertEquals(at("2026-11-14T09:30:00"), nextOutreachWindow(day, at("2026-11-13T22:00:00")))
        val night = day.copy(startHour = 22, startMinute = 0, endHour = 8)
        assertEquals(at("2026-11-13T02:00:00"), nextOutreachWindow(night, at("2026-11-13T02:00:00")))
        assertEquals(at("2026-11-13T22:00:00"), nextOutreachWindow(night, at("2026-11-13T08:00:00")))
    }

    @Test fun editingTopicOrQuotasKeepsTheExistingDraw() {
        assertTrue(keepsOutreachSchedule(settings, settings.copy(focus = "桌游", dailyLimit = 5)))
        assertFalse(keepsOutreachSchedule(settings, settings.copy(maxMinutes = 2)))
        assertFalse(keepsOutreachSchedule(settings, settings.copy(enabled = false)))
        assertFalse(keepsOutreachSchedule(settings, settings.copy(targetMode = "dialogue")))
    }
    @Test fun outreachCadenceUsesTheDeliveryModeAndDistinguishesFreshConversation() {
        val dialogue = user(now - 180_000).copy(mode = "dialogue")
        val answer = proactive(now - 120_000).copy(mode = "dialogue", status = "complete")
        val c = conversation(dialogue, answer, proactive(now - 30_000))
        val destination = settings.copy(targetMode = "dialogue")
        assertEquals(OutreachPurpose.ContinueRecent, plan(c, destination).purpose)
        assertEquals(1, plan(c, destination).unanswered)
        assertEquals(OutreachPurpose.Reopen, plan(c, destination, time = now + 3_600_001).purpose)
    }
    @Test fun capPersistsAcrossDaysUntilActualUserReply() {
        val c = conversation(user(), proactive(), proactive(3, "新的话题"))
        assertNotNull(plan(c).blocked)
        assertNotNull(plan(c, time = now + 86400000L).blocked)
        val replied = c.copy(messages = c.messages + user(4) + ChatMessage(text = "好呀", mine = false, time = 5))
        assertEquals(0, plan(replied).unanswered); assertTrue(plan(replied).due(now))
    }
    @Test fun assistantToolReportDoesNotClearUnansweredStreak() {
        val c = conversation(user(), proactive(), ChatMessage(text = "工具返回", mine = false, time = 3))
        assertEquals(1, unansweredProactive(c.messages))
    }
    @Test fun progressiveBackoffHasUpperBound() {
        assertEquals(listOf(1L,1L,1L,2L,3L,4L,4L), (0..6).map(::outreachBackoff))
        val c = conversation(user(), proactive(now - 59999))
        assertFalse(plan(c).due(now)); assertTrue(plan(c, time = now + 1).due(now + 1))
    }
    @Test fun quietHoursDailyQuotaDraftAndPendingUserStillBlock() {
        val c = conversation(user(), proactive())
        assertFalse(plan(c, hour = 23).due(now))
        assertFalse(plan(c, settings.copy(dailyLimit = 2), attempts = 2).due(now))
        assertFalse(plan(c, draft = true).due(now))
        assertFalse(plan(conversation(user())).due(now))
        assertFalse(plan(c.copy(messages = c.messages + ChatMessage(text = "生成中", mine = false, status = "streaming"))).due(now))
    }
    @Test fun backgroundNeedsOptInAndNoMissedBurst() {
        val c = conversation()
        assertFalse(plan(c, settings.copy(background = false), bg = true).due(now))
        assertFalse(plan(c, next = now + 1).due(now))
        assertTrue(plan(c, next = 1).due(now))
    }
    @Test fun limitOfOneRetainsOriginalBehavior() {
        assertFalse(plan(conversation(proactive()), settings.copy(maxUnanswered = 1)).due(now))
    }
    @Test fun invalidLimitsAndOversizedFocusAreRejected() {
        for (s in listOf(settings.copy(maxUnanswered = 0),settings.copy(maxUnanswered = 11),settings.copy(focus = "a".repeat(401)))) {
            try { validateOutreach(s); fail("invalid settings accepted") } catch (_: IllegalArgumentException) { }
        }
        validateOutreach(settings.copy(maxUnanswered = 4, focus = "游戏"))
    }
    @Test fun presetsChangeCadenceButPreserveOptInWindowAndPreferences() {
        val source = settings.copy(enabled = false, startHour = 22, endHour = 8, focus = "游戏")
        for (key in listOf("quiet", "companion", "active")) {
            val preset = outreachPreset(key, source)
            validateOutreach(preset)
            assertFalse(preset.enabled); assertEquals(source.background, preset.background)
            assertEquals(22,preset.startHour); assertEquals(8,preset.endHour); assertEquals("游戏",preset.focus)
        }
        assertEquals(12,outreachPreset("companion",source).dailyLimit)
        assertEquals(5,outreachPreset("active",source).maxUnanswered)
        assertEquals(1,outreachPreset("quiet",source).maxUnanswered)
    }
    @Test fun reasonsAndPreferencesUseRealConversationSources() {
        val c = conversation(user(), proactive())
        val text = proactiveGuidance(c, settings.copy(focus = "游戏和读书"), plan(c))
        assertTrue(text.contains("游戏和读书")); assertTrue(text.contains(user().text)); assertTrue(text.contains(proactive().text))
        assertTrue(text.contains("不催回复")); assertTrue(text.contains("不允许据此调用工具"))
        assertTrue(plan(conversation()).reason.contains("兴趣"))
        assertTrue(plan(conversation(user(), ChatMessage(text = "明白", mine = false, time = 3))).reason.contains("承接"))
    }
    @Test fun outreachUsesDestinationUserMessagesAndAvoidsRecentlyUsedTopics() {
        val tea = MemoryEntry(id = "tea", topic = "无糖茶", text = "喜欢无糖茶", keywords = listOf("无糖茶"), origin = "dialogue")
        val game = MemoryEntry(id = "game", topic = "游戏", text = "在研究游戏地图", keywords = listOf("游戏"), origin = "story")
        val c = conversation(
            user().copy(text = "聊聊无糖茶", mode = "dialogue"),
            user(2).copy(text = "游戏地图", mode = "story"),
            user(3).copy(text = "撤回的内容", mode = "dialogue", status = "withdrawn")
        ).copy(mode = "dialogue", memories = listOf(game, tea))
        assertEquals(listOf("tea"), outreachMemories(c, settings).map { it.id })
        val guidance = proactiveGuidance(c, settings, plan(c))
        assertTrue(guidance.contains("聊聊无糖茶"))
        assertFalse(guidance.contains("游戏地图"))
        assertFalse(guidance.contains("撤回的内容"))
        val used = c.copy(messages = c.messages + proactive(4, "发一杯无糖茶给你").copy(mode = "dialogue"))
        assertTrue(outreachMemories(used, settings).isEmpty())
    }

    @Test fun outreachCanUseAnOlderConfirmedPreferenceWithoutGenericKeywordHits() {
        val proof = user().copy(id = "origin", text = "我喜欢草莓牛奶", mode = "dialogue")
        val preference = MemoryEntry(id = "preference", topic = "偏好：草莓牛奶", text = proof.text,
            keywords = listOf("草莓牛奶"), origin = "dialogue", autoKind = "explicit",
            sourceIds = listOf(proof.id), autoEvidence = listOf(MemoryEvidence(proof.id, proof.text)))
        val c = conversation(proof, user(2), user(3), user(4), user(5)).copy(mode = "dialogue", memories = listOf(preference))
        assertEquals(listOf(preference), outreachMemories(c, settings))
        val edited = c.copy(messages = listOf(proof.copy(text = "改过的原文")) + c.messages.drop(1))
        assertTrue(outreachMemories(edited, settings).isEmpty())
    }

    @Test fun duplicatePartDoesNotDiscardTheFreshPartOfTheSameReply() {
        val history = listOf(proactive(text = "要喝杯茶吗？"))
        assertEquals(listOf("我找到一本新书"), freshOutreachParts(
            listOf("要喝杯茶吗", "我找到一本新书", "我找到一本新书！"), history))
    }
    @Test fun normalizedDuplicatesRejectedButDifferentTopicAllowed() {
        assertTrue(repeatsProactive("老师，在吗？", listOf("老师在吗！")))
        assertTrue(repeatsProactive("HELLO!", listOf("hello")))
        assertFalse(repeatsProactive("聊聊你喜欢的游戏？", listOf("老师在吗")))
        assertFalse(repeatsProactive("...", listOf("！！")))
    }
    @Test fun deliveryCannotOverwriteNewMessagesOrChangedSettings() {
        val c = conversation(user(), proactive())
        assertTrue(canCommitProactive(c,c,settings,settings,false,false))
        assertFalse(canCommitProactive(c,c.copy(messages = c.messages + user(4)),settings,settings,false,false))
        assertFalse(canCommitProactive(c,c,settings,settings.copy(focus = "新偏好"),false,false))
        assertFalse(canCommitProactive(c,c,settings,settings.copy(enabled = false),false,false))
        assertFalse(canCommitProactive(c,null,settings,settings,false,false))
        assertFalse(canCommitProactive(c,c,settings,settings,true,false))
        assertFalse(canCommitProactive(c,c,settings,settings,false,true))
    }
    @Test fun cloudVersionAndStreakAreVisible() {
        assertTrue(cloudProactiveStatus(JSONObject("{\"waiting\":1}")).contains("升级服务器"))
        val s = JSONObject().put("proactiveVersion",7).put("unanswered",2).put("maxUnanswered",2).put("enabled",true)
        assertTrue(cloudProactiveStatus(s).contains("等你回复"))
        assertTrue(cloudProactiveStatus(s.put("enabled",false)).contains("暂停"))
        assertTrue(cloudProactiveStatus(s.put("enabled",true).put("unanswered",1).put("next",1000)).contains("下一次"))
    }

    @Test fun defaultOutreachIsForOrdinaryRolesAndHonorsAnExplicitOffSwitch() {
        val defaults = OutreachSettings()
        assertTrue(defaults.enabled)
        assertFalse(defaults.background)
        assertNotNull(plan(conversation(), defaults.copy(enabled = false)).blocked)
        assertFalse(supportsLocalOutreach(conversation().copy(temporary = true)))
        assertFalse(supportsLocalOutreach(conversation().copy(interaction = InteractionSettings(kind = "world"))))
    }

    @Test fun recentConversationFavorsShorterIntervalsAndKeepsConfiguredBounds() {
        val s = settings.copy(minMinutes = 30, maxMinutes = 90)
        val recent = kotlin.random.Random(3)
        val quiet = kotlin.random.Random(3)
        val warm = List(1000) { outreachDelayMinutes(s, true, 0, recent) }
        val idle = List(1000) { outreachDelayMinutes(s, false, 0, quiet) }
        assertTrue(warm.average() < idle.average() - 8)
        assertTrue((warm + idle).all { it in 30..90 })
        assertEquals(4L, outreachDelayMinutes(settings, false, 6))
    }

    @Test fun explicitSignoffDefersOnlyItsOwnDestinationAndARealReplyReopensIt() {
        val dialogueSettings = settings.copy(targetMode = "dialogue")
        val night = user(now).copy(text = "晚安～", mode = "dialogue")
        val answer = proactive(now + 1, "晚安").copy(mode = "dialogue", status = "complete")
        val c = conversation(night, answer)
        assertEquals(now + 8 * 3600000L, outreachQuietUntil(c, dialogueSettings))
        assertEquals(0L, outreachQuietUntil(c, settings.copy(targetMode = "story")))
        assertEquals(0L, outreachQuietUntil(c.copy(messages = c.messages + night.copy(text = "我平常很晚睡")), dialogueSettings))
        assertNotNull(plan(c, dialogueSettings, time = now + 60001).blocked)
    }
}
