package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.json.JSONObject

@Composable
internal fun QqRouteEditor(vm:ChatViewModel,c:Conversation,initial:JSONObject?,close:()->Unit) {
    val id=remember(initial?.optString("id")){initial?.getString("id") ?: java.util.UUID.randomUUID().toString()}
    var submitting by remember(id){mutableStateOf(false)}
    var kind by remember {mutableStateOf(initial?.getString("kind") ?: "private")}
    var peer by remember {mutableStateOf(initial?.getString("peer") ?: "")}
    var users by remember {mutableStateOf(initial?.optJSONArray("allowedUsers")?.let {rows->(0 until rows.length()).joinToString(","){rows.getString(it)}} ?: "")}
    var enabled by remember {mutableStateOf(initial?.getBoolean("enabled") ?: false)}
    var include by remember {mutableStateOf(initial?.optBoolean("includeReferences") ?: false)}
    var replyBackend by remember {mutableStateOf(initial?.optString("replyBackend","deepseek") ?: "deepseek")}
    var limit by remember {mutableStateOf((initial?.optInt("dailyLimit",50) ?: 50).toString())}
    var pythonWorkshop by remember {mutableStateOf(initial?.optBoolean("pythonWorkshop") ?: false)}
    var mediaEnabled by remember {mutableStateOf(initial?.optBoolean("mediaEnabled") ?: false)}
    var retries by remember {mutableStateOf(initial?.optInt("generationRetries",2) ?: 2)}
    var faceSending by remember {mutableStateOf(initial?.optBoolean("faceSending") ?: false)}
    var stickerSending by remember {mutableStateOf(initial?.optBoolean("stickerSending") ?: false)}
    var stickerCollect by remember {mutableStateOf(initial?.optBoolean("stickerCollect") ?: false)}
    var visualCollect by remember {mutableStateOf(initial?.optBoolean("stickerVisualCollect") ?: false)}
    var expressionEvery by remember {mutableStateOf((initial?.optInt("expressionEvery",3) ?: 3).toString())}
    val pro=remember(initial?.optString("id")){initial?.optJSONObject("proactive")}
    var proactive by remember {mutableStateOf(pro?.optBoolean("enabled") ?: false)}
    var proMin by remember {mutableStateOf((pro?.optInt("min",60) ?: 60).toString())}
    var proMax by remember {mutableStateOf((pro?.optInt("max",180) ?: 180).toString())}
    var proStart by remember {mutableStateOf((pro?.optInt("start",9) ?: 9).toString())}
    var proEnd by remember {mutableStateOf((pro?.optInt("end",22) ?: 22).toString())}
    var proStartMinute by remember {mutableStateOf(pro?.optInt("startMinute",0) ?: 0)}
    var proEndMinute by remember {mutableStateOf(pro?.optInt("endMinute",0) ?: 0)}
    var proLimit by remember {mutableStateOf((pro?.optInt("limit",5) ?: 5).toString())}
    var proUnanswered by remember {mutableStateOf((pro?.optInt("maxUnanswered",2) ?: 2).toString())}
    var proFocus by remember {mutableStateOf(pro?.optString("focus").orEmpty())}
    var groupConsent by remember {mutableStateOf(pro?.optBoolean("groupConsent") ?: false)}
    val turns=remember(initial?.optString("id")){initial?.optJSONObject("turns")}
    var mergeEnabled by remember {mutableStateOf((turns?.optInt("mergeSeconds",0) ?: 0)>0)}
    var mergeDelay by remember {mutableStateOf((turns?.optInt("mergeSeconds",4)?.takeIf {it>0} ?: 4).toString())}
    var judgeTurn by remember {mutableStateOf(turns?.optBoolean("judgeEnabled") ?: true)}
    var multiSend by remember {mutableStateOf(turns?.optBoolean("multiSend") ?: false)}
    var maxParts by remember {mutableStateOf((turns?.optInt("maxParts",3) ?: 3).toString())}
    var partGap by remember {mutableStateOf((turns?.optInt("gapSeconds",1) ?: 1).toString())}
    var randomExtra by remember {mutableStateOf(turns?.optInt("randomExtra",0) ?: if(initial==null)2 else 0)}
    val eventInitial=remember(initial?.optString("id")){initial?.optJSONObject("events")}
    var eventsEnabled by remember {mutableStateOf(eventInitial?.optBoolean("enabled") ?: false)}
    var eventsLimit by remember {mutableStateOf((eventInitial?.optInt("limit",3) ?: 3).toString())}
    var eventsChance by remember {mutableStateOf(eventInitial?.optInt("chance",50) ?: 50)}
    var eventsKinds by remember {mutableStateOf(eventInitial?.optJSONArray("kinds")?.let {rows->(0 until rows.length()).map {rows.getString(it)}} ?: listOf("thought","game","callback"))}
    var eventsTopics by remember {mutableStateOf(eventInitial?.optString("topics") ?: "猫，星空，风景")}
    val memory=remember(initial?.optString("id")){initial?.optJSONObject("memory")}
    var memoryEnabled by remember {mutableStateOf(memory?.optBoolean("enabled") ?: (initial==null))}
    var memoryAutoUse by remember {mutableStateOf(memory?.optBoolean("autoUse") ?: (initial==null))}
    var contextEnabled by remember {mutableStateOf(initial?.optJSONObject("context")?.optBoolean("enabled") ?: false)}
    var remindersEnabled by remember {mutableStateOf(initial?.optJSONObject("reminders")?.optBoolean("enabled") ?: false)}
    var reminderGroupConsent by remember {mutableStateOf(initial?.optJSONObject("reminders")?.optBoolean("groupConsent") ?: false)}
    var notice by remember {mutableStateOf("")}
    TaskPage(if(initial==null)"绑定 QQ 会话到"+c.name else "更新绑定与角色资料",{if(!submitting)close()},footer={TextButton(enabled=!vm.busy&&!submitting,onClick={try {
        val options=QqProactiveOptions(proactive,proMin.toIntOrNull() ?: 0,proMax.toIntOrNull() ?: 0,proStart.toIntOrNull() ?: -1,proEnd.toIntOrNull() ?: -1,proLimit.toIntOrNull() ?: 0,proUnanswered.toIntOrNull() ?: 0,proFocus,groupConsent,proStartMinute,proEndMinute)
        val turnOptions=QqTurnOptions(if(mergeEnabled)mergeDelay.toIntOrNull() ?: -1 else 0,mergeEnabled && judgeTurn,multiSend,maxParts.toIntOrNull() ?: 0,partGap.toIntOrNull() ?: 0,randomExtra)
        val value=qqRoutePayload(c,id,peer,kind,users,enabled,limit.toIntOrNull() ?: 0,include,initial?.optInt("revision") ?: 0,mediaEnabled,retries,faceSending,stickerSending,expressionEvery.toIntOrNull() ?: 0,stickerCollect,options,visualCollect,turnOptions,QqMemoryOptions(memoryEnabled,memoryEnabled && memoryAutoUse),contextEnabled,QqReminderOptions(remindersEnabled,reminderGroupConsent),QqEventOptions(eventsEnabled,eventsLimit.toIntOrNull() ?: 0,eventsChance,eventsKinds,eventsTopics),pythonWorkshop,replyBackend)
        submitting=true
        vm.messagingAction(JSONObject().put("action","save").put("route",value)){submitting=false;if(it)close()}
    }catch(e:Exception){notice=e.message ?: "请检查输入。"}}){Text("确认发布并保存")}}){
        Text("角色文字回复后端",style=MaterialTheme.typography.titleMedium)
        listOf("deepseek" to "原云端模型","hermes" to "主电脑Hermes").forEach{(value,label)->FilterChip(selected=replyBackend==value,onClick={
            if(value=="deepseek"||qqHermesCapability(vm.trustedMessagingState(),vm.trustedMessagingProtocol()))replyBackend=value
            else vm.messagingAction(JSONObject().put("action","list")){ok->if(ok&&qqHermesCapability(vm.trustedMessagingState(),vm.trustedMessagingProtocol()))replyBackend=value else notice="服务器未确认支持QQ Hermes，请查看上方接口版本与刷新结果；尚未改动绑定。"}
        },enabled=!submitting,label={Text(label)})}
        val hermesReady=qqHermesCapability(vm.trustedMessagingState(),vm.trustedMessagingProtocol())
        Text(if(hermesReady)"服务器支持QQ Hermes。选择后需点下方保存；电脑在线状态在Hermes连接页核对。" else "主电脑Hermes暂不可选：服务器尚未返回QQ Hermes接口v1。请刷新检查；若仍为v0，需更新服务器包，和API key数量无关。",style=MaterialTheme.typography.bodySmall)
        Text("当前接口版本：${vm.trustedMessagingProtocol()?.optInt("qqHermesVersion",0) ?: 0}",style=MaterialTheme.typography.bodySmall)
        TextButton(enabled=!vm.messagingReading,onClick={vm.messagingAction(JSONObject().put("action","list"))}){Text(if(vm.messagingReading)"正在检查服务器…" else "检查Hermes支持 / 刷新")}
        if(replyBackend=="hermes")Text("确认保存即允许本绑定已发布的角色资料、QQ近期历史及本轮召回的记忆经服务器交给已配对的主电脑Hermes。电脑需开机并登录，离线等待原编号，不改用云端文字模型。本批服务端支持文字、工具选择和Python编写一并交给Hermes；实际执行由原隔离执行器完成。图片识别与该轮回复仍用现有云端识图，找图/视频沿用原检索。旧服务端需先更新；不会开放Hermes原生桌面或文件工具。手机私聊历史不附带。")
        Text("仅回应本绑定中允许的人。每个私聊/群有独立聊天记录；手机历史不会发布。QQ按对话模式回复，不连接电脑工具。")
        Row {listOf("private" to "QQ私聊","group" to "QQ群").forEach {(key,label)->FilterChip(selected=kind==key,onClick={kind=key},enabled=initial==null && !submitting,label={Text(label)})}}
        OutlinedTextField(peer,{peer=it.filter(Char::isDigit).take(15)},modifier=Modifier.fillMaxWidth(),label={Text(if(kind=="private")"与你聊天的用户QQ号（不是机器人号）" else "QQ群号")},singleLine=true,enabled=initial==null && !submitting)
        if(kind=="group") {
            Text("仅在@机器人时回应，不自动加好友、入群或审批申请。")
            OutlinedTextField(users,{users=it.take(400)},modifier=Modifier.fillMaxWidth(),label={Text("允许回应的成员QQ号，逗号分隔")},minLines=2,enabled=!submitting)
        }
        OutlinedTextField(limit,{limit=it.filter(Char::isDigit).take(3)},modifier=Modifier.fillMaxWidth(),label={Text("此绑定每日模型尝试上限1–200")},singleLine=true,enabled=!submitting)
        QqSettingsSection("回复与连续消息","失败重试${retries}次 · "+if(mergeEnabled)"合并${mergeDelay}秒" else "逐条处理") {
        Text("生成失败后自动重试",style=MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){(0..3).forEach {count->FilterChip(selected=retries==count,onClick={retries=count},enabled=!submitting,label={Text(if(count==0)"不重试" else "${count}次")})}}
        Text("默认最多重试2次，共3次处理尝试，每次计入每日上限。仍失败时尽量发送服务提示；QQ掉线或发送结果不明时无法保证送达，不会盲目重复发送。")
        HorizontalDivider()
        Text("连续收发消息",style=MaterialTheme.typography.titleSmall)
        ToolToggle("合并用户连续发送的消息",mergeEnabled,{mergeEnabled=it},!submitting)
        if(mergeEnabled) {
            OutlinedTextField(mergeDelay,{mergeDelay=it.filter(Char::isDigit).take(2)},modifier=Modifier.fillMaxWidth(),label={Text("收集延时1–30秒，建议4秒")},singleLine=true,enabled=!submitting)
            ToolToggle("让AI判断是否说完，再决定继续等或回复",judgeTurn,{judgeTurn=it},!submitting,checkbox=true)
            Text("同一人每发一条就重新计时，到时合并为一轮。AI可追加等待，最多两次、每次15秒；一批从首条起最多90秒。生成时又收到新消息，会合并后重新理解，不发过时回答。每次模型判断也计入每日尝试额度。")
        }
        ToolToggle("允许她连续发多条消息",multiSend,{multiSend=it},!submitting)
        if(multiSend) {
            OutlinedTextField(maxParts,{maxParts=it.filter(Char::isDigit).take(1)},modifier=Modifier.fillMaxWidth(),label={Text("每轮总上限（1–8，建议6）")},singleLine=true,enabled=!submitting)
            OutlinedTextField(partGap,{partGap=it.filter(Char::isDigit).take(1)},modifier=Modifier.fillMaxWidth(),label={Text("消息间隔（1–5秒）")},singleLine=true,enabled=!submitting)
            Text("随机追加0–$randomExtra 段（上限N）")
            Slider(randomExtra.toFloat(),{randomExtra=it.toInt()},valueRange=0f..4f,steps=3,enabled=!submitting)
            Text("N大于0时，先额外调用一次AI判断基础需要几段，再按复杂度抽取0–N段补充。数越大越难抽中，简单问题更少追加；基础＋追加受总上限限制。计划调用也计入模型额度，失败不阻止正常回答；同一轮重试复用已有计划，不重复抽签。不用重复话凑数。")
            Text("由她按语义决定一条还是分条，同一轮正文只生成一次。收到你的新消息时停止尚未发送的后续条；逐条保留确认结果，结果不明的消息不自动补发。明确要求多张表情时，最多选择3张不同素材。")
        }
        }
        HorizontalDivider()
        QqSettingsSection("图片与表情","识图${if(mediaEnabled)"已开" else "未开"} · 表情包发送${if(stickerSending)"已开" else "未开"}") {
        ToolToggle("识别此会话收到的图片与表情包",mediaEnabled,{mediaEnabled=it;if(!it){stickerCollect=false;visualCollect=false}},!submitting,checkbox=true)
        Text("开启后，允许的用户发来的图片会发送给DeepSeek Flash识图并按角色回复，文字沿用当前模型。每条最多读取3张，每张8MB、合计16MB；支持JPEG、PNG、GIF、WebP。动图按实际读到的画面理解，不保证逐帧识别。QQ内置表情按收到的名称处理；不会读取手机相册。")
        ToolToggle("允许她配上QQ内置表情",faceSending,{faceSending=it},!submitting,checkbox=true)
        ToolToggle("允许她选用本绑定的表情包素材",stickerSending,{stickerSending=it},!submitting,checkbox=true)
        ToolToggle("自动收藏当前QQ会话收到的表情包",stickerCollect,{stickerCollect=it;if(!it)visualCollect=false},!submitting && mediaEnabled,checkbox=true)
        ToolToggle("识别并收藏普通图片中的表情包",visualCollect,{visualCollect=it},!submitting && mediaEnabled && stickerCollect,checkbox=true)
        Text("视觉收藏默认关闭；开启后仅对单张图片明确判断为卡通表情包/梗图时收藏，普通照片、证件和文档不收藏。模型可能误判，可在素材库预览移除；不额外增加一次识图调用。")
        Text("默认只收集QQ明确标记的表情包；启用视觉收藏后也会检查普通图片格式的梗图。保留原GIF，素材仅供此绑定使用，单张收藏最多1MB，每个绑定最多32张/16MB。分类不明确的素材先保留为待分类，不自动发送；可在素材库移除，删除此绑定时一并删除。")
        OutlinedTextField(expressionEvery,{expressionEvery=it.filter(Char::isDigit).take(2)},modifier=Modifier.fillMaxWidth(),label={Text("两次表情之间至少间隔几条回复（1–10）")},singleLine=true,enabled=!submitting)
        Text("默认间隔3条回复，且至少60秒，单次最多搭配一个表情。素材库在绑定卡片里管理，可预览、重新分类或移除；不会跨绑定分享。")
        Text("QQ明确要求发一张表情包时，直接选本绑定素材，不依赖情绪标记，不受自动搭配间隔阻挡。没有指定情绪时可用待分类的QQ表情包；素材为空或发送开关关闭时会明确提示。")
        }
        HorizontalDivider()
        QqSettingsSection("记忆与长聊",qqMemoryModeLabel(memoryEnabled,memoryAutoUse)+" · 话题摘要${if(contextEnabled)"已开" else "未开"}") {
        ToolToggle("QQ长期记忆 · 本绑定独立开关",memoryEnabled,{memoryEnabled=it;if(!it)memoryAutoUse=false},!submitting)
        if(memoryEnabled) {
            ToolToggle("自动启用有原话依据的日常偏好与资料",memoryAutoUse,{memoryAutoUse=it},!submitting,checkbox=true)
            Text(if(memoryAutoUse)"可自动保留本轮用户逐字原话，模型可能选错重点，可在记忆页纠正。经历和同主题冲突仍待审核。" else "当前先整理待审核候选，确认后才用于回复；不另开模型请求。")
            Text("在QQ发“记住：内容”可明确保存；/记忆 查看自己的编号，/忘记 编号 可删除。只从本绑定新用户文字提取，不把助手说法、图片文字或假设当作事实。")
        }
        Text("长期记忆保存在服务器，与手机记忆分开；本绑定可用及候选合计最多200条。关闭后停止整理和引用，已有记忆仍可管理。清空聊天与清空长期记忆分开选择。")
        ToolToggle("原话话题摘要 · 承接较早的话题",contextEnabled,{contextEnabled=it},!submitting)
        Text("默认关闭。开启后，随正常回复挑选值得承接的用户短原话，最多保留32条话题，每条原话最多600字；同一人的同主题更新会替换旧摘录。保留来源时间，不把计划当成已发生，不是完整聊天存档。没有额外摘要模型调用；从之后的新消息开始积累，不回填已裁剪的历史。")
        Text("可在绑定卡片查看、移除或重置。清空外部上下文会清除话题摘要；清空长期记忆也会清除摘要，避免旧说法再次出现。")
        }
        HorizontalDivider()
        QqSettingsSection("提醒与约定",if(remindersEnabled)"已开启 · 先确认再安排" else "未开启") {
            ToolToggle("允许本绑定的QQ提醒与后续询问",remindersEnabled,{remindersEnabled=it},!submitting)
            if(kind=="group")ToolToggle("允许到时在此群主动发送并@创建者",reminderGroupConsent,{reminderGroupConsent=it},!submitting,checkbox=true)
            Text("QQ发送“/提醒 10分钟后 检查报告”，核对后只有一条时回复“确认”，多条可回复“确认第2条”；/待确认 查看队列。旧编号命令仍可用。普通聊天提到计划不会直接安排；时间含糊时先澄清。")
            Text("每绑定最多50条待确认及待发送提醒。确认后的提醒按指定时间发送，不受随机主动联系时段或未回复上限限制；不调用模型，不消耗生成额度。暂停绑定、关闭提醒或撤销成员权限会取消尚未提交的提醒；已提交的发送无法撤回。")
            Text("连接检查有限重试；最多在原定时间后15分钟内发送，超过窗口过期。QQ发送结果不明时停止，不自动补发。手机可查看、确认、取消、修改和改期；提醒为一次性，不会自动每天重复。")
        }
        HorizontalDivider()
        QqSettingsSection("QQ主动联系",if(proactive)"已开启 · 每日最多${proLimit}次尝试" else "未开启") {
        ToolToggle("QQ主动联系 · 本绑定独立开关",proactive,{proactive=it},!submitting)
        OutlinedButton(enabled=!submitting,onClick={proMin="5";proMax="15";proLimit="30";proUnanswered="5";multiSend=true;maxParts="6";partGap="1";randomExtra=2;limit=if((limit.toIntOrNull() ?: 0)<100)"100" else limit;notice="已填入更主动节奏与分条回复，开关与允许时段保留；检查后点保存。"}){Text("填入更主动节奏＋自然分条（待保存）")}
        Text("前三轮主动按基本间隔，第四轮起才按2、3、4倍放慢；本轮升级不会自行提高你保存的次数上限或打开开关。")
        Text("此开关才会在QQ主动找你；原手机主动联系仍发到手机。只使用本QQ历史和已发布资料，不带入手机聊天。")
        if(proactive) {
            OutlinedTextField(proMin,{proMin=it.filter(Char::isDigit).take(4)},modifier=Modifier.fillMaxWidth(),label={Text("最短间隔（分钟，1–1440）")},singleLine=true,enabled=!submitting)
            OutlinedTextField(proMax,{proMax=it.filter(Char::isDigit).take(4)},modifier=Modifier.fillMaxWidth(),label={Text("最长间隔（分钟）")},singleLine=true,enabled=!submitting)
            ContactTimeRange((proStart.toIntOrNull() ?: 9)*60+proStartMinute,(proEnd.toIntOrNull() ?: 22)*60+proEndMinute,vm.busy,
                {proStart=(it/60).toString();proStartMinute=it%60},{proEnd=(it/60).toString();proEndMinute=it%60})
            OutlinedTextField(proLimit,{proLimit=it.filter(Char::isDigit).take(3)},modifier=Modifier.fillMaxWidth(),label={Text("每日主动尝试上限1–100")},singleLine=true,enabled=!submitting)
            OutlinedTextField(proUnanswered,{proUnanswered=it.filter(Char::isDigit).take(2)},modifier=Modifier.fillMaxWidth(),label={Text("连续未回复上限1–10")},singleLine=true,enabled=!submitting)
            OutlinedTextField(proFocus,{proFocus=it.take(400)},modifier=Modifier.fillMaxWidth(),label={Text("想聊的话题、兴趣或关心事项")},enabled=!submitting)
            Text("按北京时间限制时段，未回复会逐渐拉长间隔，达到上限后等你在此QQ会话发消息。主动尝试也计入本绑定每日总额度；生成失败不主动发错误提示打扰。")
            if(kind=="group")ToolToggle("明确允许在此QQ群主动发言，无需等待被@",groupConsent,{groupConsent=it},!submitting,checkbox=true)
        }
        }
        HorizontalDivider()
        QqSettingsSection("每日随机事件",if(eventsEnabled)"已开启 · 每日最多${eventsLimit}次" else "未开启") {
            ToolToggle("给主动联系加入随机事件",eventsEnabled,{eventsEnabled=it;if(!it && eventsKinds.isEmpty())eventsKinds=listOf("thought","game","callback")},!submitting)
            Text("复用本绑定的主动联系时段和机会，需同时开启QQ主动联系；不会另外启动一套发消息的定时器。事件同样受免打扰、未回复和每日额度约束，优先处理你正在发来的消息。")
            if(eventsEnabled) {
                OutlinedTextField(eventsLimit,{eventsLimit=it.filter(Char::isDigit).take(2)},modifier=Modifier.fillMaxWidth(),label={Text("每天最多抽中几次（1–10）")},enabled=!submitting)
                Text("每次主动机会抽中概率：$eventsChance%")
                Slider(eventsChance.toFloat(),{eventsChance=it.toInt()},valueRange=1f..100f,enabled=!submitting)
                qqEventKinds.forEach {(key,label)->ToolToggle(label,key in eventsKinds,{checked->eventsKinds=if(checked)(eventsKinds+key).distinct() else eventsKinds-key},enabled=!submitting,checkbox=true)}
                OutlinedTextField(eventsTopics,{eventsTopics=it.take(200)},modifier=Modifier.fillMaxWidth(),label={Text("素材兴趣，逗号分隔（优先匹配）")},enabled=!submitting)
                Text("找图读取公开角色立绘或Wikimedia Commons图片，并保留来源与版权说明；视频分享读取B站公开热门标题和简介，再按主题筛选分享链接，不登录B站、不收藏或评论，不等于看过完整视频。仅把这里填写的主题用于公开素材查询，网络受限时换为普通角色话题，不编造找到的内容。")
                if(!proactive)Text("QQ主动联系尚未开启，随机事件暂不会触发。")
            }
        }
        HorizontalDivider()
        ToolToggle("允许临时Python工具",pythonWorkshop,{pythonWorkshop=it},!submitting)
        Text(if(kind=="group")"开启即允许本绑定名单内成员要求编写程序，并把生成文件发到本群。主电脑优先，安卓后备需另外开启；不开放桌面或真实文件目录。" else "缺少现成工具时可编写Python绘图、计算或生成文件，交给已配对的主电脑；离线时可由开启后备的安卓接手，产物发回此私聊。")
        ToolToggle("发布已确认记忆、世界书及已选云端笔记",include,{include=it},!submitting,checkbox=true)
        Text("默认仅发布角色设定和说话偏好。勾选参考资料后，允许模型把这些内容用于此QQ私聊/群的回复；请核对群成员可见范围。候选记忆、手机聊天和其他会话不附带。角色卡更新后在这里重新发布，不自动改写外部绑定。")
        ToolToggle("启用此绑定的自动回应",enabled,{enabled=it},!submitting)
        Text("主动联系和自动回复均由此绑定控制；暂停绑定会一并停用。已提交的QQ发送无法撤回。")
        if(notice.isNotBlank())Text(notice,color=MaterialTheme.colorScheme.error)
    }
}

