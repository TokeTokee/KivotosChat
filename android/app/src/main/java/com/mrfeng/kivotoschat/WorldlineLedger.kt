package com.mrfeng.kivotoschat

import org.json.JSONArray
import org.json.JSONObject

internal data class StoryMove(
    val actor: String,
    val position: StoryPosition,
    val present: Boolean = true,
    val motion: StoryMotion = if (present) StoryMotion.Arrived else StoryMotion.Left,
    val origin: String = "",
    val evidence: String = ""
)

internal data class StoryRecord(
    val state: String,
    val revision: String,
    val evidence: String,
    val fact: String = "",
    val moves: List<StoryMove> = emptyList(),
    val witnesses: Set<String> = emptySet(),
    val relation: RoleRelationship? = null,
    val resolvedAt: Long = 0,
    val scene: SceneState? = null,
    val informed: Set<String> = emptySet()
) {
    fun json() = JSONObject().put("state", state).put("revision", revision).put("evidence", evidence)
        .put("fact", fact).put("resolvedAt", resolvedAt).put("scene", scene?.let(::sceneToJson)).put("witnesses", JSONArray(witnesses.sorted()))
        .put("moves", JSONArray(moves.map {
            JSONObject().put("actor", it.actor).put("position", it.position.json()).put("present", it.present)
                .put("motion", it.motion.key).put("origin", it.origin).put("evidence", it.evidence)
        })).put("informed", JSONArray(informed.sorted())).put("relation", relation?.let { relationshipsJson(listOf(it)).getJSONObject(0) })

    fun remap(ids: Map<String, String>): StoryRecord? {
        if (state != "confirmed") return null
        val mapping = ids + (RELATIONSHIP_USER to RELATIONSHIP_USER)
        val visible = witnesses.mapNotNullTo(linkedSetOf(), mapping::get)
        return copy(revision = "", witnesses = visible, informed = informed.mapNotNullTo(linkedSetOf(), mapping::get),
            moves = moves.mapNotNull { move -> mapping[move.actor]?.let { move.copy(actor = it) } },
            relation = relation?.let { edge ->
                val first = mapping[edge.first] ?: return@let null
                val second = mapping[edge.second] ?: return@let null
                edge.copy(first = first, second = second)
            })
    }
}

internal fun storyRecordFromJson(value: JSONObject?): StoryRecord? {
    if (value == null) return null
    return runCatching {
        val moves = value.optJSONArray("moves") ?: JSONArray()
        val witnesses = value.optJSONArray("witnesses") ?: JSONArray()
        val informed = value.optJSONArray("informed") ?: JSONArray()
        require(moves.length() <= 12 && witnesses.length() <= 60 && informed.length() <= 60)
        val state = value.getString("state")
        require(state in setOf("proposed", "confirmed", "dismissed"))
        StoryRecord(state, value.optString("revision").take(64), value.optString("evidence").take(240),
            value.optString("fact").take(300), List(moves.length()) { index ->
                val move = moves.getJSONObject(index)
                val present = move.optBoolean("present", true)
                StoryMove(move.getString("actor"), requireNotNull(storyPositionFromJson(move.optJSONObject("position"))), present,
                    StoryMotion.read(move.optString("motion")) ?: if (present) StoryMotion.Arrived else StoryMotion.Left,
                    move.optString("origin").take(100), move.optString("evidence").take(240))
            }, List(witnesses.length()) { witnesses.getString(it) }.toSet(),
            value.optJSONObject("relation")?.let { readRelationships(JSONArray().put(it).toString()).single() },
            value.optLong("resolvedAt"), value.optJSONObject("scene")?.let(::sceneFromJson),
            List(informed.length()) { informed.getString(it) }.toSet())
    }.getOrNull()
}

internal fun storyWitnesses(room: Conversation): Set<String> = when {
    room.interaction.kind == "world" -> room.interaction.actors.filter { it.present }.map { it.id }.toSet()
    room.members.isNotEmpty() -> room.members.map { it.id }.toSet()
    else -> (listOf(room.id) + if(room.mode=="story")room.sceneCast.map { it.id } else emptyList()).toSet()
}

internal data class StoryTimelineItem(val owner: Conversation, val message: ChatMessage) {
    val time get() = message.storyRecord?.resolvedAt?.takeIf { it > 0 } ?: message.time
}

