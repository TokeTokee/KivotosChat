package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun WorldlineConflictDialog(
    vm: ChatViewModel,
    line: Worldline,
    pending: PendingWorldlineConflict,
    sent: () -> Unit
) {
    pending.sceneChange?.let {
        StrictSceneTransitionDialog(vm, pending, it, sent)
        return
    }
    val conflict = pending.conflict
    val from = conflict.current.position
    val to = conflict.arrival.position
    val scope = rememberCoroutineScope()
    var transition by rememberSaveable(pending.owner, pending.text, conflict.draftTransition, conflict.current.recordedAt) {
        mutableStateOf(conflict.draftTransition)
    }
    var drafting by remember { mutableStateOf(false) }
    var switching by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { if (!switching) vm.dismissWorldlineConflict() },
        title = { Text("剧情地点冲突") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("当前 · " + from.location + from.time.takeIf { it.isNotBlank() }?.let { " · " + it }.orEmpty())
                Text("记录来自「" + conflict.current.conversation + "」", style = MaterialTheme.typography.bodySmall)
                Text("本条消息 · " + to.location + to.time.takeIf(String::isNotBlank)?.let { " · $it" }.orEmpty())
                if (conflict.timeConflict) {
                    Text("请返回草稿，改成时间线上可接续的时间。要重写过去的剧情，可以从较早节点新建分支。",
                        color = MaterialTheme.colorScheme.error)
                } else if (conflict.wrongDeparture) {
                    Text("原文从「${conflict.arrival.origin}」出发。请返回草稿，把出发地点改为「${from.location}」。",
                        color = MaterialTheme.colorScheme.error)
                } else {
                OutlinedTextField(
                    transition, { transition = it.take(1600) }, Modifier.fillMaxWidth(),
                    enabled = !drafting && !switching, label = { Text("转场文案") }, minLines = 2, maxLines = 5
                )
                Text("确认后，转场和原消息一起发送。", style = MaterialTheme.typography.bodySmall)
                TextButton(enabled = !drafting && !switching && vm.config.baseUrl.isNotBlank(), onClick = {
                    drafting = true
                    notice = ""
                    scope.launch {
                        try {
                            transition = vm.draftWorldlineTransition(pending)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            notice = "AI 起草失败，你可以继续编辑现有文案。"
                        } finally {
                            drafting = false
                        }
                    }
                }) { Text(if (drafting) "正在起草…" else "用快速模型起草") }
                if (transition != conflict.draftTransition) TextButton(enabled = !drafting && !switching,
                    onClick = { transition = conflict.draftTransition; notice = "" }) { Text("恢复默认转场") }
                }
                TextButton(enabled = !vm.busy && !switching, onClick = {
                    switching = true
                    vm.setWorldlineStrict(line.id, false) { failure ->
                        switching = false
                        if (failure == null) vm.dismissWorldlineConflict() else notice = failure
                    }
                }) { Text("关闭严格模式，返回草稿") }
                if (notice.isNotBlank()) Text(notice, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            if (!conflict.needsDraftEdit) TextButton(enabled = !drafting && !switching && transition.isNotBlank(), onClick = {
                if (vm.confirmWorldlineTransition(pending, transition)) sent()
                else notice = vm.error.orEmpty()
            }) { Text("确认转场并发送") }
        },
        dismissButton = {
            TextButton(enabled = !switching, onClick = vm::dismissWorldlineConflict) { Text("返回编辑") }
        }
    )
}
