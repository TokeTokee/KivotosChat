package com.mrfeng.kivotoschat
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStream
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal fun backupStickerIds(chats: JSONArray, stickers: List<Sticker>, queue: JSONArray): Set<String> {
    val ids = stickers.map { it.id }.toMutableSet()
    for (i in 0 until chats.length()) {
        val messages = chats.getJSONObject(i).getJSONArray("messages")
        for (j in 0 until messages.length()) ids.add(messages.getJSONObject(j).optString("stickerId"))
    }
    for (i in 0 until queue.length()) ids.add(queue.getJSONObject(i).optString("stickerId"))
    collectAvatarIds(chats, ids)
    return ids.filter(::validStickerId).toSet()
}
internal data class SocialBackup(
    val profile: UserProfile? = null,
    val rules: MomentRules? = null,
    val posts: Map<String, List<RoleMoment>> = emptyMap()
) {
    val postCount get() = posts.values.sumOf { it.size }

    fun json() = JSONObject().put("profile", profile?.json()).put("rules", rules?.json())
        .put("posts", JSONObject().apply { posts.forEach { (line, rows) -> put(line, roleMomentsJson(rows)) } })

    fun imageIds() = buildSet {
        profile?.avatarId?.takeIf(::validStickerId)?.let(::add)
        posts.values.flatten().forEach { post -> if (validStickerId(post.imageId)) add(post.imageId) }
    }
}

private fun readSocialBackup(json: JSONObject): SocialBackup {
    val posts = json.optJSONObject("posts") ?: JSONObject()
    val profile = json.optJSONObject("profile")?.let(::profileFromJson)?.let {
        it.copy(avatarId = it.avatarId.takeIf(::validStickerId).orEmpty())
    }
    val rules = json.optJSONObject("rules")?.let { momentRulesFromJson(it.toString()) }
    return SocialBackup(profile, rules, posts.keys().asSequence().associateWith { roleMomentsFromJson(posts.optJSONArray(it)) })
}

internal fun restoreUserMoments(
    posts: Map<String, List<RoleMoment>>, source: List<Conversation>, restored: List<Conversation>,
    images: Map<String, String>, existing: (String) -> List<RoleMoment>
): Map<String, List<RoleMoment>> {
    val roleIds = source.zip(restored).associate { (old, copy) -> old.id to copy.id }
    val lines = source.zip(restored).associate { (old, copy) -> old.worldline.id to copy.worldline.id } +
        (BASE_WORLDLINE to BASE_WORLDLINE)
    return posts.mapNotNull { (line, rows) ->
        val destination = lines[line] ?: return@mapNotNull null
        val current = existing(destination)
        val known = current.mapTo(hashSetOf()) { it.id }
        val additions = rows.filter { known.add(it.id) }.mapNotNull copyPost@{ post ->
            val image = images[post.imageId].orEmpty()
            if (post.text.isBlank() && image.isBlank()) return@copyPost null
            post.copy(imageId = image,
                roleLikes = post.roleLikes.mapKeys { (id, _) -> roleIds[id] ?: id },
                roleComments = post.roleComments.map { it.copy(roleId = roleIds[it.roleId] ?: it.roleId) },
                pendingReplies = emptyList(), welcomeGoal = 0, welcomeMinutes = 0)
        }
        if (additions.isEmpty()) null else destination to (current + additions)
    }.toMap()
}

private const val BACKUP_ENTRY_LIMIT = 1000
private const val BACKUP_JSON_LIMIT = 16 * 1024 * 1024
private const val BACKUP_IMAGE_LIMIT = 5 * 1024 * 1024
private const val BACKUP_TOTAL_LIMIT = 64 * 1024 * 1024

