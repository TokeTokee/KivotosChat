package com.mrfeng.kivotoschat

import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.material3.*
import androidx.compose.foundation.layout.*
import org.json.JSONObject

internal fun messageActionPrefs(context:Context)=context.getSharedPreferences("message-actions-v1",Context.MODE_PRIVATE)
internal fun projectWithdrawals(rows:List<Conversation>,removed:Set<String>,discarded:Set<String>,responseIds:Set<String> = emptySet()):List<Conversation> = rows.map {c->c.copy(messages=c.messages.filterNot {!it.mine&&(it.replyToId in discarded||it.id in responseIds)}.map {m->if(m.mine&&m.id in removed)m.copy(text="已撤回",status="withdrawn",stickerId="")else m})}
internal fun projectedMessages(context:Context,rows:List<Conversation>):List<Conversation> {
    val p=messageActionPrefs(context)
    return syncRoomMemories(projectWithdrawals(rows,p.getStringSet("removed",emptySet()).orEmpty(),p.getStringSet("discarded",emptySet()).orEmpty(),p.getStringSet("responses",emptySet()).orEmpty()))
}
internal fun associatedReplies(c:Conversation,message:ChatMessage,anchors:Set<String>):List<ChatMessage> {
    val mode=c.messages.filter {it.mode==message.mode}
    val at=mode.indexOfFirst {it.id==message.id}
    val legacy=if(at<0)emptyList() else mode.drop(at+1).takeWhile {!it.mine}.filter {it.replyToId.isBlank()&&it.status !in setOf("proactive","context")}
    return (c.messages.filter {!it.mine&&it.replyToId in anchors}+legacy).distinctBy {it.id}
}
internal fun editableUserMessage(c:Conversation,m:ChatMessage)=m.mine&&m.status !in setOf("context","withdrawn")&&c.assistantTasks.none {m.id==it.id+"-request"}&&!m.id.startsWith("workflow-")
@Composable internal fun ChatDisplayOptions(vm:ChatViewModel,close:()->Unit) {
    TaskPage("聊天显示",close) {
        ToolSection("消息与进度") {
            Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                Text("队列状态与操作",androidx.compose.ui.Modifier.weight(1f),style=MaterialTheme.typography.bodyLarge)
                Switch(vm.showQueueControls,{vm.setQueueControls(it)})
            }
            HorizontalDivider()
            Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                Text("生成进度与停止按钮",androidx.compose.ui.Modifier.weight(1f),style=MaterialTheme.typography.bodyLarge)
                Switch(vm.showGenerationControls,{vm.setGenerationControls(it)})
            }
        }
        ToolExplanation("这些选项影响什么？") {
            Text("只控制是否显示进度和队列。关闭不会停止后台处理，待确认任务仍会显示。")
        }
    }
}
