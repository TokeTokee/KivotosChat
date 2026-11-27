package com.mrfeng.kivotoschat

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
private fun KnowledgeDocEditor(vm:ChatViewModel,owner:String,initial:KnowledgeDoc,expected:KnowledgeDoc?,close:()->Unit) {
    var title by remember(initial.id){mutableStateOf(initial.title)}
    var text by remember(initial.id){mutableStateOf(initial.text)}
    var scope by remember(initial.id){mutableStateOf(initial.scope)}
    var enabled by remember(initial.id){mutableStateOf(initial.enabled)}
    var notice by remember {mutableStateOf("")}
    AlertDialog(onDismissRequest={if(!vm.busy)close()},title={Text(if(expected==null)"新增笔记" else "资料全文与设置")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
        OutlinedTextField(title,{title=it.take(80)},label={Text("资料名称")},singleLine=true,enabled=!vm.busy,modifier=Modifier.fillMaxWidth())
        OutlinedTextField(text,{text=it.take(120000)},label={Text("纯文本正文（${text.length}/120000字）")},minLines=5,maxLines=10,enabled=!vm.busy,modifier=Modifier.fillMaxWidth())
        ToolToggle("本会话允许检索这份资料",enabled,{enabled=it},!vm.busy,checkbox=true)
        Row(Modifier.horizontalScroll(rememberScrollState())){listOf("both" to "两种模式","dialogue" to "只用于对话","story" to "只用于剧情").forEach {(key,label)->FilterChip(selected=scope==key,onClick={scope=key},enabled=!vm.busy,label={Text(label)})}}
        Text("来源：${initial.sourceName}。内容可编辑，段落和行号以应用中保存的文本为准。资料仅作参考，不会变成长久记忆或自动修改角色卡。")
        if(notice.isNotBlank())Text(notice)
    }},confirmButton={TextButton(enabled=!vm.busy,onClick={vm.saveKnowledgeDoc(owner,initial.copy(title=title,text=text,scope=scope,enabled=enabled),expected){ok,msg->notice=msg;if(ok)close()}}){Text("保存资料")}},dismissButton={TextButton(enabled=!vm.busy,onClick=close){Text("取消")}})
}

@Composable
internal fun KnowledgeSourcesDialog(book:KnowledgeBook,citations:List<KnowledgeCitation>,close:()->Unit) {
    TaskPage("本轮参考资料",close) {
        Text("这里记录应用在这一轮提供给模型的片段来源，不表示回复中的每句话都已经核验。修改或删除资料不会改写已有聊天。")
        citations.forEachIndexed {i,c->OutlinedCard(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text("资料${i+1} · ${c.title}",style=MaterialTheme.typography.titleMedium)
            Text("第${c.index+1}段 · 保存时行${c.startLine}–${c.endLine}")
            val chunk=resolveKnowledgeCitation(book,c)
            if(chunk==null)Text("原资料已修改或删除，当前无法还原当时的正文；以上保留当时的来源信息。",color=MaterialTheme.colorScheme.error)
            else SelectionContainer {Text(chunk.text)}
        }}}
    }
}

