package com.mrfeng.kivotoschat

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class RoomNarrationAndBranchTest {
    private val actor = InteractionActor("a", "优香", "", present = true, location = "旧办公室")
    private val absent = InteractionActor("b", "诺亚", "", present = false, location = "校门")
    private val world = Conversation(
        name = "自由世界",
        persona = "",
        mode = "story",
        interaction = InteractionSettings(kind = "world", enabled = true, actors = listOf(actor, absent)),
        scene = SceneState(location = "旧办公室", event = "旧事件"),
        messages = listOf(ChatMessage(text = "旧台词唯一标记", mine = false, mode = "story"))
    )

    private fun plan(room: Conversation, kind: String): InteractionPlan {
        val text = if (kind == "act") "翻过地图。" else "下一站在哪？"
        val event = JSONObject().put("speakerId", actor.id).put("kind", kind).put("text", text)
        return parseInteractionPlan(
            JSONObject().put("events", JSONArray().put(event)).toString(),
            room,
            interactionRoster(room, emptyList())
        )
    }

    @Test fun worldUsesVisibleActionsAndCanRepairSpeechOnly() {
        val group = world.copy(mode = "dialogue", members = listOf(GroupMember("a", "优香", "")),
            interaction = world.interaction.copy(kind = "group"))
        assertTrue(interactionMessages(world, emptyList(), UserProfile(), 0).first().content.contains("\"kind\":\"act\""))
        assertFalse(interactionMessages(group, emptyList(), UserProfile(), 0).first().content.contains("\"kind\":\"act\""))
        assertTrue(worldNeedsNarration(world, plan(world, "say")))
        assertFalse(worldNeedsNarration(group, plan(group, "say")))
        val action = plan(world, "act")
        assertFalse(worldNeedsNarration(world, action))
        val updated = applyInteractionBeat(world, newInteractionRecord(world, "api", "test", 0), action, 0)
        assertEquals("interaction:act", updated.messages.last().detail)
        assertEquals("翻过地图。", updated.messages.last().text)
        assertFalse(worldNeedsNarration(updated, plan(updated, "say")))
    }

    @Test fun forcedSceneStartsFreshWhileRetainingHistoryAndInvalidatingOldPlan() {
        val record = newInteractionRecord(world, "api", "test", 0)
        val scene = SceneState("废弃车站", "深夜", "广播忽然启动", "追查广播")
        val changed = forceRoomScene(world, scene)
        assertEquals(scene, changed.scene)
        assertEquals(world.scene, changed.sceneHistory.single())
        assertEquals(world.messages.single(), changed.messages.first())
        assertEquals(FORCED_ROOM_SCENE, changed.messages.last().detail)
        assertEquals(listOf("废弃车站", "校门"), changed.interaction.actors.map { it.location })
        assertFalse(interactionVersionMatches(changed, record))
        val prompt = interactionMessages(changed, emptyList(), UserProfile(), 0).joinToString { it.content }
        assertTrue(prompt.contains("广播忽然启动"))
        assertFalse(prompt.contains("旧台词唯一标记"))
        val repeated = forceRoomScene(changed, scene)
        assertFalse(interactionVersionMatches(repeated, newInteractionRecord(changed, "api", "test", 0)))
    }

    @Test fun ordinaryGroupCanAlsoForceScene() {
        val group = world.copy(mode = "dialogue", members = listOf(GroupMember("a", "优香", "")),
            interaction = InteractionSettings(kind = "group"))
        val changed = forceRoomScene(group, SceneState(event = "讨论新的出行计划"))
        assertEquals("dialogue", changed.messages.last().mode)
        assertEquals("讨论新的出行计划", changed.scene.event)
        assertFalse(interactionEnabled(changed))
    }

    @Test fun branchCopiesOnlySelectedModeAndKeepsIndependentIdentityAfterRoundTrip() {
        val user = ChatMessage(id = "user", text = "在车站", mine = true)
        val reply = ChatMessage(id = "reply", text = "下一站到了", mine = false, speakerId = "role", replyToId = user.id)
        val original = Conversation(id = "role", name = "优香", persona = "角色设定",
            messages = listOf(user, reply, ChatMessage(text = "另一模式", mine = true, mode = "dialogue"),
                ChatMessage(text = "未完成", mine = false, taskPending = true)),
            scene = SceneState(location = "车站"), fileAssistantEnabled = true, cloudSharedEvents = true,
            memories = listOf(MemoryEntry(id = "memory", topic = "交通", text = "偏好坐火车", sourceIds = listOf(user.id))))
        val branch = temporaryConversation(original, "story")
        val saved = conversationsFromJson(conversationsToJson(listOf(branch))).single()
        assertTrue(saved.temporary)
        assertNotEquals(original.id, saved.id)
        assertEquals(original.name, saved.name)
        assertEquals(listOf("在车站", "下一站到了"), saved.messages.map { it.text })
        assertNotEquals(user.id, saved.messages.first().id)
        assertEquals(saved.messages.first().id, saved.messages.last().replyToId)
        assertEquals(saved.id, saved.messages.last().speakerId)
        assertEquals(original.scene, saved.scene)
        assertEquals("偏好坐火车", saved.memories.single().text)
        assertNotEquals(original.memories.single().id, saved.memories.single().id)
        assertEquals(listOf(saved.messages.first().id), saved.memories.single().sourceIds)
        assertFalse(saved.cloudSharedEvents)
        assertFalse(saved.fileAssistantEnabled)
        assertFalse(saved.autoRoleRecall)
        assertFalse(saved.allowRoleLookup)
        assertEquals(4, original.messages.size)
        val dialogue = temporaryConversation(original, "dialogue")
        assertEquals(listOf("另一模式"), dialogue.messages.map { it.text })
        assertEquals(SceneState(), dialogue.scene)
        val storyPrompt = lifeMessages(dialogue.copy(mode = "story"), UserProfile(), "advance", "", includeDialogue = true)
            .joinToString { it.content }
        assertTrue(storyPrompt.contains("另一模式"))
        assertFalse(storyPrompt.contains("下一站到了"))
    }
}
