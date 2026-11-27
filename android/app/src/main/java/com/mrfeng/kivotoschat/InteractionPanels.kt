package com.mrfeng.kivotoschat

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

@Composable private fun InteractionMark(){
    val color=MaterialTheme.colorScheme.primary
    Surface(shape=RoundedCornerShape(14.dp),color=MaterialTheme.colorScheme.primaryContainer){
        Canvas(Modifier.size(44.dp).padding(9.dp)){
            drawLine(color,Offset(size.width*.2f,size.height*.6f),Offset(size.width*.8f,size.height*.6f),2.dp.toPx())
            listOf(.2f,.5f,.8f).forEachIndexed{i,x->drawCircle(color,size.width*.105f,Offset(size.width*x,size.height*(if(i==1).25f else .55f)))}
            drawLine(color,Offset(size.width*.2f,size.height*.55f),Offset(size.width*.5f,size.height*.25f),1.5.dp.toPx())
            drawLine(color,Offset(size.width*.8f,size.height*.55f),Offset(size.width*.5f,size.height*.25f),1.5.dp.toPx())
        }
    }
}
@Composable private fun InteractionPanel(title:String,subtitle:String,close:()->Unit,footer:@Composable ()->Unit={},content:@Composable ColumnScope.()->Unit){
    val height=(LocalConfiguration.current.screenHeightDp*.91f).dp
    androidx.compose.ui.window.Dialog(onDismissRequest=close,properties=androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth=false)){
        Surface(Modifier.padding(horizontal=12.dp).widthIn(max=720.dp).fillMaxWidth().heightIn(max=height),shape=RoundedCornerShape(28.dp),tonalElevation=6.dp){
            Column(Modifier.fillMaxWidth()){
                Row(Modifier.fillMaxWidth().padding(start=20.dp,top=20.dp,end=10.dp,bottom=16.dp),verticalAlignment=Alignment.CenterVertically){
                    InteractionMark();Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)){Text(title,style=MaterialTheme.typography.titleLarge);Text(subtitle,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=2)}
                    IconButton(onClick=close,modifier=Modifier.semantics{contentDescription="关闭互动面板"}){Text("×",style=MaterialTheme.typography.headlineSmall)}
                }
                content()
                footer()
            }
        }
    }
}
@Composable private fun InteractionTabs(tabs:List<String>,tab:Int,select:(Int)->Unit){
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal=20.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)){
        tabs.forEachIndexed{i,title->FilterChip(selected=tab==i,onClick={select(i)},label={Text(title)})}
    }
}
@Composable private fun InteractionSection(title:String,hint:String="",content:@Composable ColumnScope.()->Unit){
    Card(Modifier.fillMaxWidth(),shape=RoundedCornerShape(20.dp),colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surfaceContainerLow)){
        Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
            if(title.isNotBlank())Text(title,style=MaterialTheme.typography.titleSmall)
            if(hint.isNotBlank())Text(hint,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            content()
        }
    }
}
@Composable private fun InteractionSwitch(title:String,hint:String,checked:Boolean,change:(Boolean)->Unit){
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
        Column(Modifier.weight(1f).padding(end=12.dp)){Text(title,style=MaterialTheme.typography.bodyLarge);if(hint.isNotBlank())Text(hint,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)}
        Switch(checked,change)
    }
}
private fun interactionClock(time:Long)=java.text.SimpleDateFormat("HH:mm:ss",java.util.Locale.getDefault()).format(java.util.Date(time))
private fun remainingInteraction(time:Long,now:Long):String{val seconds=((time-now).coerceAtLeast(0)+999)/1000;return if(seconds>=60)"${seconds/60}分${seconds%60}秒"else"${seconds}秒"}

