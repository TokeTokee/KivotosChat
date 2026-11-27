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

@Composable internal fun ResourceCapacityScreen(vm:ChatViewModel,owner:String,back:()->Unit,navigate:(String)->Unit){
    val context=LocalContext.current;val scope=rememberCoroutineScope();val store=remember{resourceFileStore(context)}
    val original=remember{ResourceSettings.current}
    var file by remember{mutableStateOf(original.fileMB.toString())};var cache by remember{mutableStateOf(original.cacheMB.toString())}
    var text by remember{mutableStateOf(original.textChars.toString())};var office by remember{mutableStateOf(original.officeMB.toString())};var queue by remember{mutableStateOf(original.queueChars.toString())}
    var rows by remember{mutableStateOf(emptyList<LocalResourceFile>())};var notice by remember{mutableStateOf("")};var busy by remember{mutableStateOf(false)}
    var deleting by remember{mutableStateOf<LocalResourceFile?>(null)}
    var saving by remember{mutableStateOf<LocalResourceFile?>(null)}
    val export=androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/octet-stream")){uri->
        val row=saving;saving=null
        if(uri!=null&&row!=null){busy=true;scope.launch{try{withContext(Dispatchers.IO){store.file(row).inputStream().use{input->context.contentResolver.openOutputStream(uri,"wt")?.use{output->input.copyTo(output,65536)} ?: error("无法写入所选位置")}};notice="完整原件已另存。"}catch(e:CancellationException){throw e}catch(e:Exception){notice="另存未确认完成，请检查所选位置："+e.message.orEmpty()}finally{busy=false}}}
    }
    LaunchedEffect(Unit){rows=withContext(Dispatchers.IO){store.list()}}
    TaskPage("容量与资源",back){
        if(vm.deviceSyncSettings.tier==3){
            OutlinedButton(onClick={navigate("file-transfer")}){Text("打开原件上传与中转")}
            TransferCacheControls(vm,store)
        }
        if(notice.isNotBlank())Text(notice)
        if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
        Text("文件放磁盘，片段进上下文",style=MaterialTheme.typography.titleLarge)
        TextButton(onClick={navigate("file-formats")}){Text("查看所有文件格式与读取范围")}
        Text("512MB是每个文件的导入上限，可设置到10GB。原件流式保存到本机；发送的是你确认的文字片段，不会将10GB一次塞进模型或内存。当前服务器任务接口仍有独立额度，下面明确列出。")
        OutlinedTextField(file,{file=it.filter(Char::isDigit).take(5)},label={Text("单文件上限 MB（1—10240，默认512）")},modifier=Modifier.fillMaxWidth())
        Row{listOf(512,1024,5120,10240).forEach{v->TextButton(onClick={file=v.toString()}){Text(if(v==512)"512MB"else"${v/1024}GB")}}}
        OutlinedTextField(cache,{cache=it.filter(Char::isDigit).take(6)},label={Text("本地原件与提取缓存总空间 MB（默认32768，上限131072）")},modifier=Modifier.fillMaxWidth())
        OutlinedTextField(text,{text=it.filter(Char::isDigit).take(7)},label={Text("单次附件正文字符（6000—1000000，默认32000）")},modifier=Modifier.fillMaxWidth())
        OutlinedTextField(office,{office=it.filter(Char::isDigit).take(3)},label={Text("文档解析预算 MB（8—512，默认64）")},modifier=Modifier.fillMaxWidth())
        Text("用于Office／ODF／EPUB解压文字、网页／RTF解析和PDF临时缓存，不是Android总内存承诺；DOM和字符串还会额外用内存。扫描页和图片使用本机 OCR。模型上下文上限由实际服务和模型决定。",style=MaterialTheme.typography.bodySmall)
        OutlinedTextField(queue,{queue=it.filter(Char::isDigit).take(7)},label={Text("本机待发送队列字符（最多4000000，默认256000）")},modifier=Modifier.fillMaxWidth())
        Button(onClick={try{ResourceSettings.save(context,ResourceCapacity(file.toLong(),cache.toLong(),text.toInt(),office.toInt(),queue.toInt()));notice="已保存，下次导入及排队生效。旧附件不删除；缩小预算可能需要重新选片段。"}catch(e:Exception){notice="设置未保存：请核对范围，缓存需不小于单文件上限，队列需不小于附件正文预算。"}}){Text("保存容量设置")}
        Text("上下文、记忆与外部聊天",style=MaterialTheme.typography.titleMedium)
        TextButton(onClick={navigate("context")}){Text("当前会话上下文与压缩预算")}
        TextButton(onClick={navigate("memory")}){Text("长期记忆、召回及整理")}
        if(vm.deviceSyncSettings.tier==3){
            TextButton(onClick={navigate("qq")}){Text("QQ上下文、素材及主动联系限额")}
            QqResourceCapacityPanel(vm)
            TextButton(onClick={navigate("python-results")}){Text("执行器内存、任务与产物状态")}
        }
        Text("当前独立服务限制：制作输入5份/6000字；原生资料5份/24000字；Hermes消息60000字；隔离产物总512KB。此页不会把尚未更新的服务器或电脑限制伪装成已放宽。QQ资源限额在上方服务器区域读取和保存；绑定权限与主动联系次数仍在QQ设置内。",style=MaterialTheme.typography.bodySmall)
        Text("本地原件 ${rows.size}份 · ${rows.sumOf{it.size}/MIB}MB",style=MaterialTheme.typography.titleMedium)
        Text("取消添加或提取失败的原件也保留在这里；删除会一并清理这份原件的本机提取缓存，不删已发送片段、服务器任务或另存文件。原件不纳入旧聊天备份。")
        rows.forEach{row->OutlinedCard(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp)){Text(row.name);Text("${row.size}字节 · SHA256 ${row.hash.take(12)}…",style=MaterialTheme.typography.bodySmall);FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){TextButton(enabled=!busy&&saving==null,onClick={saving=row;export.launch(row.name)}){Text("另存完整原件")};TextButton(enabled=!busy&&saving==null,onClick={deleting=row}){Text("删除这份原件")}}}}}
    }
    deleting?.let{row->AlertDialog(onDismissRequest={deleting=null},title={Text("删除本地原件？")},text={Text(row.name+"\n已发送文字副本和原任务保留。")},confirmButton={TextButton(onClick={deleting=null;busy=true;scope.launch{try{withContext(Dispatchers.IO){store.remove(row)};rows=withContext(Dispatchers.IO){store.list()}}catch(e:Exception){notice=e.message.orEmpty()}finally{busy=false}}}){Text("确认删除")}},dismissButton={TextButton(onClick={deleting=null}){Text("取消")}})}
}
