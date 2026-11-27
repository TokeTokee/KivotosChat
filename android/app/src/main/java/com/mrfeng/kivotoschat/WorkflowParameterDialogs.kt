package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable internal fun WorkflowSkillUseDialog(vm:ChatViewModel,owner:String,skill:WorkflowSkill,ready:(List<ComputerWorkflowDraft>)->Unit,close:()->Unit){
    val names=remember(skill){workflowSkillParameterNames(skill)}
    var values by remember(skill){mutableStateOf(names.associateWith{""})}
    var preview by remember(skill){mutableStateOf<List<ComputerWorkflowDraft>?>(null)}
    var notice by remember(skill){mutableStateOf("")}
    TaskPage("填写技能参数",close){
        Text("${skill.name} · v${skill.revision}",style=MaterialTheme.typography.titleMedium)
        Text("参数只用于本次步骤，不保存为默认值。预览不会调用模型或执行任务；Office文件名会重新生成。")
        if(names.isEmpty())Text("此模板没有参数，请先预览所有步骤。")
        names.forEach{name->OutlinedTextField(value=values.getValue(name),onValueChange={v->values=values+(name to v);preview=null;notice=""},label={Text(name)},supportingText={Text("1至300字，单行")},singleLine=true,modifier=Modifier.fillMaxWidth())}
        Button(onClick={try{
            requireCurrentWorkflowSkill(vm.conversations.firstOrNull{it.id==owner}?.workflowSkills?.firstOrNull{it.id==skill.id},skill)
            preview=workflowSkillDrafts(skill,values);notice=""
        }catch(e:Exception){preview=null;notice=e.message ?: "无法预览，请检查参数。"}}){Text("生成完整预览 · 不执行")}
        if(notice.isNotBlank())Text(notice,color=MaterialTheme.colorScheme.error)
        preview?.let{rows->
            Text("本次完整步骤",style=MaterialTheme.typography.titleMedium)
            rows.forEachIndexed{i,d->Card(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                Text("${i+1}. ${d.title} · ${workflowKinds[d.kind]}")
                Text(d.goal)
                if(d.output.isNotBlank())Text("新输出文件：${d.output}")
            }}}
            Text("使用后返回分步任务编辑器，可继续核对本次参考资料、电脑及权限；还需保存与确认才能执行。")
            Button(onClick={try{
                requireCurrentWorkflowSkill(vm.conversations.firstOrNull{it.id==owner}?.workflowSkills?.firstOrNull{it.id==skill.id},skill)
                ready(rows)
            }catch(e:Exception){notice=e.message ?: "模板已变化，请重新打开。"}}){Text("使用这些步骤 · 进入编辑器")}
        }
    }
}

@Composable internal fun WorkflowSkillEditDialog(vm:ChatViewModel,owner:String,skill:WorkflowSkill,close:()->Unit){
    var name by remember(skill){mutableStateOf(skill.name)}
    var steps by remember(skill){mutableStateOf(skill.steps)}
    var notice by remember(skill){mutableStateOf("")}
    var saving by remember(skill){mutableStateOf(false)}
    val candidate=skill.copy(name=name.trim(),steps=steps)
    val validation=runCatching{validateWorkflowSkill(candidate);workflowSkillParameterNames(candidate)}
    TaskPage("编辑技能模板",{if(!saving)close()}){
        Text("步骤标题和要求可使用 {{主题}}、{{重点}} 等参数。同名参数只需填写一次，最多8个。例：围绕 {{主题}} 整理资料，重点关注 {{重点}}。")
        Text("只修改模板，不改变原任务。工具类型与输出路径保持不变；保存后增加版本号，原成功记录不再作为修改后模板的验收依据。")
        OutlinedTextField(value=name,onValueChange={name=it;notice=""},label={Text("技能名称（最多60字）")},enabled=!saving,modifier=Modifier.fillMaxWidth())
        steps.forEachIndexed{i,d->Card(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text("第${i+1}步 · ${workflowKinds[d.kind]}")
            OutlinedTextField(value=d.title,onValueChange={v->steps=steps.mapIndexed{n,row->if(n==i)row.copy(title=v)else row};notice=""},label={Text("步骤标题（展开后最多60字）")},enabled=!saving,modifier=Modifier.fillMaxWidth())
            OutlinedTextField(value=d.goal,onValueChange={v->steps=steps.mapIndexed{n,row->if(n==i)row.copy(goal=v)else row};notice=""},label={Text("步骤要求（展开后最多1000字）")},enabled=!saving,minLines=3,modifier=Modifier.fillMaxWidth())
            if(d.output.isNotBlank())Text("输出类型：${d.output.substringAfterLast('.')}；复用时自动生成新文件名。")
        }}}
        if(validation.isSuccess)Text("识别到的参数："+validation.getOrThrow().joinToString("、").ifEmpty{"无"})
        else Text(validation.exceptionOrNull()?.message?.takeUnless{it=="Failed requirement."} ?: "请核对技能名称、步骤标题和要求的长度。",color=MaterialTheme.colorScheme.error)
        if(notice.isNotBlank())Text(notice,color=MaterialTheme.colorScheme.error)
        Button(enabled=!saving&&validation.isSuccess&&(name.trim()!=skill.name||steps!=skill.steps),onClick={
            saving=true;notice=""
            vm.updateWorkflowSkill(owner,skill,name,steps,done={saving=false;close()},failed={notice=it;saving=false})
        }){Text(if(saving)"正在保存模板…" else "保存模板 · 不执行")}
    }
}