@Composable internal fun InteractionSettingsDialog(vm:ChatViewModel,c:Conversation,close:()->Unit){
    val world=c.interaction.kind=="world"
    var tab by rememberSaveable(c.id){mutableIntStateOf(0)}
    var enabled by remember(c.id){mutableStateOf(c.interaction.enabled)}
    var continuous by remember(c.id){mutableStateOf(c.interaction.continuous)}
    var background by remember(c.id){mutableStateOf(c.interaction.background)}
    var beats by remember(c.id){mutableIntStateOf(c.interaction.beats)}
    var rounds by remember(c.id){mutableIntStateOf(c.interaction.rounds)}
    var limit by remember(c.id){mutableStateOf(c.interaction.messageLimit.takeIf{it>0}?.toString() ?: "30")}
    var blend by remember(c.id){mutableStateOf(c.interaction.blendMemories)};var sync by remember(c.id){mutableStateOf(c.interaction.syncToRoles)}
    var images by remember(c.id){mutableStateOf(c.interaction.allowImages)}
    var slow by remember(c.id){mutableIntStateOf(c.interaction.slowMessages)}
    var lowMin by remember(c.id){mutableStateOf(c.interaction.idleMinSeconds.toString())}
    var lowMax by remember(c.id){mutableStateOf(c.interaction.idleMaxSeconds.toString())}
    var link by remember(c.id){mutableStateOf(c.interaction.linkPrivate)}
    var gap by remember(c.id){mutableStateOf(c.interaction.privateGapMinutes.toString())}
    var living by remember(c.id){mutableStateOf(c.interaction.livingLinks)}
    var library by remember(c.id){mutableStateOf(c.interaction.allowLibrary)}
    var npcs by remember(c.id){mutableStateOf(c.interaction.allowNpcs)}
    var name by remember(c.id){mutableStateOf(c.name)}
    var premise by remember(c.id){mutableStateOf(c.persona)}
    val min=lowMin.toIntOrNull();val max=lowMax.toIntOrNull()
    val timing=min!=null&&max!=null&&min in 10..3600&&max in min..7200
    val valid=(continuous||limit.toIntOrNull() in 1..500)&&timing&&(world||gap.toIntOrNull() in 0..60)&&(!world||name.isNotBlank())
    val scrolls=List(4){rememberScrollState()};val context=LocalContext.current
    InteractionPanel("互动设置",c.name,close,footer={
        HorizontalDivider()
        Row(Modifier.fillMaxWidth().padding(16.dp),horizontalArrangement=Arrangement.spacedBy(12.dp)){
            OutlinedButton(onClick=close,modifier=Modifier.weight(1f)){Text("取消")}
            Button(enabled=valid&&!vm.busy,onClick={
                val settings=c.interaction.copy(enabled=if(world)true else enabled,continuous=continuous,background=background,beats=beats,rounds=rounds,messageLimit=limit.toIntOrNull() ?: 30,allowImages=images,blendMemories=blend,syncToRoles=sync,slowMessages=slow,idleMinSeconds=min ?: 30,idleMaxSeconds=max ?: 120,linkPrivate=link,privateGapMinutes=gap.toIntOrNull() ?: 5,livingLinks=living,allowLibrary=library,allowNpcs=npcs)
                vm.configureInteraction(c.id,settings,vm.interactionActive(c.id)&&settings.enabled,if(world)name else null,if(world)premise else null);close()
            },modifier=Modifier.weight(1f)){Text("保存设置")}
        }
    }){
        InteractionTabs(listOf("节奏","联动",if(world)"世界"else"成员","后台"),tab,{tab=it})
        Column(Modifier.weight(1f,false).verticalScroll(scrolls[tab]).padding(20.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
            when(tab){
                0->{
                    InteractionSection("运行方式"){
                        if(!world)InteractionSwitch("启用自由互动","用户插话后，会根据新消息重新安排。",enabled,{enabled=it})
                        Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){
                            FilterChip(!continuous,{continuous=false},label={Text("有限条数")})
                            FilterChip(continuous,{continuous=true},label={Text("持续互动")})
                        }
                        if(!continuous){OutlinedTextField(limit,{limit=it.filter(Char::isDigit).take(3)},label={Text("本次累计消息数 · 1—500")},singleLine=true);Text("累计发到指定条数就结束，不是每一轮都重新计数。",style=MaterialTheme.typography.bodySmall)}
                        else Text("不等老师回复，直到手动暂停或划掉应用。",style=MaterialTheme.typography.bodySmall)
                    }
                    InteractionSection("聊天气氛","预设会调整条数与慢聊时段，下面仍可单独修改。"){
                        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                            OutlinedButton(onClick={beats=10;slow=2;lowMin="60";lowMax="180"}){Text("安静陪伴")}
                            OutlinedButton(onClick={beats=20;slow=3;lowMin="30";lowMax="120"}){Text("自然起伏")}
                            OutlinedButton(onClick={beats=40;slow=4;lowMin="15";lowMax="45"}){Text("热闹一点")}
                        }
                        Text("热聊每段最多 $beats 条");Slider(beats.toFloat(),{beats=it.toInt()},valueRange=1f..60f,steps=58)
                        Text("慢聊每段建议 1—$slow 条");Slider(slow.toFloat(),{slow=it.toInt()},valueRange=1f..6f,steps=4)
                        Text("慢聊会把少量接话分散发出，不是发完后一整段沉默。模型生成和网络耗时另计。",style=MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){
                            OutlinedTextField(lowMin,{lowMin=it.filter(Char::isDigit).take(4)},Modifier.weight(1f),label={Text("最短秒数")},singleLine=true)
                            OutlinedTextField(lowMax,{lowMax=it.filter(Char::isDigit).take(4)},Modifier.weight(1f),label={Text("最长秒数")},singleLine=true)
                        }
                        if(!timing)Text("最短10—3600秒，最长不小于最短且不超过7200秒。",color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)
                    }
                }
                1->{
                    InteractionSection("共同记忆与场景"){RoomMemorySwitches(blend,sync,{blend=it},{sync=it});Text("保存后可在互动概览生成并审核场景草稿。开关不删除个人记忆、群记忆或已有同步副本。",style=MaterialTheme.typography.bodySmall)}
                    InteractionSection("图片分享"){InteractionSwitch("角色可自主找图并附图","所有群成员均可使用；复用现有公开素材检索，附真实图片与来源。检索可能产生已有搜索API费用，图片获取失败会单独提示。",images,{images=it})}
                    InteractionSection("让话题有后续"){
                        InteractionSwitch("话题回访与角色状态","从已说过的话建立线索，过一会儿自然接着聊。",living,{living=it})
                        Text("群聊中，人物可以表达忙着、在听或暂离，之后回来接话。状态只是角色聊天设定，不代表真实设备在线。",style=MaterialTheme.typography.bodySmall)
                    }
                    if(!world)InteractionSection("群聊与私聊"){
                        InteractionSwitch("群话题触发私聊","不占原主动联系额度；不会把你的私下回复公开。",link,{link=it})
                        OutlinedTextField(gap,{gap=it.filter(Char::isDigit).take(2)},label={Text("同一角色私聊间隔 · 分钟")},supportingText={Text("0—60分钟；0为不加额外间隔。")},singleLine=true)
                        if(gap.toIntOrNull() !in 0..60)Text("请填写0—60分钟。",color=MaterialTheme.colorScheme.error)
                    }
                }
                2->{
                    if(world){
                        InteractionSection("世界背景"){
                            OutlinedTextField(name,{name=it.take(80)},label={Text("世界名称")})
                            OutlinedTextField(premise,{premise=it.take(6000)},label={Text("背景与当前情境")},minLines=4)
                        }
                        InteractionSection("人物出入场"){
                            InteractionSwitch("从角色库合理入场","不会带入人物的私人聊天。",library,{library=it})
                            InteractionSwitch("允许临时配角","临时配角不会加入角色列表。",npcs,{npcs=it})
                        }
                    }else InteractionSection("${c.members.size}位群成员","群成员从聊天“更多 → 群设置”增减，最多50位。"){
                        Text(c.members.joinToString("、"){it.name},style=MaterialTheme.typography.bodyMedium)
                        Text("人物不必轮流发言，允许同一角色多次接话；见闻与话题来源可在互动面板查看。",style=MaterialTheme.typography.bodySmall)
                    }
                }
                3->InteractionSection("后台运行"){
                    InteractionSwitch("后台与锁屏继续","持续运行会产生模型调用费用。",background,{background=it})
                    Text("断网或格式失败会自动恢复检查。暂停、通知中的停止，或从最近任务划掉应用会结束互动。手机系统仍可能限制后台进程。",style=MaterialTheme.typography.bodyMedium)
                    OutlinedButton(onClick={runCatching{context.startActivity(android.content.Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))}}){Text("打开系统后台设置")}
                }
            }
        }
    }
}

