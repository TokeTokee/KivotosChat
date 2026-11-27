package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable internal fun StagedPlanDetails(link:StagedFlowLink,close:()->Unit){
    TaskPage("已保存的两阶段方案 · 只读",close){
        Text(link.intent.workflowTitle,style=MaterialTheme.typography.titleLarge)
        Text("制作原编号：${link.flow}\n电脑原编号：${link.computerFlow.ifBlank{"尚未建立"}}")
        Text("本次原话：\n${link.intent.goal}")
        Text("这里只读查看保存的方案，不会登记、恢复或重做任何阶段。方案不是成功回执，实际状态请查询原流程。")
        Text("第一阶段 · 隔离Python制作",style=MaterialTheme.typography.titleMedium)
        link.intent.pythonGoals.forEachIndexed{i,g->OutlinedCard(Modifier.fillMaxWidth()){Text("${i+1}. $g",Modifier.padding(12.dp))}}
        Text("第二阶段 · 电脑处理",style=MaterialTheme.typography.titleMedium)
        link.intent.workflowSteps.forEachIndexed{i,d->OutlinedCard(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp)){
            Text("${i+1}. ${d.title} · ${workflowKinds[d.kind]}");Text(d.goal)
            if(d.output.isNotBlank())Text("计划输出：${d.output}")
        }}}
    }
}
