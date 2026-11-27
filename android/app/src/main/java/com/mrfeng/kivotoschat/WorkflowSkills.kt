package com.mrfeng.kivotoschat

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

internal data class WorkflowSkill(val id:String=UUID.randomUUID().toString(),val name:String,val steps:List<ComputerWorkflowDraft>,val sourceWorkflow:String="",val revision:Int=1)
internal fun validateWorkflowSkill(s:WorkflowSkill){
    require(UUID.fromString(s.id).toString()==s.id && s.name.trim().length in 1..60 && s.steps.size in 2..6)
    require(s.sourceWorkflow.isBlank() || UUID.fromString(s.sourceWorkflow).toString()==s.sourceWorkflow)
    require(s.revision in 1..1000000)
    workflowSkillParameterNames(s)
    s.steps.forEach{d->
        require(d.title.trim().length in 1..60){"步骤标题需为1至60字，请缩短标题或参数。"}
        require(d.goal.trim().length in 1..1000){"步骤要求需为1至1000字，请缩短要求或参数。"}
        require(d.kind in workflowKinds)
        require(d.output.isEmpty() || (d.kind=="computer_documents" && validDocumentPath(d.output)))
        if(d.kind=="computer_documents")require(validDocumentPath(d.output))
    }
}
internal fun workflowSkillFromTasks(tasks:List<AssistantTask>,flow:String,name:String):WorkflowSkill {
    val rows=computerWorkflowRows(tasks,flow)
    require(rows.all(::workflowAutoStepSucceeded)){"只有全部步骤取得成功结果的流程才能保存技能。"}
    return WorkflowSkill(name=name.trim(),sourceWorkflow=flow,steps=rows.map{t->
        val goal=t.originalRequest.ifBlank{t.instruction.substringBefore("\n文档相对路径：")}
        val output=if(t.kind=="computer_documents")t.instruction.substringAfter("\n文档相对路径：","").substringBefore("（创建时") else ""
        ComputerWorkflowDraft(t.name.substringAfter("${t.workflowStep}/${t.workflowCount} ",t.name).take(60),goal,t.kind,output)
    }).also(::validateWorkflowSkill)
}

