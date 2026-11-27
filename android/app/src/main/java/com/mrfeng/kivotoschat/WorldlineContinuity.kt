package com.mrfeng.kivotoschat

import org.json.JSONObject

internal data class StoryPosition(val location: String, val time: String = "") {
    fun json() = JSONObject().put("location", location).put("time", time)
}

internal fun storyPositionFromJson(value: JSONObject?): StoryPosition? {
    val location = value?.optString("location").orEmpty().trim().take(100)
    return location.takeIf { it.isNotEmpty() }?.let { StoryPosition(it, value?.optString("time").orEmpty().trim().take(100)) }
}

internal fun Conversation.recordWorldlineScene(): Conversation = copy(
    sceneConfirmedAt = System.currentTimeMillis(),
    confirmedScenePosition = scene.location.trim().takeIf(String::isNotBlank)?.let { StoryPosition(it, scene.time.trim()) }
)

internal data class WorldlinePosition(val position: StoryPosition, val conversation: String, val recordedAt: Long)
internal data class StoryArrival(val position: StoryPosition, val hasTransition: Boolean = false, val origin: String = "")
internal data class WorldlineConflict(val current: WorldlinePosition, val arrival: StoryArrival) {
    val wrongDeparture get() = arrival.origin.isNotBlank() && !sameStoryPlace(current.position.location, arrival.origin)
    val timeConflict get() = compareFictionalTime(arrival.position.time, current.position.time)?.let { order ->
        order < 0 || order == 0 && !sameStoryPlace(current.position.location, arrival.position.location)
    } == true
    val needsDraftEdit get() = wrongDeparture || timeConflict
    val draftTransition get() = "我离开" + current.position.location + "，来到" + arrival.position.location + "。"
}

internal fun savedWorldlinePosition(rows: List<Conversation>, lineId: String, excludeMessage: String? = null): WorldlinePosition? {
    val onLine = rows.filter { it.worldline.id == lineId && !it.temporary }
    val saved = onLine.asSequence().filter { it.worldline.id == lineId && !it.temporary }.flatMap { role ->
        val confirmed = role.confirmedScenePosition
            ?.let { WorldlinePosition(it, role.name, role.sceneConfirmedAt) }
        listOfNotNull(confirmed).asSequence() + role.messages.asSequence()
            .filter { it.mine && it.mode == "story" && it.status == "complete" && !it.taskPending && it.id != excludeMessage }
            .mapNotNull { message ->
                message.confirmedStoryPosition?.let { WorldlinePosition(it, role.name, message.time) }
            }
    }.maxByOrNull { it.recordedAt }
    if (saved != null) return saved
    // A newly enabled strict branch may only have old, unannotated story messages.
    if (onLine.none { it.worldline.strictEnabled }) return null
    val known = onLine.map { it.scene.location }
    return onLine.asSequence().flatMap { room ->
        room.messages.asReversed().asSequence().filter {
            it.mine && it.mode == "story" && it.status == "complete" && !it.taskPending && it.id != excludeMessage &&
                it.stickerId.isBlank() && it.attachments.isEmpty()
        }.take(60).mapNotNull { message ->
            storyArrival(message.text, known)?.let { WorldlinePosition(it.position, room.name, message.time) }
        }
    }.maxByOrNull { it.recordedAt }
}

