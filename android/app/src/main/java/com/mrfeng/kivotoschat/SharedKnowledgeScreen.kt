package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun EventKnowledgeEditor(vm:ChatViewModel,owner:String,expected:SharedEvent,close:()->Unit) {
    var known by remember(owner,expected){mutableStateOf(expected.knownBy)}
    var search by remember {mutableStateOf("")}
    var notice by remember {mutableStateOf("")}
    val source=vm.conversations.firstOrNull {it.id==owner}
    val roles=(vm.rolesInWorldline(source?.worldline?.id ?: vm.activeWorldline).filter {it.members.isEmpty()}.map {GroupMember(it.id,it.name,"")}+source?.members.orEmpty()+source?.sceneCast.orEmpty()+
        expected.knownBy.filter {id->vm.conversations.none {it.id==id}}.map {GroupMember(it,"已删除/外部角色（${it.takeLast(6)}）","")}).distinctBy {it.id}
    AlertDialog(onDismissRequest={if(!vm.busy)close()},title={Text("谁知道这件事")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
        Text((if(expected.planned)"计划，尚未发生：" else "用户确认的事件：")+expected.text)
        Text("只把这段摘要作为指定角色后续回答的参考，不复制原私聊、不替你发送一条聊天。参与者保持知情；其他角色可授权为已被告知。")
        OutlinedTextField(search,{search=it.take(100)},label={Text("查找角色")},singleLine=true,modifier=Modifier.fillMaxWidth())
        roles.filter {it.name.contains(search,true)}.forEach {role->Row {
            Checkbox(checked=role.id in known,enabled=!vm.busy && role.id !in expected.participants,onCheckedChange={known=if(it)known+role.id else known-role.id})
            Column(Modifier.padding(top=8.dp)){Text(role.name);Text(if(role.id in expected.participants)eventKnowledgeLabel(expected,role.id) else if(role.id in known)"已被告知" else "未授权知情",style=MaterialTheme.typography.bodySmall)}
        }}
        Text("新增告知："+roles.filter {it.id in known-expected.knownBy}.joinToString("、"){it.name}.ifBlank {"无"})
        Text("停止后续共享："+roles.filter {it.id in expected.knownBy-known}.joinToString("、"){it.name}.ifBlank {"无"})
        Text("停止共享不删除已经生成的聊天、摘要或其他手动记忆，也不能让角色强制失忆。云端变更以同步确认状态为准。",style=MaterialTheme.typography.bodySmall)
        if(notice.isNotBlank())Text(notice)
    }},confirmButton={TextButton(enabled=!vm.busy && source!=null,onClick={vm.updateEventKnowledge(owner,expected,known){ok,msg->notice=msg;if(ok)close()}}){Text("确认知情范围")}},dismissButton={TextButton(enabled=!vm.busy,onClick=close){Text("取消")}})
}

