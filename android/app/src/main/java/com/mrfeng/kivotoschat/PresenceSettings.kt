package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import android.os.SystemClock
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

@Composable
internal fun PresenceSettings(vm: ChatViewModel, close: () -> Unit) {
    val context = LocalContext.current
    val preferences = remember(context) { AppPreferences.get(context) }
    val elapsed by produceState(SystemClock.elapsedRealtime()) {
        while (true) { delay(1000); value = SystemClock.elapsedRealtime() }
    }
    var showRoles by rememberSaveable { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf("全部") }
    var search by rememberSaveable { mutableStateOf("") }
    var selectedRole by rememberSaveable { mutableStateOf<String?>(null) }
    selectedRole?.let { owner ->
        if (vm.conversations.any { it.id == owner }) {
            RoleOutreachSettings(vm, owner) { selectedRole = null }
            return
        }
    }
    val rows = vm.presenceRoleRows(elapsed)
    val acquired = rows.count { it.state == PresenceRoleState.Acquired }
    val hosted = rows.count { it.serverOwned }
    TaskPage(if (showRoles) "角色接管明细" else "在线陪伴", if (showRoles) ({ showRoles = false }) else close) {
        if (showRoles) {
            OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(),
                label = { Text("搜索角色") }, singleLine = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("全部", "服务器托管", "已接管").forEach { label ->
                    FilterChip(filter == label, { filter = label }, label = { Text(label) })
                }
            }
            val visible = rows.filter { row ->
                row.name.contains(search.trim(), ignoreCase = true) &&
                    when (filter) {
                        "已接管" -> row.state == PresenceRoleState.Acquired
                        "服务器托管" -> row.serverOwned
                        else -> true
                    }
            }
            if (visible.isEmpty()) Text("没有符合条件的角色。")
            else AppGroup("${visible.size} 个角色") {
                visible.forEach { row ->
                    AppRow(row.name, (if (row.serverOwned) "服务器托管 · " else "未托管 · ") + row.state.title,
                        glyph = UiGlyph.Person) { selectedRole = row.id }
                }
            }
            return@TaskPage
        }
        ToolSection("强度"){
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                listOf("base" to "Base","plus" to "Plus","pro" to "Pro").forEach{(key,label)->
                    FilterChip(selected=preferences.intensity==key,onClick={vm.changeIntensity(key)},label={Text(label)})
                }
            }
            ToolToggle("允许节日主动联系",vm.userProfile.festivalGreetingByIntensity[preferences.intensity]?:vm.userProfile.festivals,{enabled->vm.saveUserProfile(vm.userProfile.copy(festivalGreetingByIntensity=vm.userProfile.festivalGreetingByIntensity+(preferences.intensity to enabled)))})
            Text("生日主动联系在所有强度档位自动保留")
            Text(when(preferences.intensity){
                "base"->"只回应你的操作。"
                "plus"->"在线 30–60 分钟一次，每天最多 8 次。离线仍按角色设置。"
                else->"在线和离线都按角色设置。"
            }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val pending=remember(elapsed,preferences.intensity){preferences.pendingIntensityHosts().size}
            if(pending>0)Text("$pending 个角色还在等服务器确认。", style = MaterialTheme.typography.bodySmall)
        }
        ToolSection("接管", "$acquired / $hosted 个托管角色 · 本世界线 ${rows.size} 个") {
            vm.presenceStatusNotice().takeIf(String::isNotBlank)?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { showRoles = true }) { Text("角色") }
                TextButton(onClick = vm::refreshPresenceSettings, enabled = !vm.presenceRefreshing) {
                    Text(if (vm.presenceRefreshing) "核对中" else "刷新")
                }
            }
            val last = vm.lastPresenceRenewedAt
            if (last > 0) Text("上次续租 " + companionTime(last),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        ToolSection("主动联系") {
            PresenceToggle(
                title = "在线主动联系",
                detail = "角色在你在线时可以先开口。",
                checked = preferences.onlineProactiveEnabled,
                enabled = preferences.allowsProactive, change = preferences::updateOnlineProactiveEnabled
            )
            PresenceToggle(
                title = "后台继续",
                detail = when {
                    vm.backgroundOnlineOutreachIssue.isNotBlank() -> vm.backgroundOnlineOutreachIssue
                    vm.backgroundOnlineOutreachRunning -> "运行中，可从通知停止。"
                    else -> "离开应用后继续。系统会显示运行通知。"
                },
                checked = preferences.backgroundOnlineProactiveEnabled,
                enabled = preferences.allowsProactive && preferences.onlineProactiveEnabled,
                change = preferences::updateBackgroundOnlineProactive
            )
        }
        ToolSection("群聊") {
            PresenceToggle(
                title = "在线群聊低强度陪伴",
                detail = "群聊偶尔接着聊。",
                checked = preferences.onlineGroupLowIntensityEnabled,
                enabled = preferences.allowsProactive, change = preferences::updateOnlineGroupLowIntensityEnabled
            )
        }
    }
}

@Composable
private fun PresenceToggle(title: String, detail: String, checked: Boolean, enabled: Boolean = true,
    change: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = change)
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(detail, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, enabled = enabled, onCheckedChange = null)
    }
}