@Composable internal fun WorkflowSkillsDialog(vm:ChatViewModel,owner:String,reuse:(WorkflowSkill,List<ComputerWorkflowDraft>)->Unit,newWorkflow:()->Unit,showWorkflows:()->Unit,close:()->Unit){
    val c=vm.conversations.firstOrNull{it.id==owner}
    var deleting by remember{mutableStateOf<WorkflowSkill?>(null)}
    var using by remember{mutableStateOf<WorkflowSkill?>(null)}
    var editing by remember{mutableStateOf<WorkflowSkill?>(null)}
    var copying by remember{mutableStateOf<WorkflowSkill?>(null)}
    copying?.let{skill->WorkflowSkillCopyDialog(vm,owner,skill){copying=null};return}
    using?.let{skill->WorkflowSkillUseDialog(vm,owner,skill,{drafts->using=null;reuse(skill,drafts)}){using=null};return}
    editing?.let{skill->WorkflowSkillEditDialog(vm,owner,skill){editing=null};return}
    deleting?.let{s->AlertDialog(onDismissRequest={deleting=null},title={Text("删除技能模板？")},text={Text("只删除“${s.name}”模板，原任务、产物和已保存待办不变。")},confirmButton={TextButton(enabled=!vm.busy,onClick={vm.deleteWorkflowSkill(owner,s.id);deleting=null}){Text("确认删除")}},dismissButton={TextButton(onClick={deleting=null}){Text("取消")}})}
    TaskPage("本会话流程技能",close){
        Text("当前会话：${c?.name.orEmpty()} · ${c?.workflowSkills?.size ?: 0} 个模板。其他会话的模板可以在其技能库中明确选择复制过来。")
        Text("仅保存成功流程的步骤要求，不保存旧参考资料、产物正文、电脑地址或凭据。步骤本身若写有文件名/敏感值也会保存，请在复用前核对。选择只填入编辑器，不会执行。")
        Text("Office输出名每次重新生成；其他文件名、网页和桌面目标需重新检查。当前权限、电脑与确认规则不会继承旧授权。")
        if(c?.workflowSkills.isNullOrEmpty())Text("本会话还没有保存技能。先完成电脑分步任务，再点原流程卡片上的“保存成功流程为技能”。更新不会自动生成模板。")
        OutlinedButton(onClick=showWorkflows){Text("查看分步任务 · 保存成功流程")}
        TextButton(onClick=newWorkflow){Text("新建电脑分步任务")}
        c?.workflowSkills.orEmpty().forEach{s->Card(Modifier.fillMaxWidth().padding(vertical=4.dp)){Column(Modifier.padding(12.dp)){
            Text(s.name+" · v${s.revision}",style=MaterialTheme.typography.titleMedium)
            Text(if(s.sourceWorkflow.isBlank())"模板未绑定有效成功记录，需重新验收" else "来源成功流程：${s.sourceWorkflow.take(8)}")
            s.steps.forEachIndexed{i,d->Text("${i+1}. ${d.title} · ${workflowKinds[d.kind]}\n${d.goal}")}
            TextButton(enabled=!vm.busy,onClick={using=s}){Text("填写参数并预览 · 不执行")}
            TextButton(enabled=!vm.busy,onClick={editing=s}){Text("设置参数／编辑模板")}
            TextButton(onClick={copying=s}){Text("复制到其他会话")}
            TextButton(enabled=!vm.busy,onClick={deleting=s}){Text("删除模板")}
        }}}
    }
}
internal fun workflowSkillDrafts(skill:WorkflowSkill,values:Map<String,String> = emptyMap()):List<ComputerWorkflowDraft>{
    validateWorkflowSkill(skill)
    val names=workflowSkillParameterNames(skill)
    require(values.keys==names.toSet()){"参数未填全或含未知参数。"}
    require(values.values.all{it.trim().length in 1..300 && it.none{c->c.isISOControl()} && !it.contains("{{")&&!it.contains("}}")}){"参数需为1至300字单行文字，不能包含新的参数占位符。"}
    val expanded=skill.steps.map{it.copy(title=expandWorkflowParameters(it.title,values),goal=expandWorkflowParameters(it.goal,values))}
    validateWorkflowSkill(skill.copy(steps=expanded))
    val fresh=UUID.randomUUID().toString().take(8)
    val paths=expanded.mapIndexedNotNull{i,d->if(d.output.isNotBlank())d.output to "skill-$fresh-${i+1}."+d.output.substringAfterLast('.') else null}.toMap()
    return expanded.map{d->d.copy(goal=paths.entries.fold(d.goal){text,(old,new)->text.replace(old,new)},output=paths[d.output] ?: d.output)}.also{rows->
        validateWorkflowSkill(skill.copy(steps=rows))
        rows.filter{it.kind=="computer_documents"}.forEach{documentTaskInstruction(it.goal,it.output)}
    }
}
internal fun workflowSkillsJson(skills:List<WorkflowSkill>):JSONArray=JSONArray(skills.map{s->
    validateWorkflowSkill(s)
    JSONObject().put("version",1).put("id",s.id).put("name",s.name).put("revision",s.revision).put("sourceWorkflow",s.sourceWorkflow).put("steps",JSONArray(s.steps.map{d->JSONObject().put("title",d.title).put("goal",d.goal).put("kind",d.kind).put("output",d.output)}))
})
internal fun workflowSkillsFromJson(a:JSONArray?):List<WorkflowSkill>{
    if(a==null)return emptyList()
    require(a.length()<=20)
    return (0 until a.length()).map{i->val o=a.getJSONObject(i);require(o.getInt("version")==1);val steps=o.getJSONArray("steps");require(steps.length() in 2..6)
        WorkflowSkill(o.getString("id"),o.getString("name"),(0 until steps.length()).map{n->val d=steps.getJSONObject(n);ComputerWorkflowDraft(d.getString("title"),d.getString("goal"),d.getString("kind"),d.getString("output"))},o.optString("sourceWorkflow"),o.optInt("revision",1)).also(::validateWorkflowSkill)
    }.also{require(it.map{v->v.id}.distinct().size==it.size)}
}
