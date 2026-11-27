package com.mrfeng.kivotoschat

import kotlin.random.Random

/** A draw belongs to a turn, not to an individual bubble or a quota unit. */
internal fun messageBurstSize(roll: Int = Random.nextInt(100)): Int {
    require(roll in 0..99)
    return when (roll) {
        in 0..41 -> 1
        in 42..74 -> 2
        in 75..89 -> 3
        in 90..97 -> 4
        else -> 5
    }
}

internal fun messageBurstGuidance(target: Int): String =
    "\n本轮目标为 $target 条连续消息，由同一角色一次写完。用 [[next]] 分隔，每条像手机里单独发出的一句或一小段，" +
        "可用于先回应、再补一句、追问或换轻话题。不要机械拆句、重复意思、编造内容或强行凑数。只有一句自然时可以少发。" +
        "分隔符只放在正文中，不加编号或分段计划。\n"

private val burstPlan = Regex("\\[\\[plan:.*?]]", RegexOption.DOT_MATCHES_ALL)
private val burstMake = Regex("\\[\\[make:.*?]]", RegexOption.DOT_MATCHES_ALL)
private val validBurstMake = Regex("\\[\\[make:([^\\]]{1,1600})]]")
private val splitBurstPlain = Regex("\\r?\\n+|(?<=[。！？])(?=[^。！？’”」』）)\\]】\\s])")

internal fun splitMessageBurst(raw: String, target: Int, allowMake: Boolean = false,
    splitPlain: Boolean = true): Pair<List<String>, String> {
    val limit = target.coerceIn(1, 5)
    val goal = if (allowMake) validBurstMake.find(raw)?.groupValues?.get(1)?.trim().orEmpty() else ""
    val body = burstMake.replace(burstPlan.replace(raw, ""), "").trim()
    val fixedFormat = body.contains("```") || body.contains("~~~") ||
        Regex("(?m)^\\s*(?:[-*+] |\\d+[.)] |\\|)").containsMatchIn(body)
    val parts = when {
        fixedFormat -> listOf(body.replace("[[next]]", "\n\n"))
        body.contains("[[next]]") -> body.split("[[next]]")
        splitPlain && limit > 1 -> body.split(splitBurstPlain)
        else -> listOf(body)
    }.map(String::trim).filter(String::isNotEmpty).ifEmpty {
        if (goal.isNotEmpty()) listOf("准备制作一个小产物，完成后给你看。") else emptyList()
    }
    return (if (parts.size > limit) parts.take(limit - 1) +
        parts.drop(limit - 1).joinToString("\n\n") else parts) to goal
}

internal fun cloudMessageBurst(raw: String, extra: Int): Pair<List<String>, String> =
    if (burstPlan.find(raw)?.value?.contains("\"delivery\":\"burst-v1\"") == true)
        splitMessageBurst(raw, 5, allowMake = true, splitPlain = false)
    else phoneLifeReply(raw, extra)

internal fun messageTypingDelay(text: String): Long {
    val body = text.trim()
    val length = body.codePointCount(0, body.length)
    return (450L + length * 36L).coerceAtMost(5600L)
}

internal suspend fun awaitMessageBubble(text: String, control: ReplyControl) {
    var remaining = messageTypingDelay(text)
    while (remaining > 0) {
        control.checkStopped()
        val step = minOf(remaining, 80L)
        kotlinx.coroutines.delay(step)
        remaining -= step
    }
    control.checkStopped()
}

internal fun appendBurstMaterial(parts: List<String>, material: String): List<String> {
    if (material.isBlank()) return parts
    if (parts.isEmpty()) return listOf(material)
    return parts.dropLast(1) + (parts.last() + "\n\n" + material)
}
