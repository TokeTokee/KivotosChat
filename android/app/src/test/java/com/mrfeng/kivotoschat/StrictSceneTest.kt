package com.mrfeng.kivotoschat

import org.junit.Assert.*
import org.junit.Test

class StrictSceneTest {
    private val line = Worldline("7511a96f-b12d-410d-bfa7-379b8a22abc8", "场景测试", strict = true)
    private val cafe = StoryPosition("咖啡厅", "第1天 15:30")
    private val old = Conversation(id = "old", name = "日奈", persona = "", mode = "story", worldline = line)
    private val guest = old.copy(id = "new", name = "爱丽丝")
    private val opening = StrictSceneStamp("scene-one", cafe, setOf(old.id), 20, opening = true)

    @Test fun samePlaceHandoffKeepsEarlierMomentsForWitnessesOnly() {
        val before = ChatMessage(id = "before", mine = true, mode = "story", time = 20,
            text = "私下确认蓝色订单", confirmedStoryPosition = cafe, strictScene = opening)
        val plan = StrictSceneChoice(StrictSceneRoute.Here, cafe.location, setOf(old.id, guest.id))
        val earlier = StrictActiveScene(opening, emptyList())
        val next = strictSceneOpening(plan, earlier, 40).copy(momentText = "欢迎来到这里")
        val after = ChatMessage(id = "after", mine = true, mode = "story", time = 40,
            text = "転场里有旧细节，但不会成为此段场景摘录", confirmedStoryPosition = next.position, strictScene = next)
        val restored = conversationsFromJson(conversationsToJson(listOf(old.copy(messages = listOf(before)), guest.copy(messages = listOf(after)))))
        val active = strictActiveScene(restored, line.id)!!
        assertEquals(setOf(old.id, guest.id), active.stamp.present)
        assertTrue(strictSceneRosterReference(old, restored, active).contains("蓝色订单"))
        val newcomer = strictSceneRosterReference(guest, restored, active)
        assertFalse(newcomer.contains("蓝色订单"))
        assertFalse(newcomer.contains("旧细节"))
        assertTrue(newcomer.contains("欢迎来到这里"))
    }

    @Test fun legacySceneRetainsTheLatestParticipatingSpeakerAndIgnoresAnotherWorldline() {
        val opening = ChatMessage(mine = true, mode = "story", time = 100, text = "（到了咖啡厅）", confirmedStoryPosition = cafe)
        val witnessed = ChatMessage(mine = false, mode = "story", time = 110, text = "日奈把菜单递过来。")
        val anotherMode = witnessed.copy(time = 120, mode = "dialogue", text = "手机消息")
        val irrelevant = witnessed.copy(time = 130, text = "另一条世界线的私下事件")
        val active = strictActiveScene(listOf(old.copy(messages = listOf(opening, witnessed, anotherMode)),
            guest.copy(worldline = line.copy(id = "other"), messages = listOf(irrelevant))), line.id)!!
        assertEquals(setOf(old.id), active.stamp.present)
        assertTrue(active.moments.any { it.text.contains("菜单") })
        assertFalse(active.moments.any { it.text.contains("手机") || it.text.contains("另一条") })
    }

    @Test fun removingSomeoneInPlaceClearsTheirActiveLocationWithoutChangingWorldlineHistory() {
        val before = ChatMessage(id = "before", mine = true, mode = "story", time = 20,
            text = "日奈在咖啡厅。", confirmedStoryPosition = cafe, strictScene = opening)
        val choice = StrictSceneChoice(StrictSceneRoute.Here, cafe.location, setOf(guest.id))
        val stamp = strictSceneOpening(choice, StrictActiveScene(opening, emptyList()), 40)
        val after = ChatMessage(id = "after", mine = true, mode = "story", time = 40,
            text = "日奈先离开。爱丽丝来到咖啡厅。", confirmedStoryPosition = stamp.position, strictScene = stamp)
        val rows = listOf(old.copy(messages = listOf(before)), guest.copy(messages = listOf(after)))
        assertEquals(setOf(guest.id), strictActiveScene(rows, line.id)?.stamp?.present)
        assertEquals(StoryMotion.Left, storyMap(storyTimeline(rows, line.id))[old.id]?.motion)
        assertEquals(stamp, strictSceneStampFromJson(stamp.json()))
    }

    @Test fun defaultDraftExplainsWhoStaysAndWhomYouMeet() {
        val change = StrictSceneChange(StrictActiveScene(opening, emptyList()), StrictSceneParticipant(guest.id, guest.name, "图书馆"),
            listOf(StrictSceneParticipant(old.id, old.name)), emptyList(), "图书馆", "rev")
        val choice = defaultStrictSceneChoice(change)
        assertEquals(StrictSceneRoute.Away, choice.route)
        val drafted = strictSceneTransitionDraft(change, choice)
        assertNull(strictSceneDraftIssue(change, choice, drafted))
        assertTrue(drafted.contains("日奈留在咖啡厅"))
        assertTrue(drafted.contains("已经到了的爱丽丝"))
        assertNotNull(strictSceneDraftIssue(change, choice, "我直接去了图书馆。"))
    }

    @Test fun longerLocationTransitionCanHaveAClosingParagraphBeforeTravel() {
        val from = WorldlinePosition(cafe, "日奈", 20)
        val conflict = WorldlineConflict(from, StoryArrival(StoryPosition("图书馆")))
        val text = "我把桌上的东西收好，离开咖啡厅。\n\n我沿路走了一段。来到图书馆。"
        assertNull(locationTransitionIssue(text, conflict, listOf("咖啡厅", "图书馆")))
        assertNotNull(locationTransitionIssue("我离开车站，来到图书馆。", conflict, listOf("咖啡厅", "图书馆")))
    }
}