private val locationLine = Regex("""(?m)^[ \t]*(?:地点|场景地点)[：:][ \t]*([^\r\n]{1,100})[ \t]*$""")
private val timeLine = Regex("""(?m)^[ \t]*(?:时间|剧情时间)[：:][ \t]*([^\r\n]{1,100})[ \t]*$""")
private const val STORY_SUBJECT = """(?:我们|我)(?:[ \t]*(?:和|跟|与|同|陪着|带着)[^，,。！？?！\r\n]{1,24}?(?:一起|一同|并肩)?)?"""
private const val STORY_ARRIVAL_VERB = """(?:已经身处|身处|走到了|抵达|到达|来到|走进|进入|迈进|踏进|赶到|回到|走到|去了|到了|到)了?(?!过)"""
private val firstPersonPlace = Regex("""^\s*$STORY_SUBJECT(?:[ \t]*(?:已经|刚刚|此刻|这时|现在|终于|正好|就|也|都)){0,3}[ \t]*(?:$STORY_ARRIVAL_VERB|正在|坐在|站在|待在|身在|在)\s*""")
private val impliedArrival = Regex("""^\s*(?:(?:刚刚|已经|现在|终于)[ \t]*)?(?:$STORY_ARRIVAL_VERB|正在|在)\s*""")
private val fromTo = Regex("""^\s*(?:$STORY_SUBJECT[ \t]*)?从(?!来没|来不|未|没|不)([^，,。！？?\r\n]{1,48}?)$STORY_ARRIVAL_VERB\s*""")
private val leftTo = Regex("""^\s*(?:$STORY_SUBJECT\s*)?离开(?:了)?\s*([^，,。！？?\r\n]{1,48})[，,]\s*(?:$STORY_SUBJECT\s*)?(?:随后|接着)?$STORY_ARRIVAL_VERB\s*""")
private val placeBoundary = Regex("""^(?:了?$|[ \t，,！!。；;]|和|跟|与|陪|吃|看|等|聊|点了|坐下|休息|整理|工作|买了|碰面|里|内)""")
private val namedPlace = Regex("""^([\p{L}\p{N}·]{0,32}?(?:家里|门口|楼上|楼下|码头|天台|阳台|小巷|街区|校门|海边|操场|走廊|[厅店馆室角场站楼层院园区亭阁桥街廊台屋村岛座谷镇]))(?=$|了$|[ \t，,！!。；;]|和|跟|与|陪|吃|看|等|聊|点了|坐下|休息|整理|工作|买了|碰面|里|内)""")
private val quotedPlace = Regex("""^[「『“《]([^」』”》\r\n]{1,100})[」』”》]""")
private val uncertain = Regex("""[？?]|(?:如果|假如|想去|准备去|要不要|打算|要是在|能不能)""")
private val explicitTransition = Regex("""^(?:转场[：:]|(?:过了.{1,12}|.{1,12}之后|.{1,12}小时后|.{1,12}分钟后|次日|第二天|随后|接着)[，,、\s]|(?:我|我们)离开[^。！？\n]+[，,]\s*(?:来到|去了|走进|到达))""")
private val relativeTimes = setOf("现在", "当前", "此刻", "同一时段", "同一时间", "同时")

internal fun storyArrival(text: String, knownLocations: Collection<String>): StoryArrival? {
    val body = text.trim().removePrefix("（").removePrefix("(").removePrefix("*").trimStart()
    val time = timeLine.find(body)?.groupValues?.get(1)?.trim().orEmpty()
    val transition = explicitTransition.find(body)
    val explicit = locationLine.find(body)?.groupValues?.get(1)?.trim()
    if (!explicit.isNullOrBlank() && !uncertain.containsMatchIn(explicit)) {
        return StoryArrival(StoryPosition(explicit, time), transition != null)
    }
    val directRoute = leftTo.find(body) ?: fromTo.find(body)
    val candidate = if (directRoute != null) body else
        transition?.let { body.substring(it.range.last + 1).trimStart().removePrefix("了") } ?: body
    val route = directRoute ?: leftTo.find(candidate) ?: fromTo.find(candidate)
    val start = route ?: firstPersonPlace.find(candidate) ?: impliedArrival.find(candidate)
    val clause = (start?.let { candidate.substring(it.range.last + 1) }
        ?: candidate.takeIf { transition != null }).orEmpty().substringBefore('\n')
        .substringBefore('。').substringBefore('，').substringBefore(',').trim().trimEnd('）', ')', '*')
    if (uncertain.containsMatchIn(clause) || clause.startsWith("和") ||
        clause.startsWith("跟") || clause.startsWith("与")) return null
    val known = knownLocations.asSequence().map(String::trim).filter(String::isNotEmpty).sortedByDescending(String::length)
        .firstOrNull { location -> clause.startsWith(location) && placeBoundary.containsMatchIn(clause.removePrefix(location)) }
    val matched = quotedPlace.find(clause)?.groupValues?.get(1) ?: known ?: namedPlace.find(clause)?.groupValues?.get(1) ?: return null
    return StoryArrival(StoryPosition(matched, time), transition != null || route != null,
        route?.groupValues?.get(1)?.trim()?.removeSurrounding("「", "」").orEmpty())
}

