package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.json.JSONObject

internal fun relationshipUpdateInstruction(people: Map<String, String>): String {
    if (people.size < 2) return ""
    return "\n回复 JSON 增加可空的 relationshipUpdate。只有当本轮用户原话和角色正文共同确认一项新关系，" +
        "才填 {\"first\":\"人物编号\",\"second\":\"人物编号\",\"label\":\"简短的新关系\"," +
        "\"userEvidence\":\"用户本轮原文短句\",\"replyEvidence\":\"正文中原样出现的短句\"}。" +
        "关系可以是亲友、工作、承诺生效或解除等具体变化。用户再次确认已经谈妥的关系（例如“我们现在是搭档了吧”），" +
        "角色也用现在时确认同一关系，属于有效变化；前面有简短的“我同意”时结合它理解。避免把单方提议、猜测、假设、玩笑、" +
        "转述或角色替用户决定的内容当作确认。没有变化填 null。状态要经用户确认，回复不要声称已保存。" +
        "此处人物编号：" + JSONObject(people)
}

internal fun proposedRelationshipUpdate(data: JSONObject?, userText: String, reply: String,
    people: Set<String>, revision: String, existing: List<RoleRelationship>): StoryRecord? {
    val value = data?.optJSONObject("relationshipUpdate") ?: return null
    val first = value.optString("first")
    val second = value.optString("second")
    val label = (value.opt("label") as? String).orEmpty().trim()
    val userEvidence = (value.opt("userEvidence") as? String).orEmpty().trim()
    val replyEvidence = (value.opt("replyEvidence") as? String).orEmpty().trim()
    if (first == second || first !in people || second !in people || label.length !in 1..60 ||
        userEvidence.length !in 2..120 || replyEvidence.length !in 2..120 ||
        !userText.contains(userEvidence) || !reply.contains(replyEvidence)) return null
    val edge = RoleRelationship(first, second, label, source = "用户：$userEvidence\n角色：$replyEvidence")
    if (findRelationship(existing, edge)?.label == label) return null
    return StoryRecord("proposed", revision, replyEvidence, witnesses = people - RELATIONSHIP_USER, relation = edge)
}

// The label is taken from the speaker's words, not a list of predefined relationships.
private val relationAsk = Regex("""(?:你)?(?:愿不愿意|愿意|要不要|想不想|肯不肯|能不能|可不可以)(?:和|跟|与)(?:我|我们)(?:一起)?(?:成为|结为|做|当)(?:一对|一辈子的)?([^？?。！!，,；;：:“”"\n]{1,18}?)(?:吗|么|嘛|好不好|好吗)?(?=[？?。！!，,；;\s]|$)""")
private val relationOffer = Regex("""(?:我们|咱们)(?:就|以后|可以)?(?:一起)?(?:成为|结为|做|当)(?:一对)?([^？?。！!，,；;：:“”"\n]{1,18}?)(?:吧|行吗|好吗|可以吗)(?=[？?。！!，,；;\s]|$)""")
private val relationAccept = Regex("""(?:^|[。！!？，,；;\n]|\[\[next]])\s*((?:我)?(?:也)?(?:愿意|同意|答应(?:你|了)?|接受(?:了|你的提议)?|当然愿意|当然可以|好(?:啊|呀|的)?|我们在一起吧))(?:[。！!？，,；;\s]|$)""")
private val relationHold = Regex("""(?:不愿意|不能答应|不会答应|不答应|不能同意|不接受|不同意|暂时不|还没想好|再想想|还不是|只是在开玩笑|并非真的|只是假设|先别|只是演习|愿意.{0,5}(?:但|但是)|(?:如果|除非|等到|等你).{0,38}(?:我才|才会|我就|就会|就愿意)|开玩笑|假装|台词|照着念|举例|如果说|转述|愿意.{0,8}再(?:说|决定))""")

private val relationshipClaim = Regex("""(?:我们|咱们)(?:从(?:今天|现在)(?:起|开始)?|今后|以后)?(?:就|已经|正式|现在){0,3}(?:成为|结为|是|做)(?:了一对|一对|了)?([^？?。！!，,；;：:“”"\n]{1,18}?)(?:吧|了)?(?=[。！!，,；;\n]|$)""")
private val longerAgreement = Regex("""(?:^|[。！!？，,；;\n])\s*((?:我)?(?:也|当然)?(?:愿意|同意|答应|接受)(?:和|跟|与|这段关系|这个约定|这个提议)|(?:那我们|那就|就这么定了))""")

private val relationshipLabelShape = Regex("""(?:搭档|伙伴|同事|同学|同桌|同僚|同盟|对手|敌对|亲属|邻居|邻里|师徒|夫妻|恋爱关系|兄妹|姐弟|兄弟|姐妹|主从|上下级|好友|闺蜜|伴侣|妻子|丈夫|朋友|情侣|恋人|家人|师生|(?:合伙|监护|代理|创始|联系|推荐)人)$""")