@Composable
internal fun KnowledgeBookDialog(vm:ChatViewModel,owner:String,close:()->Unit) {
    val c=vm.conversations.firstOrNull {it.id==owner}
    if(c==null){TaskPage("聊天资料库",close){Text("会话正在载入或已不存在。")};return}
    var enabled by remember(owner,c.knowledgeBook.enabled){mutableStateOf(c.knowledgeBook.enabled)}
    var budget by remember(owner,c.knowledgeBook.budget){mutableStateOf(c.knowledgeBook.budget)}
    var mode by rememberSaveable(owner){mutableStateOf(c.mode)}
    var query by rememberSaveable(owner){mutableStateOf(knowledgeQuery(c))}
    var filter by rememberSaveable(owner){mutableStateOf("")}
    var page by rememberSaveable(owner,filter){mutableIntStateOf(0)}
    var previewKey by rememberSaveable(owner){mutableStateOf("")}
    var preview by rememberSaveable(owner){mutableStateOf(false)}
    var manage by rememberSaveable(owner){mutableStateOf(false)}
    var editing by remember {mutableStateOf<Pair<KnowledgeDoc,KnowledgeDoc?>?>(null)}
    var deleting by remember {mutableStateOf<KnowledgeDoc?>(null)}
    var export by remember {mutableStateOf(false)}
    var sources by remember {mutableStateOf<List<KnowledgeCitation>?>(null)}
    val plan=vm.knowledgeImports[owner]
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->if(uri!=null)vm.readKnowledgeFile(owner,uri) else vm.reportKnowledge(owner,"已取消选择，资料未修改。")}
    val writer=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")){uri->if(uri!=null)vm.exportKnowledge(owner,uri) else vm.reportKnowledge(owner,"已取消导出。")}
    val back: () -> Unit = {
        when {
            export -> export = false
            plan != null -> if(!vm.busy) vm.dismissKnowledgeImport(owner)
            deleting != null -> if(!vm.busy) deleting = null
            sources != null -> sources = null
            editing != null -> if(!vm.busy) editing = null
            preview -> preview = false
            manage -> manage = false
            page != 0 -> page = 0
            filter.isNotEmpty() -> filter = ""
            !vm.busy -> close()
            else -> Unit
        }
    }
    TaskPage("${c.name} · 聊天资料库",back) {
        Card(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
            Text("已保存${c.knowledgeBook.documents.size}/30份 · ${if(c.knowledgeBook.enabled)"已开启" else "未开启"}",style=MaterialTheme.typography.titleMedium)
            Text("按话题查阅笔记与文本资料。",style=MaterialTheme.typography.bodyMedium)
            vm.knowledgeNotices[owner]?.takeIf {it.isNotBlank()}?.let {Text(it)}
        }}
        OutlinedButton(onClick={manage=!manage}){Text(if(manage)"收起设置与管理" else "设置与管理")}
        if(manage) {
            ToolSection("资料库设置") {
                ToolExplanation("使用范围与容量") {
                    Text("本会话独立保存；最多2MB，单份正文最多12万字。完整聊天备份会携带资料。")
                    Text("导入笔记、说明和文本资料，角色按话题检索并说明资料名称。世界书管理设定，这里用于查资料；不会自动写成你们的共同经历。")
                    Text("仅用于普通手机回复和本机主动消息。导入和预览不调用模型；真实回复只把命中的片段发给当前聊天API，增加相应输入长度。服务器主动消息可在下方单独授权；默认不上传。",style=MaterialTheme.typography.bodySmall)
                }
                ToolToggle("本会话启用资料库",enabled,{enabled=it},!vm.busy)
                Text("每轮资料预算（字符，含标题与来源信息；最多4段，同一文件最多2段）")
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {listOf(1000,2400,4000).forEach {n->FilterChip(selected=budget==n,onClick={budget=n},enabled=!vm.busy,label={Text(n.toString())})}}
                Button(enabled=!vm.busy,onClick={vm.saveKnowledgeSettings(owner,enabled,budget){_,msg->vm.reportKnowledge(owner,msg)}}){Text("保存设置")}
            }
            ToolSection("资料管理", "导入、新增与导出本会话资料") {
                Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
                    OutlinedButton(modifier=Modifier.fillMaxWidth(),enabled=!vm.busy,onClick={picker.launch(arrayOf("*/*"))}){Text("导入TXT / Markdown / 资料库JSON")}
                    OutlinedButton(enabled=!vm.busy && c.knowledgeBook.documents.size<30,onClick={editing=KnowledgeDoc(title="",text="") to null}){Text("新增笔记")}
                }
                OutlinedButton(enabled=!vm.busy && c.knowledgeBook.documents.isNotEmpty(),onClick={export=true}){Text("导出本会话资料库")}
            }
            ToolExplanation("服务器引用资料设置") {
                KnowledgeCloudControls(vm,c,query,mode)
            }
        }
        OutlinedButton(onClick={preview=!preview}){Text(if(preview)"收起检索预览" else "检索预览（不调用模型）")}
        if(preview) {
            ToolSection("检索预览", "使用当前表单设置；保存设置后才影响真实请求") {
                OutlinedTextField(query,{query=it.takeLast(1600)},Modifier.fillMaxWidth(),label={Text("输入具体问题或资料中的词语")},minLines=2,maxLines=4,enabled=!vm.busy)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {listOf("dialogue" to "对话","story" to "剧情").forEach {(key,label)->FilterChip(selected=mode==key,onClick={mode=key},enabled=!vm.busy,label={Text(label)})}}
                val currentKey="$mode|$enabled|$budget|$query"
                OutlinedButton(enabled=!vm.busy,onClick={previewKey=currentKey;vm.previewKnowledge(owner,query,mode,enabled,budget)}){Text("预览本机检索")}
                vm.knowledgePreviews[owner]?.let {r->
                    if(previewKey!=currentKey)Text("预览参数已变化，请重新检索。")
                    else {Text(r.notice);r.hits.forEachIndexed {i,h->OutlinedCard(Modifier.fillMaxWidth()){Column(Modifier.padding(10.dp)){
                                    Text("资料${i+1} · ${h.chunk.title} · 第${h.chunk.index+1}段 · 行${h.chunk.startLine}–${h.chunk.endLine}")
                                    SelectionContainer {Text(h.chunk.text)}
                    }}}}
                }
            }
        }
        vm.lastKnowledgeRecall[draftKey(c.id,c.mode)]?.let {r->
            ToolSection("最近一次实际请求", r.notice) {
                if(r.hits.isNotEmpty())TextButton(onClick={sources=knowledgeCitations(r)}){Text("查看本轮提供的来源")}
            }
        }
        ToolSection("已保存资料") {
            OutlinedTextField(filter,{filter=it.take(80)},Modifier.fillMaxWidth(),label={Text("按资料名称查找")},singleLine=true)
        }
        val rows=c.knowledgeBook.documents.filter {it.title.contains(filter,true)}
        val pages=((rows.size+9)/10).coerceAtLeast(1);val current=page.coerceIn(0,pages-1)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {TextButton(enabled=current>0,onClick={page=current-1}){Text("上一页")};Text("${current+1}/$pages 页",Modifier.padding(top=12.dp));TextButton(enabled=current<pages-1,onClick={page=current+1}){Text("下一页")}}
        if(rows.isEmpty())Text("暂无资料。先导入文件或新建一份笔记。")
        rows.drop(current*10).take(10).forEach {d->OutlinedCard(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
            Text(d.title,style=MaterialTheme.typography.titleMedium)
            Text("${if(d.enabled)"允许检索" else "已暂停"} · ${when(d.scope){"story"->"剧情";"dialogue"->"对话";else->"两种模式"}} · ${d.text.length}字")
            Text(d.text.take(140));Text("来源：${d.sourceName}",style=MaterialTheme.typography.bodySmall)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                TextButton(enabled=!vm.busy,onClick={editing=d to d}){Text("全文 / 编辑")}
                TextButton(enabled=!vm.busy,onClick={vm.saveKnowledgeDoc(owner,d.copy(enabled=!d.enabled),d){_,msg->vm.reportKnowledge(owner,msg)}}){Text(if(d.enabled)"暂停" else "启用")}
                TextButton(enabled=!vm.busy,onClick={deleting=d}){Text("删除")}
            }
        }}}
    }
    editing?.let {(doc,expected)->KnowledgeDocEditor(vm,owner,doc,expected){editing=null}}
    sources?.let {KnowledgeSourcesDialog(c.knowledgeBook,it){sources=null}}
    deleting?.let {d->AlertDialog(onDismissRequest={if(!vm.busy)deleting=null},title={Text("删除${d.title}？")},text={Text("停止本会话后续检索。已有聊天和其中保存的来源名称保留，旧引用可能无法再查看正文。")},confirmButton={TextButton(enabled=!vm.busy,onClick={vm.deleteKnowledgeDoc(owner,d){ok,_->if(ok)deleting=null}}){Text("确认删除")}},dismissButton={TextButton(enabled=!vm.busy,onClick={deleting=null}){Text("取消")}})}
    plan?.let {p->
        var activate by remember(p){mutableStateOf(true)}
        AlertDialog(onDismissRequest={if(!vm.busy)vm.dismissKnowledgeImport(owner)},title={Text("资料导入预览")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text("新增${p.added}份，重复跳过${p.skipped}份。确认前不会保存，也不调用模型。重复条目保留原有启停和范围。")
            p.merged.documents.filter {d->p.base.documents.none {it.id==d.id}}.take(5).forEach {Text("${it.title} · ${it.text.length}字\n"+it.text.take(280))}
            if(p.added>5)Text("其余${p.added-5}份确认后可查看全文。")
            ToolToggle("导入后开启本角色资料库",activate,{activate=it},!vm.busy,checkbox=true)
            Text("不勾选则保持当前总开关；内容按每份资料的模式范围检索，不自动共享给其他会话。")
        }},confirmButton={TextButton(enabled=!vm.busy,onClick={vm.commitKnowledgeImport(owner,p,activate){_,msg->vm.reportKnowledge(owner,msg)}}){Text(if(activate)"确认导入并启用" else "确认导入")}},dismissButton={TextButton(enabled=!vm.busy,onClick={vm.dismissKnowledgeImport(owner)}){Text("取消")}})
    }
    if(export)AlertDialog(onDismissRequest={export=false},title={Text("导出资料库")},text={Text("导出本会话保存的资料正文和模式设置，不含聊天或连接凭据。")},confirmButton={TextButton(enabled=!vm.busy,onClick={export=false;writer.launch("kivotos-text-knowledge.json")}){Text("选择保存位置")}},dismissButton={TextButton(onClick={export=false}){Text("取消")}})
}
