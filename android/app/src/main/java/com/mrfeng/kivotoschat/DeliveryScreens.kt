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
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

@Composable internal fun LocalDeliveryResultDialog(record:LocalDelivery,close:()->Unit){
    val context=LocalContext.current;val scope=rememberCoroutineScope();val store=remember{localDeliveryStore(context)}
    var pending by androidx.compose.runtime.saveable.rememberSaveable(record.id){mutableStateOf<String?>(null)};var busy by remember{mutableStateOf(false)};var notice by remember{mutableStateOf("")}
    val saver=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()){result->
        val uri=if(result.resultCode==android.app.Activity.RESULT_OK)result.data?.data else null
        val key=pending;pending=null
        if(uri!=null&&key!=null){busy=true;scope.launch{try{
            val name=withContext(Dispatchers.IO){
                val artifact=if(key=="@bundle")store.bundle(record)else store.read(record,record.files.first{it.name==key})
                requireNotNull(context.contentResolver.openOutputStream(uri,"wt")).use{it.write(artifact.bytes)}
                artifact.name
            };notice="已保存："+name
        }catch(e:CancellationException){throw e}catch(e:Exception){notice=e.message?:"另存失败"}finally{busy=false}}}
    }
    fun prepare(file:DeliveryFile?){
        pending=file?.name?:"@bundle"
        saver.launch(android.content.Intent(android.content.Intent.ACTION_CREATE_DOCUMENT).addCategory(android.content.Intent.CATEGORY_OPENABLE)
            .setType(file?.mime?:"application/zip").putExtra(android.content.Intent.EXTRA_TITLE,file?.name?:record.title+".zip"))
    }
    AlertDialog(onDismissRequest=close,title={Text(record.title)},text={Column(Modifier.heightIn(max=500.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
        Text("${record.files.size}份本机文件 · ${record.id.take(8)}\n来源${record.sourceIds.size}条消息 · ${modeLabel(record.mode)}")
        record.files.forEach{f->OutlinedCard(Modifier.fillMaxWidth()){Column(Modifier.padding(10.dp)){
            Text(f.name,style=MaterialTheme.typography.titleSmall);Text("${f.size}字节 · SHA256 ${f.hash.take(12)}…",style=MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                FilledTonalButton(enabled=!busy,onClick={
                    busy=true;notice=""
                    scope.launch{
                        val res=runCatching{
                            val artifact=withContext(Dispatchers.IO){store.read(record,f)}
                            openLocalFileBytes(context,"${record.id}-${f.name}",artifact.name,artifact.mime,artifact.bytes).getOrThrow()
                        }
                        notice=res.fold(onSuccess={"已打开："+it},onFailure={it.message?:"打开失败"})
                        busy=false
                    }
                }){Text("打开文件")}
                TextButton(enabled=!busy,onClick={prepare(f)}){Text("保存此文件")}
            }
        }}}
        Button(enabled=!busy,onClick={prepare(null)}){Text("一次保存全部 · ZIP交付包")}
        Text("ZIP包含全部文件和来源／哈希清单。保存缓存文件不会再请求模型或执行电脑任务。",style=MaterialTheme.typography.bodySmall)
        if(busy)LinearProgressIndicator(Modifier.fillMaxWidth());if(notice.isNotBlank())Text(notice)
    }},confirmButton={TextButton(onClick=close){Text("返回")}})
}

@Composable internal fun LocalDeliveryLinks(records:List<LocalDelivery>,messageId:String,open:(LocalDelivery)->Unit){
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    val store=remember{localDeliveryStore(context)}
    var openError by remember{mutableStateOf("")}
    records.filter{it.messageId==messageId}.take(3).forEach{r->
        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
            if(r.files.isNotEmpty()) FilledTonalButton(onClick={
                openError=""
                scope.launch{
                    val f=r.files.first()
                    val res=runCatching{
                        val artifact=withContext(Dispatchers.IO){store.read(r,f)}
                        openLocalFileBytes(context,"${r.id}-${f.name}",artifact.name,artifact.mime,artifact.bytes).getOrThrow()
                    }
                    res.onFailure{openError=it.message?:"打开失败"}
                }
            }){Text("打开文件")}
            TextButton(onClick={open(r)}){Text("交付包（${r.files.size}份）")}
        }
    }
    if(openError.isNotBlank())Text(openError,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.error)
}

