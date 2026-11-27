package com.mrfeng.kivotoschat

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
private fun LibraryText(value:String) {
    var expanded by remember(value){mutableStateOf(false)}
    Text(if(value.isBlank())"（空，应用时会清空此项）" else if(expanded)value else value.take(400))
    if(value.length>400)TextButton(onClick={expanded=!expanded}){Text(if(expanded)"收起全文" else "展开全文（${value.length}字）")}
}

@Composable
private fun TemplateEditor(initial:RoleTemplate,busy:Boolean,notice:String,save:(RoleTemplate)->Unit,close:()->Unit) {
    var t by remember(initial.id){mutableStateOf(initial)}
    var error by remember {mutableStateOf("")}
    fun p(value:RolePreferences){t=t.copy(preferences=value)}
    AlertDialog(onDismissRequest={if(!busy)close()},title={Text("编辑角色模板")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
        OutlinedTextField(t.title,{t=t.copy(title=it.take(60))},modifier=Modifier.fillMaxWidth(),label={Text("模板名称")},singleLine=true,enabled=!busy)
        OutlinedTextField(t.name,{t=t.copy(name=it.take(100))},modifier=Modifier.fillMaxWidth(),label={Text("模板中的角色名称")},singleLine=true,enabled=!busy)
        OutlinedTextField(t.persona,{t=t.copy(persona=it.take(30000))},modifier=Modifier.fillMaxWidth(),label={Text("角色设定")},minLines=3,maxLines=6,enabled=!busy)
        OutlinedTextField(t.greeting,{t=t.copy(greeting=it.take(8000))},modifier=Modifier.fillMaxWidth(),label={Text("开场白配置")},minLines=2,maxLines=4,enabled=!busy)
        Text("以下是模板保存的相处偏好，套用到已有角色时还可逐项选择。")
        OutlinedTextField(t.preferences.address,{p(t.preferences.copy(address=it.take(24)))},modifier=Modifier.fillMaxWidth(),label={Text("对你的称呼")},singleLine=true,enabled=!busy)
        OutlinedTextField(t.preferences.relationship,{p(t.preferences.copy(relationship=it.take(400)))},modifier=Modifier.fillMaxWidth(),label={Text("相处约定")},minLines=2,enabled=!busy)
        OutlinedTextField(t.preferences.style,{p(t.preferences.copy(style=it.take(400)))},modifier=Modifier.fillMaxWidth(),label={Text("说话风格")},minLines=2,enabled=!busy)
        OutlinedTextField(t.preferences.examples,{p(t.preferences.copy(examples=it.take(1200)))},modifier=Modifier.fillMaxWidth(),label={Text("说话示例")},minLines=2,maxLines=5,enabled=!busy)
        Row(Modifier.horizontalScroll(rememberScrollState())){listOf("short" to "简短","natural" to "自然","detailed" to "适当展开").forEach {(key,label)->FilterChip(selected=t.preferences.replyLength==key,onClick={p(t.preferences.copy(replyLength=key))},enabled=!busy,label={Text(label)})}}
        Row(Modifier.horizontalScroll(rememberScrollState())){listOf("all" to "共用记忆","current" to "按模式筛选").forEach {(key,label)->FilterChip(selected=t.preferences.memoryScope==key,onClick={p(t.preferences.copy(memoryScope=key))},enabled=!busy,label={Text(label)})}}
        Text("只保存模板，不会立即改变任何会话或发送消息。示例仅用于表达风格。",style=MaterialTheme.typography.bodySmall)
        if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
        if(notice.isNotBlank())Text(notice)
    }},confirmButton={TextButton(enabled=!busy,onClick={try{val next=t.copy(title=t.title.trim(),name=t.name.trim());validateRoleTemplate(next);save(next)}catch(e:IllegalArgumentException){error=e.message.orEmpty()}}){Text("保存模板")}},dismissButton={TextButton(enabled=!busy,onClick=close){Text("取消")}})
}

@Composable
private fun ExampleEditor(initial:RoleExample,busy:Boolean,notice:String,save:(RoleExample)->Unit,close:()->Unit) {
    var title by remember(initial.id){mutableStateOf(initial.title)};var text by remember(initial.id){mutableStateOf(initial.text)}
    var error by remember {mutableStateOf("")}
    AlertDialog(onDismissRequest={if(!busy)close()},title={Text("编辑语气示例")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
        OutlinedTextField(title,{title=it.take(60)},modifier=Modifier.fillMaxWidth(),label={Text("示例名称")},singleLine=true,enabled=!busy)
        OutlinedTextField(text,{text=it.take(1200)},modifier=Modifier.fillMaxWidth(),label={Text("说话示例")},supportingText={Text("${text.length}/1200字。可写一小段用户／角色示例，只学习语气，不记成真实经历。")},minLines=4,maxLines=8,enabled=!busy)
        if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
        if(notice.isNotBlank())Text(notice)
    }},confirmButton={TextButton(enabled=!busy,onClick={try{val next=initial.copy(title=title.trim(),text=text.trim());validateRoleExample(next);save(next)}catch(e:IllegalArgumentException){error=e.message.orEmpty()}}){Text("保存示例")}},dismissButton={TextButton(enabled=!busy,onClick=close){Text("取消")}})
}

