package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

internal fun workflowSaveApproval(tasks:List<AssistantTask>,flow:String,execute:Boolean):List<AssistantTask> = if(execute)computerWorkflowPlan(tasks,flow) else emptyList()
internal fun workflowSaveButton(execute:Boolean)=if(execute)"确认保存并连续执行"else"仅保存步骤，不执行"

@Composable internal fun WorkflowAutoStartChoice(value:Boolean,enabled:Boolean,change:(Boolean)->Unit){
    OutlinedCard(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
        Row{Checkbox(checked=value,onCheckedChange=change,enabled=enabled);Text("保存后立即执行，并连续执行后续步骤",Modifier.weight(1f))}
        Text(if(value)"点击下方确认即同意执行本页全部步骤；可能逐步产生API和搜索费用。前一步成功后自动进入下一步，失败、结果不明或授权不足即停。"else"只保存待办。之后可以逐步执行，或重新确认连续执行。",style=MaterialTheme.typography.bodySmall)
        Text("电脑与要求以本页为准。桌面步骤仍需电脑本地授权；暂停不能撤销已提交操作，重启App不会自动续跑。",style=MaterialTheme.typography.bodySmall)
    }}
}

@Composable internal fun WorkflowChatActions(vm:ChatViewModel,owner:String,flow:String,onOpenTask:(String)->Unit){
    var reviewing by remember(flow){mutableStateOf(false)}
    val active=vm.computerWorkflowOwner==owner&&vm.computerWorkflowRunningId==flow
    Row{
        if(active)TextButton(onClick={vm.pauseComputerWorkflow(owner,flow)}){Text("暂停后续步骤")}
        TextButton(onClick={reviewing=true}){Text("核对原步骤／继续")}
    }
    if(vm.computerWorkflowOwner==owner&&vm.computerWorkflowNoticeId==flow&&vm.computerWorkflowNotice.isNotBlank())Text(vm.computerWorkflowNotice,style=MaterialTheme.typography.bodySmall)
    if(reviewing)WorkflowResumeDialog(vm,owner,flow,onOpenTask){reviewing=false}
}

@Composable private fun WorkflowResumeDialog(vm:ChatViewModel,owner:String,flow:String,onOpenTask:(String)->Unit,close:()->Unit){
    val tasks=vm.conversations.firstOrNull{it.id==owner}?.assistantTasks.orEmpty()
    val rows=runCatching{computerWorkflowRows(tasks,flow)}
    // Retain exactly what the user opened; refuse changed requirements at confirmation.
    val shown=remember(owner,flow){runCatching{computerWorkflowPlan(tasks,flow)}.getOrNull()}
    val current=runCatching{computerWorkflowPlan(tasks,flow)}
    val active=vm.computerWorkflowRunningId.isNotBlank()
    TaskPage("原流程核对与继续",close){
        Text("原编号：${flow.take(8)} · ${chatWorkflowProgress(vm.conversations.firstOrNull{it.id==owner} ?: return@TaskPage,flow)}")
        Text("本页查询仅使用原编号，不重新执行。继续只执行尚未提交的剩余步骤；已提交或结果不明的步骤必须先核对。")
        rows.getOrNull().orEmpty().forEach{t->Card(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
            Text("第${t.workflowStep}步 · ${t.name}");TaskStatusBadge(t);Text(taskComputerLabel(t));Text(t.instruction)
            if(t.result.isNotBlank())Text("最近结果（节选）：\n${t.result.take(500)}")
            if(t.remoteTaskId.isNotBlank()&&t.status!="completed")TextButton(enabled=!vm.busy,onClick={
                if(t.workflowPython())vm.checkWorkflowPython(owner,t.id) else vm.checkRemoteTask(owner,t.id,false)
            }){Text("只读核对原步骤结果")}
            TextButton(onClick={onOpenTask(t.id)}){Text("查看完整结果与工具记录")}
        }}}
        rows.exceptionOrNull()?.message?.let{Text(it,color=MaterialTheme.colorScheme.error)}
        if(current.isFailure)Text(current.exceptionOrNull()?.message.orEmpty(),color=MaterialTheme.colorScheme.error)
        if(shown==null&&current.isSuccess)Text("结果刚刚更新，请返回后重新打开本页，再确认剩余步骤。")
        if(vm.computerWorkflowOwner==owner&&vm.computerWorkflowRunningId==flow)TextButton(onClick={vm.pauseComputerWorkflow(owner,flow)}){Text("暂停后续，当前步骤继续等待结果")}
        if(shown!=null){
            Text("确认后连续执行剩余${shown.size}步，可能产生模型与搜索费用；桌面仍需电脑授权。结果不明时停止，不自动重试。")
            Button(enabled=!vm.busy&&!active&&current.getOrNull()==shown,onClick={vm.startComputerWorkflow(owner,shown);close()}){Text("确认以上要求，继续剩余步骤")}
        }
    }
}
