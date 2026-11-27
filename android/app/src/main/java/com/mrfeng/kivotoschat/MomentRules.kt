package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import kotlin.random.Random

internal data class MomentRules(
    val roleMin: Int = 4,
    val roleMax: Int = 8,
    val userMin: Int = 6,
    val userMax: Int = 12,
    val welcomeMin: Int = 6,
    val welcomeMax: Int = 10,
    val welcomeMinutes: Int = 30,
    val randomChance: Int = 20,
    val welcomeEnabled: Boolean = true
) {
    fun numbers() = listOf(roleMin, roleMax, userMin, userMax, welcomeMin, welcomeMax, welcomeMinutes, randomChance)
    fun checked(): MomentRules {
        require(roleMin in 1..50 && roleMax in roleMin..50 && userMin in 1..50 && userMax in userMin..50) {
            "随机评论上限须在 1–50 之间，且最小值不大于最大值。"
        }
        require(welcomeMin in 1..userMax && welcomeMax in welcomeMin..userMax) {
            "新动态目标须在 1 到用户动态上限的最大值之间。"
        }
        require(welcomeMinutes in 1..180 && randomChance in 0..100) { "窗口为 1–180 分钟，概率为 0–100%。" }
        return this
    }

    fun json(): JSONObject = JSONObject().put("values", org.json.JSONArray(numbers())).put("welcome", welcomeEnabled)
}

internal fun momentRulesFromJson(raw: String): MomentRules = runCatching {
    val data = JSONObject(raw)
    val a = data.getJSONArray("values")
    MomentRules(a.getInt(0), a.getInt(1), a.getInt(2), a.getInt(3), a.getInt(4), a.getInt(5),
        a.getInt(6), a.getInt(7), data.optBoolean("welcome", true)).checked()
}.getOrDefault(MomentRules())

internal fun momentRandomReplies(post: RoleMoment) = post.roleComments.count { !it.replyToUser }

internal fun momentReplyCap(post: RoleMoment, user: Boolean, rules: MomentRules): Int {
    if (post.randomReplyCap > 0) return post.randomReplyCap
    val range = if (user) rules.userMin..rules.userMax else rules.roleMin..rules.roleMax
    return range.first + Math.floorMod(post.id.hashCode(), range.count())
}

internal fun newMomentRules(post: RoleMoment, user: Boolean, rules: MomentRules, random: Random = Random): RoleMoment {
    val goal = if (user && rules.welcomeEnabled) random.nextInt(rules.welcomeMin, rules.welcomeMax + 1) else 0
    val range = if (user) maxOf(rules.userMin, goal)..rules.userMax else rules.roleMin..rules.roleMax
    return post.copy(randomReplyCap = random.nextInt(range.first, range.last + 1), welcomeGoal = goal,
        welcomeMinutes = if (goal > 0) rules.welcomeMinutes else 0)
}

internal fun welcomeMomentActors(available: List<Conversation>, post: RoleMoment): List<Conversation> {
    val counts = post.roleComments.filterNot { it.replyToUser }.groupingBy { it.roleId }.eachCount()
    val fewest = available.minOfOrNull { counts[it.id] ?: 0 } ?: return emptyList()
    return available.filter { (counts[it.id] ?: 0) == fewest }
}

internal fun welcomeMomentDue(post: RoleMoment, now: Long, rules: MomentRules): Boolean {
    val count = momentRandomReplies(post)
    val window = post.welcomeMinutes * 60_000L
    val age = now - post.time
    return !desktopSchedulesRole(post.id) && rules.welcomeEnabled && post.welcomeGoal > count && count < momentReplyCap(post, true, rules) &&
        age in (window * (count + 1) / (post.welcomeGoal + 2)) until window
}

@Composable
internal fun MomentRulesPage(initial: MomentRules, save: (MomentRules) -> Unit, close: () -> Unit) {
    var input by rememberSaveable { mutableStateOf(ArrayList(initial.numbers().map(Int::toString))) }
    var welcome by rememberSaveable { mutableStateOf(initial.welcomeEnabled) }
    var error by rememberSaveable { mutableStateOf("") }
    TaskPage("动态设置", close, footer = {
        Button(onClick = {
            val n = input.map { it.toIntOrNull() ?: -1 }
            try { save(MomentRules(n[0],n[1],n[2],n[3],n[4],n[5],n[6],n[7],welcome).checked()); close() }
            catch (e: IllegalArgumentException) { error = e.message.orEmpty() }
        }, modifier = Modifier.fillMaxWidth()) { Text("保存设置") }
    }) {
        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
        Text("随机角色评论上限", style = MaterialTheme.typography.titleMedium)
        Text("每条新动态随机抽取一个上限。用户评论和角色对用户的直接回复不计入。")
        val labels = listOf("角色动态最小上限", "角色动态最大上限", "用户动态最小上限", "用户动态最大上限",
            "新动态最少评论目标", "新动态最多评论目标", "优先互动窗口（分钟）", "普通互动抽中概率（%）")
        labels.forEachIndexed { index, label ->
            if (index == 4) {
                HorizontalDivider()
                OutreachToggle("优先互动新发布的用户动态", welcome, true) { welcome = it }
                Text("仅在当前世界线有可用的在线角色时尝试。优先邀请还没评论的角色；人数少时轮流补充。")
            }
            OutlinedTextField(input[index], { value ->
                input = ArrayList(input).apply { this[index] = value.filter { it in '0'..'9' }.take(3) }
            }, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        }
    }
}
