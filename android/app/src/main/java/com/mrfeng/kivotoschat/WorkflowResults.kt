package com.mrfeng.kivotoschat

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONObject

internal data class WorkflowFile(val step:Int,val jobId:String,val file:JSONObject)
internal fun workflowFiles(value:JSONObject):List<WorkflowFile> {
    val steps=value.optJSONArray("steps") ?: return emptyList()
    return buildList {for(i in 0 until steps.length()){
        val step=steps.getJSONObject(i);val files=step.optJSONArray("files") ?: continue
        for(n in 0 until files.length()){
            val file=files.getJSONObject(n)
            val id=file.optString("jobId").ifBlank{step.getString("jobId")}
            require(runCatching{java.util.UUID.fromString(id).toString()==id}.getOrDefault(false)){"产物任务编号无效。"}
            require(validWorkshopName(file.getString("name"))&&file.getInt("idx")>=0&&Regex("[a-f0-9]{64}").matches(file.getString("sha256"))){"产物清单无效。"}
            add(WorkflowFile(i+1,id,file))
        }
    }}
}

internal fun workflowOfficeReportNotice(value:JSONObject):String? {
    val r=value.optJSONObject("officeReport") ?: return null
    return if(r.optString("state")=="complete"&&(r.optJSONArray("files")?.length() ?: 0)>0)"流程报告已生成（DOCX），可在产物页保存；投递状态需另行核对。"
    else r.optString("error").ifBlank{"流程步骤已完成，报告尚未生成。可仅恢复报告，不重做步骤。"}
}
internal fun workflowResultFiles(value:JSONObject):List<WorkflowFile> = buildList {
    addAll(workflowFiles(value))
    for ((key, step) in listOf("officeReport" to 0, "computerReport" to -1)) {
        val report = value.optJSONObject(key) ?: continue
        val files = report.optJSONArray("files") ?: continue
        val surrogate = JSONObject().put("steps", org.json.JSONArray().put(
            JSONObject().put("jobId", report.getString("jobId")).put("files", files)
        ))
        addAll(workflowFiles(surrogate).map { it.copy(step = step) })
    }
}

internal fun workflowFileOrigin(step:Int):String = when(step) {
    -1 -> "主电脑 Word 报告"
    0 -> "流程汇总报告"
    else -> "第 $step 步"
}