@Composable
internal fun MessagingDialog(vm:ChatViewModel,owner:String,close:()->Unit) {
    val roles=vm.conversations.filter(::relationshipRole)
    fun roleLabel(role: Conversation) = "${role.name} · ${role.worldline.name}"
    var roleId by rememberSaveable(owner) {mutableStateOf(roles.firstOrNull {it.id==owner}?.id.orEmpty())}
    val c=roles.firstOrNull {it.id==roleId}
    var choosingRole by remember {mutableStateOf(false)}
    var editing by remember {mutableStateOf(false)}
    var editValue by remember {mutableStateOf<JSONObject?>(null)}
    var confirm by remember {mutableStateOf<Pair<String,JSONObject>?>(null)}
    var secret by remember {mutableStateOf(false)}
    var stickerRoute by remember {mutableStateOf<JSONObject?>(null)}
    var memoryRoute by remember {mutableStateOf<JSONObject?>(null)}
    var contextRoute by remember {mutableStateOf<JSONObject?>(null)}
    var reminderRoute by remember {mutableStateOf<JSONObject?>(null)}
    var workbenchRoute by remember {mutableStateOf<JSONObject?>(null)}
    var recordsRoute by remember {mutableStateOf<JSONObject?>(null)}
    var compact by rememberSaveable(owner){mutableStateOf(true)}
    var clearMemories by remember(confirm){mutableStateOf(false)}
    LaunchedEffect(owner,vm.loaded,vm.cloudConfig){while(true){if(vm.loaded&&!vm.messagingReading&&!editing)vm.messagingAction(JSONObject().put("action","list"));kotlinx.coroutines.delay(15000)}}
    var workshop by rememberSaveable {mutableStateOf(false)}
    TaskPage("QQ与外部聊天接入",{vm.clearMessagingSecret();close()}) {
        ToolSection("QQ接入","NapCat / OneBot v11 · 只读检查与绑定管理") {
            Text("先在服务器部署并扫码登录专用机器人QQ，再绑定允许聊天的私聊或群。")
            val state=vm.trustedMessagingState()
            if(state==null)Text("尚未读取当前服务器接入配置，请先刷新。")
            else Text(if(state.optBoolean("configured"))"已配置机器人QQ：${state.optString("selfId")}；登录状态请用下方检查。" else "服务器尚未配置NapCat，请先运行本轮服务器安装脚本。")
            if(vm.messagingNotice.isNotBlank())Text(vm.messagingNotice)
            if(state!=null)Text(companionSnapshotLabel(vm.messagingCheckedAt),style=MaterialTheme.typography.bodySmall)
            Button(enabled=!vm.messagingReading,onClick={vm.messagingAction(JSONObject().put("action","list"))},modifier=Modifier.fillMaxWidth()){Text("刷新绑定与状态")}
            OutlinedButton(enabled=!vm.busy && state?.optBoolean("configured")==true,onClick={vm.messagingAction(JSONObject().put("action","probe"))},modifier=Modifier.fillMaxWidth()){Text("只读检查QQ登录")}
            AppRow("查看初始NapCat管理密码","仅在已配置机器人QQ时读取，关闭后清除",enabled=!vm.busy && state?.optBoolean("configured")==true){vm.messagingAction(JSONObject().put("action","login-secret")){if(it)secret=true}}
            AppRow("临时Python工具","打开执行器与任务工作台",enabled=!vm.busy){workshop=true}
            DeepSeekBalance(vm)
            Text(vm.currentMessagingProbe())
            ToolExplanation("接入与发送说明") {
                Text("QQ Hermes入口需要服务端接口版本1；升级服务端后刷新绑定与状态，再选择后端。这里只读检查不会发送QQ消息或调用模型。")
                Text("默认不绑定任何好友或群。每条模型请求前记录尝试次数；结果不明时不重复发送。暂停不能撤回已经提交的发送。")
                Text("生成可以有限重试；已提交但未确认的发送不会自动重复。")
            }
        }
        ToolSection("回复角色与会话绑定","QQ 会话固定绑定到所选世界线的角色") {
            Text("手机切换世界线时，QQ 仍使用原绑定。一个 QQ 私聊或群同一时间只能绑定一个角色。", style=MaterialTheme.typography.bodySmall)
            Box(Modifier.fillMaxWidth()) {
                AppRow("选择回复角色",c?.let {"当前：${roleLabel(it)}"} ?: "当前显示全部绑定",enabled=roles.isNotEmpty()){choosingRole=true}
                DropdownMenu(expanded=choosingRole,onDismissRequest={choosingRole=false}) {
                    DropdownMenuItem(text={Text("查看全部绑定")},onClick={roleId="";choosingRole=false})
                    roles.forEach {role->DropdownMenuItem(text={Text(roleLabel(role))},onClick={roleId=role.id;choosingRole=false})}
                }
            }
            if(c==null)Text(if(roles.isEmpty())"仍可检查QQ登录和查看管理密码。新增绑定前，请先导入或新建一个单角色会话。" else "当前显示全部绑定。选择一个角色后可新增或编辑绑定；从多人会话进入不会自动发布其中的所有角色。")
            if(vm.busy)Text("当前请求处理中，请稍候；请求结束后可刷新上方状态。",style=MaterialTheme.typography.bodySmall)
            val state=vm.trustedMessagingState()
            Button(enabled=!vm.busy && state?.optBoolean("configured")==true && c!=null,onClick={editValue=null;editing=true},modifier=Modifier.fillMaxWidth()){Text("新增私聊 / 群绑定")}
        }
        val state=vm.trustedMessagingState()
        val array=state?.optJSONArray("routes")
        val rows=if(array==null)emptyList() else (0 until array.length()).map {array.getJSONObject(it)}.filter {c==null || it.optString("roleId")==c.id || vm.conversations.none {role->role.id==it.optString("roleId")}}
        ToolSection("已绑定QQ会话",if(rows.isEmpty())"暂无符合当前角色的绑定" else "${rows.size}个绑定 · 选择概览或详细管理") {
            if(rows.isEmpty() && state!=null)Text(if(c==null)"尚无QQ绑定。" else "本角色尚未绑定QQ会话。")
            AppRow("会话概览","状态、待处理事项与工作台入口",selected=compact){compact=true}
            AppRow("详细管理","发布设置、功能明细与清理操作",selected=!compact){compact=false}
        }
        rows.forEach {r->if(compact) {
            roles.firstOrNull { it.id == r.optString("roleId") }?.let {
                Text(roleLabel(it), style = MaterialTheme.typography.labelMedium)
            }
            QqRouteOverview(vm,r,vm.busy,canEdit=roles.any {it.id==r.optString("roleId")},open={workbenchRoute=r},navigate={action->when(action){
                "memory"->memoryRoute=r;"reminders"->reminderRoute=r;"stickers"->stickerRoute=r;"context"->contextRoute=r
                "records"->recordsRoute=r
                "settings"->{editValue=r;editing=true}
            }})
        } else ToolSection("${if(r.getString("kind")=="group")"群" else "私聊"} · ${r.getString("peer")}","详细管理 · ${if(r.getBoolean("enabled"))"自动回应已开启" else "已暂停"}") {
            val boundRole=roles.firstOrNull {it.id==r.optString("roleId")}
            Text(boundRole?.let {"回复角色：${roleLabel(it)}"} ?: "原角色已不在手机上，可在此暂停或删除遗留绑定。")
            Text("今日尝试${r.optInt("attemptsToday")}/${r.optInt("dailyLimit")} · 发布版本${r.optInt("revision")}")
            r.optJSONObject("last")?.let {last->
                Text(qqRecordDeliveryLabel(last.optString("state"),last.optString("delivery_kind")))
                if(last.optString("error").isNotBlank())Text(last.optString("error"),color=MaterialTheme.colorScheme.error)
            }
            QqHermesBindingStatus(r)
            Button(enabled=!vm.busy && boundRole!=null,onClick={editValue=r;editing=true},modifier=Modifier.fillMaxWidth()){Text("编辑 / 重新发布")}
            OutlinedButton(enabled=!vm.busy && r.getBoolean("enabled"),onClick={vm.messagingAction(JSONObject().put("action","pause").put("id",r.getString("id")).put("revision",r.getInt("revision")))},modifier=Modifier.fillMaxWidth()){Text("暂停自动回应")}
            r.optJSONObject("memoryStatus")?.let {s->if(s.optString("lastNotice").isNotBlank())Text("最近整理：${s.optString("lastNotice")}")}
            companionQqAttention(r).forEach {item->Text(item.text)}
            ToolExplanation("回复、连续消息与失败重试") {
                Text("图片识别${if(r.optBoolean("mediaEnabled"))"已开启" else "未开启"} · 生成失败最多重试${r.optInt("generationRetries",2)}次")
                r.optJSONObject("turns")?.let {t->Text("连续消息：${if(t.optInt("mergeSeconds")>0)"收集${t.optInt("mergeSeconds")}秒" else "逐条处理"} · AI延等${if(t.optBoolean("judgeEnabled"))"已开" else "未开"} · 连续发送${if(t.optBoolean("multiSend"))"最多${t.optInt("maxParts")}条" else "未开"}")}
                r.optJSONObject("turnStatus")?.let {t->Text("当前收集${t.optInt("count")}条 · AI已追加等待${t.optInt("waits")}次 · 最早处理约"+java.text.SimpleDateFormat("HH:mm:ss",java.util.Locale.getDefault()).format(java.util.Date((t.optDouble("due")*1000).toLong()))) }
            }
            ToolExplanation("素材、记忆、摘要与提醒") {
                Text("发送QQ表情${if(r.optBoolean("faceSending"))"已开" else "未开"} · 发送表情包${if(r.optBoolean("stickerSending"))"已开" else "未开"}")
                r.optJSONObject("stickerStatus")?.let {s->Text("素材总数${s.optInt("total")} · 可自动搭配${s.optInt("automatic")} · 待分类${s.optInt("pending")}")}
                r.optJSONObject("memoryStatus")?.let {s->Text("QQ长期记忆${if(r.optJSONObject("memory")?.optBoolean("enabled")==true)"已开" else "未开"} · 可用${s.optInt("active")} · 待审核${s.optInt("candidates")}")}
                r.optJSONObject("contextStatus")?.let {s->Text("话题摘要${if(s.optBoolean("enabled"))"已开" else "未开"} · 已保留${s.optInt("count")}/${s.optInt("capacity",32)}条")}
                r.optJSONObject("reminderStatus")?.let {s->
                    Text("提醒${if(s.optBoolean("enabled"))"已开" else "未开"} · 待确认${s.optInt("draft")} · 待发送${s.optInt("scheduled")} · 结果不明${s.optInt("unknown")}")
                    if(s.optDouble("nextAt")>0)Text("下次提醒："+java.text.SimpleDateFormat("MM-dd HH:mm",java.util.Locale.getDefault()).apply {timeZone=java.util.TimeZone.getTimeZone("Asia/Shanghai")}.format(java.util.Date((s.getDouble("nextAt")*1000).toLong()))+"（北京时间）")
                }
                AppRow("表情包素材库","收藏与发布素材",enabled=!vm.busy){stickerRoute=r}
                AppRow("QQ长期记忆","查看与纠正",enabled=!vm.busy){memoryRoute=r}
                AppRow("话题摘要","查看与清理",enabled=!vm.busy){contextRoute=r}
                AppRow("QQ提醒与约定","查看与管理",enabled=!vm.busy){reminderRoute=r}
            }
            ToolExplanation("主动联系、额度与工具") {
                QqOutreachStatus(vm,r)
                QqPythonPermission(vm,r)
                QqEventControls(vm,r)
                r.optJSONObject("proactiveStatus")?.let {s->
                    Text("QQ主动联系：${s.optString("reason")}")
                    if(s.optBoolean("enabled")) {
                        Text("今日主动尝试${s.optInt("attemptsToday")}/${s.optInt("dailyLimit")} · 连续未回复${s.optInt("unanswered")}/${s.optInt("maxUnanswered")}")
                        if(s.optDouble("nextAt")>0)Text("下一次检查约："+java.text.SimpleDateFormat("MM-dd HH:mm",java.util.Locale.getDefault()).apply {timeZone=java.util.TimeZone.getTimeZone("Asia/Shanghai")}.format(java.util.Date((s.optDouble("nextAt")*1000).toLong()))+"（北京时间，受时段和上限约束）")
                    }
                }
            }
            AppRow("处理记录","只读查看最近QQ处理结果",enabled=!vm.busy){recordsRoute=r}
            ToolExplanation("绑定范围") {Text("允许用户："+r.getJSONArray("allowedUsers").toString())}
            ToolExplanation("危险操作") {
                Text("清空外部上下文会停止旧排队消息并清除本绑定保存的QQ聊天正文；不会删除QQ客户端消息。删除绑定还会删除本绑定素材、长期记忆与提醒。",style=MaterialTheme.typography.bodySmall)
                TextButton(enabled=!vm.busy,onClick={confirm="clear-history" to r},modifier=Modifier.fillMaxWidth()){Text("清空外部上下文")}
                TextButton(enabled=!vm.busy,onClick={confirm="delete" to r},modifier=Modifier.fillMaxWidth()){Text("删除绑定")}
            }
        }}
        vm.currentMessagingRecords()?.takeIf {!compact}?.let {records->HorizontalDivider();Text("最近QQ处理记录（只读查询）",style=MaterialTheme.typography.titleMedium)
            for(i in 0 until records.length()){val r=records.getJSONObject(i);var expanded by remember(records,i){mutableStateOf(false)};OutlinedCard(Modifier.fillMaxWidth()){Column(Modifier.padding(10.dp)){
                Text(qqRecordDeliveryLabel(r.getString("state"),r.optString("delivery_kind")))
                Text(if(r.optString("job_type")=="reminder")"来源：已确认的定时提醒" else if(r.optString("delivery_kind")=="reminder-command")"来源：QQ提醒管理指令" else if(r.optString("job_type")=="proactive")"来源：QQ主动联系" else if(r.optInt("sticker_intent")==1)"来源：用户明确要求发图" else "来源：收到的QQ消息")
                QqHermesRecordStatus(r,vm)
                Text("处理尝试${r.optInt("gen_attempts")}次 · 收到图片${r.optInt("media_count")}张")
                if(r.optInt("batchCount")>0)Text("本轮合并${r.optInt("batchCount")}条用户消息")
                r.optJSONArray("parts")?.let {parts->for(p in 0 until parts.length()){val part=parts.getJSONObject(p);Text("第${part.optInt("part")+1}条：${qqDeliveryLabel(part.optString("state"))}"+if(part.optString("sent_id").isNotBlank())" · ${part.optString("sent_id")}" else "")}}
                if(r.optString("media_diagnostic").isNotBlank())Text("图片读取：${r.optString("media_diagnostic")}")
                if(r.optString("expression").isNotBlank())Text("搭配发送：${r.optString("expression")}")
                if(r.optString("collection_notice").isNotBlank())Text("素材收集：${r.optString("collection_notice")}")
                if(r.optString("expression_notice").isNotBlank())Text("表情选择：${r.optString("expression_notice")}")
                if(r.optString("memory_notice").isNotBlank())Text("QQ记忆：${r.optString("memory_notice")}")
                if(r.optString("context_notice").isNotBlank())Text("话题摘要：${r.optString("context_notice")}")
                Text(java.text.SimpleDateFormat("MM-dd HH:mm",java.util.Locale.getDefault()).format(java.util.Date((r.optDouble("created")*1000).toLong())))
                val body="用户${r.getString("sender")}：${r.getString("text")}\n角色回复：${r.optString("reply")}"
                SelectionContainer {Text(if(expanded)body else body.take(400))}
                if(body.length>400)TextButton(onClick={expanded=!expanded}){Text(if(expanded)"收起正文" else "展开全文")}
                if(r.optString("error").isNotBlank())Text(r.getString("error"))
                if(r.optString("sent_id").isNotBlank())Text("QQ消息编号：${r.getString("sent_id")}")
                val citations=runCatching {knowledgeCitationsFromJson(r.optJSONArray("knowledgeCitations"))}.getOrDefault(emptyList())
                citations.forEach {Text("参考：${it.title} · 第${it.index+1}段 · 行${it.startLine}–${it.endLine}")}
            }}}
        }
    }
    workbenchRoute?.let {route->QqCompanionWorkbench(vm,route,close={workbenchRoute=null}) {action,latest->
        when(action){
            "memory"->memoryRoute=latest;"reminders"->reminderRoute=latest;"stickers"->stickerRoute=latest;"context"->contextRoute=latest
            "records"->recordsRoute=latest
            "settings"->{editValue=latest;editing=true}
        }
    }}
    val editingRole=if(editValue==null)c else roles.firstOrNull {it.id==editValue?.optString("roleId")}
    if(editing && editingRole!=null)QqRouteEditor(vm,editingRole,editValue){editing=false}
    if(workshop)PythonWorkshopDialog(vm,owner){workshop=false}
    recordsRoute?.let {route->QqWorkbenchRecords(vm,route){recordsRoute=null}}
    stickerRoute?.let {route->QqStickerLibrary(vm,route){stickerRoute=null}}
    reminderRoute?.let {route->QqRemindersPanel(vm,route){reminderRoute=null;vm.clearMessagingReminders()}}
    contextRoute?.let {route->QqContextPanel(vm,route){contextRoute=null;vm.clearMessagingContext()}}
    memoryRoute?.let {route->QqMemoryPanel(vm,route){memoryRoute=null;vm.clearMessagingMemory()}}
    confirm?.let {(action,r)->AlertDialog(onDismissRequest={if(!vm.busy)confirm=null},title={Text(if(action=="delete")"删除此QQ绑定？" else "清空此QQ会话上下文？")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){Text("停止旧排队消息，清除本绑定保存的外部聊天正文；不会删除QQ客户端里的消息，也不会改动手机聊天。"+if(action=="delete")"同时删除本绑定发布的表情包素材、QQ长期记忆及提醒。" else "同时清除话题摘要；保留表情包素材库，长期记忆可单独选择。已确认的提醒保留，需在提醒页取消。")
        if(action=="clear-history")ToolToggle("同时清空本绑定QQ长期记忆",clearMemories,{clearMemories=it},!vm.busy,checkbox=true)
    }},confirmButton={TextButton(enabled=!vm.busy,onClick={vm.messagingAction(JSONObject().put("action",action).put("id",r.getString("id")).put("revision",r.getInt("revision")).put("deleteStickerLibrary",action=="delete").put("clearMemories",clearMemories)){if(it)confirm=null}}){Text("确认")}},dismissButton={TextButton(enabled=!vm.busy,onClick={confirm=null}){Text("取消")}})}
    if(secret)AlertDialog(onDismissRequest={secret=false;vm.clearMessagingSecret()},title={Text("初始NapCat管理密码")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){Text("仅填入你通过SSH转发打开的NapCat管理页面，不要发到聊天。若在NapCat改过密码，以你设置的新密码为准。应用不保存到备份，关闭后清除本页显示。");SelectionContainer {Text(vm.messagingLoginSecret)}}},confirmButton={TextButton(onClick={secret=false;vm.clearMessagingSecret()}){Text("关闭并清除")}})
}

@Composable
private fun QqSettingsSection(title:String,summary:String,content:@Composable ColumnScope.()->Unit) {
    var expanded by remember {mutableStateOf(false)}
    Column(verticalArrangement=Arrangement.spacedBy(6.dp)) {
        Text(title,style=MaterialTheme.typography.titleMedium)
        Text(summary,style=MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick={expanded=!expanded}){Text(if(expanded)"收起$title" else "展开$title")}
        if(expanded)content()
    }
}
