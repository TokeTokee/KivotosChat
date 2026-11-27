package com.mrfeng.kivotoschat

import java.time.LocalDate

internal enum class StoryMotion(val key: String, val label: String) {
    Planned("planned", "计划"), Travelling("travelling", "在途"), Arrived("arrived", "在场"), Left("left", "已离开");

    companion object {
        fun read(key: String) = entries.firstOrNull { it.key == key }
    }
}

private data class FictionalMinute(val calendar: String, val minute: Long)

private val fictionalClock = Regex("""^(?:(\d{4}-\d{2}-\d{2})[ T]|第\s*(\d{1,4})\s*天\s*)?(\d{1,2})[:：](\d{2})$""")

private fun fictionalMinute(label: String): FictionalMinute? {
    val match = fictionalClock.matchEntire(label.trim()) ?: return null
    val (date, day, hour, minute) = match.destructured
    val h = hour.toInt()
    val m = minute.toInt()
    if (h !in 0..23 || m !in 0..59) return null
    val (calendar, start) = when {
        date.isNotBlank() -> "date" to (runCatching { LocalDate.parse(date).toEpochDay() }.getOrNull() ?: return null)
        day.isNotBlank() -> "day" to day.toLong()
        else -> "clock" to 0L
    }
    return FictionalMinute(calendar, start * 1440 + h * 60 + m)
}

internal fun compareFictionalTime(first: String, second: String): Int? {
    val a = fictionalMinute(first)
    val b = fictionalMinute(second)
    if (a != null && b != null && a.calendar == b.calendar) return a.minute.compareTo(b.minute)
    return 0.takeIf { first.isNotBlank() && first.trim() == second.trim() }
}

private val journeyEvidence = Regex("""从.{1,30}(?:来到|抵达|到了|赶到|返回|前往|出发|走进)|离开|出发|赶往|去往|在路上|朝.{1,30}(?:走去|赶去)|转场|次日|第二天|过了.{1,12}后|随后.{0,10}(?:来到|抵达)""")
private val planEvidence = Regex("""计划|打算|准备|等会|一会儿|晚点|明天|要去|约好|想去|考虑|预计|将去""")
private val leftEvidence = Regex("""离开|走了|退出|告别|道别|起身走|退场""")
private val travellingEvidence = Regex("""已经出发|正在|正往|前往|赶往|走向|朝|路上|动身|出发了|启程""")
private val arrivedEvidence = Regex("""到了|来到|抵达|走进|赶到|进入|回到|在|已到""")
private val speculativeEvidence = Regex("""如果|假如|要是|想象|回想|假设|[？?]""")
internal val informedStoryEvidence = Regex("""告诉|告知|听说|转述|知会|通知|透露|说给|把.{1,30}说给""")

internal fun storyMotionProven(move: StoryMove): Boolean {
    val source = move.evidence
    if (source.isBlank()) return true // Records created before motion details were stored.
    if (speculativeEvidence.containsMatchIn(source) || !source.contains(move.position.location)) return false
    return when (move.motion) {
        StoryMotion.Planned -> planEvidence.containsMatchIn(source)
        StoryMotion.Travelling -> !planEvidence.containsMatchIn(source) && travellingEvidence.containsMatchIn(source)
        StoryMotion.Arrived -> !planEvidence.containsMatchIn(source) && arrivedEvidence.containsMatchIn(source)
        StoryMotion.Left -> !planEvidence.containsMatchIn(source) && leftEvidence.containsMatchIn(source)
    }
}

internal fun storyMoveIssue(previous: StoryMove?, move: StoryMove, actorName: String): String? {
    if (!storyMotionProven(move)) return "「$actorName」的位置变化缺少对应原文，请补清楚行动再保存。"
    if (previous == null || move.motion == StoryMotion.Planned) return null
    val before = previous.position
    val after = move.position
    val order = compareFictionalTime(after.time, before.time)
    val samePlace = sameStoryPlace(before.location, after.location)
    if (order != null && order < 0) return "「$actorName」已有更晚的剧情记录（${before.time}）。可从较早节点新建分支。"
    if (move.motion == StoryMotion.Left && previous.motion == StoryMotion.Arrived && !samePlace)
        return "「$actorName」目前在「${before.location}」，请先写明到达「${after.location}」的经过。"
    if (move.origin.isNotBlank() && previous.motion in setOf(StoryMotion.Arrived, StoryMotion.Left) &&
        !sameStoryPlace(before.location, move.origin))
        return "「$actorName」记录的位置是「${before.location}」，与本次出发地「${move.origin}」冲突。"
    if (move.motion == StoryMotion.Arrived && previous.motion in setOf(StoryMotion.Arrived, StoryMotion.Left) &&
        !samePlace && order == 0)
        return "「$actorName」在同一剧情时间已位于「${before.location}」，不能同时在「${after.location}」。"
    if (move.motion == StoryMotion.Arrived && previous.motion == StoryMotion.Arrived && !samePlace) {
        if (move.evidence.isBlank() || !journeyEvidence.containsMatchIn(move.evidence))
            return "「$actorName」上次在「${before.location}」。请写清楚转场，或先确认前往「${after.location}」。"
    }
    if (move.motion == StoryMotion.Arrived && previous.motion == StoryMotion.Travelling && !samePlace &&
        (move.evidence.isBlank() || !journeyEvidence.containsMatchIn(move.evidence)))
        return "「$actorName」正前往「${before.location}」。请写清改变目的地的经过。"
    return null
}