@Composable internal fun DeliveryCenterScreen(vm:ChatViewModel,owner:String,close:()->Unit){
    val context=LocalContext.current;val recipes=remember{DeliveryRecipes(context)};var version by remember{mutableIntStateOf(0)}
    var opening by remember{mutableStateOf<LocalDelivery?>(null)};var source by remember{mutableStateOf<ChatMessage?>(null)}
    var copyRecipe by remember{mutableStateOf<DeliveryRecipe?>(null)}
    var recipeNotice by remember{mutableStateOf("")}
    var preferred by remember{mutableStateOf("")};var query by remember{mutableStateOf("")}
    opening?.let{LocalDeliveryResultDialog(it){opening=null}}
    val c=vm.conversations.firstOrNull{it.id==owner} ?: return
    source?.let{m->ConversationExportDialog(vm,owner,c.name,m,preferred){source=null;preferred=""}}
    vm.deliveryRevision;version
    val records=rememberDeliveryList(owner,vm.deliveryRevision)
    copyRecipe?.let{recipe->AlertDialog(onDismissRequest={copyRecipe=null},title={Text("复制预设："+recipe.name)},text={Column(Modifier.heightIn(max=400.dp).verticalScroll(rememberScrollState())){
        Text("仅复制格式、合计和图表设置；不复制原消息、记忆或电脑权限。同名预设会被替换。")
        vm.conversations.filter{it.id!=owner}.forEach{target->TextButton(onClick={recipes.copy(owner,target.id,recipe.id);recipeNotice="已复制到${target.name}";copyRecipe=null;version++}){Text(target.name)}}
    }},confirmButton={TextButton(onClick={copyRecipe=null}){Text("取消")}})}
    TaskPage("交付文件与预设",close){
        Text("已收到的回复、研读结论可以在手机直接制作Word、Excel、分页PPT、Markdown和CSV，不需要电脑在线。",style=MaterialTheme.typography.bodyMedium)
        val latest=deliverySource(c)
        Button(enabled=latest!=null,onClick={source=latest}){Text("用当前模式最新回复制作文件")}
        ExpandableManagement("从已完成任务选结果","不重新执行任务，只使用保存的正文"){
            c.assistantTasks.filter{it.status=="completed"&&it.mode==c.mode&&it.result.isNotBlank()}.sortedByDescending{it.createdAt}.forEach{t->
                TextButton(onClick={source=ChatMessage(id=t.id+"-result",text=t.result,mine=false,mode=t.mode);preferred="bundle"}){Text(t.name+" · "+t.id.take(8))}
            }
        }
        if(recipeNotice.isNotBlank())Text(recipeNotice)
        Text("交付预设",style=MaterialTheme.typography.titleMedium)
        Text("预设只保存格式、合计和图表选项，不保存旧回复、用户数据或授权。聊天也可说：用交付预设：周报。")
        val presets=recipes.rows(owner)
        if(presets.isEmpty())Text("先打开一条回复的文件交付，选择格式并保存为预设。")
        presets.forEach{r->OutlinedCard(Modifier.fillMaxWidth()){Column(Modifier.padding(10.dp)){
            Text(r.name+" · "+r.formats.joinToString(" / "){deliveryFormats[it].orEmpty()})
            FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){TextButton(enabled=latest!=null,onClick={preferred="recipe:"+r.name;source=latest}){Text("应用到最新回复")};TextButton(onClick={copyRecipe=r}){Text("复制到其他会话")};TextButton(onClick={recipes.remove(owner,r.id);version++}){Text("删除预设")}}
        }}}
        HorizontalDivider();Text("本会话已制作文件",style=MaterialTheme.typography.titleMedium)
        OutlinedTextField(query,{query=it},label={Text("搜索标题或原消息编号")},modifier=Modifier.fillMaxWidth())
        val found=records.filter{query.isBlank()||it.title.contains(query,true)||it.messageId.contains(query,true)||it.id.contains(query,true)}
        if(found.isEmpty())Text("尚无交付文件。完成回复后，点回复上方⋯制作一组文件。")
        found.take(50).forEach{r->OutlinedCard(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp)){
            Text(r.title+" · "+modeLabel(r.mode));Text("${r.files.size}份 · "+java.text.SimpleDateFormat("MM-dd HH:mm",java.util.Locale.getDefault()).format(java.util.Date(r.created)),style=MaterialTheme.typography.bodySmall)
            TextButton(onClick={opening=r}){Text("查看文件／保存全部")}
        }}}
    }
}

@Composable internal fun rememberDeliveryList(owner:String?,revision:Int):List<LocalDelivery>{
    val context=LocalContext.current
    return key(owner){produceState(emptyList<LocalDelivery>(),owner,revision){
        value=withContext(Dispatchers.IO){owner?.let{localDeliveryStore(context).list(it)}.orEmpty()}
    }.value}
}
