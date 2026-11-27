package com.mrfeng.kivotoschat

import androidx.compose.runtime.*
import androidx.compose.material3.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

internal fun Conversation.latestReplyFloor(lane:String)=messages.lastOrNull{
    it.mode==lane && !it.mine && !it.scriptHidden && it.status in setOf("complete","proactive") && it.text.isNotBlank()
}

internal fun Conversation.withResetContext(at:Long)=copy(contextResetAt=at,contextSummary="",summaryDraft="",automaticSummary="",summaryThroughId="",
    branchHistory=branchHistory.copy(memories=emptyList()),memoryLearning=memoryLearning.copy(dialogueThrough="",storyThrough="",ignored=emptyList(),blockedSources=emptyList()),
    stageRoute=if(messages.any{it.time>at})stageRoute else null,
    sharedEvents=emptyList(),pendingEvents=emptyList(),sceneProposal=null,castProposal=null)
internal fun Conversation.withoutFloors(ids:Set<String>):Conversation {
    if(ids.isEmpty())return this
    return copy(messages=messages.filterNot{it.id in ids}.map{if(it.replyToId in ids)it.copy(replyToId="") else it},
        memories=memories.filterNot{it.sourceIds.any(ids::contains)},
        pendingMemories=pendingMemories.filterNot{it.evidence.any{e->e.messageId in ids}},
        automaticSummary="",summaryThroughId="",summaryDraft="")
}

@Composable internal fun FloorModelPicker(vm:ChatViewModel,id:String,select:(String)->Unit){
    val profiles by produceState<List<ApiProfile>>(emptyList(),vm.config){value=vm.configStore.loadProfiles().profiles}
    var expanded by remember {mutableStateOf(false)}
    Box{
        OutlinedButton(onClick={expanded=true}){Text(profiles.firstOrNull{it.id==id}?.let{it.name+" · "+it.config.model} ?: if(id.isBlank())"默认模型 · "+vm.config.model else "重新选择模型")}
        DropdownMenu(expanded,{expanded=false}){
            DropdownMenuItem(text={Text("默认模型 · "+vm.config.model)},onClick={expanded=false;select("")})
            profiles.forEach{p->DropdownMenuItem(text={Text(p.name+" · "+p.config.model)},onClick={expanded=false;select(p.id)})}
        }
    }
}
@Composable internal fun RoomModelDialog(vm:ChatViewModel,room:Conversation,close:()->Unit){
    var id by remember(room.id){mutableStateOf(vm.roomProfile(room.id))}
    AlertDialog(onDismissRequest=close,title={Text("本会话的 API 模型")},text={FloorModelPicker(vm,id){id=it}},confirmButton={TextButton(onClick={vm.setRoomProfile(room.id,id);close()}){Text("保存")}},dismissButton={TextButton(onClick=close){Text("取消")}})
}
@Composable internal fun FloorDeleteDialog(vm:ChatViewModel,room:Conversation,close:()->Unit){
    var ids by remember(room.id,room.mode){mutableStateOf(emptySet<String>())}
    var confirm by remember {mutableStateOf(false)}
    val floors=remember(room.messages,room.mode){room.messages.filter{it.mode==room.mode && it.status !in setOf("withdrawn","context") && !it.scriptHidden}.asReversed()}
    AlertDialog(onDismissRequest=close,title={Text(if(confirm)"永久删除所选的 "+ids.size+" 条消息？" else "选择要删除的楼层")},text={
        if(confirm)Text("删除后将从聊天记录和后续对话上下文中移除。") else LazyColumn(Modifier.heightIn(max=460.dp)){
            items(floors,key={it.id}){m->
                val checked=m.id in ids
                Row(Modifier.fillMaxWidth().toggleable(checked){ids=if(it)ids+m.id else ids-m.id}.padding(vertical=6.dp)){
                    Checkbox(checked,null)
                    Column(Modifier.padding(start=8.dp)){Text(if(m.mine)"我" else m.speaker.ifBlank{room.name},style=MaterialTheme.typography.labelMedium);Text(m.text,maxLines=3)}
                }
            }
        }
    },confirmButton={TextButton(enabled=ids.isNotEmpty()&&!vm.busy,onClick={if(confirm)vm.deleteFloors(room.id,room.mode,ids,close) else confirm=true}){Text("删除（"+ids.size+"）")}},dismissButton={TextButton(onClick={if(confirm)confirm=false else close()}){Text(if(confirm)"返回选择" else "取消")}})
}
