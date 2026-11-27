package com.mrfeng.kivotoschat

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import org.json.JSONObject

private class CompanionReviewStore(context:Context) {
    private val prefs=context.getSharedPreferences("companion-review-v1",Context.MODE_PRIVATE)
    fun read(scope:String,id:String)=companionReviewFromJson(runCatching {prefs.getString(scope+":"+id,null)}.getOrNull())
    fun write(scope:String,id:String,value:CompanionReview?) {
        require(Regex("[a-f0-9]{64}").matches(scope) && id in companionFeatureIds)
        check(prefs.edit().also {if(value==null)it.remove(scope+":"+id) else it.putString(scope+":"+id,companionReviewJson(value).toString())}.commit()){"验收记录未保存，请稍后重试。"}
    }
    fun collect(owner:String,source:String,routes:List<JSONObject>):Map<String,CompanionReview> = buildMap {
        routes.forEach {route->val scope=companionReviewScope(owner,source,route.getString("id"));companionFeatureIds.forEach {id->read(scope,id)?.let {put(scope+":"+id,it)}}}
    }
}
private fun companionRoutes(state:JSONObject?,owner:String):List<JSONObject> {
    val rows=state?.optJSONArray("routes") ?: return emptyList()
    return (0 until rows.length()).map {rows.getJSONObject(it)}.filter {it.optString("roleId")==owner}
}
@Composable
internal fun CompanionOverview(vm:ChatViewModel,c:Conversation,export:(String)->Unit,backup:()->Unit,navigate:(String)->Unit) {
    val context=LocalContext.current
    val state=vm.trustedMessagingState();val routes=companionRoutes(state,c.id);val store=remember(context){CompanionReviewStore(context)}
    var backupHelp by remember {mutableStateOf(false)}
    Text("${c.name} · ${if(c.mode=="dialogue")"对话" else "剧情"}",style=MaterialTheme.typography.titleMedium)
    val pending=mutableListOf<Pair<String,String>>()
    if(c.pendingMemories.isNotEmpty())pending+="${c.pendingMemories.size}条手机候选记忆待审核" to "memory"
    if(c.compactLastError.isNotBlank())pending+="最近上下文压缩未成功，可查看摘要与原聊天状态" to "context"
    if(c.knowledgeCloud.pending || c.knowledgeCloud.error.isNotBlank())pending+="资料库授权同步尚未确认" to "knowledge"
    if(c.sharedEventSyncPending || c.sharedEventSyncError.isNotBlank())pending+="角色共同事件同步尚未确认" to "events"
    routes.forEach {route->companionQqAttention(route).forEach {pending+="QQ ${companionMaskPeer(route.optString("peer"))}：${it.text}" to "qq"}}
    ToolSection("待处理",if(pending.isEmpty())"没有待办" else "${pending.size} 项") {
        if(pending.isEmpty())Text(if(state==null)"手机端无待办。QQ 状态还没读取。" else "这份快照没有待办。",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        pending.take(8).forEach {(text,action)->
            AppRow(text,"",enabled=!vm.busy){navigate(action)}
        }
        if(pending.size>8)Text("还有 ${pending.size-8} 项，去 QQ 工作台看。",style=MaterialTheme.typography.bodySmall)
    }
    ToolSection("手机角色","记忆、资料和上下文") {
        Text("记忆 ${c.memories.count {it.enabled}} · 待审 ${c.pendingMemories.size} · 整理${if(c.memoryLearning.enabled)"开" else "关"} · 世界书${if(c.worldBook.enabled)"开" else "关"} ${currentWorldEntries(c).count {it.enabled}} · 资料${if(c.knowledgeBook.enabled)"开" else "关"} ${c.knowledgeBook.documents.count {it.enabled}}",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        Text("压缩${if(c.autoCompact)"开" else "关"} · ${contextCompactionState(c).description}",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        AppRow("相处与设定","",enabled=!vm.busy){navigate("role")}
        AppRow("候选记忆","",enabled=!vm.busy){navigate("memory")}
        AppRow("上下文","",enabled=!vm.busy){navigate("context")}
        AppRow("世界书","",enabled=!vm.busy){navigate("worldbook")}
        AppRow("资料库","",enabled=!vm.busy){navigate("knowledge")}
        AppRow("共同事件","",enabled=!vm.busy){navigate("events")}
    }
    ToolSection("QQ",if(state==null)"还没读取" else "${routes.size} 个绑定 · 提醒 ${routes.sumOf {companionCount(it.optJSONObject("reminderStatus"),"draft") ?: 0}} · 记忆 ${routes.sumOf {companionCount(it.optJSONObject("memoryStatus"),"candidates") ?: 0}}") {
        if(state==null)Text("不会沿用其他服务器的旧状态。",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant) else Text(companionSnapshotLabel(vm.messagingCheckedAt),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        if(vm.messagingNotice.isNotBlank())Text(vm.messagingNotice)
        Button(enabled=!vm.busy,onClick={navigate("qq")},modifier=Modifier.fillMaxWidth()){Text("打开 QQ 工作台")}
        OutlinedButton(enabled=!vm.busy && vm.loaded && vm.cloudConfig.baseUrl.isNotBlank() && vm.cloudConfig.apiKey.isNotBlank(),onClick={vm.messagingAction(JSONObject().put("action","list"))},modifier=Modifier.fillMaxWidth()){Text("刷新")}
        AppRow("云端连接","",enabled=!vm.busy){navigate("cloud")}
    }
    ToolSection("记录","导出状态或本地副本") {
        Button(enabled=!vm.busy,onClick={
            val source=companionSourceKey(vm.cloudConfig)
            val report=companionStatusReport(routes,vm.trustedMessagingProtocol(),if(state==null)0 else vm.messagingCheckedAt,source,c.id,store.collect(c.id,source,routes))
            export(report+"\n\n手机设置：\n自动整理记忆：${c.memoryLearning.enabled}\n待审核候选：${c.pendingMemories.size}\n世界书开启：${c.worldBook.enabled}\n文本资料库开启：${c.knowledgeBook.enabled}\n自动压缩开启：${c.autoCompact}\n")
        },modifier=Modifier.fillMaxWidth()){Text("导出功能状态报告")}
        AppRow("导出本地聊天备份","保存手机角色、聊天和本机资料",enabled=!vm.busy){backup()}
        AppRow("备份范围说明","查看本地备份、QQ云端与状态报告的边界"){backupHelp=true}
        AppRow("电脑能力与连接记录","查看Hermes与电脑工具状态",enabled=!vm.busy){navigate("connection")}
    }
    if(backupHelp)AlertDialog(onDismissRequest={backupHelp=false},title={Text("哪些资料在哪里？")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Text("本地备份：手机角色、聊天、记忆、世界书、资料库、摘要和本机图片等，沿用现有ZIP导出／恢复副本流程。")
        Text("QQ云端：绑定、QQ聊天、QQ长期记忆、话题摘录、提醒和已发布素材在服务器；手机本地ZIP不包含这份服务器数据库。服务器升级会备份原数据库，升级输出中有备份目录。")
        Text("状态报告：便于核对功能和排查问题，不能用来恢复聊天。手动验收标记只保存在本机，分角色与QQ绑定记录；恢复成新角色不会继承通过状态。")
    }},confirmButton={TextButton(onClick={backupHelp=false}){Text("知道了")}})
}

@Composable
internal fun QqRouteOverview(vm:ChatViewModel,route:JSONObject,busy:Boolean,canEdit:Boolean=true,open:()->Unit,navigate:(String)->Unit) {
    val attention=companionQqAttention(route)
    ToolSection("${if(route.optString("kind")=="group")"群" else "私聊"} · ${route.optString("peer")}","${route.optString("name")} · ${if(route.optBoolean("enabled"))"绑定已开启" else "绑定已暂停"}") {
        QqHermesBindingStatus(route,compact=true)
        Text("今日模型尝试${companionCount(route,"attemptsToday") ?: "未读取"}/${companionCount(route,"dailyLimit") ?: "未读取"}")
        if(attention.isEmpty())Text("当前快照没有待处理项；进入工作台查看开关和验收状态。")
        attention.take(3).forEach {item->
            AppRow(item.text,"打开对应管理页面",enabled=!busy && (item.action!="settings" || canEdit)){navigate(item.action)}
        }
        if(attention.size>3)Text("另有${attention.size-3}项，工作台可查看全部。",style=MaterialTheme.typography.bodySmall)
        Button(enabled=!busy,onClick=open,modifier=Modifier.fillMaxWidth()){Text("打开会话工作台")}
        if(canEdit)AppRow("绑定设置","编辑发布内容与回应权限",enabled=!busy){navigate("settings")}
        AppRow("处理记录","只读查看最近QQ处理结果",enabled=!busy){navigate("records")}
        ToolExplanation("记忆、提醒与素材") {
            AppRow("QQ长期记忆","查看与纠正本绑定记忆",enabled=!busy){navigate("memory")}
            AppRow("QQ提醒与约定","查看待确认和已安排提醒",enabled=!busy){navigate("reminders")}
            AppRow("表情包素材库","查看收藏与发布素材",enabled=!busy){navigate("stickers")}
        }
        ExpandableManagement("主动联系、额度与工具","查看剩余次数、下一次联系及 Python 权限") {
            QqOutreachStatus(vm,route)
            QqPythonPermission(vm,route)
            QqEventControls(vm,route)
        }
        if(!canEdit)Text("手机上的原角色已移除；可继续检查和管理此QQ绑定，重新发布需要有效角色。",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.error)
    }
}

@Composable
internal fun QqCompanionWorkbench(vm:ChatViewModel,initial:JSONObject,close:()->Unit,navigate:(String,JSONObject)->Unit) {
    val context=LocalContext.current;val store=remember(context){CompanionReviewStore(context)}
    LaunchedEffect(vm.cloudConfig){while(true){if(!vm.busy && vm.loaded)vm.messagingAction(JSONObject().put("action","list"));kotlinx.coroutines.delay(15000)}}
    val id=initial.getString("id");val state=vm.trustedMessagingState();val array=state?.optJSONArray("routes")
    val route=array?.let {rows->(0 until rows.length()).map {rows.getJSONObject(it)}.firstOrNull {it.getString("id")==id}}
    if(route==null){TaskPage("QQ会话工作台",close){Text("绑定尚未读取、已删除，或云端连接发生变化。请返回刷新后再打开。")};return}
    val source=companionSourceKey(vm.cloudConfig);val owner=route.getString("roleId");val scope=companionReviewScope(owner,source,id)
    var revision by remember(scope){mutableStateOf(0)}
    var notice by remember {mutableStateOf("")}
    val features=companionQqFeatures(route,vm.trustedMessagingProtocol())
    val reviews=remember(scope,revision){companionFeatureIds.associateWith {store.read(scope,it)}}
    val canEdit=vm.conversations.any {it.id==owner && it.members.isEmpty()}
    fun saveReview(featureId:String,basis:String,status:String) {
        try {store.write(scope,featureId,CompanionReview(status,basis,System.currentTimeMillis()));revision++;notice="已保存本机手动验收标记。"}
        catch(e:Exception){notice="验收标记未确认保存。"}
    }
    TaskPage("QQ会话工作台",close) {
        ToolSection("${if(route.optString("kind")=="group")"群" else "私聊"} ${route.getString("peer")}","${companionSnapshotLabel(vm.messagingCheckedAt)} · 工作台子页完成后按左上角返回") {
            Text(if(route.optBoolean("enabled"))"绑定允许回应，QQ是否在线需另行核对。" else "绑定已暂停；下方展示保留的子功能设置，不代表正在执行。")
            QqHermesBindingStatus(route)
            if(route.optJSONObject("eventStatus")?.let {it.optBoolean("enabled")}==true)route.optJSONObject("eventStatus")?.let {ev->Text("每日随机事件已开 · 今日已抽中${ev.optInt("attemptsToday")}/${ev.optInt("limit")}")}
            if(!canEdit)Text("手机上的原角色已移除；可以继续查看和管理此QQ绑定，但无法重新发布角色资料。",color=MaterialTheme.colorScheme.error)
        }
        ToolSection("会话功能","选择一个管理页，返回后仍回到当前工作台") {
            AppRow("QQ长期记忆","查看与纠正此绑定的记忆",enabled=!vm.busy){navigate("memory",route)}
            AppRow("QQ提醒与约定","查看待确认、待发送和结果不明的提醒",enabled=!vm.busy){navigate("reminders",route)}
            AppRow("表情包素材库","查看收藏、分类和发布素材",enabled=!vm.busy){navigate("stickers",route)}
            AppRow("处理记录","只读查看最近QQ处理结果",enabled=!vm.busy){navigate("records",route)}
            if(canEdit)AppRow("编辑绑定与角色设置","修改权限、后端与发布内容",enabled=!vm.busy){navigate("settings",route)}
        }
        ToolSection("连接与当前状态","刷新是只读检查，不会重新发送消息") {
            if(vm.messagingNotice.isNotBlank())Text(vm.messagingNotice)
            Text(vm.currentMessagingProbe())
            Button(enabled=!vm.busy,onClick={vm.messagingAction(JSONObject().put("action","list"))},modifier=Modifier.fillMaxWidth()){Text("刷新状态")}
            OutlinedButton(enabled=!vm.busy,onClick={vm.messagingAction(JSONObject().put("action","probe"))},modifier=Modifier.fillMaxWidth()){Text("检查QQ登录")}
            ToolExplanation("额度与执行诊断") {
                DeepSeekBalance(vm)
                ExpandableManagement("主动联系、额度与工具","查看剩余次数、下一次联系及 Python 权限") {
                    QqOutreachStatus(vm,route)
                    QqPythonPermission(vm,route)
                    QqEventControls(vm,route)
                }
            }
        }
        ToolSection("待处理","优先处理这些状态，再进行手动验收") {
            val attention=companionQqAttention(route)
            if(attention.isEmpty())Text("当前快照没有待处理项。接口支持不等于实际验收通过。")
            attention.forEach {item->AppRow(item.text,"打开对应管理页面",enabled=!vm.busy && (item.action!="settings" || canEdit)){navigate(item.action,route)}}
        }
        val reviewIssues=features.filter {reviews[it.id]?.status=="issue"}
        if(reviewIssues.isNotEmpty())Text("手动验收有问题："+reviewIssues.joinToString("、"){it.title},color=MaterialTheme.colorScheme.error)
        if(notice.isNotBlank())Text(notice)
        ExpandableManagement("功能验收记录","平时无需逐项验收；失败和有问题的项目会保留在这里。") {
            Text("手动验收不会自动发消息、调用模型或创建提醒。设置／发布版本变化后，旧标记会显示需复核。")
            val passed=features.count {reviews[it.id]?.let {r->r.status=="passed" && r.basis==companionReviewBasis(route,vm.trustedMessagingProtocol(),source,it.id)}==true}
            Text("当前配置手动通过 $passed/${features.size} 项；其余包含待验证、遇到问题或暂不使用。")
            features.forEach {feature->
                val basis=companionReviewBasis(route,vm.trustedMessagingProtocol(),source,feature.id);val review=reviews[feature.id]
                ToolSection("${feature.title} · ${feature.state}",companionReviewLabel(review,basis)) {
                    review?.let {Text("标记时间：${companionTime(it.time)}",style=MaterialTheme.typography.bodySmall)}
                    if(feature.action.isNotBlank())AppRow(if(feature.action=="settings")"查看设置" else "打开管理","先查看配置，再填写验收结果",enabled=!vm.busy && (feature.action!="settings" || canEdit)){navigate(feature.action,route)}
                    ToolExplanation("功能说明") {Text(feature.detail)}
                    ToolExplanation("验收步骤") {Text(feature.test)}
                    AppRow("标记为已通过","配置可用且手动验证成功",enabled=!vm.busy && route.optBoolean("enabled") && feature.supported && feature.enabled==true,selected=review?.status=="passed"){saveReview(feature.id,basis,"passed")}
                    AppRow("标记为有问题","保留失败或异常，便于后续复核",enabled=!vm.busy,selected=review?.status=="issue"){saveReview(feature.id,basis,"issue")}
                    AppRow("标记为暂不使用","当前不计划启用此功能",enabled=!vm.busy,selected=review?.status=="skipped"){saveReview(feature.id,basis,"skipped")}
                    if(review!=null)TextButton(enabled=!vm.busy,onClick={try {store.write(scope,feature.id,null);revision++;notice="已恢复待验证。"}catch(e:Exception){notice="标记未清除。"}}){Text("恢复待验证")}
                }
            }
        }
    }
}

@Composable
internal fun QqWorkbenchRecords(vm:ChatViewModel,route:JSONObject,close:()->Unit) {
    val id=route.getString("id")
    LaunchedEffect(id){vm.messagingAction(JSONObject().put("action","records").put("id",id))}
    TaskPage("QQ处理记录",close) {
        Text("${if(route.optString("kind")=="group")"群" else "私聊"} ${route.getString("peer")}")
        Text("只读最近30条，不会重新执行、补发消息或调用模型。")
        Text(vm.messagingNotice)
        OutlinedButton(enabled=!vm.busy,onClick={vm.messagingAction(JSONObject().put("action","records").put("id",id))}){Text("刷新处理记录")}
        val records=vm.currentMessagingRecords(id)
        if(records==null)Text("尚未取得此绑定的记录。") else if(records.length()==0)Text("当前没有处理记录。")
        if(records!=null)for(i in 0 until records.length()){val row=records.getJSONObject(i);var expanded by remember(records,i){mutableStateOf(false)}
            OutlinedCard(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                Text(qqRecordDeliveryLabel(row.optString("state"),row.optString("delivery_kind")),style=MaterialTheme.typography.titleMedium)
                Text(companionTime((row.optDouble("created")*1000).toLong()))
                QqHermesRecordStatus(row,vm)
                Text("处理尝试${row.optInt("gen_attempts")}次 · 图片${row.optInt("media_count")}张")
                val receipt=qqSendReceiptLines(row)
                if(receipt.isNotEmpty())SelectionContainer{Column(verticalArrangement=Arrangement.spacedBy(4.dp)){receipt.forEach{Text(it,style=MaterialTheme.typography.bodySmall)}}}
                if(row.optString("event_kind").isNotBlank())Text("随机事件：${qqRandomEventLabel(row.optString("event_kind"))}")
                if(row.optString("error").isNotBlank())Text(row.getString("error"),color=MaterialTheme.colorScheme.error)
                if(row.has("toolPlan") || row.has("responsePlan") || row.has("discovery"))ToolExplanation("工具、回复规划与素材来源") {
                    row.optJSONObject("toolPlan")?.let{p->Text("工具选择："+p.optString("reason")+" · "+p.optString("method"))}
                    row.optJSONObject("responsePlan")?.let {p->Text(if(p.optString("state")=="ready")"回复规划：基础${p.optInt("base")}＋随机${p.optInt("extra")}，目标最多${p.optInt("target")}段" else "附加规划未完成或额度不足，本轮保留正常回复。")}
                    row.optJSONObject("discovery")?.let {d->Text(if(d.optString("state")=="ready")"素材来源：${d.optString("source")} · ${d.optString("title")}" else "公开素材未取得，本轮改用普通话题。")}
                }
                listOf("media_diagnostic" to "图片读取","expression_notice" to "表情选择","memory_notice" to "记忆整理","context_notice" to "话题摘要").forEach {(key,label)->if(row.optString(key).isNotBlank())Text("$label：${row.optString(key)}")}
                TextButton(onClick={expanded=!expanded}){Text(if(expanded)"收起消息正文" else "查看这条消息正文")}
                if(expanded)SelectionContainer {Text("用户：${row.optString("text")}\n回复：${row.optString("reply")}")}
            }}
        }
    }
}
