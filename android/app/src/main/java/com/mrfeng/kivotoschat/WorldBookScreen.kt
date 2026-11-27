package com.mrfeng.kivotoschat

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
private fun WorldEntryEditor(initial:WorldEntry,busy:Boolean,notice:String,save:(WorldEntry)->Unit,close:()->Unit) {
    var e by remember(initial.id){mutableStateOf(initial)}
    var primary by remember(initial.id){mutableStateOf(initial.keys.joinToString("，"))}
    var secondary by remember(initial.id){mutableStateOf(initial.secondary.joinToString("，"))}
    var priority by remember(initial.id){mutableStateOf(initial.priority.toString())}
    var error by remember {mutableStateOf("")}
    AlertDialog(onDismissRequest={if(!busy)close()},title={Text("世界书条目")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
        OutlinedTextField(e.title,{e=e.copy(title=it.take(80))},modifier=Modifier.fillMaxWidth(),label={Text("条目名称")},singleLine=true,enabled=!busy)
        OutlinedTextField(e.content,{e=e.copy(content=it.take(2400))},modifier=Modifier.fillMaxWidth(),label={Text("角色或世界设定正文")},minLines=4,maxLines=8,enabled=!busy)
        OutlinedTextField(primary,{primary=it.take(250)},modifier=Modifier.fillMaxWidth(),label={Text("主关键词，用逗号分隔")},enabled=!busy)
        OutlinedTextField(secondary,{secondary=it.take(250)},modifier=Modifier.fillMaxWidth(),label={Text("次关键词，可选")},enabled=!busy)
        ToolExplanation("关键词匹配规则") {
            Text("主/次各最多6个、每个32字。主关键词任一命中；勾选次关键词后还需命中任一次关键词。无主关键词时用次关键词触发。",style=MaterialTheme.typography.bodySmall)
        }
        ToolToggle("常驻设定（仍受模式和预算限制）",e.constant,{e=e.copy(constant=it)},!busy,checkbox=true)
        ToolToggle("还要求命中次关键词",e.selective,{e=e.copy(selective=it)},!busy,checkbox=true)
        ToolToggle("关键词区分大小写",e.caseSensitive,{e=e.copy(caseSensitive=it)},!busy,checkbox=true)
        ToolToggle("启用此条目",e.enabled,{e=e.copy(enabled=it)},!busy,checkbox=true)
        OutlinedTextField(priority,{priority=it},modifier=Modifier.fillMaxWidth(),label={Text("优先级0–1000，数字大优先")},singleLine=true,enabled=!busy)
        Row(Modifier.horizontalScroll(rememberScrollState())){listOf("both" to "两种模式","dialogue" to "只用于对话","story" to "只用于剧情").forEach {(key,label)->FilterChip(selected=e.scope==key,onClick={e=e.copy(scope=key)},enabled=!busy,label={Text(label)})}}
        Text("设定只作参考，不自动修改剧情位置、创建约定或执行任务。",style=MaterialTheme.typography.bodySmall)
        if(e.source=="card")Text("此条目来自角色卡；换卡后会暂停匹配，需从新卡重新导入。",style=MaterialTheme.typography.bodySmall)
        if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
        if(notice.isNotBlank())Text(notice)
    }},confirmButton={TextButton(enabled=!busy,onClick={try{
        fun split(s:String)=s.split(',','，','、','\n').map {it.trim()}.filter {it.isNotBlank()}.distinct()
        val value=e.copy(title=e.title.trim(),content=e.content.trim(),keys=split(primary),secondary=split(secondary),priority=priority.toInt());validateWorldEntry(value);save(value)
    }catch(ex:Exception){error=if(ex is NumberFormatException)"优先级请填写整数。" else ex.message.orEmpty()}}){Text("保存条目并同步")}},dismissButton={TextButton(enabled=!busy,onClick=close){Text("取消")}})
}