private fun explicitRelationship(text: String): MatchResult? =
    (relationAsk.findAll(text) + relationOffer.findAll(text) + relationshipClaim.findAll(text)).lastOrNull {
        (it.range.first == 0 || text[it.range.first - 1] in "，,。！!？?；;\n ") &&
            relationshipLabelShape.containsMatchIn(it.groupValues[1].trim())
    }

private fun acceptanceEvidence(text: String): String? =
    (relationAccept.find(text) ?: longerAgreement.find(text))?.groupValues?.get(1)?.trim()

internal fun groundedPersonalRelationship(userText: String, reply: String, roleId: String, revision: String,
    existing: List<RoleRelationship>, previousReply: String = ""): StoryRecord? {
    val user = userText.trim()
    val answer = reply.trim().replace("[[next]]", "\n")
    if (user.isBlank() || answer.isBlank() || relationHold.containsMatchIn(user) || relationHold.containsMatchIn(answer)) return null
    val ask = explicitRelationship(user)
    val answerClaim = explicitRelationship(answer)
    val earlierAsk = previousReply.takeUnless(relationHold::containsMatchIn)?.let(::explicitRelationship)
    val userEvidence: String
    val replyEvidence: String
    val label: String
    if (ask != null) {
        label = ask.groupValues[1].trim()
        userEvidence = ask.value.trim()
        replyEvidence = acceptanceEvidence(answer)
            ?: answerClaim?.takeIf { it.groupValues[1].trim() == label }?.value?.trim()
            ?: return null
        if (answerClaim != null && answerClaim.groupValues[1].trim() != label) return null
    } else {
        val proposal = earlierAsk ?: return null
        label = proposal.groupValues[1].trim()
        userEvidence = acceptanceEvidence(user) ?: return null
        replyEvidence = acceptanceEvidence(answer)
            ?: answerClaim?.takeIf { it.groupValues[1].trim() == label }?.value?.trim()
            ?: return null
        if (answerClaim != null && answerClaim.groupValues[1].trim() != label) return null
    }
    if (label.isBlank() || userEvidence.length < 2 || replyEvidence.length < 2) return null
    return proposedRelationshipUpdate(JSONObject().put("relationshipUpdate", JSONObject()
        .put("first", RELATIONSHIP_USER).put("second", roleId).put("label", label)
        .put("userEvidence", userEvidence).put("replyEvidence", replyEvidence)), user, answer,
        setOf(RELATIONSHIP_USER, roleId), revision, existing)
}

private val relationshipCheck = Regex(
    """(?:我们|咱们)(?:俩|两个)?(?:现在|已经|从现在起|从今天起)?(?:就)?(?:是|算是|算|成了)(?:一对)?([^？?。！!，,；;：:“”"\n]{1,25}?)(?:了)?(?:吧|对吧|是吗|了吗|吗|么)(?=[？?。！!\s]|$)"""
)
private val currentRelationshipClaim = Regex(
    """(?:^|[。！!？，,；;\n])\s*((?:那|所以)?(?:我们|咱们)(?:俩|两个)?(?:现在|已经|从现在起|从今天起)?(?:就)?(?:是|已经是|成了|正式成为)(?:一对)?([^？?。！!，,；;：:“”"\n]{1,25}?)(?:了)?)(?=[。！!，,；;\s]|$)"""
)
private val relationshipHypothesis = Regex("""如果|假如|要是|只要|除非|等到|等你|前提|以后再|可以成为""")
private val clarifiesRelationshipMeaning = Regex("""如果(?:您|你)(?:说的|指的|指的是|的意思是)""")

internal fun groundedRelationshipReconfirmation(userText: String, reply: String, roleId: String,
    revision: String, existing: List<RoleRelationship>): StoryRecord? {
    if (relationHold.containsMatchIn(userText) || relationHold.containsMatchIn(reply) ||
        relationshipHypothesis.containsMatchIn(userText)) return null
    val check = relationshipCheck.find(userText) ?: return null
    val label = check.groupValues[1].trim()
    if (!relationshipLabelShape.containsMatchIn(label)) return null
    val statement = currentRelationshipClaim.findAll(reply).lastOrNull() ?: return null
    if (statement.groupValues[2].trim() != label) return null
    val condition = relationshipHypothesis.findAll(reply).toList()
    if (condition.isNotEmpty() && (condition.size != 1 || !clarifiesRelationshipMeaning.containsMatchIn(reply) ||
            condition.single().range.first >= statement.range.first)) return null

    // A restatement shaped by an explanation is useful evidence for review, rather than an automatic edit.
    val data = JSONObject().put("relationshipUpdate", JSONObject().put("first", RELATIONSHIP_USER)
        .put("second", roleId).put("label", label).put("userEvidence", check.value)
        .put("replyEvidence", statement.groupValues[1].trim()))
    return proposedRelationshipUpdate(data, userText, reply, setOf(RELATIONSHIP_USER, roleId), revision, existing)
}