internal fun writeChatBackup(output: OutputStream, chats: JSONArray, stickers: List<Sticker>, queue: JSONArray,
    events: JSONObject, drafts: JSONArray = JSONArray(), relationships: List<RoleRelationship> = emptyList(),
    preferences: AppPreferenceBackup? = null, social: SocialBackup? = null,
    navigation: JSONArray = JSONArray(), relationshipHistory: List<RelationshipRevision> = emptyList(),
    image: (String) -> InputStream?): Int {
    require(chats.length() <= 200 && (0 until chats.length()).sumOf {
        chats.getJSONObject(it).getJSONArray("messages").length()
    } <= 100_000) { "会话数量超过备份可恢复上限。" }
    var missing = 0
    val missingIds = JSONArray()
    var entryCount = 0
    var written = 0
    ZipOutputStream(output).use { zip ->
        fun writeEntry(name: String, bytes: ByteArray, limit: Int) {
            require(++entryCount <= BACKUP_ENTRY_LIMIT && bytes.size <= limit &&
                written + bytes.size <= BACKUP_TOTAL_LIMIT) { "备份超过可恢复的大小或文件数量上限。" }
            zip.putNextEntry(ZipEntry(name))
            zip.write(bytes)
            zip.closeEntry()
            written += bytes.size
        }
        fun entry(name: String, text: String) = writeEntry(name, text.toByteArray(Charsets.UTF_8), BACKUP_JSON_LIMIT)
        entry("conversations.json", chats.toString())
        entry("drafts.json", drafts.toString())
        if (relationships.isNotEmpty()) entry("relationships.json", relationshipsJson(relationships).toString())
        entry("stickers.json", JSONArray(stickers.map { JSONObject().put("id", it.id).put("label", it.label) }).toString())
        entry("pending-messages.json", queue.toString())
        entry("cached-events.json", events.toString())
        for (id in backupStickerIds(chats, stickers, queue) + social?.imageIds().orEmpty()) {
            val source = image(id)
            if (source == null) { missing++; missingIds.put(id); continue }
            val bytes = source.use { readBounded(it, minOf(BACKUP_IMAGE_LIMIT, BACKUP_TOTAL_LIMIT - written)) }
            writeEntry("stickers/$id.png", bytes, BACKUP_IMAGE_LIMIT)
        }
        entry("manifest.json", JSONObject().put("format", "kivotos-chat-backup").put("version", 1)
            .put("createdAt", System.currentTimeMillis()).put("missingStickerIds", missingIds)
            .put("appPreferences", preferences?.json()).put("social", social?.json()).put("chatNavigation", navigation)
            .put("relationshipHistory", JSONArray(relationshipHistory.map { it.json() }))
            .put("note", "本地内容备份；不包含连接凭据、服务端数据库及完整定时状态。cached-events仅为最近读取的快照。恢复时作为新角色副本导入，不恢复服务器连接、旧队列和调度。") .toString())
    }
    return missing
}

internal data class BackupPreview(val conversations: List<Conversation>, val stickers: List<Sticker>, val images: Map<String, ByteArray>, val skippedQueue: Int, val drafts: Map<String,String> = emptyMap(), val createdAt: Long = 0, val missingImageCount: Int = 0, val relationships: List<RoleRelationship> = emptyList(), val preferences: AppPreferenceBackup? = null, val social: SocialBackup? = null, val navigation: Map<String, ChatNavigation> = emptyMap(),
    val relationshipHistory: List<RelationshipRevision> = emptyList())
