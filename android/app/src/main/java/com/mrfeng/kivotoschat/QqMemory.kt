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

internal val qqMemoryCategories=listOf("profile" to "资料／称呼","preference" to "日常偏好","event" to "明确经历","note" to "手动记事")
internal fun qqMemorySavePayload(route:JSONObject,item:JSONObject?,sender:String,topic:String,text:String,category:String,revision:Int):JSONObject {
    val allowed=route.getJSONArray("allowedUsers")
    require((0 until allowed.length()).any {allowed.getString(it)==sender}){"请选择此绑定允许的QQ用户。"}
    require(topic.trim().length in 1..40 && text.trim().length in 1..240 && qqMemoryCategories.any {it.first==category}){"主题需为1–40字，内容需为1–240字。"}
    require(item==null || item.getString("sender")==sender){"不能把现有记忆改成另一个人的资料。"}
    return JSONObject().put("action","memory-save").put("routeId",route.getString("id")).put("revision",revision)
        .put("memoryId",item?.getString("id").orEmpty()).put("memoryRevision",item?.getInt("revision") ?: 0)
        .put("sender",sender).put("topic",topic.trim()).put("text",text.trim()).put("category",category)
}

@Composable
internal fun QqMemoryPanel(vm:ChatViewModel,route:JSONObject,close:()->Unit) {
    val id=route.getString("id")
    var filter by remember {mutableStateOf("all")}
    var search by remember {mutableStateOf("")}
    var showLimit by remember {mutableStateOf(30)}
    var editing by remember {mutableStateOf(false)}
    var editItem by remember {mutableStateOf<JSONObject?>(null)}
    var removing by remember {mutableStateOf<JSONObject?>(null)}
    var clear by remember {mutableStateOf(false)}
    var recallQuery by remember {mutableStateOf("")}
    var recallSender by remember {mutableStateOf(route.getJSONArray("allowedUsers").getString(0))}
    var recallOpen by remember {mutableStateOf(false)}
    val state=vm.messagingMemory?.takeIf {it.optString("routeId")==id}
    val revision=state?.optInt("revision",route.getInt("revision")) ?: route.getInt("revision")
    fun action(name:String,item:JSONObject?=null)=JSONObject().put("action",name).put("routeId",id).put("revision",revision).also {p->item?.let {p.put("memoryId",it.getString("id")).put("memoryRevision",it.getInt("revision"))}}
    LaunchedEffect(id){vm.messagingAction(action("memory-list"))}
    TaskPage("QQ长期记忆",close) {
        Text("${if(route.getString("kind")=="group")"群" else "私聊"} ${route.getString("peer")}",style=MaterialTheme.typography.titleMedium)
        val options=state?.optJSONObject("memory") ?: route.optJSONObject("memory")
        Text("仅管理本绑定的QQ记忆，不写入手机角色记忆或其他私聊／群。开关在绑定的编辑页。")
        Text(qqMemoryModeLabel(options?.optBoolean("enabled")==true,options?.optBoolean("autoUse")==true))
        val status=state?.optJSONObject("memoryStatus") ?: route.optJSONObject("memoryStatus")
        if(status?.optString("lastNotice").orEmpty().isNotBlank()) {
            Text("最近整理：${status?.optString("lastNotice")}")
            if((status?.optDouble("lastAt") ?: 0.0)>0)Text("来源消息时间："+java.text.SimpleDateFormat("MM-dd HH:mm",java.util.Locale.getDefault()).format(java.util.Date((status!!.optDouble("lastAt")*1000).toLong())))
        } else Text("暂无普通回复的自动整理结果；开启后聊新的内容，再刷新查看。")
        Text(vm.messagingNotice)
        Row {
            OutlinedButton(enabled=!vm.busy,onClick={vm.messagingAction(action("memory-list"))}){Text("刷新记忆")}
            TextButton(enabled=!vm.busy,onClick={editItem=null;editing=true}){Text("手动新增")}
        }
        Text("QQ可用“记住：内容”明确保存；/记忆 查看自己的编号；/忘记 编号 删除。日常自动整理复用正常回复请求，不单独调用模型。")
        TextButton(onClick={recallOpen=!recallOpen}){Text(if(recallOpen)"收起记忆检索核对" else "这句话会用到哪些记忆？")}
        if(recallOpen) {
            Text("只读预览实际长期记忆选择，不调用模型。可用的稳定资料与偏好会作为日常参考；待审核、已忘记或存在未核对冲突的旧说法不引用。这里只展示长期记忆部分，其他已授权角色资料仍独立参与回复。")
            if(route.getString("kind")=="group") {
                val allowed=route.getJSONArray("allowedUsers")
                for(i in 0 until allowed.length()){val user=allowed.getString(i);FilterChip(selected=recallSender==user,onClick={recallSender=user},label={Text("QQ $user")})}
            }
            OutlinedTextField(recallQuery,{recallQuery=it.take(500)},label={Text("例如：今晚吃什么？")})
            OutlinedButton(enabled=!vm.busy && recallQuery.isNotBlank(),onClick={vm.messagingAction(action("memory-preview").put("sender",recallSender).put("query",recallQuery))}){Text("只读检索预览")}
            vm.currentMemoryPreview(id)?.let {preview->
                Text("上次检索：QQ ${preview.optString("sender")} · ${preview.optString("query")}")
                val references=preview.optJSONArray("items")
                if(!preview.optBoolean("enabled"))Text("本绑定长期记忆开关未开启。")
                else if(references==null || references.length()==0)Text("没有选中可用长期记忆；请核对已有条目、所属用户和状态。")
                if(preview.optBoolean("conflicts"))Text("有旧记忆出现待核对的新说法，本次没有引用旧说法。")
                if(references!=null)for(i in 0 until references.length()){val reference=references.getJSONObject(i)
                    OutlinedCard(Modifier.fillMaxWidth()){Column(Modifier.padding(10.dp)) {
                        Text(reference.optString("topic"),style=MaterialTheme.typography.titleSmall)
                        SelectionContainer {Text(reference.optString("text"))}
                        Text("${reference.optString("source")} · ${reference.optString("time")}")
                    }}
                }
            }
        }
        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {listOf("all" to "全部","candidate" to "待审核","active" to "可用").forEach {(key,label)->FilterChip(selected=filter==key,onClick={filter=key;showLimit=30},label={Text(label)})}}
        OutlinedTextField(search,{search=it.take(100);showLimit=30},label={Text("搜索主题、正文或原话")},singleLine=true)
        val array=state?.optJSONArray("items")
        val items=if(array==null)emptyList() else (0 until array.length()).map {array.getJSONObject(it)}
        val visible=items.filter {(filter=="all" || it.optString("status")==filter) && (search.isBlank() || listOf("topic","body","source_quote").any {k->it.optString(k).contains(search,true)})}
        if(state!=null)Text("可用${items.count {it.optString("status")=="active"}}条 · 待审核${items.count {it.optString("status")=="candidate"}}条 · 容量上限${status?.optInt("capacity",200) ?: 200}条")
        if(state!=null && visible.isEmpty())Text(if(items.isEmpty())"尚无QQ长期记忆。开启后聊新的内容，或手动新增一条。" else "没有符合当前筛选的记忆。")
        visible.take(showLimit).forEach {item->OutlinedCard(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            val pending=item.getString("status")=="candidate"
            Text(item.getString("topic"),style=MaterialTheme.typography.titleMedium)
            Text("${if(pending)"待审核，不参与回复" else "可用"} · QQ ${item.getString("sender")} · ${item.getString("id").take(8)}")
            SelectionContainer {Text(item.getString("body"))}
            Text("来源："+when(item.getString("origin")){"manual"->"手机手动核对或修改";"reviewed"->"手机审核确认的本QQ消息";"explicit"->"用户在QQ明确要求保存";else->"本QQ消息，模型整理"})
            if(item.optString("source_quote").isNotBlank())SelectionContainer {Text("原话依据：${item.optString("source_quote")}")}
            if(item.optString("origin")=="manual" && item.optString("source_quote").isNotBlank())Text("内容经过手机核对或修改，可能与原引文不同。")
            if(pending && item.optString("conflicts_with").isNotBlank())Text("同主题已有不同说法；待核对期间不使用旧说法，确认此条会替换旧条目。")
            Text("更新于 "+java.text.SimpleDateFormat("yyyy-MM-dd HH:mm",java.util.Locale.getDefault()).format(java.util.Date((item.optDouble("updated")*1000).toLong())))
            Row {
                if(pending)TextButton(enabled=!vm.busy,onClick={vm.messagingAction(action("memory-approve",item))}){Text("确认并启用")}
                TextButton(enabled=!vm.busy,onClick={editItem=item;editing=true}){Text("修改")}
                if(pending)TextButton(enabled=!vm.busy,onClick={vm.messagingAction(action("memory-reject",item))}){Text("忽略候选")}
                else TextButton(enabled=!vm.busy,onClick={removing=item}){Text("忘记")}
            }
        }}}
        if(visible.size>showLimit)TextButton(onClick={showLimit+=30}){Text("继续显示本页记忆")}
        if(state?.has("offset")==true){
            val offset=state.optInt("offset");Text("本页${items.size}条 · 全部${state.optInt("total")}条；搜索与筛选作用于当前页。")
            Row{TextButton(enabled=!vm.busy&&offset>0,onClick={showLimit=30;vm.messagingAction(action("memory-list").put("offset",(offset-200).coerceAtLeast(0)))}){Text("上一页")};TextButton(enabled=!vm.busy&&state.optBoolean("hasMore"),onClick={showLimit=30;vm.messagingAction(action("memory-list").put("offset",offset+200))}){Text("下一页")}}
        }
        HorizontalDivider()
        Text("清空QQ聊天可保留长期记忆，也可选择同时清空。忘记一条后不再用它作长期记忆，并停止引用其来源轮；QQ客户端已有消息、手机已发布角色资料需分别管理。")
        TextButton(enabled=!vm.busy && items.isNotEmpty(),onClick={clear=true}){Text("清空本绑定QQ长期记忆")}
    }
    if(editing)QqMemoryEditor(vm,route,editItem,revision){editing=false}
    removing?.let {item->AlertDialog(onDismissRequest={if(!vm.busy)removing=null},title={Text("忘记这条QQ记忆？")},text={Text("删除这条长期记忆及保存的原话摘录，并移除同来源话题；不删除QQ客户端原消息，也不修改手机本体记忆。已发送的消息不会撤回。")},confirmButton={TextButton(enabled=!vm.busy,onClick={vm.messagingAction(action("memory-forget",item)){if(it)removing=null}}){Text("确认忘记")}},dismissButton={TextButton(enabled=!vm.busy,onClick={removing=null}){Text("取消")}})}
    if(clear)AlertDialog(onDismissRequest={if(!vm.busy)clear=false},title={Text("清空此绑定的QQ长期记忆？")},text={Text("清除这里的可用条目、候选和原话摘录，同时清空话题摘要以免旧说法被重新引用。手机角色记忆和QQ客户端原消息保留；新的记忆只从之后的新消息整理。")},confirmButton={TextButton(enabled=!vm.busy,onClick={vm.messagingAction(action("memory-clear")){if(it)clear=false}}){Text("确认清空")}},dismissButton={TextButton(enabled=!vm.busy,onClick={clear=false}){Text("取消")}})
}