private val vicinity = Regex("""^(?:内|里|里面|门口|入口|出口|附近|旁边|大厅|前台|楼上|楼下|地下[一二三四五0-9]+层|[一二三四五六七八九十0-9]+(?:楼|层))$""")

internal fun sameStoryPlace(a: String, b: String): Boolean {
    val first = a.trim()
    val second = b.trim()
    if (first.isBlank() || second.isBlank()) return false
    if (first == second) return true
    val (base, detail) = if (first.length < second.length) first to second else second to first
    return detail.startsWith(base) && vicinity.matches(detail.removePrefix(base))
}

internal fun worldlineSceneConflict(current: WorldlinePosition?, arrival: StoryArrival): WorldlineConflict? {
    if (current == null) return null
    val conflict = WorldlineConflict(current, arrival)
    if (conflict.needsDraftEdit) return conflict
    if (arrival.hasTransition || sameStoryPlace(current.position.location, arrival.position.location)) return null
    // A loose time label alone is not proof of travel, even if its wording differs.
    return conflict
}

internal fun storyPositionAfter(current: WorldlinePosition?, arrival: StoryArrival): StoryPosition {
    val position = arrival.position
    return if (position.time in relativeTimes || position.time.isBlank() && sameStoryPlace(current?.position?.location.orEmpty(), position.location)) {
        position.copy(time = current?.position?.time.orEmpty())
    } else position
}

internal fun worldlineStoryReference(conversation: Conversation, rows: List<Conversation>,cast:Set<String>?=null): String {
    if (conversation.temporary) return ""
    if(conversation.mode!="story" || !conversation.worldline.strictEnabled){
        val facts=knownStageFacts(conversation,rows).filter{event->val r=event.item.message.storyRecord;cast==null || cast.isNotEmpty() && r!=null && (r.witnesses+r.informed).containsAll(cast)}.takeLast(8)
        return if(facts.isEmpty()) "" else facts.joinToString("\n",prefix="\n已确认的演出经历：\n",postfix="\n"){it.label+" · "+it.fact}
    }
    val currentOwners = rows.filterNot { it.id == conversation.id } + conversation
    val current = savedWorldlinePosition(currentOwners, conversation.worldline.id)
    if (current == null && storyTimeline(currentOwners, conversation.worldline.id).isEmpty()) return ""
    val scene = strictActiveScene(currentOwners, conversation.worldline.id, current)
    return current?.storyReference().orEmpty() + strictActorReference(conversation, currentOwners) +
        storyLedgerReference(conversation, currentOwners,cast) + scene?.let {
            strictSceneRosterReference(conversation, currentOwners, it)
        }.orEmpty()
}

private fun WorldlinePosition.storyReference() =
    "\n本世界线用户当前已确认的剧情地点：" + position.location +
        position.time.takeIf(String::isNotBlank)?.let { "，剧情时间：$it" }.orEmpty() +
        "。这是本线共用的用户位置，不代表本会话的其他角色也在那里或知道此前发生的事。" +
        "较早的会话场景若在其他地点，只是过去的场景。以此地点为准，直到用户亲自写出并确认新的转场。" +
        "不要让用户瞬移、声称已到达未确认地点，不要让不在场的角色突然面对面出现；可写角色自己的合规行动或留出过渡。" +
        "手机里的邀请、行程计划和角色自己的到达报告都不改变用户位置。\n"

