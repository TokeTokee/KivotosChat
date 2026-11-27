package com.mrfeng.kivotoschat

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import kotlin.random.Random

internal data class OutreachSettings(val enabled: Boolean = true, val minMinutes: Int = 30,
    val maxMinutes: Int = 90, val startHour: Int = 9, val endHour: Int = 22, val dailyLimit: Int = 12, val background: Boolean = false,
    val maxUnanswered: Int = 2, val focus: String = "", val targetMode:String = "dialogue", val startMinute:Int=0, val endMinute:Int=0, val extraParts:Int=2, val eventLimit:Int=6, val eventChance:Int=50, val lifeEvents:Boolean=false, val lifeMedia:Boolean=false, val lifePython:Boolean=false)

internal fun validateOutreach(s: OutreachSettings) {
    require(s.minMinutes in 1..1440 && s.maxMinutes in s.minMinutes..1440) { "间隔须为 1–1440 分钟，最大值不能小于最小值。" }
    require(s.startHour in 0..23 && s.endHour in 0..23 && s.startMinute in 0..59 && s.endMinute in 0..59 && s.startHour*60+s.startMinute != s.endHour*60+s.endMinute) { "请检查允许联系的开始与结束时间，起止不能相同。" }
    require(s.dailyLimit in 1..100) { "每日上限须为 1–100 次。" }
    require(s.maxUnanswered in 1..10) { "未回复上限须为 1–10 条。" }
    require(s.targetMode in outreachTargets) { "请选择有效的主动消息投递模式。" }
    require(s.extraParts in 0..4 && s.eventLimit in 1..30 && s.eventChance in 0..100)
    require(s.focus.length <= 400) { "联系偏好最多400字。" }
}
internal fun inContactWindow(hour: Int, start: Int, end: Int): Boolean =
    if (start < end) hour >= start && hour < end else hour >= start || hour < end

internal fun keepsOutreachSchedule(previous: OutreachSettings, next: OutreachSettings): Boolean =
    previous.enabled && next.enabled && previous.minMinutes == next.minMinutes &&
        previous.maxMinutes == next.maxMinutes && previous.targetMode == next.targetMode

internal fun outreachIsDue(s: OutreachSettings, fromBackground: Boolean, hour: Int, now: Long,
    nextAt: Long, attempts: Int, lastTime: Long?, awaitingReply: Boolean, previousProactive: Boolean, hasDraft: Boolean, minute:Int=0): Boolean {
    if (!s.enabled || (fromBackground && !s.background)) return false
    if (!outreachWindow(s,hour,minute) || attempts >= s.dailyLimit || now < nextAt) return false
    if (awaitingReply || previousProactive || hasDraft) return false
    return lastTime == null || now - lastTime >= s.minMinutes * 60000L
}