@Composable internal fun InteractionActivity(vm:ChatViewModel,c:Conversation,open:()->Unit){
    vm.interactionRevision
    var hidden by rememberSaveable(c.id,c.interaction.version){mutableStateOf(false)}
    if (interactionPaymentBlocked(vm.interactionRow(c.id)) && !vm.interactionActive(c.id)) {
        TextButton(onClick = open) { Text("互动已暂停 · HTTP 402 计费异常") }
        return
    }
    if(!vm.interactionActive(c.id))return
    val waitingForInput = vm.interactionWaitingForInput(c.id,c.mode)
    if(hidden && !waitingForInput)return
    val state = if(waitingForInput)"waiting-input" else vm.interactionRow(c.id)?.optString("state").orEmpty()
    Surface(Modifier.fillMaxWidth().padding(horizontal=12.dp),shape=RoundedCornerShape(16.dp),color=MaterialTheme.colorScheme.surfaceContainer){
        Row(Modifier.padding(start=12.dp),verticalAlignment=Alignment.CenterVertically){
            Surface(Modifier.size(7.dp),shape=CircleShape,color=MaterialTheme.colorScheme.primary){}
            Text(interactionStatusTitle(true,state),Modifier.weight(1f).padding(start=8.dp),style=MaterialTheme.typography.labelMedium,maxLines=1)
            IconButton(onClick={vm.pauseManualInteraction(c.id)},modifier=Modifier.size(40.dp).semantics{contentDescription="暂停自由互动"}){Text("Ⅱ")}
            TextButton(onClick=open){Text("查看")}
            if(!waitingForInput)IconButton(onClick={hidden=true},modifier=Modifier.semantics{contentDescription="隐藏互动状态"}){Text("×")}
        }
    }
}
@Composable internal fun InteractionDetailsDialog(vm:ChatViewModel,c:Conversation,settings:()->Unit,close:()->Unit){
    vm.interactionRevision;vm.groupPrivateRevision
    val row=vm.interactionRow(c.id);val active=vm.interactionActive(c.id);val state=row?.optString("state").orEmpty()
    var tab by rememberSaveable(c.id){mutableIntStateOf(0)};val scrolls=List(4){rememberScrollState()}
    val now by produceState(System.currentTimeMillis()){while(true){delay(1000);value=System.currentTimeMillis()}}
    var memoryScene by remember(c.id){mutableStateOf(false)}
    if(memoryScene)RoomSceneDraftDialog(vm,c.id,{memoryScene=false})
    var raw by remember(c.id){mutableStateOf(false)}
    if(raw)AlertDialog(onDismissRequest={raw=false},title={Text("本段原返回")},text={SelectionContainer{Text(row?.optString("raw").orEmpty().ifBlank{"尚无已保存正文。"},Modifier.heightIn(max=440.dp).verticalScroll(rememberScrollState()))}},confirmButton={TextButton(onClick={raw=false}){Text("返回")}})
    InteractionPanel(if(c.interaction.kind=="world")"自由世界"else"多人互动",c.name,close){
        InteractionTabs(listOf("概览","人物","联动","记录"),tab,{tab=it})
        Column(Modifier.weight(1f,false).verticalScroll(scrolls[tab]).padding(20.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
            when(tab){
                0->{
                    Card(shape=RoundedCornerShape(22.dp),colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.secondaryContainer)){
                        Column(Modifier.fillMaxWidth().padding(18.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                            Text(interactionStatusTitle(active,state),style=MaterialTheme.typography.headlineSmall)
                            Text(when(state){"waiting-input"->"发送、清空草稿或离开聊天后，互动会继续。";"slow"->"少量接话正在分散发出，人物也可以安静听一会儿。";"recovering"->"这次连接暂未完成，系统会继续检查。";"waiting-task"->"你的消息和任务优先，完成后会继续交流。";else->if(c.interaction.continuous)"角色可以聊自己的事，不必等老师回复。"else if(c.interaction.messageLimit>0)"有限互动 · 本次累计${c.interaction.messageLimit}条"else"有限互动 · 最多${c.interaction.rounds}轮"},style=MaterialTheme.typography.bodyMedium)
                            if(active&&(row?.optLong("nextAt") ?: 0)>now)Text((if(state=="slow")"预计下一条 · "else if(state=="recovering")"下次恢复检查 · "else"下一段 · ")+remainingInteraction(row!!.getLong("nextAt"),now),style=MaterialTheme.typography.labelLarge)
                            if(active&&state in setOf("planning","waiting"))LinearProgressIndicator(Modifier.fillMaxWidth())
                            Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){
                                if(active)Button(onClick={vm.pauseManualInteraction(c.id)},modifier=Modifier.weight(1f)){Text("暂停互动")}
                                else Button(enabled=!vm.busy,onClick={if(!c.interaction.continuous)vm.continueFiniteInteraction(c.id)else if(interactionEnabled(c))vm.continueInteraction(c.id)else vm.configureInteraction(c.id,c.interaction.copy(enabled=true),true)},modifier=Modifier.weight(1f)){Text(if(state=="paused")"继续互动"else"开始互动")}
                                OutlinedButton(onClick=settings,modifier=Modifier.weight(1f)){Text("调整设置")}
                            }
                        }
                    }
                    if (lowIntensityEligible(c)) InteractionSection("在线陪伴") {
                        val paused = vm.onlineGroupPaused(c.id)
                        Text(vm.onlineGroupStatus(c, android.os.SystemClock.elapsedRealtime()),
                            style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = { vm.setOnlineGroupPaused(c.id, !paused) }) {
                            Text(if (paused) "恢复本群在线陪伴" else "暂停本群在线陪伴")
                        }
                    }
                    InteractionSection("共同场景与记忆"){
                        Text("记忆综合：${if(c.interaction.blendMemories)"已开启"else"未开启"} · 同步到角色：${if(c.interaction.syncToRoles)"仅同步开启后的新内容"else"未开启"}",style=MaterialTheme.typography.bodySmall)
                        TextButton(onClick={memoryScene=true}){Text(if(c.interaction.memorySceneDraft.isBlank())"生成并审核共同场景"else"查看共同场景草稿")}
                        Text("在调整设置→联动中修改两个开关；自由世界与群聊使用相同互动机制。",style=MaterialTheme.typography.bodySmall)
                    }
                    InteractionSection("这一刻"){
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                            Column(Modifier.weight(1f)){Text(interactionRoster(c,vm.conversations).count{it.present}.toString(),style=MaterialTheme.typography.headlineSmall);Text("在场人物",style=MaterialTheme.typography.bodySmall)}
                            Column(Modifier.weight(1f)){Text((row?.optInt("cursor") ?: 0).toString(),style=MaterialTheme.typography.headlineSmall);Text("本段已发",style=MaterialTheme.typography.bodySmall)}
                            Column(Modifier.weight(1f)){Text(supportedInteractionTopics(c).count{it.completedBy.isBlank()}.toString(),style=MaterialTheme.typography.headlineSmall);Text("待续话题",style=MaterialTheme.typography.bodySmall)}
                        }
                        Text("${if(c.interaction.continuous)"持续互动"else"有限互动"} · ${if(c.interaction.background)"允许后台"else"仅前台"} · 每段最多${c.interaction.beats}条",style=MaterialTheme.typography.bodySmall)
                        if(!active){
                            OutlinedButton(enabled=!vm.busy,onClick={vm.startFiniteInteraction(c.id,c.interaction.messageLimit.takeIf{it>0} ?: 30)}){Text("有限互动 · ${c.interaction.messageLimit.takeIf{it>0} ?: 30} 条")}
                            TextButton(enabled=!vm.busy,onClick={vm.startContinuousInteraction(c.id)}){Text("开始持续互动 · 无总轮数上限")}
                        }
                        if(!c.interaction.continuous&&c.interaction.messageLimit>0)Text("本次进度：${row?.optInt("sessionPublished") ?: 0}/${c.interaction.messageLimit}条",style=MaterialTheme.typography.labelLarge)
                    }
                    if(state=="recovering"||state=="paused")InteractionSection("当前原因"){
                        Text(row?.optString("error").orEmpty().ifBlank{"可点继续互动重新安排。"},style=MaterialTheme.typography.bodySmall)
                        TextButton(onClick={tab=3}){Text("查看运行记录")}
                    }
                }
                1->InteractionPeople(vm,c,now)
                2->{
                    InteractionSection("话题有后续",if(c.interaction.livingLinks)"角色提过的约定和想继续聊的事，保留公开原话依据。"else"可在设置 → 联动中开启话题回访。"){
                        val topics=supportedInteractionTopics(c).takeLast(12)
                        if(topics.isEmpty())Text("还没有待续话题。人物在实际发言中约好稍后再聊时，会出现在这里。",style=MaterialTheme.typography.bodyMedium)
                        topics.asReversed().forEach{t->
                            val person=interactionRoster(c,vm.conversations).firstOrNull{it.id==t.actor}
                            Text(person?.name.orEmpty()+" · "+if(t.completedBy.isNotBlank())"已接续"else if(t.due<=now)"可自然提起"else remainingInteraction(t.due,now)+"后",style=MaterialTheme.typography.labelLarge)
                            Text(t.text,style=MaterialTheme.typography.bodyMedium)
                            TextButton(onClick={vm.openConversationMessage(c.id,c.mode,t.source)}){Text("查看原话")}
                            HorizontalDivider()
                        }
                    }
                    if(c.members.isNotEmpty())InteractionSection("从群聊到私聊","不占原主动联系额度。你的私下回复不会自动公开。"){
                        val rows=vm.groupPrivateRows(c.id).takeLast(8)
                        if(rows.isEmpty())Text("尚无群话题私聊。遇到适合单独聊的事情，角色可自然发起。",style=MaterialTheme.typography.bodyMedium)
                        rows.asReversed().forEach{j->
                            val role=vm.conversations.firstOrNull{it.id==j.optString("target")}
                            Text((role?.name ?: "已删除角色")+" · "+when(j.optString("state")){"sent"->"已发私聊";"queued"->"等待${remainingInteraction(j.optLong("due"),now)}";"superseded"->"已合并新话题";"cancelled"->"已取消";else->"未完成"},style=MaterialTheme.typography.labelLarge)
                            if(j.optString("reason").isNotBlank())Text(j.optString("reason"),style=MaterialTheme.typography.bodySmall)
                            if(role!=null&&j.optString("state")=="sent")TextButton(onClick={vm.openConversationMessage(role.id,"dialogue",groupPrivateMessageId(j))}){Text("打开私聊")}
                        }
                    }
                }
                3->{
                    InteractionSection("运行记录"){
                        Text("后台服务："+if(InteractionBackground.running)"运行中"else"未运行",style=MaterialTheme.typography.bodyMedium)
                        val context=LocalContext.current
                        if(!InteractionBackground.running)Text("前台互动可独立运行。"+InteractionBackground.lastError(context).let{if(it.isBlank())"目前没有后台启动错误记录。"else"后台原因：$it"},style=MaterialTheme.typography.bodySmall)
                        if(row==null)Text("尚未建立互动请求，请在概览点击开始互动。",style=MaterialTheme.typography.bodySmall)
                        if(row?.optString("error")?.isNotBlank()==true)Text("当前原因："+row.optString("error"),style=MaterialTheme.typography.bodySmall)
                        if(row!=null){Text("后端："+if(row.optString("backend")=="hermes")"主电脑 Hermes"else"当前 API",style=MaterialTheme.typography.bodySmall)
                            if(row.optString("requestFormat")=="prompt-json")Text("请求方式：文本响应＋应用端JSON解析（未开启接口强制JSON）",style=MaterialTheme.typography.bodySmall)
                            Text("阶段："+when(row.optString("phase")){"preparing-context"->"整理互动上下文";"waiting-for-api"->"等待 API 返回";"waiting-for-hermes"->"等待 Hermes 原结果";"parsing-reply"->"解析已收到的正文";else->interactionStatusTitle(active,state)},style=MaterialTheme.typography.bodySmall)
                            Text("本段请求 ${row.optInt("requestAttempts")} 次 · 已收到 ${row.optInt("receivedChars")} 字符",style=MaterialTheme.typography.bodySmall)
                            if(row.optLong("updatedAt")>0)Text("最后更新："+interactionClock(row.getLong("updatedAt")),style=MaterialTheme.typography.bodySmall)}
                        if(active&&c.interaction.background&&!InteractionBackground.running)OutlinedButton(onClick={vm.retryInteractionBackground(c.id)}){Text("重试启动后台运行")}
                        Text("原编号："+row?.optString("remoteId").orEmpty(),style=MaterialTheme.typography.bodySmall)
                        if((row?.optInt("recoveryCount") ?: 0)>0)Text("自动恢复检查 ${row?.optInt("recoveryCount")} 次\n最近原因：${row?.optString("lastError")}",style=MaterialTheme.typography.bodySmall)
                        if(row?.optString("reason")?.isNotBlank()==true)Text(row.optString("reason"),style=MaterialTheme.typography.bodySmall)
                        if(row?.optString("raw")?.isNotBlank()==true)OutlinedButton(onClick={raw=true}){Text("查看原返回 · 不重新生成")}
                        if(!active&&state=="paused"&&row?.has("plan")==true)TextButton(enabled=!vm.busy,onClick={vm.continueInteraction(c.id,true)}){Text("继续已保存的原计划")}
                    }
                    InteractionSection("最近的交流"){
                        c.messages.filter{!it.mine&&it.detail.startsWith("interaction:")}.takeLast(8).asReversed().forEach{m->
                            Text(m.speaker+" · "+interactionClock(m.time),style=MaterialTheme.typography.labelLarge)
                            Text(m.text.take(180),style=MaterialTheme.typography.bodySmall)
                            TextButton(onClick={vm.openConversationMessage(c.id,m.mode,m.id)}){Text("回到这条消息")}
                        }
                    }
                }
            }
        }
    }
}
@Composable private fun InteractionPeople(vm:ChatViewModel,c:Conversation,now:Long){
    var query by rememberSaveable(c.id){mutableStateOf("")};var expanded by rememberSaveable(c.id){mutableStateOf("")}
    OutlinedTextField(query,{query=it},Modifier.fillMaxWidth(),label={Text("查找人物")},singleLine=true)
    val notes=supportedInteractionMemories(c)
    interactionRoster(c,vm.conversations).filter{it.name.contains(query,true)}.forEach{actor->
        InteractionSection(""){
            Row(verticalAlignment=Alignment.CenterVertically){
                RoleAvatar(actor.name,actor.avatarId);Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)){Text(actor.name,style=MaterialTheme.typography.titleSmall);Text(if(c.interaction.kind=="world"){if(actor.present)"在场 · "+actor.location else"不在场"}else interactionPresenceLabel(c,actor.id,now),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.primary)}
                TextButton(onClick={expanded=if(expanded==actor.id)""else actor.id}){Text(if(expanded==actor.id)"收起"else"见闻")}
            }
            currentInteractionPresence(c,actor.id,now)?.let{Text(it.note+" · 约"+remainingInteraction(it.until,now),style=MaterialTheme.typography.bodySmall)}
            if(expanded==actor.id){
                val seen=notes.filter{actor.id in it.observers}.takeLast(5)
                if(seen.isEmpty())Text("尚无已发布的见闻。",style=MaterialTheme.typography.bodySmall)
                seen.forEach{Text(it.text,style=MaterialTheme.typography.bodySmall)}
                val peers=groupConnections(c,actor.id);repeat(peers.length()){i->val p=peers.getJSONObject(i);Text("与${p.optString("peerName")}相邻接话 ${p.optInt("adjacentExchanges")} 次",style=MaterialTheme.typography.labelMedium)}
            }
        }
    }
}
