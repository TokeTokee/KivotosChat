package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun MemoryLearningDialog(vm:ChatViewModel,owner:String,close:()->Unit) {
    val c=vm.conversations.firstOrNull {it.id==owner}
    if(c==null)return
    var enabled by remember(owner,c.memoryLearning.enabled){mutableStateOf(c.memoryLearning.enabled)}
    var interval by remember(owner,c.memoryLearning.interval){mutableStateOf(c.memoryLearning.interval)}
    var autoSave by remember(owner,c.memoryLearning.autoSave){mutableStateOf(c.memoryLearning.autoSave)}
    var notice by remember {mutableStateOf("")}
    AlertDialog(onDismissRequest={if(!vm.busy)close()},title={Text("自动记忆与关系约定")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
        Text("开启后，明确偏好、称呼及有双方原文依据的角色关系及时核对；其他信息按下面的条数随正常回复整理。")
        Row {Switch(checked=enabled,onCheckedChange={enabled=it},enabled=!vm.busy);Text("本会话自动记忆",Modifier.padding(top=12.dp))}
        Row {Switch(checked=autoSave,onCheckedChange={autoSave=it},enabled=enabled&&!vm.busy);Text("明确内容直接保存，冲突先审核",Modifier.padding(top=12.dp))}
        Text("关闭直接保存后，内容进入候选队列，确认后生效。关系约定按参与人分别记录，可点开查看双方当时的原话。")
        Text("每积累几条新用户消息检查一次")
        Row {listOf(4,8,12).forEach {n->FilterChip(selected=interval==n,onClick={interval=n},enabled=!vm.busy,label={Text("$n 条")})}}
        Text("对话与剧情分别累计。从最早未检查处按顺序处理，每批最多12条、合计16000字。单条超长时只分析前16000字，后面的消息仍可继续整理。每轮最多2条，待审队列最多12条；满额时需先处理候选。")
        Text("开启直接保存时，明确原话经过核对即可加入本会话长期记忆，可查看来源、关闭或删除；同主题变化和不能直接确认的内容仍待审。不自动创建共同事件或复制到其他角色私聊。")
        Text(if(vm.usesHermes(owner))"Hermes正常回复可附带记忆整理。漏字段时保留未检查消息，不自动追加推理；可在记忆页手动提取候选，由Hermes处理并按原编号恢复。" else "模型漏掉记忆字段时保留待检查消息，可最多额外补查一次当前API（可能产生费用，单次读取超时15秒，补查至少间隔一分钟）；补查失败不会撤回已经收到的正常回复。")
        Text("仅用于本机正常私聊、群聊和剧情回复；服务器主动消息、本机主动联系和电脑任务不触发自动整理。停用后已有候选保留，可继续审核或忽略。")
        Text("待审核${c.pendingMemories.size}条 · 当前已${if(c.memoryLearning.enabled)"开启" else "关闭"}")
        if(c.memoryLearning.enabled)Text("${modeLabel(c.mode)}新消息${memoryLearningFreshSources(c).size}/${c.memoryLearning.interval}条；下次正常回复时检查。")
        if(c.memoryLearning.notice.isNotBlank())Text(c.memoryLearning.notice)
        if(c.memoryLearning.checkedAt>0)Text("上次检查："+java.time.Instant.ofEpochMilli(c.memoryLearning.checkedAt).atZone(java.time.ZoneId.of("Asia/Shanghai")).toLocalDateTime().toString())
        if(notice.isNotBlank())Text(notice)
    }},confirmButton={TextButton(enabled=!vm.busy,onClick={vm.saveMemoryLearning(owner,enabled,interval,autoSave){notice=it}}){Text("保存设置")}},dismissButton={TextButton(enabled=!vm.busy,onClick=close){Text("关闭")}})
}
