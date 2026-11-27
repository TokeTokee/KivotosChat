package com.mrfeng.kivotoschat

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

@Composable internal fun ResearchChatRequestDialog(vm:ChatViewModel,owner:String,text:String,reviewId:String?,
    attachments:List<ChatAttachment>, sendTextOnly:()->Boolean,accepted:()->Unit,close:()->Unit){
    val context=LocalContext.current;val coroutine=rememberCoroutineScope()
    val source=remember(owner,text){vm.researchChatScope()}
    val parsed=remember(text){researchChatCommand(text) ?: ResearchChatCommand("analyze")}
    if(parsed.operation=="followup"){ResearchFollowupDialog(vm,owner,text,reviewId,accepted=accepted,close=close);return}
    val previous=remember(owner,text,source){vm.researchChatRows(owner).firstOrNull{it.optJSONObject("request")?.optString("operation")=="readpage"}}
    val command=remember(owner,text){if(parsed.operation=="next")parsed.copy(offset=((previous?.optJSONObject("request")?.optInt("offset",1) ?: 1)+50).coerceAtMost(20000),keywords=previous?.optJSONObject("request")?.optString("keywords").orEmpty())else parsed}
    val nextPage=parsed.operation=="next"
    val previousFiles=remember(owner,text,source){vm.researchChatFiles(owner)}
    var filesText by remember(owner,text,source,attachments){mutableStateOf(
        (if(nextPage)previous?.optJSONObject("request")?.optJSONArray("files") ?: JSONArray() else chatAttachmentsJson(attachments)).toString())}
    var offset by remember(owner,text){mutableStateOf(command.offset.toString())}
    var keywords by remember(owner,text){mutableStateOf(command.keywords)}
    var fullSearch by remember(owner,text){mutableStateOf(command.fullSearch)}
    var analyze by remember(owner,text){mutableStateOf(command.operation in setOf("analyze","next"))}
    var report by remember(owner,text){mutableStateOf(command.report)}
    var production by remember(owner,text){mutableStateOf(command.production)}
    var busy by remember{mutableStateOf(false)};var notice by remember{mutableStateOf("")}
    val files=runCatching{JSONArray(filesText)}.getOrDefault(JSONArray())
    val needsFiles=command.operation in setOf("read","analyze","next")
    val question=if(nextPage)"继续分析资料第${offset}行起的本页，沿用问题："+(previous?.optString("question") ?: text).take(850)else text.removePrefix("/研读 ")
    fun addFiles(added:JSONArray) {
        val combined=JSONArray(files.toString())
        for(index in 0 until added.length())combined.put(added.getJSONObject(index))
        nativeSetRequest(combined,"")
        filesText=combined.toString()
        notice=""
    }
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()){uris->if(uris.isNotEmpty())coroutine.launch{
        busy=true
        try{val a=withContext(Dispatchers.IO){
            require(uris.size+files.length()<=5){"本次最多选择 5 份资料。"};val result=JSONArray()
            val selectedChars=(0 until files.length()).sumOf { files.getJSONObject(it).getString("text").length }
            val window=(minOf(12000,(24000-selectedChars)/uris.size)-1024).coerceAtLeast(1)
            for(uri in uris){
                val name=context.contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use{if(it.moveToFirst())it.getString(0)else null} ?: error("缺少文件名")
                val capacity=ResourceSettings.current
                val row=context.contentResolver.openInputStream(uri)?.use{importDocument(context,name,it,capacity)} ?: error("无法读取文件")
                val selected=readDocumentWindow(context,row,0,window,capacity).attachment
                nativeReadRequest(selected.name,selected.text);result.put(JSONObject().put("name",selected.name).put("text",selected.text))
            };nativeSetRequest(result,"");result
        };addFiles(a)}catch(e:CancellationException){throw e}catch(e:Exception){notice=friendlyApiError(e)}finally{busy=false}
    }}
    fun run(action:suspend ()->Unit){if(busy)return;busy=true;coroutine.launch{try{action()}catch(e:CancellationException){throw e}catch(e:Exception){notice=friendlyApiError(e)}finally{busy=false}}}
    AlertDialog(onDismissRequest={if(!busy)close()},title={Text(when(command.operation){"help"->"直接在聊天使用能力";"export","export-word","export-bundle"->"保存研读报告";"status"->"当前会话研读进度";"skills","skill"->"读取原生技能资料";else->"在此对话处理资料"})},text={Column(Modifier.fillMaxWidth().heightIn(max=500.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
        vm.researchChatProblem()?.let{Text(it,color=MaterialTheme.colorScheme.error)}
        when(command.operation){
            "help"->Text(vm.chatCapabilityHelp(owner))
            "status"->{val rows=vm.researchChatRows(owner);if(rows.isEmpty())Text("本会话没有聊天研读记录。先说：比较这两份资料的成本和风险。");rows.take(10).forEach{Text(researchChatMessage(it).take(1200))};TextButton(onClick={vm.refreshResearchChat();notice="已开始只读查询原编号，没有重新执行。"}){Text("刷新原编号")}}
            "export","export-word","export-bundle"->{val row=vm.researchChatRows(owner).firstOrNull{it.getString("stage")=="done"&&it.has("analysisJob")};if(row==null)Text("本会话还没有已完成的聊天研读报告。原工具页生成的报告仍可在原页导出。")else{
                Text("来自："+row.getString("question"));Text("原分析编号："+row.getString("analysisId"))
                ResearchDeliveryActions(vm,owner,row.getString("id"),preferred=when(command.operation){"export-word"->"word";"export-bundle"->"bundle";else->""}){notice=it}
            }}
            "skills","skill"->Text("确认后读取已配对主电脑的${if(command.operation=="skills")"技能目录"else"技能说明："+command.skill}，结果回到这条对话。不调用模型、不运行技能脚本。若想实际做事，可直接描述目标，助手会选择目前已接入的工具。")
            else->{
                Text("要求：$question")
                Text("仅发送选定文本副本到已配置服务器和主电脑。支持PDF、Office、EPUB、ODF、网页和常见文本的本机提取副本，最多5份，单份12000字、合计24000字；本页选首段，长文可先从聊天“文件”选择所需片段；普通读取每次50行；全文查找扫描这批已选文本副本，返回命中附近片段，不包含原文件未选入的部分。")
                if(nextPage)Text("下一页沿用原研读任务的资料。更换资料时请新建研读。")
                if(files.length()==0)Text("本次未选资料。")
                for(i in 0 until files.length()){
                    val file=files.getJSONObject(i)
                    Row {
                        Text(file.getString("name")+" · "+file.getString("text").length+" 字",Modifier.weight(1f).padding(top=12.dp))
                        if(!nextPage)TextButton(enabled=!busy,onClick={
                            val remaining=JSONArray()
                            for(index in 0 until files.length())if(index!=i)remaining.put(files.getJSONObject(index))
                            filesText=remaining.toString();notice=""
                        }){Text("移除")}
                    }
                }
                if(!nextPage){
                    OutlinedButton(enabled=!busy&&files.length()<5,onClick={picker.launch("*/*")}){Text("添加资料")}
                    if(files.length()>0)TextButton(enabled=!busy,onClick={filesText="[]";notice=""}){Text("清空本次资料")}
                    if(files.length()==0&&previousFiles.length()>0)TextButton(enabled=!busy,onClick={
                        try{addFiles(previousFiles)}catch(e:Exception){notice=friendlyApiError(e)}
                    }){Text("使用上次资料")}
                    if(files.length()==0)TextButton(enabled=!busy,onClick={
                        if(sendTextOnly())accepted()else notice="消息未发送，请检查当前会话状态。"
                    }){Text("仅发送文字")}
                }
                Row{Checkbox(fullSearch,{fullSearch=it;if(it)production=false});Text("全文查找已选副本（需要关键词）",Modifier.padding(top=10.dp))}
                if(!fullSearch)OutlinedTextField(offset,{offset=it.filter{c->c.isDigit()}.take(5)},modifier=Modifier.fillMaxWidth(),label={Text("从第几行开始")},singleLine=true)
                OutlinedTextField(keywords,{keywords=it.take(80)},modifier=Modifier.fillMaxWidth(),label={Text("定位关键词（可空，空格分隔）")})
                Row{Checkbox(analyze,{analyze=it});Text("读取后自动分析并回到对话（会调用模型）",Modifier.padding(top=10.dp))}
                if(analyze&&!fullSearch)Row{Checkbox(production,{production=it});Text("分析后继续制作图表 PNG 与汇总 CSV",Modifier.padding(top=10.dp))}
                if(analyze&&production){
                    Text("后续编写："+(if(vm.usesHermes(owner))"主电脑Hermes"else"原云端模型")+"；执行："+(if(vm.mobileExecutionTarget(owner)=="android")"手机"else"主电脑优先／手机后备")+"。额外调用一次程序生成，沿用原额度和隔离执行器；仅标准库/Pillow，不联网或安装依赖。原始数据最多4份、4500字；附加有截取标记的分析参考。不会截断原始数据。",style=MaterialTheme.typography.bodySmall)
                    if(!vm.mobileToolEnabled(owner,"python"))Text("本会话临时Python尚未允许，请先开启，或取消本项仅研读。",color=MaterialTheme.colorScheme.error)
                }
                if(analyze)Row{Checkbox(report,{report=it});Text("分析后自动准备 Word 和来源证据包（本机生成）",Modifier.padding(top=10.dp))}
                if(analyze&&report)Text("确认即允许读取 → 分析 → 本机生成报告；报告生成不增加模型请求。文件准备好会显示在原会话，保存位置仍由你选择。",style=MaterialTheme.typography.bodySmall)
                Text("离开当前会话仍会在应用前台核对和衔接；应用被完全关闭后，重开时按原编号恢复查询，不重复提交。读取失败或结果未知时不启动分析。",style=MaterialTheme.typography.bodySmall)
            }
        }
        if(notice.isNotBlank())Text(notice,color=MaterialTheme.colorScheme.error)
        if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
    }},confirmButton={
        if(command.operation in setOf("export","export-word","export-bundle","status"))TextButton(enabled=!busy,onClick={run{
            val answer=if(command.operation=="status")vm.researchChatRows(owner).take(6).joinToString("\n\n"){researchChatMessage(it).take(1000)}.ifBlank{"本会话暂无聊天研读记录。"}else notice.ifBlank{"研读报告保存入口已打开；是否写入文件以你选择保存位置后的提示为准。"}
            vm.publishResearchHelp(owner,text,reviewId,answer);accepted()
        }}){Text("完成并返回对话")}
        else TextButton(enabled=!busy&&(!needsFiles||files.length()>0),onClick={run{
            require(vm.researchChatScope()==source){"服务器已切换，请重新核对"}
            require(parsed.operation!="next"||previous!=null){"本会话尚无上一页，请先提交一次资料读取。"}
            require(parsed.operation!="next"||previous!!.getJSONObject("request").optInt("offset",1)<20000){"已到允许的起始行上限，请明确选择新的资料范围。"}
            if(command.operation=="help")vm.publishResearchHelp(owner,text,reviewId)
            else vm.submitResearchChat(owner,text,command.copy(operation=if(needsFiles){if(analyze)"analyze"else"read"}else command.operation,offset=offset.toIntOrNull() ?: 0,keywords=keywords,report=analyze&&report,production=analyze&&production&&!fullSearch,fullSearch=fullSearch),files,source,reviewId,question)
            // The queued source text may differ from the derived next-page question; submit checks that separately.
            accepted()
        }}){Text(if(command.operation=="help")"发到对话，不调用API"else"确认并在对话执行")}
    },dismissButton={TextButton(enabled=!busy,onClick=close){Text("取消")}})
}

