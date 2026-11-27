package com.mrfeng.kivotoschat

import org.json.JSONObject
import kotlinx.coroutines.async
import org.junit.Assert.*
import org.junit.Test

class ChatDelivery29Test {
    @Test fun weightedDrawUsesOneRollWithRareFive() {
        assertEquals(mapOf(1 to 42, 2 to 33, 3 to 15, 4 to 8, 5 to 2),
            (0..99).groupingBy(::messageBurstSize).eachCount())
    }

    @Test fun waitingForTheNextBubbleIsLengthBasedAndCanBeInterrupted() = kotlinx.coroutines.runBlocking {
        assertTrue(messageTypingDelay("多写一些内容".repeat(12)) > messageTypingDelay("嗯"))
        assertTrue(messageTypingDelay("很长".repeat(900)) <= 5600)
        val control = ReplyControl()
        val sent = mutableListOf("已发送")
        val remainder = async {
            try {
                awaitMessageBubble("等一会才发的内容".repeat(20), control)
                sent += "未发送"
            } catch (_: kotlinx.coroutines.CancellationException) { }
        }
        kotlinx.coroutines.yield()
        control.stop()
        remainder.await()
        assertEquals(listOf("已发送"), sent)
    }

    @Test fun recognizesAnAcceptedProposalOriginallyMadeByTheCharacter() {
        val proposal = groundedPersonalRelationship("好啊，我们在一起吧。", "我也愿意。我们就是恋人。", "role", "",
            emptyList(), "你愿意和我成为恋人吗？")
        assertEquals("恋人", proposal?.relation?.label)
        assertNull(groundedPersonalRelationship("我们去咖啡馆吧。", "好啊。", "role", "", emptyList()))
    }

    @Test fun burstKeepsEveryWordAndStructureAndDoesNotInventMessages() {
        val content = "到家了。外面好冷！我去泡杯茶。你也记得添衣。"
        assertEquals(listOf("到家了。", "外面好冷！", "我去泡杯茶。\n\n你也记得添衣。"),
            splitMessageBurst(content, 3).first)
        val fenced = "例子：\n```python\nprint(42)\n```"
        assertEquals(listOf(fenced), splitMessageBurst(fenced, 5).first)
        assertEquals(listOf("晚安"), splitMessageBurst("晚安", 5).first)
        assertEquals(listOf("A\n\nB\n\nC"), splitMessageBurst("A[[next]]B[[next]]C", 1).first)
        assertEquals(listOf("A", "B\n\n素材"), appendBurstMaterial(listOf("A", "B"), "素材"))
    }

    @Test fun cloudKeepsFiveBubblesWhileLegacyEnvelopeAndSideEffectStillWork() {
        val raw = "甲[[next]]乙[[next]]丙[[next]]丁[[next]]戊" +
            """[[plan:{"base":5,"complexity":"simple","delivery":"burst-v1"}]][[make:画一张表]]"""
        val (bubbles, goal) = cloudMessageBurst(raw, 0)
        assertEquals(listOf("甲", "乙", "丙", "丁", "戊"), bubbles)
        assertEquals("画一张表", goal)
        assertEquals("", splitMessageBurst(raw, 5).second)
        assertEquals(listOf("甲", "乙"), cloudMessageBurst("甲[[next]]乙[[plan:{\"base\":2}]]", 0).first)
    }

    @Test fun screenshotWorksWithoutAnyStructuredRelationshipField() {
        val request = "我爱你，你愿意和我成为恋人吗"
        val body = "老师，你总是这样突然把我的心跳变成一道没有选项的单选题。不过这次，我不绕弯子。" +
            "我也爱你，愿意。从今天起，我们的相处就是我们一起写下的答案了。"
        val plain = JSONObject().put("message", body)
        val answer = parseDialogueReply(plain.toString())
        assertNull(proposedRelationshipUpdate(plain, request, answer, setOf(RELATIONSHIP_USER, "role"), "rev", emptyList()))
        assertEquals("恋人", groundedPersonalRelationship(request, answer, "role", "rev", emptyList())?.relation?.label)
        val role = Conversation(id = "role", name = "角色", persona = "", messages = listOf(
            ChatMessage(id = "q", text = request, mine = true, mode = "dialogue", time = 11),
            ChatMessage(id = "a", text = answer, mine = false, mode = "dialogue", time = 12, replyToId = "q"),
            ChatMessage(id = "later", text = "别忘了明天带伞", mine = false, mode = "dialogue", time = 13, status = "proactive")
        ))
        val recovered = latestPersonalRelationshipEvidence(role, "rev", emptyList(), 0)!!
        assertEquals("a", recovered.first)
        assertEquals("恋人", recovered.second.relation?.label)
        assertNull(latestPersonalRelationshipEvidence(role, "rev", emptyList(), 12))
        assertNull(latestPersonalRelationshipEvidence(role.copy(messages = role.messages.map {
            if (it.id == "a") it.copy(storyRecord = recovered.second.copy(state = "dismissed")) else it
        }), "rev", emptyList(), 0))
    }

