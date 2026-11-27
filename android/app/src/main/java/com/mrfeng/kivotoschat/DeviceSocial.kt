package com.mrfeng.kivotoschat

import org.json.JSONObject

internal val socialKinds = listOf("chapter", "post", "comment", "like")
private val identifier = Regex("[a-zA-Z0-9_-]{1,80}")
private fun RoleMoment.userKey(i: Int) = userCommentInfo[i]?.syncId?.ifBlank { null } ?: "user-$i"
private fun RoleMoment.roleKey(i: Int) = roleComments[i].syncId.ifBlank { "role-$i" }

private fun postRows(path: String, post: RoleMoment): List<SyncRow> = buildList {
    add(SyncRow("post/$path", JSONObject().put("id",post.id).put("text",post.text.ifEmpty { "[图片动态]" })
        .put("saved",post.saved).put("time",post.time).put("randomLimit",post.randomReplyCap).put("welcomeTarget",post.welcomeGoal).put("welcomeMinutes",post.welcomeMinutes)))
    val likes = if (post.liked) post.roleLikes + (USER_MOMENT_OWNER to "") else post.roleLikes
    for ((actor,name) in likes) add(SyncRow("like/$path/$actor",JSONObject().put("id",actor).put("name",name)))
    fun comment(id:String, author:String, name:String, text:String, at:Long, reply:String, direct:Boolean, pending:MomentReply? = null) {
        add(SyncRow("comment/$path/$id",JSONObject().put("id",id).put("author",author).put("name",name)
            .put("text",text).put("time",at).put("replyTo",reply).put("direct",direct)
            .put("replyActor",pending?.actorId ?: "").put("replyAt",pending?.due ?: 0L)))
    }
    post.comments.forEachIndexed { i,text ->
        val info = post.userCommentInfo[i]
        val target = info?.syncReplyTo.orEmpty().ifBlank {
            when {
                info == null -> ""
                info.targetRoleIndex in post.roleComments.indices -> post.roleKey(info.targetRoleIndex)
                info.targetUserIndex in post.comments.indices -> post.userKey(info.targetUserIndex)
                else -> ""
            }
        }
        comment(post.userKey(i), USER_MOMENT_OWNER, "我", text, info?.time ?: post.time, target,false,post.pendingReplies.find { it.commentIndex == i })
    }
    post.roleComments.forEachIndexed { i,c ->
        comment(post.roleKey(i), c.roleId, c.name,c.text,c.time,c.syncReplyTo.ifBlank {
            if (c.userCommentIndex in post.comments.indices) post.userKey(c.userCommentIndex) else ""
        },c.replyToUser)
    }
}

internal fun socialRows(state: DeviceRows): List<SyncRow> = buildList {
    val rooms = state.room
    val worlds = worldlines(rooms).mapTo(hashSetOf()) { it.id }
    for ((path,raw) in state.chapters) if (path.substringBefore('/') in worlds)
        add(SyncRow("chapter/$path",JSONObject(raw).put("id",path.substringAfter('/'))))
    for (room in rooms) for (post in room.moments) addAll(postRows("${room.worldline.id}/${room.id}/${post.id}",post))
    for ((world,posts) in state.userPosts) if (world in worlds) for (post in posts)
        addAll(postRows("$world/$USER_MOMENT_OWNER/${post.id}",post))
}

