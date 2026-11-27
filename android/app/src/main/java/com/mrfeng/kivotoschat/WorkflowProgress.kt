package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.json.JSONObject

internal data class WorkflowProgress(
    val state:String,
    val completed:Int,
    val total:Int,
    val current:String,
    val fileCount:Int,
    val computerReportState:String = "",
    val computerReportAvailable:Boolean = false
) {
    val running get() = state=="running" || computerReportState in setOf("queued","running")
    val computerReportLabel get() = when(computerReportState) {
        "queued" -> "等待主电脑领取 Word 报告"
        "running" -> "主电脑正在制作 Word 报告"
        "complete" -> if (computerReportAvailable) "主电脑 Word 已核验，可查看产物" else "主电脑 Word 已生成，文件已过保留期"
        "unknown" -> "主电脑报告结果未确认 · 按原编号核对"
        "failed", "expired", "cancelled" -> "主电脑报告未完成 · 查看详情"
        "planned" -> "已安排流程完成后交给主电脑"
        "not-queued" -> "主电脑报告未入队 · 查看详情"
        else -> ""
    }
    val label get() = when(state) {
        "complete" -> if(fileCount>0) "流程已完成" else "步骤已完成 · 暂无可用文件"
        "running" -> "分步任务进行中"
        else -> workflowState(state)
    }
}

internal fun workflowProgress(value:JSONObject):WorkflowProgress {
    val steps=value.getJSONArray("steps")
    val state=value.getString("state")
    val completedStates=setOf("complete","repaired")
    val stepStates=List(steps.length()){steps.getJSONObject(it).getString("state")}
    val firstIncomplete=stepStates.indexOfFirst{it !in completedStates}
    val current=if(firstIncomplete>=0 && state in setOf("running","paused","blocked")){
        val step=stepStates[firstIncomplete]
        val label=if(step in setOf("submitted","pending")&&state=="running")"等待开始" else workflowState(step)
        val tool=mixedWorkflowToolLabel(steps.getJSONObject(firstIncomplete).optString("kind"))
        listOf("第 ${firstIncomplete+1} 步",tool,label).filter{it.isNotBlank()}.joinToString(" · ")
    }else ""
    val report = value.optJSONObject("computerReport")
    val files = workflowResultFiles(value)
    val reportState = when {
        report != null -> report.optString("state")
        value.optBoolean("computerReportPlanned") -> "planned"
        value.optString("computerReportIssue").isNotBlank() -> "not-queued"
        else -> ""
    }
    return WorkflowProgress(state,stepStates.count{it in completedStates},steps.length(),current,files.size,
        reportState, files.any { it.step == -1 })
}

internal suspend fun readOriginalWorkflow(config:ApiConfig,id:String):JSONObject? {
    val response=try {
        workshopRpc(config,JSONObject().put("action","workflow-get").put("id",id))
    } catch(e:IllegalArgumentException) {
        if(e.message !in setOf("服务器同步失败：HTTP 400","服务器同步失败：HTTP 422"))throw e
        workshopRpc(config,JSONObject().put("action","workflow-list"))
    }
    val rows=response.getJSONArray("workflows")
    return (0 until rows.length()).asSequence().map{rows.getJSONObject(it)}.firstOrNull{it.getString("id")==id}
}

@Composable
internal fun WorkflowProgressSummary(progress:WorkflowProgress) {
    Text(progress.label,style=MaterialTheme.typography.titleSmall)
    if(progress.state=="running"){
        TaskActivityBar(progress.current.ifBlank{"正在核对当前步骤"})
    }else if(progress.current.isNotBlank()){
        Text(progress.current,style=MaterialTheme.typography.bodySmall)
    }
    if (progress.computerReportState in setOf("queued","running")) {
        TaskActivityBar(progress.computerReportLabel)
    } else if (progress.computerReportLabel.isNotBlank()) {
        Text(progress.computerReportLabel, style=MaterialTheme.typography.bodySmall)
    }
    Text("已完成 ${progress.completed}/${progress.total} 步 · ${progress.fileCount} 份文件",style=MaterialTheme.typography.bodySmall)
}

@Composable
internal fun WorkflowReceiptCard(id:String?,progress:WorkflowProgress?,issue:String?,onResults:()->Unit,onRefresh:()->Unit) {
    if(id!=null && workflowCanCollapse(progress,issue)) {
        CompactTaskLink("文件助手 · 流程已完成","${progress!!.completed}/${progress.total} 步 · ${progress.fileCount} 份文件 · 查看产物",onResults)
        return
    }
    OutlinedCard(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=4.dp)){
        Column(Modifier.padding(horizontal=14.dp,vertical=10.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
            Text("文件助手 · 流程"+(id?.let{" · "+it.take(8)} ?: ""),style=MaterialTheme.typography.labelMedium)
            when {
                id==null -> Text("切回提交时的服务器即可查看。")
                progress!=null -> WorkflowProgressSummary(progress)
                issue==null -> Text("正在核对原流程…")
            }
            issue?.let{Text(it,style=MaterialTheme.typography.bodySmall,maxLines=2,overflow=TextOverflow.Ellipsis)}
            if(id!=null){
                Row{
                    TextButton(onClick=onResults){
                        Text(if((progress?.fileCount ?: 0)>0)"查看产物" else "查看详情")
                    }
                    TextButton(onClick=onRefresh){Text("刷新状态")}
                }
            }
        }
    }
}
