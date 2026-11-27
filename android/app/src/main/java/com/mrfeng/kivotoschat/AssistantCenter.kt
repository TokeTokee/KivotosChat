package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import org.json.JSONArray

internal data class AssistantCapability(val id:String,val title:String,val description:String)
internal val assistantCapabilityCatalog=listOf(
    AssistantCapability("text","电脑文字整理","通过main助手整理文字和推理。"),
    AssistantCapability("files","文本文件读写","通过filework处理已批准工作目录内的文本文件，保留修改保护。"),
    AssistantCapability("history","历史查询与恢复","查询保护快照；恢复仍需单独预览并确认。"),
    AssistantCapability("documents","Office文档","生成及校验Word、Excel、PPT，使用已有文档打开与副本保存入口。"),
    AssistantCapability("research","网页、PDF与知识库","通过研究助手搜索、阅读资料和操作隔离研究知识库。"),
    AssistantCapability("desktop","桌面与软件操作","操作已绑定的电脑桌面；需要电脑本地授权。"))
internal fun assistantCapabilityKey(kind:String):String=when(kind){
    "text"->"text";"computer_files"->"files";"computer_snapshots","computer_restore"->"history"
    "computer_documents"->"documents";"computer_web"->"research";"computer_desktop","computer_operation"->"desktop"
    else->error("不支持的电脑任务类型。")
}
internal fun readDisabledCapabilities(raw:JSONArray?):Set<String> {
    if(raw==null)return emptySet()
    require(raw.length()<=assistantCapabilityCatalog.size)
    return (0 until raw.length()).map {raw.getString(it)}.also {ids->
        require(ids.distinct().size==ids.size && ids.all {id->assistantCapabilityCatalog.any {it.id==id}})
    }.toSet()
}
internal fun disabledAssistantCapabilities(raw:org.json.JSONObject):Set<String> {
    if(!raw.has("disabledComputerCapabilities"))return emptySet()
    require(raw.get("disabledComputerCapabilities") is JSONArray) {"会话能力配置无效，不能自动启用。"}
    return readDisabledCapabilities(raw.getJSONArray("disabledComputerCapabilities"))
}
internal fun withAssistantCapability(c:Conversation,id:String,enabled:Boolean):Conversation {
    require(assistantCapabilityCatalog.any {it.id==id})
    return c.copy(disabledComputerCapabilities=if(enabled)c.disabledComputerCapabilities-id else c.disabledComputerCapabilities+id)
}
internal fun requireAssistantCapability(c:Conversation,kind:String) {
    validateFileAssistant(c)
    val key=assistantCapabilityKey(kind)
    require(key !in c.disabledComputerCapabilities) {"当前会话已关闭“${assistantCapabilityCatalog.first {it.id==key}.title}”，可在助手中心重新开启。"}
}
internal fun assistantCapabilityReference(c:Conversation):String {
    val enabled=assistantCapabilityCatalog.filter {c.fileAssistantEnabled && it.id !in c.disabledComputerCapabilities}.joinToString("、") {it.title}
    val disabled=assistantCapabilityCatalog.filter {!c.fileAssistantEnabled || it.id in c.disabledComputerCapabilities}.joinToString("、") {it.title}
    return "应用当前会话设置：允许提交的电脑能力为${enabled.ifBlank {"无"}}；停用能力为${disabled.ifBlank {"无"}}。需要停用能力时返回澄清，提示用户在助手中心调整，不选择停用工具，不声称已经执行。此设置不授予额外权限。\n"
}
internal data class AssistantConnectionReport(val environment:String,val journal:Boolean,val identityChecked:Boolean,val time:Long)
internal fun assistantEnvironmentLabel(kind:String):String=when(kind){"private"->"助手独立桌面";"host"->"主电脑";else->error("未知电脑环境，不能回退。")}
internal fun requireAssistantIdentity(binding:PrivateDesktopBinding,config:ApiConfig,observed:PrivateDesktopIdentity) {
    validatePrivateDesktopIdentity(observed)
    require(binding.matches(config) && binding.identity==observed) {"独立桌面身份与已确认的安装或节点不一致。"}
}

