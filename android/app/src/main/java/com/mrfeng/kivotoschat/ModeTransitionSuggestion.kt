package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.json.JSONObject

internal data class ModeTransitionSuggestion(val target: String, val reason: String, val evidence: String) {
    fun json(): JSONObject = JSONObject().put("target", target).put("reason", reason).put("evidence", evidence)
}

internal fun readModeTransition(value: JSONObject?, source: String): ModeTransitionSuggestion? {
    if (value == null) return null
    val expected = when (source) {
        "dialogue" -> "story"
        "story" -> "dialogue"
        else -> return null
    }
    val reason = (value.opt("reason") as? String).orEmpty().trim()
    val evidence = (value.opt("evidence") as? String).orEmpty().trim()
    if (value.opt("target") != expected || reason.length !in 4..120 || evidence.length !in 4..120) return null
    return ModeTransitionSuggestion(expected, reason, evidence)
}

internal fun modeTransitionProposal(data: JSONObject?, source: String, vararg texts: String): ModeTransitionSuggestion? =
    readModeTransition(data?.optJSONObject("modeSuggestion"), source)?.takeIf { suggestion ->
        texts.any { it.contains(suggestion.evidence) } &&
            (source != "story" || storyReturnsToPhone(suggestion, *texts))
    }

internal fun modeTransitionInstruction(source: String): String =
    "\n可选字段 modeSuggestion 默认 null。只在本轮有具体理由切换模式时填 " +
        "{\"target\":\"" + (if (source == "dialogue") "story" else "dialogue") +
        "\",\"reason\":\"一句简短的切换理由\",\"evidence\":\"本轮用户消息或实际回复中的原文短句\"}。" +
        modeTransitionCriteria(source) +
        "只推荐，由用户决定，不在角色正文中加提示或替用户完成行动。"

private val burstSuffix = Regex("-part-\\d+$")

internal fun latestModeReply(role: Conversation): ChatMessage? =
    role.messages.asReversed().firstOrNull {
        it.mode == role.mode && it.status == "complete" && !it.taskPending &&
            it.text.isNotBlank() && it.stickerId.isBlank() && !burstSuffix.containsMatchIn(it.id)
    }?.takeUnless { it.mine }

internal fun recentModeTransition(role: Conversation): ChatMessage? =
    latestModeReply(role)?.takeIf { message ->
        val suggestion = message.modeSuggestion ?: return@takeIf false
        if (role.mode != "story") return@takeIf true
        val previousUser = if (message.replyToId.isNotBlank())
            role.messages.firstOrNull { it.id == message.replyToId && it.mine && it.mode == "story" && it.status == "complete" }
        else null
        storyReturnsToPhone(suggestion, previousUser?.text.orEmpty(), message.text)
    }

@Composable
internal fun ModeTransitionCard(suggestion: ModeTransitionSuggestion, canOpen: Boolean, open: () -> Unit, dismiss: () -> Unit) {
    val label = if (suggestion.target == "story") "进入剧情" else "切回手机对话"
    OutlinedCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Column(Modifier.padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 2.dp)) {
            Text("建议" + label, style = MaterialTheme.typography.titleSmall)
            Text(suggestion.reason, style = MaterialTheme.typography.bodySmall)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = dismiss) { Text("关闭") }
                TextButton(onClick = open, enabled = canOpen) { Text(label) }
            }
        }
    }
}

@Composable
internal fun ModeContinuityDialog(vm: ChatViewModel, close: () -> Unit) {
    AlertDialog(onDismissRequest = close, title = { Text("对话与剧情联动") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ModeContinuitySwitch("AI 建议切换模式", "建议在手机发消息和线下互动之间切换，由你决定是否跳转。",
                vm.modeSuggestionsEnabled, vm::setModeSuggestions)
            ModeContinuitySwitch("推进剧情参考对话", "开启后按时间参考手机消息和线下剧情。关闭后只读剧情记录。",
                vm.linkedStoryHistory, vm::setLinkedStoryHistory)
        }
    }, confirmButton = { TextButton(onClick = close) { Text("完成") } })
}

@Composable
private fun ModeContinuitySwitch(title: String, help: String, enabled: Boolean, change: (Boolean) -> Unit) {
    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(help, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = enabled, onCheckedChange = change, modifier = Modifier.semantics { contentDescription = title })
    }
}
