package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.json.JSONObject

internal data class ChatTaskSummary(val title:String,val subtitle:String)
internal fun workflowCanCollapse(progress:WorkflowProgress?,issue:String?):Boolean = progress?.state=="complete" && issue.isNullOrBlank() && progress.computerReportState in setOf("","complete")

@Composable
internal fun CompactTaskLink(title:String,subtitle:String,onClick:()->Unit) {
    Surface(onClick=onClick,modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(18.dp),color=MaterialTheme.colorScheme.surface) {
        Row(Modifier.fillMaxWidth().heightIn(min=68.dp).padding(14.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            AppGlyph(UiGlyph.Check)
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                Text(title,style=MaterialTheme.typography.titleSmall,maxLines=1,overflow=TextOverflow.Ellipsis)
                Text(subtitle,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
            }
            AppGlyph(UiGlyph.Chevron)
        }
    }
}
internal fun completedChatTaskSummary(message:ChatMessage,task:AssistantTask?,research:JSONObject?):ChatTaskSummary? {
    if(message.mine||message.taskPending||message.status!="complete")return null
    if(task?.status=="completed" && (message.id==task.id+"-result" || message.detail=="file-result:"+task.id))return ChatTaskSummary(task.name,"已完成 · 查看结果与后续操作")
    if(message.detail.startsWith("mobile-tool:"))return runCatching {
        val data=JSONObject(message.detail.removePrefix("mobile-tool:"))
        if(data.optString("receiptState") !in setOf("complete","repaired") || message.text.contains("状态查询未成功"))null
        else ChatTaskSummary(data.optString("receiptTitle").ifBlank{"制作任务"},"已完成 · ${data.optInt("receiptFiles")} 份文件")
    }.getOrNull()
    if(message.detail.startsWith("research-chat:") && research?.optString("stage")=="done" && research.optString("error").isBlank())
        return ChatTaskSummary("资料研读结果","已完成 · 来源、报告与后续处理")
    return null
}

/** The entire original receipt and its actions live inside the expanded card. */
@Composable
internal fun ChatTaskSummaryCard(id:String,summary:ChatTaskSummary,content:@Composable ()->Unit) {
    var expanded by rememberSaveable(id){mutableStateOf(false)}
    Surface(Modifier.fillMaxWidth(),shape=RoundedCornerShape(18.dp),color=MaterialTheme.colorScheme.surface) {
        Column {
            Surface(onClick={expanded=!expanded},color=MaterialTheme.colorScheme.surface) {
                Row(Modifier.fillMaxWidth().heightIn(min=68.dp).padding(horizontal=14.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    Surface(shape=RoundedCornerShape(10.dp),color=MaterialTheme.colorScheme.primaryContainer,contentColor=MaterialTheme.colorScheme.onPrimaryContainer) {
                        Box(Modifier.size(36.dp),contentAlignment=Alignment.Center){AppGlyph(UiGlyph.Check)}
                    }
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                        Text(summary.title,style=MaterialTheme.typography.titleSmall,maxLines=1,overflow=TextOverflow.Ellipsis)
                        Text(if(expanded)"收起详情"else summary.subtitle,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
                    }
                    AppGlyph(if(expanded)UiGlyph.ArrowDown else UiGlyph.Chevron)
                }
            }
            if(expanded)Column(Modifier.padding(horizontal=12.dp,vertical=8.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){content()}
        }
    }
}
