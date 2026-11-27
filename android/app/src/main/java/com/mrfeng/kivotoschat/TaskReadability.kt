package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

internal fun taskReadableType(t: AssistantTask): String = when(t.kind) {
    "computer_operation"->"电脑控制与保存"
    "computer_desktop"->parseDesktopDocumentSource(t.desktopSource)?.let {desktopDocumentModeLabel(it)} ?: "桌面操作"
    "computer_documents"->"生成文档"
    "computer_files"->"电脑文件"
    "computer_snapshots"->"历史查询"
    "computer_restore"->"版本恢复"
    "computer_web"->"网页与知识库"
    "search"->"联网检索"
    "text"->"文字处理"
    else->"文件处理"
}
internal fun taskReadableStatus(t: AssistantTask): String = when {
    t.status=="completed"->"已返回结果"
    t.status=="queued"->"待执行"
    t.status=="running"->"处理中"
    t.kind=="computer_operation" && t.status=="failed"->"处理失败"
    t.executor=="openclaw" && (t.remoteTaskId.isNotBlank() || t.kind=="computer_operation")->"结果待确认"
    t.status=="failed"->"处理失败"
    t.status=="cancelled"->"已停止"
    else->"已中断"
}
internal fun taskNextStepHint(t: AssistantTask): String? = when {
    t.kind=="computer_operation"->if(t.status=="completed") "独立操作记录已保存。保存副本后可另行确认打开；打开请求是否已显示仍需查看画面。" else "按原电脑操作编号只读查询，不复制重做。停止手机等待不会取消电脑操作。"
    canReviewDraftFollowup(t)->"检查回复已取回。可带上原文档和建议，另行确认具体修改，先不保存。"
    t.kind=="computer_documents"->if(t.status=="completed") "先在下方打开已生成的文档，再选择“检查这份文档并给建议”。检查任务返回结果后，才会出现修改草稿入口。" else "先取得文档生成结果，再确认打开和检查；尚不能进入修改草稿。"
    t.kind!="computer_desktop"->null
    parseDesktopDocumentSource(t.desktopSource)==null->"这条是普通桌面任务，没有关联的文档来源。请从生成文档任务的“在电脑上打开”进入文档检查；不会从回复文字猜选文件。"
    parseDesktopDocumentSource(t.desktopSource)?.workMode=="draft_edit"->"这条已经是草稿编辑任务。取得最终回复后，可复查当前草稿、备份原件并保存新副本，或将已有回复整理成新的Word报告。保存副本需单独预览确认，不覆盖原文档。"
    t.status=="queued"->"这条文档检查还在待办中。先确认开始检查，取得回复后再选择具体修改。"
    t.status!="completed" && t.remoteTaskId.isBlank()->"这条检查没有可查询的原任务编号。先核对电脑记录，不会自动补交或重做。"
    t.status!="completed"->"检查结果尚未取回。先按原编号查询结果，完成后才能根据建议创建草稿修改任务。"
    t.result.isBlank()->"尚未取得可带入的检查回复，暂不能创建修改草稿。"
    else->"检查记录与来源电脑不一致或缺少原编号，请核对连接与编号后再继续。"
}

@Composable
internal fun TaskStatusBadge(t: AssistantTask) {
    val color=when(t.status) {
        "running"->MaterialTheme.colorScheme.primaryContainer
        "completed"->MaterialTheme.colorScheme.secondaryContainer
        "queued"->MaterialTheme.colorScheme.surfaceContainerHighest
        else->MaterialTheme.colorScheme.tertiaryContainer
    }
    Surface(color=color,shape=MaterialTheme.shapes.small) {
        Text(taskReadableStatus(t),Modifier.padding(horizontal=10.dp,vertical=5.dp),style=MaterialTheme.typography.labelMedium)
    }
}

@Composable
internal fun TaskDisclosure(key: String,title: String,content: @Composable ()->Unit) {
    var expanded by rememberSaveable(key) {mutableStateOf(false)}
    TextButton(onClick={expanded=!expanded},contentPadding=PaddingValues(0.dp)) {Text((if(expanded) "收起 · " else "展开 · ")+title)}
    if(expanded) content()
}

@Composable
internal fun ReadableTaskResult(key: String,text: String) {
    var expanded by rememberSaveable(key) {mutableStateOf(false)}
    SelectionContainer {Text(if(expanded || text.length<=1200) text else text.take(1200)+"\n…")}
    if(text.length>1200) TextButton(onClick={expanded=!expanded}) {Text(if(expanded) "收起完整结果" else "展开完整结果（${text.length}字）")}
}
