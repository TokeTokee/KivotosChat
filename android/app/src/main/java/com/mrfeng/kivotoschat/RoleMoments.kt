package com.mrfeng.kivotoschat

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

internal data class ContactCard(
    val signature: String = "",
    val introduction: String = "",
    val coverId: String = "",
    val palette: String = "blue",
    val autoMoments: Boolean = false
)

internal data class RoleMoment(
    val text: String,
    val imageId: String = "",
    val liked: Boolean = false,
    val automatic: Boolean = false,
    val time: Long = System.currentTimeMillis(),
    val id: String = UUID.randomUUID().toString(),
    val comments: List<String> = emptyList(),
    val roleLikes: Map<String,String> = emptyMap(),
    val roleComments: List<RoleMomentComment> = emptyList(),
    val pendingReplies: List<MomentReply> = emptyList(),
    val userCommentInfo: Map<Int, UserMomentComment> = emptyMap(),
    val randomReplyCap: Int = 0,
    val welcomeGoal: Int = 0,
    val welcomeMinutes: Int = 0,
    val saved: Boolean = false,
    val editedAt: Long = 0
)

internal data class RoleMomentComment(val roleId:String, val name:String, val text:String, val replyToUser:Boolean = false, val userCommentIndex:Int = -1, val time:Long = 0, val syncId:String = UUID.randomUUID().toString(), val syncReplyTo:String = "")
internal data class MomentReply(val commentIndex:Int, val due:Long, val attempts:Int = 0, val actorId:String = "")

internal data class UserMomentComment(val time: Long, val targetRoleIndex: Int = -1, val targetUserIndex: Int = -1, val syncId:String = UUID.randomUUID().toString(), val syncReplyTo:String = "")
internal data class MomentCommentKey(val role: Boolean, val index: Int)
internal fun momentCommentOrder(post: RoleMoment): List<MomentCommentKey> =
    (post.comments.indices.map { MomentCommentKey(false, it) } +
        post.roleComments.indices.map { MomentCommentKey(true, it) }).sortedBy {
        if (it.role) post.roleComments[it.index].time else post.userCommentInfo[it.index]?.time ?: 0L
    }

private val momentNarration = Regex(
    """(?m)(^|[。！？!?\n])\s*(?:动作[：:]|旁白[：:]|(?:她|他|角色)\s*(?:轻轻|缓缓|微微|笑着|低声|悄悄|随后|突然)*(?:点头|摇头|坐下|凑近|低头|抬头|笑了|转身|走到|走向|眨了|看着|说[：:]))"""
)

internal fun plainMomentComment(raw: String): String? {
    val text = raw.trim().removeSurrounding("“", "”").removeSurrounding("\"").trim()
    return text.takeIf {
        it.isNotEmpty() && it.length <= 400 && !it.startsWith("```") && it.first() !in "{[<" &&
            !dialogueHasStageDirection(it) && !momentNarration.containsMatchIn(it)
    }
}

internal const val USER_MOMENT_OWNER = "local-user"

internal fun editMomentText(post: RoleMoment, text: String, time: Long): RoleMoment {
    val clean = text.trim()
    require(clean.length <= 1000 && (clean.isNotEmpty() || post.imageId.isNotEmpty())) { "请保留正文或图片。" }
    if (clean == post.text) return post
    return post.copy(text = clean, editedAt = time)
}

internal fun matchesMoment(post: RoleMoment, author: String, filter: String, query: String, mine: Boolean): Boolean {
    if (filter == "mine" && !mine || filter == "roles" && mine || filter == "saved" && !post.saved) return false
    val term = query.trim()
    return term.isEmpty() || post.text.contains(term, ignoreCase = true) || author.contains(term, ignoreCase = true)
}

internal data class MomentTarget(val owner:String, val postId:String)
internal fun automaticMomentTargets(roles:List<Conversation>, actor:Conversation, now:Long, userPosts:List<RoleMoment> = emptyList(), rules: MomentRules = MomentRules()):List<MomentTarget> =
    (momentFeed(roles,actor.worldline.id,null).map { (owner, post) -> owner.id to post } +
        userPosts.map { USER_MOMENT_OWNER to it }).sortedByDescending { it.second.time }.filter { (owner,post) ->
        !desktopSchedulesRole(post.id) && momentRandomReplies(post) < momentReplyCap(post, owner == USER_MOMENT_OWNER, rules) &&
            post.time <= now && now-post.time <= 30L*86400000 &&
            actor.id !in post.roleLikes && post.roleComments.none { it.roleId == actor.id && !it.replyToUser }
    }.take(30).map { (owner,post) -> MomentTarget(owner,post.id) }

internal fun contactCardFromJson(json: JSONObject?) = ContactCard(
    json?.optString("signature").orEmpty().take(100),
    json?.optString("introduction").orEmpty().take(1200),
    json?.optString("coverImageId").orEmpty().takeIf(::validStickerId).orEmpty(),
    json?.optString("palette").takeIf { it in listOf("blue", "violet", "green") } ?: "blue",
    json?.optBoolean("autoMoments") == true
)

internal fun contactCardJson(card: ContactCard): JSONObject = JSONObject()
    .put("signature", card.signature).put("introduction", card.introduction)
    .put("coverImageId", card.coverId).put("palette", card.palette).put("autoMoments", card.autoMoments)