@Composable
internal fun RoleLibraryDialog(vm:ChatViewModel,owner:String,dismiss:()->Unit,onCreated:()->Unit=dismiss) {
    val current=vm.conversations.firstOrNull {it.id==owner}
    var tab by remember {mutableStateOf("templates")};var query by remember {mutableStateOf("")}
    var notice by remember {mutableStateOf("")}
    var editingTemplate by remember {mutableStateOf<RoleTemplate?>(null)}
    var originalTemplate by remember {mutableStateOf<RoleTemplate?>(null)}
    var editingExample by remember {mutableStateOf<RoleExample?>(null)}
    var originalExample by remember {mutableStateOf<RoleExample?>(null)}
    var selectedTemplate by remember {mutableStateOf<Pair<RoleTemplate,Conversation>?>(null)}
    var selectedExample by remember {mutableStateOf<Pair<RoleExample,Conversation>?>(null)}
    var newRole by remember {mutableStateOf<RoleTemplate?>(null)}
    var deleteTemplate by remember {mutableStateOf<RoleTemplate?>(null)}
    var deleteExample by remember {mutableStateOf<RoleExample?>(null)}
    var pendingImport by remember {mutableStateOf<RoleLibraryImport?>(null)}
    var exportConfirm by remember {mutableStateOf(false)}
    val importFile=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->if(uri!=null)vm.inspectRoleLibrary(uri){plan,msg->pendingImport=plan;notice=msg}}
    val exportFile=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")){uri->if(uri!=null)vm.exportRoleLibrary(uri){notice=it}}
    fun completed(ok:Boolean,message:String,close:()->Unit){notice=message;if(ok)close()}
    TaskPage("角色模板与语气示例库",{if(!vm.busy)dismiss()}) {
        Text("保存在本机，与会话分开。套用前核对字段；新角色只复制设定与偏好，不继承聊天、记忆、任务、连接或电脑权限。")
        if(current!=null)Text("当前会话：${current.name}")
        if(vm.roleLibraryError.isNotBlank())Text(vm.roleLibraryError,color=MaterialTheme.colorScheme.error)
        if(!vm.roleLibraryReady) {
            Text("模板库尚未就绪，原文件保留；不影响现有聊天。")
            OutlinedButton(enabled=!vm.busy,onClick={vm.reloadRoleLibrary {notice=it}}){Text("重新读取模板库")}
        }
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            FilterChip(selected=tab=="templates",onClick={tab="templates"},label={Text("角色模板 ${vm.roleLibrary.templates.size}/30")})
            FilterChip(selected=tab=="examples",onClick={tab="examples"},label={Text("语气示例 ${vm.roleLibrary.examples.size}/100")})
        }
        OutlinedTextField(query,{query=it.take(100)},label={Text("按名称查找")},singleLine=true,modifier=Modifier.fillMaxWidth())
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            OutlinedButton(enabled=!vm.busy && vm.roleLibraryReady,onClick={importFile.launch(arrayOf("application/json","text/plain","application/octet-stream"))}){Text("导入库")}
            OutlinedButton(enabled=!vm.busy && vm.roleLibraryReady,onClick={exportConfirm=true}){Text("导出库")}
        }
        if(tab=="templates") {
            Button(enabled=!vm.busy && vm.roleLibraryReady && current!=null && current.members.isEmpty() && vm.roleLibrary.templates.size<30,onClick={
                current?.let {originalTemplate=null;editingTemplate=templateFromRole(it,(it.name+"的模板").take(60))}
            }){Text("把当前已保存设置存为模板")}
            Text("默认只勾选风格、已有示例和回复长度；名称、角色设定、称呼等需另行勾选。",style=MaterialTheme.typography.bodySmall)
            val rows=vm.roleLibrary.templates.filter {it.title.contains(query,true) || it.name.contains(query,true)}.sortedByDescending {it.updatedAt}
            if(rows.isEmpty())Text("还没有匹配模板。可从当前角色保存一份，随后编辑或复用。")
            rows.forEach {t->OutlinedCard(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                Text(t.title,style=MaterialTheme.typography.titleSmall);Text("角色：${t.name} · 风格：${t.preferences.style.take(80).ifBlank {"沿用设定"}}")
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    TextButton(enabled=!vm.busy && current!=null,onClick={current?.let {selectedTemplate=t to it}}){Text("选字段并套用")}
                    TextButton(enabled=!vm.busy,onClick={newRole=t}){Text("新建角色")}
                    TextButton(enabled=!vm.busy,onClick={originalTemplate=t;editingTemplate=t}){Text("编辑")}
                    TextButton(enabled=!vm.busy,onClick={deleteTemplate=t}){Text("删除")}
                }
            }}}
        } else {
            OutlinedButton(enabled=!vm.busy && vm.roleLibraryReady,onClick={
                try {
                    pendingImport=planRoleLibraryImport(vm.roleLibrary,RoleLibrary(examples=starterRoleExamples))
                    notice="入门示例只供选用，确认后加入库，不会直接应用到角色。"
                } catch(e:IllegalArgumentException){notice=e.message ?: "示例库容量不足，请先整理。"}
            }){Text("预览并加入3条入门示例")}
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                Button(enabled=!vm.busy && vm.roleLibraryReady && vm.roleLibrary.examples.size<100,onClick={originalExample=null;editingExample=RoleExample(title="",text="")}){Text("新增示例")}
                TextButton(enabled=!vm.busy && vm.roleLibraryReady && !current?.rolePreferences?.examples.isNullOrBlank() && vm.roleLibrary.examples.size<100,onClick={
                    current?.let {originalExample=null;editingExample=RoleExample(title=(it.name+"的语气").take(60),text=it.rolePreferences.examples)}
                }){Text("收录当前已保存示例")}
            }
            val rows=vm.roleLibrary.examples.filter {it.title.contains(query,true)}.sortedByDescending {it.updatedAt}
            if(rows.isEmpty())Text("还没有匹配示例。可以写一段喜欢的语气，再手动给角色使用。")
            rows.forEach {e->OutlinedCard(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                Text(e.title,style=MaterialTheme.typography.titleSmall);LibraryText(e.text)
                FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){TextButton(enabled=!vm.busy && current!=null,onClick={current?.let {selectedExample=e to it}}){Text("给当前角色使用")}
                    TextButton(enabled=!vm.busy,onClick={originalExample=e;editingExample=e}){Text("编辑")}
                    TextButton(enabled=!vm.busy,onClick={deleteExample=e}){Text("删除")}
                }
            }}}
        }
        if(notice.isNotBlank())Text(notice)
    }
    editingTemplate?.let {t->TemplateEditor(t,vm.busy,notice,{value->vm.saveRoleTemplate(value,originalTemplate){ok,msg->completed(ok,msg){editingTemplate=null}}}){editingTemplate=null}}
    editingExample?.let {e->ExampleEditor(e,vm.busy,notice,{value->vm.saveRoleExample(value,originalExample){ok,msg->completed(ok,msg){editingExample=null}}}){editingExample=null}}
    selectedTemplate?.let {(t,source)->
        var fields by remember(t.id,source.id){mutableStateOf(defaultTemplateFields(t))}
        AlertDialog(onDismissRequest={if(!vm.busy)selectedTemplate=null},title={Text("套用“${t.title}”到${source.name}")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text("只替换勾选字段，已发送消息和开场白不会重发。空字段也会清空对应配置，请核对。")
            roleTemplateFields.forEach {(key,label)->
                val available=source.members.isEmpty() || key !in setOf("name","persona","greeting")
                Row {Checkbox(checked=key in fields,enabled=!vm.busy && available,onCheckedChange={fields=if(it)fields+key else fields-key});Text(label,Modifier.padding(top=12.dp))}
                if(key in fields){val after=applyRoleTemplate(source,t,fields);Text("原值：",style=MaterialTheme.typography.labelMedium);LibraryText(roleTemplateFieldValue(source,key));Text("新值：",style=MaterialTheme.typography.labelMedium);LibraryText(roleTemplateFieldValue(after,key))}
            }
            if(notice.isNotBlank())Text(notice)
        }},confirmButton={TextButton(enabled=!vm.busy && fields.isNotEmpty(),onClick={vm.applyRoleTemplate(source.id,roleConfiguration(source),t,fields){ok,msg->completed(ok,msg){selectedTemplate=null}}}){Text("确认应用并同步")}},dismissButton={TextButton(enabled=!vm.busy,onClick={selectedTemplate=null}){Text("取消")}})
    }
    selectedExample?.let {(e,source)->
        var append by remember(e.id,source.id){mutableStateOf(false)}
        val preview=runCatching {withRoleExample(source,e,append)}
        AlertDialog(onDismissRequest={if(!vm.busy)selectedExample=null},title={Text("给${source.name}使用语气示例")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Row {Switch(checked=append,enabled=!vm.busy,onCheckedChange={append=it});Text(if(append)"追加到现有示例" else "替换现有示例",Modifier.padding(top=12.dp))}
            Text("原示例：");LibraryText(source.rolePreferences.examples)
            Text("应用后：");preview.getOrNull()?.let {LibraryText(it.rolePreferences.examples)}
            preview.exceptionOrNull()?.let {Text(it.message.orEmpty(),color=MaterialTheme.colorScheme.error)}
            Text("只改变相处设置中的示例，最多1200字，不会作为真实聊天或长期记忆保存。")
            if(notice.isNotBlank())Text(notice)
        }},confirmButton={TextButton(enabled=!vm.busy && preview.isSuccess,onClick={vm.applyRoleExample(source.id,roleConfiguration(source),e,append){ok,msg->completed(ok,msg){selectedExample=null}}}){Text("确认使用并同步")}},dismissButton={TextButton(enabled=!vm.busy,onClick={selectedExample=null}){Text("取消")}})
    }
    newRole?.let {t->AlertDialog(onDismissRequest={if(!vm.busy)newRole=null},title={Text("从模板新建${t.name}")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
        Text("新建独立角色。电脑能力、快速识别和主动联系均不自动开启，原角色不改变。")
        Text("角色设定：");LibraryText(t.persona);Text("开场白：");LibraryText(t.greeting)
        val previewRole=newRoleFromTemplate(t)
        roleTemplateFields.filter {it.first !in setOf("name","persona","greeting")}.forEach {(key,label)->Text(label+"：",style=MaterialTheme.typography.labelMedium);LibraryText(roleTemplateFieldValue(previewRole,key))}
        if(notice.isNotBlank())Text(notice)
    }},confirmButton={TextButton(enabled=!vm.busy,onClick={vm.createRoleFromTemplate(t){ok,msg->notice=msg;if(ok){newRole=null;onCreated()}}}){Text("创建并打开")}},dismissButton={TextButton(enabled=!vm.busy,onClick={newRole=null}){Text("取消")}})}
    deleteTemplate?.let {t->AlertDialog(onDismissRequest={deleteTemplate=null},title={Text("删除模板“${t.title}”？")},text={Text("已套用的角色保持当前设置，只删除这份库记录。")},confirmButton={TextButton(enabled=!vm.busy,onClick={vm.deleteRoleTemplate(t){ok,msg->completed(ok,msg){deleteTemplate=null}}}){Text("删除模板")}},dismissButton={TextButton(onClick={deleteTemplate=null}){Text("取消")}})}
    deleteExample?.let {e->AlertDialog(onDismissRequest={deleteExample=null},title={Text("删除示例“${e.title}”？")},text={Text("已应用到角色的示例保持原样，只删除库记录。")},confirmButton={TextButton(enabled=!vm.busy,onClick={vm.deleteRoleExample(e){ok,msg->completed(ok,msg){deleteExample=null}}}){Text("删除示例")}},dismissButton={TextButton(onClick={deleteExample=null}){Text("取消")}})}
    pendingImport?.let {plan->AlertDialog(onDismissRequest={if(!vm.busy)pendingImport=null},title={Text("确认导入模板库")},text={Column(Modifier.verticalScroll(rememberScrollState())){
        Text("新增模板${plan.addedTemplates}份、示例${plan.addedExamples}条；跳过相同内容${plan.skipped}项。同名不同内容会另存，不覆盖现有记录。导入后不会自动应用到角色。")
        plan.merged.templates.filter {t->plan.base.templates.none {it.id==t.id}}.forEach {Text("模板：${it.title}（${it.name}）")}
        plan.merged.examples.filter {e->plan.base.examples.none {it.id==e.id}}.forEach {Text("示例：${it.title}")}
        if(notice.isNotBlank())Text(notice)
    }},confirmButton={TextButton(enabled=!vm.busy,onClick={vm.commitRoleLibraryImport(plan){ok,msg->completed(ok,msg){pendingImport=null}}}){Text("确认加入库")}},dismissButton={TextButton(enabled=!vm.busy,onClick={pendingImport=null}){Text("取消")}})}
    if(exportConfirm)AlertDialog(onDismissRequest={exportConfirm=false},title={Text("导出模板与语气示例库")},text={Text("文件包含库中角色设定、相处偏好和示例，可能有个人称呼。聊天、记忆、任务与连接凭据不包含在内；这份库需单独备份。")},confirmButton={TextButton(enabled=!vm.busy,onClick={exportConfirm=false;exportFile.launch("kivotos-role-library.json")}){Text("选择保存位置")}},dismissButton={TextButton(onClick={exportConfirm=false}){Text("取消")}})
}