@Composable internal fun WorkflowResultsDialog(vm:ChatViewModel,id:String,close:()->Unit){
    val config=remember(id){vm.cloudConfig.copy()};val source=companionSourceKey(config)
    val context=LocalContext.current;val scope=rememberCoroutineScope()
    var flow by remember(id){mutableStateOf<JSONObject?>(null)}
    var queryNotice by remember(id){mutableStateOf("正在只读查询原流程…")}
    var notice by remember(id){mutableStateOf("")}
    var refreshing by remember(id){mutableStateOf(false)}
    var showSteps by remember(id){mutableStateOf(false)}
    var loading by remember{mutableStateOf(false)};var saving by remember{mutableStateOf(false)}
    var pending by remember{mutableStateOf<Pair<JSONObject,WorkflowFile>?>(null)}
    var report by remember{mutableStateOf<JSONObject?>(null)}
    var computerReportSelection by remember(id){mutableStateOf<JSONObject?>(null)}
    var handoff by remember(id){mutableStateOf(false)}
    var packaging by remember(id){mutableStateOf(false)}
    if(packaging){flow?.let{WorkflowPackageDialog(vm,config,it){packaging=false}};return}
    val savedPlan=stagedFlowLink(vm.conversations,source,id)
    var showPlan by remember(id){mutableStateOf(false)}
    if(showPlan&&savedPlan!=null){StagedPlanDetails(savedPlan){showPlan=false};return}
    if(handoff){flow?.let{WorkflowHandoffDialog(vm,config,it){handoff=false}};return}
    report?.let{data->WorkflowReportDialog(vm,config,data,close={report=null},saved={message->notice=message;report=null})}
    val export=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")){uri->
        val selected=pending;pending=null
        if(uri!=null&&selected!=null)scope.launch{saving=true;try{
            require(companionSourceKey(vm.cloudConfig)==source){"连接已变化，请回原服务器保存。"}
            withContext(Dispatchers.IO){
                val bytes=workshopVerifiedBytes(selected.first,selected.second.file.getString("name"),selected.second.file.getString("sha256"))
                context.contentResolver.openOutputStream(uri)?.use{it.write(bytes)} ?: error("无法保存到所选位置")
            };notice="已保存："+selected.second.file.getString("name")+"，SHA256核对一致。"
        }catch(e:Exception){notice=e.message ?: "保存未完成"}finally{saving=false}}
    }
    suspend fun refresh(){
        if(refreshing)return
        refreshing=true
        try{
            require(companionSourceKey(vm.cloudConfig)==source){"服务器连接已变化，请切回原服务器查询。"}
            val value=readOriginalWorkflow(config,id)
            require(companionSourceKey(vm.cloudConfig)==source){"查询期间连接已变化，未采用旧结果。"}
            if(value==null){flow=null;queryNotice="未找到原流程 ${id.take(8)}。请核对原服务器及保留期。"}
            else{
                workflowResultFiles(value)
                if(flow?.toString()!=value.toString())flow=value
                queryNotice=""
            }
        } finally{refreshing=false}
    }
    val sameSource=companionSourceKey(vm.cloudConfig)==source
    TaskPageAutoRefresh(source to id,vm.foreground&&sameSource,flow?.let{workflowProgress(it).running}==true,{refresh()}){
        queryNotice="查询未成功："+(it.message ?: "连接失败")
    }
    computerReportSelection?.let { value ->
        ComputerReportPicker(value, close = { computerReportSelection = null }) { selected ->
            computerReportSelection = null
            loading = true
            scope.launch {
                try {
                    require(companionSourceKey(vm.cloudConfig)==source){"连接已变化，未提交主电脑报告。"}
                    val response = submitComputerReport(config, value, selected)
                    require(companionSourceKey(vm.cloudConfig)==source){"连接已变化，请回原服务器查询。"}
                    flow = JSONObject(value.toString()).put("computerReport", response)
                    vm.refreshWorkflowMessages(id)
                    notice = ""
                } catch(e:CancellationException) { throw e }
                catch(e:Exception) { notice = "主电脑报告提交未确认。请刷新原流程核对。"+e.message.orEmpty() }
                finally { loading = false }
            }
        }
    }
    TaskPage("流程产物 · ${id.take(8)}",close){
        if(!sameSource)Text("服务器连接已变化，请切回原服务器查询。")
        if(queryNotice.isNotBlank())Text(queryNotice)
        if(notice.isNotBlank())Text(notice)
        if(savedPlan!=null)OutlinedButton(onClick={showPlan=true}){Text("查看保存的两阶段方案 · 不执行")}
        TextButton(enabled=sameSource&&!refreshing&&!loading,onClick={scope.launch{
            try{refresh()}catch(e:CancellationException){throw e}
            catch(e:Exception){queryNotice="查询未成功："+(e.message ?: "连接失败")}
        }}){Text("刷新原流程（只读）")}
        flow?.takeIf{sameSource}?.let{value->
            WorkflowProgressSummary(workflowProgress(value))
            TextButton(onClick={showSteps=!showSteps}){Text(if(showSteps)"收起步骤与错误" else "查看步骤与错误")}
            if(showSteps)Text(workflowMessage(value))
            if(value.optString("state")=="complete"&&workflowFiles(value).any{workshopReadableFile(it.file.getString("name"))})OutlinedButton(enabled=!loading&&!saving,onClick={handoff=true}){Text("把核验产物交给电脑继续 · 分步任务")}
            val files=workflowResultFiles(value).sortedBy{it.step}
            if(value.optString("state")=="complete"&&files.isNotEmpty()){
                OutlinedButton(enabled=!loading&&!saving,onClick={packaging=true}){Text("打包原流程文件 · 手机／电脑取回")}
            }
            if(value.optString("state")=="complete"&&reportFiles(value).isNotEmpty())OutlinedButton(enabled=!loading&&!saving,onClick={report=JSONObject(value.toString())}){Text("生成 Word 汇总报告 · 含图表与数据")}
            ComputerReportActions(value, !loading && !saving) { computerReportSelection = value }
            value.optJSONObject("officeReport")?.let{rep->
                Text(workflowOfficeReportNotice(value) ?: "",style=MaterialTheme.typography.bodySmall)
                if(rep.optInt("recoveryVersion")>=1&&rep.optString("state") in setOf("failed","pending"))OutlinedButton(enabled=!loading&&!saving,onClick={scope.launch{
                    loading=true
                    try{
                        require(companionSourceKey(vm.cloudConfig)==source){"连接已变化，未提交报告恢复。"}
                        workshopRpc(config,JSONObject().put("action","workflow-office-recover").put("id",id))
                        refresh()
                    }catch(e:CancellationException){throw e}catch(e:Exception){notice="恢复结果未确认：请刷新原报告状态，不要重做流程。"}finally{loading=false}
                }}){Text("仅恢复报告 · 不重做步骤")}

            }
            if(files.isEmpty()&&value.optString("state")!="running")Text("原流程暂无可用文件，可展开步骤核对。")
            else if(files.isEmpty())Text("文件生成后会自动出现在这里。")
            else Text("共${files.size}份文件，包含中间产物；点击预览或保存到手机。",style=MaterialTheme.typography.titleMedium)
            files.forEach{item->key(item.step,item.jobId,item.file.getInt("idx"),item.file.getString("sha256")){
                val file=item.file
                Card(Modifier.fillMaxWidth().padding(vertical=5.dp)){Column(Modifier.padding(12.dp)){
                    Text(workflowFileOrigin(item.step)+" · "+file.getString("name"),style=MaterialTheme.typography.titleMedium)
                    Text("${file.getInt("size")}字节 · 已生成，保存需选择手机位置",style=MaterialTheme.typography.bodySmall)
                    if(file.optString("mime") in setOf("image/png","image/jpeg"))WorkshopArtifactPreview(config,item.jobId,file)
                    if(workshopReadableFile(file.getString("name")))WorkshopTextPreview(config,item.jobId,file)
                    Button(enabled=!saving&&pending==null&&!loading,onClick={saving=true;scope.launch{try{
                        require(companionSourceKey(vm.cloudConfig)==source){"连接已变化，请回原服务器保存。"}
                        val data=workshopRpc(config,JSONObject().put("action","artifact").put("id",item.jobId).put("idx",file.getInt("idx")))
                        workshopVerifiedBytes(data,file.getString("name"),file.getString("sha256"))
                        pending=data to item;export.launch(file.getString("name"))
                    }catch(e:Exception){notice=e.message ?: "文件读取失败"}finally{saving=false}}}){Text("保存此文件到手机")}
                }}
            }}
        }
    }
}
