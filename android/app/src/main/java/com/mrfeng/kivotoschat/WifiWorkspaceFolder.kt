package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

@Composable
internal fun WifiWorkspaceFolder(vm:ChatViewModel,room:String,close:()->Unit){
    var path by remember(room){mutableStateOf("")}
    var location by remember(room){mutableStateOf(JSONObject())}
    var file by remember(room){mutableStateOf("")}
    var find by remember(file){mutableStateOf("")};var replacement by remember(file){mutableStateOf("")};var notice by remember(file){mutableStateOf("")}
    var target by remember(room){mutableStateOf("")}
    var offset by remember(room){mutableIntStateOf(0)}
    var revision by remember{mutableIntStateOf(0)}
    var result by remember{mutableStateOf(JSONObject())}
    var issue by remember{mutableStateOf("")}
    var library by remember(room){mutableStateOf(false)}
    var keyword by rememberSaveable(room){mutableStateOf("")}
    var web by rememberSaveable(room){mutableStateOf("")}
    var title by rememberSaveable(room){mutableStateOf("")}
    var body by rememberSaveable(room){mutableStateOf("")}
    var matches by remember(room){mutableStateOf<JSONObject?>(null)}
    var batchOpen by remember{mutableStateOf(false)};var batch by remember{mutableStateOf("")}
    var requestedOffset by remember(room,path,file){mutableIntStateOf(0)}
    var history by remember{mutableStateOf(false)};var versions by remember{mutableStateOf(JSONObject())};var historyOffset by remember{mutableIntStateOf(0)}
    var confirmUndo by remember{mutableStateOf(false)}
    var loading by remember{mutableStateOf(false)}
    var analysis by remember(room){mutableStateOf(false)}
    var paths by rememberSaveable(room){mutableStateOf("")}
    var question by rememberSaveable(room){mutableStateOf("整理重点，标出来源。")}
    var audioModel by rememberSaveable(room){mutableStateOf("whisper-1")}
    val prefs=androidx.compose.ui.platform.LocalContext.current.getSharedPreferences("wifi-folder-jobs",0)
    val pairKey=java.util.Objects.hash(vm.deviceSyncSettings.code, room).toString()
    var jobId by remember(pairKey){mutableStateOf(prefs.getString(pairKey,"").orEmpty())}
    var jobStatus by remember(pairKey){mutableStateOf("")}
    var jobRevision by remember{mutableIntStateOf(0)}
    LaunchedEffect(pairKey,jobId,jobRevision){
        if(jobId.isBlank())return@LaunchedEffect
        while(true){
            try{
                val v=vm.askWifiAssistant(JSONObject().put("action","folder-progress").put("room",room).put("job",jobId))
                jobStatus=when(v.optString("state")){
                    "done"->"已保存 "+v.optString("name")
                    "failed"->v.optString("detail")
                    else->"正在处理 · "+v.optInt("done")+" / "+v.optString("total","…")
                }
                if(v.optString("state")!="running"){prefs.edit().remove(pairKey).apply();jobId="";revision++;break}
            }catch(e:CancellationException){throw e}catch(e:Exception){jobStatus=e.message?.takeIf{it.isNotBlank()}?:"工作区操作失败，请重试";break}
            delay(2200)
        }
    }
    val scope=rememberCoroutineScope()
    LaunchedEffect(room,revision){
        try{location=vm.askWifiAssistant(JSONObject().put("room",room).put("action","folder-location"))}
        catch(e:CancellationException){throw e}catch(e:Exception){issue=e.message?.takeIf{it.isNotBlank()}?:"工作区操作失败，请重试"}
    }
    LaunchedEffect(room,path,file,requestedOffset,revision){
        loading=true;issue="";if(requestedOffset==0)result=JSONObject()
        try{result=vm.askWifiAssistant(JSONObject().put("room",room).put("action",if(file.isBlank())"folder-list" else "folder-read").put("path",file.ifBlank{path}).put("offset",requestedOffset));offset=requestedOffset}
        catch(e:CancellationException){throw e}catch(e:Exception){issue=e.message?.takeIf{it.isNotBlank()}?:"工作区操作失败，请重试"}finally{loading=false}
    }
    fun act(action:String,version:JSONObject?=null,page:Int=historyOffset){if(loading)return;loading=true;scope.launch{
        try{
            val args=JSONObject().put("action",if(action=="batch")"folder-move" else action).put("room",room).put("path",file).put("to",target).put("find",find).put("replace",replacement)
            if(action=="folder-edit"&&file.substringAfterLast('.').lowercase() in setOf("docx","xlsx","pptx"))
                args.put("action","folder-office").put("edit",JSONObject().put("op","replace").put("find",find).put("value",replacement))
            if(action=="analysis"||action=="transcribe"){
                val list=if(action=="transcribe")listOf(file) else paths.lines().map{it.trim()}.filter{it.isNotEmpty()}.ifEmpty{listOf(file)}
                args.put("action","folder-process").put("type",action).put("paths",org.json.JSONArray(list)).put("question",question).put("model",audioModel)
                val id=vm.askWifiAssistant(args).getString("job")
                prefs.edit().putString(pairKey,id).apply();jobId=id;jobRevision++;return@launch
            }
            if(action=="folder-web-read"||action=="folder-web-search"){
                val result=vm.askWifiAssistant(args.put("keyword",web.trim()));file=result.getString("path");path="";target=file;offset=0;library=false;revision++;return@launch
            }
            if(action=="folder-open-desktop"||action=="folder-open-status"){notice=vm.askWifiAssistant(args).optString("state");return@launch}
            if(action=="folder-search"){matches=vm.askWifiAssistant(args.put("path",path).put("keyword",keyword));return@launch}
            if(action=="folder-note"){val n=vm.askWifiAssistant(args.put("title",title).put("text",body));notice="笔记已保存 · "+n.getString("path");body="";revision++;return@launch}
            if(action=="batch"){
                args.put("moves",org.json.JSONArray(batch.lines().filter{it.isNotBlank()}.map{
                    val parts=it.split("=>").map{p->p.trim()};require(parts.size==2&&parts.none(String::isBlank)){"每行填写 原路径 => 新路径"}
                    JSONObject().put("from",parts[0]).put("to",parts[1])
                }))
            }
            if(action=="folder-versions")args.put("offset",page)
            if(version!=null)args.put("original",version.getString("path")).put("digest",version.getString("digest"))
            val reply=vm.askWifiAssistant(args)
            when(action){
                "folder-restore-legacy"->{notice="已取回 "+reply.getInt("count")+" 个文件 · "+reply.getString("path");path=""}
                "folder-versions"->{historyOffset=page;versions=reply;history=true;return@launch}
                "folder-snapshot"->{notice="已保存当前快照。";return@launch}
                "folder-restore"->{notice="已另存恢复副本「"+reply.getString("name")+"」。";revision++;return@launch}
                "batch"->{batch="";batchOpen=false;notice="已移动 "+reply.getInt("count")+" 个文件。"}
            }
            if(action=="folder-edit"){notice="已替换 "+reply.getInt("count")+" 处，另存为「"+reply.getString("name")+"」。";revision++;return@launch}
            file="";offset=0;confirmUndo=false;revision++}
        catch(e:CancellationException){throw e}catch(e:Exception){issue=e.message?.takeIf{it.isNotBlank()}?:"工作区操作失败，请重试"}finally{loading=false}
    }}
    TaskPage("共享工作文件夹",close,footer={OutlinedButton(onClick={revision++},enabled=!loading){Text("刷新")}}){
        ToolSection("文件与操作"){
            if(location.has("directory")){
                Text(if(location.optBoolean("custom"))"本会话指定的电脑文件夹" else "手机和电脑共用的文件夹")
                Text(location.getString("directory"),style=MaterialTheme.typography.bodySmall)
            }
            if(location.optBoolean("legacy"))TextButton(enabled=!loading,onClick={act("folder-restore-legacy")}){Text("取回旧版会话文件")}
            Text(file.ifBlank{path}.ifBlank{"工作区根目录"})
            if(loading)LinearProgressIndicator(Modifier.fillMaxWidth())
            if(issue.isNotBlank())Text(issue,color=MaterialTheme.colorScheme.error)
            if(file.isNotBlank()||path.isNotBlank())TextButton(enabled=!loading,onClick={
                if(file.isNotEmpty())file="" else path=path.substringBeforeLast('/',"");offset=0
            }){Text("返回上层")}
            if(notice.isNotBlank())Text(notice)
            TextButton(onClick={library=!library}){Text(if(library)"收起资料检索" else "检索资料与保存笔记")}
            if(library){
                OutlinedTextField(keyword,{keyword=it.take(120)},modifier=Modifier.fillMaxWidth(),label={Text("搜索文件名、文本与代码正文")})
                TextButton(enabled=!loading&&keyword.isNotBlank(),onClick={act("folder-search")}){Text("搜索当前目录和子目录")}
                matches?.let { m->
                    val hits=m.getJSONArray("hits")
                    Text(hits.length().toString()+" 个匹配文件"+(if(m.optBoolean("more"))" · 搜索已达单次上限" else "")+(if(m.optInt("skipped")>0)" · "+m.optInt("skipped")+" 项未检索正文" else ""))
                    for(i in 0 until hits.length()){val h=hits.getJSONObject(i);val where=h.getString("path")
                        TextButton(enabled=!loading,onClick={path=where.substringBeforeLast('/',"");file=where;target=where;offset=0;library=false}){Text(where+if(h.optInt("line")>0)" · 第 "+h.getInt("line")+" 行 · "+h.optString("text") else "")}
                    }
                }
                OutlinedTextField(web,{web=it.take(2048)},modifier=Modifier.fillMaxWidth(),label={Text("公开网页地址或检索词")})
                TextButton(enabled=!loading&&web.isNotBlank(),onClick={act("folder-web-read")}){Text("阅读网页并保存来源")}
                TextButton(enabled=!loading&&web.isNotBlank(),onClick={act("folder-web-search")}){Text("用 DeepSeek 检索来源")}
                OutlinedTextField(title,{title=it.take(80)},modifier=Modifier.fillMaxWidth(),label={Text("笔记标题")})
                OutlinedTextField(body,{body=it.take(12000)},modifier=Modifier.fillMaxWidth(),label={Text("正文")})
                TextButton(enabled=!loading&&title.isNotBlank()&&body.isNotBlank(),onClick={act("folder-note")}){Text("保存到工作文件夹")}
            }
            if(file.substringAfterLast('.', "").lowercase() in setOf("docx","pptx","xlsx","pdf","png","jpg","jpeg","txt","md","csv","tsv","log","json")){
                TextButton(enabled=!loading,onClick={act("folder-open-desktop")}){Text("在电脑上打开文件")}
                if(notice.contains("电脑确认"))TextButton(enabled=!loading,onClick={act("folder-open-status")}){Text("查看打开结果")}
            }
            WifiFileWorkflow(vm,room,file)
            if(jobStatus.isNotBlank()){Text(jobStatus);TextButton(onClick={jobRevision++}){Text("查看任务进度")}}
            if(!result.optBoolean("media"))TextButton(onClick={analysis=!analysis}){Text(if(analysis)"收起资料整理" else "整理一份或多份资料")}
            if(analysis){
                OutlinedTextField(paths,{paths=it.take(12000)},modifier=Modifier.fillMaxWidth(),label={Text("工作区文件，每行一个相对路径")},placeholder={Text(file.ifBlank{"资料/名单.docx"})})
                OutlinedTextField(question,{question=it.take(1000)},modifier=Modifier.fillMaxWidth(),label={Text("整理要求")})
                OutlinedButton(enabled=!loading&&(file.isNotBlank()||paths.isNotBlank()),onClick={act("analysis")}){Text("开始整理（最多 12 份）")}
            }
            if(file.isNotBlank()&&result.optBoolean("media")){
                OutlinedTextField(audioModel,{audioModel=it.take(120)},modifier=Modifier.fillMaxWidth(),label={Text("转写模型")})
                OutlinedButton(enabled=!loading&&audioModel.isNotBlank(),onClick={act("transcribe")}){Text("发送此媒体给模型并转写")}
            }
            TextButton(enabled=!loading,onClick={if(history)history=false else{act("folder-versions",page=0)}}){Text(if(history)"收起快照" else "历史快照")}
            if(history){
                val list=versions.optJSONArray("versions")
                if(list?.length()==0)Text("还没有快照")
                for(i in 0 until (list?.length()?:0)){val v=list!!.getJSONObject(i)
                    Text(v.getString("path")+" · "+java.text.DateFormat.getDateTimeInstance().format(java.util.Date(v.getLong("at")*1000)))
                    TextButton(enabled=!loading,onClick={act("folder-restore",v)}){Text("恢复为副本")}
                }
                if(historyOffset>0)TextButton(enabled=!loading,onClick={act("folder-versions",page=historyOffset-40)}){Text("上一页快照")}
                if(historyOffset+40<versions.optInt("total"))TextButton(enabled=!loading,onClick={act("folder-versions",page=historyOffset+40)}){Text("下一页快照")}
            }
            if(file.isBlank()){
                TextButton(enabled=!loading,onClick={batchOpen=!batchOpen}){Text("批量移动或重命名")}
                if(batchOpen){OutlinedTextField(batch,{batch=it.take(24000)},modifier=Modifier.fillMaxWidth(),label={Text("每行填写 原路径 => 新路径")})
                    OutlinedButton(enabled=!loading&&batch.isNotBlank(),onClick={act("batch")}){Text("确认批量移动")}}
                val entries=result.optJSONArray("items")
                if(entries!=null && entries.length()==0)Text("文件夹为空")
                for(i in 0 until (entries?.length()?:0)){
                    val item=entries!!.getJSONObject(i);val name=item.getString("name");val dir=item.getBoolean("dir")
                    TextButton(enabled=!loading,onClick={
                        val next=if(path.isEmpty())name else "$path/$name";offset=0
                        if(dir)path=next else{file=next;target=next}
                    }){Text(if(dir)"▸  $name" else name)}
                }
                if(result.optBoolean("undo"))TextButton(enabled=!loading,onClick={confirmUndo=!confirmUndo}){Text("撤回最近一次移动")}
                if(confirmUndo)OutlinedButton(enabled=!loading,onClick={act("folder-undo")}){Text("确认恢复原路径")}
            }else{
                Text(result.optString("text"))
                TextButton(enabled=!loading,onClick={act("folder-snapshot")}){Text("保存当前快照")}
                if(file.substringAfterLast('.').lowercase() in setOf("docx","xlsx","pptx","txt","md","csv")){
                    OutlinedTextField(find,{find=it.take(120)},modifier=Modifier.fillMaxWidth(),label={Text("查找正文")})
                    OutlinedTextField(replacement,{replacement=it.take(240)},modifier=Modifier.fillMaxWidth(),label={Text("替换为")})
                    OutlinedButton(enabled=!loading&&find.isNotEmpty()&&find!=replacement,onClick={act("folder-edit")}){Text("生成修订副本")}

                }
                OutlinedTextField(target,{target=it},modifier=Modifier.fillMaxWidth(),label={Text("新文件名或工作区相对路径")},singleLine=true)
                OutlinedButton(enabled=!loading && target.isNotBlank() && target!=file,onClick={act("folder-move")}){Text("确认移动或重命名")}
            }
            val step=if(file.isBlank())50 else 6000
            Row{
                if(offset>0)TextButton(enabled=!loading,onClick={val prev=(offset-step).coerceAtLeast(0);if(requestedOffset==prev)revision++ else requestedOffset=prev}){Text("上一页")}
                if(result.optBoolean("more")||offset+step<result.optInt("total"))TextButton(enabled=!loading,onClick={if(requestedOffset==offset+step)revision++ else requestedOffset=offset+step}){Text("下一页")}
            }
        }
    }
}
