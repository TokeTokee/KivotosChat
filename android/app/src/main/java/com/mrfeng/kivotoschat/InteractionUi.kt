package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable internal fun CreateWorldDialog(vm:ChatViewModel,close:()->Unit,created:(String)->Unit){
    var name by remember{mutableStateOf("自由世界")};var premise by remember{mutableStateOf("")};var roles by remember{mutableStateOf(emptySet<String>())}
    var blend by remember{mutableStateOf(false)};var sync by remember{mutableStateOf(true)}
    val candidates=vm.rolesInWorldline().filter{it.members.isEmpty()&&it.interaction.kind!="world"&&!it.temporary}
    AlertDialog(onDismissRequest=close,title={Text("创建自由世界")},text={Column(Modifier.verticalScroll(rememberScrollState())){
        OutlinedTextField(name,{name=it.take(80)},label={Text("世界名称")})
        OutlinedTextField(premise,{premise=it.take(6000)},label={Text("世界背景／开场地点与情境")},minLines=3)
        RoomMemorySwitches(blend,sync,{blend=it},{sync=it})
        Text("选择最初在场的人物（1—12位）；以后可按设定入场或离场。不会改变原角色的聊天。")
        candidates.forEach{c->Row{Checkbox(c.id in roles,{if(it&&roles.size<12)roles=roles+c.id else if(!it)roles=roles-c.id});Text(c.name,Modifier.padding(top=12.dp))}}
        Text("创建后先发送你的开场行动，或从“更多→自由世界互动”点“继续世界”。模型可安排人物交谈、动作、环境变化，不能替你决定行为。")
    }},confirmButton={TextButton(enabled=!vm.busy&&name.isNotBlank()&&roles.isNotEmpty(),onClick={vm.createFreeWorld(name,premise,roles,blend,sync){id->close();created(id)}}){Text("创建世界")}},dismissButton={TextButton(onClick=close){Text("取消")}})
}
