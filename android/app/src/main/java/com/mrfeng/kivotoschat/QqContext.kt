package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.json.JSONObject

@Composable
internal fun QqContextPanel(vm:ChatViewModel,route:JSONObject,close:()->Unit) {
    val id=route.getString("id")
    val state=vm.messagingContext?.takeIf {it.optString("routeId")==id}
    var deleting by remember {mutableStateOf<JSONObject?>(null)}
    var clear by remember {mutableStateOf(false)}
    var query by remember {mutableStateOf("")}
    fun action(name:String,item:JSONObject?=null)=qqContextAction(name,route,state,item)
    LaunchedEffect(id){vm.messagingAction(action("context-list"))}
    TaskPage("QQ话题摘要",close) {
        Text("${if(route.optString("kind")=="group")"群" else "私聊"} ${route.getString("peer")}",style=MaterialTheme.typography.titleMedium)
        Text("用于承接较早话题，与长期记忆分开。模型挑选话题，程序保存实际用户短原话及时间，不接受生成的事实改写。最多保留32条，每轮最多更新2条，旧话题可能被新话题替换。")
        Text("计划、问题和当时的说法不代表已经完成或现在仍然成立。只保留开启后的新原话，不恢复已被裁剪的聊天；不额外调用摘要模型。")
        Text(vm.messagingNotice)
        val status=state?.optJSONObject("status")
        if(status!=null) {
            Text("自动整理${if(status.optBoolean("enabled"))"已开启" else "未开启，已有摘录不参与回复"} · ${status.optInt("count")}/${status.optInt("capacity",32)}条；开关在绑定编辑页。")
            if(status.optString("lastNotice").isNotBlank())Text("最近整理：${status.optString("lastNotice")}")
        }
        OutlinedButton(enabled=!vm.busy,onClick={vm.messagingAction(action("context-list"))}){Text("刷新话题摘要")}
        OutlinedTextField(query,{query=it.take(100)},label={Text("搜索话题或原话")},singleLine=true)
        val array=state?.optJSONArray("items")
        val all=if(array==null)emptyList() else (0 until array.length()).map {array.getJSONObject(it)}
        val items=all.filter {query.isBlank() || it.optString("topic").contains(query,true) || it.optString("body").contains(query,true)}
        if(state!=null && items.isEmpty())Text(if(all.isEmpty())"暂无话题摘要。开启后，正常聊天中值得承接的短原话会逐步积累。" else "没有匹配的话题。")
        items.forEach {item->OutlinedCard(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            Text(item.getString("topic"),style=MaterialTheme.typography.titleMedium)
            Text("话题索引，不是事实结论 · QQ ${item.getString("sender")}")
            SelectionContainer {Text(item.getString("body"))}
            Text("原话时间："+java.text.SimpleDateFormat("yyyy-MM-dd HH:mm",java.util.Locale.getDefault()).apply {timeZone=java.util.TimeZone.getTimeZone("Asia/Shanghai")}.format(java.util.Date((item.getDouble("created")*1000).toLong()))+"（北京时间）")
            TextButton(enabled=!vm.busy,onClick={deleting=item}){Text("移除此话题")}
        }}}
        HorizontalDivider()
        Text("移除或重置仅清理此处话题摘要，不删除QQ客户端、最近聊天或独立的长期记忆。若要让她完全停止引用某项信息，也需管理其余来源；清空外部上下文会同时清除话题摘要。")
        TextButton(enabled=!vm.busy && state!=null && all.isNotEmpty(),onClick={clear=true}){Text("重置全部话题摘要")}
    }
    if(clear || deleting!=null)AlertDialog(onDismissRequest={if(!vm.busy){clear=false;deleting=null}},title={Text(if(clear)"重置本绑定话题摘要？" else "移除此话题？")},text={Text("服务器会清理选定摘要，并阻止已经排队的旧消息把它立即重建。之后新的聊天仍可逐步积累。最近聊天和长期记忆保持各自的设置。")},confirmButton={TextButton(enabled=!vm.busy,onClick={vm.messagingAction(action(if(clear)"context-clear" else "context-remove",deleting)){if(it){clear=false;deleting=null}}}){Text("确认清理")}},dismissButton={TextButton(enabled=!vm.busy,onClick={clear=false;deleting=null}){Text("取消")}})
}
