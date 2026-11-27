package com.mrfeng.kivotoschat

import android.content.Intent
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal fun workflowGoals(text:String):List<String> = text.lines().map{it.trim()}.filter{it.isNotBlank()}.also { goals ->
    require(goals.size in 2..5 && goals.all{it.length in 1..1400}){"需要2至5步，每行一步，每步最多1400字。"}
    require(goals.distinct().size==goals.size){"请合并重复步骤。"}
}
internal fun workflowState(state:String)=when(state){"draft"->"待确认";"running"->"自动推进中";"paused"->"已暂停后续步骤";"blocked"->"停在当前步骤";"stopped"->"已停止";"complete"->"全部步骤已生成文件";"pending"->"等待前一步";"submitted"->"已登记";else->workshopJobLabel(state)}
internal fun workflowMessage(value:JSONObject)=buildString {
    val steps=value.getJSONArray("steps")
    val label=if(steps.optJSONObject(0)?.optString("kind").isNullOrBlank())"依赖流程" else "混合流程"
    append("$label · ${value.getString("id").take(8)}\n${workflowState(value.getString("state"))}")
    for(i in 0 until steps.length()){
        val step=steps.getJSONObject(i)
        append("\n${i+1}. ${step.getString("goal").take(100)} · ${workflowState(step.getString("state"))}")
        mixedWorkflowToolLabel(step.optString("kind")).takeIf{it.isNotBlank()}?.let{append("\n$it · ${step.optString("expectedOutput")}") }
        mixedWorkflowSourceLines(step).forEach{append("\n$it")}
        step.optString("error").takeIf{it.isNotBlank()}?.let{append("\n$it")}
    }
    if(value.optString("error").isNotBlank())append("\n"+value.getString("error"))
    val files=workflowFiles(value)
    if(files.isNotEmpty()){
        append("\n已生成${files.size}份文件（含中间产物），尚需选择位置保存到手机：")
        files.take(5).forEach{append("\n第${it.step}步 · "+it.file.getString("name"))}
        if(files.size>5)append("\n另有${files.size-5}份，可在产物页查看。")
    }else if(value.optString("state")=="complete")append("\n暂未取得可用产物清单，请打开原流程只读核对。")
    workflowOfficeReportNotice(value)?.let{append("\n"+it)}
    append("\n点下方“查看流程产物”预览／保存文件。")
}
internal fun workflowLinkId(detail:String,source:String):String?=try {
    if(!detail.startsWith("dependent-workflow:"))null else JSONObject(detail.substringAfter(':')).takeIf{it.getString("source")==source}?.getString("id")
}catch(_:Exception){null}

internal fun registerChatPythonWorkflow(c:Conversation,id:String,source:String,message:ChatMessage):Conversation {
    require(c.mode=="dialogue" && message.mode=="dialogue" && message.mine && message.text.isNotBlank())
    require(message.attachments.isEmpty()){"此流程入口只接受文字要求，请到制作与素材选择文件输入。"}
    require(c.messages.none{it.id==message.id || it.id=="workflow-$id"}){"已有流程记录，请按原编号查询。"}
    val detail="dependent-workflow:"+JSONObject().put("id",id).put("source",source)
    val receipt=ChatMessage(id="workflow-$id",text="依赖流程登记中 · ${id.take(8)}\n请按原编号核对。",
        mine=false,mode="dialogue",detail=detail,speaker=FILE_ASSISTANT_LABEL,replyToId=message.id)
    return c.copy(messages=c.messages+message.asAssistantOperation()+receipt)
}

