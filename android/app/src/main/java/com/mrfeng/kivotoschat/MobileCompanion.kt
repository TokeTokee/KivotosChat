package com.mrfeng.kivotoschat

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.io.InputStream

internal fun readMobileInput(stream:InputStream):String {
    val output=java.io.ByteArrayOutputStream();val buffer=ByteArray(4096)
    while(true){val count=stream.read(buffer);if(count<0)break;require(output.size()+count<=24000){"输入文件过大，请拆分为6000字以内。"};output.write(buffer,0,count)}
    return Charsets.UTF_8.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(output.toByteArray())).toString().removePrefix("\uFEFF")
}

internal fun mobileToolIntent(text:String):String? = goalToolRoute(text)?.kind?.takeIf {it in mobileRouteKinds}
internal fun mobileToolFor(c:Conversation,mode:String,text:String,python:Boolean,media:Boolean):String? {
    if(mode!="dialogue" || text.trim().length>1000)return null
    val intent=goalToolRoute(text)?.kind ?: return null
    return intent.takeIf{it in mobileRouteKinds && routePermissionIssue(c,it,python,media)==null}
}
internal fun outgoingMessagePath(command:Boolean,mobile:String?,quick:Boolean,textTask:Boolean)=when {
    command->"command";mobile!=null->"mobile";quick->"analyze";textTask->"task";else->"chat"
}
internal fun mobileToolTopic(text:String)=text.replace(Regex("^(?:请|帮我|给我|能帮我)?(?:在网上|网上|上网)?(?:找|搜|推荐|分享)(?:一[张个份些部]|几[张个部])?"),"").replace(Regex("(?:的)?(?:图片|照片|壁纸|视频)(?:吧|哦|给我)?$"),"").trim().take(80).ifBlank{"按我的兴趣"}
internal fun mobileMediaTopic(c:Conversation,text:String,kind:String):String {
    val raw=text.trim().trim('(',')','（','）')
    val subject=Regex("(?:找|搜|分享|发送|发)(?:给我)?(?:一[张个份些部]|几[张个部])?(.+?)(?:图片|照片|壁纸|自拍|视频)").find(raw)?.groupValues?.get(1)
        ?.trim()?.removeSuffix("的") ?: mobileToolTopic(raw)
    return (if(kind=="image"&&subject in setOf("你","你的","自己","你自己"))c.name.substringBefore("（").substringBefore("(").trim() else subject).take(80)
}
internal fun mobileInputRows(files:List<Pair<String,String>>):JSONArray {
    require(files.size<=5 && files.map{it.first}.distinct().size==files.size && files.sumOf{it.second.length}<=6000){"最多5份输入文件，总计6000字。"}
    return JSONArray(files.map{(name,text)->require(Regex("[\\w\\u3400-\\u9fff ()-]{1,80}\\.(txt|csv|json|md|tsv)",RegexOption.IGNORE_CASE).matches(name)&&'\u0000' !in text){"只接受文件名有效的文本/CSV/JSON/Markdown文件。"};JSONObject().put("name",name).put("text",text)})
}
internal fun mobileBatchPrompts(text:String,batch:Boolean):List<String> {
    val rows=if(batch)text.lines().map{it.trim()}.filter{it.isNotBlank()} else listOf(text.trim())
    require(rows.size in 1..5 && rows.all{it.length in 1..1600}){"单个任务最多1600字；分步批量每行一个任务，最多5项。"}
    return rows
}
internal fun mobileTaskId(detail:String,source:String):String? = try {
    if(!detail.startsWith("mobile-tool:"))null else JSONObject(detail.removePrefix("mobile-tool:")).let{if(it.getString("source")==source)it.getString("id") else null}
}catch(_:Exception){null}
internal fun mobileReceiptDetail(detail:String,job:JSONObject?):String {
    if(!detail.startsWith("mobile-tool:"))return detail
    return runCatching {
        val value=JSONObject(detail.removePrefix("mobile-tool:"))
        value.put("receiptState",job?.optString("displayState",job.optString("state")) ?: "missing")
        value.put("receiptTitle",job?.optString("title").orEmpty().take(200))
        value.put("receiptFiles",job?.optJSONArray("files")?.length() ?: 0)
        "mobile-tool:"+value
    }.getOrDefault(detail)
}