internal fun readChatBackup(input: InputStream): BackupPreview {
    val files = linkedMapOf<String, ByteArray>()
    var total = 0
    java.util.zip.ZipInputStream(input).use { zip ->
        while (true) {
            val entry = zip.nextEntry ?: break
            require(files.size < BACKUP_ENTRY_LIMIT && !entry.isDirectory && entry.name !in files) { "备份条目异常" }
            val name = entry.name
            val imageId = if (name.startsWith("stickers/") && name.endsWith(".png")) name.removePrefix("stickers/").removeSuffix(".png") else ""
            require(name in listOf("manifest.json", "conversations.json", "stickers.json", "pending-messages.json", "cached-events.json", "drafts.json", "relationships.json") || validStickerId(imageId)) { "备份包含未知路径" }
            val bytes = readBounded(zip, minOf(if (imageId.isEmpty()) BACKUP_JSON_LIMIT else BACKUP_IMAGE_LIMIT, BACKUP_TOTAL_LIMIT - total))
            total += bytes.size; require(total <= BACKUP_TOTAL_LIMIT)
            files[name] = bytes
        }
    }
    fun json(name: String) = files[name]?.toString(Charsets.UTF_8) ?: error("备份缺少$name")
    val manifest = JSONObject(json("manifest.json"))
    require(manifest.getString("format") == "kivotos-chat-backup" && manifest.getInt("version") == 1) { "不支持此备份格式" }
    val rows = JSONArray(json("conversations.json")); require(rows.length() <= 200)
    val chats = conversationsFromJson(rows)
    require(chats.sumOf { it.messages.size } <= 100000)
    require(chats.all { c -> c.messages.map { it.id }.distinct().size == c.messages.size }) { "消息编号重复" }
    val library = JSONArray(json("stickers.json"))
    require(library.length() <= STICKER_LIBRARY_LIMIT)
    val stickers = (0 until library.length()).map { library.getJSONObject(it) }.map { Sticker(it.getString("id"), it.getString("label")) }
    require(stickers.all { validStickerId(it.id) && it.label.length in 1..80 })
    val queue = JSONArray(json("pending-messages.json"))
    val images = files.filterKeys { it.startsWith("stickers/") }
        .mapKeys { it.key.removePrefix("stickers/").removeSuffix(".png") }
    val social = manifest.optJSONObject("social")?.let(::readSocialBackup)
    val expectedImages = backupStickerIds(rows, stickers, JSONArray()) + social?.imageIds().orEmpty()
    val people = relationshipNames(chats).keys
    val relationships = files["relationships.json"]?.let { readRelationships(it.toString(Charsets.UTF_8)) }.orEmpty()
    require(relationships.all {
        it.first in people && it.second in people && it.first != it.second &&
            it.label.length in 1..80 && it.firstView.length <= 500 && it.secondView.length <= 500 && it.source.length <= 300
    } && relationships.distinctBy { setOf(it.first, it.second) }.size == relationships.size) { "备份关系数据无效" }
    return BackupPreview(chats, stickers, images, queue.length(),
        readBackupDrafts(files["drafts.json"]?.let { JSONArray(it.toString(Charsets.UTF_8)) } ?: JSONArray(), chats),
        createdAt = manifest.optLong("createdAt").takeIf { it in 1..253402300799999L } ?: 0,
        missingImageCount = expectedImages.count { it !in images }, relationships = relationships,
        preferences = manifest.optJSONObject("appPreferences")?.let(::readAppPreferenceBackup), social = social,
        navigation = readBackupChatNavigation(manifest.optJSONArray("chatNavigation") ?: JSONArray(), chats),
        relationshipHistory = relationshipHistoryFromJson(manifest.optJSONArray("relationshipHistory")).takeLast(1500)
            .filter { revision -> listOfNotNull(revision.before, revision.after).all { it.first in people && it.second in people } })
}
internal fun restoreCopies(source: List<Conversation>, imageIds: Map<String, String>): List<Conversation> {
    require(source.map { it.id }.distinct().size == source.size) { "备份中的会话编号重复。" }
    // A single mapping for the entire restore keeps all restored references isolated from originals.
    val roleIds = source.associate { it.id to java.util.UUID.randomUUID().toString() }.toMutableMap()
    fun members(rows: List<GroupMember>) = rows.map { member ->
        member.copy(id = roleIds.getOrPut(member.id) { java.util.UUID.randomUUID().toString() })
    }
    return source.map { original ->
        val json = conversationsToJson(listOf(original))
        remapAvatarIds(json, imageIds)
        val c = conversationsFromJson(json).single()
        fun events(rows: List<SharedEvent>) = rows.map { e ->
            val eventId=java.util.UUID.randomUUID().toString()
            fun remapEvent(row: SharedEvent) = row.copy(id=eventId,history=emptyList(),
                participants=row.participants.map {roleIds.getOrPut(it) {java.util.UUID.randomUUID().toString()}}.toSet(),
                knownBy=row.knownBy.map {roleIds.getOrPut(it) {java.util.UUID.randomUUID().toString()}}.toSet())
            remapEvent(e).copy(history=e.history.map {remapEvent(it)})
        }
        val docIds=c.knowledgeBook.documents.associate {it.id to java.util.UUID.randomUUID().toString()}.toMutableMap()
        c.copy(
            moments = c.moments.map { post -> post.copy(
                roleLikes = post.roleLikes.mapKeys { (old,_) -> roleIds[old] ?: old },
                roleComments = post.roleComments.map { it.copy(roleId = roleIds[it.roleId] ?: it.roleId) },
                pendingReplies = emptyList()
            ) },
            id = roleIds.getValue(c.id), name = c.name.take(80) + "（恢复副本）",autoRoleRecall=false,allowRoleLookup=false,cloudSharedEvents=false,sharedEventSyncPending=false,sharedEventSyncError="",sharedEventSyncAt=0,sharedEventSyncRetryAt=0,
            memories=c.memories.map{it.copy(subjects=it.subjects.map{subject->roleIds.getOrPut(subject){java.util.UUID.randomUUID().toString()}})},
            branchHistory = c.branchHistory.copy(memories = c.branchHistory.memories.map { revision ->
                revision.copy(previous = revision.previous?.let { old ->
                    old.copy(subjects = old.subjects.map { subject ->
                        roleIds.getOrPut(subject) { java.util.UUID.randomUUID().toString() }
                    })
                })
            }),
            pendingMemories=c.pendingMemories.map {it.copy(memory=it.memory.copy(id=java.util.UUID.randomUUID().toString(),subjects=it.memory.subjects.map{subject->roleIds.getOrPut(subject){java.util.UUID.randomUUID().toString()}}))},
            memoryLearning=c.memoryLearning.copy(blockedSources=c.memoryLearning.blockedSources.map {it.copy(subjects=it.subjects.map {subject->roleIds.getOrPut(subject){java.util.UUID.randomUUID().toString()}}.sorted())},notice="已沿用备份中的自动记忆设置和整理进度。"),
            knowledgeCloud=KnowledgeCloud(),knowledgeBook=c.knowledgeBook.copy(enabled=false,documents=c.knowledgeBook.documents.map {it.copy(id=docIds.getValue(it.id))}),
            members = members(c.members), sceneCast = members(c.sceneCast),
            interaction=c.interaction.copy(version=0,syncToRoles=false,syncSince=0,memorySceneDraft="",topics=c.interaction.topics.map{it.copy(actor=roleIds.getOrPut(it.actor){java.util.UUID.randomUUID().toString()})},presence=c.interaction.presence.map{it.copy(actor=roleIds.getOrPut(it.actor){java.util.UUID.randomUUID().toString()})},actors=c.interaction.actors.map{it.copy(id=roleIds.getOrPut(it.id){java.util.UUID.randomUUID().toString()})},memories=c.interaction.memories.map{it.copy(observers=it.observers.map{id->roleIds.getOrPut(id){java.util.UUID.randomUUID().toString()}})}),
            workflowSkills=c.workflowSkills.map{it.copy(id=java.util.UUID.randomUUID().toString(),sourceWorkflow="")},
            assistantTasks=c.assistantTasks.map {recoverTask(it).copy(chatLinked=false,id=java.util.UUID.randomUUID().toString(),members=members(it.members))},
            sharedEvents = events(c.sharedEvents), pendingEvents = events(c.pendingEvents),
            castProposal = c.castProposal?.let { it.copy(base = members(it.base), next = members(it.next)) },
            messages = c.messages.map { m ->
                m.copy(detail=remapGroupPrivateDetail(m.detail,roleIds),
                    storyRecord=m.storyRecord?.remap(roleIds),knowledgeCitations=m.knowledgeCitations.map {it.copy(docId=docIds.getOrPut(it.docId){java.util.UUID.randomUUID().toString()})},speakerId = if (m.speakerId.isEmpty() || m.mine) "" else roleIds.getOrPut(m.speakerId) { java.util.UUID.randomUUID().toString() }, stickerId = imageIds[m.stickerId].orEmpty(), status = if (m.status in listOf("streaming", "queued")) "interrupted" else m.status)
            })
    }
}

private val contactImageKeys = setOf("avatarId", "coverImageId", "momentImageId", "stageImageId")

internal fun collectAvatarIds(value: Any?, ids: MutableSet<String>) {
    when (value) {
        is JSONObject -> value.keys().forEach { key -> if (key in contactImageKeys) ids.add(value.optString(key)) else collectAvatarIds(value.opt(key), ids) }
        is JSONArray -> (0 until value.length()).forEach { collectAvatarIds(value.opt(it), ids) }
    }
}
internal fun remapAvatarIds(value: Any?, mapping: Map<String, String>) {
    when (value) {
        is JSONObject -> value.keys().asSequence().toList().forEach { key -> if (key in contactImageKeys) value.put(key, mapping[value.optString(key)].orEmpty()) else remapAvatarIds(value.opt(key), mapping) }
        is JSONArray -> (0 until value.length()).forEach { remapAvatarIds(value.opt(it), mapping) }
    }
}