@Composable internal fun ResearchChatResultDialog(vm:ChatViewModel,owner:String,id:String,close:()->Unit){
    vm.researchChatRevision
    val r=vm.researchChatRows(owner).firstOrNull{it.getString("id")==id}
    val context=LocalContext.current;val scope=rememberCoroutineScope();var notice by remember{mutableStateOf("")}
    var followup by remember{mutableStateOf(false)}
    var confirmDelete by remember{mutableStateOf(false)};var confirmClear by remember{mutableStateOf(false)};var confirmEnd by remember{mutableStateOf(false)}

    AlertDialog(onDismissRequest=close,title={Text("原任务、来源与报告")},text={Column(Modifier.heightIn(max=520.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
        if(r==null)Text(vm.researchChatProblem() ?: "本机记录不存在或属于另一服务器。没有重新执行。")else{
            SelectionContainer{Text(researchChatMessage(r))}
            if(r.getString("stage") !in researchChatTerminal||r.optJSONObject("production")?.optString("state") in researchProductionActive)TaskActivityBar("正在自动核对读取、分析与制作进度…")
            TextButton(onClick={if(r.getString("stage") in researchChatTerminal)vm.queryResearchOriginal(id)else vm.refreshResearchChat()}){Text("只读刷新原任务")}
            if(r.getString("stage") !in researchChatTerminal)TextButton(onClick={vm.stopResearchChat(id)}){Text("停止后续处理／申请停止原任务")}
            if(r.getString("stage") !in researchChatTerminal)TextButton(onClick={confirmEnd=true}){Text("结束本机衔接，保留原编号")}
            r.optJSONObject("production")?.let{p->
                Text("后续制作："+researchProductionLabel(p))
                if(p.getString("state") in researchProductionActive)TextButton(onClick={vm.stopResearchProduction(id)}){Text("停止后续制作／申请取消原制作任务")}
                ResearchProductionActions(vm,owner,id)
            }
            val result=r.optJSONObject("readResult")
            if(result?.optString("operation")=="readset"){
                val snapshot=vm.researchChatSnapshot(r)
                Text("引用行号仅核对本次片段中是否存在，不证明结论正确。",style=MaterialTheme.typography.bodySmall)
                researchCitations(r.optString("answer"),snapshot).forEach{citation->var expanded by remember(citation.token){mutableStateOf(false)};TextButton(onClick={expanded=!expanded}){Text(citation.token+if(citation.located)" · 查看原文"else" · 未定位")};if(expanded)SelectionContainer{Text(citation.evidence)}}
                var sources by remember{mutableStateOf(false)};TextButton(onClick={sources=!sources}){Text(if(sources)"收起来源"else"展开读取来源与SHA256")};if(sources)SelectionContainer{Text(researchReadSummary(result))}
            }
            if(r.has("analysisJob"))ResearchDeliveryActions(vm,owner,id)
            if(researchCanFollowup(r))OutlinedButton(onClick={followup=true}){Text("基于这次来源继续追问")}

            if(r.getString("stage") in researchChatTerminal)TextButton(onClick={confirmDelete=true}){Text("移除这条本机研读管理记录")}
            TextButton(onClick={confirmClear=true}){Text("清除本会话待复用的资料副本")}
            Text("只清除选材缓存或本机管理记录，不删除原文件、服务器原任务、已返回消息或来源证据。",style=MaterialTheme.typography.bodySmall)
        }
        if(notice.isNotBlank())Text(notice)
    }},confirmButton={TextButton(onClick=close){Text("返回对话")}})
    if(followup)ResearchFollowupDialog(vm,owner,"",null,preferredId=id,accepted={followup=false;close()},close={followup=false})
    if(confirmEnd)AlertDialog(onDismissRequest={confirmEnd=false},title={Text("结束本机衔接？")},text={Text("不再自动开始后续分析，并解除本会话等待。已经在电脑执行的任务可能继续；稍后只查询原编号，不会重新执行。")},confirmButton={TextButton(onClick={vm.endResearchChat(id);confirmEnd=false}){Text("确认结束衔接")}},dismissButton={TextButton(onClick={confirmEnd=false}){Text("取消")}})
    if(confirmDelete)AlertDialog(onDismissRequest={confirmDelete=false},title={Text("移除本机管理记录？")},text={Text("先保存需要的报告。移除后会清理这份本机报告缓存；聊天正文、来源证据、服务器原任务和已另存文件保留。")},confirmButton={TextButton(onClick={runCatching{vm.removeResearchRecord(owner,id)}.onSuccess{close()}.onFailure{notice=it.message.orEmpty()};confirmDelete=false}){Text("确认移除")}},dismissButton={TextButton(onClick={confirmDelete=false}){Text("取消")}})
    if(confirmClear)AlertDialog(onDismissRequest={confirmClear=false},title={Text("清除待复用资料？")},text={Text("下次聊天研读需要重新选文件；不会删除旧报告证据。")},confirmButton={TextButton(onClick={runCatching{vm.clearResearchSources(owner)}.onSuccess{notice="待复用副本已清除"}.onFailure{notice=it.message.orEmpty()};confirmClear=false}){Text("确认清除")}},dismissButton={TextButton(onClick={confirmClear=false}){Text("取消")}})
}

@Composable internal fun ChatSkillRequestDialog(vm:ChatViewModel,owner:String,text:String,ready:(Pair<Triple<String,String,String>,TaskIntent>)->Unit,close:()->Unit){
    val skills=vm.conversations.firstOrNull{it.id==owner}?.workflowSkills.orEmpty()
    val requested=text.replace(Regex("^(?:使用|执行|运行)技能[：: ]+"),"").trim()
    var selected by remember(owner,text){mutableStateOf(skills.singleOrNull{it.name==requested})}
    selected?.let{skill->WorkflowSkillUseDialog(vm,owner,skill,{drafts->
        val live=vm.conversations.firstOrNull{it.id==owner}?.workflowSkills?.firstOrNull{it.id==skill.id}
        if(live!=skill){vm.error="技能模板已变化，请重新选择";selected=null}else ready(Triple(owner,"dialogue",text) to TaskIntent("workflow",text,"复用本会话技能，按当前权限重新确认。",workflowTitle=skill.name,workflowSteps=drafts))
    }){selected=null};return}
    AlertDialog(onDismissRequest=close,title={Text("选择本会话技能模板")},text={Column(Modifier.heightIn(max=450.dp).verticalScroll(rememberScrollState())){
        Text("只复用本会话已有模板，填写参数后会显示实际步骤供确认，不继承旧权限。")
        if(skills.isEmpty())Text("暂无本会话模板。可以直接说目标，让助手选择现有工具；成功的分步任务可再保存为技能。")
        skills.forEach{s->TextButton(onClick={selected=s}){Text(s.name+" · v${s.revision}")}}
    }},confirmButton={TextButton(onClick=close){Text("返回对话")}})
}
