package com.mrfeng.kivotoschat

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class GlobalActivityTest {
    @Test fun completedRepliesAndMomentActionsAreRecordedOnce() {
        val previous = ChatMessage(text = "你好", mine = false, status = "streaming")
        val post = RoleMoment("今天的动态", comments = listOf("晚上好"))
        val before = Conversation(name = "小蓝", persona = "", messages = listOf(previous), moments = listOf(post))
        val after = before.copy(messages = listOf(previous.copy(status = "complete")), moments = listOf(post.copy(
            liked = true, roleLikes = mapOf("other" to "小红"),
            roleComments = listOf(RoleMomentComment(before.id, before.name, "晚安", true, 0))
        )))
        assertTrue(conversationActivity(listOf(before), listOf(before.copy(messages =
            listOf(previous.copy(text = "你好呀")))), "Sensei").isEmpty())
        val rows = conversationActivity(listOf(before), listOf(after), "Sensei")
        assertEquals(listOf("收到回复", "点赞动态", "角色点赞", "角色回复评论"), rows.map { it.action })
        assertTrue(conversationActivity(listOf(after), listOf(after), "Sensei").isEmpty())
    }

    @Test fun historyPersistsInOrderAcrossWrapAndClear() {
        val context = RuntimeEnvironment.getApplication()
        val log = GlobalActivityLog(context)
        log.clear()
        val limit = GlobalActivityLog.LIMIT
        log.append((1..limit).map { ActivityEntry(ActivityGroup.Chat, "回复 $it") })
        log.record(ActivityGroup.Moments, "发布动态")
        val reopened = GlobalActivityLog(context)
        assertEquals(limit, reopened.entries.size)
        assertEquals("回复 2", reopened.entries.first().action)
        assertEquals("发布动态", reopened.entries.last().action)
        reopened.clear()
        assertTrue(GlobalActivityLog(context).entries.isEmpty())
    }

    @Test fun existingProfileIsInvisibleAndNewIdentityIsDisplayOnly() {
        val old = profileFromJson(JSONObject().put("name", "老师"))
        assertEquals("我", old.visibleId)
        assertFalse(old.hasChatIdentity)
        val profile = old.copy(displayId = "Sensei", avatarId = "local-image")
        assertTrue(profile.hasChatIdentity)
        assertEquals(profile, profileFromJson(profile.json()))
        assertFalse(userProfileReference(profile).contains("local-image"))
        assertFalse(userProfileReference(profile).contains("Sensei"))
        assertTrue(UserProfile(avatarId = "local-image").hasChatIdentity)
    }

    @Test fun momentRepliesFollowCommentTimeAndKeepTheirTargetAfterReload() {
        val post = RoleMoment(text = "新动态", comments = listOf("第一条", "回复角色", "最后一条"),
            roleComments = listOf(RoleMomentComment("role", "小蓝", "你说得对", true, 0, 20)),
            userCommentInfo = mapOf(0 to UserMomentComment(10), 1 to UserMomentComment(30, targetRoleIndex = 0),
                2 to UserMomentComment(40)),
            pendingReplies = listOf(MomentReply(1, 50, actorId = "role")))
        val loaded = roleMomentsFromJson(roleMomentsJson(listOf(post))).single()
        assertEquals(post, loaded)
        assertEquals(listOf(MomentCommentKey(false, 0), MomentCommentKey(true, 0),
            MomentCommentKey(false, 1), MomentCommentKey(false, 2)), momentCommentOrder(loaded))
    }

    @Test fun userPostCanBeAnOutreachTargetOnlyUntilActorHasReacted() {
        val actor = Conversation(id = "role", name = "小蓝", persona = "")
        val post = RoleMoment(id = "post", text = "我的动态", time = 100)
        assertEquals(listOf(MomentTarget(USER_MOMENT_OWNER, "post")),
            automaticMomentTargets(listOf(actor), actor, 200, listOf(post)))
        assertTrue(automaticMomentTargets(listOf(actor), actor, 200,
            listOf(post.copy(roleLikes = mapOf(actor.id to actor.name)))).isEmpty())
    }

    @Test fun welcomeGoalFitsHiddenCapAndStopsAtExpiry() {
        val rules = MomentRules()
        val now = 10_000_000L
        val random = kotlin.random.Random(1)
        repeat(100) {
            val post = newMomentRules(RoleMoment("我的动态", time = now), true, rules, random)
            assertTrue(post.welcomeGoal in 6..10)
            assertTrue(post.randomReplyCap in post.welcomeGoal..12)
            assertEquals(post, roleMomentsFromJson(roleMomentsJson(listOf(post))).single())
            assertFalse(welcomeMomentDue(post, now, rules))
            assertTrue(welcomeMomentDue(post, now + 5 * 60_000, rules))
            assertFalse(welcomeMomentDue(post, now + 30 * 60_000, rules))
            val reached = post.copy(roleComments = List(post.welcomeGoal) { n -> RoleMomentComment("role$n", "角色", "好") })
            assertFalse(welcomeMomentDue(reached, now + 29 * 60_000, rules))
        }
        assertEquals(rules, momentRulesFromJson(rules.json().toString()))
        val first = Conversation(id = "first", name = "甲", persona = "")
        val second = Conversation(id = "second", name = "乙", persona = "")
        val post = RoleMoment("动态", roleComments = listOf(RoleMomentComment(first.id, first.name, "评论")))
        assertEquals(listOf(second), welcomeMomentActors(listOf(first, second), post))
        assertEquals(listOf(first), welcomeMomentActors(listOf(first), post))
    }

    @Test fun randomCommentsStopAtCapButDirectReplyDoesNotConsumeIt() {
        val actor = Conversation(id = "actor", name = "角色", persona = "")
        val post = RoleMoment("动态", time = 10, randomReplyCap = 1,
            roleComments = listOf(RoleMomentComment("owner", "发布者", "答复", replyToUser = true)))
        val owner = Conversation(id = "owner", name = "发布者", persona = "", moments = listOf(post))
        assertEquals(listOf(MomentTarget(owner.id, post.id)), automaticMomentTargets(listOf(owner, actor), actor, 20))
        val capped = post.copy(roleComments = post.roleComments + RoleMomentComment("other", "路过角色", "评论"))
        assertTrue(automaticMomentTargets(listOf(owner.copy(moments = listOf(capped)), actor), actor, 20).isEmpty())
    }

    @Test fun momentRepliesAcceptSocialTextAndRejectRoleplayNarration() {
        assertEquals("今天我也去喝了草莓牛奶（少糖）🍓", plainMomentComment("今天我也去喝了草莓牛奶（少糖）🍓"))
        assertEquals("这个搭配看起来好棒！", plainMomentComment("“这个搭配看起来好棒！”"))
        assertNull(plainMomentComment("（轻轻点头）这张好看"))
        assertNull(plainMomentComment("*挥手* 下次一起去吧！"))
        assertNull(plainMomentComment("也太可爱了！她低头看了看照片。"))
        assertNull(plainMomentComment("旁白：这句话没有发出去。"))
    }

    @Test fun socialBackupCarriesImagesAndMergesWithoutReplayingComments() {
        val avatar = java.util.UUID.randomUUID().toString()
        val image = java.util.UUID.randomUUID().toString()
        val original = Conversation("old", "小蓝", "")
        val post = RoleMoment("备份动态", image, roleLikes = mapOf(original.id to original.name),
            roleComments = listOf(RoleMomentComment(original.id, original.name, "评论")),
            comments = listOf("你好"), pendingReplies = listOf(MomentReply(0, 100)),
            welcomeGoal = 6, welcomeMinutes = 30)
        val data = SocialBackup(UserProfile(displayId = "Sensei", avatarId = avatar), MomentRules(),
            mapOf(BASE_WORLDLINE to listOf(post)))
        val output = java.io.ByteArrayOutputStream()
        writeChatBackup(output, conversationsToJson(listOf(original)), emptyList(), org.json.JSONArray(), JSONObject(), social = data) {
            byteArrayOf(1, 2, 3).inputStream()
        }
        val archive = readChatBackup(output.toByteArray().inputStream())
        assertEquals(data, archive.social)
        assertEquals(setOf(avatar, image), archive.images.keys)
        val restored = original.copy(id = "new")
        val result = restoreUserMoments(data.posts, listOf(original), listOf(restored), mapOf(image to "new-image")) { emptyList() }
        val imported = result.getValue(BASE_WORLDLINE).single()
        assertEquals("new-image", imported.imageId)
        assertEquals(setOf(restored.id), imported.roleLikes.keys)
        assertEquals(restored.id, imported.roleComments.single().roleId)
        assertTrue(imported.pendingReplies.isEmpty())
        assertEquals(0, imported.welcomeGoal)
        assertTrue(restoreUserMoments(data.posts, listOf(original), listOf(restored), emptyMap()) { listOf(imported) }.isEmpty())
    }

    @Test fun editingMomentPreservesThreadAndSavedFilterSurvivesReload() {
        val post = RoleMoment("原文", saved = true, roleLikes = mapOf("blue" to "小蓝"), comments = listOf("评论"))
        val edited = editMomentText(post, "  新正文  ", 120)
        assertEquals(post.copy(text = "新正文", editedAt = 120), edited)
        assertEquals(edited, roleMomentsFromJson(roleMomentsJson(listOf(edited))).single())
        assertTrue(matchesMoment(edited, "Sensei", "saved", "senseI", true))
        assertTrue(matchesMoment(edited, "Sensei", "mine", "正文", true))
        assertFalse(matchesMoment(edited, "Sensei", "roles", "正文", true))
        assertFalse(matchesMoment(edited.copy(saved = false), "Sensei", "saved", "", true))
    }
}
