package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.util.UUID

internal fun copyWorkflowSkillBetweenConversations(all:List<Conversation>,sourceOwner:String,shown:WorkflowSkill,targetOwner:String,targetName:String,name:String):List<Conversation>{
    require(sourceOwner!=targetOwner){"请选择其他会话。"}
    val source=all.firstOrNull{it.id==sourceOwner} ?: error("来源会话已删除。")
    requireCurrentWorkflowSkill(source.workflowSkills.firstOrNull{it.id==shown.id},shown)
    val target=all.firstOrNull{it.id==targetOwner} ?: error("目标会话已删除。")
    require(target.name==targetName){"目标会话名称已变化，请重新选择。"}
    require(target.workflowSkills.size<20){"目标会话已有20个模板，请先清理。"}
    require(target.workflowSkills.none{it.name==name.trim()}){"目标会话已有同名技能，请更换名称；不会覆盖原模板。"}
    val copied=shown.copy(id=UUID.randomUUID().toString(),name=name.trim(),sourceWorkflow="").also(::validateWorkflowSkill)
    return all.map{if(it.id==targetOwner)it.copy(workflowSkills=it.workflowSkills+copied)else it}
}

@Composable internal fun WorkflowSkillCopyDialog(vm:ChatViewModel,sourceOwner:String,skill:WorkflowSkill,close:()->Unit){
    var target by remember{mutableStateOf<Pair<String,String>?>(null)}
    var name by remember{mutableStateOf(skill.name)}
    var notice by remember{mutableStateOf("")}
    var saving by remember{mutableStateOf(false)}
    var success by remember{mutableStateOf("")}
    TaskPage("复制技能到其他会话",{if(!saving)close()}){
        if(success.isNotBlank()){
            Text(success,style=MaterialTheme.typography.titleMedium)
            Text("切换到目标会话，点“工具 → 技能模板库”即可查看。副本尚未执行，目标会话的权限保持原样。")
            Button(onClick=close){Text("返回来源技能库")}
            return@TaskPage
        }
        Text("来源：${vm.conversations.firstOrNull{it.id==sourceOwner}?.name.orEmpty()} · ${skill.name} v${skill.revision}")
        Text("只复制下面的步骤模板，不复制聊天、旧参考资料、任务产物、凭据或授权。步骤中直接写出的私人信息和文件名仍会复制，请核对。副本可独立修改，之后不会同步覆盖。")
        Text("选择目标会话",style=MaterialTheme.typography.titleMedium)
        val candidates=vm.conversations.filter{it.id!=sourceOwner}
        if(candidates.isEmpty())Text("目前没有其他会话，请先创建角色或群聊。")
        candidates.forEach{c->OutlinedButton(enabled=!saving,onClick={target=c.id to c.name;notice=""},modifier=Modifier.fillMaxWidth()){
            Text((if(target?.first==c.id)"已选 · " else "选择 · ")+c.name+" · ${c.id.take(8)} · ${c.workflowSkills.size}/20")
        }}
        OutlinedTextField(name,{name=it;notice=""},enabled=!saving,label={Text("副本名称（1至60字）")},modifier=Modifier.fillMaxWidth())
        Text("复制内容预览",style=MaterialTheme.typography.titleMedium)
        skill.steps.forEachIndexed{i,d->Card(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp)){
            Text("${i+1}. ${d.title} · ${workflowKinds[d.kind]}");Text(d.goal)
            if(d.output.isNotBlank())Text("原输出模板：${d.output}；实际复用时会重新生成文件名。")
        }}}
        target?.let{t->Text("将保存到：${t.second} · ${t.first.take(8)}。不会自动开启文件助手或执行任务。")}
        if(notice.isNotBlank())Text(notice,color=MaterialTheme.colorScheme.error)
        Button(enabled=!saving&&target!=null&&name.trim().length in 1..60,onClick={
            val t=target ?: return@Button
            saving=true
            vm.copyWorkflowSkill(sourceOwner,skill,t.first,t.second,name,done={saving=false;success="已保存副本到 ${t.second} · ${t.first.take(8)}"},failed={notice=it;saving=false})
        }){Text(if(saving)"正在保存副本…" else "确认复制模板 · 不执行")}
    }
}
