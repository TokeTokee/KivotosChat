package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun OutreachQuickManager(vm:ChatViewModel, online:Boolean, close:()->Unit) {
    if(!AppPreferences.get(androidx.compose.ui.platform.LocalContext.current).allowsProactive){BaseIntensityNotice(close);return}
    val roles = contactsByName(vm.rolesInWorldline().filter { if (online) supportsOnlineOutreach(it) else supportsLocalOutreach(it) })
    var selected by rememberSaveable {
        mutableStateOf(ArrayList(roles.filter { if (online) vm.onlineOutreachSettings(it.id).enabled
            else vm.outreachSettings(it.id).let { settings -> settings.enabled && (settings.background || vm.serverOwnsOutreach(it.id)) } }.map { it.id }))
    }
    var defaults by rememberSaveable {
        mutableStateOf(ArrayList(roles.filter { vm.followsOutreachDefault(it.id,online) }.map { it.id }))
    }
    val initialEnabled = rememberSaveable { ArrayList(selected) }
    val initialDefaults = rememberSaveable { ArrayList(defaults) }
    var filter by rememberSaveable { mutableStateOf("") }
    val shown = roles.filter { it.name.contains(filter.trim(),ignoreCase=true) }
    TaskPage(if (online) "快速开关在线主动" else "快速开关离线主动",close,footer={
        Button(enabled=roles.isNotEmpty(), modifier=Modifier.fillMaxWidth(),onClick={
            val changed = roles.filter { (it.id in selected) != (it.id in initialEnabled) ||
                (it.id in defaults) != (it.id in initialDefaults) }
            vm.saveOutreachSelection(online,changed.associate { role ->
                val enabled = role.id in selected
                val changedEnabled = enabled != (role.id in initialEnabled)
                role.id to ((if (changedEnabled) enabled else null) to (role.id in defaults))
            })
            close()
        }) { Text("保存 · 已开启 ${selected.size} 个角色") }
    }) {
        OutlinedTextField(filter,{filter=it},Modifier.fillMaxWidth(),label={Text("查找角色")},singleLine=true)
        Text("启用控制是否发消息；使用默认设置控制时段、间隔和其他参数。",style=MaterialTheme.typography.bodySmall)
        if (roles.isEmpty()) Text("当前世界线没有可参与主动联系的角色。")
        if (shown.isNotEmpty()) Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            TextButton(onClick={selected=ArrayList((selected+shown.map { it.id }).distinct())}) { Text("开启所列") }
            TextButton(onClick={selected=ArrayList(selected-shown.map { it.id }.toSet())}) { Text("关闭所列") }
        }
        shown.forEach { role ->
            AppGroup(role.name) {
                Column(Modifier.padding(horizontal=12.dp)) {
                    OutreachToggle("启用",role.id in selected,true) {
                        selected=ArrayList(if(it) selected+role.id else selected-role.id)
                    }
                    OutreachToggle("使用默认设置",role.id in defaults,true) {
                        defaults=ArrayList(if(it) defaults+role.id else defaults-role.id)
                    }
                }
            }
        }
    }
}

@Composable
internal fun AutomaticMomentsManager(vm:ChatViewModel, roles:List<Conversation>, worldline:String, close:()->Unit) {
    var initial by rememberSaveable(worldline) {
        mutableStateOf(ArrayList(roles.filter(vm::automaticMomentsEnabled).map { it.id }))
    }
    var selected by rememberSaveable(worldline) { mutableStateOf(ArrayList(initial)) }
    var issue by remember { mutableStateOf("") }
    TaskPage("角色自动发动态",close,footer={
        Column {
            if (issue.isNotBlank()) Text(issue,color=MaterialTheme.colorScheme.error)
            Button(modifier=Modifier.fillMaxWidth(),onClick={
                val changed = (initial.toSet() union selected.toSet()) - (initial.toSet() intersect selected.toSet())
                val error = vm.saveAutomaticMomentSelection(worldline, changed.associateWith { it in selected })
                if (error == null) close() else issue = error
            }) { Text("保存 · 已开启 ${selected.size} 个角色") }
        }
    }) {
        Text("勾选允许角色自动发布新动态。已收到的评论仍会由动态作者回复。")
        contactsByName(roles).forEach { role ->
            OutreachToggle(role.name,role.id in selected,true) {
                selected=ArrayList(if(it) selected+role.id else selected-role.id)
            }
        }
    }
}
