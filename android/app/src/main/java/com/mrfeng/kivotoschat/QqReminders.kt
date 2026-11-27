package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.json.JSONObject

@Composable
internal fun QqRemindersPanel(vm:ChatViewModel,route:JSONObject,close:()->Unit) {
    val id=route.getString("id")
    val state=vm.messagingReminders?.takeIf {it.optString("routeId")==id}
    var editor by remember {mutableStateOf(false)}
    var editing by remember {mutableStateOf<JSONObject?>(null)}
    var confirmation by remember {mutableStateOf<Pair<String,JSONObject>?>(null)}
    var activeOnly by remember {mutableStateOf(true)}
    fun refresh(){vm.messagingAction(JSONObject().put("action","reminder-list").put("routeId",id))}
    LaunchedEffect(id){refresh()}
    TaskPage("QQ提醒与约定",close) {
        Text("${if(route.optString("kind")=="group")"群" else "私聊"} ${route.getString("peer")}",style=MaterialTheme.typography.titleMedium)
        Text("仅发送到这个QQ会话。所有时间按北京时间核对；明确确认后才安排，不调用模型。已确认提醒不受随机主动联系的时段或未回复上限限制。")
        val status=state?.optJSONObject("status")
        if(status!=null)Text("提醒${if(status.optBoolean("enabled"))"已开" else "未开启，请先在绑定编辑页开启"} · 待确认${status.optInt("draft")} · 待发送${status.optInt("scheduled")} · 待核对${status.optInt("unknown")}")
        Text(vm.messagingNotice)
        Row {
            OutlinedButton(enabled=!vm.busy,onClick={refresh()}){Text("刷新提醒")}
            TextButton(enabled=!vm.busy && state!=null && status?.optBoolean("enabled")==true,onClick={editing=null;vm.clearMessagingReminderPreview();editor=true}){Text("新增提醒")}
        }
        Row {FilterChip(selected=activeOnly,onClick={activeOnly=true},label={Text("待处理")});FilterChip(selected=!activeOnly,onClick={activeOnly=false},label={Text("全部记录")})}
        val array=state?.optJSONArray("items")
        val items=if(array==null)emptyList() else (0 until array.length()).map {array.getJSONObject(it)}.filter {!activeOnly || it.optString("state") in setOf("draft","scheduled","sending","unknown")}
        if(state!=null && items.isEmpty())Text("没有符合筛选的提醒。QQ也可发“/提醒 10分钟后 检查报告”，然后回复“确认”；多条时回复“确认第2条”。")
        items.forEach {item->OutlinedCard(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            val statusKey=item.getString("state")
            Text(item.getString("stateLabel"),style=MaterialTheme.typography.titleMedium)
            Text(item.getString("timeLabel"))
            Text("${if(item.getString("kind")=="followup")"到时询问" else "提醒"} · QQ ${item.getString("sender")} · ${item.getString("id").take(8)}")
            SelectionContainer {Text(item.getString("body"))}
            if(item.optString("error").isNotBlank())Text(item.getString("error"))
            Row {
                if(statusKey=="draft")TextButton(enabled=!vm.busy,onClick={confirmation="reminder-confirm" to item}){Text("核对并确认")}
                if(statusKey=="scheduled")TextButton(enabled=!vm.busy,onClick={editing=item;vm.clearMessagingReminderPreview();editor=true}){Text("修改／改期")}
                if(statusKey in setOf("draft","scheduled"))TextButton(enabled=!vm.busy,onClick={confirmation="reminder-cancel" to item}){Text("取消提醒")}
            }
        }}}
        HorizontalDivider()
        Text("连接检查最多4次；未提交发送可有限重试，最多在原定时间后15分钟内发送。超过窗口过期；提交后结果不明不自动补发，需在QQ核对。暂停绑定或关闭提醒会取消尚未提交的提醒，恢复开关不会重建旧提醒。")
        Text("每绑定最多50条待确认／待发送提醒；此处最多显示200条近期记录，终态记录保留30天。提醒一次性执行；没有每日循环。清空聊天上下文保留已确认提醒，删除绑定会同时移除提醒。")
    }
    if(editor && state!=null)QqReminderEditor(vm,route,state,editing){editor=false;vm.clearMessagingReminderPreview()}
    confirmation?.let {(action,item)->AlertDialog(onDismissRequest={if(!vm.busy)confirmation=null},title={Text(if(action=="reminder-cancel")"取消这条提醒？" else "确认在此QQ会话发送？")},text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Text(item.getString("timeLabel"));Text(item.getString("body"));Text("发送到${if(route.optString("kind")=="group")"群" else "QQ私聊"} ${route.getString("peer")}，所属QQ ${item.getString("sender")}")
        Text(if(action=="reminder-cancel")"仅能取消尚未提交的提醒；如状态已变化，请刷新核对。" else "按这个时间发送，不受随机主动联系时段限制。")
    }},confirmButton={TextButton(enabled=!vm.busy,onClick={vm.messagingAction(qqReminderMutation(action,route,requireNotNull(state),item)){if(it)confirmation=null}}){Text("确认")}},dismissButton={TextButton(enabled=!vm.busy,onClick={confirmation=null}){Text("返回")}})}
}

