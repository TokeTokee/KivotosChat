package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable internal fun DeliveryJobPanel(vm:ChatViewModel,owner:String,mode:String,open:(LocalDelivery)->Unit){
    vm.deliveryRevision
    val all=vm.deliveryJobs(owner).filter{it.optString("mode")==mode}
    val jobs=(all.filter{it.optString("state") in setOf("queued","running")}+all.filter{it.optString("state") !in setOf("queued","running")}.takeLast(1)).sortedBy{it.optLong("created")}
    jobs.filterNot{it.optString("state") !in setOf("queued","running")&&vm.cardHidden("delivery:"+it.getString("id"))}.forEach{j->
        val details: @Composable () -> Unit = {
        OutlinedCard(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=3.dp)){Column(Modifier.padding(10.dp)){
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){Text(j.optString("title"),Modifier.weight(1f),style=MaterialTheme.typography.titleSmall)
            if(j.optString("state") !in setOf("queued","running"))TextButton(onClick={vm.dismissCard("delivery:"+j.getString("id"))}){Text("关闭")}}
        val state=j.optString("state")
        Text(when(state){"queued"->"已排队 · 可以继续聊天";"running"->"正在手机本地制作 · 可以离开此页";"complete"->"交付文件已准备好";else->"制作未完成："+j.optString("error")},style=MaterialTheme.typography.bodySmall)
        if(state in setOf("queued","running"))LinearProgressIndicator(Modifier.fillMaxWidth())
        FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){TextButton(onClick={vm.showDeliveryDetail(j.getString("id"))}){Text("查看制作详情")}
            if(state=="complete")TextButton(onClick={vm.localDelivery(j.getString("owner"),j.getString("id"))?.let(open)}){Text("打开文件／保存ZIP")}
        }
    }}}
        if(j.optString("state")=="complete")Box(Modifier.padding(horizontal=12.dp,vertical=3.dp)) {
            ChatTaskSummaryCard("delivery:"+j.getString("id"),ChatTaskSummary(j.optString("title"),"文件已准备好 · 查看与保存"),details)
        }else details()
    }
}
@Composable internal fun DeliveryJobDetail(vm:ChatViewModel,id:String,close:()->Unit){
    vm.deliveryRevision;val j=vm.deliveryJobs().firstOrNull{it.optString("id")==id} ?: return
    AlertDialog(onDismissRequest=close,title={Text("交付制作详情")},text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
        Text(j.optString("title"));Text("原消息 ${j.optString("messageId").take(8)} · 制作编号 ${id.take(8)}")
        Text("格式："+deliveryJobFormats(j).joinToString("、"){deliveryFormats[it].orEmpty()})
        Text("图表："+if(j.optBoolean("charts"))"按完整可绘制表格生成"else"关闭")
        Text("状态："+j.optString("state")+j.optString("error").takeIf{it.isNotBlank()}?.let{"\n$it"}.orEmpty())
        Text("任务已保存；返回聊天不会取消制作。完成后在原回复、聊天进度卡或成果页打开文件。")
    }},confirmButton={TextButton(onClick=close){Text("返回聊天")}})
}
