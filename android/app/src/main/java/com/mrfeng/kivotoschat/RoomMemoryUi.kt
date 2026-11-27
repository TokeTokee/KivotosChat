package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.json.JSONObject

@Composable internal fun RoomMemorySwitches(blend:Boolean,sync:Boolean,onBlend:(Boolean)->Unit,onSync:(Boolean)->Unit){
    Row{Switch(blend,onBlend);Column(Modifier.padding(start=10.dp)){Text("综合成员记忆生成共同场景");Text("保存开启后，立即把选中的个人和群内记忆交给当前聊天后端生成草稿，可能产生模型费用。你确认后才导入。",style=MaterialTheme.typography.bodySmall)}}
    Row{Switch(sync,onSync);Column(Modifier.padding(start=10.dp)){Text("群内记忆同步到角色本体");Text("开启后的新记忆、实际见闻保存为个人记忆副本；关闭只停止新增，已有记忆不删除。",style=MaterialTheme.typography.bodySmall)}}
}

@Composable
internal fun RoomSceneComposerCard(vm: ChatViewModel, room: Conversation, open: () -> Unit) {
    if (!room.interaction.blendMemories) return
    val active = room.id in vm.roomScenesGenerating
    val draft = remember(room.interaction.memorySceneDraft) { roomSceneRecord(room) }
    if (!active && draft == null) return
    val status = when {
        active -> "共同场景正在生成"
        draft?.optString("state") == "ready" -> "共同场景待审核"
        else -> "共同场景需要处理"
    }
    OutlinedCard(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
        Column(Modifier.padding(horizontal = 12.dp)) {
            TextButton(onClick = open) { Text(status) }
            if (active) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }
}

@Composable internal fun RoomSceneDraftDialog(vm:ChatViewModel,owner:String,close:()->Unit){
    val c=vm.conversations.firstOrNull{it.id==owner} ?: return
    val draft=remember(c.interaction.memorySceneDraft){runCatching{JSONObject(c.interaction.memorySceneDraft)}.getOrNull()}
    val active=owner in vm.roomScenesGenerating;val ready=draft?.optString("state")=="ready"
    val stamp=draft?.optLong("created") ?: 0L
    val scene=sceneFromJson(draft?.optJSONObject("scene"))
    var location by remember(stamp,ready){mutableStateOf(scene.location)};var time by remember(stamp,ready){mutableStateOf(scene.time)}
    var event by remember(stamp,ready){mutableStateOf(scene.event)};var goals by remember(stamp,ready){mutableStateOf(scene.goals)}
    var opening by remember(stamp,ready){mutableStateOf(draft?.optString("opening").orEmpty())};var sources by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf("")}
    AlertDialog(onDismissRequest=close,title={Text("成员记忆 → 共同场景草稿")},text={Column(Modifier.heightIn(max=560.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
        Text("本次综合会将成员已保存的个人/群内记忆发送给当前聊天后端，可能包含不同模式的私人约定；只有你确认的场景和开场会导入群里，不把所有私聊原文公开。会产生模型费用。")
        Text("已保存记忆按人物和来源分配本轮预算；不是无限读取全部聊天。生成草稿不会暂停正在运行的自由互动。",style=MaterialTheme.typography.bodySmall)
        if(active){LinearProgressIndicator(Modifier.fillMaxWidth());Text("正在生成草稿，可以关闭此页，原记录会保留。")}
        draft?.let{Text("本次参考 ${it.optInt("selected")}/${it.optInt("available")} 条记忆（个人/群聊、对话/剧情均可选入）",style=MaterialTheme.typography.bodySmall)
            if(it.optString("error").isNotBlank())Text(it.optString("error"),color=MaterialTheme.colorScheme.error)
            if(ready){Text(it.optString("explanation"));if(it.optString("conflicts").isNotBlank())Text("需你决定："+it.optString("conflicts"))
                OutlinedTextField(location,{location=it.take(100)},modifier=Modifier.fillMaxWidth(),label={Text("地点")});OutlinedTextField(time,{time=it.take(100)},label={Text("剧情时间")},modifier=Modifier.fillMaxWidth())
                OutlinedTextField(event,{event=it.take(600)},modifier=Modifier.fillMaxWidth(),label={Text("当前情境")},minLines=2)
                OutlinedTextField(goals,{goals=it.take(600)},modifier=Modifier.fillMaxWidth(),label={Text("待发展话题／目标")},minLines=2)
                OutlinedTextField(opening,{opening=it.take(1200)},modifier=Modifier.fillMaxWidth(),label={Text("共同开场（可修改）")},minLines=4)
            }
            TextButton(onClick={sources=!sources}){Text(if(sources)"收起参考来源"else"查看本次参考来源")}
            if(sources)SelectionContainer{Text(it.optJSONArray("sources")?.let{rows->(0 until rows.length()).joinToString("\n\n"){i->val s=rows.getJSONObject(i);"${s.optString("actor")} · ${s.optString("source")} · ${memoryOriginLabel(s.optString("mode"))}\n${s.optString("text")}"}}.orEmpty())}
        }
        TextButton(enabled=!active&&c.interaction.blendMemories,onClick={vm.generateRoomScene(owner)}){Text(if(ready)"重新生成一份草稿"else if(draft!=null)"继续或重试生成"else"生成场景草稿")}
        if (draft != null && !active) {
            TextButton(enabled = !vm.busy, onClick = { vm.rejectRoomScene(owner, close) }) { Text("拒绝并移除草稿") }
        }
        if(!c.interaction.blendMemories)Text("请先在互动设置中开启综合成员记忆。")
        if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
    }},confirmButton={TextButton(enabled=ready&&!active&&!vm.busy&&c.interaction.blendMemories,onClick={try{vm.useRoomScene(owner,SceneState(location,time,event,goals),opening){close()}}catch(e:Exception){error=e.message.orEmpty()}}){Text("确认导入此场景")}},dismissButton={TextButton(onClick=close){Text("稍后查看")}})
}

@Composable
internal fun ForceRoomSceneDialog(vm: ChatViewModel, room: Conversation, close: () -> Unit) {
    var location by remember(room.id) { mutableStateOf(room.scene.location) }
    var time by remember(room.id) { mutableStateOf(room.scene.time) }
    var event by remember(room.id) { mutableStateOf("") }
    var goals by remember(room.id) { mutableStateOf("") }
    val scene = SceneState(location.trim(), time.trim(), event.trim(), goals.trim())
    AlertDialog(
        onDismissRequest = close,
        title = { Text("强制切换场景与剧情") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("立即以这里填写的内容作为新场景。旧聊天仍可回看，角色从新情境继续。")
                OutlinedTextField(location, { location = it.take(100) }, label = { Text("新地点") },modifier=Modifier.fillMaxWidth())
                OutlinedTextField(time, { time = it.take(100) }, label = { Text("剧情时间") },modifier=Modifier.fillMaxWidth())
                OutlinedTextField(event, { event = it.take(600) }, label = { Text("新事件／开场情境") }, minLines = 2,modifier=Modifier.fillMaxWidth())
                OutlinedTextField(goals, { goals = it.take(600) }, label = { Text("接下来要发展的方向") }, minLines = 2,modifier=Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(enabled = scene != SceneState() && !vm.busy, onClick = { vm.replaceRoomScene(room.id, scene, close) }) {
                Text("立即切换")
            }
        },
        dismissButton = { TextButton(onClick = close) { Text("取消") } }
    )
}
