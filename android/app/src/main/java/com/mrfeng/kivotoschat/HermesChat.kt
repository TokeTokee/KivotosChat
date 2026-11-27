package com.mrfeng.kivotoschat

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal class HermesChatStore(context:Context) {
    private val prefs=context.getSharedPreferences("hermes-role-chat-v1",Context.MODE_PRIVATE)
    internal var revision by mutableStateOf(0)
        private set
    fun cachedWorkshop(owner:String,phase:String,anchor:String,digest:String):String? {
        val values=JSONArray(prefs.getString("workshop-cache:$owner:$phase","[]"))
        return (0 until values.length()).map {values.getJSONObject(it)}.firstOrNull {it.optString("anchor")==anchor&&it.optString("digest")==digest}?.getString("raw")
    }
    fun completeWorkshop(owner:String,phase:String,anchor:String,digest:String,raw:String) {
        val key="workshop-cache:$owner:$phase";val old=JSONArray(prefs.getString(key,"[]"))
        val rows=(0 until old.length()).map {old.getJSONObject(it)}.filterNot {it.optString("anchor")==anchor}
        val next=(rows+JSONObject().put("anchor",anchor).put("digest",digest).put("raw",raw)).takeLast(20)
        check(prefs.edit().putString(key,JSONArray(next).toString()).remove("pending:$owner").commit());revision++
    }
    fun cachedSummary(owner:String,anchor:String,digest:String):String?=prefs.getString("summary-result:$owner",null)?.let{JSONObject(it)}?.let{hermesSummaryResult(it,anchor,digest)}
    fun completeSummary(owner:String,anchor:String,digest:String,raw:String){check(prefs.edit().putString("summary-result:$owner",JSONObject().put("anchor",anchor).put("digest",digest).put("raw",raw).toString()).remove("pending:$owner").commit());revision++}
    fun preferred(owner: String): ConversationBackend {
        revision
        return when (prefs.getString("backend:$owner", "")) {
            "Api" -> ConversationBackend.Api
            "Hermes" -> ConversationBackend.Hermes
            "OpenClaw" -> ConversationBackend.OpenClaw
            "WifiOpenClaw" -> ConversationBackend.WifiOpenClaw
            "WifiHermes" -> ConversationBackend.WifiHermes
            else -> if (prefs.getBoolean("enabled:$owner", false)) ConversationBackend.Hermes else ConversationBackend.Api
        }
    }
    fun enabled(owner: String) = preferred(owner) == ConversationBackend.Hermes
    fun select(owner: String, enabled: Boolean) =
        select(owner, if (enabled) ConversationBackend.Hermes else ConversationBackend.Api)
    fun select(owner: String, backend: ConversationBackend) {
        check(pending(owner) == null || preferred(owner) == backend) { "请先取回或核对原Hermes任务，再更改首选后端。" }
        check(prefs.edit().putString("backend:$owner", backend.name)
            .putBoolean("enabled:$owner", backend == ConversationBackend.Hermes)
            .remove("fallback:$owner").remove("banner:$owner").commit())
        revision++
    }
    fun fallingBack(owner: String): Boolean {
        revision
        return preferred(owner) != ConversationBackend.Api && prefs.getBoolean("fallback:$owner", false)
    }
    fun setFallback(owner: String, active: Boolean) {
        check(prefs.edit().putBoolean("fallback:$owner", active).remove("banner:$owner").commit())
        revision++
    }
    fun bannerHidden(owner: String): Boolean { revision; return prefs.getBoolean("banner:$owner", false) }
    fun hideBanner(owner: String, hidden: Boolean) {
        check(prefs.edit().putBoolean("banner:$owner", hidden).commit())
        revision++
    }
    fun pending(owner:String):JSONObject?{revision;return prefs.getString("pending:$owner",null)?.let{JSONObject(it)}}
    fun save(owner:String,value:JSONObject){check(prefs.edit().putString("pending:$owner",value.toString()).commit()){ "原请求记录保存失败，尚未提交。" };revision++}
    fun clear(owner:String){check(prefs.edit().remove("pending:$owner").commit());revision++}
    fun endWaiting(owner:String){
        val record=pending(owner) ?: return
        val reference=JSONObject().put("scope",record.getString("scope")).put("id",record.getJSONObject("body").getString("id"))
        check(prefs.edit().putString("ended:$owner",reference.toString()).remove("pending:$owner").commit());revision++
    }
}
internal fun hermesPhaseMatches(record:JSONObject,phase:String)=record.optString("phase","reply")==phase
internal fun hermesModeMatches(record:JSONObject,phase:String,mode:String)=phase !in setOf("reply","summary","intent","toolPlan","artifactReview") || record.optString("mode","dialogue")==mode
internal fun hermesReplyRoute(c:Conversation)=if(c.members.isNotEmpty()&&c.mode=="dialogue")"group" else "mode"
internal fun hermesAuxiliarySourceMatches(record:JSONObject,phase:String,digest:String)=phase=="reply" || record.optString("digest")==digest
internal fun hermesPhaseLabel(phase:String)=when(phase){"toolPlan"->"制作任务规划";"artifactReview"->"产物解释";"fileAssistant"->"文件助手";"intent"->"快速任务分析";"summary"->"上下文压缩";"memory"->"历史记忆整理";"summaryDraft"->"手动摘要草稿";"scene"->"剧情状态检查";else->"角色回复"}
internal fun hermesSummaryResult(record:JSONObject,anchor:String,digest:String):String?=record.takeIf{it.optString("anchor")==anchor&&it.optString("digest")==digest}?.optString("raw")
internal class HermesReplyBudgetError(message:String):IllegalArgumentException(message)
internal fun fitHermesReply(messages:List<ApiMessage>,requiredUsers:Int=1):List<ApiMessage>? {
    val lastUsers=messages.indices.filter{messages[it].role=="user"}.takeLast(requiredUsers.coerceAtLeast(1))
    val first=lastUsers.firstOrNull() ?: return null
    val systems=messages.indices.filter{messages[it].role=="system"}.toSet()
    val keep=(systems+(first until messages.size)).toMutableSet()
    var chars=keep.sumOf{messages[it].content.length.toLong()}
    if(keep.size>50 || chars>60000)return null
    var oldest=first
    for(i in first-1 downTo 0){
        if(i in systems)continue
        val size=messages[i].content.length
        if(keep.size==50 || chars+size>60000)break
        keep.add(i);chars+=size;oldest=i
    }
    val from=(oldest..first).first{messages[it].role=="user"}
    return messages.filterIndexed{i,_->i in keep && (i>=from || i in systems)}
}
internal fun hermesChatMessages(messages:List<ApiMessage>):JSONArray {
    require(messages.size in 1..50 && messages.sumOf{it.content.length}<=60000){"角色上下文超过Hermes本批上限，请减少世界书或历史预算后重试；没有截断或提交。"}
    require(messages.all{it.role in setOf("system","user","assistant") && !it.content.contains('\u0000')}){"角色上下文格式无效。"}
    require(!messages.lastOrNull{it.role=="user"}?.content.isNullOrBlank()){"缺少用户消息。"}
    return JSONArray(messages.map{JSONObject().put("role",it.role).put("content",it.content)})
}
internal suspend fun hermesChatReply(store:HermesChatStore,owner:String,anchor:String,config:ApiConfig,messages:List<ApiMessage>,control:ReplyControl,phase:String="reply",mode:String="dialogue",existingId:String?=null,onText:suspend (String)->Unit):String {
    require(phase in setOf("reply","summary","memory","summaryDraft","scene","intent","toolPlan","artifactReview","fileAssistant"))
    require(mode in setOf("dialogue","story"))
    val scope=hermesConfigScope(config)
    val savedReply=if(phase=="reply")store.pending(owner)?.takeIf{hermesPhaseMatches(it,phase)} else null
    val context=if(savedReply!=null) savedReply.getJSONObject("body").optJSONArray("messages") ?: JSONArray()
        else hermesChatMessages(messages)
    val requestDigest=java.security.MessageDigest.getInstance("SHA-256").digest((scope+context.toString()).toByteArray()).joinToString(""){"%02x".format(it)}
    if(phase=="summary" && store.pending(owner)==null)store.cachedSummary(owner,anchor,requestDigest)?.let{return it}
    if(phase in setOf("toolPlan","artifactReview")&&store.pending(owner)==null)store.cachedWorkshop(owner,phase,anchor,requestDigest)?.let{return it}
    var pending=store.pending(owner)
    if(existingId!=null)require(originalHermesRequestMatches(pending,existingId)){"原任务已变化，自动找回仅查询原编号，不创建请求。"}
    if(pending==null){
        val body=JSONObject().put("action","hermes-chat-submit").put("thread",owner).put("id",UUID.randomUUID().toString()).put("messages",context)
        pending=JSONObject().put("scope",scope).put("anchor",anchor).put("body",body).put("attempted",false).put("phase",phase).put("digest",requestDigest).put("mode",mode)
        store.save(owner,pending)
    }
    val record=pending
    require(record.getString("scope")==scope && record.getString("anchor")==anchor){"服务器或原消息已变化；请在Hermes任务页核对原记录，未把旧回复放进本轮聊天。"}
    require(hermesModeMatches(record,phase,mode)){"原Hermes任务属于另一模式，请取回原模式结果，未套用到当前模式。"}
    require(hermesPhaseMatches(record,phase)){"有其他阶段的原Hermes任务待核对；未把摘要或工具结果当作角色回复。请保持原上下文设置后取回原结果。"}
    require(hermesAuxiliarySourceMatches(record,phase,requestDigest)){"原整理任务的来源或设置已变化；未把旧结果用于新来源。请核对原任务后结束等待，再明确提交。"}
    val body=record.getJSONObject("body");val id=body.getString("id")
    if(phase=="reply"&&record.optString("receivedOutput").isNotBlank()){
        control.checkStopped();val raw=record.getString("receivedOutput");onText(raw);return raw
    }
    val query=JSONObject().put("action","hermes-get").put("id",id).put("thread",owner)
    try {
        control.checkStopped()
        if(!record.optBoolean("attempted")){
            record.put("attempted",true);store.save(owner,record)
            hermesRpc(config,body)
        }
        val until=android.os.SystemClock.elapsedRealtime()+120000
        while(android.os.SystemClock.elapsedRealtime()<until){
            control.checkStopped()
            val job=hermesRpc(config,query).getJSONObject("job")
            require(job.getString("id")==id && job.getString("thread")==owner){"原回复身份不匹配。"}
            when(job.getString("state")){
                "completed"->{
                    val raw=job.getString("output");require(raw.isNotBlank()){"Hermes没有返回正文。"};control.checkStopped()
                    if(phase=="toolPlan")parseWorkshopPlan(raw)
                    if(phase=="artifactReview")require(replyString(replyObject(raw),"message").trim().length in 1..10000)
                    if(phase=="summary")store.completeSummary(owner,anchor,requestDigest,raw)
                    else if(phase in setOf("toolPlan","artifactReview"))store.completeWorkshop(owner,phase,anchor,requestDigest,raw)
                    else if(phase=="reply")store.save(owner,JSONObject(record.toString()).put("receivedOutput",raw))
                    else store.clear(owner)
                    onText(raw);return raw
                }
                "failed","cancelled","expired","interrupted"->{store.clear(owner);error("Hermes原任务${hermesStateLabel(job.getString("state"))}；未重做。")}
                "unknown"->throw IllegalArgumentException("Hermes原任务结果未确认；原编号${id.take(8)}已保存，没有自动重做。")
            }
            delay(2500)
        }
        throw IllegalArgumentException("Hermes原任务仍在等待或处理，编号${id.take(8)}已保存。请到“聊天后端”取回原回复，不要重新发送同一句。")
    }catch(e:CancellationException){
        if(control.isStopped)withContext(NonCancellable){runCatching{hermesRpc(config,query.put("action","hermes-stop"))}}
        throw e
    }catch(e:Exception){
        if(store.pending(owner)!=null)throw IllegalArgumentException("Hermes原编号${id.take(8)}尚未确认；已保存请求，请在“聊天后端”核对或继续提交同一编号。未自动重做。",e)
        throw e
    }
}

