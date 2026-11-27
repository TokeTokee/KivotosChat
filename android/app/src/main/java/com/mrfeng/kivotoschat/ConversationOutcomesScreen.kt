package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable internal fun ConversationOutcomesDialog(vm:ChatViewModel,owner:String,open:(ConversationOutcome)->Unit,close:()->Unit){
    val context=androidx.compose.ui.platform.LocalContext.current
    var local by remember{mutableStateOf<LocalDelivery?>(null)}
    val c=vm.conversations.firstOrNull{it.id==owner} ?: return
    val research=vm.researchChatRows(owner);val source=companionSourceKey(vm.cloudConfig)
    val deliveries=rememberDeliveryList(owner,vm.deliveryRevision)
    val workflows=vm.workflowStatuses
    val rows=remember(c,vm.researchChatRevision,source,deliveries,workflows){(conversationOutcomes(c,research,source){workflows[source to it]}+deliveries.map{ConversationOutcome("交付",it.id,it.title,it.files.joinToString(" / "){f->f.name},it.created,false,"${it.files.size}份本机文件")}).sortedByDescending{it.time}}
    var kind by rememberSaveable(owner){mutableStateOf("全部")};var query by rememberSaveable(owner){mutableStateOf("")};var active by rememberSaveable(owner){mutableStateOf(false)};var count by rememberSaveable(owner){mutableIntStateOf(20)}
    val filtered=filteredOutcomes(rows,kind,query,active)
    TaskPage("${c.name} · 会话成果",close){
        Text("报告、制作文件、依赖流程、电脑任务和可保存的回复集中在这里。",style=MaterialTheme.typography.bodySmall)
        ToolSection("筛选成果","${filtered.size}项符合条件 · 进行中${rows.count{it.active}}项") {
            OutlinedTextField(query,{query=it;count=20},Modifier.fillMaxWidth(),label={Text("搜索标题、正文或任务编号")},singleLine=true)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){listOf("全部","交付","研读","制作","流程","电脑","回复").forEach{k->FilterChip(kind==k,{kind=k;count=20},label={Text(k)})}}
            AppRow("只看进行中的任务",if(active)"已开启 · 再点一次显示全部" else "显示全部状态",selected=active){active=!active;count=20}
        }
        if(filtered.isEmpty())ToolSection("没有匹配的成果") {
            Text("这里还没有符合条件的记录。可以先发附件总结、制作一张图，或让角色把结果整理成表格。")
        }
        filtered.take(count).forEach{r->
            val action=when(r.kind){"交付"->"查看文件／保存交付包";"回复"->"保存正文／导出表格";"研读"->"查看来源、追问和报告";"制作"->"打开制作任务与文件";"流程"->"查看流程与产物";else->"打开原电脑任务"}
            if(r.state=="已完成" || r.state=="流程已完成" || r.kind=="交付") {
                CompactTaskLink(r.title,"${r.kind} · ${r.state} · 查看详情"){if(r.kind=="交付")local=deliveries.firstOrNull{it.id==r.id}else open(r)}
                return@forEach
            }
            ToolSection("${r.kind} · ${r.state}",java.text.SimpleDateFormat("MM-dd HH:mm",java.util.Locale.getDefault()).format(java.util.Date(r.time))+" · "+r.id.take(8)){
                Text(r.title,style=MaterialTheme.typography.titleSmall)
                Text(r.preview.take(220),maxLines=4,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                Button(modifier=Modifier.fillMaxWidth(),onClick={if(r.kind=="交付")local=deliveries.firstOrNull{it.id==r.id}else open(r)}){Text(action)}
            }
        }
        if(filtered.size>count)OutlinedButton(modifier=Modifier.fillMaxWidth(),onClick={count+=20}){Text("再显示20项")}
    }
    local?.let{LocalDeliveryResultDialog(it){local=null}}
}
