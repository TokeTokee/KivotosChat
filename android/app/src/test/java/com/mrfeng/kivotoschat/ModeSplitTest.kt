package com.mrfeng.kivotoschat
import org.junit.Assert.*
import org.junit.Test
import java.time.ZonedDateTime

class ModeSplitTest {
    private val now = ZonedDateTime.parse("2026-10-13T12:00:00+08:00[Asia/Shanghai]")
    @Test fun confirmingEitherProposalKeepsTheOtherAndBothOrdersAgree() {
        val original = Conversation(name="优香", persona="认真", scene=SceneState(location="校园"))
        val scene = SceneProposal(original.scene, original.scene.copy(location="餐厅"), "已经到达")
        val cast = CastProposal(emptyList(), listOf(GroupMember("noa", "诺亚", "细心")), "在餐厅遇到诺亚")
        val pending = original.copy(sceneProposal=scene, castProposal=cast)
        val castFirst = confirmCastUpdate(pending, cast)
        assertEquals(scene, castFirst.sceneProposal)
        assertNull(castFirst.castProposal)
        val sceneFirst = confirmSceneUpdate(pending, scene)
        assertEquals(cast, sceneFirst.castProposal)
        assertNull(sceneFirst.sceneProposal)
        val a = confirmSceneUpdate(castFirst, scene)
        val b = confirmCastUpdate(sceneFirst, cast)
        assertEquals(a, b)
        assertEquals("餐厅", a.scene.location)
        assertEquals("诺亚", a.sceneCast.single().name)
        assertNull(a.sceneProposal)
        assertNull(a.castProposal)
        assertEquals(listOf(original.scene), a.sceneHistory)
        assertEquals(castFirst, conversationsFromJson(conversationsToJson(listOf(castFirst))).single())
    }
    @Test fun proposalConfirmationRejectsStaleBase() {
        val c = Conversation(name="优香", persona="")
        val scene = SceneProposal(c.scene, SceneState(location="餐厅"), "到达")
        val cast = CastProposal(emptyList(), listOf(GroupMember("n", "诺亚", "")), "偶遇")
        try { confirmSceneUpdate(c.copy(sceneProposal=scene, scene=SceneState(location="教室")), scene); fail() } catch (_: IllegalArgumentException) { }
        try { confirmCastUpdate(c.copy(castProposal=cast, sceneCast=cast.next), cast); fail() } catch (_: IllegalArgumentException) { }
        assertNull(confirmCastUpdate(c.copy(castProposal=cast, sceneProposal=scene, scene=SceneState(location="教室")), cast).sceneProposal)
    }
    @Test fun encounterProposalRequiresKnownRolesAndConfirmation() {
        val a = Conversation(name="优香", persona="认真")
        val b = Conversation(name="诺亚", persona="细心", contextSummary="私聊秘密")
        val data = org.json.JSONObject().put("reason", "散步时可与诺亚相遇").put("add", org.json.JSONArray().put(b.id))
        val p = parseCastProposal(data, a, listOf(b))!!
        assertTrue(a.sceneCast.isEmpty())
        assertEquals("诺亚", p.next.single().name)
        assertFalse(encounterPrompt(a, listOf(b)).contains("私聊秘密"))
        assertEquals(p, castProposalFromJson(castProposalJson(p)))
        val withProposal = a.copy(castProposal=p)
        assertEquals(withProposal, conversationsFromJson(conversationsToJson(listOf(withProposal))).single())
        assertNull(parseCastProposal(data, a, emptyList()))
        assertNull(parseCastProposal(data.put("remove", org.json.JSONArray().put(b.id)), a, listOf(b)))
        val present = withSceneCast(a, setOf(b.id), listOf(b))
        assertNull(parseCastProposal(org.json.JSONObject().put("reason", "重复加入").put("add", org.json.JSONArray().put(b.id)), present, listOf(b)))
        assertTrue(parseCastProposal(org.json.JSONObject().put("reason", "离场").put("remove", org.json.JSONArray().put(b.id)), present, listOf(b))!!.next.isEmpty())
    }
    @Test fun sceneCastIsSeparateFromGroupsAndPrivateHistory() {
        val a = Conversation(name="优香", persona="认真", messages=listOf(ChatMessage(text="散步", mine=true)))
        val b = Conversation(name="诺亚", persona="细心", contextSummary="私密摘要", memories=listOf(MemoryEntry(topic="私密", text="秘密")))
        val scene = withSceneCast(a, setOf(b.id), listOf(a,b))
        assertTrue(scene.members.isEmpty())
        assertEquals(a.messages, scene.messages)
        assertEquals("诺亚", scene.sceneCast.single().name)
        assertFalse(sceneCastReference(scene).contains("私密"))
        assertEquals(scene, conversationsFromJson(conversationsToJson(listOf(scene))).single())
        val left = withSceneCast(scene, emptySet(), listOf(a,b))
        assertTrue(left.sceneCast.isEmpty())
        assertTrue(sceneCastReference(left).contains("空名单表示只有主角色"))
        assertEquals(scene.sceneCast, withSceneCast(scene, setOf(b.id), listOf(a)).sceneCast)
        try { withSceneCast(a, setOf(a.id), listOf(a)); fail() } catch (_: IllegalArgumentException) { }
    }
    @Test fun groupMentionsConstrainSpeakersWithoutPrefixCollisions() {
        val a = GroupMember("a", "优香", "")
        val b = GroupMember("b", "优香同学", "")
        val c = GroupMember("c", "诺亚", "")
        val members = listOf(a,b,c)
        assertEquals(listOf(a), groupReplyCandidates(members, listOf("@优香 晚上好")))
        assertEquals(listOf(b), groupReplyCandidates(members, listOf("@优香同学 你好")))
        assertEquals(listOf(a,c), groupReplyCandidates(members, listOf("@优香", "@诺亚，帮忙看看")))
        assertEquals(members, groupReplyCandidates(members, listOf("大家晚上好")))
        assertEquals(members, groupReplyCandidates(members, listOf("邮箱abc@example.com")))
        try { groupReplyCandidates(members, listOf("@已经退群的人 你好")); fail() } catch (_: IllegalArgumentException) { }
        try { groupReplyCandidates(listOf(a, a.copy(id="d")), listOf("@优香 你好")); fail() } catch (_: IllegalArgumentException) { }
    }
    @Test fun groupManagementPreservesHistoryAndRefreshesOnlyWhenChosen() {
        val a = Conversation(name="优香", persona="旧设定")
        val b = Conversation(name="诺亚", persona="设定")
        val c = Conversation(name="小蓝", persona="新成员", messages=listOf(ChatMessage(text="私聊", mine=true)))
        val group = newGroup("原群", listOf(a,b)).copy(messages=listOf(ChatMessage(text="历史", mine=false, speaker="优香")), contextSummary="群内摘要")
        val changed = a.copy(name="优香新名称", persona="新设定")
        val edited = updateGroup(group, "新群", setOf(a.id,c.id), listOf(changed,b,c), false)
        assertEquals("新群", edited.name)
        assertEquals(listOf(a.id,c.id), edited.members.map { it.id })
        assertEquals("旧设定", edited.members.first().persona)
        assertEquals(group.messages, edited.messages)
        assertEquals(group.contextSummary, edited.contextSummary)
        assertFalse(membersToJson(edited.members).toString().contains("私聊"))
        assertEquals("新设定", updateGroup(edited, edited.name, setOf(a.id,c.id), listOf(changed,c), true).members.first().persona)
        assertEquals("旧设定", updateGroup(edited, edited.name, setOf(a.id,c.id), listOf(c), true).members.first().persona)
        try { updateGroup(group, "群", setOf(a.id), listOf(a), false); fail() } catch (_: IllegalArgumentException) { }
    }
    @Test fun groupSurvivesActualRepositorySerializationWithSpeakerAndSummary() {
        val a = Conversation(name="优香", persona="认真")
        val b = Conversation(name="诺亚", persona="细心")
        val group = newGroup("我们的群聊", listOf(a,b)).copy(messages=listOf(ChatMessage(text="老师好", mine=false, mode="dialogue", speaker="优香")), contextSummary="群内前情")
        val all = listOf(a,b,group)
        val restored = conversationsFromJson(org.json.JSONArray(conversationsToJson(all).toString()))
        assertEquals(all, restored)
        assertEquals(2, restored.last().members.size)
        assertEquals("优香", restored.last().messages.single().speaker)
        assertEquals("dialogue", restored.last().mode)
        assertTrue(conversationsFromJson(conversationsToJson(emptyList())).isEmpty())
    }
    @Test fun groupsCopyOnlyPersonaAndKeepPrivateHistoryOut() {
        val a = Conversation(name="优香", persona="认真", messages=listOf(ChatMessage(text="私聊秘密", mine=true)), contextSummary="私密摘要", memories=listOf(MemoryEntry(topic="秘密", text="私密记忆")))
        val b = Conversation(name="诺亚", persona="细心")
        val group = newGroup("群聊", listOf(a,b))
        assertTrue(group.messages.isEmpty())
        assertTrue(group.memories.isEmpty())
        assertEquals("", group.contextSummary)
        assertFalse(membersToJson(group.members).toString().contains("私密"))
        assertEquals(group.members, membersFromJson(membersToJson(group.members)))
        val reply = parseGroupReply(org.json.JSONObject().put("messages", org.json.JSONArray().put(org.json.JSONObject().put("speakerId", a.id).put("text", "老师，晚上好。"))).toString(), group.members)
        assertEquals("优香", reply.single().speaker)
        assertEquals("dialogue", reply.single().mode)
        try { parseGroupReply("""{"messages":[{"speakerId":"unknown","text":"你好"}]}""", group.members); fail() } catch (_: IllegalStateException) { }
    }
    @Test fun backupRestoreCreatesCopiesWithoutOverwritingIdentity() {
        val source = org.json.JSONArray("""[{"id":"original","name":"角色","persona":"设定","contextSummary":"前情","messages":[{"id":"m","text":"你好","mine":true,"time":123}]}]""")
        val bytes = java.io.ByteArrayOutputStream()
        writeChatBackup(bytes, source, emptyList(), org.json.JSONArray(), org.json.JSONObject()) { null }
        val read = readChatBackup(java.io.ByteArrayInputStream(bytes.toByteArray()))
        val copy = restoreCopies(read.conversations, emptyMap()).single()
        assertNotEquals("original", copy.id)
        assertEquals("角色（恢复副本）", copy.name)
        assertEquals("前情", copy.contextSummary)
        assertEquals("m", copy.messages.single().id)
        assertEquals("original", read.conversations.single().id)
        val stickerCopy = restoreCopies(listOf(copy.copy(messages=listOf(ChatMessage(text="表情", mine=true, stickerId="old")))), mapOf("old" to "new")).single()
        assertEquals("new", stickerCopy.messages.single().stickerId)
    }
    @Test fun backupRejectsTraversalBeforeWritingFiles() {
        val bytes = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(bytes).use { it.putNextEntry(java.util.zip.ZipEntry("../escape")); it.write(byteArrayOf(1)); it.closeEntry() }
        try { readChatBackup(java.io.ByteArrayInputStream(bytes.toByteArray())); fail() } catch (_: IllegalArgumentException) { }
    }
    @Test fun backupContainsHistoryImagesAndReportsMissingWithoutCredentials() {
        val id = "12345678-1234-1234-1234-123456789abc"
        val missing = "22345678-1234-1234-1234-123456789abc"
        val chats = org.json.JSONArray().put(org.json.JSONObject().put("messages", org.json.JSONArray().put(org.json.JSONObject().put("stickerId", id))).put("contextSummary", "重要前情"))
        val output = java.io.ByteArrayOutputStream()
        val count = writeChatBackup(output, chats, listOf(Sticker(missing, "丢失图片")), org.json.JSONArray(), org.json.JSONObject()) { if (it == id) java.io.ByteArrayInputStream(byteArrayOf(1,2,3)) else null }
        assertEquals(1, count)
        val files = mutableMapOf<String, ByteArray>()
        java.util.zip.ZipInputStream(java.io.ByteArrayInputStream(output.toByteArray())).use { zip ->
            while (true) { val entry = zip.nextEntry ?: break; files[entry.name] = zip.readBytes() }
        }
        assertEquals(setOf("conversations.json", "drafts.json", "stickers.json", "pending-messages.json", "cached-events.json", "manifest.json", "stickers/$id.png"), files.keys)
        assertArrayEquals(byteArrayOf(1,2,3), files["stickers/$id.png"])
        assertTrue(files.getValue("conversations.json").toString(Charsets.UTF_8).contains("重要前情"))
        assertEquals(missing, org.json.JSONObject(files.getValue("manifest.json").toString(Charsets.UTF_8)).getJSONArray("missingStickerIds").getString(0))
    }
    @Test fun summarySelectionBoundsBothModesAndOmitsInternalInstructions() {
        val messages = (1..100).map { ChatMessage(id="$it", text="消息", mine=true, mode=if (it % 2 == 0) "story" else "dialogue") }
        val selected = summarySources(messages)
        assertEquals(80, selected.size)
        assertEquals("21", selected.first().id)
        assertEquals("100", selected.last().id)
        assertEquals(setOf("story", "dialogue"), selected.map { it.mode }.toSet())
        assertEquals(2, summarySources(messages, 4).size)
        assertEquals(selected, summarySources(messages + ChatMessage(text="内部指令", mine=true, status="context")))
        assertTrue(summarySources(listOf(ChatMessage(text="过长消息", mine=true)), 1).isEmpty())
    }
    @Test fun summaryParserRejectsEmptyAndOverlongResults() {
        assertEquals("剧情中在餐厅见面", parseContextSummary("""{"summary":"剧情中在餐厅见面"}"""))
        listOf("""{"summary":""}""", """{"summary":123}""", org.json.JSONObject().put("summary", "字".repeat(2001)).toString()).forEach {
            try { parseContextSummary(it); fail() } catch (_: IllegalArgumentException) { }
        }
        assertEquals("", summaryReference(""))
        assertTrue(summaryReference("历史约定").contains("不据此新建定时事件"))
        val c = Conversation(name="测试", persona="", contextSummary="已确认", summaryDraft="未确认")
        assertFalse(summaryReference(c.contextSummary).contains("未确认"))
    }
    @Test fun stickerIdsCannotEscapePrivateImageDirectory() {
        val id = "12345678-1234-1234-1234-123456789abc"
        assertTrue(validStickerId(id))
        listOf("", "../secret", "https://example.com/a.png", "C:/secret", id + ".png").forEach { assertFalse(validStickerId(it)) }
        val old = org.json.JSONObject().put("id", "message").put("text", "你好").put("time", 123L).put("mode", "dialogue")
        assertEquals("", queuedChatMessage(old).stickerId)
        assertEquals(id, queuedChatMessage(old.put("stickerId", id)).stickerId)
    }
    @Test fun omittedOrInvalidStateFieldNeedsRepairButExplicitNullDoesNot() {
        val base = SceneState()
        assertTrue(sceneUpdateNeedsRepair(org.json.JSONObject("""{"story":"到餐厅了"}"""), base))
        assertTrue(sceneUpdateNeedsRepair(org.json.JSONObject("""{"sceneUpdate":"餐厅"}"""), base))
        assertTrue(sceneUpdateNeedsRepair(org.json.JSONObject("""{"sceneUpdate":{"reason":"变化","changes":{"location":123}}}"""), base))
        assertFalse(sceneUpdateNeedsRepair(org.json.JSONObject("""{"sceneUpdate":null}"""), base))
        assertFalse(sceneUpdateNeedsRepair(org.json.JSONObject("""{"sceneUpdate":{"reason":"用户明确到达","changes":{"location":"餐厅"}}}"""), base))
    }
    @Test fun sceneProposalIsPartialValidatedAndRoundTrips() {
        val base = SceneState("教室", "下午", "整理资料", "吃晚饭")
        val data = org.json.JSONObject("""{"reason":"老师明确说已走进餐厅","changes":{"location":"餐厅","event":"等待上菜"}}""")
        val proposal = parseSceneProposal(data, base)!!
        assertEquals("教室", base.location)
        assertEquals("餐厅", proposal.next.location)
        assertEquals(base.time, proposal.next.time)
        assertEquals(base.goals, proposal.next.goals)
        assertEquals(proposal, proposalFromJson(proposalToJson(proposal)))
        assertNull(proposalFromJson(null))
        assertNull(parseSceneProposal(null, base))
        assertNull(parseSceneProposal(org.json.JSONObject("""{"reason":"无变化","changes":{"location":"教室"}}"""), base))
    }
    @Test fun invalidSceneSuggestionsAreIgnored() {
        val base = SceneState()
        listOf(
            """{"reason":"依据","changes":{"location":123}}""",
            """{"reason":"依据","changes":{"location":null}}""",
            """{"reason":"依据","changes":{"unknown":"内容"}}""",
            """{"reason":"","changes":{"location":"餐厅"}}""",
            """{"reason":"依据","changes":{}}"""
        ).forEach { assertNull(parseSceneProposal(org.json.JSONObject(it), base)) }
        val oversized = org.json.JSONObject().put("reason", "依据").put("changes", org.json.JSONObject().put("location", "字".repeat(101)))
        assertNull(parseSceneProposal(oversized, base))
    }
    @Test fun sceneChangesAndRollbackPreserveChatMemoryAndMode() {
        val original = Conversation(name="优香", persona="认真", messages=listOf(ChatMessage(text="你好", mine=true)), memories=listOf(MemoryEntry(topic="称呼", text="老师")), mode="dialogue")
        val next = updateScene(original, SceneState(location="餐厅", time="傍晚", event="等上菜", goals="讨论明天的计划"))
        assertEquals(original.messages, next.messages)
        assertEquals(original.memories, next.memories)
        assertEquals("dialogue", next.mode)
        assertEquals(original, rollbackScene(next))
        assertEquals(next, updateScene(next, next.scene))
        var many = original
        repeat(15) { many = updateScene(many, SceneState(location="地点$it")) }
        assertEquals(10, many.sceneHistory.size)
    }
    @Test fun sceneStorageSupportsOldDataAndBounds() {
        assertEquals(SceneState(), sceneFromJson(null))
        assertTrue(sceneHistoryFromJson(null).isEmpty())
        val scene = SceneState("餐厅", "夜晚", "讨论计划", "尚未出发")
        assertEquals(scene, sceneFromJson(sceneToJson(scene)))
        assertEquals(listOf(scene), sceneHistoryFromJson(org.json.JSONArray().put(sceneToJson(scene))))
        assertTrue(sceneReference(scene).contains("非定时器"))
        assertEquals("", sceneReference(SceneState()))
        try { validateScene(scene.copy(location="字".repeat(101))); fail() } catch (_: IllegalArgumentException) { }
    }
    @Test fun queuedMessagesKeepSeparateIdentityTextAndTime() {
        val time = now.toInstant().toEpochMilli()
        val row = org.json.JSONObject().put("id", "first").put("text", "五分钟后一起吃饭").put("time", time).put("mode", "dialogue")
        val first = queuedChatMessage(row)
        val second = queuedChatMessage(org.json.JSONObject(row.toString()).put("id", "second").put("time", time + 60000).put("text", "十分钟后提醒我喝水"))
        assertEquals("first", first.id)
        assertEquals(time, first.time)
        assertEquals("五分钟后一起吃饭", first.text)
        assertTrue(first.mine)
        assertEquals("dialogue", first.mode)
        val a = messageAppointment(first)!!
        val b = messageAppointment(second)!!
        assertEquals("first", a.id)
        assertEquals("second", b.id)
        assertEquals(time + 300000, a.due)
        assertEquals(time + 660000, b.due)
        assertEquals(a.id, messageAppointment(first)!!.id)
    }
    @Test fun outgoingBatchKeepsOrderAndModeBoundaries() {
        fun row(role: String, mode: String, text: String) = org.json.JSONObject().put("role", role).put("mode", mode).put("text", text)
        val a = row("a", "dialogue", "第一句")
        val b = row("a", "dialogue", "第二句")
        val c = row("a", "story", "剧情")
        assertEquals(listOf(a, b), nextMessageBatch(listOf(a, b, c, a)))
        assertEquals(listOf(a), nextMessageBatch(listOf(a, row("b", "dialogue", "其他角色"))))
        assertTrue(nextMessageBatch(emptyList()).isEmpty())
    }
    @Test fun appointmentsOnlyAcceptExplicitCommitments() {
        assertNotNull(explicitAppointment("今天18:00一起吃饭", "story", now))
        assertNotNull(explicitAppointment("今天晚上六点一起吃饭", "dialogue", now))
        assertNull(explicitAppointment("六点一起吃饭", "story", now))
        assertNull(explicitAppointment("如果今天18:00一起吃饭", "story", now))
        assertNull(explicitAppointment("今天10:00一起吃饭", "story", now))
        assertNull(explicitAppointment("今天18:00一起吃饭吗？", "story", now))
    }
    @Test fun relativeCommitmentUsesMessageTime() {
        val start = now.toInstant().toEpochMilli()
        assertEquals(start + 300000, explicitAppointment("5分钟后一起吃饭", "dialogue", now)!!.due)
        assertEquals(start + 300000, explicitAppointment("五分钟后一起吃饭", "dialogue", now)!!.due)
        assertEquals(start + 1200000, explicitAppointment("二十分钟后提醒我吃饭", "story", now)!!.due)
        assertNull(explicitAppointment("如果5分钟后一起吃饭", "story", now))
        assertNull(explicitAppointment("大概5分钟后一起吃饭", "story", now))
        assertNull(explicitAppointment("0分钟后一起吃饭", "story", now))
        assertNull(explicitAppointment("1.5分钟后一起吃饭", "story", now))
    }
    @Test fun sceneEntryOnlyForDeliveredDueAppointment() {
        val start = now.toInstant().toEpochMilli()
        val event = org.json.JSONObject().put("state", "sent").put("due", (start + 300000) / 1000)
        assertFalse(appointmentReady(event, start))
        assertTrue(appointmentReady(event, start + 300000))
        event.put("state", "pending")
        assertFalse(appointmentReady(event, start + 300000))
        event.put("state", "cancelled")
        assertFalse(appointmentReady(event, start + 300000))
        event.put("state", "sent")
        assertFalse(appointmentReady(event, start + 4000000))
        val prompt = sceneClock(start, listOf(event.put("state", "pending").put("text", "吃饭")))
        assertTrue(prompt.contains("12:05"))
        assertTrue(prompt.contains("切换模式不会推进时间"))
    }
    @Test fun dialogueRejectsNarrationInsteadOfShowingIt() {
        assertEquals("老师，我到了。", parseDialogueReply("{\"message\":\"老师，我到了。\"}"))
        try { parseDialogueReply("{\"message\":\"（微笑）我到了\"}"); fail() } catch (_: IllegalArgumentException) { }
    }
    @Test fun historyCarriesModeAndKeepsBothChannels() {
        val history = sharedContext(listOf(ChatMessage(text="约会", mine=true, mode="dialogue"), ChatMessage(text="走进餐厅", mine=false, mode="story")))
        assertTrue(history[0].content.contains("约会"))
        assertTrue(history[1].content.contains("走进餐厅"))
    }
    @Test fun notificationChoosesDestinationMode() {
        assertEquals("role", conversationFromLink("kivotoschat://chat/role/dialogue"))
        assertEquals("dialogue", modeFromLink("kivotoschat://chat/role/dialogue"))
        assertNull(conversationFromLink("kivotoschat://chat/role/invalid"))
    }
}
