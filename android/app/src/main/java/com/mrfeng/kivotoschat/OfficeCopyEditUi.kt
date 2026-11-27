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
import java.io.File
import org.json.JSONObject

internal fun officeCopyCommand(text:String)=Regex("^(?:修改|编辑|打开).{0,8}(?:Office|office|文档|Word|Excel|PPT)?副本[。！!]?$").matches(text.trim())
@Composable internal fun OfficeCopyEditDialog(vm:ChatViewModel,owner:String,close:()->Unit,initial:LocalResourceFile?=null,onSaved:(ChatMessage)->Unit={}){
    val context=LocalContext.current;val scope=rememberCoroutineScope();val store=remember{resourceFileStore(context)}
    val originMode=remember(owner){vm.conversations.firstOrNull{it.id==owner}?.mode ?: "dialogue"}
    var rows by remember{mutableStateOf(emptyList<LocalResourceFile>())};var source by remember{mutableStateOf(initial)}
    var kind by remember{mutableStateOf(if(initial?.name?.endsWith(".xlsx",true)==true)"cell" else "replace")};var find by remember{mutableStateOf("")};var replacement by remember{mutableStateOf("")};var append by remember{mutableStateOf("")}
    var sheet by remember{mutableStateOf("")};var cell by remember{mutableStateOf("A1")};var value by remember{mutableStateOf("")}
    var sheetNames by remember{mutableStateOf(emptyList<String>())}
    var recentMenu by remember { mutableStateOf(false) }
    var sheetMenu by remember{mutableStateOf(false)}
    var sheetNotice by remember{mutableStateOf("")}
    var copyName by remember(source?.id){mutableStateOf(source?.name?.substringBeforeLast('.')?.take(95)?.plus("-修改副本.xlsx").orEmpty())}
    var report by remember{mutableStateOf<OfficeCopyReport?>(null)};var output by remember{mutableStateOf<File?>(null)};var reportPlan by remember{mutableStateOf<OfficeCopyPlan?>(null)}
    var notice by remember{mutableStateOf("")};var working by remember{mutableStateOf(false)}
    val ext=source?.name?.substringAfterLast('.')?.lowercase().orEmpty()
    var supportingText by remember { mutableStateOf(false) }
    var recalcAfterEdit by remember { mutableStateOf(false) }
    var alignment by remember { mutableStateOf("center") }
    var chartNumber by remember { mutableStateOf("1") }
    var seriesNumber by remember { mutableStateOf("1") }
    var seriesColor by remember { mutableStateOf("4472C4") }
    var chartPoint by remember { mutableStateOf("1") }
    var legend by remember { mutableStateOf("right") }
    var showLabels by remember { mutableStateOf(true) }
    var paragraphSpacing by remember { mutableStateOf("8") }
    var pageBreak by remember { mutableStateOf(false) }
    val plan=OfficeCopyPlan(kind,find,replacement,append,sheet,cell.uppercase(),value,
        kind=="replace"&&supportingText,ext=="xlsx"&&kind=="cell"&&recalcAfterEdit,
        alignment,chartNumber.toIntOrNull() ?: 0,seriesNumber.toIntOrNull() ?: 0,seriesColor,chartPoint.toIntOrNull() ?: 0,
        legend,showLabels,paragraphSpacing.toIntOrNull() ?: -1,pageBreak)
    val validReport=report!=null&&reportPlan==plan&&output?.isFile==true
    LaunchedEffect(Unit){rows=withContext(Dispatchers.IO){store.list().filter{it.name.substringAfterLast('.').lowercase() in officeAttachmentExtensions}}}
    LaunchedEffect(source?.id){
        sheet="";sheetNames=emptyList();sheetMenu=false;sheetNotice=""
        val selected=source?.takeIf{ext=="xlsx"} ?: return@LaunchedEffect
        try{
            val names=withContext(Dispatchers.IO){officeWorkbookSheetNames(store.file(selected))}
            sheetNames=names;sheet=names.first()
        }catch(e:CancellationException){throw e}
        catch(e:Exception){sheetNotice="无法读取工作表，请确认这是有效的 .xlsx 文件后重新选择。"}
    }
    DisposableEffect(Unit){onDispose{output?.delete()}}
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->if(uri!=null)scope.launch{
        working=true;try{source=withContext(Dispatchers.IO){val name=context.contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use{if(it.moveToFirst())it.getString(0)else null} ?: error("无法读取文件名");require(name.substringAfterLast('.').lowercase() in officeAttachmentExtensions){"请选择DOCX/XLSX/PPTX。"};context.contentResolver.openInputStream(uri)!!.use{store.import(name,it,ResourceSettings.current)}};rows=withContext(Dispatchers.IO){store.list().filter{it.name.substringAfterLast('.').lowercase() in officeAttachmentExtensions}};kind=if(source?.name?.endsWith(".xlsx",true)==true)"cell" else "replace";report=null}catch(e:Exception){notice=e.message.orEmpty()}finally{working=false}
    }}
    TaskPage("编辑现有 Office 副本",{if(!working)close()},footer={
        TextButton(enabled=validReport&&!working&&!vm.busy,onClick={val original=source ?: return@TextButton;val file=output ?: return@TextButton;val summary=report ?: return@TextButton;val mode=originMode;working=true;scope.launch{try{
        val name=if(ext=="xlsx")copyName.trim().let{n->require(n.substringBeforeLast('.').isNotBlank()&&n.endsWith(".xlsx",true)&&':' !in n){"请输入有效的 .xlsx 副本文件名。"};n}
            else original.name.substringBeforeLast('.').take(75)+"-修改副本-"+System.currentTimeMillis().toString().takeLast(6)+"."+ext
        val saved=withContext(Dispatchers.IO){file.inputStream().use{store.import(name,it,ResourceSettings.current)}}
        val c=vm.conversations.first{it.id==owner};val meta=JSONObject().put("id",saved.id).put("name",saved.name).put("source",original.name).put("changes",summary.changed).put("hash",saved.hash)
        reportPlan?.takeIf{it.kind=="cell"}?.let{meta.put("sheet",it.sheet).put("cell",it.cell)}
        val message=ChatMessage(text="已保存 Office 修改副本：${saved.name}\n修改${summary.changed}处。\n${summary.note}",
            mine=false,mode=mode,detail="office-copy:"+meta)
        check(!vm.busy){"副本已保存到本机原件库，当前会话正忙，未写入聊天。可在容量与资源找到 ${saved.name}。"}
        vm.persist(vm.conversations.map{if(it.id==owner)c.copy(messages=c.messages+message)else it}){
            close()
            onSaved(message)
        }
    }catch(e:Exception){notice=e.message.orEmpty()}finally{working=false}}}){Text("确认保存副本到本会话")}
    }){
        source?.let { Text(it.name,style=MaterialTheme.typography.titleSmall,maxLines=2,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis) }
        Text("手机本地预演并另存新副本。可排版 Word 章节、重算 Excel 常用公式，或修改 Office 图表。")
        TextButton(enabled=!working,onClick={picker.launch(arrayOf("*/*"))}){Text("选择 Word / Excel / PPT 原件")}
        if(source==null)Text("尚未选择原件",style=MaterialTheme.typography.titleSmall)
        if(ext=="xlsx")OutlinedTextField(copyName,{copyName=it.take(116)},enabled=!working,singleLine=true,modifier=Modifier.fillMaxWidth(),label={Text("副本文件名")})
        val otherFiles=rows.filter{it.id!=source?.id}.take(8)
        if(otherFiles.isNotEmpty()) Box {
            TextButton(enabled=!working,onClick={recentMenu=true}){Text("从最近原件选择")}
            DropdownMenu(recentMenu,{recentMenu=false}){
                otherFiles.forEach{r->DropdownMenuItem(text={Text(r.name)},onClick={
                    recentMenu=false;source=r;kind=if(source?.name?.endsWith(".xlsx",true)==true)"cell" else "replace";report=null;notice=""
                })}
            }
        }
        FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){FilterChip(kind=="replace",{kind="replace"},label={Text("替换文字")});if(ext=="docx")FilterChip(kind=="append",{kind="append"},label={Text("追加正文")});if(ext=="xlsx"){
            FilterChip(kind=="cell",{kind="cell"},label={Text("写入单元格")})
            FilterChip(kind=="recalc",{kind="recalc"},label={Text("重算公式")})
        }}
        if(ext in officeAttachmentExtensions) Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
            if(ext!="xlsx") FilterChip(kind=="align",{kind="align"},label={Text("段落对齐")})
            FilterChip(kind=="chart-color",{kind="chart-color"},label={Text("图表系列颜色")})
        }
        if(ext in officeAttachmentExtensions) FilterChip(kind=="chart-value",{kind="chart-value"},label={Text("图表数值")})
        if(ext=="docx") FilterChip(kind=="word-section",{kind="word-section"},label={Text("带排版的章节")})
        if(ext in officeAttachmentExtensions) Column {
            FilterChip(kind=="chart-title",{kind="chart-title"},label={Text("图表标题")})
            FilterChip(kind=="chart-legend",{kind="chart-legend"},label={Text("图例位置")})
            FilterChip(kind=="chart-labels",{kind="chart-labels"},label={Text("数据值标签")})
        }
        when(kind){
            "word-section" -> {
                OutlinedTextField(find,{find=it.take(240)},modifier=Modifier.fillMaxWidth(),label={Text("章节标题")},singleLine=true)
                OutlinedTextField(append,{append=it.take(20000)},modifier=Modifier.fillMaxWidth(),label={Text("正文，每行一段")},minLines=3)
                OutlinedTextField(paragraphSpacing,{paragraphSpacing=it.filter(Char::isDigit).take(2)},modifier=Modifier.fillMaxWidth(),label={Text("段后距（磅）")})
                ToolToggle("从新页开始",pageBreak,{pageBreak=it},checkbox=true)
            }
            "chart-title","chart-legend","chart-labels" -> {
                OutlinedTextField(chartNumber,{chartNumber=it.filter(Char::isDigit).take(4)},modifier=Modifier.fillMaxWidth(),label={Text("图表内部编号")})
                when(kind) {
                    "chart-title" -> OutlinedTextField(value,{value=it.take(240)},modifier=Modifier.fillMaxWidth(),label={Text("新的图表标题")},singleLine=true)
                    "chart-legend" -> listOf("right" to "右侧","left" to "左侧","top" to "顶部","bottom" to "底部","hidden" to "隐藏")
                        .forEach { (id,title) -> FilterChip(legend==id,{legend=id},label={Text(title)}) }
                    else -> ToolToggle("显示实际数据值",showLabels,{showLabels=it},checkbox=true)
                }
            }
            "replace"->{OutlinedTextField(find,{find=it.take(1000)},modifier=Modifier.fillMaxWidth(),label={Text("查找原文字")});OutlinedTextField(replacement,{replacement=it.take(4000)},label={Text("替换为（可留空删除）")},modifier=Modifier.fillMaxWidth());Text("Word正文、PPT页面文字、Excel文本值；不匹配数字和公式。匹配跨格式片段时，新字沿用起点样式。",style=MaterialTheme.typography.bodySmall)
                Row { Checkbox(supportingText,{supportingText=it},enabled=!working)
                    Text(when(ext){
                        "docx"->"同时替换页眉、页脚、脚注和可编辑图表标题"
                        "pptx"->"同时替换讲者备注、母版、版式和可编辑图表标题"
                        else->"同时替换可编辑图表标题"
                    },Modifier.padding(top=10.dp))
                }
            }
            "append"->OutlinedTextField(append,{append=it.take(20000)},modifier=Modifier.fillMaxWidth(),label={Text("追加到Word末尾的正文")},minLines=4)
            "cell"->{
                Box{
                    if(sheetNotice.isNotBlank()) Text(sheetNotice)
                    else OutlinedButton(enabled=!working&&sheetNames.size>1,onClick={sheetMenu=true}){
                        Text(if(sheet.isBlank())"正在读取工作表…" else "工作表 · "+sheet)
                    }
                    DropdownMenu(sheetMenu,{sheetMenu=false}){
                        sheetNames.forEach{n->DropdownMenuItem(text={Text(n)},onClick={sheet=n;sheetMenu=false})}
                    }
                }
                OutlinedTextField(cell,{cell=it.uppercase()},modifier=Modifier.fillMaxWidth(),label={Text("单元格，例如B3")});OutlinedTextField(value,{value=it.take(32767)},label={Text("新值（保留前导零文本）")},modifier=Modifier.fillMaxWidth());Text("保留原格样式和公式。",style=MaterialTheme.typography.bodySmall)
                ToolToggle("写入后重算常用公式",recalcAfterEdit,{recalcAfterEdit=it},enabled=!working,checkbox=true)
            }
            "recalc"->Text("手机可重算跨表引用、数值运算、IF、SUM、AVERAGE、PRODUCT、MEDIAN、COUNT、MIN、MAX、ROUND 系列、ABS、INT、TRUNC、SQRT、MOD。预演会列出已计算和待 Excel 核对的数量。")
            "align"->{
                OutlinedTextField(find,{find=it.take(1000)},modifier=Modifier.fillMaxWidth(),label={Text("段落中包含的文字")})
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    listOf("left" to "左对齐","center" to "居中","right" to "右对齐").forEach{(key,label)->
                        FilterChip(alignment==key,{alignment=key},label={Text(label)})
                    }
                }
                Text("修改正文或幻灯片中匹配的段落，可先预演查看数量。",style=MaterialTheme.typography.bodySmall)
            }
            "chart-color","chart-value"->{
                OutlinedTextField(chartNumber,{chartNumber=it.filter(Char::isDigit).take(4)},modifier=Modifier.fillMaxWidth(),label={Text("图表编号，例如 1")})
                OutlinedTextField(seriesNumber,{seriesNumber=it.filter(Char::isDigit).take(3)},modifier=Modifier.fillMaxWidth(),label={Text("系列顺序，例如 1")})
                if(kind=="chart-color"){
                    OutlinedTextField(seriesColor,{seriesColor=it.removePrefix("#").take(6)},modifier=Modifier.fillMaxWidth(),label={Text("六位 RGB，例如 4472C4")})
                    Text("图表编号按文档内部编号。支持柱、面积、折线等标准图表。",style=MaterialTheme.typography.bodySmall)
                }else{
                    OutlinedTextField(chartPoint,{chartPoint=it.filter(Char::isDigit).take(6)},modifier=Modifier.fillMaxWidth(),label={Text("数据点顺序，例如 1")})
                    OutlinedTextField(value,{value=it.take(40)},modifier=Modifier.fillMaxWidth(),label={Text("新的数值")})
                    Text("支持内嵌值，以及 Excel 同文件内单行或单列的普通单元格。外部源、嵌入工作簿和公式请在 Office 中编辑。",style=MaterialTheme.typography.bodySmall)
                }
            }
        }
        OutlinedButton(enabled=source!=null && !working && (kind!="cell" || sheet.isNotBlank()),onClick={
            val selected=source ?: return@OutlinedButton
            val frozen=plan
            working=true
            scope.launch {
                var candidate:File?=null
                try {
                    val result=withContext(Dispatchers.IO) {
                        val temp=File.createTempFile("office-copy-","."+ext,context.cacheDir)
                        candidate=temp
                        editOfficeCopy(store.file(selected),ext,frozen,temp,ResourceSettings.current.officeMB*1024*1024)
                    }
                    val previous=output
                    output=candidate
                    candidate=null
                    report=result
                    reportPlan=frozen
                    notice="已在临时副本预演，修改"+result.changed+"处；确认后保存。"
                    withContext(Dispatchers.IO){previous?.delete()}
                } catch(e:CancellationException){throw e}
                catch(e:Exception){notice=e.message?:"预演修改失败";report=null}
                finally {
                    working=false
                    withContext(NonCancellable+Dispatchers.IO){candidate?.delete()}
                }
            }
        }){Text("预演修改并核对数量")}
        if(working)LinearProgressIndicator(Modifier.fillMaxWidth())
        if(notice.isNotBlank())Text(notice)
        if(validReport){Text("实际修改包内容："+report!!.changedParts.joinToString("、"),style=MaterialTheme.typography.bodySmall);Text(report!!.note,style=MaterialTheme.typography.bodySmall)}
    }
}
private fun officeResultMeta(message:ChatMessage):JSONObject? =
    message.detail.takeIf{it.startsWith("office-copy:")}?.let{runCatching{JSONObject(it.removePrefix("office-copy:"))}.getOrNull()}

