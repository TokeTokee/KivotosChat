package com.mrfeng.kivotoschat

import android.content.Context
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Foreground-only preferences. */
internal data class OnlineOutreachSettings(
    val enabled: Boolean = true,
    val minMinutes: Int = 5,
    val maxMinutes: Int = 15,
    val startHour: Int = 9,
    val endHour: Int = 22,
    val startMinute: Int = 0,
    val endMinute: Int = 0,
    val targetMode: String = "dialogue",
    val focus: String = "",
    val extraParts: Int = 2,
    val eventLimit: Int = 6,
    val eventChance: Int = 50,
    val lifeEvents: Boolean = false,
    val lifeMedia: Boolean = false,
    val lifePython: Boolean = false,
    val dailyLimit: Int = 100
) {
    companion object {
        fun fromLegacy(settings: OutreachSettings) = OnlineOutreachSettings(
            enabled = settings.enabled,
            minMinutes = settings.minMinutes,
            maxMinutes = settings.maxMinutes,
            startHour = settings.startHour,
            endHour = settings.endHour,
            startMinute = settings.startMinute,
            endMinute = settings.endMinute,
            targetMode = settings.targetMode,
            focus = settings.focus,
            extraParts = settings.extraParts,
            eventLimit = settings.eventLimit,
            eventChance = settings.eventChance,
            lifeEvents = settings.lifeEvents,
            lifeMedia = settings.lifeMedia,
            lifePython = settings.lifePython
        )
    }
}

internal fun OnlineOutreachSettings.atIntensity(value:String)=when(value){
    "base"->copy(enabled=false)
    "plus"->copy(minMinutes=30,maxMinutes=60,dailyLimit=8)
    else->this
}

@Composable
internal fun BaseIntensityNotice(close:()->Unit){
    AlertDialog(onDismissRequest=close,title={Text("使用强度 · Base")},
        text={Text("Base 仅回应你的操作。可在「在线陪伴」更改使用强度。")},
        confirmButton={TextButton(onClick=close){Text("知道了")}})
}

internal fun validateOnlineOutreach(settings: OnlineOutreachSettings) {
    require(settings.minMinutes in 1..1440 && settings.maxMinutes in settings.minMinutes..1440) {
        "间隔须为 1–1440 分钟，最大值不能小于最小值。"
    }
    require(settings.startHour in 0..23 && settings.endHour in 0..23 &&
        settings.startMinute in 0..59 && settings.endMinute in 0..59 &&
        settings.startHour * 60 + settings.startMinute != settings.endHour * 60 + settings.endMinute) {
        "请检查允许联系的开始与结束时间，起止不能相同。"
    }
    require(settings.targetMode in outreachTargets) { "请选择有效的主动消息投递模式。" }
    require(settings.dailyLimit in 1..200) { "在线每日上限须为 1–200 次。" }
    require(settings.extraParts in 0..4) { "随机额外段数上限须为 0–4。" }
    require(settings.eventLimit in 1..30) { "每日事件上限须为 1–30 次。" }
    require(settings.eventChance in 0..100) { "事件抽取概率须为 0–100%。" }
    require(settings.focus.length <= 400) { "联系偏好最多400字。" }
}

/** Reading an unmigrated role is side-effect free; its first save makes all preferences independent. */
internal class OnlineOutreachStore(context: Context) {
    private val prefs = context.getSharedPreferences("online-outreach-v1", Context.MODE_PRIVATE)
    private val legacy = OutreachStore(context)

    fun followsDefault(id: String): Boolean = prefs.getBoolean("$id.defaults",
        !prefs.contains("$id.enabled") && !legacy.hasCustomSettings(id))

    fun defaults(): OnlineOutreachSettings = read("defaults")
    fun saveDefaults(settings: OnlineOutreachSettings) = write("defaults", settings)

    fun settings(id: String): OnlineOutreachSettings {
        val stored = if (prefs.contains("$id.enabled")) read(id) else OnlineOutreachSettings.fromLegacy(legacy.storedSettings(id))
        val selected = if (followsDefault(id)) defaults() else stored
        val enabled = prefs.getBoolean("$id.quickEnabled",
            if (prefs.contains("$id.enabled") || legacy.hasCustomSettings(id)) stored.enabled else selected.enabled)
        return selected.copy(enabled = enabled)
    }

