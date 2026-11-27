package com.mrfeng.kivotoschat

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll

private data class ArchiveSelection(val root: LocalResourceFile, val paths: List<String>)
private data class ArchiveBrowse(val index: Int, val levels: List<LocalResourceFile>, val paths: List<String>)
private data class PendingChatImport(val owner:String,val mode:String,val files:List<ChatAttachment>,val originals:List<LocalResourceFile>,val offsets:List<Long>,val next:List<Long?>,val budget:Int,val archiveSelections:Map<Int,ArchiveSelection> = emptyMap()) {
    fun withWindow(index: Int, source: LocalResourceFile, window: ResourceTextWindow) = copy(
        originals = originals.mapIndexed { i, value -> if (i == index) source else value },
        files = files.mapIndexed { i, value -> if (i == index) window.attachment else value },
        offsets = offsets.mapIndexed { i, value -> if (i == index) window.offset else value },
        next = next.mapIndexed { i, value -> if (i == index) window.next else value }
    )
}

@Composable private fun ChatAttachmentPreview(files:List<ChatAttachment>,close:()->Unit,confirm:(()->Unit)?=null,destination:String="",next:List<Long?> = emptyList(),actions:@Composable ((Int)->Unit)?=null,page:((Int,Long)->Unit)?=null,tier:Int=3){
    AlertDialog(onDismissRequest=close,title={Text(if(confirm==null)"附件正文"else"核对待发送的附件正文")},text={
        Column(Modifier.fillMaxWidth().heightIn(max=500.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
            if(confirm!=null)Text(when(tier){
                3->"这里读取文字或压缩包目录。确认并发送后，后端收到的是下方预览。完整原件可通过「跨端文件」或「原件上传与中转」传输。"
                2->"这里读取文字或压缩包目录。确认并发送后，模型收到的是下方预览。完整原件可通过「跨端文件」与电脑同步。"
                else->"这里读取文字或压缩包目录。确认并发送后，模型收到的是下方预览；原件仅保留在本机「容量与资源」中。"
            })
            if(confirm!=null)Text("较长的正文会增加本轮 API 输入，仍受当前后端的上下文上限约束。",style=MaterialTheme.typography.bodySmall)
            if(destination.isNotBlank())Text(destination,style=MaterialTheme.typography.labelLarge)
            if(confirm!=null)Text("${files.size}份 · 合计${files.sumOf{it.text.length}}字；附件正文预算${ResourceSettings.current.textChars}字。原件保存在容量与资源，未将原件整体上传。",style=MaterialTheme.typography.bodySmall)
            files.forEachIndexed{i,f->
                actions?.invoke(i)
                Text(f.name,style=MaterialTheme.typography.titleSmall);Text("${f.text.length}字",style=MaterialTheme.typography.bodySmall)
                if(page!=null)Row{TextButton(onClick={page(i,0)}){Text("回到开头")};next.getOrNull(i)?.let{n->TextButton(onClick={page(i,n)}){Text("选择下一片段")}}}
                SelectionContainer{Text(f.text)}}
        }
    },confirmButton={TextButton(onClick={if(confirm==null)close()else confirm()}){Text(if(confirm==null)"关闭"else"确认放入输入框")}},dismissButton=if(confirm==null)null else({TextButton(onClick=close){Text("取消添加")}}))
}

@Composable
private fun ArchiveDocumentPicker(archive: LocalResourceFile, reading: Boolean, select: (String) -> Unit, close: () -> Unit) {
    val context = LocalContext.current
    var rows by remember(archive.id) { mutableStateOf<List<ArchiveMember>?>(null) }
    var error by remember(archive.id) { mutableStateOf("") }
    LaunchedEffect(archive.id) {
        try {
            rows = withContext(Dispatchers.IO) { archiveMembers(resourceFileStore(context).file(archive), archive.name, ResourceSettings.current) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: "压缩包目录读取失败。"
        }
    }
    AlertDialog(
        onDismissRequest = { if (!reading) close() },
        title = { Text("选择压缩包成员") },
        text = {
            Column {
                Text(archive.name, style = MaterialTheme.typography.titleSmall)
                val documents = rows
                when {
                    error.isNotBlank() -> Text(error)
                    documents == null || reading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    documents.isEmpty() -> Text("压缩包里没有可读取的文档。")
                    else -> LazyColumn(Modifier.heightIn(max = 390.dp)) {
                        items(documents, key = { it.path }) { member ->
                            TextButton(onClick = { select(member.path) }) {
                                Text("${member.path} · ${if(isDocumentArchive(member.path)) "进入压缩包" else "${member.size} 字节"}")
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = !reading, onClick = close) { Text("返回预览") } }
    )
}

@Composable internal fun ChatFileIcon(){
    val color=MaterialTheme.colorScheme.primary
    Canvas(Modifier.size(20.dp).semantics{contentDescription="文件"}){
        drawRect(color,Offset(size.width*.18f,size.height*.08f),androidx.compose.ui.geometry.Size(size.width*.64f,size.height*.84f),style=Stroke(1.5.dp.toPx()))
        for(y in listOf(.36f,.53f,.70f))drawLine(color,Offset(size.width*.31f,size.height*y),Offset(size.width*.69f,size.height*y),1.3.dp.toPx())
    }
}
@Composable internal fun ChatFileChips(files:List<ChatAttachment>,remove:((Int)->Unit)?=null){
    var preview by remember{mutableStateOf<ChatAttachment?>(null)}
    preview?.let{ChatAttachmentPreview(listOf(it),{preview=null})}
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal=12.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)){
        files.forEachIndexed{i,file->InputChip(selected=false,onClick={preview=file},label={Text(file.name,Modifier.widthIn(max=135.dp),maxLines=1,overflow=TextOverflow.Ellipsis)},leadingIcon={ChatFileIcon()},trailingIcon=if(remove==null)null else ({TextButton(onClick={remove(i)},contentPadding=PaddingValues(0.dp),modifier=Modifier.size(28.dp).semantics{contentDescription="移除附件 ${file.name}"}){Text("×")}}))}
    }
}
@Composable internal fun ChatAttachmentButton(vm:ChatViewModel,owner:String,mode:String,
    openServerTransfer: () -> Unit = {}, openTransfer:()->Unit){
    val context=LocalContext.current;val scope=rememberCoroutineScope();var reading by remember{mutableStateOf(false)}
    // Capture the originating conversation before the system picker opens.
    var destinationOwner by rememberSaveable{mutableStateOf<String?>(null)}
    var destinationMode by rememberSaveable{mutableStateOf("dialogue")}
    var pending by remember{mutableStateOf<PendingChatImport?>(null)}
    var fileMenu by remember{mutableStateOf(false)}
    var editing by remember{mutableStateOf<Pair<String,LocalResourceFile>?>(null)}
    var longReading by remember { mutableStateOf<Int?>(null) }
    longReading?.let { index ->
        pending?.let { preview ->
            LongDocumentDialog(vm, preview.owner, preview.mode, preview.originals[index], withSource = { window ->
                preview.archiveSelections[index]?.let { archiveSourceWindow(window, it.root, it.paths) } ?: window
            }, close = { longReading = null }, published = { longReading = null; pending = null })
        }
    }
    var browsingArchive by remember { mutableStateOf<ArchiveBrowse?>(null) }
    var savedOfficeCopy by remember { mutableStateOf<ChatMessage?>(null) }
    savedOfficeCopy?.let { OfficeSavedCopyPreview(it) { savedOfficeCopy=null } }
    editing?.let { edit ->
        OfficeCopyEditDialog(vm,edit.first,{editing=null},edit.second,onSaved={ message ->
            if(pending?.files?.size==1)pending=null
            savedOfficeCopy=message
        })
    }
    browsingArchive?.let { browser ->
        val archive = browser.levels.last()
        ArchiveDocumentPicker(archive, reading, select = { path ->
            val preview = pending
            if (!reading && preview != null) scope.launch {
                reading = true
                try {
                    val nested = isDocumentArchive(path)
                    require(!nested || browser.levels.size < 4) { "最多进入 4 层压缩包。" }
                    val job = currentCoroutineContext()
                    val selection = ArchiveSelection(browser.levels.first(), browser.paths + path)
                    val (copy, window) = withContext(Dispatchers.IO) {
                        val store = resourceFileStore(context)
                        val member = importArchiveMember(store, archive, path, ResourceSettings.current) { job.ensureActive() }
                        try {
                            member to if (nested) null else archiveSourceWindow(
                                readDocumentWindow(context, member, 0, preview.budget), selection.root, selection.paths)
                        } catch (e: Exception) {
                            store.remove(member)
                            throw e
                        }
                    }
                    if (pending === preview) {
                        if (window == null) {
                            browsingArchive = browser.copy(levels = browser.levels + copy, paths = selection.paths)
                        } else {
                            pending = preview.withWindow(browser.index, copy, window).copy(
                                archiveSelections = preview.archiveSelections + (browser.index to selection))
                            browsingArchive = null
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    vm.error = e.message ?: "压缩包成员读取失败。"
                } finally {
                    reading = false
                }
            }
        }, close = {
            browsingArchive = if (browser.levels.size == 1) null else
                browser.copy(levels = browser.levels.dropLast(1), paths = browser.paths.dropLast(1))
        })
    }
    var progress by remember{mutableStateOf(0L)}
    pending?.takeIf { browsingArchive == null && editing == null && savedOfficeCopy == null && longReading == null }?.let{p->ChatAttachmentPreview(p.files,{pending=null},{if(!reading)try{vm.addChatAttachments(p.owner,p.mode,p.files);pending=null}catch(e:Exception){vm.error=friendlyApiError(e)}},destination="放入："+(vm.conversations.firstOrNull{it.id==p.owner}?.name ?: "原会话已删除")+" · "+(if(p.mode=="story")"剧情模式"else"对话模式"),next=p.next,tier=vm.deviceSyncSettings.tier,actions={ index ->
        val row = p.originals[index]
        val archive = p.archiveSelections[index]?.root ?: row.takeIf { isDocumentArchive(it.name) }
        if (archive != null) TextButton(enabled = !reading, onClick = {
            browsingArchive = ArchiveBrowse(index, listOf(archive), emptyList())
        }) { Text("选择压缩包成员") }
        if (!isDocumentArchive(row.name) && (p.next[index] != null || p.files[index].text.length >= LONG_DOCUMENT_WINDOW)) {
            TextButton(enabled = !reading, onClick = { longReading = index }) { Text("自动分段研读") }
        }
        if (row.name.substringAfterLast('.').lowercase() in officeAttachmentExtensions) {
            TextButton(enabled = !reading, onClick = { editing = p.owner to row }) { Text("修改这份 Office 文档的副本") }
        }
    },page={i,offset->if(!reading)scope.launch{
        reading=true;try{val row=p.originals[i]
            val window=withContext(Dispatchers.IO){
                val base = readDocumentWindow(context,row,offset,p.budget)
                p.archiveSelections[i]?.let { archiveSourceWindow(base, it.root, it.paths) } ?: base
            }
            if(pending===p)pending=p.withWindow(i,row,window)
        }catch(e:Exception){vm.error=friendlyApiError(e)}finally{reading=false}
    }})}
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()){uris->
        val target=destinationOwner?.let{it to destinationMode};destinationOwner=null
        if(target!=null&&uris.isNotEmpty())scope.launch{
            reading=true
            try{
                val files=withContext(Dispatchers.IO){
                    require(uris.size<=5){"最多选择5个文件。"}
                    val limits=ResourceSettings.current;val budget=(limits.textChars/uris.size-1024).coerceAtLeast(2);val job=currentCoroutineContext()
                    val rows=uris.map{uri->
                        val name=context.contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use{if(it.moveToFirst())it.getString(0)else null} ?: error("缺少文件名")
                        context.contentResolver.openInputStream(uri)?.use{importDocument(context,name,it,limits,progress={n->job.ensureActive();if(n/MIB!=progress/MIB)progress=n})} ?: error("无法读取文件")
                    }
                    val windows=rows.map{row->job.ensureActive();readDocumentWindow(context,row,0,budget,limits)}
                    PendingChatImport(target.first,target.second,windows.map{it.attachment},rows,windows.map{it.offset},windows.map{it.next},budget)
                }
                validateChatAttachments(files.files)
                pending=files
            }catch(e:CancellationException){throw e}catch(e:Exception){vm.error=friendlyApiError(e)}finally{reading=false}
        }
    }
    Box{
        if(reading) Text("读取 ${progress/MIB} MB",style=MaterialTheme.typography.labelSmall)
        else AppIconButton(UiGlyph.Paperclip,"文件",enabled=pending==null,onClick={fileMenu=true})
        DropdownMenu(fileMenu,{fileMenu=false}){
            DropdownMenuItem(text={Text("读取附件正文")},onClick={fileMenu=false;progress=0;destinationOwner=owner;destinationMode=mode;picker.launch(arrayOf("*/*"))})
            if (vm.deviceSyncSettings.tier >= 2) DropdownMenuItem(text={Text("跨端文件")},onClick={fileMenu=false;openTransfer()})
            if (vm.deviceSyncSettings.tier == 3) DropdownMenuItem(text={Text("原件上传与中转")},onClick={fileMenu=false;openServerTransfer()})
        }
    }
}