    @Test fun relationshipLabelIsOpenVocabularyAndDoesNotTreatConditionalAsAgreement() {
        val q = "你愿意跟我成为图书馆值班搭档吗？"
        val answer = "我答应了。明天我带钥匙。"
        assertEquals("图书馆值班搭档", groundedPersonalRelationship(q, answer, "role", "", emptyList())?.relation?.label)
        assertEquals("创作合伙人", groundedPersonalRelationship("我们做创作合伙人吧。", "当然愿意。", "role", "", emptyList())?.relation?.label)
        for (no in listOf("我不愿意。", "好呀，但我还没想好。", "如果你先答应，我才会愿意。", "我只是在开玩笑。")) {
            assertNull(groundedPersonalRelationship(q, no, "role", "", emptyList()))
        }
        assertNull(groundedPersonalRelationship("你愿意和我做饭吗？", "好啊。", "role", "", emptyList()))
        assertNull(groundedPersonalRelationship(q, answer, "role", "",
            listOf(RoleRelationship("role", RELATIONSHIP_USER, "图书馆值班搭档"))))
    }

    @Test fun latestNotificationPerCharacterKeepsTieOrderAndIgnoresOlderBubbles() {
        fun p(id: String, owner: String, sender: String, body: String, time: Long, order: Int = 0) =
            MessageNotificationPreview(id, owner, "dialogue", sender, sender, body, time, order, id)
        val a = p("a", "group", "优香", "旧一句", 5)
        val b = p("b", "group", "爱丽丝", "第二个人", 6)
        val c = p("c", "group", "优香", "第一个人的前一句", 7)
        val d = p("d", "group", "优香", "很长的消息".repeat(30), 7, 1)
        val e = p("e", "another", "诺亚", "第三个人", 4)
        val rows = mergeNotificationPreviews(listOf(a, b, c, e), listOf(c, d))
        assertEquals(listOf("d", "c", "b", "a", "e"), rows.map { it.id })
        val cards = latestNotificationPerSender(rows)
        assertEquals(listOf(d, b, e), cards.values.toList())
        val previews = retainNotificationPreviews(rows)
        assertEquals(listOf(d, b, e), previews)
        assertEquals(previews, readNotificationPreviews(encodeNotificationPreviews(previews)))
        assertEquals("😀…", notificationEllipsis("😀😀😀", 2))
    }

    @Test fun relationshipChipPrioritizesTheCurrentModesPendingChangeAndDismissesViewedUpdates() {
        val edge = RoleRelationship("role", RELATIONSHIP_USER, "搭档")
        val pending = StoryRecord("proposed", "", "", relation = edge)
        val confirmed = pending.copy(state = "confirmed")
        val role = Conversation(id = "role", name = "角色", persona = "", mode = "dialogue", messages = listOf(
            ChatMessage(id = "newer-story", text = "剧情", mine = false, mode = "story", storyRecord = pending),
            ChatMessage(id = "older-proposal", text = "旧建议", mine = false, mode = "dialogue",
                storyRecord = pending.copy(state = "dismissed")),
            ChatMessage(id = "new-proposal", text = "新建议", mine = false, mode = "dialogue", storyRecord = pending),
            ChatMessage(id = "updated", text = "已更新", mine = false, mode = "dialogue", storyRecord = confirmed)))
        assertEquals("new-proposal", selectRelationshipChatNotice(role, { null }, null)?.first)
        assertEquals("newer-story", selectRelationshipChatNotice(role.copy(mode = "story"), { null }, null)?.first)
        val resolved = role.copy(messages = role.messages.filter { it.id != "new-proposal" })
        assertEquals("updated", selectRelationshipChatNotice(resolved, { null }, null)?.first)
        assertNull(selectRelationshipChatNotice(resolved, { null }, "updated"))
    }

