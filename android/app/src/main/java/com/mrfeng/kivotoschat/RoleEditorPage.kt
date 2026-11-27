package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun RoleEditorPage(
    existing: Conversation?, name: String, persona: String, greeting: String,
    assistant: Boolean, recognition: Boolean, editable: Boolean, valid: Boolean,
    onName: (String) -> Unit, onPersona: (String) -> Unit, onGreeting: (String) -> Unit,
    onAssistant: (Boolean) -> Unit, onRecognition: (Boolean) -> Unit, close: () -> Unit, save: () -> Unit
) {
    var discard by rememberSaveable(existing?.id) { mutableStateOf(false) }
    fun requestClose() {
        if (!editable) return
        val changed = name != existing?.name.orEmpty() || persona != existing?.persona.orEmpty() ||
            greeting != existing?.greeting.orEmpty() || assistant != (existing?.fileAssistantEnabled ?: false) ||
            recognition != (existing?.quickTaskRecognition ?: false)
        if (changed) discard = true else close()
    }

    TaskPage(if (existing == null) "新增角色" else "角色设置", ::requestClose, footer = {
        Button(onClick = save, enabled = editable && valid, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            Text(if (existing == null) "创建角色" else "保存修改")
        }
    }) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            RoleAvatar(name.ifBlank { "新" }, existing?.avatarId.orEmpty(), Modifier.size(48.dp))
            Text(if (existing == null) "角色资料" else existing.name, style = MaterialTheme.typography.titleMedium)
        }
        OutlinedTextField(name, onName, Modifier.fillMaxWidth(), label = { Text("角色名称") },
            singleLine = true, enabled = editable, isError = name.length > 100)
        OutlinedTextField(persona, onPersona, Modifier.fillMaxWidth(), label = { Text("角色设定") },
            minLines = 4, maxLines = 9, enabled = editable, isError = persona.length > 30000)
        OutlinedTextField(greeting, onGreeting, Modifier.fillMaxWidth(), label = { Text("开场白（选填）") },
            minLines = 2, maxLines = 5, enabled = editable, isError = greeting.length > 8000)
        if (name.length > 100 || persona.length > 30000 || greeting.length > 8000) {
            Text("名称最多 100 字，角色设定最多 30,000 字，开场白最多 8,000 字。", color = MaterialTheme.colorScheme.error)
        }
        AppGroup("工具") {
            RoleToggle("文件助手", "在会话中处理你选定的资料", assistant, editable, onAssistant)
            HorizontalDivider()
            RoleToggle("快速任务识别", "每条对话消息先分析，可能增加费用", assistant && recognition, editable && assistant, onRecognition)
        }
    }
    if (discard) AlertDialog(
        onDismissRequest = { discard = false }, title = { Text("放弃未保存的修改？") },
        confirmButton = { TextButton(onClick = { discard = false; close() }) { Text("放弃修改") } },
        dismissButton = { TextButton(onClick = { discard = false }) { Text("继续编辑") } }
    )
}

@Composable
private fun RoleToggle(title: String, detail: String, checked: Boolean, enabled: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked, change, enabled = enabled)
    }
}
