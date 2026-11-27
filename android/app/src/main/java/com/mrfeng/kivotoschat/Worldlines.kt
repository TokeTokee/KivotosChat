package com.mrfeng.kivotoschat

import org.json.JSONObject
import java.util.UUID

internal const val BASE_WORLDLINE = "base"
internal data class Worldline(
    val id: String = BASE_WORLDLINE, val name: String = "本", val parent: String = "", val createdAt: Long = 0,
    val strict: Boolean = false, val affinityEnabled: Boolean = false
) {
    val strictEnabled get() = id != BASE_WORLDLINE && strict

    fun json() = JSONObject().put("id", id).put("name", name).put("parent", parent).put("createdAt", createdAt).put("strict", strictEnabled).put("affinityEnabled", affinityEnabled)
}

internal fun worldlineFromJson(value: JSONObject?): Worldline {
    val id = value?.optString("id").orEmpty()
    val affinity = value?.opt("affinityEnabled") == true
    if (id == BASE_WORLDLINE) return Worldline(affinityEnabled = affinity)
    if (!runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false)) return Worldline()
    val name = value?.optString("name").orEmpty().trim().take(40).ifEmpty { "世界线" }
    return Worldline(id, name, value?.optString("parent").orEmpty(), value?.optLong("createdAt") ?: 0, value?.optBoolean("strict", false) == true, affinity)
}

internal fun worldlines(rows: List<Conversation>): List<Worldline> =
    listOf(rows.firstOrNull { it.worldline.id == BASE_WORLDLINE }?.worldline ?: Worldline()) + rows.map { it.worldline }.filter { it.id != BASE_WORLDLINE }
        .distinctBy { it.id }.sortedBy { it.createdAt }

internal fun inWorldline(rows: List<Conversation>, owner: Conversation): List<Conversation> =
    rows.filter { it.worldline.id == owner.worldline.id }

internal fun restoreWorldlineCopies(rows: List<Conversation>, existing: List<Conversation>): List<Conversation> {
    val known = worldlines(existing).map { it.name }.toMutableSet()
    val incoming = worldlines(rows).filter { it.id != BASE_WORLDLINE }
    val ids = incoming.associate { it.id to UUID.randomUUID().toString() }
    val restored = incoming.associate { line ->
        val base = line.name.take(29) + "（恢复）"
        var name = base
        var suffix = 2
        while (!known.add(name)) name = "$base ${suffix++}"
        line.id to line.copy(id = ids.getValue(line.id), name = name,
            parent = if (line.parent == BASE_WORLDLINE) BASE_WORLDLINE else ids[line.parent].orEmpty())
    }
    return rows.map { row -> restored[row.worldline.id]?.let { row.copy(worldline = it) } ?: row }
}

internal data class StoryBranchPoint(val owner: String, val message: String)

internal fun storyBranchSource(source: Conversation, point: StoryBranchPoint, time: Long): Conversation {
    val target = if (source.id == point.owner) source.messages.indexOfFirst { it.id == point.message } else -1
    val messages = source.messages.filterIndexed { index, message ->
        message.time <= time && (target < 0 || index <= target)
    }.map { message ->
        if ((message.storyRecord?.resolvedAt ?: 0) > time) message.copy(storyRecord = null) else message
    }
    val timeline = storyTimeline(listOf(source.copy(messages = messages)), source.worldline.id)
    val actorPositions = storyMap(timeline)
    val recorded = timeline.lastOrNull { it.message.storyRecord?.scene != null }?.message?.storyRecord?.scene
    val currentWasKnown = source.sceneConfirmedAt in 1..time
    val lastPosition = messages.lastOrNull { it.confirmedStoryPosition != null }?.confirmedStoryPosition
    val scene = recorded ?: if (currentWasKnown) source.scene else
        lastPosition?.let { SceneState(location = it.location, time = it.time) } ?: SceneState()
    return source.copy(messages = messages, scene = scene, contextSummary = "", automaticSummary = "",
        summaryThroughId = "", sceneCast = if (currentWasKnown) source.sceneCast else emptyList(),
        sceneConfirmedAt = if (currentWasKnown) source.sceneConfirmedAt else 0,
        confirmedScenePosition = if (currentWasKnown) source.confirmedScenePosition else lastPosition,
        memories = source.branchHistory.memoriesAt(source.memories, time),
        worldBook = source.branchHistory.bookAt(source.worldBook, time),
        branchHistory = BranchHistory(source.branchHistory.memories.filter { it.time <= time },
            source.branchHistory.books.filter { it.time <= time }),
        interaction = source.interaction.copy(actors = source.interaction.actors.map {
            val move = actorPositions[it.id]
            it.copy(present = move?.present ?: false, location = move?.position?.location.orEmpty())
        }))
}

internal data class WorldlineInheritance(
    val context: Boolean = true, val memory: Boolean = true, val worldBook: Boolean = true, val relationships: Boolean = true,
    val strict: Boolean = false
)

internal data class WorldlineBranch(val worldline: Worldline, val conversations: List<Conversation>,
    val relationships: List<RoleRelationship>, val relationshipHistory: List<RelationshipRevision>)

