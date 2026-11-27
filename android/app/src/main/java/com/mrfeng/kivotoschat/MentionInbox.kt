package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable internal fun MentionInboxDialog(vm:ChatViewModel,close:()->Unit){
    vm.mentionRevision
    val rows=vm.mentions()
    val unread = rows.filterNot { vm.mentionRead(it.message) }
    var unreadOnly by remember{mutableStateOf(false)}
    val shown=rows.filter{!unreadOnly||!vm.mentionRead(it.message)}.take(200)
    AlertDialog(onDismissRequest=close,title={Text("提到我的消息")},text={Column(Modifier.heightIn(max=520.dp).verticalScroll(rememberScrollState())){
        ToolToggle("只看未读",unreadOnly,{unreadOnly=it},checkbox=true)
        Text("${unread.size} 条未读", style = MaterialTheme.typography.labelLarge)
        if(shown.isEmpty())Text("当前没有${if(unreadOnly)"未读"else""}的 @ 提醒。")
        shown.forEach{row->OutlinedCard(Modifier.fillMaxWidth().padding(vertical=4.dp)){Column(Modifier.padding(8.dp)){
            Text(row.conversation+" · "+modeLabel(row.message.mode),style=MaterialTheme.typography.labelLarge)
            Text(row.message.speaker.ifBlank{row.conversation}+if(!vm.mentionRead(row.message))" · 未读"else"",style=MaterialTheme.typography.bodySmall)
            Text(row.message.text.take(180),maxLines=4)
            TextButton(onClick={vm.openUserMention(row);close()}){Text("跳转到这条 @")}
        }}}
    }},confirmButton={TextButton(onClick=close){Text("返回")}},dismissButton={TextButton(enabled=unread.isNotEmpty(),onClick={vm.markMentionsRead(unread.map { it.message.id })}){Text("全部标为已读")}})
}

@Composable internal fun DirectorySortButton(vm:ChatViewModel){
    var expanded by remember{mutableStateOf(false)}
    Box{
        TextButton(onClick={expanded=true}){Text("排序")}
        DropdownMenu(expanded,{expanded=false}){
            directorySorts.forEach{(id,label)->DropdownMenuItem(text={Text((if(vm.directorySort==id)"✓ "else"")+label)},onClick={vm.setDirectorySort(id);expanded=false})}
        }
    }
}