@Composable internal fun DependentWorkflowDialog(vm:ChatViewModel,owner:String,inputs:List<Pair<String,String>>,initialGoal:String,stagedIntent:TaskIntent?=null,reviewId:String?=null,pythonRequest:String?=null,mixedInitial:Boolean=false,mixedChatRequest:String?=null,onMixedChatAccepted:()->Unit={},close:()->Unit){
    val context=LocalContext.current;val scope=rememberCoroutineScope()
    var picked by remember(inputs){mutableStateOf(inputs)}
    var text by rememberSaveable(owner){mutableStateOf(initialGoal)}
    var mixed by rememberSaveable(owner){mutableStateOf(mixedInitial)}
    var excluded by rememberSaveable(owner){mutableStateOf(emptyList<Int>())}
    val chosen=(if(mixed)picked else inputs).filterIndexed{index,_->!mixed || index !in excluded}
    fun goals()=if(mixed)mixedWorkflowGoals(text,chosen.map{it.first}.toSet()) else workflowGoals(text)
    var identity by rememberSaveable(owner){mutableStateOf(UUID.randomUUID().toString())}
    var rows by remember{mutableStateOf(JSONArray())}
    var busy by remember{mutableStateOf(false)};var notice by remember{mutableStateOf("")}
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()){uris->
        if(uris.isNotEmpty())scope.launch{
            busy=true
            try{
                val files=withContext(Dispatchers.IO){
                    require(uris.size<=5){"最多选择 5 份资料。"}
                    uris.map{uri->
                        val name=context.contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use{
                            if(it.moveToFirst())it.getString(0)else null
                        } ?: error("读取不到文件名。")
                        val imported=context.contentResolver.openInputStream(uri)?.use{
                            importDocument(context,name,it,ResourceSettings.current)
                        } ?: error("无法打开 $name。")
                        val copy=readDocumentWindow(context,imported,0,(6000/uris.size-512).coerceAtLeast(1)).attachment
                        copy.name to copy.text
                    }
                }
                mobileInputRows(files)
                picked=files;excluded=emptyList();identity=UUID.randomUUID().toString()
                notice="已选取本机提取的文字副本，可核对名称后引用。"
            }catch(e:CancellationException){throw e}
            catch(e:Exception){notice=e.message ?: "读取资料失败。"}
            finally{busy=false}
        }
    }
    val chatPlan=stagedIntent!=null||pythonRequest!=null||mixedChatRequest!=null
    var stagedSubmitted by rememberSaveable(owner){mutableStateOf(false)}
    var confirm by remember{mutableStateOf(false)};var selected by remember{mutableStateOf<String?>(null)}
    var supported by remember{mutableStateOf(false)};var planId by rememberSaveable{mutableStateOf(UUID.randomUUID().toString())}
    var computerReportSupported by remember { mutableStateOf(false) }
    var computerReportOnComplete by rememberSaveable(owner) { mutableStateOf(false) }
    val cfg=vm.cloudConfig.copy();val source=companionSourceKey(cfg)
    var mixedSupported by remember(source) { mutableStateOf(false) }
    suspend fun refresh(){val r=workshopRpc(cfg,JSONObject().put("action","workflow-list"));require(companionSourceKey(vm.cloudConfig)==source);supported=r.optInt("dependentWorkflowVersion")>=1;mixedSupported=r.optInt("artifactGraphVersion")>=1;computerReportSupported=r.optInt("computerReportVersion")>=1;rows=r.getJSONArray("workflows")}
    var queryNotice by remember(source){mutableStateOf("")}
    val running=(0 until rows.length()).any{rows.getJSONObject(it).optString("state")=="running"}
    TaskPageAutoRefresh(source,vm.foreground&&!busy,running,{refresh();queryNotice=""}){
        queryNotice=it.message ?: "未能读取流程状态。"
    }
    fun action(id:String,kind:String){if(busy)return;busy=true;scope.launch{try{workshopRpc(cfg,JSONObject().put("action",kind).put("id",id));refresh();notice="状态已更新。"}catch(e:Exception){notice=e.message.orEmpty()}finally{busy=false}}}
    var retry by remember { mutableStateOf<Triple<String,Int,String>?>(null) }
    retry?.let { (id,index,expected) ->
        AlertDialog(onDismissRequest={retry=null},title={Text("只重试第${index+1}步？")},
            text={Text("会使用已确认的前序产物，从这一失败步骤重新编写并运行。原编号和结果记录保留，这次可能消耗模型额度。")},
            confirmButton={TextButton(enabled=!busy,onClick={
                retry=null;busy=true
                scope.launch {
                    try {
                        workshopRpc(cfg,JSONObject().put("action","workflow-step-retry").put("id",id)
                            .put("step",index).put("expectedJob",expected))
                        refresh()
                        notice="已登记此步骤的新尝试。"
                    } catch(e:CancellationException){throw e}
                    catch(e:Exception){notice="重试未确认，请刷新原流程。"+e.message.orEmpty()}
                    finally{busy=false}
                }
            }){Text("确认重试此步")}},
            dismissButton={TextButton(onClick={retry=null}){Text("取消")}})
    }
    var results by remember{mutableStateOf<String?>(null)}
    results?.let{id->WorkflowResultsDialog(vm,id){results=null};return}
    selected?.let {id->PythonWorkshopDialog(vm,owner,id){selected=null};return}
    val usesPython=!mixed || text.lineSequence().any{it.trimStart().startsWith("Python",ignoreCase=true)}
    if(confirm)AlertDialog(onDismissRequest={confirm=false},title={Text("确认自动执行整个流程？")},text={Text(
        if(mixed) "共 ${goals().size} 步，提交 ${chosen.size} 份已选文字副本。每步按声明的依赖取原件。一个分支遇阻时，其他就绪分支仍可完成。"+
            if(usesPython) "\nPython 由${if(vm.usesHermes(owner))"主电脑 Hermes" else "云端模型"}编写，使用已配置的隔离执行器。其他步骤在服务器处理。" else "\n全部在服务器处理，无需模型或电脑执行器。"
        else "使用本页${chosen.size}份输入和前一步已核验的文本产物。Python 按设置编写并运行，每步可能占用生成额度。确认后自动推进，失败停在原步。")},confirmButton={TextButton(enabled=!busy,onClick={confirm=false;busy=true;scope.launch{try{
        if(chatPlan)stagedSubmitted=true
        vm.submitDependentWorkflow(owner,identity,goals(),mobileInputRows(chosen),stagedIntent,reviewId,pythonRequest,
            computerReportOnComplete=!mixed && computerReportSupported && stagedIntent==null && computerReportOnComplete,
            typed=mixed,mixedChatRequest=mixedChatRequest)
        if(usesPython)context.startForegroundService(Intent(context,PythonWorkshopService::class.java))
        if(pythonRequest!=null || mixedChatRequest!=null){
            if(pythonRequest!=null && draftFor(vm.drafts,owner,"dialogue")==pythonRequest)vm.updateDraft(owner,"dialogue","")
            if(mixedChatRequest!=null)onMixedChatAccepted()
            close()
        } else {
            refresh()
            if(!chatPlan){identity=UUID.randomUUID().toString();text=""}
            notice="流程已登记，进度也会回到原会话。"
        }
    }catch(e:Exception){notice="登记未确认：${e.message}。原编号保留，先刷新核对。"}finally{busy=false}}}){Text("确认全部步骤")}},dismissButton={TextButton(onClick={confirm=false}){Text("返回编辑")}})
    TaskPage(if(mixed)"混合流程" else "依赖流程",{if(!busy)close()}){
        if(stagedIntent!=null){
            Text("两阶段方案 · ${stagedIntent.workflowTitle}",style=MaterialTheme.typography.titleLarge)
            Text("本次原话：${stagedIntent.goal}")
            Text("第一阶段：下方Python制作步骤，确认后运行。第二阶段：完成后选择真实文字产物核验，再到电脑确认。图片保留在本流程和可用带图汇总报告，不传给电脑文字工具。")
            stagedIntent.workflowSteps.forEachIndexed{i,d->Text("电脑阶段${i+1} · ${d.title}\n${d.goal}")}
            if(stagedSubmitted)Text("第一阶段原编号：${identity.take(8)}。已经尝试登记，请刷新原编号核对，不重复创建；若尚无记录，返回原待确认消息核对提示。")
        }
        if(pythonRequest!=null)Text("原消息：$pythonRequest")
        if(pythonRequest!=null && stagedSubmitted)Text("原流程编号：${identity.take(8)}。请核对原编号，避免重复创建。")
        if(!chatPlan)Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
            FilterChip(mixed,{mixed=true;identity=UUID.randomUUID().toString()},enabled=!busy,label={Text("混合工具")})
            FilterChip(!mixed,{mixed=false;identity=UUID.randomUUID().toString()},enabled=!busy,label={Text("纯 Python")})
        }
        if(mixed){
            Text("2 至 5 步。用「1:文件名」引用前序产物，用「资料:文件名」引用已选副本。")
            if(supported&&!mixedSupported)Text("服务器需更新才能使用原件交接及分支恢复。",color=MaterialTheme.colorScheme.error)
            if(text.isBlank())OutlinedButton(enabled=!busy&&!stagedSubmitted,onClick={text=mixedWorkflowTemplate;identity=UUID.randomUUID().toString()}){Text("填入库存报告示例")}
            if(!chatPlan)TextButton(enabled=!busy,onClick={picker.launch(arrayOf("*/*"))}){Text(if(picked.isEmpty())"选择本次资料" else "更换本次资料")}
            picked.forEachIndexed{index,(name,_) ->
                Row{Checkbox(index !in excluded,onCheckedChange={use->
                    excluded=if(use)excluded-index else excluded+index;identity=UUID.randomUUID().toString()
                },enabled=!busy&&!stagedSubmitted);Text(name,Modifier.padding(top=12.dp))}
            }
        } else {
            Text("2 至 5 步，每行一步。中间步骤生成 UTF-8 CSV／JSON／TXT，后一步自动读取真实文件。")
        }
        Text("所选输入："+chosen.joinToString{it.first}.ifBlank{"无"})
        if(stagedSubmitted && mixed)Text("原流程编号 ${identity.take(8)}。请在原会话核对登记状态。")
        if(notice.isNotBlank())Text(notice)
        if(queryNotice.isNotBlank())Text(queryNotice)
        OutlinedTextField(text,{text=it;identity=UUID.randomUUID().toString();planId=UUID.randomUUID().toString()},label={Text(if(mixed)"流程步骤，每行一步" else "总体目标或每行一步")},minLines=4,enabled=!busy&&!stagedSubmitted,modifier=Modifier.fillMaxWidth())
        if(!mixed && vm.usesHermes(owner))OutlinedButton(enabled=!busy&&!vm.busy&&!stagedSubmitted&&text.isNotBlank()&&text.length<=1600,onClick={busy=true;scope.launch{try{
            val raw=vm.planHermesWorkshop(owner,planId,text,mobileInputRows(inputs),dependent=true)
            val plan=parseWorkshopPlan(raw);require(plan.steps.size>=2){plan.note.ifBlank{"未取得可衔接的两步规划。"}}
            text=plan.steps.joinToString("\n"){it.goal.replace('\n',' ')};identity=UUID.randomUUID().toString();notice="Hermes规划已填入，请核对后确认整项流程。"+plan.note
        }catch(e:Exception){notice=e.message.orEmpty()}finally{busy=false}}}){Text("让Hermes规划依赖步骤（不执行）")}
        if (!mixed && computerReportSupported && stagedIntent == null) {
            Row {
                Checkbox(computerReportOnComplete, onCheckedChange = {
                    computerReportOnComplete = it
                    identity = UUID.randomUUID().toString()
                }, enabled = !busy && !stagedSubmitted)
                Column {
                    Text("流程完成后交给主电脑制作 Word")
                    Text("会传输生成的原图、CSV 和文字，最多 420 KiB。请在制作步骤中写明要输出图片。",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        Button(enabled=supported&&(!mixed||mixedSupported)&&!busy&&!vm.busy&&!stagedSubmitted,onClick={try{goals();mobileInputRows(chosen);confirm=true}catch(e:Exception){notice=e.message.orEmpty()}}){Text(if(stagedIntent!=null)"核对并开始第一阶段" else "核对并确认整项流程")}
        Text("暂停只阻止后续步骤，当前步骤可完成；停止还会停止当前子任务。继续核对原编号，已完成的步骤不重做。明确失败且没有产物的步骤可以单独重试。")
        HorizontalDivider()
        for(i in 0 until rows.length()){val w=rows.getJSONObject(i)
            Card(Modifier.fillMaxWidth().padding(vertical=5.dp)){Column(Modifier.padding(12.dp)){
                Text(workflowMessage(w))
                OutlinedButton(onClick={results=w.getString("id")}){Text("查看流程产物 · 预览／保存")}
                Text("来源：${if(w.getString("source")=="qq")"QQ" else "手机"} · 编写：${if(w.getString("generationBackend")=="hermes")"Hermes" else "云端模型"} · 执行：${if(w.getString("executionTarget")=="android")"手机" else "电脑优先／手机后备"}",style=MaterialTheme.typography.bodySmall)
                val state=w.getString("state");val id=w.getString("id")
                Row{if(state=="running")TextButton(enabled=!busy,onClick={action(id,"workflow-pause")}){Text("暂停后续")}
                    if(state in setOf("paused","blocked") || state=="draft" && w.optString("source")!="qq")TextButton(enabled=!busy,onClick={action(id,"workflow-resume")}){Text("继续核对原流程")}
                    if(state !in setOf("complete","stopped"))TextButton(enabled=!busy,onClick={action(id,"workflow-stop")}){Text("停止流程")}}
                val steps=w.getJSONArray("steps");for(n in 0 until steps.length()){val s=steps.getJSONObject(n)
                    if(s.getString("state")!="pending")TextButton(onClick={selected=s.getString("jobId")}){Text("第${n+1}步：文件／错误／一次修正")}
                    if(s.optBoolean("canRetry"))TextButton(enabled=!busy,onClick={retry=Triple(id,n,s.getString("jobId"))}){Text("只重试第${n+1}步")}
                    s.optJSONArray("previousAttempts")?.let { previous ->
                        for (attempt in 0 until previous.length()) {
                            val jobId=previous.getJSONObject(attempt).getString("jobId")
                            TextButton(onClick={selected=jobId}){Text("查看此前尝试 "+jobId.take(8))}
                        }
                    }
                    if((s.optJSONArray("inputNames")?.length() ?: 0) > 0)Text("实际输入："+s.getJSONArray("inputNames").toString(),style=MaterialTheme.typography.bodySmall)
                }
            }}
        }
    }
}