internal class OutreachStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = context.getSharedPreferences("outreach-v1", Context.MODE_PRIVATE)
    private val defaults = OutreachSettings()
    fun hasCustomSettings(id: String) = prefs.contains("$id.enabled") && !followsDefault(id)
    fun followsDefault(id: String) = prefs.getBoolean("$id.defaults", !prefs.contains("$id.enabled"))
    fun globalDefaults() = storedSettings("defaults")
    fun saveDefaults(value: OutreachSettings) = write("defaults", value)

    fun settings(id: String): OutreachSettings {
        val stored = storedSettings(id)
        val selected = if (followsDefault(id)) globalDefaults() else stored
        val enabled = prefs.getBoolean("$id.quickEnabled", if (prefs.contains("$id.enabled")) stored.enabled else selected.enabled)
        return selected.copy(enabled = enabled,
            background = prefs.getBoolean("$id.quickBackground", selected.background))
    }

    fun setEnabled(id: String, enabled: Boolean, allowBackground: Boolean? = null) {
        val edit = prefs.edit().putBoolean("$id.quickEnabled", enabled)
        if (allowBackground != null) edit.putBoolean("$id.quickBackground", allowBackground)
        if (!enabled) edit.remove("$id.next")
        edit.apply()
    }

    fun setFollowsDefault(id: String, follows: Boolean) {
        if (!follows && !prefs.contains("$id.enabled")) write(id, settings(id))
        val edit = prefs.edit().putBoolean("$id.defaults", follows).remove("$id.next")
        if (follows) edit.remove("$id.quickBackground")
        edit.apply()
    }

    fun resetSchedule(id: String) { prefs.edit().remove("$id.next").apply() }

    fun storedSettings(id: String) = OutreachSettings(prefs.getBoolean("$id.enabled", defaults.enabled),
        prefs.getInt("$id.min", defaults.minMinutes), prefs.getInt("$id.max", defaults.maxMinutes), prefs.getInt("$id.start", 9),
        prefs.getInt("$id.end", 22), prefs.getInt("$id.limit", defaults.dailyLimit), prefs.getBoolean("$id.background", false),
        prefs.getInt("$id.unansweredLimit", 2), prefs.getString("$id.focus", "").orEmpty(), prefs.getString("$id.targetMode","dialogue").orEmpty(),prefs.getInt("$id.startMinute",0),prefs.getInt("$id.endMinute",0),prefs.getInt("$id.extraParts",2),prefs.getInt("$id.eventLimit",6),prefs.getInt("$id.eventChance",50),prefs.getBoolean("$id.lifeEvents",false),prefs.getBoolean("$id.lifeMedia",false),prefs.getBoolean("$id.lifePython",false))
    fun save(id: String, s: OutreachSettings) {
        write(id, s)
        prefs.edit().putBoolean("$id.defaults", false).putBoolean("$id.quickEnabled", s.enabled).remove("$id.quickBackground").apply()
        val greetingBg = runCatching { readUserProfile(appContext).let { it.background && (it.birthdays || it.festivals) } }.getOrDefault(false)
        OutreachScheduler.refresh(appContext, hasBackgroundEnabled() || greetingBg)
    }

    private fun write(id: String, s: OutreachSettings) {
        validateOutreach(s)
        val saved = nextAt(id)
        val scheduled = when {
            !s.enabled -> 0L
            saved > 0 && keepsOutreachSchedule(settings(id), s) -> saved
            else -> next(s)
        }
        prefs.edit().putInt("$id.extraParts",s.extraParts).putInt("$id.eventLimit",s.eventLimit)
            .putInt("$id.eventChance",s.eventChance).putBoolean("$id.lifeEvents",s.lifeEvents)
            .putBoolean("$id.lifeMedia",s.lifeMedia).putBoolean("$id.lifePython",s.lifePython)
            .putBoolean("$id.enabled", s.enabled).putInt("$id.min", s.minMinutes)
            .putInt("$id.max", s.maxMinutes).putInt("$id.start", s.startHour).putInt("$id.end", s.endHour)
            .putInt("$id.startMinute",s.startMinute).putInt("$id.endMinute",s.endMinute).putInt("$id.limit", s.dailyLimit).putBoolean("$id.background", s.background)
            .putInt("$id.unansweredLimit", s.maxUnanswered).putString("$id.focus", s.focus).putString("$id.targetMode",s.targetMode).putLong("$id.next", scheduled).apply()
    }
    fun hasBackgroundEnabled() = globalDefaults().let { it.enabled && it.background } ||
        prefs.all.keys.asSequence().filter { it.endsWith(".enabled") || it.endsWith(".quickEnabled") }
            .map { it.substringBeforeLast('.') }.filter { it != "defaults" }.distinct()
            .any { settings(it).let { s -> s.enabled && s.background } }
    fun lifeCount(id:String)=if(prefs.getString("$id.lifeDay","")==LocalDate.now().toString())prefs.getInt("$id.lifeCount",0) else 0
    fun drawLife(id:String,s:OutreachSettings):String {
        if(!s.lifeEvents || lifeCount(id)>=s.eventLimit || Random.nextInt(100)>=s.eventChance)return ""
        val options=listOf("thought","callback","game")+(if(s.lifeMedia)listOf("image","video") else emptyList())+(if(s.lifePython)listOf("python") else emptyList())
        val previous=prefs.getString("$id.lastKind","");val kind=options.filter{it!=previous}.random()
        prefs.edit().putString("$id.lifeDay",LocalDate.now().toString()).putInt("$id.lifeCount",lifeCount(id)+1).putString("$id.lastKind",kind).putString("$id.lifeRecord","抽中：$kind，处理中").apply();return kind
    }
    fun lifeRecord(id:String)=prefs.getString("$id.lifeRecord","").orEmpty()
    fun recordLife(id:String,text:String){prefs.edit().putString("$id.lifeRecord",text.take(500)).apply()}
    fun resetQuota(id:String,events:Boolean){if(events)prefs.edit().putString("$id.lifeDay",LocalDate.now().toString()).putInt("$id.lifeCount",0).apply() else prefs.edit().putString("$id.day",LocalDate.now().toString()).putInt("$id.count",0).apply()}
    fun nextAt(id: String) = prefs.getLong("$id.next", 0)
    fun initializeSchedule(id: String, settings: OutreachSettings, recentExchange: Boolean = false): Long {
        val saved = nextAt(id)
        if (saved > 0) return saved
        return next(settings, recentExchange = recentExchange).also { prefs.edit().putLong("$id.next", it).apply() }
    }
    fun nextLocalAttemptAt() = prefs.getLong("next-local-attempt", 0)
    fun count(id: String, day: String = LocalDate.now().toString()) =
        if (prefs.getString("$id.day", "") == day) prefs.getInt("$id.count", 0) else 0
    fun defer(id: String) { prefs.edit().putLong("$id.next", next(settings(id))).apply() }
    // Reserve an attempt before calling the API, preventing automatic retries from spending repeatedly.
    fun reserve(id: String, unanswered: Int = 0) { prefs.edit().putString("$id.day", LocalDate.now().toString())
        .putInt("$id.count", count(id) + 1).putLong("$id.next", next(settings(id), unanswered))
        .putLong("next-local-attempt", System.currentTimeMillis() + 5 * 60000L).apply() }
    fun afterSent(id: String, unanswered: Int) { prefs.edit().putLong("$id.next", next(settings(id), unanswered)).apply() }
    fun afterUserReply(id: String, settings: OutreachSettings) {
        prefs.edit().putLong("$id.next", next(settings, recentExchange = true)).apply()
    }

    private fun next(s: OutreachSettings, unanswered: Int = 0, recentExchange: Boolean = false) =
        System.currentTimeMillis() + outreachDelayMinutes(s, recentExchange, unanswered) * 60000L
}

