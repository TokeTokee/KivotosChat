package com.mrfeng.kivotoschat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.runBlocking

class RelationshipRingTest {
    private val original = RoleRelationship("a", "b", "同事", "信任", "尊敬", "第一幕")

    @Test
    fun reversingTheCenterKeepsEachCharactersPerspective() {
        val reversed = relationshipRing(listOf(original), "b", setOf("a", "b")).single()
        assertEquals("尊敬", reversed.firstView)
        assertEquals("信任", reversed.secondView)
        val updated = updateRelationships(listOf(original), reversed.copy(firstView = "钦佩"))
        assertEquals(original.copy(secondView = "钦佩"), relationshipRing(updated, "a", setOf("a", "b")).single())
        assertEquals(emptyList<RoleRelationship>(), updateRelationships(updated, original.copy(label = "")))
    }

    @Test
    fun reloadOnlyShowsExistingDirectNeighbors() {
        val personal = RoleRelationship("a", RELATIONSHIP_USER, "搭档")
        val all = listOf(original, personal, RoleRelationship("b", "c", "朋友"), RoleRelationship("a", "deleted", "旧友"))
        val restored = readRelationships(relationshipsJson(all).toString())
        assertEquals(all, restored)
        assertEquals(listOf(original, personal), relationshipRing(restored, "a", setOf("a", "b", "c", RELATIONSHIP_USER)))
    }

    @Test
    fun exportAndImportMatchUniqueNamesAndRequireReviewForUpdates() {
        val exported = exportRelationships(listOf(original.copy(chatEnabled = true)), mapOf("a" to "阿罗娜", "b" to "普拉娜"))
        val target = mapOf("new-a" to "阿罗娜", "new-b" to "普拉娜")
        val existing = RoleRelationship("new-b", "new-a", "朋友", chatEnabled = true)
        val preview = planRelationshipImport(exported, target, listOf(existing))
        assertEquals(existing.oriented("new-a"), preview.changes.single().previous)
        val result = applyRelationshipChanges(listOf(existing), preview.changes, target.keys)
        assertEquals(original.copy(first = "new-a", second = "new-b"), result.single())
        assertTrue(runCatching { applyRelationshipChanges(emptyList(), preview.changes, target.keys) }.isFailure)
        assertEquals(1, planRelationshipImport(exported, target + ("other" to "普拉娜"), emptyList()).skipped)
    }

    @Test
    fun chatOnlyReadsOptedInEdgesAndTheSpeakingCharactersView() {
        val names = mapOf("a" to "阿罗娜", "b" to "普拉娜", "c" to "优香", RELATIONSHIP_USER to "我")
        val active = original.copy(chatEnabled = true)
        val rows = listOf(active, RoleRelationship("a", "c", "未公开"), RoleRelationship("a", RELATIONSHIP_USER, "搭档", chatEnabled = true))
        val a = Conversation(id = "a", name = "阿罗娜", persona = "")
        val referenced = relationshipReference(rows, a, names, "普拉娜和优香")
        assertTrue(referenced.contains("信任") && referenced.contains("搭档"))
        assertFalse(referenced.contains("尊敬") || referenced.contains("未公开") || referenced.contains("第一幕"))
        assertFalse(relationshipReference(rows, a, names, "你好").contains("普拉娜"))
        assertTrue(relationshipReference(rows, a.copy(temporary = true), names, "普拉娜").isEmpty())
    }

    @Test
    fun dutyQuestionRecallsPartnerWithoutTheirName() {
        val alice = Conversation(id = "a", name = "天童爱丽丝", persona = "")
        val names = mapOf("a" to alice.name, "b" to "早濑优香", "c" to "普拉娜", "d" to "阿罗娜", RELATIONSHIP_USER to "我")
        val partner = RoleRelationship("b", "a", "值日搭档", "不应显示的反向视角", "", chatEnabled = true)
        val rows = listOf(partner, RoleRelationship("a", "c", "游戏搭档", chatEnabled = true),
            RoleRelationship("a", "d", "值日搭档"), RoleRelationship("a", RELATIONSHIP_USER, "朋友", chatEnabled = true))
        val recall = recallRelationships(rows, alice, names, "今天你和谁一起值日呀")
        assertEquals(listOf("早濑优香", "我"), recall.map { it.name })
        assertEquals("关系名称与问题相关", recall.first().reason)
        val reference = relationshipReference(recall)
        assertTrue(reference.contains("早濑优香") && reference.contains("值日搭档"))
        assertFalse(reference.contains("反向视角") || reference.contains("普拉娜") || reference.contains("阿罗娜"))
        assertEquals(listOf("我"), recallRelationships(rows, alice, names, "你好，今天怎么样").map { it.name })
        assertEquals("普拉娜", recallRelationships(rows, alice, names, "普拉娜要一起值日吗").first().name)
    }