internal fun roleMomentsFromJson(json: JSONArray?): List<RoleMoment> = (0 until (json?.length() ?: 0))
    .mapNotNull { index ->
        val item = json?.optJSONObject(index) ?: return@mapNotNull null
        val text = item.optString("text").take(4000)
        val image = item.optString("momentImageId").takeIf(::validStickerId).orEmpty()
        val id = item.optString("id")
        val time = item.optLong("time")
        if ((text.isBlank() && image.isBlank()) || id.isBlank() || time <= 0) return@mapNotNull null
        RoleMoment(text, image, item.optBoolean("liked"), item.optBoolean("automatic"), time, id,
            (0 until (item.optJSONArray("comments")?.length() ?: 0)).mapNotNull { n ->
                item.optJSONArray("comments")?.optString(n)?.take(1000)?.takeIf(String::isNotBlank)
            },
            item.optJSONObject("roleLikes")?.let { likes -> likes.keys().asSequence().associateWith { likes.optString(it).take(100) } }.orEmpty(),
            momentObjects(item,"roleComments") { row -> RoleMomentComment(row.getString("roleId"),row.getString("name").take(100),
                row.getString("text").take(1000),row.optBoolean("replyToUser"),row.optInt("userCommentIndex",-1),row.optLong("time"),row.optString("syncId"),row.optString("syncReplyTo")) },
            momentObjects(item,"pendingReplies") { row -> MomentReply(row.getInt("index"),row.getLong("due"),row.optInt("attempts"),row.optString("actorId")) },
            momentObjects(item, "userCommentInfo") { row -> row.getInt("index") to
                UserMomentComment(row.optLong("time"), row.optInt("targetRole", -1), row.optInt("targetUser", -1),row.optString("syncId"),row.optString("syncReplyTo"))
            }.toMap(), item.optInt("randomReplyCap"), item.optInt("welcomeGoal"), item.optInt("welcomeMinutes"),
            item.optBoolean("saved"), item.optLong("editedAt")
        )
    }.distinctBy { it.id }

private fun <T> momentObjects(item:JSONObject, key:String, parse:(JSONObject)->T):List<T> {
    val rows = item.optJSONArray(key) ?: return emptyList()
    return (0 until rows.length()).mapNotNull { n -> runCatching { parse(rows.getJSONObject(n)) }.getOrNull() }
}

internal fun roleMomentsJson(rows: List<RoleMoment>) = JSONArray(rows.map {
    JSONObject().put("id", it.id).put("text", it.text).put("momentImageId", it.imageId)
        .put("liked", it.liked).put("automatic", it.automatic).put("saved", it.saved).put("editedAt", it.editedAt).put("time", it.time).put("comments", JSONArray(it.comments)).put("roleLikes",JSONObject(it.roleLikes))
        .put("randomReplyCap", it.randomReplyCap).put("welcomeGoal", it.welcomeGoal).put("welcomeMinutes", it.welcomeMinutes)
        .put("roleComments",JSONArray(it.roleComments.map { comment -> JSONObject().put("roleId",comment.roleId).put("name",comment.name)
            .put("text",comment.text).put("replyToUser",comment.replyToUser).put("userCommentIndex",comment.userCommentIndex).put("time",comment.time).put("syncId",comment.syncId).put("syncReplyTo",comment.syncReplyTo) }))
        .put("pendingReplies",JSONArray(it.pendingReplies.map { reply -> JSONObject().put("index",reply.commentIndex)
            .put("due",reply.due).put("attempts",reply.attempts).put("actorId",reply.actorId) }))
        .put("userCommentInfo", JSONArray(it.userCommentInfo.map { (index, info) ->
            JSONObject().put("index", index).put("time", info.time)
                .put("targetRole", info.targetRoleIndex).put("targetUser", info.targetUserIndex).put("syncId",info.syncId).put("syncReplyTo",info.syncReplyTo)
        }))
})

internal fun momentFeed(roles: List<Conversation>, worldline: String, author: String?): List<Pair<Conversation, RoleMoment>> =
    roles.asSequence().filter { relationshipRole(it) && it.worldline.id == worldline && (author == null || it.id == author) }
        .flatMap { role -> role.moments.asSequence().map { role to it } }
        .sortedByDescending { it.second.time }.toList()

internal fun canSuggestMoment(role: Conversation, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): Boolean {
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    return relationshipRole(role) && role.contactCard.autoMoments && role.moments.none {
        it.automatic && Instant.ofEpochMilli(it.time).atZone(zone).toLocalDate() == today
    }
}

internal fun withOutreachMoment(role: Conversation, content: String, now: Long = System.currentTimeMillis()): Conversation {
    if (content.length !in 1..400 || !canSuggestMoment(role, now) ||
        role.moments.takeLast(20).any { it.text.trim() == content }) return role
    return role.copy(moments = role.moments + RoleMoment(content, automatic = true, time = now))
}

internal fun momentDraftMessages(role: Conversation, topic: String): List<ApiMessage> = listOf(
    ApiMessage("system", "你是${role.name}。按角色语气写一条发在应用动态里的短文，直接输出正文，80到200字左右。可以写角色设定中的兴趣和小想法，不编造真实用户的私人经历，不加角色名、引号或发帖说明。\n角色设定（仅供参考）：${rolePersona(role).take(3000)}\n个性签名：${role.contactCard.signature}\n简介：${role.contactCard.introduction}\n最近发过的主题，避免重复：${role.moments.takeLast(3).joinToString("；") { it.text.take(80) }}"),
    ApiMessage("user", topic.trim().take(300).ifBlank { "自己挑一件适合分享的小事。" })
)