internal fun mergeSocial(state:DeviceRows, events:List<SyncEvent>, worlds:Set<String>, deletedPosts:Set<String> = emptySet()):DeviceRows {
    if (events.isEmpty()) return state
    val chapters = state.chapters.toMutableMap()
    for (e in events.filter { it.key.startsWith("chapter/") }) {
        val path = e.key.removePrefix("chapter/")
        require(path.substringBefore('/') in worlds)
        if (e.value == null) { chapters.remove(path); continue }
        val v = e.value
        val refs = v.getJSONArray("refs")
        require(v.getString("id") == path.substringAfter('/') && v.getString("title").let { it.isNotBlank() && it.length <= 80 } &&
            v.getString("note").length <= 2000 && v.getLong("updated") >= 0 && refs.length() in 1..200 &&
            (0 until refs.length()).all { i -> refs.getString(i).split('/').let { it.size == 2 && it.all(identifier::matches) } })
        chapters[path] = JSONObject(v.toString()).apply { remove("id") }.toString()
    }
    val rooms = state.room.associateByTo(linkedMapOf()) { it.id }
    val userPosts = state.userPosts.toMutableMap()
    val groups = events.filterNot { it.key.startsWith("chapter/") }.groupBy { it.key.split('/').subList(1,4) }
    for ((parts,changes) in groups) {
        val (world,owner,id) = parts
        val room = rooms[owner]
        val path = parts.joinToString("/")
        val parent = "post/$path"
        val postChange = changes.lastOrNull { it.key == parent }
        val deleted = postChange?.let { it.value == null } ?: (parent in deletedPosts)
        require(world in worlds && (owner == USER_MOMENT_OWNER || room?.worldline?.id == world || deleted || changes.all { it.value == null }))
        val posts = if (owner == USER_MOMENT_OWNER) userPosts[world].orEmpty() else room?.moments.orEmpty()
        val old = posts.find { it.id == id }
        val rows = old?.let { postRows(path,it).associateTo(linkedMapOf()) { row -> row.key to row.value!! } } ?: linkedMapOf()
        for (e in changes) {
            if (e.value == null) rows.remove(e.key)
            else {
                val v = e.value
                require(v.getString("id") == e.key.substringAfterLast('/'))
                when (e.key.substringBefore('/')) {
                    "comment" -> require(identifier.matches(v.getString("author")) && v.getString("text").let { it.isNotBlank() && it.length <= 1000 } &&
                        v.getString("name").length <= 100 && v.getLong("time") >= 0 && v.optString("replyTo").let { it.isEmpty() || identifier.matches(it) })
                    "like" -> require(v.getString("name").length <= 100)
                }
                rows[e.key] = v
            }
        }
        val base = rows["post/$path"]
        val post = base?.let { v ->
            val text = v.getString("text")
            require(text.isNotBlank() && text.length <= 4000 && v.getLong("time") > 0)
            val original = old ?: RoleMoment(text = text,id = id,time = v.getLong("time"))
            val replies = rows.filterKeys { it.startsWith("comment/") }.values.sortedWith(compareBy<JSONObject> { it.getLong("time") }.thenBy { it.getString("id") })
            val (users,roles) = replies.partition { it.getString("author") == USER_MOMENT_OWNER }
            val uIndex = users.mapIndexed { i,c -> c.getString("id") to i }.toMap()
            val rIndex = roles.mapIndexed { i,c -> c.getString("id") to i }.toMap()
            val info = users.mapIndexed { i,c -> val target = c.optString("replyTo")
                i to UserMomentComment(c.getLong("time"),rIndex[target] ?: -1,uIndex[target] ?: -1,c.getString("id"),target) }.toMap()
            val comments = roles.map { c -> RoleMomentComment(c.getString("author"),c.getString("name").take(100),
                c.getString("text"),c.optBoolean("direct"),uIndex[c.optString("replyTo")] ?: -1,c.getLong("time"),c.getString("id"),c.optString("replyTo")) }
            val likes = rows.filterKeys { it.startsWith("like/") }.values.associate { it.getString("id") to it.getString("name").take(100) }
            val previous = original.pendingReplies.associateBy { original.userKey(it.commentIndex) }
            val pending = users.mapIndexedNotNull { i,c ->
                val due = c.optLong("replyAt")
                val actor = c.optString("replyActor").ifBlank { owner }
                if (due <= 0 || rooms[actor]?.worldline?.id != world || comments.any { it.userCommentIndex == i && it.replyToUser && it.roleId == actor }) null
                else MomentReply(i,due,previous[c.getString("id")]?.attempts ?: 0,actor)
            }
            original.copy(text = if (original.imageId.isNotEmpty() && original.text.isEmpty() && text == "[图片动态]") "" else text,
                time = v.getLong("time"), liked = USER_MOMENT_OWNER in likes,roleLikes = likes - USER_MOMENT_OWNER,
                comments = users.map { it.getString("text") },roleComments = comments,userCommentInfo = info,pendingReplies = pending,
                saved=v.optBoolean("saved",original.saved),randomReplyCap = v.optInt("randomLimit").coerceIn(0,50),welcomeGoal = v.optInt("welcomeTarget").coerceIn(0,50),
                welcomeMinutes = v.optInt("welcomeMinutes",original.welcomeMinutes).coerceIn(0,180))
        }
        require(post != null || deleted || changes.all { it.value == null }) { "等待动态原文" }
        if (old == null && post == null) continue
        val result = (posts.filterNot { it.id == id } + listOfNotNull(post)).sortedBy { it.time }
        if (owner == USER_MOMENT_OWNER) userPosts[world] = result else if (room != null) rooms[owner] = room.copy(moments = result)
    }
    return state.copy(room = rooms.values.toList(),userPosts = userPosts,chapters = chapters)
}
