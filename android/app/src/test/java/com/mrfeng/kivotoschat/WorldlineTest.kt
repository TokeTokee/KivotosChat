package com.mrfeng.kivotoschat

import org.junit.Assert.*
import org.junit.Test

class WorldlineTest {
    private val message = ChatMessage(text = "原文", mine = true, mode = "dialogue")
    private val alice = Conversation(id = "a", name = "爱丽丝", persona = "设定", messages = listOf(message),
        memories = listOf(MemoryEntry(topic = "偏好", text = "喜欢热茶")))
    private val yuuka = Conversation(id = "b", name = "优香", persona = "设定")
    private val group = newGroup("群聊", listOf(alice, yuuka))
    private val edge = RoleRelationship("a", "b", "旧友", chatEnabled = true)
    private val source = listOf(alice, yuuka, group)

    @Test fun inheritedReferencesPointToBranchCopies() {
        val branch = prepareWorldlineBranch(Worldline(), "平行校园", source, listOf(edge), WorldlineInheritance())
        val (a, b, room) = branch.conversations
        assertEquals(listOf(a.id, b.id), room.members.map { it.id })
        assertEquals(listOf(a.id, b.id), branch.relationships.single().let { listOf(it.first, it.second) })
        assertTrue(branch.relationships.single().chatEnabled)
        assertNotEquals(message.id, a.messages.single().id)
        assertEquals("喜欢热茶", a.memories.single().text)
        val restored = conversationsFromJson(conversationsToJson(source + branch.conversations))
        assertEquals(listOf(Worldline(), branch.worldline), worldlines(restored))
        assertEquals(setOf(a.id, b.id, room.id), inWorldline(restored, a).map { it.id }.toSet())
        assertFalse(supportsLocalOutreach(a))
        assertTrue(supportsOnlineOutreach(a))
    }

    @Test fun branchFromBranchAndOptionalInheritance() {
        val first = prepareWorldlineBranch(Worldline(), "第一分支", source, listOf(edge), WorldlineInheritance())
        val second = prepareWorldlineBranch(first.worldline, "空白线", source + first.conversations,
            listOf(edge) + first.relationships, WorldlineInheritance(false, false, false, false))
        assertEquals(first.worldline.id, second.worldline.parent)
        assertTrue(second.relationships.isEmpty())
        assertTrue(second.conversations.all { it.messages.isEmpty() && it.memories.isEmpty() && it.worldBook.entries.isEmpty() })
        val restored = restoreWorldlineCopies(first.conversations, first.conversations)
        assertNotEquals(first.worldline.id, restored.first().worldline.id)
        assertEquals(1, restored.map { it.worldline.id }.distinct().size)
        assertEquals("第一分支（恢复）", restored.first().worldline.name)
    }

    @Test fun foreignRoleIsExcludedFromCastingAndLookup() {
        val branch = prepareWorldlineBranch(Worldline(), "另一条线", source, listOf(edge), WorldlineInheritance())
        val role = branch.conversations.first()
        val world = Conversation(name = "测试场景", persona = "", worldline = branch.worldline,
            interaction = InteractionSettings(kind = "world"))
        assertTrue(interactionRoster(world, source + branch.conversations).none { it.id in setOf("a", "b") })
        assertTrue(recallMentionedRoles(source, role, "查一查优香刚才说了什么").hits.isEmpty())
        assertTrue(runCatching { newGroup("跨线群", listOf(role, yuuka)) }.isFailure)
    }
}
