package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable internal fun ChatWorkflowDialog(vm:ChatViewModel,owner:String,original:String,intent:TaskIntent,reviewId:String?,saved:(String)->Unit,close:()->Unit){
    var title by remember{mutableStateOf(intent.workflowTitle)}
    var steps by remember{mutableStateOf(intent.workflowSteps)}
    var notice by remember{mutableStateOf("")}
    var executeAfterSave by remember{mutableStateOf(true)}
    val destinationState by produceState<Result<ApiConfig>?>(null,owner,vm.desktopEnvironment){value=runCatching{vm.openClawStore.load()}}
    val destination=destinationState?.getOrNull()
    var saving by remember{mutableStateOf(false)}
    var using by remember{mutableStateOf<WorkflowSkill?>(null)}
    val c=vm.conversations.firstOrNull{it.id==owner} ?: return
    using?.let{skill->WorkflowSkillUseDialog(vm,owner,skill,{rows->title=skill.name;steps=rows;using=null;notice="已填入模板。请核对它是否完整覆盖本次原话；本次原话仍会作为参考保留。"}){using=null};return}
    TaskPage("聊天识别 · 建议分步任务",{if(!saving)close()}){
        Text("建议原因：${intent.reason}")
        Text("目标电脑：${desktopEnvironmentLabel(vm.desktopEnvironment)} · OpenClaw。请核对全部步骤和下方执行选项。前一步成功的结果会作为下一步参考，失败或结果不明会停止后续。")
        Text("本次原话：\n$original")
        if(steps.any{it.kind=="python"}){
            Text(if(vm.usesHermes(owner))"Python 由 Hermes 编写，在隔离执行器运行。" else "Python 由服务器配置的模型编写，在隔离执行器运行。")
            Text("工具之间通过已核对的文字交接，图片、Office 原件等可从各步骤的产物查看。",style=MaterialTheme.typography.bodySmall)
        }
        OutlinedTextField(title,{title=it},enabled=!saving,label={Text("流程名称（最多60字）")},modifier=Modifier.fillMaxWidth())
        suggestedWorkflowSkills(c,original,steps).takeIf{it.isNotEmpty()}?.let{skills->
            Text("相关技能模板（按本地文字和工具类型匹配）",style=MaterialTheme.typography.titleMedium)
            skills.forEach{s->TextButton(enabled=!saving,onClick={using=s}){Text("预览并填写：${s.name}")}}
        }
        steps.forEachIndexed{i,d->Card(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
            Text("${i+1}. ${workflowKinds[d.kind]}")
            var choosing by remember(i){mutableStateOf(false)}
            Box{TextButton(enabled=!saving,onClick={choosing=true}){Text("更换本步工具")};DropdownMenu(choosing,{choosing=false}){
                workflowKinds.forEach{(kind,label)->DropdownMenuItem(text={Text(label)},onClick={
                    steps=steps.mapIndexed{n,row->if(n==i)row.copy(kind=kind,output=if(kind=="computer_documents")row.output.ifBlank{"chat-${java.util.UUID.randomUUID().toString().take(8)}.docx"}else "")else row};choosing=false
                })}
            }}
            OutlinedTextField(d.title,{v->steps=steps.mapIndexed{n,row->if(n==i)row.copy(title=v)else row}},enabled=!saving,label={Text("步骤名称")},modifier=Modifier.fillMaxWidth())
            OutlinedTextField(d.goal,{v->steps=steps.mapIndexed{n,row->if(n==i)row.copy(goal=v)else row}},enabled=!saving,label={Text("本步要求")},minLines=2,modifier=Modifier.fillMaxWidth())
            if(d.output.isNotBlank())OutlinedTextField(d.output,{v->steps=steps.mapIndexed{n,row->if(n==i)row.copy(output=v)else row}},enabled=!saving,label={Text("新Office相对文件名")},modifier=Modifier.fillMaxWidth())
            if(steps.size>2)TextButton(enabled=!saving,onClick={steps=steps.filterIndexed{n,_->n!=i}}){Text("删除这一步")}
        }}}
        if(steps.size<6)OutlinedButton(enabled=!saving,onClick={steps=steps+ComputerWorkflowDraft("补充步骤","","text")}){Text("新增一步（最多6步）")}
        val issue=runCatching{
            validateChatWorkflow(title,steps)
            steps.forEach{
                if(it.kind=="python")require(vm.mobileToolEnabled(owner,"python")){"请先在此会话开启临时 Python。"}
                else requireAssistantCapability(c,it.kind)
            }
        }.exceptionOrNull()?.message
        if(issue!=null)Text(issue,color=MaterialTheme.colorScheme.error)
        if(notice.isNotBlank())Text(notice,color=MaterialTheme.colorScheme.error)
        WorkflowAutoStartChoice(executeAfterSave,!saving){executeAfterSave=it}
        if(destination==null)Text(if(destinationState==null)"正在读取电脑连接…"else"电脑连接未就绪，请到工具 → 连接与权限核对后重新打开。")
        Button(enabled=!saving&&issue==null&&destination!=null,onClick={saving=true;notice="";vm.confirmChatWorkflow(owner,original,title,steps,reviewId,executeAfterSave=executeAfterSave,expectedDestination=destination,done={saving=false;saved(it)},failed={saving=false;notice=it})}){Text(if(saving)"正在保存流程…"else workflowSaveButton(executeAfterSave))}
        Text("取消会保留待确认消息。不会把同一句话悄悄作为普通聊天发送，也不会重做旧任务。",style=MaterialTheme.typography.bodySmall)
    }
}
