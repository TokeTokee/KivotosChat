package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject

private const val reportLimit = 420 * 1024
private val reportExtensions = setOf("png", "jpg", "jpeg", "csv", "txt", "json", "md", "tsv")
private fun WorkflowFile.isReportImage() = file.optString("mime") in setOf("image/png", "image/jpeg")

internal suspend fun submitComputerReport(config:ApiConfig, flow:JSONObject, files:List<WorkflowFile>):JSONObject {
    val refs = JSONArray()
    files.forEach { refs.put(JSONObject().put("jobId", it.jobId)
        .put("idx", it.file.getInt("idx")).put("sha256", it.file.getString("sha256"))) }
    val request = JSONObject().put("action", "workflow-computer-report")
        .put("id", flow.getString("id")).put("files", refs)
    flow.optJSONObject("computerReport")?.let { request.put("retryJob", it.getString("jobId")) }
    return workshopRpc(config, request).getJSONObject("computerReport")
}

@Composable
internal fun ComputerReportActions(flow:JSONObject, enabled:Boolean, select:()->Unit) {
    if (flow.optInt("computerReportVersion") < 1 || flow.optString("state") != "complete") return
    val report = flow.optJSONObject("computerReport")
    val state = report?.optString("state")
    if (flow.optString("computerReportIssue").isNotBlank()) {
        Text("自动交接未登记 · "+flow.optString("computerReportIssue"), style = MaterialTheme.typography.bodySmall)
    }
    val hasImage = workflowFiles(flow).any { it.isReportImage() && it.file.optInt("size") in 1..reportLimit }
    if (hasImage && (report == null || state in setOf("failed", "expired"))) {
        OutlinedButton(enabled = enabled, onClick = select) {
            Text(if (report == null) "用原图制作 Word · 主电脑" else "重新提交主电脑 Word 报告")
        }
    }
    report?.let {
        Text("主电脑任务 "+it.optString("jobId").take(8)+" · "+(it.optJSONArray("sources")?.length() ?: 0)+" 份来源",
            style = MaterialTheme.typography.bodySmall)
        if (state != "complete" && it.optString("error").isNotBlank()) {
            Text(it.optString("error").lineSequence().first(), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
internal fun ComputerReportPicker(flow:JSONObject, close:()->Unit, submit:(List<WorkflowFile>)->Unit) {
    val files = remember(flow) { workflowFiles(flow).filter {
        it.file.getString("name").substringAfterLast('.').lowercase() in reportExtensions
    } }
    var selected by remember(flow) { mutableStateOf(setOf<WorkflowFile>()) }
    val size = selected.sumOf { it.file.getInt("size") }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("交给主电脑制作 Word") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                Text("选中的原文件会交给已配对的主电脑执行器。请至少选一张原图，也可加入 CSV 或文字。")
                Text("已选 "+selected.size+" 份 · $size 字节（上限 420 KiB）")
                files.forEach { item ->
                    val checked = item in selected
                    Row {
                        Checkbox(checked, onCheckedChange = { checkedNow ->
                            selected = if (checkedNow) selected + item else selected - item
                        }, enabled = checked || (selected.size < 15 && size + item.file.getInt("size") <= reportLimit))
                        Column(Modifier.padding(top = 9.dp)) {
                            Text(item.file.getString("name"))
                            Text(workflowFileOrigin(item.step)+" · "+item.file.getInt("size")+" 字节",
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = selected.any { it.isReportImage() },
            onClick = { submit(files.filter { it in selected }) }) { Text("确认交给主电脑") } },
        dismissButton = { TextButton(onClick = close) { Text("取消") } }
    )
}