internal fun storyMovesIssue(record: StoryRecord?, rows: List<Conversation>, line: String): String? {
    if (record == null || record.moves.isEmpty()) return null
    val sameLine = rows.filter { it.worldline.id == line && !it.temporary }
    val names = storyPeople(sameLine)
    val current = storyMap(storyTimeline(sameLine, line)).toMutableMap()
    for (move in record.moves) {
        val issue = storyMoveIssue(current[move.actor], move, names[move.actor] ?: move.actor)
        if (issue != null) return issue
        if (move.motion != StoryMotion.Planned) current[move.actor] = move
    }
    return null
}

private val leadingStoryClock = Regex("""^(?:(?:剧情)?时间[：:]\s*)?((?:\d{4}-\d{2}-\d{2}[ T]|第\s*\d{1,4}\s*天\s*)?\d{1,2}[:：]\d{2})(?:[，,：:]\s*|$)""")

private val narrationSplit = Regex("[。！；\\n]")

private val localStoryMotion = listOf(
    StoryMotion.Planned to Regex("""^(?:计划|打算|准备|想|预计)(?:要)?(?:去往|前往|去)"""),
    StoryMotion.Travelling to Regex("""^(?:已经|刚刚|正在|正)?(?:出发前往|出发去|前往|赶往|去往)"""),
    StoryMotion.Left to Regex("""^(?:已经|刚刚|刚)?离开(?:了)?(?!.*(?:到了|抵达|来到|走进))""")
)

internal fun storyNamedMoves(room: Conversation, rows: List<Conversation>, body: String): List<StoryMove> {
    val explicit = strictActiveScene(rows, room.worldline.id)?.stamp?.present.orEmpty()
    val relevant = storyWitnesses(room) + explicit
    val people = storyPeople(inWorldline(rows, room)).filterKeys { it in relevant && it != RELATIONSHIP_USER }
    val uniqueNames = people.entries.groupBy { it.value }.filterValues { it.size == 1 }.values.map { it.single() }
        .sortedByDescending { it.value.length }
    if (uniqueNames.isEmpty()) return emptyList()
    val known = storyMap(storyTimeline(rows, room.worldline.id)).values.map { it.position.location }
    var time = room.scene.time.takeIf { fictionalMinute(it) != null }.orEmpty()
    return body.split(narrationSplit).mapNotNull { raw ->
        val line = raw.trim()
        val timestamp = leadingStoryClock.find(line)?.takeIf { fictionalMinute(it.groupValues[1]) != null }
        if (timestamp != null) time = timestamp.groupValues[1]
        val evidence = if (timestamp == null) line else line.substring(timestamp.range.last + 1).trim()
        if (evidence.length > 240 || evidence.isBlank() || speculativeEvidence.containsMatchIn(evidence)) return@mapNotNull null
        val speaker = uniqueNames.firstOrNull { evidence.startsWith(it.value) } ?: return@mapNotNull null
        val rest = evidence.removePrefix(speaker.value).trimStart()
        val status = localStoryMotion.firstNotNullOfOrNull { (motion, prefix) ->
            prefix.find(rest)?.let { motion to rest.substring(it.range.last + 1) }
        }
        val arrival = storyArrival(if (status == null) "我$rest" else "我到了${status.second}", known) ?: return@mapNotNull null
        val motion = status?.first ?: StoryMotion.Arrived
        StoryMove(speaker.key, arrival.position.copy(time = time), motion == StoryMotion.Arrived,
            motion, arrival.origin, evidence).takeIf(::storyMotionProven)
    }.distinct()
}

internal fun strictStoryRecord(data: org.json.JSONObject?, room: Conversation, rows: List<Conversation>,
    body: String, revision: String): StoryRecord? {
    val people = storyPeople(inWorldline(rows, room))
    val active = strictActiveScene(rows, room.worldline.id)?.stamp?.present.orEmpty()
    val allowed = ((storyWitnesses(room) + active).intersect(people.keys) + RELATIONSHIP_USER)
    val structured = parseStoryRecord(data, body, allowed, revision, people)?.let { record ->
        record.copy(witnesses = record.witnesses.takeIf { active.isEmpty() } ?: record.witnesses.intersect(active),
            moves = record.moves.map { move ->
            val time = move.position.time
            if (time.isBlank() || body.contains(time) || room.scene.time == time) move
            else move.copy(position = move.position.copy(time = ""))
        })
    }
    val local = storyNamedMoves(room, rows, body)
    // An arrival visibly narrated by name is still checked even if the model omits structured data.
    val combined = (structured?.moves.orEmpty() + local.filterNot { move ->
        structured?.moves.orEmpty().any { it.actor == move.actor && it.motion == move.motion &&
            sameStoryPlace(it.position.location, move.position.location) }
    }).sortedBy { move -> body.indexOf(move.evidence.ifBlank { structured?.evidence.orEmpty() }) }.take(12)
    if (structured != null) return structured.copy(moves = combined)
    return if (combined.isEmpty()) null else StoryRecord("proposed", revision, combined.first().evidence,
        moves = combined, witnesses = active.ifEmpty { allowed - RELATIONSHIP_USER })
}