private fun strictActorReference(room: Conversation, rows: List<Conversation>): String {
    val actors = storyPeople(inWorldline(rows, room))
    val positions = storyMap(storyTimeline(rows, room.worldline.id)).filterKeys {
        it != RELATIONSHIP_USER && it in storyWitnesses(room) && it in actors
    }.entries.toList().takeLast(12)
    if (positions.isEmpty()) return ""
    return "\n供叙述者核对的本次相关人物位置，不代表角色互相知道位置或事件：" + positions.joinToString("；") { (id, move) ->
        val movement = when (move.motion) {
            StoryMotion.Arrived -> "在${move.position.location}"
            StoryMotion.Left -> "已离开${move.position.location}"
            StoryMotion.Travelling -> "正前往${move.position.location}"
            StoryMotion.Planned -> "计划去${move.position.location}"
        }
        actors[id].orEmpty() + movement + move.position.time.takeIf(String::isNotBlank)?.let { "（$it）" }.orEmpty()
    } + "。到达新地点之前写出过渡；场外人物不突然入场。\n"
}

internal fun strictSceneSuggestion(proposal: SceneProposal, current: WorldlinePosition?): SceneProposal? {
    if (current == null || proposal.next.location == proposal.base.location ||
        sameStoryPlace(current.position.location, proposal.next.location)) return proposal
    // Metadata alone cannot move the user. Keep any independent event, goal or time suggestion.
    val next = proposal.next.copy(location = proposal.base.location)
    return proposal.copy(next = next).takeIf { next != proposal.base }
}

internal class StrictStoryViolation(message: String) : IllegalStateException(message)

private val narratorUser = Regex("""^(?:(?:此刻|这时|此时|转眼间|现在)[，, ]*)?(?:你们|你|老师|用户)(?:[ \t]*(?:和|跟|与|同)[^，,。！？\r\n]{1,20}?(?:一起|一同|并肩)?(?=(?:已经|到|抵达|进入|走|踏|迈|赶|回|在|来)))?""")
private val narratorJoint = Regex("""^(?:两人|二人|你和她|你和他|你和对方|她和你|他和你|你们俩)(?=(?:已经|一起|一同|现在|随后|最终|从|离开|到|抵达|进入|走|踏|迈|赶|回|在|来))""")
private val narratorTime = Regex("""^(?:此刻|这时|此时|转眼间|随后|接着|于是|终于|不久后|片刻之后|第二天|次日)[，, ]*""")

internal fun strictStoryViolation(room: Conversation, current: WorldlinePosition?, body: String,
    known: Collection<String> = emptyList(), allowSceneHeader: Boolean = true): String? {
    if (!room.worldline.strictEnabled || room.temporary || room.mode != "story" || current == null) return null
    val places = known + current.position.location
    var quoted = false
    val narration = buildString(body.length) {
        body.forEach { c ->
            when (c) {
                '“', '「', '『', '‘' -> { quoted = true; append(' ') }
                '”', '」', '』', '’' -> { quoted = false; append(' ') }
                '"' -> { quoted = !quoted; append(' ') }
                else -> if (!quoted) append(c)
            }
        }
    }
    val position = narration.split('。', '！', '？', '\n', '；').asSequence().map(String::trim).mapNotNull { clause ->
        if (allowSceneHeader && locationLine.matches(clause)) return@mapNotNull storyArrival(clause, places)?.position
        val start = clause.replaceFirst(narratorTime, "")
        val joint = narratorJoint.find(start)
        val subject = joint ?: narratorUser.find(start) ?: return@mapNotNull null
        val move = "我" + start.substring(subject.range.last + 1).replaceFirst(narratorTime, "").removePrefix("一起").removePrefix("一同")
        storyArrival(move, places)?.position
    }.firstOrNull { !sameStoryPlace(current.position.location, it.location) }
    return position?.let { "严格世界线中，用户仍在「${current.position.location}」。这段把用户写到了「${it.location}」，未加入剧情。请先在剧情中确认转场。" }
}

internal data class PendingWorldlineConflict(
    val owner: String,
    val text: String,
    val stickerId: String,
    val recognize: Boolean,
    val attachments: List<ChatAttachment>,
    val quoteId: String,
    val conflict: WorldlineConflict,
    val sceneChange: StrictSceneChange? = null,
    val advancing: Boolean = false
)