    @Test fun relationshipReconfirmationRecognizesTheScreenshotAndOtherLabelsWithoutGuessing() {
        val question = "我们现在是情侣了吧"
        val answer = "呼姆，如果您说的在一起，是我能光明正大牵您的手、给您发早安和晚安，那我们现在就是情侣了。"
        val proposed = groundedRelationshipReconfirmation(question, answer, "role", "", emptyList())
        assertEquals("情侣", proposed?.relation?.label)
        assertEquals("proposed", proposed?.state)
        assertEquals("摄影搭档", groundedRelationshipReconfirmation("我们已经是摄影搭档了吗？",
            "是呀，那我们现在就是摄影搭档了。", "role", "", emptyList())?.relation?.label)
        assertNull(groundedRelationshipReconfirmation(question, "如果你答应以后搬来住，那我们现在就是情侣了。",
            "role", "", emptyList()))
        assertNull(groundedRelationshipReconfirmation(question, "我们现在是朋友。", "role", "", emptyList()))
        val role = Conversation(id = "role", name = "角色", persona = "", messages = listOf(
            ChatMessage(id = "u", text = question, mine = true, mode = "dialogue", time = 10),
            ChatMessage(id = "r", text = answer, mine = false, mode = "dialogue", time = 20, replyToId = "u")))
        assertEquals("r", latestPersonalRelationshipEvidence(role, "", emptyList(), 0L)?.first)
    }

    @Test fun aModeSuggestionRequiresEvidenceAndExpiresWhenTheUserMovesOn() {
        val text = "我们明早在车站见。"
        val data = org.json.JSONObject().put("modeSuggestion", org.json.JSONObject()
            .put("target", "story").put("reason", "见面可以在剧情里接上").put("evidence", "明早在车站见"))
        val valid = modeTransitionProposal(data, "dialogue", text)
        assertNotNull(valid)
        assertNull(modeTransitionProposal(data, "story", text))
        assertNull(modeTransitionProposal(data, "dialogue", "今年还有多少天？"))
        val role = Conversation(id = "role", name = "角色", persona = "", mode = "dialogue", messages = listOf(
            ChatMessage(id = "a", text = text, mine = false, mode = "dialogue", modeSuggestion = valid),
            ChatMessage(id = "a-part-1", text = "我会提早到。", mine = false, mode = "dialogue")))
        assertEquals("a", recentModeTransition(role)?.id)
        assertEquals(role, conversationsFromJson(conversationsToJson(listOf(role))).single())
        assertNull(recentModeTransition(role.copy(messages = role.messages + ChatMessage(
            id = "new", text = "再说吧。", mine = true, mode = "dialogue"))))
    }

    @Test fun imminentMeetingAndPartingCanRecoverACardFromPlainMessages() {
        assertEquals("story", localModeTransition("dialogue", "看到你了", "嗯，我也看到您了。")?.target)
        assertEquals("story", localModeTransition("dialogue", "对，我在门口，来接一下我吧", "我这就来。")?.target)
        assertNull(localModeTransition("dialogue", "改天见。", "马上来。"))
        assertEquals("dialogue", localModeTransition("story", "", "她挥了挥手，说到家再给我发消息。")?.target)
    }

    @Test fun notificationLinkSeparatesConversationModeAndOptionalMessage() {
        val link = "kivotoschat://chat/role-1/dialogue/message-2"
        assertEquals("role-1", conversationFromLink(link))
        assertEquals("dialogue", modeFromLink(link))
        assertEquals("message-2", messageIdFromLink(link))
        assertEquals("story", modeFromLink("kivotoschat://chat/role-1/story"))
        assertNull(messageIdFromLink("kivotoschat://chat/role-1/story"))
        assertNull(conversationFromLink("$link/extra"))
    }
}