internal fun storyTimeline(rows: List<Conversation>, line: String): List<StoryTimelineItem> =
    rows.asSequence().filter { !it.temporary && it.worldline.id == line }.flatMap { owner ->
        owner.messages.asSequence().filter {
            it.mode == "story" && (it.status == "complete" || it.detail == STORY_SCENE_RECORD) && !it.taskPending &&
                (it.confirmedStoryPosition != null || it.storyRecord != null || it.strictScene?.opening == true)
        }.map { StoryTimelineItem(owner, it) }
    }.sortedWith(compareBy<StoryTimelineItem> { it.time }.thenBy { it.message.id }).toList()

internal fun storyRevision(rows: List<Conversation>, line: String, excludeOwner: String = ""): String {
    val events = storyTimeline(rows, line).asSequence().filter { it.owner.id != excludeOwner }
        .filter { it.message.confirmedStoryPosition != null || it.message.storyRecord?.state == "confirmed" || it.message.strictScene?.opening == true }
        .joinToString("|") { row ->
            "${row.owner.id}:${row.message.id}:${row.time}:${row.message.confirmedStoryPosition}:${row.message.storyRecord?.json()}:${row.message.strictScene?.takeIf { it.opening }?.json()}"
        }
    val scenes = rows.filter { it.worldline.id == line && it.id != excludeOwner && !it.temporary }
        .sortedBy { it.id }.joinToString("|") { "${it.id}:${it.sceneConfirmedAt}:${it.confirmedScenePosition}" }
    return researchHash((scenes + "\n" + events).toByteArray())
}

internal fun storyPeople(rows: List<Conversation>): Map<String, String> =
    rows.flatMap { it.interaction.actors }.associate { it.id to it.name } + relationshipNames(rows)

internal fun storyMap(items: List<StoryTimelineItem>): Map<String, StoryMove> = buildMap {
    for ((_, message) in items) {
        message.confirmedStoryPosition?.let { put(RELATIONSHIP_USER, StoryMove(RELATIONSHIP_USER, it)) }
        message.strictScene?.takeIf { it.opening }?.let { mark ->
            mark.departed.forEach { id -> put(id, StoryMove(id, mark.position, present = false)) }
            mark.present.forEach { id -> put(id, StoryMove(id, mark.position)) }
        }
        message.storyRecord?.takeIf { it.state == "confirmed" }?.moves?.forEach { move ->
            val previous = get(move.actor)
            if (move.motion != StoryMotion.Planned && (previous == null ||
                    compareFictionalTime(move.position.time, previous.position.time)?.let { it >= 0 } != false)) put(move.actor, move)
        }
    }
}

private fun storyRecordVisible(item: StoryTimelineItem, target: Conversation): Boolean {
    val record = item.message.storyRecord ?: return item.owner.id == target.id
    val audience = storyWitnesses(target)
    val recorded = record.witnesses + record.informed
    return audience.isNotEmpty() && recorded.containsAll(audience)
}

internal fun visibleStoryLedger(target: Conversation, rows: List<Conversation>): List<StoryTimelineItem> =
    storyTimeline(rows, target.worldline.id).filter {
        (it.message.storyRecord?.state == "confirmed" || it.message.confirmedStoryPosition != null) &&
            storyRecordVisible(it, target)
    }

internal data class KnownStageFact(val item:StoryTimelineItem,val label:String,val fact:String,val quote:String)

internal fun knownStageFacts(target:Conversation,rows:List<Conversation>):List<KnownStageFact>{
    if(target.temporary)return emptyList()
    val audience=storyWitnesses(target)
    return visibleStoryLedger(target,rows).mapNotNull { item->
        val frame=item.message.stage ?: return@mapNotNull null
        val record=item.message.storyRecord ?: return@mapNotNull null
        if(record.state!="confirmed" || record.fact.isBlank() || record.evidence.isBlank() ||
            !item.message.text.contains(record.evidence) || !(record.evidence in frame.line || record.evidence in frame.narration))return@mapNotNull null
        val heard=audience.any{it !in record.witnesses && it in record.informed}
        KnownStageFact(item,if(heard)"事后获知" else "亲历",record.fact,record.evidence)
    }
}

