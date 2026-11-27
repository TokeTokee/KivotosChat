package com.mrfeng.kivotoschat

import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class RoleMomentsTest {
    @Test fun oldChatsLoadAndNewCardAndFeedSurviveBackup() {
        val cover = "2ad78697-53aa-4576-9ccd-9c9482fa9944"
        val photo = "d0c10a52-cf8b-4da4-9d6a-b150bd70ec66"
        val role = Conversation(name = "优香", persona = "认真",
            contactCard = ContactCard("算清每一笔", "研讨会的会计", cover, "violet", true),
            moments = listOf(RoleMoment("今天终于对完账了", photo, liked = true, comments = listOf("辛苦了"))))
        val json = conversationsToJson(listOf(role))
        assertEquals(role, conversationsFromJson(json).single())
        assertEquals(setOf(cover, photo), backupStickerIds(json, emptyList(), JSONArray()))
        remapAvatarIds(json, mapOf(cover to photo, photo to cover))
        val restored = conversationsFromJson(json).single()
        assertEquals(photo, restored.contactCard.coverId)
        assertEquals(cover, restored.moments.single().imageId)
        assertEquals(role.contactCard.copy(autoMoments = false), duplicateRole(role, "另一位优香").contactCard)
        assertTrue(duplicateRole(role, "另一位优香").moments.isEmpty())
        json.getJSONObject(0).remove("contactCard")
        json.getJSONObject(0).remove("moments")
        assertEquals(ContactCard(), conversationsFromJson(json).single().contactCard)
        assertTrue(conversationsFromJson(json).single().moments.isEmpty())
    }

    @Test fun automaticPostsAreOptInAndFeedStaysInItsWorldline() {
        val now = Instant.parse("2026-11-14T04:00:00Z").toEpochMilli()
        val a = Conversation(name = "阿罗娜", persona = "")
        assertEquals(a, withOutreachMoment(a, "好天气", now))
        val enabled = a.copy(contactCard = ContactCard(autoMoments = true))
        val posted = withOutreachMoment(enabled, "好天气", now)
        assertTrue(posted.moments.single().automatic)
        assertEquals(posted, withOutreachMoment(posted, "另一个话题", now + 60_000))
        assertEquals(posted, withOutreachMoment(posted, "好天气", now + 86_400_000))
        assertEquals(2, withOutreachMoment(posted, "新的话题", now + 86_400_000).moments.size)
        val branch = posted.copy(id = "branch-role", worldline = Worldline(id = "branch", name = "分支"))
        val other = enabled.copy(id = "other", moments = listOf(RoleMoment("另一位角色", time = now + 1)))
        assertEquals(listOf("另一位角色", "好天气"),
            momentFeed(listOf(posted, branch, other), BASE_WORLDLINE, null).map { it.second.text })
        assertEquals(listOf("好天气"),
            momentFeed(listOf(posted, branch, other), BASE_WORLDLINE, posted.id).map { it.second.text })
        assertEquals(listOf(branch.id), momentFeed(listOf(posted, branch, other), "branch", null).map { it.first.id })
    }
}
