package com.mrfeng.kivotoschat

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HistoryRebuildPage(vm: ChatViewModel, close: ()->Unit, inspect: (String)->Unit) {
    val line=vm.activeWorldline
    val roles=vm.rolesInWorldline().filter { relationshipRole(it) && !it.temporary }.sortedBy { it.name }
    var chosen by rememberSaveable(line) { mutableStateOf(arrayListOf<String>()) }
    var flash by rememberSaveable(line) { mutableStateOf(vm.historyFlash) }
    var limit by rememberSaveable(line) { mutableIntStateOf(vm.historyRange) }
    var source by rememberSaveable(line) { mutableStateOf(vm.historySource) }
    val scopeSource=if(vm.historyRunning)vm.historySource else source
    val scopeLimit=if(vm.historyRunning)vm.historyRange else limit
    var query by rememberSaveable(line) { mutableStateOf("") }
    val available=roles.filter { it.name.contains(query.trim(),true) }
    val selection=roles.filter { it.id in chosen }
    val estimate by produceState<Int?>(null,selection,scopeLimit,scopeSource) {
        value=null
        value=withContext(Dispatchers.Default) { selection.sumOf { historyBatches(it,scopeLimit,scopeSource).size } }
    }
    val running=vm.historyRunning
    val progress=vm.historyProgress.filter { it.world==line }
    var previewId by rememberSaveable(line) { mutableStateOf("") }
    roles.firstOrNull{it.id==previewId}?.let { role ->
        val batches by produceState<List<List<HistoryExcerpt>>?>(null,role,scopeLimit,scopeSource) {
            value=null
            value=withContext(Dispatchers.Default){historyBatches(role,scopeLimit,scopeSource)}
        }
        var page by rememberSaveable(role.id,scopeLimit,scopeSource){mutableIntStateOf(0)}
        val total=batches?.size ?: 0
        val index=page.coerceIn(0,(total-1).coerceAtLeast(0))
        AlertDialog(onDismissRequest={previewId=""},title={Text(role.name+" · 整理原文")},
            text={ Column {
                Text(scopeSource.label,style=MaterialTheme.typography.labelMedium)
                Text(if(batches==null)"正在读取…" else if(total==0)"当前范围没有可整理的原文" else "第 "+(index+1)+" / "+total+" 批")
                LazyColumn(Modifier.heightIn(max=330.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    val batch=batches?.getOrNull(index).orEmpty()
                    items(batch.size,key={n->"$index-$n"}) { n->
                        val row=batch[n]
                        Column {
                            Text((n+1).toString()+" · "+(if(row.message.mine)"我" else role.name)+" · "+(if(row.message.mode=="story")"剧情" else "手机对话"),style=MaterialTheme.typography.labelMedium)
                            historyPassages(row.text).forEachIndexed{s,text->Text("["+ (s+1) +"] "+text)}
                        }
                    }
                }
                Row { TextButton(enabled=index>0,onClick={page=index-1}){Text("上一批")}
                    TextButton(enabled=index+1<total,onClick={page=index+1}){Text("下一批")} }
            } },confirmButton={TextButton(onClick={previewId=""}){Text("关闭")}})
    }
    BackHandler(enabled=previewId.isEmpty(),onBack=close)
    Scaffold(topBar={TopAppBar(title={Text("AI 重新整理角色记忆")},navigationIcon={AppIconButton(UiGlyph.Back,"返回",onClick=close)})}) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad),contentPadding=PaddingValues(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            item {
                Text("分批阅读所选角色的手机对话与剧情，按原话补记。冲突项进入待审核。整批无法核对时会额外请求一次，每批结束即保存。",style=MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    HistorySource.values().forEach { option ->
                        FilterChip(selected=scopeSource==option,enabled=!running,onClick={source=option},label={Text(option.label)})
                    }
                }
                Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    listOf(60,200,Int.MAX_VALUE).forEach { n ->
                        FilterChip(selected=n==scopeLimit,enabled=!running,onClick={limit=n},label={Text(if(n==Int.MAX_VALUE)"全部历史" else "最近 "+n+" 条")})
                    }
                }
                val useFlash=if(running)vm.historyFlash else flash
                Row(Modifier.fillMaxWidth().toggleable(value=useFlash,enabled=!running,role=Role.Switch){flash=it},verticalAlignment=Alignment.CenterVertically){
                    Text("整理使用快速模型",Modifier.weight(1f))
                    Switch(checked=useFlash,enabled=!running,onCheckedChange=null)
                }
                Text(if(useFlash)vm.config.intentModel.ifBlank{"请在模型 API 设置中填写快速模型。"} else vm.config.model.ifBlank{"请先配置聊天模型。"},style=MaterialTheme.typography.bodySmall)
                Text("已选 "+selection.size+" 位 · 预计 "+(estimate?.toString() ?: "…")+" 次模型请求")
                if(running) OutlinedButton(onClick=vm::stopHistoryRebuild){Text("停止整理")}
                else Button(enabled=selection.isNotEmpty() && (estimate ?: 0)>0 && (!flash || vm.config.intentModel.isNotBlank()),onClick={vm.rebuildHistory(selection.mapTo(mutableSetOf()){it.id},limit,flash=flash,source=source)}) { Text("开始整理") }
            }
            if(progress.isNotEmpty()) {
                item { Text("本次结果",style=MaterialTheme.typography.titleMedium) }
                items(progress.size,key={"result-"+progress[it].id}) { index ->
                    val row=progress[index]
                    AppRow(row.name+" · "+row.status,
                        "已检查 "+row.done+"/"+row.batches+" 批 · 已存 "+row.saved+" · 待审 "+row.pending+" · 跳过 "+row.skipped + (if(row.unverified>0)"（含无法核对 "+row.unverified+"）" else "") + (if(row.detail.isBlank())"" else "\n"+row.detail),
                        roles.any{it.id==row.id},UiGlyph.Folder) { inspect(row.id) }
                }
                val incomplete=progress.filter { it.status.startsWith("未完成") || it.status=="已停止" }
                if(!running && incomplete.isNotEmpty()) item { TextButton(onClick={vm.rebuildHistory(incomplete.mapTo(mutableSetOf()){it.id},vm.historyRange,true)}) { Text("继续未完成的批次") } }
            }
            item {
                OutlinedTextField(query,{query=it},Modifier.fillMaxWidth(),singleLine=true,label={Text("搜索角色")})
                Row {
                    TextButton(enabled=!running,onClick={chosen=ArrayList((chosen+available.map{it.id}).distinct())}){Text("全选当前列表")}
                    TextButton(enabled=!running,onClick={chosen=ArrayList(available.filter{it.memories.isEmpty()}.map{it.id})}){Text("只选零记忆")}
                    TextButton(enabled=!running,onClick={chosen=arrayListOf()}){Text("清空选择")}
                }
            }
            if(available.isEmpty()) item { Text(if(roles.isEmpty())"当前世界线还没有单聊角色。" else "没有匹配的角色。") }
            items(available.size,key={"role-"+available[it].id}) { index ->
                val role=available[index]
                val checked=role.id in chosen
                Row(Modifier.fillMaxWidth().toggleable(checked,enabled=!running,role=Role.Checkbox) { on ->
                    chosen=ArrayList(if(on) chosen+role.id else chosen-role.id)
                }.padding(vertical=9.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    Checkbox(checked,null,enabled=!running)
                    Column(Modifier.weight(1f)) { Text(role.name); Text("已存 "+role.memories.size+" 条 · 待审核 "+role.pendingMemories.size+" 条",style=MaterialTheme.typography.bodySmall) }
                    TextButton(onClick={previewId=role.id}){Text("预览原文")}

                }
            }
        }
    }
}
