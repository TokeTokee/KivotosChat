package com.mrfeng.kivotoschat

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import java.io.File
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

private data class FileClip(val id: String, val name: String, val text: String) {
    fun source() = "【$name】\n$text"
}
private data class FileQuestion(val prompt: String, val sources: String)
private data class FileAnswer(val question: FileQuestion, val text: String)

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun WifiAssistantDialog(vm: ChatViewModel, onGuide: ((String) -> Unit)? = null, room:String="", close: () -> Unit) {
    val eligible=vm.rolesInWorldline().filter{it.fileAssistantEnabled&&!it.temporary}
    var chosen by remember(room){mutableStateOf(room)}
    val owner=if(room.isNotBlank())room else chosen
    var folder by remember(owner){mutableStateOf(false)}
    if(folder && owner.isNotBlank()){WifiWorkspaceFolder(vm,owner){folder=false};return}
    var choose by remember{mutableStateOf(false)}
    if(choose)AlertDialog(onDismissRequest={choose=false},title={Text("选择已开启文件助手的会话")},text={Column(Modifier.verticalScroll(rememberScrollState())){
        eligible.forEach{r->TextButton(onClick={chosen=r.id;choose=false}){Text(r.name)}}
        if(eligible.isEmpty())Text("可在综合设置的「文件助手」中开启会话。")
    }},confirmButton={TextButton(onClick={choose=false}){Text("关闭")}})
    fun directory() = JSONObject().put("action", "list")
    var catalog by remember { mutableStateOf(emptyList<Pair<String,String>>()) }
    var compareOpen by remember { mutableStateOf(false) }
    var request by remember { mutableStateOf(directory()) }
    var response by remember { mutableStateOf<Pair<JSONObject, JSONObject>?>(null) }
    var name by remember { mutableStateOf("") }
    var search by remember { mutableStateOf("") }
    var fileFilter by remember { mutableStateOf("") }
    var question by remember { mutableStateOf("") }
    var asking by remember { mutableStateOf<FileQuestion?>(null) }
    var answer by remember { mutableStateOf<FileAnswer?>(null) }
    var problem by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    val pages = remember { mutableStateListOf<Int>() }
    val clips = remember { mutableStateListOf<FileClip>() }
    val action = request.getString("action")
    val result = response?.takeIf { it.first === request }?.second
    val lines = result?.optJSONArray("lines")
    val excerpt = remember(lines) {
        if (lines == null) "" else (0 until lines.length()).joinToString("\n") {
            val line = lines.getJSONObject(it)
            "${line.getInt("line")}  ${line.getString("text")}"
        }
    }
    val clip = FileClip(request.optString("id"), name, excerpt.take(4000))
    val sources = clips.joinToString("\n\n") { it.source() }.ifEmpty {
        if (excerpt.isBlank()) "" else FileClip(clip.id, name, excerpt).source().take(16000)
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var exportText by remember { mutableStateOf("") }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { uri ->
        val content = exportText
        if (uri != null && content.isNotEmpty()) scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val output = context.contentResolver.openOutputStream(uri, "wt") ?: error("无法创建文件")
                    output.bufferedWriter(Charsets.UTF_8).use { it.write(content) }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { problem = e.message ?: "导出失败" }
        }
    }
    var copyForm by remember { mutableStateOf(false) }
    var firstLine by remember { mutableStateOf("1") }
    var lastLine by remember { mutableStateOf("40") }
    var find by remember { mutableStateOf("") }
    var replacement by remember { mutableStateOf("") }
    var contains by remember { mutableStateOf("") }
    var skipBlank by remember { mutableStateOf(false) }
    var unique by remember { mutableStateOf(false) }
    var preview by remember(request,firstLine,lastLine,contains,skipBlank,unique,find,replacement) { mutableStateOf("") }
    var copyStatus by remember { mutableStateOf("") }
    var pendingCopy by rememberSaveable { mutableStateOf<String?>(null) }
    var preparing by remember { mutableStateOf(false) }
    val writing=preparing || pendingCopy!=null
    DisposableEffect(context){onDispose{
        if((context as? android.app.Activity)?.isChangingConfigurations!=true)pendingCopy?.takeIf{it.startsWith("wifi-copy-")&&File(it).name==it}?.let{File(context.cacheDir,it).delete()}
    }}
    val copyPicker=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()){ activity ->
        val file=pendingCopy?.takeIf{it.startsWith("wifi-copy-") && File(it).name==it}?.let{File(context.cacheDir,it)}
        val dest=activity.data?.data
        if(activity.resultCode==android.app.Activity.RESULT_OK && dest!=null && file!=null)scope.launch{
            try{
                withContext(Dispatchers.IO){
                    file.inputStream().use{input->context.contentResolver.openOutputStream(dest,"wt")?.use{input.copyTo(it)}?:error("无法保存副本")}
                }
                copyStatus="副本已保存"
            }catch(e:CancellationException){throw e}
            catch(e:Exception){problem=e.message?:"保存失败"}
            finally{file.delete();pendingCopy=null;preparing=false}
        }else{file?.delete();pendingCopy=null;preparing=false}
    }
    fun exportCopy(format:String){
        if(writing)return
        val source=request.optString("id")
        val title=name.substringBeforeLast('.',name)+"-副本."+format
        val args=JSONObject().put("action","export").put("id",source).put("first",firstLine.toLongOrNull())
            .put("last",lastLine.toLongOrNull()).put("contains",contains.trim()).put("skipBlank",skipBlank).put("unique",unique).put("format",format).put("find",find).put("replace",replacement)
        val isPreview=format=="preview"
        if(isPreview)args.put("action","preview")
        preparing=true;copyStatus=if(isPreview)"正在预览…" else "正在制作副本…";problem=""
        scope.launch{
            try{
                val result=vm.askWifiAssistant(args)
                if(isPreview){
                    val sample=result.getJSONArray("sample")
                    preview=(0 until sample.length()).joinToString("\n"){i->val row=sample.getJSONObject(i);row.getInt("line").toString()+"  "+row.getString("text")}
                    copyStatus="共 "+result.getInt("lines")+" 行，替换 "+result.getInt("changed")+" 处（预览前 8 行）"
                    preparing=false
                    return@launch
                }
                val file=withContext(Dispatchers.IO){
                    val bytes=android.util.Base64.decode(result.getString("encoded"),android.util.Base64.DEFAULT)
                    File.createTempFile("wifi-copy-",".tmp",context.cacheDir).also{
                        try{it.writeBytes(bytes)}catch(e:Exception){it.delete();throw e}
                    }
                }
                pendingCopy=file.name
                copyStatus="已生成 "+result.getInt("lines")+" 行，替换 "+result.getInt("changed")+" 处"
                copyPicker.launch(android.content.Intent(android.content.Intent.ACTION_CREATE_DOCUMENT).apply{
                    addCategory(android.content.Intent.CATEGORY_OPENABLE)
                    type=when(format){
                        "docx"->"application/vnd.openxmlformats-officedocument.wordprocessingml.document"
                        "xlsx"->"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                        "csv"->"text/csv"
                        else->"text/plain"
                    }
                    putExtra(android.content.Intent.EXTRA_TITLE,title)
                })
            }catch(e:CancellationException){pendingCopy?.let{File(context.cacheDir,it).delete()};pendingCopy=null;throw e}
            catch(e:Exception){pendingCopy?.let{File(context.cacheDir,it).delete()};pendingCopy=null;copyStatus="";problem=e.message?:"无法制作副本"}
            finally{preparing=false}
        }
    }
    LaunchedEffect(request) {
        val target = request
        loading = true
        problem = ""
        try {
            val payload=vm.askWifiAssistant(target)
            if(target===request){
                response=target to payload
                payload.optJSONArray("files")?.let { items -> catalog=(0 until items.length()).map { items.getJSONObject(it).let { row -> row.getString("id") to row.getString("name") } } }
            }
        }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { problem = e.message ?: "无法连接文件助手" }
        finally { if (target === request) loading = false }
    }
    asking?.let { task ->
        val control = remember(task) { ReplyControl() }
        DisposableEffect(control) { onDispose { control.stop() } }
        LaunchedEffect(task) {
            try { answer = FileAnswer(task, vm.analyzeWifiExcerpt(owner,task.sources, task.prompt, control)) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { problem = e.message ?: "模型请求失败" }
            finally { asking = null }
        }
    }
    fun read(id: String, title: String) {
        pages.clear();compareOpen=false
        copyForm=false;copyStatus="";find="";replacement="";contains="";skipBlank=false;unique=false;name = title
        search = ""
        request = JSONObject().put("action", "read").put("id", id)
    }
    fun ask(prompt: String) {
        if(eligible.none{it.id==owner}){if(room.isBlank())choose=true else problem="请开启本会话的文件助手";return}
        question = prompt
        asking = FileQuestion(prompt.trim(), sources)
    }
    TaskPage(if(action=="list")"Wi-Fi 文件助手" else name,close,footer={
        OutlinedButton(onClick={pages.clear();request=directory()}){Text(if(action=="list")"刷新目录" else "文件目录")}
    }){
        ToolSection(if(action=="list")"共享资料" else "文件内容"){
            if(room.isBlank())TextButton(onClick={choose=true}){Text("问答会话 · "+(eligible.firstOrNull{it.id==owner}?.name?:"选择会话"))}
            if (loading || asking != null) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            if (problem.isNotBlank()) Text(problem, color = MaterialTheme.colorScheme.error)
            if (action == "list") {
                OutlinedButton(onClick={if(owner.isBlank())choose=true else folder=true}){Text("打开共享工作文件夹")}
                val files = result?.optJSONArray("files")
                OutlinedTextField(fileFilter, { fileFilter = it }, singleLine = true, label = { Text("筛选共享文件名") },modifier=Modifier.fillMaxWidth())
                if (files != null) {
                    val visible = (0 until files.length()).map(files::getJSONObject).filter { it.getString("name").contains(fileFilter, ignoreCase = true) }
                    if (visible.isEmpty()) Text(if (files.length() == 0) "电脑还没有可读取的共享资料。" else "没有符合条件的文件。")
                    visible.forEach { f -> TextButton(onClick = { read(f.getString("id"), f.getString("name")) }) { Text(f.getString("name")) } }
                }
            } else {
                OutlinedTextField(search, { search = it.take(120) }, singleLine = true, label = { Text("查找文件中的文字") },modifier=Modifier.fillMaxWidth())
                FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                    TextButton(enabled = search.isNotBlank() && !loading, onClick = {
                        pages.clear()
                        request = JSONObject().put("action", "find").put("id", request.getString("id")).put("query", search)
                    }) { Text("查找") }
                    TextButton(enabled=!loading,onClick={
                        pages.clear()
                        request=JSONObject().put("action","stats").put("id",request.getString("id"))
                    }) { Text("统计正文与重复行") }
                    TextButton(onClick = { read(request.getString("id"), name) }) { Text("回到开头") }
                }
                if(catalog.any { it.first!=request.optString("id") }) {
                    TextButton(onClick={compareOpen=!compareOpen}){Text("按行号对比两份文件")}
                    if(compareOpen) catalog.filter { it.first!=request.optString("id") }.forEach { (id,title) ->
                        TextButton(onClick={
                            pages.clear();compareOpen=false
                            request=JSONObject().put("action","compare").put("id",request.getString("id")).put("other",id)
                        }){Text(title)}
                    }
                }
                if(action=="compare" && result!=null){
                    val otherName=catalog.find { it.first==request.optString("other") }?.second ?: "第二份文件"
                    Text("共有 "+result.optInt("count")+" 个行号的内容不同")
                    val differences=result.optJSONArray("differences")
                    if(differences!=null)for(i in 0 until differences.length()){
                        val d=differences.getJSONObject(i)
                        SelectionContainer { Text("第 "+d.optInt("line")+" 行\n"+name+"　"+(if(d.isNull("left"))"（无此行）" else d.optString("left"))+"\n"+otherName+"　"+(if(d.isNull("right"))"（无此行）" else d.optString("right"))) }
                    }
                }
                if(action=="stats" && result!=null) {
                    Text("正文共 "+result.optInt("lines")+" 行，"+result.optInt("nonblank")+" 行非空，"+result.optInt("characters")+" 个非空白字符。")
                    Text("相同内容共有 "+result.optInt("duplicateGroups")+" 组")
                    val examples=result.optJSONArray("examples")
                    if(examples!=null) for(i in 0 until examples.length()) {
                        val item=examples.getJSONObject(i)
                        Text("第 "+item.optInt("line")+" 行起 · "+item.optInt("count")+" 次 · "+item.optString("text"))
                    }
                }
                TextButton(enabled=!writing,onClick={
                    copyForm=!copyForm
                    if(copyForm){contains=if(action=="find")request.optString("query") else "";firstLine=(lines?.optJSONObject(0)?.optInt("line")?:1).toString();lastLine=(lines?.optJSONObject((lines.length()-1).coerceAtLeast(0))?.optInt("line")?:40).toString()}
                }){Text("导出或替换文件副本")}
                if(copyForm){
                    Column(verticalArrangement=Arrangement.spacedBy(6.dp)){
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                            OutlinedTextField(firstLine,{firstLine=it.filter(Char::isDigit).take(7)},singleLine=true,label={Text("起始行")},modifier=Modifier.weight(1f))
                            OutlinedTextField(lastLine,{lastLine=it.filter(Char::isDigit).take(7)},singleLine=true,label={Text("结束行")},modifier=Modifier.weight(1f))
                        }
                        OutlinedTextField(contains,{contains=it.take(120)},modifier=Modifier.fillMaxWidth(),label={Text("仅保留包含以下文字的行（可选）")})
                        FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){FilterChip(selected=skipBlank,onClick={skipBlank=!skipBlank},label={Text("忽略空行")});FilterChip(selected=unique,onClick={unique=!unique},label={Text("合并相同的行")})}
                        OutlinedTextField(find,{find=it.take(120)},modifier=Modifier.fillMaxWidth(),label={Text("要替换的文字（可选）")})
                        if(find.isNotEmpty())OutlinedTextField(replacement,{replacement=it.take(240)},modifier=Modifier.fillMaxWidth(),label={Text("替换为")})
                        TextButton(enabled=!writing,onClick={exportCopy("preview")}){Text("预览副本")}
                        if(preview.isNotBlank())SelectionContainer{Text(preview)}
                        FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){listOf("txt","docx","xlsx","csv").forEach{format->TextButton(enabled=!writing,onClick={if(find.isEmpty())replacement="";exportCopy(format)}){Text("另存 "+format.uppercase())}}}
                        if(copyStatus.isNotBlank())Text(copyStatus)
                    }
                }
                if (lines != null && lines.length() == 0) Text(if (action == "find") "没有匹配行。" else "本页没有文字。")
                if (excerpt.isNotEmpty()) SelectionContainer { Text(excerpt) }
                FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                    TextButton(enabled = !loading && pages.isNotEmpty(), onClick = {
                        request = JSONObject(request.toString()).put("start", pages.removeAt(pages.lastIndex))
                    }) { Text("上一页") }
                    TextButton(enabled = result?.opt("next") is Number, onClick = {
                        pages.add(request.optInt("start")); request = JSONObject(request.toString()).put("start", result!!.getInt("next"))
                    }) { Text("下一页") }
                    TextButton(enabled = excerpt.isNotBlank() && clip !in clips, onClick = {
                        if ((clips + clip).joinToString("\n\n") { it.source() }.length <= 16000) clips.add(clip)
                        else problem = "摘录夹已满，请移除一段再添加。"
                    }) { Text(if (clip in clips) "本段已加入" else if (excerpt.length > 4000) "加入前 4000 字符" else "加入摘录夹") }
                }
            }
            if (clips.isNotEmpty()) {
                Text("摘录夹 · ${clips.size} 段", style = MaterialTheme.typography.titleSmall)
                clips.forEach { item -> Row {
                    Text("${item.name} · 第 ${item.text.substringBefore("  ")} 行起", Modifier.weight(1f))
                    TextButton(onClick = { clips.remove(item) }) { Text("移除") }
                } }
            }
            if (sources.isNotEmpty()) {
                Text("${if (clips.isEmpty()) "本页摘录" else "摘录夹"} · ${sources.length} / 16000 字符", style = MaterialTheme.typography.labelSmall)
                OutlinedTextField(question, { question = it.take(500) }, label = { Text("向模型提问") }, modifier = Modifier.fillMaxWidth())
                FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                    TextButton(enabled = question.isNotBlank() && asking == null, onClick = { ask(question) }) { Text("提问") }
                    if (clips.size > 1) TextButton(enabled = asking == null, onClick = { ask("对照各段资料，列出一致点、差异和对应引文。") }) { Text("对照摘录") }
                    TextButton(enabled = asking == null, onClick = { ask("根据摘录拟一条 100～250 字的下一幕剧情建议，保留人物、地点和未解决的线索。") }) { Text("拟一条剧情建议") }
                    TextButton(onClick = { exportText = "# 文件摘录\n\n$sources"; export.launch("文件摘录.md") }) { Text("导出摘录") }
                }
            }
            answer?.let { reply ->
                Text(reply.question.prompt, style = MaterialTheme.typography.titleSmall)
                if (onGuide == null) SelectionContainer { Text(reply.text) } else {
                    OutlinedTextField(reply.text, { answer = reply.copy(text = it) }, label = { Text("可编辑的剧情建议") }, modifier = Modifier.fillMaxWidth())
                    TextButton(enabled = reply.text.trim().length in 1..1000, onClick = { onGuide(reply.text.trim()) }) { Text("带入剧情建议") }
                }
                TextButton(onClick = {
                    exportText = "# ${reply.question.prompt}\n\n${reply.text}\n\n## 原文摘录\n\n${reply.question.sources}"
                    export.launch("文件研读.md")
                }) { Text("导出回答及引文") }
            }
        }
    }
}