internal fun latestPersonalRelationshipEvidence(role: Conversation, revision: String,
    existing: List<RoleRelationship>, newerThan: Long): Pair<String, StoryRecord>? {
    val messages = role.messages.takeLast(80)
    for (i in messages.indices.reversed()) {
        val message = messages[i]
        if (message.mine || message.status != "complete" ||
            message.time <= newerThan || message.text.isBlank() || message.stickerId.isNotBlank() ||
            message.id.contains("-part-")) continue
        val record = message.storyRecord
        if (record?.relation != null) {
            if (setOf(record.relation.first, record.relation.second) == setOf(role.id, RELATIONSHIP_USER)) {
                return if (record.state == "proposed") message.id to record else null
            }
            continue
        }
        val prompt = messages.subList(0, i).lastOrNull {
            it.mine && it.mode == message.mode && it.status == "complete" &&
                (message.replyToId.isBlank() || message.replyToId == it.id)
        } ?: continue
        val answer = (listOf(message) + messages.drop(i + 1).takeWhile { it.id.startsWith(message.id + "-part-") })
            .joinToString("\n") { it.text }
        val previousReply = messages.takeWhile { it.id != prompt.id }.lastOrNull {
            !it.mine && it.mode == message.mode && it.status == "complete" && it.stickerId.isBlank()
        }?.text.orEmpty()
        val proposal = groundedPersonalRelationship(prompt.text, answer, role.id, revision, existing, previousReply)
            ?: groundedRelationshipReconfirmation(prompt.text, answer, role.id, revision, existing)
            ?: continue
        return message.id to proposal
    }
    return null
}

internal fun selectRelationshipChatNotice(role: Conversation, recovered: () -> Pair<String, StoryRecord>?,
    seen: String?): Pair<String, StoryRecord>? {
    val history = role.messages.asReversed().asSequence().filter { it.mode == role.mode && it.status == "complete" }
        .mapNotNull { message -> message.storyRecord?.takeIf { it.relation != null }?.let { message.id to it } }
    val pending = history.firstOrNull { it.second.state == "proposed" }
        ?: recovered()?.takeIf { candidate -> role.messages.any { it.id == candidate.first && it.mode == role.mode } }
    return pending ?: history.firstOrNull { it.second.state == "confirmed" }?.takeUnless { it.first == seen }
}

internal fun StoryRecord.isRelationshipOnly() = relation != null && moves.isEmpty() && fact.isBlank() && scene == null

internal fun relationshipLinkLabel(label: String): String {
    val clean = label.trim()
    if (clean.isEmpty()) return "未设置"
    val length = clean.codePointCount(0, clean.length)
    return if (length <= 5) clean else clean.substring(0, clean.offsetByCodePoints(0, 4)) + "…"
}

@Composable
internal fun RelationshipUpdateReview(vm: ChatViewModel, owner: String, messageId: String,
    recovered: StoryRecord? = null, close: () -> Unit) {
    val role = vm.conversations.firstOrNull { it.id == owner && it.worldline.id == vm.activeWorldline } ?: return
    val record = (role.messages.firstOrNull { it.id == messageId }?.storyRecord ?: recovered
        ?: vm.personalRelationshipReview(role)?.takeIf { it.first == messageId }?.second)
        ?.takeIf { it.state == "proposed" } ?: return
    val relation = record.relation ?: return
    val people = relationshipNames(vm.rolesInWorldline(role.worldline.id)) + (RELATIONSHIP_USER to vm.userProfile.visibleId)
    val current = if (record.isRelationshipOnly()) vm.relationshipReviewRevision(role.worldline.id, relation)
        else vm.storyReviewRevision(role.worldline.id)
    var reviewed by remember(messageId) { mutableStateOf(current) }
    var notice by remember(messageId) { mutableStateOf("") }
    val previous = findRelationship(vm.roleRelationships, relation)?.label ?: "未设置"
    fun resolve(apply: Boolean) {
        vm.resolveStoryRecord(owner, messageId, record, apply, reviewed) {
            if (it == null) close() else notice = it
        }
    }
    AlertDialog(onDismissRequest = close, title = { Text("确认关系更新") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("${people[relation.first].orEmpty()} ↔ ${people[relation.second].orEmpty()}")
            Text("$previous → ${relation.label}", style = MaterialTheme.typography.titleSmall)
            Text(relation.source, style = MaterialTheme.typography.bodySmall)
            if (reviewed != current) TextButton(onClick = { reviewed = current }) { Text("按当前关系重新核对") }
            if (notice.isNotBlank()) Text(notice, color = MaterialTheme.colorScheme.error)
        }
    }, confirmButton = {
        TextButton(enabled = !vm.busy && reviewed == current, onClick = { resolve(true) }) { Text("更新关系环") }
    }, dismissButton = {
        Row(Modifier.padding(end = 2.dp)) {
            TextButton(onClick = close) { Text("稍后") }
            TextButton(enabled = !vm.busy, onClick = { resolve(false) }) { Text("忽略建议") }
        }
    })
}