internal fun storyLedgerReference(target: Conversation, rows: List<Conversation>,cast:Set<String>?=null): String {
    val visible = visibleStoryLedger(target, rows).filter{item->val r=item.message.storyRecord;cast==null || cast.isNotEmpty() && r!=null && (r.witnesses+r.informed).containsAll(cast)}
    val names = storyPeople(inWorldline(rows, target))
    val positions = storyMap(visible).filterKeys { it in names && it != RELATIONSHIP_USER }.entries.toList().takeLast(12).map { (id, move) ->
        JSONObject().put("人物", names[id]).put("地点", move.position.location)
            .put("时间", move.position.time).put("状态", move.motion.label)
    }
    val audience = storyWitnesses(target)
    val facts = visible.mapNotNull { item ->
        val record = item.message.storyRecord ?: return@mapNotNull null
        if (record.fact.isBlank()) return@mapNotNull null
        val frame=item.message.stage
        if(frame!=null && (record.evidence.isBlank() || !item.message.text.contains(record.evidence) ||
                !(record.evidence in frame.narration || record.evidence in frame.line)))return@mapNotNull null
        if (audience.any { it in record.informed && it !in record.witnesses }) "事后获知：${record.fact}" else record.fact
    }.takeLast(8)
    if (positions.isEmpty() && facts.isEmpty()) return ""
    return "\n本场人物有权知道的已确认剧情资料（仅供参考）：" +
        JSONObject().put("人物位置", JSONArray(positions)).put("事件", JSONArray(facts)) + "\n"
}

internal fun trackedWorldBeat(before: Conversation, after: Conversation, rows: List<Conversation>,
    recordId: String, beat: InteractionBeat): Conversation {
    if (!before.worldline.strictEnabled || before.temporary || before.mode != "story" ||
        before.interaction.kind != "world" || beat.kind !in setOf("scene", "act", "enter", "exit")) return after
    val message = after.messages.lastOrNull()?.takeIf { it.id == recordId && it.storyRecord == null } ?: return after
    val remembered = after.interaction.memories.lastOrNull { it.messageId == message.id }
    val actor = after.interaction.actors.firstOrNull { it.id == beat.actor }
    val previous = before.interaction.actors.firstOrNull { it.id == beat.actor }
    val move = actor?.takeIf { it.location.isNotBlank() &&
        (it.location != previous?.location || it.present != previous?.present) }
        ?.let { StoryMove(it.id, StoryPosition(it.location, after.scene.time), it.present) }
    val past = move?.let { storyMap(storyTimeline(rows, before.worldline.id))[it.actor] }
    val conflict = move != null && past != null && past.present && move.present &&
        worldlineSceneConflict(WorldlinePosition(past.position, before.name, 0),
            StoryArrival(move.position, storyArrival(beat.text, listOf(move.position.location))?.hasTransition == true)) != null
    val event = StoryRecord(if (conflict) "proposed" else "confirmed", "", message.text.take(240),
        if (beat.kind == "scene") message.text.take(300) else "", listOfNotNull(move),
        remembered?.observers.orEmpty().toSet(), scene = after.scene.takeIf { beat.kind == "scene" && it != before.scene })
    val safeActors = if (conflict) after.interaction.actors.map {
        if (it.id != actor?.id) it else previous ?: it.copy(present = false, location = "")
    } else after.interaction.actors
    return after.copy(messages = after.messages.dropLast(1) + message.copy(storyRecord = event),
        interaction = after.interaction.copy(actors = safeActors))
}

internal const val STORY_SCENE_RECORD = "worldline-scene-record"

internal fun Conversation.recordStoryScene(updateUserPosition: Boolean = true): Conversation {
    val recorded = if (updateUserPosition) recordWorldlineScene() else this
    if (temporary || !worldline.strictEnabled || mode != "story") return recorded
    val savedAt = if (updateUserPosition) recorded.sceneConfirmedAt else System.currentTimeMillis()
    val record = StoryRecord("confirmed", "", "", scene.event, witnesses = storyWitnesses(this),
        resolvedAt = savedAt, scene = scene)
    return recorded.copy(messages = messages + ChatMessage(
        text = scene.location, mine = false, time = savedAt, status = "context",
        mode = "story", detail = STORY_SCENE_RECORD, storyRecord = record
    ))
}