@Composable
internal fun OutreachDialog(initial: OutreachSettings, status: String, onDismiss: () -> Unit,
    onSave: (OutreachSettings) -> Unit, onReset: (Boolean)->Unit = {}, statusProvider:()->String = {status},
    topics: ((String, String) -> List<MemoryEntry>)? = null,
    defaultEditor: Boolean = false, followsDefault: Boolean? = null, onFollowChanged: (Boolean) -> Unit = {}) {
    if(!AppPreferences.get(androidx.compose.ui.platform.LocalContext.current).allowsProactive){BaseIntensityNotice(onDismiss);return}
    var liveStatus by remember{mutableStateOf(status)}
    LaunchedEffect(status){while(true){liveStatus=statusProvider();kotlinx.coroutines.delay(1000)}}
    var background by remember { mutableStateOf(initial.background) }
    var enabled by remember { mutableStateOf(initial.enabled) }
    var min by remember { mutableStateOf(initial.minMinutes.toString()) }
    var max by remember { mutableStateOf(initial.maxMinutes.toString()) }
    var start by remember {mutableStateOf(initial.startHour*60+initial.startMinute)}
    var end by remember {mutableStateOf(initial.endHour*60+initial.endMinute)}
    var limit by remember { mutableStateOf(initial.dailyLimit.toString()) }
    var unanswered by remember { mutableStateOf(initial.maxUnanswered.toString()) }
    var focus by remember { mutableStateOf(initial.focus) }
    var target by remember {mutableStateOf(initial.targetMode)}
    var extra by remember{mutableStateOf(initial.extraParts.toString())}
    var events by remember{mutableStateOf(initial.lifeEvents)}
    var media by remember{mutableStateOf(initial.lifeMedia)}
    var python by remember{mutableStateOf(initial.lifePython)}
    var eventLimit by remember{mutableStateOf(initial.eventLimit.toString())}
    var chance by remember{mutableStateOf(initial.eventChance.toString())}
    var page by remember { mutableStateOf("overview") }
    var reset by remember { mutableStateOf<Boolean?>(null) }
    var error by remember { mutableStateOf("") }
    val back: () -> Unit = { if (page == "overview") onDismiss() else page = "overview" }
    val title = when (page) {
        "schedule" -> "时段与节奏"
        "quota" -> "额度与未回复"
        "events" -> "随机生活事件"
        "mode" -> "投递模式与话题"
        "advanced" -> "高级选项"
        "topics" -> "本机选题记忆"
        else -> if(defaultEditor) "离线主动默认设置" else "离线主动联系"
    }
    // Each internal page starts at the top; all editable state remains above this key.
    key(page) {
        TaskPage(title, close = { if (page == "topics") page = "mode" else back() }, footer = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
                if (page == "overview") {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text("取消") }
                        Button(modifier = Modifier.weight(1f), onClick = {
                            try {
                                val s = OutreachSettings(enabled, min.toInt(), max.toInt(), start/60, end/60, limit.toInt(), background, unanswered.toInt(), focus.trim(), target,start%60,end%60,extra.toInt(),eventLimit.toInt(),chance.toInt(),events,media,python)
                                validateOutreach(s); onSave(if(followsDefault == true) initial.copy(enabled = enabled) else s)
                            } catch (e: Exception) { error = if (e is NumberFormatException) "请填写整数。请返回对应分组检查输入。" else e.message ?: "设置无效。" }
                        }) { Text("保存设置") }
                    }
                } else {
                    Text("修改暂存在本页，返回概览后统一保存。", style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = { if (page == "topics") page = "mode" else page = "overview" }, modifier = Modifier.fillMaxWidth()) {
                        Text(if (page == "topics") "返回投递模式与话题" else "返回概览")
                    }
                }
            }
        }) {
            when (page) {
                "overview" -> {
                    ToolSection("离线主动联系", "应用在后台时使用；在线主动联系在独立页面设置") {
                        if (followsDefault != null) OutreachToggle("使用默认设置", followsDefault, true, onFollowChanged)
                        OutreachToggle(if(defaultEditor) "默认启用离线主动联系" else "启用离线主动联系", enabled, true) { enabled = it }
                        Text("开启后会自动调用已配置的 API，可能产生费用。每日上限包含失败的调用尝试。", style = MaterialTheme.typography.bodySmall)
                        Text("本机使用当前 API 配置，制作后端沿用会话所选 Hermes 或云端。", style = MaterialTheme.typography.bodySmall)
                    }
                    if (!defaultEditor) ToolSection("当前状态") { Text(liveStatus.ifBlank { "暂无状态" }) }
                    ToolSection("联系设置", if(followsDefault == true) "关闭「使用默认设置」可单独编辑" else "子页修改不会立即保存") {
                        AppRow("时段与节奏", enabled = followsDefault != true, detail =  "${contactTimeLabel(start)}–${contactTimeLabel(end)} · $min–$max 分钟") { page = "schedule" }
                        AppRow("额度与未回复", enabled = followsDefault != true, detail =  "每日 $limit 次 · 未回复上限 $unanswered 条") { page = "quota" }
                        AppRow("随机生活事件", enabled = followsDefault != true, detail =  if (events) "已启用 · 每日 $eventLimit 次 · 抽取概率 $chance%" else "未启用") { page = "events" }
                        AppRow("投递模式与话题", enabled = followsDefault != true, detail =  outreachTargetLabel(target)) { page = "mode" }
                        AppRow("高级选项", enabled = followsDefault != true, detail =  if (background) "允许本机后台联系" else "本机后台联系未开启") { page = "advanced" }
                    }
                    ToolExplanation("调度与服务器同步说明") {
                        Text("离线指应用进入后台，与网络是否连接无关。本机后台检查不少于15分钟，省电策略可能继续延迟。错过多个时段也只尝试一条，不会批量补发。")
                        Text("服务器联系由服务器定时，不受本机后台开关影响。服务器角色保存后会同步新设置，请确认服务器同步成功。")
                    }
                }
                "schedule" -> {
                    ToolSection("允许联系的时段", "支持跨午夜，例如 22:00 到次日 08:00；起止不能相同") {
                        ContactTimeRange(start, end, false, { start = it }, { end = it })
                    }
                    ToolSection("快捷节奏", "选择后会同时更新间隔、每日额度与未回复上限，仍需返回概览保存") {
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("quiet" to "克制", "companion" to "自然陪伴", "active" to "更主动").forEach { (key, label) ->
                                AssistChip(onClick = {
                                    val preset = outreachPreset(key, initial)
                                    min = preset.minMinutes.toString(); max = preset.maxMinutes.toString()
                                    limit = preset.dailyLimit.toString(); unanswered = preset.maxUnanswered.toString()
                                }, label = { Text(label) })
                            }
                        }
                        Text("当前预览 · $min–$max 分钟 · 每日 $limit 次 · 未回复上限 $unanswered 轮", style = MaterialTheme.typography.bodySmall)
                    }
                    ToolSection("基本间隔", "范围 1–1440 分钟，最长间隔不能小于最短间隔") {
                        OutreachNumberField(min, { min = it }, "最短间隔（分钟）", true)
                        OutreachNumberField(max, { max = it }, "最长间隔（分钟）", true)
                    }
                    ToolExplanation("未回复时如何放慢节奏") {
                        Text("前三轮主动联系按设置的基本间隔；第四、五、六轮起分别为2、3、4倍，之后最多4倍。达到未回复上限后等你回复恢复。每日上限独立生效，跨天不会清空未回复计数。")
                    }
                }
                "quota" -> {
                    ToolSection("联系额度", "每日上限包含失败的 API 调用尝试") {
                        OutreachNumberField(limit, { limit = it }, "每日最多尝试次数（1–100）", true)
                        OutreachNumberField(unanswered, { unanswered = it }, "未回复时最多连续发几条（1–10）", true)
                        Text("每日次数和未回复上限由对话、剧情两种模式共用；跨天不会清空未回复计数。", style = MaterialTheme.typography.bodySmall)
                    }
                    ToolSection("当前额度与重置") {
                        Text(liveStatus.ifBlank { "暂无状态" })
                        Text("重置经确认后立即生效，与底部保存设置无关；取消设置不会撤销已重置的计数。", style = MaterialTheme.typography.bodySmall)
                        OutlinedButton(onClick = { reset = false }, modifier = Modifier.fillMaxWidth()) { Text("重置本日主动联系额度") }
                        OutlinedButton(onClick = { reset = true }, modifier = Modifier.fillMaxWidth()) { Text("重置本日随机事件额度") }
                    }
                }
                "events" -> {
                    ToolSection("随机生活事件") {
                        OutreachToggle("启用随机生活事件", events, true) { events = it }
                        OutreachNumberField(eventLimit, { eventLimit = it }, "每日事件上限（1–30）", true)
                        OutreachNumberField(chance, { chance = it }, "每次主动检查抽取概率（0–100%）", true)
                        Text("每轮主动联系自然发送 1–5 条，通常是 1–2 条。旧服务器仍可使用原来的分段方式。", style = MaterialTheme.typography.bodySmall)
                    }
                    ToolSection("素材与制作权限") {
                        OutreachToggle("允许按记忆找图片／视频", media, true) { media = it }
                        OutreachToggle("允许主动制作 Python 小产物", python, true) { python = it }
                        Text("开启即允许在主动联系中发送相关已确认记忆供选题，可能产生模型／检索费用。", style = MaterialTheme.typography.bodySmall)
                        Text("Hermes 编写仍需电脑在线。", style = MaterialTheme.typography.bodySmall)
                    }
                    ToolExplanation("素材检索与制作流程") {
                        Text("素材检索使用已配置服务器；Python沿用原执行器。未生成不算完成。云端制作请求在手机收取后交给所选制作后端。")
                    }
                }
                "mode" -> {
                    ToolSection("主动消息发到哪里", "推荐固定对话；每次只投递一份，不强制切换当前页面") {
                        outreachTargets.forEach { (value, label) ->
                            AppRow(label, detail = if (value == SMART_OUTREACH) "根据近期对话和剧情选择，判断失败时跟随当前" else "",
                                selected = target == value, onClick = { target = value })
                        }
                    }
                    ToolSection("联系偏好") {
                        OutlinedTextField(focus, { focus = it.take(400) }, label = { Text("希望她主动聊什么（选填）") },
                            supportingText = { Text("${focus.length}/400 · 例如：接着聊最近的游戏，关心我提过的计划，偶尔分享一个有趣问题。") },
                            minLines = 3, modifier = Modifier.fillMaxWidth())
                        if (topics != null) AppRow("预览本机选题记忆", "按当前草稿中的联系偏好和投递模式预览") { page = "topics" }
                    }
                    ToolExplanation("话题与剧情说明") {
                        Text("剧情由你输入或明确约定推进；也可主动选择固定剧情。已有约定仍按各自指定模式发送。")
                        Text("角色会承接已有话题，也可围绕偏好开启新话题；不会据此自动执行电脑任务。")
                    }
                }
                "topics" -> {
                    ToolSection("选题预览", "本机已确认记忆 · 不会触发主动消息") {
                        val candidates = topics?.invoke(focus.trim(), target).orEmpty()
                        if (candidates.isEmpty()) Text("当前没有匹配的已确认记忆，角色仍可从近期对话或自己的日常开话题。")
                        candidates.forEach { memory ->
                            Text(memory.topic.ifBlank { "已保存记忆" }, style = MaterialTheme.typography.titleSmall)
                            Text(memory.text, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                "advanced" -> {
                    ToolSection("本机后台联系") {
                        OutreachToggle("允许本机后台联系", background, true) { background = it }
                        Text("后台检查不少于15分钟，省电策略可能继续延迟。服务器联系不受此开关影响。", style = MaterialTheme.typography.bodySmall)
                        Text("开启后台联系并保存后，系统可能请求通知权限。", style = MaterialTheme.typography.bodySmall)
                    }
                    ToolExplanation("后台联系与服务器设置") {
                        Text("「在线陪伴」可设定在线主动联系是否在后台继续。本机后台联系使用当前API配置，制作后端沿用会话所选Hermes或云端。服务器角色保存后会同步新设置，请确认服务器同步成功。")
                    }
                }
            }
            reset?.let { eventQuota ->
                AlertDialog(onDismissRequest = { reset = null }, title = { Text("重置本日" + (if (eventQuota) "随机事件" else "主动联系") + "额度？") },
                    text = { Text("确认后立即生效。只重置计数，不补发旧消息、不清空未回复轮数、不立即触发联系。") },
                    confirmButton = { TextButton(onClick = { onReset(eventQuota); reset = null }) { Text("重置") } },
                    dismissButton = { TextButton(onClick = { reset = null }) { Text("取消") } })
            }
        }
    }
}

@Composable
internal fun OutreachToggle(title: String, checked: Boolean, enabled: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
    }
}

@Composable
internal fun OutreachNumberField(value: String, onValueChange: (String) -> Unit, label: String, enabled: Boolean) {
    OutlinedTextField(value, onValueChange, label = { Text(label) }, singleLine = true, enabled = enabled,
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
        modifier = Modifier.fillMaxWidth())
}
