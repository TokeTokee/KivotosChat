package com.mrfeng.kivotoschat

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.UUID

internal fun duplicateRole(c: Conversation, name: String, includeContext: Boolean = false, includeMemory: Boolean = false,
    preserveStoryRecordIds: Boolean = false): Conversation {
    val newId=UUID.randomUUID().toString()
    val copiedMessages=if(includeContext)c.messages.filter{!it.taskPending && ((it.detail == STORY_SCENE_RECORD) ||
        it.status in setOf("complete","proactive") && (it.detail.isBlank()||it.detail.startsWith("story-auto:")||
            it.detail.startsWith("interaction:")||it.detail.startsWith("group-private:")))}else emptyList()
    val messageIds=copiedMessages.associate{it.id to UUID.randomUUID().toString()}
    val clonedThreads=mutableMapOf<String,String>()
    fun copyPlan(m:ChatMessage):PlanMark?{
        val mark=m.planMark ?: automaticPlanMark(m)?.copy(derived=true) ?: return null
        return if(preserveStoryRecordIds)mark else mark.copy(thread=clonedThreads.getOrPut(mark.thread){UUID.randomUUID().toString()},told=emptyList())
    }
    val history=copiedMessages.map{it.copy(planMark=copyPlan(it),id=messageIds.getValue(it.id),replyToId=messageIds[it.replyToId].orEmpty(),taskPending=false,detail=if(it.detail.startsWith("group-private:"))remapGroupPrivateDetail(it.detail,mapOf(c.id to newId))else if(it.detail.startsWith("story-auto:")||it.detail.startsWith("interaction:")||it.detail == STORY_SCENE_RECORD)it.detail else "",
        storyRecord = if (preserveStoryRecordIds) it.storyRecord else it.storyRecord?.remap(mapOf(c.id to newId)))}
    val priorMemoryIds = if (preserveStoryRecordIds) c.branchHistory.memories.map { it.id } else emptyList()
    val memoryIds = (c.memories.map { it.id } + priorMemoryIds).distinct().associateWith { UUID.randomUUID().toString() }
    fun copiedMemory(m:MemoryEntry):MemoryEntry {
        val evidence=m.autoEvidence.filter{it.messageId in messageIds}.map{it.copy(messageId=messageIds.getValue(it.messageId))}
        val retainsEvidence=m.autoEvidence.isNotEmpty() && evidence.size==m.autoEvidence.size
        return m.copy(id=memoryIds.getValue(m.id),subjects=m.subjects.map{if(it==c.id)newId else it},sourceIds=m.sourceIds.mapNotNull{messageIds[it]},sourceVersions=if(retainsEvidence)m.sourceVersions else emptyList(),autoEvidence=if(retainsEvidence)evidence else emptyList(),autoKind=if(retainsEvidence)m.autoKind else "")
    }
    require(name.trim().length in 1..80)
    return Conversation(id=newId,name=name.trim(),persona=c.persona,greeting=c.greeting,sourceCardJson=c.sourceCardJson,mode=c.mode,avatarId=c.avatarId,rolePreferences=c.rolePreferences,
        contactCard=c.contactCard.copy(autoMoments=false),
        worldBook=c.worldBook.copy(entries=c.worldBook.entries.map{it.copy(id=UUID.randomUUID().toString())}),members=c.members,
        scene=if(includeContext)c.scene else SceneState(),sceneCast=if(includeContext)c.sceneCast else emptyList(),
        contextSummary=if(includeContext)c.contextSummary else "",automaticSummary=if(includeContext)c.automaticSummary else "",summaryThroughId=if(includeContext)messageIds[c.summaryThroughId].orEmpty()else "",
        interaction=c.interaction.copy(version=0,syncToRoles=false,syncSince=0,memorySceneDraft="",memories=if(includeContext)c.interaction.memories.mapNotNull{m->messageIds[m.messageId]?.let{m.copy(messageId=it)}}else emptyList(),
            topics=if(includeContext)c.interaction.topics.mapNotNull{t->messageIds[t.source]?.let{t.copy(actor=if(t.actor==c.id)newId else t.actor,source=it,completedBy=messageIds[t.completedBy].orEmpty())}}else emptyList(),
            presence=if(includeContext)c.interaction.presence.mapNotNull{p->messageIds[p.source]?.let{p.copy(actor=if(p.actor==c.id)newId else p.actor,source=it)}}else emptyList()),
        memories=if(includeMemory)c.memories.map(::copiedMemory)else emptyList(),
        branchHistory = if (!preserveStoryRecordIds) BranchHistory() else BranchHistory(
            if (includeMemory && includeContext) c.branchHistory.memories.map {
                it.copy(id = memoryIds.getValue(it.id), previous = it.previous?.let(::copiedMemory))
            } else emptyList(),
            if (includeContext) c.branchHistory.books else emptyList()
        ),
        messages=if(includeContext)history else if(c.greeting.isBlank()||c.members.isNotEmpty())emptyList()else listOf(ChatMessage(text=renderCardText(c.greeting,name.trim()),mine=false,mode=c.mode)))
}
internal fun temporaryConversation(source: Conversation, mode: String): Conversation {
    require(source.members.isEmpty() && source.interaction.kind != "world")
    require(mode in setOf("story", "dialogue"))
    val context = source.copy(
        mode = mode,
        messages = source.messages.filter { it.mode == mode },
        scene = if (mode == "story") source.scene else SceneState(),
        sceneCast = if (mode == "story") source.sceneCast else emptyList(),
        interaction = InteractionSettings()
    )
    val copy = duplicateRole(context, source.name, includeContext = true, includeMemory = true)
    return copy.copy(
        temporary = true,
        autoRoleRecall = false,
        allowRoleLookup = false,
        autoCompact = source.autoCompact,
        messages = copy.messages.map { message ->
            message.copy(
                speakerId = if (message.speakerId == source.id) copy.id else message.speakerId,
                detail = if (message.detail.startsWith("group-private:")) "" else message.detail,
                knowledgeCitations = emptyList(), strictScene = null, confirmedStoryPosition = null, storyRecord = null
            )
        }
    )
}

