package com.mrfeng.kivotoschat

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class StrictActorContinuityTest {
    private val line = Worldline("branch", "校园", strict = true)
    private val a = Conversation(id = "a", name = "爱丽丝", persona = "", mode = "story", worldline = line)
    private val b = a.copy(id = "b", name = "优香")
    private val c = a.copy(id = "c", name = "古关忧")
    private fun inRoom(room: Conversation, record: StoryRecord, id: String = "1", time: Long = 5) = room.copy(
        messages = room.messages + ChatMessage(id = id, text = record.evidence, mine = false, time = time,
            mode = "story", storyRecord = record))
    private fun move(actor: String, place: String, time: String, motion: StoryMotion = StoryMotion.Arrived,
        evidence: String = "", origin: String = "") = StoryMove(actor, StoryPosition(place, time),
        motion == StoryMotion.Arrived, motion, origin, evidence)

    @Test fun charactersCanBeApartButTheSameCharacterCannotBeInTwoPlacesAtOnce() {
        val aStart = move("a", "图书馆", "第1天 10:00")
        val bStart = move("b", "咖啡厅", "第1天 10:00")
        val other = move("a", "车站", "第1天 10:00", evidence = "爱丽丝从图书馆抵达车站", origin = "图书馆")
        assertTrue(storyMoveIssue(aStart, other, "爱丽丝")!!.contains("同一剧情时间"))
        assertNotNull(storyMoveIssue(aStart, other.copy(position = other.position.copy(time = "第1天 08:55")), "爱丽丝"))
        assertNull(storyMoveIssue(aStart, other.copy(position = other.position.copy(time = "第1天 10:20")), "爱丽丝"))
        val savedA = inRoom(a, StoryRecord("confirmed", "", "", moves = listOf(aStart), witnesses = setOf("a")))
        val proposedB = StoryRecord("proposed", "", "", moves = listOf(bStart), witnesses = setOf("b"))
        assertNull(storyMovesIssue(proposedB, listOf(savedA, b), line.id))
        assertNotNull(storyMovesIssue(proposedB.copy(moves = listOf(other)), listOf(savedA, b), line.id))
        assertNull(storyMovesIssue(proposedB.copy(moves = listOf(other)), listOf(savedA.copy(worldline = line.copy(id = "other")), b), line.id))
    }

    @Test fun planDoesNotOccupyDestinationAndTravelCanBeConfirmedThenArrive() {
        val start = move("a", "图书馆", "10:00")
        val plan = move("a", "车站", "10:05", StoryMotion.Planned, "爱丽丝打算去车站")
        val travel = move("a", "车站", "10:10", StoryMotion.Travelling, "爱丽丝出发前往车站")
        val arrival = move("a", "车站", "10:20", evidence = "爱丽丝抵达车站")
        val record = StoryRecord("confirmed", "", "行动", moves = listOf(start, plan), witnesses = setOf("a"))
        val room = inRoom(a, record)
        assertEquals(start, storyMap(storyTimeline(listOf(room), line.id))["a"])
        assertFalse(storyMotionProven(arrival.copy(evidence = plan.evidence)))
        assertNull(storyMoveIssue(start, travel, "爱丽丝"))
        assertNull(storyMoveIssue(travel, arrival, "爱丽丝"))
        assertEquals(plan, storyNamedMoves(room, listOf(room), "爱丽丝打算去车站。").single().copy(position = plan.position))
        assertEquals(record, storyRecordFromJson(record.json()))
    }

    @Test fun witnessesAndExplicitlyInformedRolesAreSeparatedEvenAfterAddingCast() {
        val text = "爱丽丝把暗号告诉优香。"
        val raw = JSONObject().put("evidence", text).put("fact", "今天的暗号是蓝糖").put("witnesses", JSONArray(listOf("a")))
            .put("informed", JSONArray(listOf("b", "c")))
        val record = parseStoryRecord(raw, text, setOf("a"), "rev", mapOf("a" to a.name, "b" to b.name, "c" to c.name))!!
        assertEquals(setOf("b"), record.informed)
        val saved = inRoom(a, record.copy(state = "confirmed"))
        val rows = listOf(saved, b, c)
        assertTrue(storyLedgerReference(b, rows).contains("事后获知"))
        assertFalse(storyLedgerReference(a, rows).contains("事后获知"))
        assertFalse(storyLedgerReference(c, rows).contains("蓝糖"))
    }

    @Test fun explicitStoryTimeHeadersAreAppliedToNamedActionsInOrder() {
        val text = "剧情时间：第1天 10:00\n爱丽丝在图书馆。\n第1天 10:20，爱丽丝从图书馆抵达车站。"
        val moves = storyNamedMoves(a, listOf(a), text)
        assertEquals(listOf("第1天 10:00", "第1天 10:20"), moves.map { it.position.time })
        assertEquals(listOf("图书馆", "车站"), moves.map { it.position.location })
        assertNull(storyMovesIssue(StoryRecord("proposed", "", "", moves = moves), listOf(a), line.id))
    }

    @Test fun sameMinuteUserConflictCannotBeAcceptedAsARegularTransition() {
        val now = WorldlinePosition(StoryPosition("图书馆", "第2天 09:30"), "优香", 10)
        val conflict = worldlineSceneConflict(now, StoryArrival(StoryPosition("车站", "第2天 09:30"), true, "图书馆"))!!
        assertTrue(conflict.needsDraftEdit)
        assertNull(worldlineSceneConflict(now, StoryArrival(StoryPosition("车站", "第2天 09:45"), true, "图书馆")))
    }
}
