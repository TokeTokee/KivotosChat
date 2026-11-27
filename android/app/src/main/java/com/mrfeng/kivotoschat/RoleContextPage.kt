package com.mrfeng.kivotoschat

import androidx.activity.compose.BackHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun promptTranscript(messages:List<ApiMessage>)=messages.joinToString("\n\n") {
    (when(it.role){"system"->"系统";"assistant"->"角色";"user"->"用户";else->it.role})+"\n"+it.content
}

internal fun promptPages(text:String,limit:Int=1000):List<String> {
    require(limit>0)
    if(text.isEmpty())return listOf("")
    return buildList {
        var start=0
        while(start<text.length){
            var end=start
            var count=0
            while(end<text.length && count<limit){
                end+=Character.charCount(text.codePointAt(end))
                count++
            }
            add(text.substring(start,end));start=end
        }
    }
}

internal fun promptMatches(text:String,query:String):List<Int>{
    val term=query.trim()
    if(term.isEmpty())return emptyList()
    return buildList {
        var start=0
        while(start<text.length){
            val at=text.indexOf(term,start,ignoreCase=true)
            if(at<0)break
            add(at)
            start=at+term.length
        }
    }
}

internal fun promptHitPage(pages:List<String>,offset:Int):Int{
    var end=0
    for((index,page) in pages.withIndex()){
        end+=page.length
        if(offset<end)return index
    }
    return pages.lastIndex
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RoleContextPage(vm:ChatViewModel,initial:String?,close:()->Unit) {
    val roles=vm.rolesInWorldline().filter{relationshipRole(it) && !it.temporary}.sortedBy{it.name}
    var owner by rememberSaveable(vm.activeWorldline){mutableStateOf(initial.orEmpty())}
    val role=roles.find{it.id==owner}
    if (role==null && roles.isNotEmpty()) {
        var search by rememberSaveable { mutableStateOf("") }
        BackHandler(onBack=close)
        Scaffold(topBar={TopAppBar(title={Text("查看角色记忆与上下文")},navigationIcon={AppIconButton(UiGlyph.Back,"返回",onClick=close)})}) { pad ->
            androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxSize().padding(pad),contentPadding=PaddingValues(16.dp)) {
                item { OutlinedTextField(search,{search=it},Modifier.fillMaxWidth(),singleLine=true,label={Text("选择角色 · 搜索姓名")}) }
                val matches=roles.filter { it.name.contains(search.trim(),true) }
                if(matches.isEmpty()) item { Text("没有匹配的角色",Modifier.padding(12.dp)) }
                items(matches.size,key={matches[it].id}) { i ->
                    val r=matches[i]
                    AppRow(r.name,"已存 "+r.memories.size+" 条 · 待审核 "+r.pendingMemories.size+" 条",true,UiGlyph.Person) { owner=r.id }
                }
            }
        }
        return
    }
    var clearConfirm by remember(role?.id){mutableStateOf(false)}
    if(clearConfirm && role!=null)AlertDialog(onDismissRequest={clearConfirm=false},title={Text("清除当前世界线的角色记录？")},
        text={Text("将删除世界线「"+role.worldline.name+"」中「"+role.name+"」的全部聊天记录、剧情续稿、摘要和记忆。所选范围内的删除将同步到配对设备。")},
        dismissButton={TextButton({clearConfirm=false}){Text("取消")}},confirmButton={TextButton({clearConfirm=false;vm.clearRoleHistory(role.id,role.worldline.id)}){Text("确认清除")}})
    var compression by rememberSaveable(role?.id){mutableStateOf(false)}
    if(compression && role!=null)ContextSummaryDialog(vm,role){compression=false}
    var manage by rememberSaveable(role?.id){mutableStateOf(false)}
    if(manage && role!=null){MemoryScreen(vm,role){manage=false};return}
    var picker by remember {mutableStateOf(false)}
    var mode by rememberSaveable(role?.id){mutableStateOf(role?.mode ?: "dialogue")}
    var tab by rememberSaveable(role?.id,mode){mutableIntStateOf(0)}
    var draft by rememberSaveable(role?.id,mode){mutableStateOf("")}
    var applied by rememberSaveable(role?.id,mode){mutableStateOf("")}
    val preview by produceState<PromptPreview?>(null,role,mode,applied,tab in 2..4) {
        value=null
        if(role!=null && (tab<2 || tab==5)) value=withContext(Dispatchers.Default){
            try{vm.inspectRoleContext(role,mode,applied)}catch(e:IllegalArgumentException){PromptPreview("",emptyList(),"无法预览："+e.message)}
        }
    }
    val snapshot=role?.let{vm.recentPromptSnapshots[Triple(it.worldline.id,it.id,if(tab==3)"stage" else mode)]}
    val body=remember(preview,snapshot,tab,role?.memories){when(tab){
        0->preview?.let{it.issue ?: it.memory};1->preview?.let{it.issue ?: promptTranscript(it.messages)}
        5->preview?.let{p->p.issue ?: p.recall.joinToString("\n\n"){r->
            (if(r.selected)"已选 · " else "未选 · ")+r.memory.topic+" · "+r.reason+"\n"+r.memory.text
        }.ifBlank{"这位角色还没有已保存的记忆。"}}
        4->role?.memories?.joinToString("\n\n"){it.topic+"\n"+it.text}?.ifBlank { "这位角色还没有已保存的记忆。" }
        else->snapshot?.let(::promptTranscript) ?: "本次打开应用后，暂无这位角色的对应请求记录。"
    }}
    val input=when(tab){1->preview?.takeIf{it.issue==null}?.messages;2,3->snapshot;else->null}
    val usage=remember(input){input?.let(::promptUsage)}
    var showUsage by rememberSaveable(role?.id,mode,tab){mutableStateOf(false)}
    val pages=remember(body){promptPages(body ?: "正在读取…")}
    var page by rememberSaveable(role?.id,mode,tab,applied){mutableIntStateOf(0)}
    val current=page.coerceIn(0,pages.lastIndex)
    val clipboard=LocalClipboardManager.current
    var searchOpen by rememberSaveable(role?.id,mode,tab,applied){mutableStateOf(false)}
    var query by rememberSaveable(role?.id,mode,tab,applied){mutableStateOf("")}
    var match by rememberSaveable(role?.id,mode,tab,applied,query){mutableIntStateOf(0)}
    val hits=remember(body,query){promptMatches(body.orEmpty(),query)}
    val choice=match.coerceIn(0,hits.lastIndex.coerceAtLeast(0))
    val offset=hits.getOrNull(choice)
    val term=query.trim()
    val highlight=MaterialTheme.colorScheme.tertiaryContainer
    val highlightText=MaterialTheme.colorScheme.onTertiaryContainer
    val mark=SpanStyle(background=highlight,color=highlightText)
    if(searchOpen){
        BackHandler{searchOpen=false}
        Scaffold(topBar={TopAppBar(title={Text("查找原文")},navigationIcon={
            AppIconButton(UiGlyph.Back,"返回上下文",onClick={searchOpen=false})
        })}) { insets ->
            Column(Modifier.fillMaxSize().padding(insets).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement=Arrangement.spacedBy(8.dp)){
                OutlinedTextField(query,{query=it.take(160)},Modifier.fillMaxWidth(),singleLine=true,label={Text("关键词")})
                if(term.isNotEmpty()){
                    Text(if(offset==null)"没有匹配的原文" else "第 "+(choice+1)+" / "+hits.size+" 处",style=MaterialTheme.typography.labelMedium)
                    if(offset!=null && body!=null){
                        val raw=body.orEmpty()
                        val end=offset+term.length
                        val before=raw.offsetByCodePoints(offset,-minOf(42,raw.codePointCount(0,offset)))
                        val after=raw.offsetByCodePoints(end,minOf(42,raw.codePointCount(end,raw.length)))
                        SelectionContainer { Text(buildAnnotatedString {
                            if(before>0)append("…")
                            append(raw.substring(before,offset))
                            withStyle(mark){append(raw.substring(offset,end))}
                            append(raw.substring(end,after))
                            if(after<raw.length)append("…")
                        },maxLines=8) }
                        FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){TextButton(enabled=hits.size>1,onClick={match=(choice+hits.size-1)%hits.size}){Text("上一处")}
                            TextButton(enabled=hits.size>1,onClick={match=(choice+1)%hits.size}){Text("下一处")}
                        }
                    }
                }
                if(offset!=null)Button(onClick={page=promptHitPage(pages,offset);searchOpen=false}){Text("查看所在页")}
            }
        }
        return
    }
    BackHandler(onBack=close)
    Scaffold(topBar={TopAppBar(title={Text("角色记忆与上下文")},navigationIcon={AppIconButton(UiGlyph.Back,"返回",onClick=close)})}){insets->
        Column(Modifier.fillMaxSize().padding(insets).padding(horizontal=16.dp)){
            if(role==null){Text("当前世界线还没有单聊角色。");return@Column}
            Box{
                TextButton(onClick={picker=true}){Text(role.name+" ▾")}
                DropdownMenu(expanded=picker,onDismissRequest={picker=false},modifier=Modifier.heightIn(max=320.dp)){
                    roles.forEach{r->DropdownMenuItem(text={Text(r.name)},onClick={owner=r.id;picker=false})}
                }
            }
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                listOf("dialogue","story").forEach{m->FilterChip(selected=mode==m,onClick={mode=m},label={Text(modeLabel(m))})}
            }
            TextButton(onClick={clearConfirm=true}){Text("清除本角色上下文与记忆")}
            TextButton(onClick={compression=true}){Text("自动摘要与记忆压缩")}
            TextButton(onClick={manage=true}){Text("管理记忆 · 已存 " + role.memories.size+" 条 · 待审核 "+role.pendingMemories.size+" 条 · 自动整理"+if(role.memoryLearning.enabled)"已开启" else "已关闭",
                style=MaterialTheme.typography.bodySmall)}
            androidx.compose.foundation.lazy.LazyRow(modifier=Modifier.testTag("context-inspector-tabs"),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                items(6){i->FilterChip(selected=tab==i,onClick={tab=i},label={Text(listOf("选中记忆","上下文","上次发送","演出请求","全部记忆","召回明细")[i])})}
            }
            if(tab<2 || tab==5){
                OutlinedTextField(draft,{draft=it.take(4000)},Modifier.fillMaxWidth(),singleLine=true,
                    label={Text("试写下一句")},trailingIcon={TextButton(onClick={applied=draft}){Text("预览")}})
                Text("按当前记录预览，实际发送的时间、连发条数和压缩结果可在「上次发送」核对。",style=MaterialTheme.typography.bodySmall)
            }
            if(usage!=null){
                TextButton(onClick={showUsage=!showUsage}) {
                    Text((if(showUsage)"收起用量" else "查看用量")+" · "+usage.characters+" 字符 · 约 "+usage.estimatedTokens+" token")
                }
                if(showUsage) Text(usage.messages.toString()+" 条输入 · "+usage.detail()+"\n按正文估算：每 4 个 ASCII 字符约 1 token，其余每字符约 1 token。实际以模型账单为准。",style=MaterialTheme.typography.bodySmall)
            }
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                TextButton(onClick={page=current-1},enabled=current>0){Text("上一页")}
                Text("${current+1} / ${pages.size}",Modifier.align(androidx.compose.ui.Alignment.CenterVertically),style=MaterialTheme.typography.labelMedium)
                TextButton(enabled=!body.isNullOrEmpty(),onClick={searchOpen=true}){Text("查找")}
                TextButton(enabled=!body.isNullOrEmpty(),onClick={clipboard.setText(AnnotatedString(pages[current]))}){Text("复制")}
                TextButton(onClick={page=current+1},enabled=current<pages.lastIndex){Text("下一页")}
            }
            key(current,role.id,mode,tab,applied){
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom=18.dp)){
                    val content=pages[current]
                    val start=remember(pages,current){(0 until current).sumOf{pages[it].length}}
                    val display=remember(content,start,offset,term,mark){
                        buildAnnotatedString {
                            append(content)
                            if(offset!=null){
                                val from=(offset-start).coerceAtLeast(0)
                                val to=(offset+term.length-start).coerceAtMost(content.length)
                                if(from<to)addStyle(mark,from,to)
                            }
                        }
                    }
                    SelectionContainer{Text(display,style=MaterialTheme.typography.bodyMedium)}
                }
            }
        }
    }
}