@Composable
private fun QqMemoryEditor(vm:ChatViewModel,route:JSONObject,item:JSONObject?,revision:Int,close:()->Unit) {
    val allowed=route.getJSONArray("allowedUsers");val users=(0 until allowed.length()).map {allowed.getString(it)}
    var sender by remember(item){mutableStateOf(item?.getString("sender") ?: users.first())}
    var topic by remember(item){mutableStateOf(item?.getString("topic").orEmpty())}
    var text by remember(item){mutableStateOf(item?.getString("body").orEmpty())}
    var category by remember(item){mutableStateOf(item?.getString("category") ?: "note")}
    var choosing by remember {mutableStateOf(false)}
    var notice by remember {mutableStateOf("")}
    AlertDialog(onDismissRequest={if(!vm.busy)close()},title={Text(if(item==null)"新增QQ长期记忆" else "核对并修改QQ记忆")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        if(item==null && users.size>1)Box {OutlinedButton(onClick={choosing=true}){Text("所属用户：$sender")};DropdownMenu(expanded=choosing,onDismissRequest={choosing=false}){users.forEach {user->DropdownMenuItem(text={Text(user)},onClick={sender=user;choosing=false})}}} else Text("所属QQ：$sender")
        OutlinedTextField(topic,{topic=it.take(40)},label={Text("主题（最多40字）")},enabled=!vm.busy)
        OutlinedTextField(text,{text=it.take(240)},label={Text("记忆内容（最多240字）")},enabled=!vm.busy)
        qqMemoryCategories.chunked(2).forEach {row->Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){row.forEach {(key,label)->FilterChip(selected=category==key,onClick={category=key},label={Text(label)})}}}
        Text("保存后标记为手机已核对的可用记忆；这只改变本QQ绑定，不发送QQ消息或调用模型。")
        if(notice.isNotBlank())Text(notice)
    }},confirmButton={TextButton(enabled=!vm.busy,onClick={try {vm.messagingAction(qqMemorySavePayload(route,item,sender,topic,text,category,revision)){if(it)close()}}catch(e:IllegalArgumentException){notice=e.message.orEmpty()}}){Text("保存并启用")}},dismissButton={TextButton(enabled=!vm.busy,onClick=close){Text("取消")}})
}