    fun setEnabled(id: String, enabled: Boolean) {
        prefs.edit().putBoolean("$id.quickEnabled", enabled).apply()
    }

    fun setFollowsDefault(id: String, follows: Boolean) {
        val current = settings(id)
        if (!follows && !prefs.contains("$id.enabled")) write(id, current)
        prefs.edit().putBoolean("$id.defaults", follows).apply()
    }

    fun freezeLegacy(id: String) {
        if (!prefs.contains("$id.enabled") && !prefs.contains("$id.defaults")) {
            val follows = followsDefault(id)
            if (!follows) write(id, settings(id))
            prefs.edit().putBoolean("$id.defaults", follows).apply()
        }
    }

    private fun read(id: String): OnlineOutreachSettings {
        val defaults = OnlineOutreachSettings()
        return OnlineOutreachSettings(
            enabled = prefs.getBoolean("$id.enabled", defaults.enabled),
            minMinutes = prefs.getInt("$id.min", defaults.minMinutes),
            maxMinutes = prefs.getInt("$id.max", defaults.maxMinutes),
            startHour = prefs.getInt("$id.start", defaults.startHour),
            endHour = prefs.getInt("$id.end", defaults.endHour),
            startMinute = prefs.getInt("$id.startMinute", defaults.startMinute),
            endMinute = prefs.getInt("$id.endMinute", defaults.endMinute),
            targetMode = prefs.getString("$id.targetMode", defaults.targetMode) ?: defaults.targetMode,
            focus = prefs.getString("$id.focus", defaults.focus).orEmpty(),
            extraParts = prefs.getInt("$id.extraParts", defaults.extraParts),
            eventLimit = prefs.getInt("$id.eventLimit", defaults.eventLimit),
            eventChance = prefs.getInt("$id.eventChance", defaults.eventChance),
            lifeEvents = prefs.getBoolean("$id.lifeEvents", defaults.lifeEvents),
            lifeMedia = prefs.getBoolean("$id.lifeMedia", defaults.lifeMedia),
            lifePython = prefs.getBoolean("$id.lifePython", defaults.lifePython),
            dailyLimit = prefs.getInt("$id.dailyLimit", defaults.dailyLimit)
        )
    }

    fun save(id: String, settings: OnlineOutreachSettings) {
        write(id, settings)
        prefs.edit().putBoolean("$id.defaults", false).putBoolean("$id.quickEnabled", settings.enabled).apply()
    }

    private fun write(id: String, settings: OnlineOutreachSettings) {
        validateOnlineOutreach(settings)
        prefs.edit()
            .putBoolean("$id.enabled", settings.enabled)
            .putInt("$id.min", settings.minMinutes)
            .putInt("$id.max", settings.maxMinutes)
            .putInt("$id.start", settings.startHour)
            .putInt("$id.end", settings.endHour)
            .putInt("$id.startMinute", settings.startMinute)
            .putInt("$id.endMinute", settings.endMinute)
            .putString("$id.targetMode", settings.targetMode)
            .putString("$id.focus", settings.focus)
            .putInt("$id.extraParts", settings.extraParts)
            .putInt("$id.eventLimit", settings.eventLimit)
            .putInt("$id.eventChance", settings.eventChance)
            .putBoolean("$id.lifeEvents", settings.lifeEvents)
            .putBoolean("$id.lifeMedia", settings.lifeMedia)
            .putBoolean("$id.lifePython", settings.lifePython)
            .putInt("$id.dailyLimit",settings.dailyLimit)
            .apply()
    }
}

@Composable
internal fun OutreachModeHubDialog(
    roleName: String,
    onlineSummary: String,
    offlineSummary: String,
    onOnline: () -> Unit,
    onOffline: () -> Unit,
    close: () -> Unit
) {
    TaskPage("主动联系", close = close) {
        ToolSection(roleName.ifBlank { "当前角色" }, "分别设置在线与离线时的主动联系") {
            Text("在线指应用在前台；离线指应用在后台，与网络是否连接无关。", style = MaterialTheme.typography.bodySmall)
            AppRow("在线主动联系", onlineSummary, onClick = onOnline)
            AppRow("离线主动联系", offlineSummary, onClick = onOffline)
        }
    }
}

