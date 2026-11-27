package com.mrfeng.kivotoschat

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun RoleMemoryReader(actors: List<Conversation>, initialId: String, scene: String = "", useAsNote: ((String)->Unit)?=null, rooms:List<Conversation> = actors, linkedPhone:Boolean=true, back: () -> Unit) {
    var picked by rememberSaveable(initialId) { mutableStateOf(initialId) }
    val role = actors.find { it.id == picked } ?: actors.firstOrNull()
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).imePadding().padding(horizontal = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = back) { Text("返回") }
                Text("角色记忆", style = MaterialTheme.typography.titleLarge)
            }
            if (role == null) {
                Text("此角色已离开当前世界线。")
                return@Column
            }
            Text(role.worldline.name + " · " + role.name, style = MaterialTheme.typography.labelLarge)
            if (actors.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                actors.forEach { person -> FilterChip(selected = person.id == role.id,
                    onClick = { picked = person.id }, label = { Text(person.name) }) }
            }
            key(role.id) { RoleMemoryList(role, scene, useAsNote, rooms,linkedPhone) }
        }
    }
}

private data class ContinuityExcerpt(val id:String,val time:Long,val heading:String,val text:String,val quote:String)

@Composable
private fun RoleMemoryList(role: Conversation, scene: String, useAsNote: ((String)->Unit)?, rooms:List<Conversation>,linkedPhone:Boolean) {
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf("已启用") }
    var source by rememberSaveable { mutableStateOf("") }
    val preview = remember(role, scene, filter) {
        if (filter == "本幕预览") roleMemoryRecallPlan(role.copy(mode="story"), scene)
            .filter { it.selected }.associate { it.memory.id to it.reason } else emptyMap()
    }
    val rows = remember(role.memories, filter, query, preview) {
        role.memories.filter { entry ->
            val matches = when (filter) {
                "本幕预览" -> entry.id in preview
                "已停用" -> !entry.enabled
                "已置顶" -> entry.pinned && entry.enabled
                else -> entry.enabled
            }
            matches && (listOf(entry.topic, entry.text) + entry.keywords).any { it.contains(query.trim(), ignoreCase = true) }
        }.sortedWith(compareByDescending<MemoryEntry> { it.pinned }.thenByDescending { it.updatedAt }.thenBy { it.id })
    }
    OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("搜索主题、内容或关键词") })
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        val tabs=listOf("已启用","已置顶","已停用","客串原话","手机承接","同场经历","约定进展")+listOfNotNull("本幕预览".takeIf { scene.isNotBlank() })
        tabs.forEach { tab ->
            FilterChip(selected = tab == filter, onClick = { filter = tab; source = "" }, label = { Text(tab) })
        }
    }
    if(filter=="约定进展"){
        val all=remember(rooms,role){planTracks(rooms,role.worldline.id,setOf(role.id))}
        val hits=all.filter{t->t.steps.any{s->listOf(s.mark.title,s.mark.quote,s.room.name,planLabels[s.mark.state].orEmpty()).any{it.contains(query.trim(),true)}}}
        if(hits.isEmpty())Text(if(query.isBlank())"从聊天消息的「…」记录约定，或在演出中确认角色的约定事件。" else "没有匹配的约定。")
        LazyColumn(verticalArrangement=Arrangement.spacedBy(8.dp)){
            items(hits,key={it.id}){t->Card(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp)){
                Text(t.last.mark.title+" · "+planLabels[t.last.mark.state],style=MaterialTheme.typography.titleSmall)
                SelectionContainer{Text(t.last.mark.quote)}
                TextButton(onClick={source=if(source==t.id)"" else t.id}){Text(if(source==t.id)"收起经过" else "查看经过 · "+t.steps.size+" 条")}
                if(source==t.id)t.steps.forEach{s->
                    Text(java.text.DateFormat.getDateTimeInstance().format(java.util.Date(s.message.time))+" · "+s.room.name+" · "+(if(s.message.mode=="story")"剧情" else "手机")+" · "+planLabels[s.mark.state],style=MaterialTheme.typography.labelSmall)
                    SelectionContainer{Text(s.mark.quote)}
                }
                if(useAsNote!=null)TextButton(onClick={useAsNote(t.last.mark.title+"（"+planLabels[t.last.mark.state]+"） "+t.last.mark.quote)}){Text("带入剧情建议")}
            }}}
        }
        return
    }
    if(filter=="手机承接" || filter=="同场经历"){
        val phone=filter=="手机承接"
        val entries=remember(rooms,role,phone,linkedPhone){
            if(phone)phoneHandoff(role,linkedPhone).rows.asReversed().map{message->
                val speaker=if(message.mine)"我" else message.speaker.ifBlank{role.name}
                ContinuityExcerpt(message.id,message.time,(if(message.favorite)"收藏 · " else "")+"手机 · "+speaker,message.text,"")
            }else knownStageFacts(role.copy(mode="dialogue"),rooms).asReversed().map{event->
                ContinuityExcerpt(event.item.owner.id+":"+event.item.message.id,event.item.message.time,
                    event.label+" · "+event.item.owner.name+" · "+event.item.message.stage!!.place,event.fact,event.quote)
            }
        }
        val hits=entries.filter{e->listOf(e.heading,e.text,e.quote).any{it.contains(query.trim(),true)}}
        val empty=when{
            phone && !linkedPhone->"当前只分析剧情。在设置开启对话与剧情联动后，这里会列出手机原话。"
            query.isNotBlank()->"没有匹配的记录。"
            phone->"与这个角色发过手机消息后，可以在这里核对剧情承接的原话。"
            else->"这里会显示该角色亲历或后来获知的已确认演出事件。"
        }
        if(hits.isEmpty())Text(empty)
        LazyColumn(verticalArrangement=Arrangement.spacedBy(8.dp)){
            items(hits,key={it.id}){e->Card(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp)){
                Text(e.heading,style=MaterialTheme.typography.titleSmall)
                Text(java.text.DateFormat.getDateTimeInstance().format(java.util.Date(e.time)),style=MaterialTheme.typography.labelSmall)
                SelectionContainer{Text(e.text)}
                if(e.quote.isNotEmpty() && e.quote!=e.text)SelectionContainer{Text("原话 · "+e.quote)}
                if(useAsNote!=null)TextButton(onClick={useAsNote(e.heading+"："+stageQuotePrefix(e.text,320))}){Text("带入剧情建议")}
            }}}
        }
        return
    }
    if(filter=="客串原话"){
        val all=remember(rooms,role){stageAppearances(rooms,role)}
        val hits=remember(all,query){all.filter{row->listOf(row.room,row.frame.place,row.frame.line,row.answer).any{it.contains(query.trim(),true)}}}
        Text("共 "+hits.size+" 条",style=MaterialTheme.typography.labelMedium)
        if(hits.isEmpty())Text(if(query.isBlank())"还没有这个角色在其他演出中说过的台词。" else "没有匹配的原话。")
        LazyColumn(verticalArrangement=Arrangement.spacedBy(8.dp)){
            items(hits,key={it.roomId+":"+it.message.id}){row->
                Card(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp)){
                    Text(row.room+" · "+row.frame.place,style=MaterialTheme.typography.titleSmall)
                    if(row.answer.isNotBlank())SelectionContainer{Text("老师："+row.answer)}
                    SelectionContainer{Text(row.frame.speaker+"："+row.frame.line)}
                    if(useAsNote!=null)TextButton(onClick={useAsNote("接续这段经历："+row.excerpt())}){Text("带入剧情建议")}
                }}
            }
        }
        return
    }
    if (filter == "本幕预览") Text("按当前画面在本机预估可能引用的记忆。",style=MaterialTheme.typography.bodySmall)
    Text("共 " + rows.size + " 条", style = MaterialTheme.typography.labelMedium)
    if (rows.isEmpty()) Text(if (query.isBlank()) "这里还没有记忆。" else "没有匹配的记忆。", Modifier.padding(vertical = 12.dp))
    key(query, filter) {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
            items(rows, key = { it.id }) { memory ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text((if (memory.pinned) "★ " else "") + memory.topic, style = MaterialTheme.typography.titleSmall)
                        SelectionContainer { Text(memory.text) }
                        if(useAsNote!=null && memory.enabled && automaticProofCurrent(role,memory))TextButton(
                            onClick={useAsNote("让"+role.name+"想起这件事："+memory.text)}){Text("带入剧情建议")}
                        preview[memory.id]?.let { Text(it, style = MaterialTheme.typography.labelMedium) }
                        if (memory.keywords.isNotEmpty()) Text(memory.keywords.joinToString(" · "), style = MaterialTheme.typography.labelSmall)
                        if (memory.sourceIds.isNotEmpty()) {
                            TextButton(onClick = { source = if (source == memory.id) "" else memory.id }) {
                                Text(if (source == memory.id) "收起原文" else "查看来源原文")
                            }
                            if (source == memory.id) {
                                val originals = remember(role.messages, memory.sourceIds) {
                                    role.messages.filter { it.id in memory.sourceIds && it.status in setOf("complete","proactive") && it.text.isNotBlank() }
                                }
                                if (originals.isEmpty()) Text("本机没有可显示的来源原文。")
                                originals.forEach { msg -> SelectionContainer { Text((if (msg.mine) "我" else msg.speaker.ifBlank { role.name }) + "：" + msg.text) } }
                            }
                        }
                    }
                }
            }
        }
    }
}
