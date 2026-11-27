package com.mrfeng.kivotoschat

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ChannelAndStrictWorldlineTest {
    private val line = Worldline("branch", "校园", strict = true)
    private val room = Conversation(id = "alice", name = "爱丽丝", persona = "", worldline = line, mode = "story")
    private val cafe = WorldlinePosition(StoryPosition("咖啡厅"), "爱丽丝", 22)
    private val arrived = "爱丽丝已在咖啡厅门口接到你，双方见面并开始闲聊。"
    private fun suggestion(evidence: String) = ModeTransitionSuggestion("dialogue", "下一段用手机聊", evidence)
    private fun proposed(text: String, evidence: String = text) = modeTransitionProposal(
        JSONObject().put("modeSuggestion", suggestion(evidence).json()), "story", text)

    @Test fun meetingAndFaceToFaceChatNeverTriggerThePhoneCardEvenFromAnOldReply() {
        assertNull(proposed(arrived))
        assertNull(proposed("她低头看了一眼手机，又接着跟你聊起来。"))
        assertNull(proposed("她想起昨天到家给你发消息的事。", "发消息"))
        assertNull(localModeTransition("story", "", "不用发消息了，我们接着当面聊。"))
        val legacy = ChatMessage(text = arrived, mine = false, mode = "story", modeSuggestion = suggestion(arrived))
        assertNull(recentModeTransition(room.copy(messages = listOf(legacy))))
    }

    @Test fun actualPhoneHandoffIsAvailableButOnlyActualSendingCreatesABubble() {
        val text = "她道别时说，到家后给你发消息。"
        assertEquals("dialogue", proposed(text, "给你发消息")?.target)
        assertEquals("dialogue", localModeTransition("story", "", text)?.target)
        assertFalse(storyShowsPhoneSent(text))
        assertTrue(storyShowsPhoneSent("她走远后用手机给你发送了一条消息。"))
        assertFalse(storyShowsPhoneSent("她翻看昨天发给你的一条消息。"))
    }

    @Test fun strictBranchesRecognizeWrappedArrivalsAndRelatedPlaces() {
        val arrival = storyArrival("（我们现在到了蛋糕店）", emptyList())!!
        assertNotNull(worldlineSceneConflict(cafe, arrival))
        assertNull(worldlineSceneConflict(cafe, storyArrival("（到咖啡厅门口了。）", emptyList())!!))
        assertNotNull(worldlineSceneConflict(cafe, storyArrival("我从游戏厅来到蛋糕店。", emptyList())!!))
        assertNull(worldlineSceneConflict(cafe, storyArrival("我从咖啡厅来到蛋糕店。", emptyList())!!))
        assertNull(storyArrival("我想晚点去蛋糕店。", emptyList()))
    }

    @Test fun strictDraftCannotTeleportUserButFreeStoryAndPhoneAreUntouched() {
        val impossible = "两人走进蛋糕店，店员递过菜单。"
        assertTrue(strictStoryViolation(room, cafe, impossible)!!.contains("咖啡厅"))
        assertNotNull(strictStoryViolation(room, cafe, "你和爱丽丝来到了蛋糕店。"))
        assertNotNull(strictStoryViolation(room, cafe, "地点：蛋糕店\n你低头看菜单。"))
        assertNull(strictStoryViolation(room, cafe, "你已经在咖啡厅门口等她了。"))
        assertNull(strictStoryViolation(room, cafe, "爱丽丝到了蛋糕店。她说：‘如果你到了蛋糕店，可以来看看。’"))
        assertNull(strictStoryViolation(room, cafe, "她问：“你到了蛋糕店？”"))
        assertNull(strictStoryViolation(room.copy(mode = "dialogue"), cafe, impossible))
        assertNull(strictStoryViolation(room.copy(worldline = line.copy(strict = false)), cafe, impossible))
        assertNull(strictStoryViolation(room.copy(temporary = true), cafe, impossible))
    }

    @Test fun oldStrictBranchFindsUserLocationWithoutPromotingModelOrOtherTimeline() {
        val previous = room.copy(messages = listOf(
            ChatMessage(text = "（到了咖啡厅。）", mine = true, mode = "story", time = 12),
            ChatMessage(text = "到了蛋糕店。", mine = false, mode = "story", time = 13),
            ChatMessage(text = "我在游戏厅。", mine = true, mode = "dialogue", time = 14)))
        val another = room.copy(worldline = line.copy(id = "other"), messages = previous.messages.map { it.copy(time = 95) })
        assertEquals("咖啡厅", savedWorldlinePosition(listOf(previous, another), line.id)?.position?.location)
        assertNull(savedWorldlinePosition(listOf(previous.copy(worldline = line.copy(strict = false))), line.id))
    }

    @Test fun modelMetadataCannotReplaceLocationOrDiscardSeparateEventSuggestion() {
        val base = SceneState(location = "咖啡厅")
        val impossible = SceneProposal(base, base.copy(location = "蛋糕店"), "地点更新")
        assertNull(strictSceneSuggestion(impossible, cafe))
        val both = impossible.copy(next = impossible.next.copy(event = "继续讨论计划"))
        assertEquals(base.copy(event = "继续讨论计划"), strictSceneSuggestion(both, cafe)?.next)
    }
}