@Composable
internal fun SharedKnowledgeDialog(vm:ChatViewModel,owner:String,close:()->Unit) {
    val c=vm.conversations.firstOrNull {it.id==owner}
    if(c==null){TaskPage("角色知情管理",close){Text("会话不存在。")};return}
    var allEvents by remember {mutableStateOf(false)}
    var query by remember {mutableStateOf("")}
    var editing by remember {mutableStateOf<Pair<String,SharedEvent>?>(null)}
    var confirmCloud by remember {mutableStateOf<Boolean?>(null)}
    var notice by remember {mutableStateOf("")}
    var recallDetails by remember {mutableStateOf(false)}
    val allowed=eligibleSharedEvents(vm.conversations,c).map {it.first to it.second.id}.toSet()
    val rows=vm.rolesInWorldline(c.worldline.id).flatMap {source->source.sharedEvents.map {source to it}}.filter {(source,e)->(allEvents || (source.id to e.id) in allowed) && e.text.contains(query,true)}.sortedByDescending {it.second.updatedAt}
    TaskPage("${c.name} · 自动关联与知情",{if(!vm.busy)close()}) {
        Text("世界书管理设定；自动关联提供本轮聊天参考；共同事件保留给你固定已确认的经历和计划。自动查到资料不代表当前角色原本就知情或亲历。")
        Card(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text("自动关联其他角色",style=MaterialTheme.typography.titleSmall)
            Row {Switch(checked=c.autoRoleRecall,enabled=!vm.busy,onCheckedChange={value->vm.persist(vm.conversations.map {if(it.id==owner)it.copy(autoRoleRecall=value) else it})});Text("聊天提到角色时自动查找",Modifier.padding(top=12.dp))}
            Text("普通话题按角色姓名/括号别名检索同模式最近2000条有效消息及已确认事件；明确问‘我给某角色发的最后一句’或‘她最近回复了什么’时直接读对应消息，不依赖关键词。每轮最多4条，不额外调用模型。摘录会随本轮回复发给当前聊天API。")
            Row {Switch(checked=c.allowRoleLookup,enabled=!vm.busy,onCheckedChange={value->vm.persist(vm.conversations.map {if(it.id==owner)it.copy(allowRoleLookup=value) else it})});Text("允许其他角色自动关联此会话",Modifier.padding(top=12.dp))}
            Text("用户说法、角色回复和已确认事件分别标注；不修改原知情名单。群聊/多人场景允许你本轮明确点名查询最后/最近消息，普通话题仍只用全体知情事件。长消息会标注截断。服务器主动消息仍沿用单独授权，不自动上传聊天摘录。",style=MaterialTheme.typography.bodySmall)
            vm.lastRoleRecall[draftKey(c.id,c.mode)]?.let {recall->
                Text("本次手机回复："+recall.notice)
                TextButton(onClick={recallDetails=!recallDetails}){Text(if(recallDetails)"收起关联来源" else "查看本次关联来源")}
                if(recallDetails)recall.hits.forEach {hit->OutlinedCard(Modifier.fillMaxWidth()){Column(Modifier.padding(10.dp)){
                    Text("${hit.role} · ${modeLabel(hit.mode)} · ${hit.kind}")
                    Text(hit.text)
                    if(hit.truncated)Text("长消息：这里只提供开头摘录，不能当作完整原消息。",style=MaterialTheme.typography.bodySmall)
                    Text("来源编号：${hit.id}",style=MaterialTheme.typography.bodySmall)
                }}}
            }
        }}
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            FilterChip(selected=!allEvents,onClick={allEvents=false},label={Text("当前会话可知")})
            FilterChip(selected=allEvents,onClick={allEvents=true},label={Text("全部事件（仅管理界面）")})
        }
        Text("当前按${modeLabel(c.mode)}及在场名单筛选；群聊/多人剧情仅注入全体在场角色都知情的事件。尚无独立故事世界，请勿混合不同故事线。",style=MaterialTheme.typography.bodySmall)
        OutlinedTextField(query,{query=it.take(200)},label={Text("查找事件")},singleLine=true,modifier=Modifier.fillMaxWidth())
        Card(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text("服务器主动消息",style=MaterialTheme.typography.titleSmall)
            Text(sharedEventSyncStatus(c))
            if(!vm.cloudStore.owns(owner))Text("先连接此角色的服务器主动联系，才可开启云端事件参考。")
            Row {Switch(checked=c.cloudSharedEvents,enabled=!vm.busy && c.members.isEmpty() && vm.cloudStore.owns(owner),onCheckedChange={confirmCloud=it});Text("允许使用本角色可知事件",Modifier.padding(top=12.dp))}
            val projection=sharedCloudProjection(vm.conversations,c.copy(cloudSharedEvents=true))
            Text("开启时最多同步12条、总计12KB摘要；当前可用${projection.eligible}条，预计同步${projection.records.length()}条。摘要不附来源私聊或完整知情名单；原有本角色聊天同步照常。",style=MaterialTheme.typography.bodySmall)
            if(projection.omitted>0)Text("${projection.omitted}条因条数/容量未进入本次云端集合；手机仍保留。")
            OutlinedButton(enabled=!vm.busy && vm.cloudStore.owns(owner),onClick={vm.queueSharedEventSync(owner);vm.syncPendingSharedEvents(force=true)}){Text("更新此角色云端摘要")}
            if(vm.sharedEventSyncNotice.isNotBlank())Text(vm.sharedEventSyncNotice)
        }}
        if(rows.isEmpty())Text("没有匹配事件。可在“共同事件”中先确认一条，再选择知情角色。")
        rows.forEach {(source,e)->OutlinedCard(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
            Text((if(e.planned)"计划 · " else "已发生 · ")+e.text)
            Text("来源会话：${source.name} · ${modeLabel(e.mode)}")
            Text("参与："+eventRoleNames(e.participants,vm.conversations,source))
            Text("仅被告知："+eventRoleNames(e.knownBy-e.participants,vm.conversations,source))
            Text("当前角色："+eventKnowledgeLabel(e,c.id)+if((source.id to e.id) !in allowed)"；当前会话不注入这条资料" else "；当前会话允许参考")
            TextButton(enabled=!vm.busy,onClick={editing=source.id to e}){Text("调整知情范围")}
        }}}
        if(notice.isNotBlank())Text(notice)
        Text("确认事件、更新知情和云端同步都不额外调用模型。云端待确认时可能仍保留旧摘要；已有聊天不撤销。",style=MaterialTheme.typography.bodySmall)
    }
    editing?.let {(source,e)->EventKnowledgeEditor(vm,source,e){editing=null}}
    confirmCloud?.let {enable->AlertDialog(onDismissRequest={confirmCloud=null},title={Text(if(enable)"允许服务器使用可知事件？" else "停止服务器事件参考？")},text={Column(Modifier.verticalScroll(rememberScrollState())){
        Text(if(enable)"把本角色被授权知道的事件摘要提供给现有服务器，仅供后续主动消息参考。不复制其他角色的原私聊；原有本角色最近聊天同步照常。本次同步不调用模型。" else "清空该角色云端请求中的共同事件集合；同步未确认前，服务器可能仍保留旧摘要。已生成消息不删除。")
        if(enable){val rows=sharedCloudProjection(vm.conversations,c.copy(cloudSharedEvents=true)).records;for(i in 0 until rows.length())Text("• "+rows.getJSONObject(i).getString("text"))}
    }},confirmButton={TextButton(enabled=!vm.busy,onClick={vm.setSharedEventCloudAccess(owner,enable){ok,msg->notice=msg;if(ok)confirmCloud=null}}){Text(if(enable)"允许并同步" else "关闭并同步")}},dismissButton={TextButton(onClick={confirmCloud=null}){Text("取消")}})}
}