internal fun mobileJobMessage(job:JSONObject,workers:JSONArray=JSONArray(),androidRunning:Boolean=false):String {
    val files=job.optJSONArray("files") ?: JSONArray()
    return buildString{append("临时工具 · "+job.getString("title")+"\n"+workshopJobLabel(job.optString("displayState",job.getString("state"))))
        append("\n任务编号："+job.optString("id").take(8))
        append("\n编写后端："+(if(job.optString("generationBackend")=="hermes")"主电脑 Hermes"else"原云端模型"))
        append("\n执行策略："+(if(job.optString("executionTarget")=="android")"手机"else"主电脑优先／手机后备"))
        if(job.optString("worker").isNotBlank())append(" · 领取执行器 "+job.getString("worker").take(8))
        if(job.optString("state")=="queued"){
            val hostOnline=(0 until workers.length()).any{workers.getJSONObject(it).let{w->w.optString("kind")=="host"&&w.optBoolean("online")}}
            append(if(job.optString("executionTarget")=="android")"\n本任务指定手机执行；请保持手机执行器开启并联网。" else if(hostOnline)"\n主电脑执行器在线，等待领取；其他任务可能正在执行。" else if(androidRunning)"\n主电脑执行器离线；安卓后备已开启，等待接手。" else "\n尚无在线主电脑执行器；安卓后备未开启。请在执行器与产物开启后备，或启动主电脑执行器。")
        }
        if(job.optString("state")=="generating")append("\n"+(if(job.optString("generationBackend")=="hermes")workshopGenerationLabel(job) else "服务器正在生成程序，还未交给执行器。"))
        append("\n状态已只读核对；查询不会重做任务。")
        if(job.optString("error").isNotBlank()&&job.optJSONObject("repair")==null)append("\n"+workshopIssueSummary(job.getString("error"))+"\n完整错误保留在“查看原任务与产物”。")
        for(i in 0 until files.length()){val f=files.getJSONObject(i);append("\n${f.getString("name")} · ${f.getInt("size")}字节 · 已生成")}
        if(files.length()>0)append("\n在“手机工具与素材 → 执行器与产物”保存文件。")}
}
internal fun mobileDiscoveryText(result:JSONObject):String {
    if(result.optString("state")!="ready")return "这次没有取得符合主题的公开素材。"+result.optString("reason")
    val link=result.getString("url");require(validDiscoveryLink(link)){"素材来源链接无效。"}
    return listOf(result.getString("title"),result.optString("description"),link,result.optString("author"),result.optString("license"),result.optString("source"),result.optString("coverage"),"主题："+result.optString("topic")+" · "+result.optString("topicSource")).filter{it.isNotBlank()}.joinToString("\n")
}