@Composable internal fun ChatBackendDialog(vm:ChatViewModel,owner:String,close:()->Unit,records:()->Unit) {
    val c=vm.conversations.firstOrNull{it.id==owner} ?: return
    val store=vm.hermesChatStore;val scope=rememberCoroutineScope()
    val selected = vm.preferredChatBackend(owner)
    val fallback = vm.chatBackendFallingBack(owner)
    var consent by remember { mutableStateOf<ConversationBackend?>(null) }
    var notice by remember{mutableStateOf("")}
    var busy by remember{mutableStateOf(false)}
    var pending by remember{mutableStateOf(store.pending(owner))}
    var endWaiting by remember{mutableStateOf(false)}
    var tools by remember{mutableStateOf(false)}
    var contextSettings by remember{mutableStateOf(false)}
    var memories by remember{mutableStateOf(false)}
    var showHelp by rememberSaveable(owner){mutableStateOf(false)}
    var showRecoveryDetails by rememberSaveable(owner){mutableStateOf(false)}
    LaunchedEffect(vm.busy,store.revision,tools,memories,contextSettings){if(!vm.busy)pending=store.pending(owner)}
    if(memories){MemoryScreen(vm,c){memories=false};return}
    if(tools){MobileCompanionDialog(vm,owner){tools=false};return}
    if(contextSettings){ContextSummaryDialog(vm,c){contextSettings=false};return}
    TaskPage("聊天后端 · ${c.name}",close){
        ToolSection("当前生效") {
            Text(if (fallback) "本会话 · 暂用原 API（首选 ${selected.title}）" else "本会话 · ${selected.title}",
                style = MaterialTheme.typography.titleSmall)
            Text("手机默认模型 · " + vm.config.model.ifBlank { "尚未配置" },
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        AppGroup("切换聊天后端") {
            AppRow("原 API", vm.config.model.ifBlank { "到「模型与 API」设置模型" },
                !vm.busy && !busy && selected != ConversationBackend.Api, UiGlyph.Cloud,
                selected = selected == ConversationBackend.Api) {
                try { vm.selectChatBackend(owner, ConversationBackend.Api); notice = "已切换到原 API" }
                catch (e: Exception) { notice = e.message.orEmpty() }
            }
            HorizontalDivider()
            AppRow("Hermes（服务器）", "经服务器转发，角色回复、上下文和任务分析",
                !vm.busy && !busy && selected != ConversationBackend.Hermes, UiGlyph.Screen,
                selected = selected == ConversationBackend.Hermes) { consent = ConversationBackend.Hermes }
            HorizontalDivider()
            AppRow("OpenClaw（服务器）",
                if (c.interaction.kind == "world") "自由世界支持原 API 和 Hermes（服务器）" else "经服务器转发，单聊、剧情和常规群聊回复",
                !vm.busy && !busy && c.interaction.kind != "world" && selected != ConversationBackend.OpenClaw, UiGlyph.Screen,
                selected = selected == ConversationBackend.OpenClaw) { consent = ConversationBackend.OpenClaw }
            HorizontalDivider()
            AppRow("Wi-Fi 版 OpenClaw", "同一 Wi-Fi 免服务器局域网直连",
                !vm.busy && !busy && selected != ConversationBackend.WifiOpenClaw, UiGlyph.Screen,
                selected = selected == ConversationBackend.WifiOpenClaw) {
                try { vm.selectChatBackend(owner, ConversationBackend.WifiOpenClaw); notice = "已切换到 Wi-Fi 版 OpenClaw" }
                catch (e: Exception) { notice = e.message.orEmpty() }
            }
            HorizontalDivider()
            AppRow("Wi-Fi 版 Hermes", "同一 Wi-Fi 免服务器局域网直连",
                !vm.busy && !busy && selected != ConversationBackend.WifiHermes, UiGlyph.Screen,
                selected = selected == ConversationBackend.WifiHermes) {
                try { vm.selectChatBackend(owner, ConversationBackend.WifiHermes); notice = "已切换到 Wi-Fi 版 Hermes" }
                catch (e: Exception) { notice = e.message.orEmpty() }
            }
        }
        if(notice.isNotBlank())Text(notice,style=MaterialTheme.typography.bodyMedium)
        if(pending!=null){
            val record=pending!!
            val received=record.optString("receivedOutput").isNotBlank()
            Text(if(received)"已收到正文 · 待写入聊天" else "待核对的请求",style=MaterialTheme.typography.titleMedium)
            Text("${modeLabel(record.optString("mode","dialogue"))} · ${hermesPhaseLabel(record.optString("phase","reply"))} · ${record.getJSONObject("body").getString("id").take(8)}",
                style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            Button(enabled=!vm.busy && !busy && !fallback,onClick={when(pending!!.optString("phase")){"toolPlan","artifactReview"->{tools=true;notice="请返回原规划或原产物页面，用相同来源取回结果；不使用新的输入替换原来源。"};"intent"->{vm.resumeHermesIntent(owner);notice="正在核对原快速分析编号；结果回到原消息的待确认入口。"};"memory"->{vm.extractMemories(owner);memories=true};"summaryDraft"->{vm.generateSummary(owner);contextSettings=true};"scene"->{vm.analyzeScene(owner){};notice="正在核对原剧情状态任务，结果会显示为待确认建议。"};else->{val mode=pending!!.optString("mode","dialogue");vm.requestedMode=mode;vm.requestedConversationId=owner;close();vm.requestReply(c.copy(mode=mode),null)}}}){Text("核对原编号并继续原流程")}
            TextButton(onClick={showRecoveryDetails=!showRecoveryDetails}){Text(if(showRecoveryDetails)"收起恢复选项" else "更多恢复选项")}
            if(showRecoveryDetails){
            record.optString("deliveryError").takeIf{it.isNotBlank()}?.let{Text(it,style=MaterialTheme.typography.bodySmall)}
            OutlinedButton(enabled=!busy && !vm.busy,onClick={busy=true;scope.launch{try{
                val cfg=vm.cloudStore.credentials.load();val record=store.pending(owner) ?: error("原请求已处理。")
                require(record.getString("scope")==hermesConfigScope(cfg)){"请恢复原服务器连接后继续。"}
                hermesRpc(cfg,record.getJSONObject("body"));notice="已按同一编号提交；不会新建重复任务。"
            }catch(e:Exception){notice=friendlyApiError(e)}finally{busy=false;pending=store.pending(owner)}}}){Text("继续提交同一编号")}
            TextButton(enabled=!busy && !vm.busy,onClick={endWaiting=true}){Text("保留原记录，结束本轮等待")}
            }
        }
        AppGroup("管理") {
            AppRow("Hermes 任务与连接",onClick=records)
            HorizontalDivider()
            AppRow("工具与执行设备","Python、图片与视频"){tools=true}
            HorizontalDivider()
            AppRow("聊天摘要"){contextSettings=true}
            HorizontalDivider()
            AppRow("长期记忆"){memories=true}
        }
        TextButton(onClick={showHelp=!showHelp}){Text(if(showHelp)"收起使用说明" else "使用说明")}
        if(showHelp) {
            Text("对话和剧情共用本会话的首选后端。主电脑未就绪时可在聊天页手动暂用原 API。QQ、云端主动联系和电脑任务各有独立入口。")
            Text("Hermes 经服务器把本轮选中的设定、历史、记忆和资料交给电脑及模型。快速任务识别也使用所选后端。制作任务由应用的隔离执行器处理。")
            Text("试着说「根据你记得的偏好，推荐今晚吃什么？」或「找几张星空壁纸」。")
        }
    }
    consent?.let { backend ->
        AlertDialog(onDismissRequest = { consent = null }, title = { Text("为这个会话开启 ${backend.title}？") },
            text = { Text("本轮消息、所用角色设定、近期历史、召回记忆及选用的资料会发往已配置的主电脑通道，可能产生模型费用。") },
            confirmButton = { TextButton(enabled = !vm.busy && !busy, onClick = {
                busy = true
                scope.launch {
                    try {
                        if (backend == ConversationBackend.Hermes) hermesConfigScope(vm.cloudConfig)
                        else validateOpenClawTaskConfig(vm.openClawStore.loadHost())
                        vm.selectChatBackend(owner, backend)
                        notice = "已选择 ${backend.title}"
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { notice = friendlyApiError(e) }
                    finally { busy = false; consent = null }
                }
            }) { Text("同意并开启") } }, dismissButton = { TextButton(onClick = { consent = null }) { Text("取消") } })
    }
    if(endWaiting)AlertDialog(onDismissRequest={endWaiting=false},title={Text("结束这轮等待？")},text={Text("不会重做、停止或删除原Hermes任务，原编号继续保留在Hermes任务页。这只解除当前聊天的等待记录；再次发送相同要求可能重复生成并计费。若要停止，请先在原任务页申请。")},confirmButton={TextButton(onClick={store.endWaiting(owner);pending=null;endWaiting=false;notice="本轮等待已结束，原任务记录保留。"}){Text("确认结束等待")}},dismissButton={TextButton(onClick={endWaiting=false}){Text("返回")}})
}
