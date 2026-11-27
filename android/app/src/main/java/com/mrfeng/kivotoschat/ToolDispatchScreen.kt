package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun ToolDispatchDialog(vm:ChatViewModel,owner:String,close:()->Unit,navigate:(String)->Unit) {
    val c=vm.conversations.firstOrNull {it.id==owner} ?: return
    var goal by rememberSaveable(owner){mutableStateOf("")}
    var chosen by rememberSaveable(owner){mutableStateOf("")}
    var notice by rememberSaveable(owner){mutableStateOf("")}
    var analyzing by remember {mutableStateOf(false)}
    val route=routeByKind(chosen) ?: goalToolRoute(goal)
    val issue=route?.let {toolGoalIssue(c,it.kind,goal,vm.mobileToolEnabled(owner,"python"),vm.mobileToolEnabled(owner,"media"))}
    TaskPage("按目标选工具",close) {
        ToolSection("你想完成什么？", "描述目标，选择合适的工具") {
            OutlinedTextField(goal,{goal=it;chosen="";notice=""},label={Text("任务目标")},placeholder={Text("例如：汇总这份数据，制作一张图表")},supportingText={Text("最多1000字 · 确认后才执行")},minLines=3,modifier=Modifier.fillMaxWidth())
        }
        if(route!=null)Card(colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.secondaryContainer),modifier=Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Text((if(chosen.isBlank())"建议使用 · "else"本次选择 · ")+route.title,style=MaterialTheme.typography.titleMedium)
                Text(route.reason);Text(route.requirement,style=MaterialTheme.typography.bodyMedium)
                if(issue!=null)Text(issue,color=MaterialTheme.colorScheme.error)
            }
        }else Text("明确目标后会展示建议。较复杂或依赖上文的要求，可开启 AI 快速识别；分类不会执行工具。")
        if(quickTaskRecognitionActive(c,c.mode))OutlinedButton(enabled=!vm.busy && !analyzing && goal.trim().length in 1..1000,onClick={
            val original=goal;analyzing=true
            vm.analyzeTaskIntent(owner,c.mode,original){intent,problem->
                analyzing=false
                if(goal==original){chosen=intent?.kind?.takeIf {routeByKind(it)!=null}.orEmpty();notice=problem ?: intent?.reason?.ifBlank {if(intent.kind=="chat")"识别为普通聊天，未创建任务。"else"已完成工具判断，尚未执行。"}.orEmpty()}
            }
        }){Text(if(analyzing)"正在判断…"else"用所选后端判断目标（不执行）")}
        if(route!=null)ToolReadinessPanel(vm,owner,route.kind,navigate)
        ToolExplanation("执行设备与使用说明") {
            Text("理解/编写："+(if(vm.usesHermes(owner))"主电脑 Hermes"else"原 API")+"\n电脑工具：OpenClaw · "+desktopEnvironmentLabel(vm.desktopEnvironment)+"\nPython执行："+(if(vm.mobileExecutionTarget(owner)=="android")"手机"else"主电脑优先／手机后备"))
            Text("这里显示所选路径，不代表设备已在线。执行时仍检查原连接和权限；不会静默切换模型、电脑或放开 Hermes 原生系统工具。",style=MaterialTheme.typography.bodySmall)
            Text("明确要求在聊天中也能识别，不必指定 Python 或 OpenClaw。",style=MaterialTheme.typography.bodySmall)
        }
        Button(enabled=vm.loaded && !vm.taskConversationLocked(owner) && goal.trim().length in 1..1000 && route!=null && issue==null && (c.mode=="dialogue"||route?.kind=="reply-delivery"),onClick={
            if(route?.kind=="reply-delivery"){navigate("delivery");return@Button}
            try {if(vm.enqueueToolReview(owner,goal.trim(),route!!.kind)){notice="已送到当前会话的待确认任务，确认后才执行。";goal="";chosen=""}}catch(e:Exception){notice=e.message.orEmpty()}
        }){Text(if(route?.kind=="reply-delivery")"打开本机交付"else"送到当前会话核对")}
        if(c.mode!="dialogue")Text("剧情模式不会把故事动作自动当作电脑操作。请使用制作与素材或电脑任务的显式入口。")
        if(notice.isNotBlank())Text(notice)
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            TextButton(onClick={navigate("tools")}){Text("数据／素材与权限")}
            TextButton(onClick={navigate("recognition")}){Text("智能识别设置")}
            TextButton(onClick={navigate("runtime")}){Text("检查设备状态")}
        }
        ExpandableManagement("改选工具或了解范围","本次选择不修改默认后端、不新增授权") {
            toolRoutes.forEach {item->
                OutlinedCard(onClick={chosen=item.kind},modifier=Modifier.fillMaxWidth()) {Column(Modifier.padding(12.dp)) {
                    Text((if(route?.kind==item.kind)"✓ "else"")+item.title,style=MaterialTheme.typography.titleSmall)
                    Text(item.reason,style=MaterialTheme.typography.bodySmall)
                }}
            }
        }
    }
}
