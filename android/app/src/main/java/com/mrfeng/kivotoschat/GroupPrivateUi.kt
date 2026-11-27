package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable internal fun GroupPrivateLinks(vm:ChatViewModel,c:Conversation,message:ChatMessage){
    vm.groupPrivateRevision
    val origin=groupPrivateData(message)
    var detail by remember(message.id){mutableStateOf(false)}
    if(origin!=null){
        TextButton(onClick={detail=true}){Text("由群聊话题发起 · 查看缘由")}
        if(detail)AlertDialog(onDismissRequest={detail=false},title={Text("这条私聊从哪里来")},text={Column(Modifier.heightIn(max=400.dp).verticalScroll(rememberScrollState())){
            Text(origin.optString("reason").ifBlank{"角色根据群里发生的事主动联系你。"});Text("不占原主动联系额度。")
            origin.optJSONArray("sources")?.let{rows->repeat(rows.length()){i->Text(rows.getJSONObject(i).optString("speaker")+"："+rows.getJSONObject(i).optString("text"))}}
        }},confirmButton={TextButton(onClick={detail=false;val group=vm.conversations.firstOrNull{it.id==origin.optString("sourceGroup")};val id=origin.optJSONArray("sources")?.optJSONObject(0)?.optString("id");if(group!=null&&!id.isNullOrBlank())vm.openConversationMessage(group.id,"dialogue",id)}){Text("回到群内原文")}},dismissButton={TextButton(onClick={detail=false}){Text("关闭")}})
    }
    if(c.members.isNotEmpty())vm.groupPrivateRows(c.id).filter{it.optString("state")=="sent"&&it.optJSONArray("sources")?.let{a->(0 until a.length()).any{i->a.getJSONObject(i).optString("id")==message.id}}==true}.takeLast(3).forEach{j->
        val target=vm.conversations.firstOrNull{it.id==j.optString("target")}
        if(target!=null)TextButton(onClick={vm.openConversationMessage(target.id,"dialogue",groupPrivateMessageId(j))}){Text(target.name+" 因这段话发来私聊 →")}
    }
}