@Composable
private fun QqReminderEditor(vm:ChatViewModel,route:JSONObject,state:JSONObject,item:JSONObject?,close:()->Unit) {
    val users=route.getJSONArray("allowedUsers").let {rows->(0 until rows.length()).map {rows.getString(it)}}
    var sender by remember {mutableStateOf(item?.getString("sender") ?: users.first())}
    var whenText by remember {mutableStateOf(item?.let {java.text.SimpleDateFormat("yyyy-MM-dd HH:mm",java.util.Locale.getDefault()).apply {timeZone=java.util.TimeZone.getTimeZone("Asia/Shanghai")}.format(java.util.Date((it.getDouble("due")*1000).toLong()))} ?: "10分钟后")}
    var text by remember {mutableStateOf(item?.getString("body").orEmpty())}
    var kind by remember {mutableStateOf(item?.getString("kind") ?: "reminder")}
    var choosing by remember {mutableStateOf(false)}
    var notice by remember {mutableStateOf("")}
    val requestId=remember {java.util.UUID.randomUUID().toString()}
    val preview=vm.messagingReminderPreview?.takeIf {it.optString("routeId")==route.getString("id")}
    fun invalidate(){vm.clearMessagingReminderPreview();notice=""}
    AlertDialog(onDismissRequest={if(!vm.busy)close()},title={Text(if(item==null)"新增QQ提醒" else "修改／改期")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Text("目标：${if(route.optString("kind")=="group")"群" else "私聊"} ${route.getString("peer")}")
        if(item==null && users.size>1)Box {OutlinedButton(enabled=!vm.busy,onClick={choosing=true}){Text("所属QQ：$sender")};DropdownMenu(expanded=choosing,onDismissRequest={choosing=false}){users.forEach {user->DropdownMenuItem(enabled=!vm.busy,text={Text(user)},onClick={sender=user;choosing=false;invalidate()})}}} else Text("所属QQ：$sender")
        OutlinedTextField(whenText,{whenText=it.take(100);invalidate()},label={Text("北京时间或延时")},supportingText={Text("例如 明天18:30、10分钟后、2026-11-01 18:30")},enabled=!vm.busy,singleLine=true)
        OutlinedTextField(text,{text=it.take(400);invalidate()},label={Text("内容（最多400字）")},enabled=!vm.busy,minLines=2)
        Row {FilterChip(enabled=!vm.busy,selected=kind=="reminder",onClick={kind="reminder";invalidate()},label={Text("到时提醒")});FilterChip(enabled=!vm.busy,selected=kind=="followup",onClick={kind="followup";invalidate()},label={Text("到时再问")})}
        Text("先核对时间，再确认保存。一次性发送，不调用模型；按确认的文字提醒或询问。")
        if(preview!=null) {
            HorizontalDivider();Text("核对结果：",style=MaterialTheme.typography.titleSmall);Text(preview.getString("timeLabel"));Text(preview.getString("text"))
            Text("${if(preview.optString("kind")=="followup")"到时询问" else "到时提醒"}；发送到上述会话。确认后不受随机主动联系时段或未回复上限限制。")
        }
        if(notice.isNotBlank())Text(notice,color=MaterialTheme.colorScheme.error)
        Text(vm.messagingNotice)
    }},confirmButton={TextButton(enabled=!vm.busy,onClick={try {
        if(preview==null){require(text.isNotBlank()){"请填写提醒内容。"};vm.messagingAction(JSONObject().put("action","reminder-preview").put("routeId",route.getString("id")).put("sender",sender).put("when",whenText).put("text",text.trim()).put("kind",kind))}
        else vm.messagingAction(qqReminderSavePayload(route,state,item,preview,requestId)){if(it)close()}
    }catch(e:IllegalArgumentException){notice=e.message.orEmpty()}}){Text(if(preview==null)"核对时间" else "确认并保存")}},dismissButton={TextButton(enabled=!vm.busy,onClick=close){Text("取消")}})
}