@Composable
internal fun WorldBookDialog(vm:ChatViewModel,owner:String,close:()->Unit) {
    val c=vm.conversations.firstOrNull {it.id==owner}
    if(c==null){TaskPage("世界书",close){Text("来源会话已不存在。")};return}
    var enabled by remember(owner,c.worldBook.enabled){mutableStateOf(c.worldBook.enabled)}
    var budget by remember(owner,c.worldBook.budget){mutableStateOf(c.worldBook.budget)}
    var scan by remember(owner,c.worldBook.scanMessages){mutableStateOf(c.worldBook.scanMessages)}
    var query by remember(owner){mutableStateOf(worldBookQuery(c))}
    var mode by remember(owner){mutableStateOf(c.mode)}
    var search by remember(owner){mutableStateOf("")}
    var preview by remember(owner){mutableStateOf(false)}
    var manage by rememberSaveable(owner){mutableStateOf(false)}
    var editing by remember {mutableStateOf<WorldEntry?>(null)}
    var expectedEntry by remember {mutableStateOf<WorldEntry?>(null)}
    var delete by remember {mutableStateOf<WorldEntry?>(null)}
    val imported=vm.worldImportPlans[owner]
    var export by remember {mutableStateOf(false)}
    val notice=vm.worldBookNotices[owner].orEmpty()
    fun report(message:String)=vm.reportWorldBook(owner,message)
    var page by rememberSaveable(owner,search){mutableIntStateOf(0)}
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->if(uri!=null)vm.inspectWorldBook(owner,uri,false){_,msg->report(msg)} else report("已取消选择文件，世界书未修改。")}
    val writer=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")){uri->if(uri!=null)vm.exportWorldBook(owner,uri){report(it)}}
    val draft=c.copy(mode=mode,worldBook=c.worldBook.copy(enabled=enabled,budget=budget,scanMessages=scan))
    val shared=sharedWorldEntries(c)
    var showShared by rememberSaveable(owner){mutableStateOf(false)}
    var sharedPage by remember(owner){mutableIntStateOf(0)}
    val result=matchWorldBook(draft,query)
    val back: () -> Unit = {
        when {
            export -> export = false
            imported != null -> if(!vm.busy) vm.dismissWorldImport(owner)
            delete != null -> delete = null
            editing != null -> if(!vm.busy) { editing = null; expectedEntry = null }
            preview -> preview = false
            manage -> manage = false
            page != 0 -> page = 0
            search.isNotEmpty() -> search = ""
            !vm.busy -> close()
            else -> Unit
        }
    }
    TaskPage("${c.name} · 世界书与角色资料",back) {
        Card(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
            Text("本机已保存 ${c.worldBook.entries.size}/400 条 · ${if(c.worldBook.enabled)"世界书已开启" else "世界书未开启"}",style=MaterialTheme.typography.titleMedium)
            Text("本世界线共享 "+shared.size+" 条 · 本会话专属 "+c.worldBook.entries.size+" 条",style=MaterialTheme.typography.bodyMedium)
            if(shared.isNotEmpty())TextButton(onClick={showShared=!showShared}){Text(if(showShared)"收起共享条目" else "查看共享条目")}
            if(showShared){
                shared.sortedByDescending{it.priority}.drop(sharedPage*8).take(8).forEach{e->Text(e.title+" · "+when{!e.enabled->"条目已停用";!enabled->"已启用 · 本会话暂停引用";e.constant->"常驻引用";else->"按关键词引用"})}
                FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){TextButton(enabled=sharedPage>0,onClick={sharedPage--}){Text("上一页")};TextButton(enabled=(sharedPage+1)*8<shared.size,onClick={sharedPage++}){Text("下一页")}}
            }
            if(notice.isNotBlank())Text(notice)
            if(imported!=null)Text("有一份读取结果待查看/确认，尚未等同于导入成功。")
            if(c.worldBook.entries.isEmpty()&&shared.isEmpty())Text("可导入世界书 JSON，或从角色卡读取条目。")
        }}
        OutlinedButton(onClick={manage=!manage}){Text(if(manage)"收起设置与管理" else "设置与管理")}
        if(manage) {
            ToolSection("世界书设置") {
                ToolExplanation("生效范围与保存说明") {
                    Text("容量上限256KB；导入先预览，点确认后才保存。服务器同步失败不影响已经保存到本机的条目。")
                    Text("设定按需参与普通回复、本机主动消息，以及同步后的服务器主动消息。不额外调用模型；会增加请求输入字符。可以分别调整总开关和各条目的引用条件。")
                    Text("两种模式共享同一份条目，但各条可限定适用模式；主动消息按它的投递模式匹配。更换卡后原卡来源条目会暂停，手动和文件导入条目保留。",style=MaterialTheme.typography.bodySmall)
                }
                ToolToggle("本会话启用世界书",enabled,{enabled=it},!vm.busy)
                Text("总开关、预算和扫描范围需点保存后生效；条目编辑单独保存并同步。",style=MaterialTheme.typography.bodySmall)
                Text("每轮资料预算（字符，非Token；最多选16条）")
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {listOf(1000,2400,4000).forEach {n->FilterChip(selected=budget==n,onClick={budget=n},enabled=!vm.busy,label={Text(n.toString())})}}
                Text("扫描最近几条已发送用户消息（合计取末尾3000字）")
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {listOf(2,4,8).forEach {n->FilterChip(selected=scan==n,onClick={scan=n},enabled=!vm.busy,label={Text("$n 条")})}}
                Button(enabled=!vm.busy,onClick={vm.saveWorldBookSettings(owner,enabled,budget,scan){_,msg->report(msg)}}){Text("保存设置并同步")}
            }
            ToolSection("条目管理", "新增、读取和导出本会话的设定") {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                    OutlinedButton(enabled=!vm.busy && c.worldBook.entries.size<MAX_WORLD_BOOK_ENTRIES,onClick={report("");expectedEntry=null;editing=WorldEntry(title="",content="")}){Text("新增条目")}
                    OutlinedButton(enabled=!vm.busy && c.sourceCardJson.isNotBlank(),onClick={vm.inspectWorldBook(owner,null,true){_,msg->report(msg)}}){Text("从当前角色卡读取")}
                }
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    OutlinedButton(enabled=!vm.busy,onClick={picker.launch(arrayOf("*/*"))}){Text("导入世界书JSON")}
                    OutlinedButton(enabled=c.worldBook.entries.isNotEmpty(),onClick={vm.shareWorldBook(owner)}){Text("共享本书到当前世界线")}
                    OutlinedButton(enabled=!vm.busy && c.worldBook.entries.isNotEmpty(),onClick={export=true}){Text("导出世界书")}
                }
                ToolExplanation("导入兼容范围") {
                    Text("支持基础关键词、次关键词、常驻、优先级、大小写和模式范围。正则、概率等高级触发不执行；不支持的条目会在导入预览中列出。原卡字段仍保留。",style=MaterialTheme.typography.bodySmall)
                }
            }
        }
        OutlinedButton(onClick={preview=!preview}){Text(if(preview)"收起命中预览" else "预览匹配（不调用模型）")}
        if(preview) {
            ToolSection("命中预览") {
                Text("预览使用上方表单设置，保存后才影响真实请求。")
                OutlinedTextField(query,{query=it.takeLast(3000)},Modifier.fillMaxWidth(),label={Text("模拟用户话题")},minLines=2,maxLines=4)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {listOf("dialogue" to "对话","story" to "剧情").forEach {(key,label)->FilterChip(selected=mode==key,onClick={mode=key},label={Text(label)})}}
                Text("预计选中${result.selected.size}条，资料标题＋正文${result.characters}/$budget 字符；固定资料说明另计。")
                result.selected.forEach {e->OutlinedCard(Modifier.fillMaxWidth()){Column(Modifier.padding(10.dp)){Text(e.title);Text(worldEntryBlock(draft,e));Text(result.reasons[e.id].orEmpty(),style=MaterialTheme.typography.bodySmall)}}}
            }
        }
        ToolSection("已保存条目", "已启用 ${c.worldBook.entries.count {it.enabled}} 条") {
            OutlinedTextField(search,{search=it.take(80)},Modifier.fillMaxWidth(),label={Text("搜索名称或正文")},singleLine=true)
            ToolExplanation("编辑与导出说明") {
                Text("已保存${c.worldBook.entries.size}/400条，已启用${c.worldBook.entries.count {it.enabled}}条。编辑内容独立保存；角色卡导出仍保留原卡世界书，编辑后的资料请用这里的导出。")
            }
        }
        val filtered=c.worldBook.entries.filter {it.title.contains(search,true) || it.content.contains(search,true)}.sortedByDescending {it.priority}
        val pages=((filtered.size+19)/20).coerceAtLeast(1);val currentPage=page.coerceIn(0,pages-1)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {TextButton(enabled=currentPage>0,onClick={page=currentPage-1}){Text("上一页")};Text("${currentPage+1}/$pages 页 · 找到${filtered.size}条",Modifier.padding(top=12.dp));TextButton(enabled=currentPage<pages-1,onClick={page=currentPage+1}){Text("下一页")}}
        filtered.drop(currentPage*20).take(20).forEach {e->OutlinedCard(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
            Text(e.title,style=MaterialTheme.typography.titleSmall);Text("${if(e.constant)"常驻" else "关键词"} · 优先级${e.priority} · ${when(e.scope){"dialogue"->"对话";"story"->"剧情";else->"两种模式"}}")
            Text(e.content.take(160));Text(result.reasons[e.id].orEmpty(),style=MaterialTheme.typography.bodySmall)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                TextButton(enabled=!vm.busy,onClick={report("");expectedEntry=e;editing=e}){Text("编辑全文")}
                TextButton(enabled=!vm.busy,onClick={vm.saveWorldEntry(owner,e.copy(enabled=!e.enabled),e){_,msg->report(msg)}}){Text(if(e.enabled)"暂停" else "启用")}
                TextButton(enabled=!vm.busy,onClick={delete=e}){Text("删除")}
            }
        }}}
        if(notice.isNotBlank())Text(notice)
    }
    editing?.let {e->WorldEntryEditor(e,vm.busy,notice,{value->vm.saveWorldEntry(owner,value,expectedEntry){ok,msg->report(msg);if(ok)editing=null}}){editing=null}}
    delete?.let {e->AlertDialog(onDismissRequest={delete=null},title={Text("删除${e.title}？")},text={Text("删除本会话保存的条目，原角色卡JSON不变。")},confirmButton={TextButton(enabled=!vm.busy,onClick={vm.deleteWorldEntry(owner,e){ok,msg->report(msg);if(ok)delete=null}}){Text("确认删除")}},dismissButton={TextButton(onClick={delete=null}){Text("取消")}})}
    imported?.let {plan->AlertDialog(onDismissRequest={if(!vm.busy)vm.dismissWorldImport(owner)},title={Text("世界书导入预览")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)){
        Text("加入${plan.added}条、跳过相同内容${plan.skipped}条，另有${plan.warnings.size}条不支持。读取角色卡会替换旧卡来源条目，手动和文件来源条目保留；世界书总开关保持不变。")
        plan.merged.entries.filter {it.id !in plan.base.entries.map {e->e.id}}.take(12).forEach {Text(it.title+"："+it.content.take(120))}
        if(plan.added>12)Text("另有${plan.added-12}条，确认后可搜索和分页查看全文。")
        plan.warnings.take(30).forEach {Text(it)}
        if(plan.warnings.size>30)Text("这里只列前30条原因，其余${plan.warnings.size-30}条同样未导入。")
        if(notice.isNotBlank())Text(notice)
    }},confirmButton={TextButton(enabled=!vm.busy && plan.merged!=plan.base,onClick={vm.commitWorldImport(owner,plan){_,msg->report(msg)}}){Text("确认导入${plan.added}条")}},dismissButton={TextButton(enabled=!vm.busy,onClick={vm.dismissWorldImport(owner)}){Text("取消")}})}
    if(export)AlertDialog(onDismissRequest={export=false},title={Text("导出本会话世界书")},text={Text("导出保存的设定正文和触发规则，不含聊天、长期记忆或连接配置。分享前请检查资料中的个人信息。")},confirmButton={TextButton(enabled=!vm.busy,onClick={export=false;writer.launch("kivotos-worldbook.json")}){Text("选择保存位置")}},dismissButton={TextButton(onClick={export=false}){Text("取消")}})
}