@Composable
internal fun MobileCompanionDialog(vm:ChatViewModel,owner:String,initialPrompt:String="",initialFiles:List<Pair<String,String>> = emptyList(),close:()->Unit) {
    val c=vm.conversations.firstOrNull{it.id==owner}
    if(c==null){TaskPage("手机工具与素材",close){Text("来源会话已不存在。")};return}
    val context=LocalContext.current;val scope=rememberCoroutineScope();val uri=LocalUriHandler.current
    var python by remember(owner){mutableStateOf(vm.mobileToolEnabled(owner,"python"))}
    var media by remember(owner){mutableStateOf(vm.mobileToolEnabled(owner,"media"))}
    var target by remember(owner){mutableStateOf(vm.mobileExecutionTarget(owner))}
    var prompt by rememberSaveable(owner,initialPrompt){mutableStateOf(initialPrompt)};var batch by rememberSaveable(owner){mutableStateOf(false)}
    var planId by rememberSaveable(owner){mutableStateOf("")}
    var planRaw by rememberSaveable(owner){mutableStateOf("")}
    var files by remember(owner,initialFiles){mutableStateOf(initialFiles)}
    var busy by remember{mutableStateOf(false)};var notice by remember{mutableStateOf("")}
    var submission by rememberSaveable(owner){mutableStateOf("")}
    var search by rememberSaveable(owner){mutableStateOf("按我的兴趣")};var material by remember{mutableStateOf<JSONObject?>(null)}
    var section by rememberSaveable(owner){mutableStateOf("制作与数据")}
    var sectionHistory by rememberSaveable(owner){mutableStateOf(emptyList<String>())}
    fun openSection(value:String) {
        if(value!=section){sectionHistory=sectionHistory+section;section=value}
    }
    val back:()->Unit={
        if(sectionHistory.isNotEmpty()){section=sectionHistory.last();sectionHistory=sectionHistory.dropLast(1)} else close()
    }
    var dependency by rememberSaveable{mutableStateOf(false)}
    if(dependency){DependentWorkflowDialog(vm,owner,files,prompt){dependency=false};return}
    var workshop by rememberSaveable{mutableStateOf(false)}
    if(workshop){PythonWorkshopDialog(vm,owner){workshop=false};return}
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()){uris->
        scope.launch{try{busy=true;val rows=withContext(Dispatchers.IO){
            require(uris.size in 1..5){"请选择1至5份文件。"};uris.map{u->
                val name=context.contentResolver.query(u,arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),null,null,null)?.use{if(it.moveToFirst())it.getString(0)else null} ?: error("缺少文件名")
                val row=context.contentResolver.openInputStream(u)?.use{importDocument(context,name,it,ResourceSettings.current)} ?: error("无法读取所选文件")
                val selected=readDocumentWindow(context,row,0,(6000/uris.size-512).coerceAtLeast(1)).attachment
                selected.name to selected.text
            }
        };mobileInputRows(rows);files=rows;submission="";planRaw="";if(vm.hermesChatStore.pending(owner)==null)planId="";notice="已提取本机文字片段并带入预览，尚未发送；制作接口仍最多6000字，完整原件保留在容量与资源。"}catch(e:CancellationException){throw e}catch(e:Exception){notice=e.message ?: "读取失败"}finally{busy=false}}
    }
    TaskPage("制作与素材",back){
        Row(Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            listOf("制作与数据","公开素材","权限与执行").forEach {value->FilterChip(section==value,{openSection(value)},label={Text(value)})}
        }
        if(notice.isNotBlank())Card(Modifier.fillMaxWidth()){Text(notice,Modifier.padding(16.dp),style=MaterialTheme.typography.bodyMedium)}
        AppRow("任务与产物",glyph=UiGlyph.Folder,onClick={workshop=true})
        if(section!="权限与执行")AppRow("聊天自动工具", detail=if(section=="制作与数据") (if(python)"已允许自动制作"else"自动制作未开启") else (if(media)"已允许素材检索"else"素材检索未开启"),glyph=UiGlyph.Tools,onClick={openSection("权限与执行")})
        if(section=="权限与执行") {
        ToolSection("聊天授权","开关只影响本会话，默认关闭。") {
            Text("这些开关只控制聊天自动提交；显式制作按钮仍需你确认具体输入与目标。剧情模式使用显式入口。",style=MaterialTheme.typography.bodyMedium)
        }
        ToolSection("Python执行设备") {
        listOf("android" to "指定手机执行（默认）","auto" to "主电脑优先／手机后备").forEach{(value,label)->FilterChip(selected=target==value,enabled=!busy&&!vm.busy&&submission.isBlank(),onClick={target=value;vm.setMobileExecutionTarget(owner,value)},label={Text(label)})}
        }
        ToolSection("本会话自动工具") {
        Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {Text("Python 制作",Modifier.weight(1f));Switch(python,{python=it;vm.setMobileTool(owner,"python",it)},enabled=!vm.busy)}
        Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {Text("图片与视频检索",Modifier.weight(1f));Switch(media,{media=it;vm.setMobileTool(owner,"media",it)},enabled=!vm.busy)}
        }
        ToolSection("数据与费用") {
        Text("确认后会向已配置服务器发送文件与允许的记忆。编写程序会调用模型；搜索 API 后备可能按次收费。",style=MaterialTheme.typography.bodyMedium)
        ToolExplanation("完整权限与额度说明") {
        Text("开关默认关闭。程序编写后端："+(if(vm.usesHermes(owner))"主电脑Hermes，需要电脑开机；不静默换云端。"else"原云端模型。")+"沿用手机每日30次额度，Hermes另受原有24小时200次与队列限制；搜索只查询公开来源；B站直接检索失败时可使用现有官方搜索API后备，产生按次费用并计入手机30次综合额度。文件与记忆只在执行／检索确认后发送到已配置服务器。")
        }
        }
        }
        if(section=="制作与数据") {
        ToolSection("1 · 准备输入","选择需要参与制作的文字资料，可先查看再提交。") {
        OutlinedButton(onClick={dependency=true}){Text("创建多步骤流程")} 
        OutlinedButton(enabled=!busy&&!vm.busy,onClick={picker.launch(arrayOf("text/*","application/json","application/octet-stream"))}){Text("添加文本或 CSV")}
        Text("已选 ${files.size}/5 份 · ${files.sumOf{it.second.length}}/6000 字",style=MaterialTheme.typography.bodySmall)
        ToolExplanation("输入范围与执行限制") {
            Text("总计最多6000字。只读取你选择的文件，数据传入离线程序的INPUT_FILES字典；不开放真实目录、网络或安装包权限。",style=MaterialTheme.typography.bodySmall)
        }
        }
        files.forEach{(name,text)->ToolSection(name,"${text.length}字") {
            var expanded by rememberSaveable(name,text){mutableStateOf(false)}
            ToolPageBackHandler(expanded){expanded=false}
            SelectionContainer{Text(if(expanded)text else text.take(350),style=MaterialTheme.typography.bodyMedium)}
            if(text.length>350)TextButton(onClick={expanded=!expanded}){Text(if(expanded)"收起文字" else "查看全部输入文字")}
            TextButton(enabled=!busy,onClick={files=files.filterNot{it.first==name};submission="";planRaw="";if(vm.hermesChatStore.pending(owner)==null)planId=""}){Text("移除此文件")}
        }}
        ToolSection("2 · 填写制作要求") {
        Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {Text("批量制作",style=MaterialTheme.typography.bodyLarge);Text("每行一个任务，最多5项",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)}
            Switch(batch,{batch=it;submission=""},enabled=!busy)
        }
        OutlinedTextField(prompt,{prompt=it;submission="";planRaw="";if(vm.hermesChatStore.pending(owner)==null)planId=""},label={Text("例如：读取所有CSV，按类别汇总并画图；附汇总CSV")},minLines=3,modifier=Modifier.fillMaxWidth(),enabled=!busy)
        if(vm.usesHermes(owner)) {
            OutlinedButton(enabled=!busy&&!vm.busy&&prompt.isNotBlank(),onClick={scope.launch {busy=true;try{
                val pending=vm.hermesChatStore.pending(owner)
                if(planId.isBlank())planId=pending?.takeIf {it.optString("phase")=="toolPlan"}?.getString("anchor") ?: UUID.randomUUID().toString()
                planRaw=vm.planHermesWorkshop(owner,planId,prompt,mobileInputRows(files));notice="规划已收到，尚未执行；可编辑下方要求再确认发送。"
            }catch(e:Exception){notice="规划未完成："+e.message+"。原编号保留，修改来源后不能套用原结果。"}finally{busy=false}}}){Text("发送所选数据给Hermes规划（不执行）")}
            Text("规划最多5项互相独立的任务；会调用Hermes并发送所选文本数据，确认执行时才提交给程序执行器。")
            if(planRaw.isNotBlank()){
                val plan=remember(planRaw){parseWorkshopPlan(planRaw)}
                Text(plan.note)
                plan.steps.forEachIndexed {index,step->Text("${index+1}. ${step.title}\n${step.goal}")}
                TextButton(enabled=!busy&&plan.steps.isNotEmpty(),onClick={prompt=plan.steps.joinToString("\n"){it.goal.replace('\n',' ').replace('\r',' ')};batch=true;submission="";notice="已填入可编辑批量要求。检查后点击确认创建任务。"}){Text("填入批量任务，继续编辑和确认")}
                TextButton(enabled=!busy,onClick={planRaw="";planId=""}){Text("收起规划")}
            }
        }
        }
        ToolSection("3 · 确认并提交") {
        Text("所选数据会发送至已配置服务器，程序编写会调用模型。执行设备："+(if(target=="android")"手机" else "主电脑优先／手机后备"),style=MaterialTheme.typography.bodySmall)
        Button(modifier=Modifier.fillMaxWidth(),enabled=!busy&&!vm.busy&&prompt.isNotBlank(),onClick={scope.launch{busy=true;try{
            val goals=mobileBatchPrompts(prompt,batch);val inputs=mobileInputRows(files);if(submission.isBlank())submission=UUID.randomUUID().toString()
            vm.submitMobileBatch(owner,submission,goals,inputs)
            notice="任务已登记。批量按队列独立执行，可在执行器与产物查看、保存；没有等待本次页面完成才运行。";submission="";prompt=""
        }catch(e:Exception){notice="未确认全部登记："+(e.message ?: "连接失败")+"。原任务编号保留，重按同一按钮只核对相同编号；先到任务列表查看。"}finally{busy=false}}}){Text("确认发送所选数据并创建任务")}
        }
        }
        if(section=="公开素材") {
        ToolSection("网上找图／B站视频","输入主题，查看公开来源与授权信息。") {
        OutlinedTextField(search,{search=it.take(80)},label={Text("主题，或“按我的兴趣”")},modifier=Modifier.fillMaxWidth(),enabled=!busy)
        Text("按兴趣检索会使用本角色允许的已确认记忆。搜索 API 后备可能产生按次费用。",style=MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){listOf("image" to "找图片","video" to "找视频").forEach{(kind,label)->Button(enabled=!busy&&!vm.busy&&search.isNotBlank(),onClick={scope.launch{busy=true;try{material=vm.discoverMobile(owner,kind,search);notice=if(material?.optString("state")=="ready")"已取得真实公开来源。" else "未找到符合主题的素材，可换词再试。"}catch(e:Exception){notice=e.message.orEmpty()}finally{busy=false}}}){Text(label)}}}
        ToolExplanation("记忆使用与素材来源说明") {
            Text("按兴趣使用当前角色允许的已确认记忆；不读取其他QQ、角色或候选记忆。B站先按主题搜索，失败才尝试有匹配的热门素材；不拿无关热门充数。视频分享为来源链接及封面，不下载整段视频。")
        }
        }
        material?.let{m->ToolSection("检索结果") {SelectionContainer{Text(mobileDiscoveryText(m))};if(m.optString("state")=="ready")OutlinedButton(onClick={uri.openUri(m.getString("url"))}){Text("打开真实来源")}}}
        }
    }
}