internal fun storyRecordInstruction(room: Conversation, people: Map<String, String>): String {
    if (!room.worldline.strictEnabled || room.temporary || room.mode != "story") return ""
    val actors = people.filterKeys { it in storyWitnesses(room) || it == RELATIONSHIP_USER }
    return "\n严格世界线可在正文同一 JSON 根对象附加 worldlineUpdate：" +
        "{\"evidence\":\"正文里原样出现的短句\",\"fact\":\"已发生的事实，可空\"," +
        "\"moves\":[{\"actor\":\"人物编号\",\"location\":\"目的地或离开地\",\"time\":\"剧情时间，第1天 09:30 或 2026-01-01 09:30\",\"motion\":\"planned|travelling|arrived|left\",\"origin\":\"有明确出发地才填\",\"evidence\":\"该人物行动原话\"}]," +
        "\"witnesses\":[\"亲历人物编号\"],\"informed\":[\"原文明说被告知的人物编号\"]," +
        "\"relation\":{\"first\":\"编号\",\"second\":\"编号\",\"label\":\"明确的新关系\"}}。" +
        "无变化省略；不替用户行动。计划不占据目的地，出发不等于抵达。精确时间只有正文或既有剧情明确给出才填。" +
        "亲历者只选当时实际在场并知道此事的人，获知者必须在原文明说被告知；两类不要混填。关系仅提交双方明确认可的变化。" +
        "本场人物编号：" + JSONObject(actors) + "。同线可被明确告知的人物：" +
        JSONObject(people.filterKeys { it != RELATIONSHIP_USER }.entries.take(40).associate { it.key to it.value })
}

internal fun parseStoryRecord(data: JSONObject?, body: String, allowed: Set<String>, revision: String, people: Map<String, String> = emptyMap()): StoryRecord? {
    if (data == null) return null
    val evidence = (data.opt("evidence") as? String).orEmpty().trim()
    if (evidence.length !in 4..240 || !body.contains(evidence)) return null
    val fact = (data.opt("fact") as? String).orEmpty().trim().take(300)
    val rawMoves = data.optJSONArray("moves") ?: JSONArray()
    val moves = (0 until minOf(rawMoves.length(), 12)).mapNotNull { index ->
        val item = rawMoves.optJSONObject(index) ?: return@mapNotNull null
        val actor = item.optString("actor")
        if (actor !in allowed || actor == RELATIONSHIP_USER) return@mapNotNull null
        val position = storyPositionFromJson(item) ?: return@mapNotNull null
        val present = item.optBoolean("present", true)
        val typed = item.has("motion")
        val motion = if (typed) StoryMotion.read(item.optString("motion")) ?: return@mapNotNull null
            else if (present) StoryMotion.Arrived else StoryMotion.Left
        val moveEvidence = item.optString("evidence").trim()
        if (typed && (moveEvidence.length !in 4..240 || !body.contains(moveEvidence))) return@mapNotNull null
        val origin = item.optString("origin").trim().take(100)
        if (origin.isNotBlank() && !moveEvidence.contains(origin)) return@mapNotNull null
        val move = StoryMove(actor, position, motion == StoryMotion.Arrived, motion, origin, moveEvidence)
        move.takeIf(::storyMotionProven)
    }.distinct()
    val relation = data.optJSONObject("relation")?.let {
        val first = it.optString("first")
        val second = it.optString("second")
        val label = (it.opt("label") as? String).orEmpty().trim()
        if (first == second || first !in allowed || second !in allowed || label.length !in 1..60) null
        else RoleRelationship(first, second, label, source = "剧情原文 · " + evidence)
    }
    return if (fact.isBlank() && moves.isEmpty() && relation == null) null
    else {
        val witnesses = data.optJSONArray("witnesses")?.let { array ->
            (0 until minOf(array.length(), 60)).map { array.optString(it) }.filterTo(linkedSetOf()) {
                it in allowed && it != RELATIONSHIP_USER
            }
        } ?: (allowed - RELATIONSHIP_USER).takeIf { it.size <= 1 || people.isEmpty() }.orEmpty()
        val informed = data.optJSONArray("informed")?.let { array ->
            (0 until minOf(array.length(), 60)).map { array.optString(it) }.filterTo(linkedSetOf()) { id ->
                id !in witnesses && people[id]?.let { name -> name.isNotBlank() && evidence.contains(name) &&
                    informedStoryEvidence.containsMatchIn(evidence) } == true
            }
        }.orEmpty()
        StoryRecord("proposed", revision, evidence, fact, moves, witnesses, relation, informed = informed)
    }
}
