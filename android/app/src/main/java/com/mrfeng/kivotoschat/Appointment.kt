package com.mrfeng.kivotoschat

import java.time.*
import java.util.UUID
import kotlinx.coroutines.launch
import org.json.JSONObject
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material3.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

internal data class Appointment(val id: String = UUID.randomUUID().toString(), val text: String, val due: Long, val mode: String) {
    fun json() = JSONObject().put("id", id).put("text", text).put("due", due / 1000).put("mode", mode)
}

// Only explicit date, 24-hour clock and commitment phrasing auto-create a real event.
// Questions, hypothetical statements and ambiguous hours are deliberately not inferred.
internal fun explicitAppointment(text: String, mode: String, now: ZonedDateTime = ZonedDateTime.now(ZoneId.of("Asia/Shanghai"))): Appointment? {
    if (!Regex("约好|约定|一起|提醒我|到时候").containsMatchIn(text) || Regex("如果|假如|要不要|吗|？|取消|改到").containsMatchIn(text)) return null
    val chinese = mapOf("一" to 1, "二" to 2, "两" to 2, "三" to 3, "四" to 4, "五" to 5, "六" to 6, "七" to 7, "八" to 8, "九" to 9, "十" to 10, "十一" to 11, "十二" to 12)
    val relative = Regex("(?<![\\d.一二两三四五六七八九十百])([0-9]{1,3}|[一二两三四五六七八九十]{1,3})(分钟|小时)后").find(text)
    if (relative != null) {
        val word = relative.groupValues[1]
        val number = word.toIntOrNull() ?: chinese[word] ?: if (word.contains("十")) {
            val parts = word.split("十")
            if (parts.size != 2) return null
            (if (parts[0].isEmpty()) 1 else chinese[parts[0]] ?: return null) * 10 +
                (if (parts[1].isEmpty()) 0 else chinese[parts[1]] ?: return null)
        } else return null
        if (number !in 1..999 || Regex("大概|差不多|左右|可能|也许").containsMatchIn(text)) return null
        val minutes = number.toLong() * if (relative.groupValues[2] == "小时") 60 else 1
        return Appointment(text = text.take(1000), due = now.plusMinutes(minutes).toInstant().toEpochMilli(), mode = mode)
    }
    val spoken = Regex("(今天|明天)(早上|上午|下午|晚上)([一二两三四五六七八九十]+|\\d{1,2})点(半)?").find(text)
    val normalized = if (spoken != null) {
        var hour = spoken.groupValues[3].toIntOrNull() ?: chinese[spoken.groupValues[3]] ?: return null
        if (hour !in 1..12) return null
        if (spoken.groupValues[2] in listOf("下午", "晚上") && hour < 12) hour += 12
        if (spoken.groupValues[2] in listOf("早上", "上午") && hour == 12) return null
        spoken.groupValues[1] + "%02d:%02d".format(hour, if (spoken.groupValues[4].isEmpty()) 0 else 30)
    } else text
    val match = Regex("(今天|明天|\\d{4}-\\d{2}-\\d{2})\\s*(\\d{1,2})[:：](\\d{2})").find(normalized) ?: return null
    return try {
        val date = when(match.groupValues[1]) { "今天" -> now.toLocalDate(); "明天" -> now.toLocalDate().plusDays(1); else -> LocalDate.parse(match.groupValues[1]) }
        val due = date.atTime(match.groupValues[2].toInt(), match.groupValues[3].toInt()).atZone(now.zone).toInstant().toEpochMilli()
        if (due <= now.toInstant().toEpochMilli()) null else Appointment(text = text.take(1000), due = due, mode = mode)
    } catch (_: Exception) { null }
}