@Composable
internal fun OnlineOutreachDialog(
    settings: OnlineOutreachSettings,
    onDismiss: () -> Unit,
    onSave: (OnlineOutreachSettings) -> Unit,
    defaultEditor: Boolean = false,
    followsDefault: Boolean? = null,
    onFollowChanged: (Boolean) -> Unit = {}
) {
    val intensity=AppPreferences.get(androidx.compose.ui.platform.LocalContext.current).intensity
    if(intensity=="base"){BaseIntensityNotice(onDismiss);return}
    var enabled by remember(settings) { mutableStateOf(settings.enabled) }
    var dailyLimit by remember(settings) { mutableStateOf(settings.dailyLimit.toString()) }
    var min by remember(settings) { mutableStateOf(settings.minMinutes.toString()) }
    var max by remember(settings) { mutableStateOf(settings.maxMinutes.toString()) }
    var start by remember(settings) { mutableStateOf(settings.startHour * 60 + settings.startMinute) }
    var end by remember(settings) { mutableStateOf(settings.endHour * 60 + settings.endMinute) }
    var target by remember(settings) { mutableStateOf(settings.targetMode) }
    var focus by remember(settings) { mutableStateOf(settings.focus) }
    var extra by remember(settings) { mutableStateOf(settings.extraParts.toString()) }
    var events by remember(settings) { mutableStateOf(settings.lifeEvents) }
    var media by remember(settings) { mutableStateOf(settings.lifeMedia) }
    var python by remember(settings) { mutableStateOf(settings.lifePython) }
    var eventLimit by remember(settings) { mutableStateOf(settings.eventLimit.toString()) }
    var chance by remember(settings) { mutableStateOf(settings.eventChance.toString()) }
    var page by remember { mutableStateOf("overview") }
    var error by remember(settings) { mutableStateOf("") }
    val back: () -> Unit = { if (page == "overview") onDismiss() else page = "overview" }
    val title = when (page) {
        "schedule" -> "在线 · 时段与节奏"
        "mode" -> "在线 · 投递模式与话题"
        "events" -> "在线 · 随机生活事件"
        else -> if (defaultEditor) "在线主动默认设置" else "在线主动联系"
    }
    key(page) {
        TaskPage(title, close = back, footer = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
                if (page == "overview") {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text("取消") }
                        Button(modifier = Modifier.weight(1f), onClick = {
                            try {
                                val updated = settings.copy(
                                    enabled = enabled, minMinutes = min.toInt(), maxMinutes = max.toInt(),
                                    startHour = start / 60, endHour = end / 60,
                                    startMinute = start % 60, endMinute = end % 60,
                                    targetMode = target, focus = focus.trim(), extraParts = extra.toInt(),
                                    eventLimit = eventLimit.toInt(), eventChance = chance.toInt(),
                                    lifeEvents = events, lifeMedia = media, lifePython = python,
                                    dailyLimit = dailyLimit.toInt()
                                )
                                validateOnlineOutreach(updated)
                                error = ""
                                onSave(if (followsDefault == true) settings.copy(enabled = enabled) else updated)
                            } catch (e: Exception) {
                                error = if (e is NumberFormatException) "请填写整数。请返回对应分组检查输入。" else e.message ?: "设置无效。"
                            }
                        }) { Text("保存设置") }
                    }
                } else {
                    Text("修改暂存在本页，返回概览后统一保存。", style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = { page = "overview" }, modifier = Modifier.fillMaxWidth()) { Text("返回概览") }
                }
            }
        }) {
            when (page) {
                "overview" -> {
                    ToolSection("在线主动联系", "是否在后台继续运行，可在设置的「在线陪伴」中调整") {
                        if (followsDefault != null) OutreachToggle("使用默认设置", followsDefault, true, onFollowChanged)
                        OutreachToggle(if(defaultEditor) "默认启用在线主动联系" else "启用在线主动联系", enabled, true) { enabled = it }
                        Text("约两成轮次会改为点赞并评论一条可互动的动态，和私聊使用同一份在线额度。", style = MaterialTheme.typography.bodySmall)
                        Text("开启后会自动调用已配置的 API，可能产生费用。", style = MaterialTheme.typography.bodySmall)
                    }
                    ToolSection("联系设置", "子页修改不会立即保存") {
                        AppRow("时段与节奏", enabled = followsDefault != true, detail = if(intensity=="plus")"30～60 分钟 · 每日最多 8 次" else "${contactTimeLabel(start)}–${contactTimeLabel(end)} · $min–$max 分钟") { page = "schedule" }
                        AppRow("投递模式与话题", enabled = followsDefault != true, detail = outreachTargetLabel(target)) { page = "mode" }
                        AppRow("随机生活事件", enabled = followsDefault != true, detail = if (events) "已启用 · 每日 $eventLimit 次 · 抽取概率 $chance%" else "未启用") { page = "events" }
                    }
                }
                "schedule" -> {
                    ToolSection("允许联系的时段", "支持跨午夜，例如 22:00 到次日 08:00；起止不能相同") {
                        ContactTimeRange(start, end, false, { start = it }, { end = it })
                    }
                    if(intensity=="plus")Text("Plus · 每角色间隔 30～60 分钟，每日最多 8 次。")
                    if(intensity=="pro")ToolSection("快捷节奏", "只调整在线联系间隔，返回概览后保存") {
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("克制" to (60 to 180), "自然陪伴" to (30 to 90), "更主动" to (5 to 15)).forEach { (label, interval) ->
                                AssistChip(onClick = {
                                    min = interval.first.toString()
                                    max = interval.second.toString()
                                }, label = { Text(label) })
                            }
                        }
                    }
                    if(intensity=="pro")ToolSection("基本间隔", "范围 1–1440 分钟，最长间隔不能小于最短间隔") {
                        OutreachNumberField(min, { min = it }, "最短间隔（分钟）", true)
                        OutreachNumberField(max, { max = it }, "最长间隔（分钟）", true)
                        OutreachNumberField(dailyLimit, { dailyLimit = it }, "每日在线尝试上限（1–200）", true)
                    }
                }
                "mode" -> {
                    ToolSection("主动消息发到哪里", "每次只投递一份，不强制切换当前页面") {
                        outreachTargets.forEach { (value, label) ->
                            AppRow(label, detail = if (value == SMART_OUTREACH) "根据近期对话和剧情选择，判断失败时跟随当前" else "",
                                selected = target == value, onClick = { target = value })
                        }
                    }
                    ToolSection("联系偏好") {
                        OutlinedTextField(focus, { focus = it.take(400) }, label = { Text("希望她主动聊什么（选填）") },
                            supportingText = { Text("${focus.length}/400 · 例如：接着聊最近的游戏，关心我提过的计划。") },
                            minLines = 3, modifier = Modifier.fillMaxWidth())
                        Text("角色会承接已有话题，也可围绕偏好开启新话题；不会据此自动执行电脑任务。", style = MaterialTheme.typography.bodySmall)
                    }
                }
                "events" -> {
                    ToolSection("随机生活事件", "事件额度只控制随机事件，不限制在线消息次数") {
                        OutreachToggle("启用随机生活事件", events, true) { events = it }
                        OutreachNumberField(eventLimit, { eventLimit = it }, "每日事件上限（1–30）", true)
                        OutreachNumberField(chance, { chance = it }, "每次主动检查抽取概率（0–100%）", true)
                        Text("每轮主动联系自然发送 1–5 条，通常是 1–2 条。", style = MaterialTheme.typography.bodySmall)
                    }
                    ToolSection("素材与制作权限") {
                        OutreachToggle("允许按记忆找图片／视频", media, true) { media = it }
                        OutreachToggle("允许主动制作 Python 小产物", python, true) { python = it }
                        Text("开启即允许发送相关已确认记忆供选题，可能产生模型／检索费用。", style = MaterialTheme.typography.bodySmall)
                        Text("制作沿用会话所选后端；Hermes 编写仍需电脑在线。", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}
