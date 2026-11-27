package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun KnowledgeCloudControls(vm:ChatViewModel,c:Conversation,query:String,mode:String) {
    var choose by remember(c.id){mutableStateOf(false)}
    OutlinedCard(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
        Text("服务器主动消息引用资料",style=MaterialTheme.typography.titleMedium)
        Text("默认不上传。开启后仅把你勾选的启用资料正文、名称和模式范围同步到现有服务器，最多192KB；不附带文件路径。云端按话题最多引用4段。")
        Text(knowledgeCloudStatus(c.knowledgeCloud))
        Text("已选择${c.knowledgeBook.documents.count {it.id in c.knowledgeCloud.documentIds}}份；本机资料库关闭或资料暂停时，不再提供对应正文，需等服务器确认。已有聊天引用保留。")
        if(!vm.knowledgeCloudAvailable(c.id))Text("请先在会话菜单的‘服务器主动联系’连接本角色。")
        Row {
            Switch(c.knowledgeCloud.enabled,{on->if(on)choose=true else vm.saveKnowledgeCloud(c.id,false,c.knowledgeCloud.documentIds)},enabled=!vm.busy && vm.knowledgeCloudAvailable(c.id) && c.members.isEmpty())
            Text("允许服务器引用选定资料",Modifier.padding(top=12.dp))
        }
        TextButton(enabled=!vm.busy && vm.knowledgeCloudAvailable(c.id) && c.members.isEmpty(),onClick={choose=true}){Text("选择允许上传的资料")}
        TextButton(enabled=!vm.busy && vm.knowledgeCloudAvailable(c.id) && (c.knowledgeCloud.enabled || c.knowledgeCloud.pending || c.knowledgeCloud.syncedAt>0),onClick={vm.saveKnowledgeCloud(c.id,c.knowledgeCloud.enabled,c.knowledgeCloud.documentIds)}){Text("重新同步并核对回执")}
        OutlinedButton(enabled=!vm.busy && vm.knowledgeCloudAvailable(c.id),onClick={vm.previewCloudKnowledge(c.id,query,mode)}){Text("用下方问题预览云端检索")}
        vm.cloudKnowledgePreviews[c.id]?.let {SelectionContainer {Text(it)}}
    }}
    if(choose) {
        var ids by remember(c.id,c.knowledgeCloud.documentIds){mutableStateOf(c.knowledgeCloud.documentIds.intersect(c.knowledgeBook.documents.map {it.id}.toSet()))}
        val trial=c.copy(knowledgeCloud=c.knowledgeCloud.copy(enabled=true,documentIds=ids))
        val validation=runCatching {cloudRolePayload(trial,vm.outreachSettings(c.id),true,vm.conversations);knowledgeCloudContext(trial).toString().toByteArray(Charsets.UTF_8).size}
        AlertDialog(onDismissRequest={if(!vm.busy)choose=false},title={Text("选择服务器可用的资料")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)){
            Text("勾选即授权把这些资料的全文上传到已连接的服务器。仅用于本角色；不会自动勾选今后新增的资料。正文最多192KB，连同设定、聊天和世界书的整包最多240KB。关闭后发送清空请求，以服务器确认状态为准。需服务器v8。")
            if(!c.knowledgeBook.enabled)Text("本机资料库尚未开启，本次仅保存选择；开启并保存资料库设置后才同步正文。")
            c.knowledgeBook.documents.forEach {d->Row {Checkbox(d.id in ids,{on->ids=if(on)ids+d.id else ids-d.id},enabled=!vm.busy);Text(d.title+(if(d.enabled)"" else "（已暂停）"),Modifier.padding(top=12.dp))}}
            Text(validation.fold({"本次有效上传约$it / $MAX_CLOUD_KNOWLEDGE_BYTES 字节。"},{it.message.orEmpty()}))
        }},confirmButton={TextButton(enabled=!vm.busy && validation.isSuccess && ids.isNotEmpty(),onClick={vm.saveKnowledgeCloud(c.id,true,ids);choose=false}){Text("确认选择并开启同步")}},dismissButton={TextButton(enabled=!vm.busy,onClick={choose=false}){Text("取消")}})
    }
}
