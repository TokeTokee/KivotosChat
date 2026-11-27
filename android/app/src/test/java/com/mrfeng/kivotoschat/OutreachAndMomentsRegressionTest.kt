package com.mrfeng.kivotoschat

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28])
class OutreachAndMomentsRegressionTest {
    @Test fun smartRoutingUsesBothModesAndFallsBackWithoutChangingFixedModes() = kotlinx.coroutines.runBlocking {
        var requestedModel = ""
        var calls = 0
        val role = Conversation(name = "角色", persona = "", mode = "dialogue", messages = listOf(
            ChatMessage(text = "手机闲聊", mine = true, mode = "dialogue"),
            ChatMessage(text = "未完成的校庆剧情", mine = false, mode = "story")))
        val config = ApiConfig(model = "main", intentModel = "fast")
        val request: ReplyRequest = { api, messages, _, _ ->
            calls++
            requestedModel = api.model
            assertTrue(messages.last().content.contains("手机闲聊"))
            assertTrue(messages.last().content.contains("未完成的校庆剧情"))
            "{\"mode\":\"story\"}"
        }
        val smart = OutreachSettings(targetMode = SMART_OUTREACH)
        assertEquals("story", resolveOutreachDestination(role, smart, config, ReplyControl(), request))
        assertEquals("fast", requestedModel)
        assertEquals("dialogue", resolveOutreachDestination(role, smart.copy(targetMode = "dialogue"), config, ReplyControl(), request))
        assertEquals(1, calls)
        assertEquals("dialogue", resolveOutreachDestination(role, smart, config, ReplyControl()) { _, _, _, _ ->
            "{\"mode\":\"both\"}"
        })
    }

    @Test fun cloudSmartModeNegotiatesWithBothServerVersions() = kotlinx.coroutines.runBlocking {
        val role = Conversation(name = "角色", persona = "", mode = "story", scene = SceneState(location = "剧场"))
        val settings = OutreachSettings(targetMode = SMART_OUTREACH)
        for (version in listOf(0, 1)) {
            val paths = mutableListOf<String>()
            val (body, _) = cloudRoleExchange(ApiConfig(), role, settings, true, listOf(role),
                transport = { _, path, _, _ ->
                    paths += path
                    org.json.JSONObject().put("smartOutreachVersion", version)
                })
            assertEquals(listOf("/cloud/status", "/cloud/sync"), paths)
            assertEquals(if (version == 0) "follow" else SMART_OUTREACH, body.getJSONObject("settings").getString("targetMode"))
            assertEquals("story", body.getString("mode"))
            assertEquals(if (version == 0) null else "剧场", body.optJSONObject("outreachScene")?.optString("location"))
        }
    }

    @Test fun freshRolesFollowDefaultsButMigrationsAndExplicitTogglesKeepTheirIntent() {
        val context = RuntimeEnvironment.getApplication()
        val offline = OutreachStore(context)
        val online = OnlineOutreachStore(context)
        offline.save("legacy",OutreachSettings(enabled=false,minMinutes=45))
        assertFalse(online.followsDefault("legacy"))
        assertFalse(online.settings("legacy").enabled)
        assertEquals(45,online.settings("legacy").minMinutes)
        assertTrue(online.followsDefault("fresh"))
        assertEquals(5,online.settings("fresh").minMinutes)
        online.setEnabled("fresh",false)
        online.saveDefaults(OnlineOutreachSettings(minMinutes=8,maxMinutes=20))
        assertTrue(online.followsDefault("fresh"))
        assertFalse(online.settings("fresh").enabled)
        assertEquals(8,online.settings("fresh").minMinutes)
        online.setFollowsDefault("fresh",false)
        online.saveDefaults(OnlineOutreachSettings(minMinutes=2,maxMinutes=6))
        assertEquals(8,online.settings("fresh").minMinutes)
        assertEquals(45,online.settings("legacy").minMinutes)
        offline.saveDefaults(OutreachSettings(minMinutes=22,background=true))
        assertTrue(offline.followsDefault("fresh"))
        assertEquals(22,offline.settings("fresh").minMinutes)
        assertTrue(offline.settings("fresh").background)
        assertEquals(45,offline.settings("legacy").minMinutes)
    }

    @Test fun oneOnlineTurnSpendsOneAttemptEvenWhenItIsAReaction() {
        val runtime=OnlineOutreachRuntime(RuntimeEnvironment.getApplication())
        val role=Conversation(id="a",name="A",persona="",mode="dialogue")
        val settings=OnlineOutreachSettings(dailyLimit=1)
        runtime.beginAttempt(role.id,settings,20_000L)
        runtime.record(role.id,"已评论")
        assertEquals(1,runtime.attempts(role.id))
        assertEquals("今日在线主动额度已用完",onlineProactivePlan(role,settings,20_000L,12,0,0L,false,1).blocked)
    }

    @Test fun feedInteractionsPersistAndRolesCannotAutomaticallyReactTwice() {
        val now=1_800_000_000_000L
        val a=Conversation(id="a",name="Zoe",persona="",moments=listOf(RoleMoment("自己的动态",time=now)))
        val p=RoleMoment("新地图",time=now+1,comments=listOf("好看"),
            roleLikes=mapOf(a.id to a.name),roleComments=listOf(RoleMomentComment(a.id,a.name,"想一起看")),
            pendingReplies=listOf(MomentReply(0,now+100000)))
        val b=Conversation(id="b",name="Alice",persona="",moments=listOf(p))
        val data=listOf(a,b)
        assertEquals(data,conversationsFromJson(conversationsToJson(data)))
        assertEquals(listOf(MomentTarget(a.id,a.moments.single().id)),automaticMomentTargets(data,a,now+2))
        assertEquals(listOf("Alice","Zoe"),contactsByName(data.reversed()).map { it.name })
    }
}
