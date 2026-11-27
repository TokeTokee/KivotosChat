package com.mrfeng.kivotoschat

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class WorldlineLedgerTest {
    private val line = Worldline("21e5bd9a-da75-4f08-baaf-fab85f683388", "分线", strict = true)
    private fun role(id: String, line: Worldline = this.line) =
        Conversation(id = id, name = id, persona = "", mode = "story", worldline = line, createdAt = 1)
    private fun chat(id: String, time: Long, text: String = id) =
        ChatMessage(id = id, mine = false, text = text, time = time, mode = "story")

    @Test fun pendingAndPrivateFactsDoNotReachUnwitnessedRoles() {
        val event = StoryRecord("confirmed", "", "合上手册", "只有甲知道的钥匙", witnesses = setOf("a"))
        val a = role("a").copy(messages = listOf(chat("event", 1).copy(storyRecord = event),
            chat("pending", 2).copy(storyRecord = event.copy(state = "proposed", fact = "待审事实"))))
        val b = role("b")
        val room = role("room").copy(members = listOf(GroupMember("a", "a", ""), GroupMember("b", "b", "")))
        val foreignA = role("a", Worldline())
        val all = listOf(a, b, room)
        assertTrue(storyLedgerReference(a, all).contains("钥匙"))
        assertFalse(storyLedgerReference(a, all).contains("待审事实"))
        assertEquals("", storyLedgerReference(b, all))
        assertEquals("", storyLedgerReference(room, all))
        assertEquals("", storyLedgerReference(foreignA, all))
    }

    @Test fun historicalBranchRollsBackMemoryBookAndRelationshipAndRemapsParticipants() {
        val old = MemoryEntry(id = "mem", topic = "线索", text = "旧笔记", createdAt = 1, updatedAt = 1)
        val initial = role("a").copy(messages = listOf(chat("node", 10)), memories = listOf(old), worldBook=WorldBook(enabled=false))
        val a = initial.copy(messages = initial.messages + chat("later", 30), memories = listOf(old.copy(text = "未来笔记", updatedAt = 21)),
            worldBook = WorldBook(enabled = true)).recordBranchHistory(initial, 21)
        val oldEdge = RoleRelationship("a", "b", "同学", chatEnabled = true)
        val newEdge = oldEdge.copy(label = "搭档")
        val review = StoryRecord("confirmed", "", "在广场", moves = listOf(StoryMove("b", StoryPosition("广场"))),
            witnesses = setOf("a", "b"))
        val withEvent = a.copy(messages = listOf(a.messages.first().copy(storyRecord = review), a.messages.last()))
        val branch = prepareWorldlineBranch(line, "历史分支", listOf(withEvent, role("b"), role("c").copy(createdAt = 31)),
            listOf(newEdge), WorldlineInheritance(), StoryBranchPoint("a", "node"),
            relationshipRevisions(listOf(oldEdge), listOf(newEdge), 25))
        val (copyA, copyB) = branch.conversations
        assertEquals(2, branch.conversations.size)
        assertEquals("旧笔记", copyA.memories.single().text)
        assertFalse(copyA.worldBook.enabled)
        assertEquals("同学", branch.relationships.single().label)
        assertEquals(copyB.id, copyA.messages.single().storyRecord!!.moves.single().actor)
        assertEquals(setOf(copyA.id, copyB.id), copyA.messages.single().storyRecord!!.witnesses)
        val nested = prepareWorldlineBranch(branch.worldline, "再分支", branch.conversations, branch.relationships,
            WorldlineInheritance(), StoryBranchPoint(copyA.id, copyA.messages.single().id), branch.relationshipHistory)
        assertEquals("旧笔记", nested.conversations.first().memories.single().text)
        assertEquals("同学", nested.relationships.single().label)
    }

    @Test fun structuredUpdateRequiresVisibleEvidenceAndCannotMoveTheUser() {
        val movement = JSONArray().put(JSONObject().put("actor", RELATIONSHIP_USER).put("location", "餐厅"))
            .put(JSONObject().put("actor", "b").put("location", "办公室").put("present", false))
            .put(JSONObject().put("actor", "outside").put("location", "车站"))
        val payload = JSONObject().put("evidence", "乙离开了办公室").put("moves", movement)
        assertNull(parseStoryRecord(payload, "完全不同的正文", setOf(RELATIONSHIP_USER, "b"), "revision"))
        val record = parseStoryRecord(payload, "乙离开了办公室。", setOf(RELATIONSHIP_USER, "b"), "revision")!!
        assertEquals("proposed", record.state)
        assertEquals(listOf(StoryMove("b", StoryPosition("办公室"), false)), record.moves)
        assertEquals(record, storyRecordFromJson(record.json()))
    }

    @Test fun strictWorldMovementFromAnExistingLocationWaitsForReview() {
        val source = role("a").copy(messages = listOf(chat("first", 5).copy(storyRecord =
            StoryRecord("confirmed", "", "先在办公室", moves = listOf(StoryMove("a", StoryPosition("办公室"))),
                witnesses = setOf("a")))))
        val world = role("world").copy(interaction = InteractionSettings(kind = "world", enabled = true,
            actors = listOf(InteractionActor("a", "a", "", location = "办公室"))))
        val beat = InteractionBeat("a", "act", "她低头翻开菜单。", location = "餐厅")
        val plan = InteractionPlan(emptyList(), listOf(beat), false, 0, "")
        val row = newInteractionRecord(world, "api", "scope", 0)
        val next = applyInteractionBeat(world, row, plan, 0)
        val reviewed = trackedWorldBeat(world, next, listOf(source, world), next.messages.last().id, beat)
        assertEquals("proposed", reviewed.messages.last().storyRecord!!.state)
        assertEquals("办公室", reviewed.interaction.actors.single().location)
    }

    @Test fun explicitRelationshipRemovalIsPreviewedAndRestorableInHistory() {
        val edge = RoleRelationship("a", "b", "同事", chatEnabled = true)
        val raw = JSONObject().put("relationships", JSONArray().put(JSONObject().put("first", "a")
            .put("second", "b").put("operation", "delete"))).toString()
        val preview = planRelationshipImport(raw, mapOf("a" to "甲", "b" to "乙"), listOf(edge), fromModel = true)
        assertEquals(edge, preview.changes.single().previous)
        assertEquals(listOf(edge), applyRelationshipChanges(listOf(edge), emptyList(), setOf("a", "b")))
        val saved = applyRelationshipChanges(listOf(edge), preview.changes, setOf("a", "b"))
        assertTrue(saved.isEmpty())
        val history = relationshipRevisions(listOf(edge), saved, 5)
        assertEquals(listOf(edge), relationshipsAt(saved, relationshipHistoryFromJson(JSONArray(history.map { it.json() })), 4))
    }

    @Test fun aSecondRoomChangesRevisionButAPendingSuggestionDoesNot() {
        val a = role("a")
        val b = role("b")
        val before = storyRevision(listOf(a, b), line.id, excludeOwner = a.id)
        val suggestion = chat("pending", 12).copy(storyRecord = StoryRecord("proposed", "", "有变化", fact = "事实"))
        assertEquals(before, storyRevision(listOf(a, b.copy(messages = listOf(suggestion))), line.id, a.id))
        val confirmed = suggestion.copy(storyRecord = suggestion.storyRecord!!.copy(state = "confirmed"))
        assertNotEquals(before, storyRevision(listOf(a, b.copy(messages = listOf(confirmed))), line.id, a.id))
    }
}
