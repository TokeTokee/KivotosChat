package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

internal data class FlowOverviewRow(val id:String,val title:String,val engine:String,val state:String,val summary:String)
internal fun flowOverviewRows(c:Conversation,source:String,remote:JSONArray?):List<FlowOverviewRow>{
    val computers=c.assistantTasks.filter{it.workflowId.isNotBlank()}.groupBy{it.workflowId}.map{(id,tasks)->
        val state=when{
            runCatching{computerWorkflowRows(tasks,id).all(::workflowAutoStepSucceeded)}.getOrDefault(false)->"已完成"
            tasks.any{it.status=="running"}->"执行中"
            runCatching{computerWorkflowPlan(tasks,id)}.isSuccess->"待确认"
            else->"需处理"
        }
        FlowOverviewRow(id,tasks.first().workflowName,"computer",state,chatWorkflowProgress(c,id))
    }
    val values=remote?.let{a->
        val rows=(0 until a.length()).map{a.getJSONObject(it)}
        rows.forEach{r->val id=r.getString("id");require(java.util.UUID.fromString(id).toString()==id);require(r.opt("state") is String&&r.getString("state").length in 1..40)}
        require(rows.map{it.getString("id")}.distinct().size==rows.size){"服务器返回重复流程编号，未采用状态。"}
        rows.associateBy{it.getString("id")}
    }.orEmpty()
    val production=c.messages.mapNotNull{workflowLinkId(it.detail,source)}.distinct().map{id->
        val row=values[id];val staged=stagedFlowLink(c,source,id)
        val state=when(row?.optString("state")){"complete"->if(staged==null)"已完成"else if(staged.computerFlow.isBlank())"需交接"else computers.firstOrNull{it.id==staged.computerFlow}?.state ?: "需处理";"running"->"执行中";"draft"->"待确认";null->"未核对";else->"需处理"}
        FlowOverviewRow(id,staged?.intent?.workflowTitle ?: "制作依赖流程","production",state,
            if(row==null)"尚未从原服务器取回状态，不代表任务未执行。"else "制作阶段：${workflowState(row.getString("state"))}"+(staged?.let{if(it.computerFlow.isBlank())"；电脑阶段尚未建立"else"；电脑阶段 ${it.computerFlow.take(8)}"} ?: ""))
    }
    return production.reversed()+computers.reversed()
}

@Composable internal fun WorkflowLinkedComputerDialog(vm:ChatViewModel,owner:String,flow:String,close:()->Unit){
    var detail by remember{mutableStateOf<String?>(null)}
    ComputerWorkflowsDialog(vm,owner,onOpenTask={detail=it},initialWorkflowId=flow,dismiss=close)
    detail?.let{id->val t=vm.conversations.firstOrNull{it.id==owner}?.assistantTasks?.firstOrNull{it.id==id}
        AlertDialog(onDismissRequest={detail=null},title={Text(t?.name ?: "原记录已移除")},text={Column(Modifier.heightIn(max=520.dp).verticalScroll(rememberScrollState())){
            if(t!=null){Text("原电脑编号：${t.remoteTaskId.ifBlank{"尚未提交"}}\n状态：${taskLabel(t)}")
                if(t.remoteTaskId.isNotBlank())TextButton(enabled=!vm.busy,onClick={vm.checkRemoteTask(owner,id,false)}){Text("只读核对原编号")}
                androidx.compose.foundation.text.selection.SelectionContainer{Text("结果：\n${t.result}\n详情：\n${t.detail}\n工具回执：\n${t.toolReceipt}")}
            }
        }},confirmButton={TextButton(onClick={detail=null}){Text("返回原流程")}})
    }
}

@Composable @OptIn(ExperimentalLayoutApi::class) internal fun WorkflowOverviewDialog(vm:ChatViewModel,owner:String,close:()->Unit){
    val cfg=remember{vm.cloudConfig.copy()};val source=companionSourceKey(cfg);val scope=rememberCoroutineScope()
    var remote by remember{mutableStateOf<JSONArray?>(null)};var checking by remember{mutableStateOf(false)}
    var notice by remember{mutableStateOf("制作流程尚未查询，电脑流程显示本机最近记录。")}
    var checkedAt by remember{mutableStateOf("")};var filter by rememberSaveable{mutableStateOf("全部")}
    var computer by remember{mutableStateOf<String?>(null)};var production by remember{mutableStateOf<String?>(null)}
    computer?.let{id->WorkflowLinkedComputerDialog(vm,owner,id){computer=null};return}
    production?.let{id->WorkflowResultsDialog(vm,id){production=null};return}
    val c=vm.conversations.firstOrNull{it.id==owner} ?: return
    val rows=flowOverviewRows(c,source,remote)
    TaskPage("本会话流程总览",close){
        Text(c.name,style=MaterialTheme.typography.titleLarge)
        Text("电脑分步任务与制作依赖流程集中显示。读取状态不会执行、恢复或重做流程；制作状态以最近一次原服务器查询为准。")
        Text(notice);if(checkedAt.isNotBlank())Text("最近核对：$checkedAt")
        OutlinedButton(enabled=!checking,onClick={checking=true;scope.launch{try{
            require(companionSourceKey(vm.cloudConfig)==source){"连接已变化，请关闭后回原服务器重新打开。"}
            val response=workshopRpc(cfg,JSONObject().put("action","workflow-list"))
            require(companionSourceKey(vm.cloudConfig)==source){"查询期间连接变化，未采用结果。"}
            val incoming=response.getJSONArray("workflows");flowOverviewRows(c,source,incoming)
            remote=incoming;checkedAt=java.text.SimpleDateFormat("MM-dd HH:mm:ss",java.util.Locale.CHINA).format(java.util.Date());notice="已只读读取制作流程；没有重新执行。"
        }catch(e:CancellationException){throw e}catch(e:Exception){notice="未完成查询：${e.message.orEmpty()}。保留上次结果，其状态可能已变化。"}finally{checking=false}}}){Text(if(checking)"只读查询中…"else"刷新原服务器制作流程状态")}
        FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)){listOf("全部","待确认","执行中","需处理","需交接","已完成","未核对").forEach{f->FilterChip(filter==f,{filter=f},label={Text("$f · ${if(f=="全部")rows.size else rows.count{it.state==f}}")})}}
        val visible=rows.filter{filter=="全部"||it.state==filter}
        if(visible.isEmpty())Text("此分类暂无流程。可直接在聊天中提出分步目标。")
        visible.forEach{row->OutlinedCard(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
            Text(row.title,style=MaterialTheme.typography.titleMedium)
            Text("${if(row.engine=="computer")"电脑"else"制作"} · ${row.id.take(8)} · ${row.state}");Text(row.summary)
            TextButton(onClick={if(row.engine=="computer")computer=row.id else production=row.id}){Text(if(row.engine=="computer")"打开原电脑流程"else"查询原流程／产物与交接")}
        }}}
    }
}