@Composable
internal fun AppointmentDialog(vm: ChatViewModel, c: Conversation, dismiss: () -> Unit) {
    var text by rememberSaveable(c.id) { mutableStateOf("") }
    var date by rememberSaveable(c.id) { mutableStateOf(LocalDate.now(ZoneId.of("Asia/Shanghai")).toString()) }
    var clock by rememberSaveable(c.id) { mutableStateOf("18:00") }
    var mode by rememberSaveable(c.id) { mutableStateOf(c.mode) }
    var error by remember { mutableStateOf("") }
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val submissionId = rememberSaveable(c.id, text, date, clock, mode) { UUID.randomUUID().toString() }
    var cancelling by rememberSaveable(c.id) { mutableStateOf<String?>(null) }
    var showHelp by rememberSaveable(c.id) { mutableStateOf(false) }
    var showHistory by rememberSaveable(c.id) { mutableStateOf(false) }
    LaunchedEffect(c.id) { vm.loadAppointments(c.id) }
    AlertDialog(onDismissRequest = dismiss, title = { Text("约定 · 北京时间") }, text = {
        Column(Modifier.verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(c.name, style = MaterialTheme.typography.titleMedium)
            Text(vm.appointmentDeliveryStatus(c.id))
            OutlinedTextField(text, { text = it }, label = { Text("约定内容") })
            OutlinedTextField(date, { date = it }, label = { Text("日期 YYYY-MM-DD") })
            OutlinedTextField(clock, { clock = it }, label = { Text("时间 HH:mm") })
            Row { Text(modeLabel(mode)); TextButton(onClick = { mode = if (mode == "story") "dialogue" else "story" }) { Text("切换目标模式") } }
            Button(enabled = !vm.busy, onClick = {
                try {
                    error = ""
                    require(text.isNotBlank())
                    val due = LocalDateTime.parse(date + "T" + clock).atZone(ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli()
                    require(due > System.currentTimeMillis())
                    vm.saveAppointment(c.id, Appointment(id = submissionId, text = text.take(1000), due = due, mode = mode))
                } catch (_: Exception) { error = "请填写内容和有效的未来日期、时间。" }
            }) { Text("保存约定") }
            if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
            val notice = vm.appointmentNotice(c.id)
            if (notice.isNotBlank()) Text(notice)
            TextButton(onClick = { showHelp = !showHelp }) { Text(if (showHelp) "收起用法" else "约定用法") }
            if (showHelp) Text("可在聊天中说「今天18:00一起吃饭」或「5分钟后一起吃饭」。到点开始生成，送达时间受网络影响。",
                style = MaterialTheme.typography.bodySmall)
            TextButton(enabled = !vm.busy, onClick = { vm.loadAppointments(c.id) }) { Text("刷新约定状态") }
            val events = vm.eventsByRole[c.id].orEmpty().sortedWith(compareBy<JSONObject> {
                if (it.optString("state") in listOf("pending", "running")) 0 else 1
            }.thenBy { it.optLong("due") })
            val active = events.filter { it.optString("state") in setOf("pending", "running") }
            val history = events.filterNot { it.optString("state") in setOf("pending", "running") }.sortedByDescending { it.optLong("due") }
            if (active.isEmpty()) Text("暂无已读取的待执行约定。", style = MaterialTheme.typography.bodySmall)
            if (history.isNotEmpty()) TextButton(onClick = { showHistory = !showHistory }) {
                Text(if (showHistory) "收起历史约定" else "历史约定 · ${history.size} 条")
            }
            (active + if (showHistory) history else emptyList()).forEach { event ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(event.optString("text"))
                        Text(appointmentStateLabel(event.optString("state")))
                        Text(Instant.ofEpochSecond(event.getLong("due")).atZone(ZoneId.of("Asia/Shanghai"))
                            .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")) + " · " + modeLabel(event.optString("mode")))
                        if (event.optString("state") == "pending") TextButton(onClick = { cancelling = event.getString("id") }, enabled = !vm.busy) { Text("取消约定") }
                        if (canRearrangeAppointment(event.optString("state"))) TextButton(enabled = !vm.busy, onClick = {
                            text = event.optString("text")
                            mode = normalizeMode(event.optString("mode"))
                            val next = ZonedDateTime.now(ZoneId.of("Asia/Shanghai")).plusMinutes(5)
                            date = next.toLocalDate().toString()
                            clock = next.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
                            error = "已填入原内容，请修改其中的旧时间，并确认上方日期、时间后保存为新约定。原记录保留。"
                            scope.launch { scroll.animateScrollTo(0) }
                        }) { Text("重新安排") }
                    }
                }
            }
        }
    }, confirmButton = { TextButton(onClick = dismiss) { Text("关闭") } })
    cancelling?.let { id ->
        val event = vm.eventsByRole[c.id].orEmpty().firstOrNull { it.optString("id") == id }
        AlertDialog(onDismissRequest = { cancelling = null }, title = { Text("取消这条约定？") },
            text = { Text(event?.optString("text").orEmpty()) },
            confirmButton = {
                TextButton(enabled = !vm.busy && event?.optString("state") == "pending", onClick = {
                    cancelling = null
                    vm.cancelAppointment(c.id, id)
                }) { Text("取消约定") }
            }, dismissButton = { TextButton(onClick = { cancelling = null }) { Text("保留") } })
    }
}

internal fun appointmentReady(event: JSONObject, now: Long): Boolean =
    event.optString("state") == "sent" && event.optLong("due") * 1000 <= now &&
        now - event.optLong("due") * 1000 < 3600000

internal fun sceneClock(now: Long, events: List<JSONObject>): String {
    fun stamp(time: Long) = Instant.ofEpochMilli(time).atZone(ZoneId.of("Asia/Shanghai")).toString()
    return "当前真实时间（北京时间）：${stamp(now)}。切换模式不会推进时间。未来约定尚未发生；不得自行写五分钟过去了或直接抵达约定时刻。可以描写此刻的准备、等待或手机交流。只有用户明确要求跳过时间，才可跳过这段剧情时间，且不得声称真实定时任务已触发。\n" +
        events.filter { it.optString("state") in listOf("pending", "running", "sent") }.joinToString("\n") {
            "约定参考资料：${it.optString("text")}；真实时间=${stamp(it.optLong("due") * 1000)}；状态=${it.optString("state")}"
        }
}

internal fun canRearrangeAppointment(state: String) = state in listOf("failed", "interrupted", "expired", "cancelled")
internal fun appointmentStateLabel(state: String): String = when (state) {
    "pending" -> "等待执行（须开启服务器联系）"
    "running" -> "正在生成，请勿重复安排"
    "sent" -> "内容已生成，通知与手机同步可能稍有延迟"
    "failed" -> "生成失败，未自动重试"
    "interrupted" -> "执行中断，未自动重试"
    "expired" -> "已过有效发送窗口，不再补发"
    "cancelled" -> "已取消"
    else -> "状态未知，请刷新"
}