internal fun toggleDirectorySelection(selected:Set<String>,id:String)=if(id in selected)selected-id else selected+id

@Composable internal fun RoleDirectoryActions(enabled:Boolean,editable:Boolean,settings:()->Unit,add:(String)->Unit){
    var plus by remember{mutableStateOf(false)}
    Box{
        val color=MaterialTheme.colorScheme.onSurface
        IconButton(enabled=enabled,onClick=settings,modifier=Modifier.semantics{contentDescription="设置"}){
            Canvas(Modifier.size(24.dp)){val center=Offset(size.width/2,size.height/2);drawCircle(color,size.width*.29f,center,style=Stroke(2.dp.toPx()));drawCircle(color,size.width*.11f,center,style=Stroke(1.6.dp.toPx()));for(i in 0..7){val a=Math.PI*i/4;val x=kotlin.math.cos(a).toFloat();val y=kotlin.math.sin(a).toFloat();drawLine(color,center+Offset(x*size.width*.31f,y*size.height*.31f),center+Offset(x*size.width*.44f,y*size.height*.44f),3.dp.toPx())}}
        }
    }
    Box{
        IconButton(enabled=enabled,onClick={plus=true},modifier=Modifier.semantics{contentDescription="新增角色"}){Text("＋",fontSize=30.sp)}
        DropdownMenu(plus,{plus=false}){listOf("create" to "手动创建角色","import" to "从角色卡批量创建","group" to "创建群聊","world" to "创建自由世界","online-quick" to "快速开关在线主动","offline-quick" to "快速开关离线主动","online-default" to "在线主动默认设置","offline-default" to "离线主动默认设置").forEach{(key,label)->DropdownMenuItem(text={Text(label)}, enabled = editable || key !in setOf("create", "import", "group", "world"),
            onClick={plus=false;add(key)})}}
    }
}
@Composable internal fun RoleDirectoryMenu(c:Conversation,editable:Boolean,pinned:Boolean,muted:Boolean,action:(String)->Unit,close:()->Unit,hasUnread:Boolean,archived:Boolean){
    AlertDialog(onDismissRequest=close,title={Text(c.name)},text={Column(Modifier.verticalScroll(rememberScrollState())){
        AppRow(if(pinned)"取消置顶"else"置顶会话", if(pinned)"已置顶"else"", selected=pinned){action("pin")}
        AppRow("消息免打扰", if(muted)"已开启 · 点此关闭"else"已关闭 · 点此开启", selected=muted){action("mute")}
        HorizontalDivider()
        if(hasUnread)TextButton(onClick={action("unread")}){Text("跳到首条未读")}
        if(hasUnread)TextButton(onClick={action("read")}){Text("标为已读")}
        TextButton(onClick={action("archive")}){Text(if(archived)"移出归档"else"归档会话")}
        if(relationshipRole(c)) TextButton(onClick={action("relationships")}){Text("角色关系环")}
        TextButton(enabled=editable,onClick={action("settings")}){Text(if(c.members.isEmpty())"角色设置"else"群聊设置")}
        TextButton(enabled=editable,onClick={action("copy")}){Text(if(c.members.isEmpty())"复制角色"else"复制群聊设定")}
        TextButton(onClick={action("tools")}){Text("工具与角色资料")}
        HorizontalDivider()
        TextButton(enabled=editable,onClick={action("delete")}){Text(if(c.members.isEmpty())"删除角色"else"删除群聊",color=MaterialTheme.colorScheme.error)}
    }},confirmButton={TextButton(onClick=close){Text("关闭")}})
}
@Composable internal fun CopyRoleDialog(vm:ChatViewModel,source:Conversation,close:()->Unit){
    var name by remember(source.id){mutableStateOf(source.name.take(74)+"（副本）")}
    var context by remember(source.id){mutableStateOf(false)}
    var memory by remember(source.id){mutableStateOf(false)}
    AlertDialog(onDismissRequest=close,title={Text("复制${if(source.members.isEmpty())"角色"else"群聊设定"}")},text={Column{
        OutlinedTextField(name,{name=it.take(80)},label={Text("副本名称")})
        Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){Checkbox(context,{context=it});Text("带上聊天上下文与当前剧情")}
        Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){Checkbox(memory,{memory=it});Text("带上已保存的长期记忆（${source.memories.size}条）")}
        Text("设定、头像、开场白、说话偏好和世界书始终复制。上下文包含已完成聊天、摘要和当前场景；记忆可单独选择。副本独立保存，不关联原任务、待审核记忆、QQ绑定或电脑权限。")
    }},confirmButton={TextButton(enabled=name.isNotBlank()&&!vm.busy,onClick={vm.copyDirectoryRole(source.id,name,context,memory,close)}){Text("创建副本")}},dismissButton={TextButton(onClick=close){Text("取消")}})
}