private fun savedOfficeRow(store:ResourceFileStore,meta:JSONObject):LocalResourceFile {
    val row=store.list().firstOrNull{it.id==meta.getString("id")} ?: error("本机找不到这个修改副本。")
    require(meta.optString("hash").let{it.isBlank()||it==row.hash}){"副本与保存记录不一致。"}
    return row
}

@Composable
internal fun OfficeSavedCopyPreview(message:ChatMessage,close:()->Unit) {
    val meta=remember(message.detail){officeResultMeta(message)} ?: return
    val context=LocalContext.current
    val scroll=rememberScrollState()
    var offset by remember { mutableLongStateOf(0) }
    var window by remember { mutableStateOf<ResourceTextWindow?>(null) }
    var cellValue by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf("") }
    LaunchedEffect(offset) {
        val store=resourceFileStore(context)
        notice=""
        window=null
        scroll.scrollTo(0)
        try {
            val row=withContext(Dispatchers.IO){savedOfficeRow(store,meta)}
            val sheet=meta.optString("sheet")
            val cell=meta.optString("cell")
            if(offset==0L && sheet.isNotBlank() && cell.isNotBlank()){
                cellValue=withContext(Dispatchers.IO){
                    readOfficeCopyCell(store.file(row),sheet,cell,ResourceSettings.current.officeMB*1024*1024)
                }
            }
            window=withContext(Dispatchers.IO){readDocumentWindow(context,row,offset,8000)}
        } catch(e:CancellationException){throw e}
        catch(e:Exception){notice=e.message ?: "无法读取修改副本。"}
    }
    AlertDialog(onDismissRequest=close,title={Text("核对已保存的 Office 修改副本")},text={
        Column(Modifier.fillMaxWidth().heightIn(max=480.dp).verticalScroll(scroll),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text(meta.optString("name"),style=MaterialTheme.typography.titleSmall)
            Text("原件  "+meta.optString("source"),style=MaterialTheme.typography.bodySmall)
            cellValue?.let{value->
                SelectionContainer{Text(meta.optString("sheet")+" · "+meta.optString("cell")+"  →  "+value.ifEmpty{"（空）"})}
            }
            Text("下面从保存后的副本提取。Excel 公式显示该副本里已经保存的计算值；打开预览时不会再算一次。",style=MaterialTheme.typography.bodySmall)
            if(notice.isNotBlank())Text(notice,color=MaterialTheme.colorScheme.error)
            else if(window==null)LinearProgressIndicator(Modifier.fillMaxWidth())
            window?.let { page ->
                Row {
                    if(offset>0)TextButton(onClick={offset=0}){Text("回到开头")}
                    page.next?.let{next->TextButton(onClick={offset=next}){Text("下一片段")}}
                }
                SelectionContainer{Text(page.attachment.text)}
            }
        }
    },confirmButton={TextButton(onClick=close){Text("关闭")}})
}

@Composable internal fun OfficeCopyResult(message:ChatMessage){
    val meta=remember(message.detail){officeResultMeta(message)} ?: return
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var notice by remember{mutableStateOf("")}
    var preview by remember{mutableStateOf(false)}
    val export=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")){uri->
        if(uri!=null)scope.launch {
            try {
                withContext(Dispatchers.IO){
                    val store=resourceFileStore(context)
                    val row=savedOfficeRow(store,meta)
                    store.file(row).inputStream().use{input->
                        context.contentResolver.openOutputStream(uri,"wt")?.use{input.copyTo(it,65536)}
                            ?: error("无法写入所选位置。")
                    }
                }
                notice="修改副本已另存。"
            }catch(e:CancellationException){throw e}
            catch(e:Exception){notice=e.message ?: "未能另存修改副本。"}
        }
    }
    TextButton(onClick={preview=true}){Text("核对修改后的副本")}
    TextButton(onClick={export.launch(meta.getString("name"))}){Text("另存 Office 修改副本")}
    if(notice.isNotBlank())Text(notice,style=MaterialTheme.typography.bodySmall)
    if(preview)OfficeSavedCopyPreview(message){preview=false}
}
