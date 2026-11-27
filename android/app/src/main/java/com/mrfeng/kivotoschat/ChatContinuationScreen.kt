package com.mrfeng.kivotoschat

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONObject
import java.util.UUID

@Composable internal fun ChatContinuationDialog(vm:ChatViewModel,request:ChatContinuationRequest,accepted:()->Unit,close:()->Unit){
    val source=vm.researchChatScope();val allRefs=vm.continuationSources(request.owner)
    val refs=if(request.pinned.isNotBlank())allRefs.filter{it.key==request.pinned}else allRefs.take(16)
    var action by remember(request){mutableStateOf(request.action)}
    var selected by remember(request,source){mutableStateOf(request.pinned.ifBlank{refs.singleOrNull()?.key.orEmpty()})}
    var goal by remember(request){mutableStateOf(request.text)}
    var data by remember{mutableStateOf<JSONObject?>(null)};var loading by remember{mutableStateOf(false)};var busy by remember{mutableStateOf(false)}
    var notice by remember{mutableStateOf("")};var original by remember{mutableStateOf(true)};var chosen by remember{mutableStateOf(emptySet<Int>())}
    val id=remember(request){UUID.randomUUID().toString()};var attempted by remember{mutableStateOf(false)}
    val backend=remember(request){if(vm.usesHermes(request.owner))"hermes"else"cloud"};val target=remember(request){vm.mobileExecutionTarget(request.owner)}
    val scope=rememberCoroutineScope();val context=LocalContext.current
    var bytes by remember{mutableStateOf<ByteArray?>(null)};var saveRef by remember{mutableStateOf<ChatSourceRef?>(null)}
    var showJob by remember{mutableStateOf(false)}
    val saveName="续办汇总-${id.take(8)}.docx"
    val save=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.wordprocessingml.document")){uri->
        if(uri==null){bytes=null;saveRef=null;notice="已取消保存，原任务和文件保留。"}else scope.launch{
            busy=true;var written=false
            try{val content=bytes ?: error("待保存内容已失效，请重新准备报告");val ref=saveRef ?: error("来源记录已失效")
                withContext(Dispatchers.IO){context.contentResolver.openOutputStream(uri,"wt")?.use{it.write(content)} ?: error("无法保存文件")};written=true
                vm.recordChatContinuationReport(request,ref,saveName);vm.error="图文Word已保存，原任务未重做。";accepted()
            }catch(e:CancellationException){throw e}catch(e:Exception){notice=(if(written)"文件已保存，但原会话回执未写入；请先检查保存位置，避免重复保存。\n"else"")+friendlyApiError(e)}finally{bytes=null;saveRef=null;busy=false}
        }
    }
    val ref=refs.firstOrNull{it.key==selected}
    LaunchedEffect(selected,action,source){
        data=null;chosen=emptySet();original=true;notice=""
        if(ref!=null){loading=true;try{data=vm.prepareChatContinuation(ref,action=="create");val a=data!!.getJSONArray("artifacts");original=a.length()==0;if(a.length()==1)chosen=setOf(0)}catch(e:CancellationException){throw e}catch(e:Exception){notice=friendlyApiError(e)}finally{loading=false}}
    }
    if(showJob){PythonWorkshopDialog(vm,request.owner,id){showJob=false};return}
    AlertDialog(onDismissRequest={if(!busy)close()},title={Text("接着处理已有资料与产物")},text={Column(Modifier.fillMaxWidth().heightIn(max=540.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
        Text("只从当前会话选来源。新制作另建编号，原读取、分析和程序不会重做；Word仅汇总已有内容，不调用模型。")
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
            FilterChip(action=="create",{if(!busy&&!attempted)action="create"},label={Text("继续制作")})
            FilterChip(action=="report",{if(!busy&&!attempted)action="report"},label={Text("汇总Word")})
        }
        if(refs.isEmpty())Text("本会话还没有可关联的研读或制作任务。先发送资料进行研读，或制作一项带CSV的图表。")
        else Text(if(refs.size==1)"请核对来源"else"有多份来源，请选一份，不按时间猜测")
        if(request.pinned.isBlank()&&allRefs.size>16)Text("这里显示最近16份来源；较早来源可从原聊天回执的续办按钮进入。",style=MaterialTheme.typography.bodySmall)
        refs.forEach{r->OutlinedCard(Modifier.fillMaxWidth()){
            Row{RadioButton(r.key==selected,onClick={if(!busy&&!attempted)selected=r.key},enabled=!busy&&!attempted)
                Column(Modifier.weight(1f).padding(vertical=8.dp,horizontal=4.dp)){Text((if(r.kind=="research")"研读 · "else"制作 · ")+r.title,maxLines=2,overflow=TextOverflow.Ellipsis);Text(r.id.take(8)+" · "+java.text.SimpleDateFormat("MM-dd HH:mm",java.util.Locale.getDefault()).format(java.util.Date(r.time)),style=MaterialTheme.typography.bodySmall)}
            }
        }}
        data?.let{d->
            if(action=="create"){
                OutlinedTextField(goal,{goal=it.take(1000)},Modifier.fillMaxWidth(),label={Text("本次完整要求")},minLines=2,enabled=!busy&&!attempted)
                Row{Checkbox(original,{if(!attempted)original=it},enabled=!busy&&!attempted);Text("带入原资料与已有分析参考（${d.getJSONArray("inputs").length()}份）")}
                d.getJSONArray("inputs").let{a->for(i in 0 until a.length())Text(a.getJSONObject(i).getString("name"),style=MaterialTheme.typography.bodySmall)}
                val files=d.getJSONArray("artifacts")
                if(files.length()>0)Text("已按实际文件SHA256核验的文本产物")
                for(i in 0 until files.length())files.getJSONObject(i).let{f->
                    Row{Checkbox(i in chosen,{on->if(!attempted)chosen=if(on)chosen+i else chosen-i},enabled=!busy&&!attempted);Text(f.getString("name"))}
                    Text(f.getString("text").take(200),style=MaterialTheme.typography.bodySmall)
                }
                val skipped=d.getJSONArray("skipped");if(skipped.length()>0)Text((0 until skipped.length()).joinToString("\n"){skipped.getString(it)},style=MaterialTheme.typography.bodySmall)
                Text("最多5份、合计6000字；不截断选定数据。编写：${if(backend=="hermes")"主电脑Hermes"else"原云端模型"}；执行：${if(target=="android")"手机"else"主电脑优先／手机后备"}。确认会计入已有程序生成额度。",style=MaterialTheme.typography.bodySmall)
                if(!vm.mobileToolEnabled(request.owner,"python"))Text("本会话临时Python尚未允许，请先开启，或只汇总现有Word。",color=MaterialTheme.colorScheme.error)
            }else Text("保存已有分析或PNG/JPEG、CSV、TXT、JSON的图文汇总。文字/表格按汇总组件预览上限展示，完整数据请另存原文件；不修改原文档，不重新分析。",style=MaterialTheme.typography.bodySmall)
        }
        if(loading||busy)TaskActivityBar(if(loading)"正在只读核验来源…"else"正在处理确认的步骤…")
        if(notice.isNotBlank())Text(notice,color=MaterialTheme.colorScheme.error)
        if(attempted)TextButton(onClick={showJob=true}){Text("查看新制作原编号与产物（不重做）")}
        TextButton(enabled=!busy,onClick={notice=vm.cleanEndedContinuations()}){Text("清理已结束续办缓存（保留任务与文件）")}
    }},confirmButton={TextButton(enabled=ref!=null&&data?.let{continuationDataMatches(it,ref)}==true&&!loading&&!busy&&!attempted&&!vm.busy,onClick={
        val snapshot=data ?: return@TextButton;val origin=ref ?: return@TextButton
        busy=true;scope.launch{try{
            if(action=="create"){
                vm.submitChatContinuation(request,origin,goal,continuationChoices(snapshot,original,chosen),id,backend,target,snapshot);attempted=true;accepted()
            }else{bytes=vm.saveChatContinuationReport(origin,snapshot);saveRef=origin;save.launch(saveName)}
        }catch(e:CancellationException){throw e}catch(e:Exception){attempted=vm.continuationSubmitted(id);notice=friendlyApiError(e)}finally{busy=false}}
    }){Text(if(action=="create")"确认来源并继续制作"else"核验并保存 Word")}},dismissButton={TextButton(enabled=!busy,onClick=close){Text("返回，保留原任务")}})
}