internal fun prepareWorldlineBranch(
    source: Worldline, name: String, rows: List<Conversation>, edges: List<RoleRelationship>, options: WorldlineInheritance,
    point: StoryBranchPoint? = null, history: List<RelationshipRevision> = emptyList()
): WorldlineBranch {
    val cleanName = name.trim()
    require(cleanName.length in 1..40 && worldlines(rows).none { it.name == cleanName }) { "请输入 1–40 字且未使用的世界线名称。" }
    val eligible = rows.filter { it.worldline.id == source.id && !it.temporary }
    val cutoff = point?.let {
        val owner = eligible.firstOrNull { row -> row.id == it.owner }
        val message = owner?.messages?.firstOrNull { row ->
            row.id == it.message && row.mode == "story" && (row.status == "complete" || row.detail == STORY_SCENE_RECORD) && !row.taskPending
        }
        requireNotNull(message) { "原剧情节点已不可用。" }
        StoryTimelineItem(requireNotNull(owner), message).time
    }
    val originals = if (point == null || cutoff == null) eligible else eligible
        .filter { it.createdAt == 0L || it.createdAt <= cutoff }.map { storyBranchSource(it, point, cutoff) }
    require(originals.isNotEmpty()) { "来源世界线没有可继承的会话。" }
    val line = Worldline(UUID.randomUUID().toString(), cleanName, source.id, System.currentTimeMillis(), options.strict)
    val draftCopies = originals.map { original ->
        val supported = original.memories.filter { !memorySourceBlocked(original, it) && automaticProofCurrent(original, it) }
        duplicateRole(original.copy(memories = supported), original.name.take(80), options.context, options.memory,
            preserveStoryRecordIds = true)
    }
    val roles = originals.zip(draftCopies).associate { (old, copy) -> old.id to copy.id }
    val actors = roles.toMutableMap()
    fun actor(old: String): String = if (old.isEmpty() || old.startsWith("npc:") || old == "narrator") old
        else actors.getOrPut(old) { UUID.randomUUID().toString() }
    fun member(member: GroupMember) = member.copy(id = actor(member.id))
    val copies = originals.zip(draftCopies).map { (original, copy) ->
        fun mapMemory(entry: MemoryEntry) = entry.copy(
            subjects = entry.subjects.map { if (it == copy.id) it else actor(it) }
        )
        copy.copy(worldline = line, stageRoute=null, senderOwner="",senderEpoch=0,name = original.name,
            createdAt = if (options.context) original.createdAt else copy.createdAt,
            sceneConfirmedAt = if (options.context) original.sceneConfirmedAt else 0,
            confirmedScenePosition = if (options.context) original.confirmedScenePosition else null,
            members = copy.members.map(::member), sceneCast = copy.sceneCast.map(::member),
            worldBook = if (options.worldBook) copy.worldBook else WorldBook(),
            allowRoleLookup = original.allowRoleLookup, autoRoleRecall = original.autoRoleRecall,
            autoCompact = original.autoCompact,
            messages = copy.messages.map { it.copy(planMark=it.planMark?.let{mark->mark.copy(told=mark.told.mapNotNull(roles::get))},speakerId = actor(it.speakerId), knowledgeCitations = emptyList(),sharedPassages=emptyList(),
                detail = if (it.detail.startsWith("group-private:")) "" else it.detail,
                strictScene = if (options.context) it.strictScene?.remap(actors + storyWitnesses(original).associateWith(::actor)) else null,
                storyRecord = if (options.context) it.storyRecord?.remap(actors + storyWitnesses(original).associateWith(::actor))
                    ?.let { record -> if (options.relationships) record else record.copy(relation = null) } else null) },
            memories = copy.memories.map(::mapMemory),
            branchHistory = BranchHistory(copy.branchHistory.memories.map {
                it.copy(previous = it.previous?.let(::mapMemory))
            }, if (options.worldBook) copy.branchHistory.books else emptyList()),
            interaction = copy.interaction.copy(
                actors = copy.interaction.actors.filter { options.context || it.id in roles }.map {
                    it.copy(id = actor(it.id), location = if (options.context) it.location else "")
                },
                memories = if (options.memory) copy.interaction.memories.map { it.copy(observers = it.observers.map(::actor)) } else emptyList(),
                topics = copy.interaction.topics.map { it.copy(actor = actor(it.actor)) },
                presence = copy.interaction.presence.map { it.copy(actor = actor(it.actor)) },
                continuous = false, background = false
            ))
    }
    val relationshipIds = originals.filter(::relationshipRole).associate { it.id to roles.getValue(it.id) } +
        (RELATIONSHIP_USER to RELATIONSHIP_USER)
    val selectedEdges = if (cutoff == null) edges else relationshipsAt(edges, history, cutoff)
    fun remap(edge: RoleRelationship?): RoleRelationship? {
        if (edge == null) return null
        val first = relationshipIds[edge.first] ?: return null
        val second = relationshipIds[edge.second] ?: return null
        return edge.copy(first = first, second = second)
    }
    val relationships = if (options.relationships) selectedEdges.mapNotNull(::remap) else emptyList()
    val inheritedHistory = if (!options.relationships || !options.context) emptyList() else
        history.filter { cutoff == null || it.time <= cutoff }.mapNotNull { change ->
            val before = remap(change.before)
            val after = remap(change.after)
            if (before == null && after == null) null else change.copy(before = before, after = after)
        }
    return WorldlineBranch(line, copies, relationships, inheritedHistory)
}
