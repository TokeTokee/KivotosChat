package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun CardBatchPreview(queue:RoleCardBatch,save:suspend(String,List<Conversation>)->Unit,existing:Set<String> = emptySet(),done:(Int,String)->Unit){
    val draft=queue.pages.getOrNull(queue.index)
    val busy=queue.saving || queue.loading.isNotEmpty()
    var remove by remember{mutableStateOf(false)}
    if(remove && draft!=null)AlertDialog(onDismissRequest={remove=false},title={Text("删除当前卡片？")},text={Text("从本次导入移除「"+draft.name+"」？")},confirmButton={TextButton(onClick={remove=false;queue.remove();if(!queue.active)done(0,"")}){Text("确认移除")}},dismissButton={TextButton(onClick={remove=false}){Text("保留")}})
    TaskPage("从角色卡批量创建",queue::cancel,footer={
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
            OutlinedButton(onClick=queue::cancel,enabled=!queue.saving){Text("取消")}
            Button(onClick={queue.submit(save,done)},enabled=!busy && draft!=null){Text(if(queue.saving)"保存中" else "全部确定（"+queue.pages.size+"）")}
        }
    }){
        if(queue.issues.isNotEmpty()){
            var details by remember{mutableStateOf(false)}
            TextButton({details=!details}){Text("已跳过 "+queue.issues.size+" 个文件")}
            if(details)Text(queue.issues.joinToString("\n"))
        }
        if(queue.problem.isNotEmpty())Text(queue.problem,color=MaterialTheme.colorScheme.error)
        if(queue.loading.isNotEmpty())Text(queue.loading)
        else if(draft!=null)key(draft){
            Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
                AppIconButton(UiGlyph.Back,"上一张",!busy && queue.index>0){queue.page(queue.index-1)}
                Text(""+(queue.index+1)+" / "+queue.pages.size)
                AppIconButton(UiGlyph.Chevron,"下一张",!busy && queue.index<queue.pages.lastIndex){queue.page(queue.index+1)}
                Spacer(Modifier.weight(1f))
                AppIconButton(UiGlyph.DeleteFloor,"删除当前卡片",!busy){remove=true}
            }
            if(queue.pages.size>=10){
                var query by remember{mutableStateOf("")}
                OutlinedTextField(query,{query=it},label={Text("角色名或页码")},singleLine=true,trailingIcon={TextButton({val n=query.toIntOrNull();queue.page(if(n!=null)n-1 else queue.pages.indexOfFirst{query.isNotBlank()&&it.name.contains(query)})}){Text("跳转")}},modifier=Modifier.fillMaxWidth())
            }
            if(queue.pages.any{it.name in existing}) TextButton(enabled=!busy,onClick={queue.pages.removeAll{it.name in existing};if(queue.pages.isEmpty()){queue.cancel();done(0,"")}else queue.page(queue.index.coerceAtMost(queue.pages.lastIndex))}){Text("已存在同名角色 · 跳过全部已存在")}
            Text(draft.fileName)
            CardDraftFields(draft,busy)
        }
    }
}
@Composable private fun CardDraftFields(draft:CardDraft,busy:Boolean){
        val card=draft.card
        val name=draft.name;val persona=draft.persona;val greeting=draft.greeting;val valid=draft.valid
        var showDetails by remember{mutableStateOf(false)}
        Text("${card.version} · 导入为新角色", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(name, { draft.name = it }, Modifier.fillMaxWidth(), label = { Text("角色名称") },
            singleLine = true, enabled = !busy, isError = name.isBlank() || name.length > 100)
        OutlinedTextField(persona, { draft.persona = it }, Modifier.fillMaxWidth(), label = { Text("角色设定") },
            minLines = 4, maxLines = 8, enabled = !busy, isError = persona.length > 30000)
        OutlinedTextField(draft.bio,{draft.bio=it.take(1200)},Modifier.fillMaxWidth(),enabled=!busy,label={Text("简介（个人签名，可留空）")})
        CardGreetingPicker(card, name, !busy) { draft.greeting = it }
        OutlinedTextField(greeting, { draft.greeting = it }, Modifier.fillMaxWidth(), label = { Text("开场白（选填）") },
            minLines = 2, maxLines = 5, enabled = !busy, isError = greeting.length > 8000)
        if (greeting.isNotBlank()) {
            Text("开场白预览", style = MaterialTheme.typography.labelLarge)
            Text(renderCardText(greeting, name.trim()), maxLines = 4, overflow = TextOverflow.Ellipsis)
        }
        if (!valid) Text("名称最多 100 字，设定最多 30,000 字，开场白最多 8,000 字。", color = MaterialTheme.colorScheme.error)
        TextButton(onClick = { showDetails = !showDetails }) { Text(if (showDetails) "收起卡片详情" else "卡片详情") }
        if (showDetails) {
            Text("PNG 卡片导入文本。头像可在角色设置中另选。", style = MaterialTheme.typography.bodySmall)
            card.limitations.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (card.notes.isNotBlank()) {
                Text("作者备注", style = MaterialTheme.typography.labelLarge)
                Text(card.notes, style = MaterialTheme.typography.bodySmall)
            }
        }
}

@Composable
internal fun CardGreetingPicker(card: CharacterCard, name: String, enabled: Boolean, select: (String) -> Unit) {
    if (card.alternateGreetings.isEmpty()) return
    var expanded by remember { mutableStateOf(false) }
    OutlinedButton(enabled = enabled, onClick = { expanded = true }) { Text("选择开场白") }
    if (expanded) AlertDialog(
        onDismissRequest = { expanded = false },
        title = { Text("选择开场白") },
        text = {
            androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 360.dp)) {
                (listOf(card.greeting) + card.alternateGreetings).forEachIndexed { index, text ->
                    item {
                        AppRow(if (index == 0) "默认开场白" else "备用开场白 $index",
                            renderCardText(text, name.trim()).replace('\n', ' ').ifBlank { "留空" }, enabled = enabled) {
                            select(text)
                            expanded = false
                        }
                        HorizontalDivider()
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { expanded = false }) { Text("返回") } }
    )
}