@Composable
internal fun AssistantCenterDialog(vm:ChatViewModel,owner:String,export:(String)->Unit,exportReport:(String)->Unit=export,backup:()->Unit={},dismiss:()->Unit) {
    val c=vm.conversations.firstOrNull {it.id==owner}
    if(c==null){TaskPage("助手中心",dismiss){Text("来源会话已不存在。")};return}
    var tab by rememberSaveable {mutableStateOf("overview")}
    var memoryLearning by remember {mutableStateOf(false)}
    if(memoryLearning){MemoryCenterDialog(vm,owner){memoryLearning=false};return}
    var rolePreferences by remember {mutableStateOf(false)}
    var roleLibrary by remember {mutableStateOf(false)}
    var textKnowledge by rememberSaveable {mutableStateOf(false)}
    if(textKnowledge)KnowledgeBookDialog(vm,owner){textKnowledge=false}
    var worldBook by rememberSaveable {mutableStateOf(false)}
    var knowledge by remember {mutableStateOf(false)}
    if(knowledge)SharedKnowledgeDialog(vm,owner){knowledge=false}
    if(worldBook)WorldBookDialog(vm,owner){worldBook=false}
    if(roleLibrary)RoleLibraryDialog(vm,owner,dismiss={roleLibrary=false},onCreated={roleLibrary=false;dismiss()})
    if(rolePreferences)RoleExperienceDialog(vm,owner){rolePreferences=false}
    var recognition by remember {mutableStateOf(false)};if(recognition)AssistantRecognitionDialog(vm,owner){recognition=false}
    var mobileTools by rememberSaveable {mutableStateOf(false)}
    if(mobileTools){MobileCompanionDialog(vm,owner){mobileTools=false};return}
    var messaging by rememberSaveable {mutableStateOf(false)}
    if(messaging)MessagingDialog(vm,owner){messaging=false}
    var cloud by remember {mutableStateOf(false)};if(cloud)CloudDialog(vm,c){cloud=false}
    var connection by remember {mutableStateOf(false)};if(connection)OpenClawSettings(vm){connection=false}
    var environment by remember {mutableStateOf(false)};if(environment)PrivateDesktopDialog(vm){environment=false}
    var access by remember {mutableStateOf(false)};if(access)DesktopAccessDialog(vm){access=false}
    var workflows by remember {mutableStateOf(false)};var taskId by remember {mutableStateOf<String?>(null)}
    if(workflows)ComputerWorkflowsDialog(vm,owner,{id->workflows=false;taskId=id}){workflows=false}
    taskId?.let {id->AssistantTasksDialog(vm,owner,export=export,initialTaskId=id){taskId=null}}
    var capabilities by remember {mutableStateOf(false)};if(capabilities)ComputerCapabilitiesDialog(vm,owner,{capabilities=false;workflows=true}){capabilities=false}
    var summary by remember {mutableStateOf(false)};if(summary)ContextSummaryDialog(vm,c){summary=false}
    val uri=LocalUriHandler.current
    var report by remember {mutableStateOf<AssistantConnectionReport?>(null)}
    var notice by remember {mutableStateOf("")}
    TaskPage("助手中心 · ${c.name}",dismiss) {
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            listOf("overview" to "总览","role" to "角色相处","capabilities" to "能力","context" to "上下文","connection" to "连接与记录").forEach {(id,label)->FilterChip(selected=tab==id,onClick={tab=id},label={Text(label)})}
        }
        if(tab=="overview") {
            Button(onClick={mobileTools=true}){Text("手机工具与素材")}
            CompanionOverview(vm,c,exportReport,backup) {action->when(action){
                "qq"->messaging=true;"cloud"->cloud=true;"role"->rolePreferences=true;"memory"->memoryLearning=true
                "worldbook"->worldBook=true;"knowledge"->textKnowledge=true;"events"->knowledge=true
                "context"->summary=true;"connection"->tab="connection"
            }}
        } else if(tab=="role") {
            Text("${c.name} 的相处设置",style=MaterialTheme.typography.titleMedium)
            Text("称呼：${c.rolePreferences.address.ifBlank {"沿用原设定"}}")
            Text("记忆来源：${roleMemoryScopeLabel(c.rolePreferences.memoryScope)}")
            Text("已启用记忆${c.memories.count {it.enabled}}条，当前来源策略允许${eligibleRoleMemories(c).count {it.enabled}}条；请求时还会按关键词、置顶和预算选取。")
            Text("相处约定、说话风格和示例与原角色卡分别保存，仅影响当前会话。示例不会当作真实共同经历，也不会自动新增记忆。")
            Button(enabled=!vm.busy,onClick={rolePreferences=true}){Text("设置称呼、风格与记忆来源")}
            OutlinedButton(enabled=!vm.busy,onClick={roleLibrary=true}){Text("角色模板与语气示例库")}
            OutlinedButton(enabled=!vm.busy,onClick={worldBook=true}){Text("世界书与角色资料")}
            OutlinedButton(enabled=!vm.busy,onClick={textKnowledge=true}){Text("聊天资料库 · 笔记与文本")}
            OutlinedButton(enabled=!vm.busy,onClick={knowledge=true}){Text("角色自动关联与事件")}
            OutlinedButton(enabled=!vm.busy,onClick={memoryLearning=true}){Text("长期记忆 · 待审${c.pendingMemories.size}条")}
        } else if(tab=="capabilities") {
            Button(onClick={mobileTools=true}){Text("手机工具与素材 · 数据／批量／找图／找视频")}
            Text("可为当前角色或多人会话开启对话模式的手机自动工具。剧情仍在工具页明确提交，电脑授权独立管理。")
            Text("当前会话的电脑任务能力",style=MaterialTheme.typography.titleMedium)
            Text("开关控制这个会话从手机提交的新任务；电脑插件仍由电脑管理。已提交操作不撤回，历史任务仍可只读查询，电脑本地授权继续有效。")
            Row {Switch(checked=c.fileAssistantEnabled,enabled=!vm.busy,onCheckedChange={vm.setAssistantRecognition(owner,it,c.quickTaskRecognition)});Text("文件助手总开关",Modifier.padding(start=8.dp,top=12.dp))}
            assistantCapabilityCatalog.forEach {item->Card(Modifier.fillMaxWidth()){Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                Row {Column(Modifier.weight(1f)){Text(item.title,style=MaterialTheme.typography.titleSmall);Text(if(!c.fileAssistantEnabled)"总开关已关闭" else if(item.id in c.disabledComputerCapabilities)"本会话已停用" else "本会话允许提交",style=MaterialTheme.typography.bodySmall)}
                    Switch(checked=item.id !in c.disabledComputerCapabilities,enabled=!vm.busy && c.fileAssistantEnabled,onCheckedChange={checked->vm.persist(vm.conversations.map {if(it.id==owner)withAssistantCapability(it,item.id,checked) else it})})}
                Text(item.description)
            }}}
            OutlinedButton(onClick={capabilities=true}){Text("查看能力说明与准备验收")}
            OutlinedButton(onClick={recognition=true}){Text("快速任务识别设置")}
            Text("同一研究助手提供网页、PDF、知识库工具，因此按一组控制。其他角色会话有各自的开关。",style=MaterialTheme.typography.bodySmall)
        } else if(tab=="context") {
            val state=contextCompactionState(c)
            Text("${c.name} 的聊天上下文",style=MaterialTheme.typography.titleMedium)
            Text(state.description)
            Text("原聊天 ${c.messages.size} 条 · 尚未压缩的有效正文约 ${state.characters} 字符")
            Text("历史预算 ${c.contextBudgetChars} 字符 · 接近 ${compactionTriggerChars(c)} 字符时检查 · 保留最近 ${c.contextKeepMessages} 条作为压缩分界")
            if(c.compactLastSuccessAt>0)Text("最近成功："+java.time.Instant.ofEpochMilli(c.compactLastSuccessAt).atZone(java.time.ZoneId.of("Asia/Shanghai")).toLocalDateTime().toString())
            if(c.compactLastError.isNotBlank())Text(c.compactLastError,color=MaterialTheme.colorScheme.error)
            if(vm.requestingId==owner && vm.busy && vm.summaryNotice.isNotBlank())Text(vm.summaryNotice)
            OutlinedButton(onClick={summary=true}){Text("设置压缩与管理摘要")}
            Text("只管理手机主动聊天。电脑任务和服务器定时联系使用各自的请求流程；这里不会删除聊天、修改长期记忆或触发电脑操作。")
        } else {
            OutlinedButton(enabled=vm.loaded,onClick={messaging=true}){Text("QQ与外部聊天接入")}
            Text("电脑连接与已有记录",style=MaterialTheme.typography.titleMedium)
            Text("连接配置在本机共用。检查只读取任务服务和独立环境身份，不调用模型、不截图、不操作文件。")
            Button(enabled=!vm.busy,onClick={notice="正在只读检查连接…";vm.inspectAssistantConnection {value,error->report=value;notice=error}}){Text("只读检查当前连接")}
            report?.let {r->Text("环境：${r.environment}\n任务结果存储：${if(r.journal)"接口支持" else "未确认"}\n独立桌面身份：${if(r.identityChecked)"已核验" else "主电脑入口，未做虚拟机核验"}")}
            if(notice.isNotBlank())Text(notice)
            OutlinedButton(enabled=!vm.busy,onClick={connection=true}){Text("电脑连接设置")}
            OutlinedButton(enabled=!vm.busy,onClick={environment=true}){Text("切换主电脑 / 独立桌面")}
            OutlinedButton(onClick={access=true}){Text("电脑查看与控制授权")}
            OutlinedButton(onClick={workflows=true}){Text("分步任务与连续执行")}
            Text("界面与管理流程参考 AstrBot 的插件配置、人格能力及上下文管理设计，基于现有代码独立实现。")
            TextButton(onClick={uri.openUri("https://github.com/AstrBotDevs/AstrBot")}){Text("查看 AstrBot 项目")}
        }
    }
}