    @Test
    fun relationshipReviewCorrectsDifferentRelationsBeforePublishing() = runBlocking {
        val alice = Conversation(id = "a", name = "天童爱丽丝", persona = "")
        val names = mapOf("a" to alice.name, "b" to "早濑优香", "c" to "普拉娜", "d" to "阿罗娜", RELATIONSHIP_USER to "我")
        val rows = listOf(RoleRelationship("b", "a", "值日搭档", chatEnabled = true),
            RoleRelationship("a", "c", "借住者", "她临时住在我家", chatEnabled = true),
            RoleRelationship("a", "d", "债权人"))
        for ((question, name, expected) in listOf(
            Triple("今天你和谁一起值日呀", "早濑优香", "爱丽丝的值日搭档是早濑优香。今天的安排还没有定下来哦。"),
            Triple("最近是谁暂时住在你家里？", "普拉娜", "是普拉娜暂时住在爱丽丝这里哦。")
        )) {
            val recall = recallRelationships(rows, alice, names, question)
            val context = relationshipReplyContext(rows, alice, names, question, recall)
            if (name == "普拉娜") assertTrue(recall.isEmpty())
            assertFalse(context.guidance().contains("阿罗娜"))
            var calls = 0
            val shown = mutableListOf<String>()
            val result = generateModeReply(ApiConfig(), listOf(ApiMessage("user", question)), "dialogue", ReplyControl(),
                relationship = context, requester = { _, messages, _, _ ->
                    calls++
                    if (calls == 1) {
                        assertTrue(messages.last().content.contains(name))
                        """{"message":"是老师呀。"}"""
                    } else {
                        val payload = JSONObject(messages.last().content)
                        assertEquals(question, payload.getString("question"))
                        assertEquals("是老师呀。", payload.getString("draft"))
                        val id = context.records.indexOfFirst { it.name == name } + 1
                        JSONObject().put("verdict", "revise").put("message", expected)
                            .put("relationshipIds", JSONArray(listOf(id))).toString()
                    }
                }) { shown += it }
            assertEquals(2, calls)
            assertEquals(expected, result)
            assertEquals(listOf(expected), shown)
        }
    }

    @Test
    fun relationshipReviewKeepsUnrelatedDialogue() = runBlocking {
        val context = RelationshipReplyContext("天童爱丽丝", "早上好", emptyList(),
            listOf(RelationshipRecall(original, "早濑优香", "授权候选")))
        assertEquals("早上好呀！", reviewRelationshipReply(context, "早上好呀！", JSONObject(), ApiConfig(),
            ReplyControl()) { _, _, _, _ -> """{"verdict":"keep"}""" })
    }

    @Test
    fun roomRequiresSeparatePermissionAndPresentRolesAndOnlyReadsLabels() {
        val names = mapOf("a" to "阿罗娜", "b" to "普拉娜", "c" to "优香", RELATIONSHIP_USER to "我")
        val public = original.copy(roomEnabled = true)
        val rows = listOf(public, RoleRelationship("a", "c", "另一段故事", roomEnabled = true),
            RoleRelationship("a", RELATIONSHIP_USER, "私人关系", chatEnabled = true))
        val room = roomRelationshipReference(rows, setOf("a", "b"), names, "普拉娜")
        assertTrue(room.contains("同事"))
        assertFalse(listOf("信任", "尊敬", "第一幕", "另一段故事", "私人关系").any { room.contains(it) })
        assertTrue(roomRelationshipReference(rows, setOf("b"), names, "普拉娜").isEmpty())
    }

    @Test
    fun zipRestoresRelationshipsOnlyBetweenCopiesAndRequiresNewChatPermission() {
        val chats = listOf(Conversation(id = "a", name = "阿罗娜", persona = ""),
            Conversation(id = "b", name = "普拉娜", persona = ""))
        val saved = original.copy(chatEnabled = true, roomEnabled = true)
        val user = RoleRelationship("b", RELATIONSHIP_USER, "朋友")
        val zip = ByteArrayOutputStream()
        writeChatBackup(zip, conversationsToJson(chats), emptyList(), JSONArray(), JSONObject(), relationships = listOf(saved, user)) { null }
        val backup = readChatBackup(zip.toByteArray().inputStream())
        assertEquals(listOf(saved, user), backup.relationships)
        val copies = restoreCopies(backup.conversations, emptyMap())
        val edges = remapBackupRelationships(backup.relationships, backup.conversations, copies)
        assertEquals(saved.copy(first = copies[0].id, second = copies[1].id, chatEnabled = false, roomEnabled = false), edges[0])
        assertEquals(user.copy(first = copies[1].id), edges[1])
        assertTrue(edges.none { it.first in setOf("a", "b") || it.second in setOf("a", "b") })
    }
}
