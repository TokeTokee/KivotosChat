package com.mrfeng.kivotoschat

import android.content.Context
import com.mrfeng.kivotoschat.ui.theme.outgoingMessageContainer
import com.mrfeng.kivotoschat.ui.theme.onOutgoingMessageContainer
import android.util.AtomicFile
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class,ExperimentalFoundationApi::class)
@Composable
internal fun ChatApp(vm: ChatViewModel,cardBatch:RoleCardBatch=remember{RoleCardBatch()}) {
    if (!vm.loaded) {
        ChatStartupScreen(vm.startupFailure, vm::retryStartup)
        return
    }
    val chatPageStates=androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    var noticeDetail by rememberSaveable {mutableStateOf<String?>(null)}
    var modeNotice by remember {mutableStateOf<String?>(null)}
    var modeNoticeVersion by remember {mutableIntStateOf(0)}
    LaunchedEffect(modeNoticeVersion) { if(modeNotice!=null){kotlinx.coroutines.delay(1800);modeNotice=null} }
    noticeDetail?.let {message->AlertDialog(onDismissRequest={noticeDetail=null},title={Text("提示详情")},text={androidx.compose.foundation.text.selection.SelectionContainer {Text(message,Modifier.verticalScroll(rememberScrollState()))}},confirmButton={TextButton(onClick={noticeDetail=null}){Text("关闭")}})}
    val configStore = vm.configStore
    val config = vm.config
    val conversations = vm.conversations
    val requestingId = vm.requestingId
    val requestError = vm.requestError
    val loaded = vm.loaded
    val busy = vm.busy
    var highlightedMention by remember {mutableStateOf<String?>(null)}
    LaunchedEffect(highlightedMention){if(highlightedMention!=null){kotlinx.coroutines.delay(5000);highlightedMention=null}}
    var highlightedAnchors by remember {mutableStateOf<Set<String>>(emptySet())}
    var highlightVersion by remember {mutableStateOf(0)}
    LaunchedEffect(highlightVersion){if(highlightedAnchors.isNotEmpty()){kotlinx.coroutines.delay(5000);highlightedAnchors=emptySet()}}
    var editingMessage by remember {mutableStateOf<Pair<String,ChatMessage>?>(null)}
    var storyRevision by remember { mutableStateOf<Pair<String,ChatMessage>?>(null) }
    storyRevision?.let{(owner,message)->StoryRevisionDialog(vm,owner,message){storyRevision=null}}
    editingMessage?.let {(owner,message)->
        var text by remember(message.id){mutableStateOf(message.text)}
        AlertDialog(onDismissRequest={editingMessage=null},title={Text("修改最后一条消息")},text={Column {Text("保存后以新消息重新排队，旧回复会从本机隐藏。已经提交给接口的原请求无法撤销，其后续回复将丢弃。可能产生新的API费用。");OutlinedTextField(text,{text=it},minLines=2,maxLines=8,modifier=Modifier.fillMaxWidth())}},confirmButton={TextButton(enabled=text.isNotBlank(),onClick={if(vm.replaceLastMessage(owner,message,text))editingMessage=null}){Text("修改并重新发送")}},dismissButton={TextButton(onClick={editingMessage=null}){Text("取消")}})
    }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var startModelSetup by rememberSaveable { mutableStateOf(false) }
    var deviceChatFiles by rememberSaveable { mutableStateOf(false) }
    var showLocalReset by rememberSaveable { mutableStateOf(false) }
    if (showLocalReset) LocalDeviceResetDialog { showLocalReset = false }
    var showPlugins by rememberSaveable { mutableStateOf(false) }
    var showDeviceSync by rememberSaveable { mutableStateOf(false) }
    val syncContext=LocalContext.current
    LaunchedEffect(vm.foreground,vm.deviceSyncSettings,DeviceSyncService.preferenceRevision){
        val intent=android.content.Intent(syncContext,DeviceSyncService::class.java)
        if(!DeviceSyncService.allowed(syncContext,vm))syncContext.stopService(intent)
        else if(vm.foreground&&!DeviceSyncService.running)try{syncContext.startForegroundService(intent)}catch(e:RuntimeException){vm.error="后台同步服务启动失败 · "+e.message}
    }
    LaunchedEffect(vm.foreground, vm.deviceSyncSettings) {
        if (vm.foreground && vm.deviceSyncSettings.tier >= 2) {
            while (true) {
                vm.syncDevices()
                val transferring=vm.deviceTransferLocked && (vm.deviceRemaining>0 || (vm.devicePeerProgress?.second?:0)>0 ||
                    vm.deviceFiles.any{it.optString("wanted").isNotBlank()||it.has("demand")})
                kotlinx.coroutines.delay(if(transferring)240L else if(android.os.SystemClock.elapsedRealtime()<vm.wifiSyncUntil)1200L else 5000L)
            }
        }
    }
    var showHistoryRebuild by rememberSaveable { mutableStateOf(false) }
    var inspectedOwner by rememberSaveable { mutableStateOf<String?>(null) }
    var showContextInspector by rememberSaveable { mutableStateOf(false) }
    var showDirectorySettings by rememberSaveable { mutableStateOf(false) }
    var showAffinitySettings by rememberSaveable { mutableStateOf(false) }
    var showMomentSettings by rememberSaveable { mutableStateOf(false) }
    var showChapters by rememberSaveable { mutableStateOf(false) }
    var showGlobalActivity by rememberSaveable { mutableStateOf(false) }
    var showWorldlines by rememberSaveable { mutableStateOf(false) }
    var showQuickWorldlines by rememberSaveable { mutableStateOf(false) }
    var worldlinePointOwner by rememberSaveable { mutableStateOf<String?>(null) }
    var worldlinePointMessage by rememberSaveable { mutableStateOf<String?>(null) }
    var showWorldlineTimeline by rememberSaveable { mutableStateOf(false) }
    fun closeWorldlines() {
        showWorldlines = false
        showQuickWorldlines = false
        worldlinePointOwner = null
        worldlinePointMessage = null
        showWorldlineTimeline = false
    }
    var entryMode by rememberSaveable { mutableStateOf<String?>(null) }
    var transferOpen by rememberSaveable(vm.activeWorldline){mutableStateOf(false)}
    var directoryTab by rememberSaveable { mutableStateOf("messages") }
    var contactProfileId by rememberSaveable { mutableStateOf<String?>(null) }
    var momentsAuthorId by rememberSaveable { mutableStateOf<String?>(null) }
    var directoryMore by remember { mutableStateOf(false) }
    var directoryFilters by remember { mutableStateOf(false) }
    var directorySortPicker by remember { mutableStateOf(false) }
    var appearanceSettings by remember { mutableStateOf(false) }
    var presenceSettings by remember { mutableStateOf(false) }
    var outreachManager by rememberSaveable { mutableStateOf("") }
    when (outreachManager) {
        "online-quick", "offline-quick" -> OutreachQuickManager(vm,outreachManager=="online-quick") { outreachManager="" }
        "online-default" -> OnlineOutreachDialog(vm.onlineOutreachDefaults(),{outreachManager=""},
            onSave={vm.saveOutreachDefaults(true,onlineValue=it);outreachManager=""},defaultEditor=true)
        "offline-default" -> OutreachDialog(vm.offlineOutreachDefaults(),"",{outreachManager=""},
            onSave={vm.saveOutreachDefaults(false,offlineValue=it);outreachManager=""},defaultEditor=true)
    }
    var showModePicker by rememberSaveable {mutableStateOf(false)}
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var directoryMenuId by remember { mutableStateOf<String?>(null) }
    var relationshipCenter by rememberSaveable { mutableStateOf<String?>(null) }
    var showModeContinuity by rememberSaveable { mutableStateOf(false) }
    if (showModeContinuity) ModeContinuityDialog(vm) { showModeContinuity = false }
    var relationshipReviewMessage by rememberSaveable { mutableStateOf<String?>(null) }
    var relationshipReviewOwner by rememberSaveable { mutableStateOf<String?>(null) }
    var copyRoleId by remember { mutableStateOf<String?>(null) }
    var manageDirectory by rememberSaveable { mutableStateOf(false) }
    var directorySelection by remember { mutableStateOf<Set<String>>(emptySet()) }
    var directoryProfile by remember { mutableStateOf(false) }
    var directoryDisplay by remember { mutableStateOf(false) }
    if(directoryProfile)UserProfileScreen(vm,{directoryProfile=false})
    if(directoryDisplay)ChatDisplayOptions(vm){directoryDisplay=false}
    var memoryConversationId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingIds by remember { mutableStateOf(setOf<String>()) }
    var showGroupSettings by remember { mutableStateOf(false) }
    var showGroup by remember { mutableStateOf(false) }
    var showWorld by remember { mutableStateOf(false) }
    var showInteraction by remember { mutableStateOf(false) }
    var showInteractionDetails by remember { mutableStateOf(false) }
    var showMentionInbox by remember { mutableStateOf(false) }
    if(showMentionInbox)MentionInboxDialog(vm){showMentionInbox=false}
    var showBackup by remember { mutableStateOf(false) }
    var showAvatar by remember { mutableStateOf(false) }
    var openFavorites by remember { mutableStateOf(false) }
    var showSearch by remember { mutableStateOf(false) }
    var showSharedEvents by remember { mutableStateOf(false) }
    var showSummary by remember { mutableStateOf(false) }
    var rolePreferencesOwner by remember { mutableStateOf<String?>(null) }
    var roleLibraryOwner by remember { mutableStateOf<String?>(null) }
    var cardUpdateOwner by remember {mutableStateOf<String?>(null)}
    var restoreCardOwner by remember {mutableStateOf<String?>(null)}
    var worldBookOwner by rememberSaveable {mutableStateOf<String?>(null)}
    var knowledgeOwner by remember {mutableStateOf<String?>(null)}
    var textKnowledgeOwner by rememberSaveable {mutableStateOf<String?>(null)}
    var planSource by remember {mutableStateOf<Pair<String,ChatMessage>?>(null)}
    var knowledgeSources by remember {mutableStateOf<Pair<String,List<KnowledgeCitation>>?>(null)}
    val cardUpdatePicker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->val owner=cardUpdateOwner;cardUpdateOwner=null;if(uri!=null && owner!=null)vm.readReplacementCard(owner,uri)}
    var pendingBackendOwner by rememberSaveable {mutableStateOf<String?>(null)}
    var assistantHubEntry by rememberSaveable{mutableStateOf("")}
    var assistantHubOwner by rememberSaveable { mutableStateOf<String?>(null) }
    if (vm.deviceSyncSettings.tier == 3) pendingBackendOwner?.let{owner->ChatBackendDialog(vm,owner,{pendingBackendOwner=null},{pendingBackendOwner=null;assistantHubOwner=owner})}

    var officeCopyOwner by rememberSaveable{mutableStateOf<String?>(null)}
    officeCopyOwner?.let{OfficeCopyEditDialog(vm,it,{officeCopyOwner=null})}
    var assistantCenterOwner by rememberSaveable {mutableStateOf<String?>(null)}
    var mobileToolsOwner by rememberSaveable {mutableStateOf<String?>(null)}
    var mobileResultOwner by rememberSaveable {mutableStateOf<String?>(null)}
    var mobileResultId by rememberSaveable {mutableStateOf<String?>(null)}
    var privateDesktopSettings by remember {mutableStateOf(false)}
    if(privateDesktopSettings)PrivateDesktopDialog(vm){privateDesktopSettings=false}
    var desktopAccessSettings by remember {mutableStateOf(false)}
    if(desktopAccessSettings)DesktopAccessDialog(vm){desktopAccessSettings=false}
    var assistantSettingsOwner by remember {mutableStateOf<String?>(null)}
    var settingsRoomPicker by remember {mutableStateOf("")}
    var historyRoomId by remember {mutableStateOf<String?>(null)}
    historyRoomId?.let {id->vm.conversations.firstOrNull{it.id==id}?.let{r->
        ChatSearchDialog(r,canEdit=!vm.busy,onFavorite={vm.favoriteMessage(r.id,it)}){historyRoomId=null}
    }}
    var showFileDefault by remember {mutableStateOf(false)}
    if(showFileDefault)FileBackendDialog(vm,""){showFileDefault=false}
    if(settingsRoomPicker.isNotBlank())AlertDialog(onDismissRequest={settingsRoomPicker=""},title={Text("选择会话")},text={
        androidx.compose.foundation.lazy.LazyColumn{
            val rooms=vm.rolesInWorldline().filterNot{it.temporary}
            if(rooms.isEmpty())item{Text("这条世界线还没有会话")}
            items(rooms.size){i->val r=rooms[i];AppRow(r.name,when(settingsRoomPicker){"history"->"";"world-book"->if(r.worldBook.enabled)"引用世界书" else "世界书已关闭";else->if(r.fileAssistantEnabled)"文件助手已开启" else "文件助手已关闭"}){
                when(settingsRoomPicker){"history"->historyRoomId=r.id;"world-book"->worldBookOwner=r.id;else->assistantSettingsOwner=r.id}
                settingsRoomPicker=""
            }}
        }
    },confirmButton={TextButton(onClick={settingsRoomPicker=""}){Text("关闭")}})
    assistantSettingsOwner?.let {owner->AssistantRecognitionDialog(vm,owner){assistantSettingsOwner=null}}
    var showStickers by remember { mutableStateOf(false) }
    var showSceneProposal by remember { mutableStateOf(false) }
    var showCastProposal by remember { mutableStateOf(false) }
    var showSceneCast by remember { mutableStateOf(false) }
    var showScene by remember { mutableStateOf(false) }
    var showAppointments by remember { mutableStateOf(false) }
    var showMore by remember { mutableStateOf(false) }
    var showCloud by remember { mutableStateOf(false) }
    var showMessaging by rememberSaveable {mutableStateOf(false)}
    var showOutreach by remember { mutableStateOf(false) }
    var showDiagnostics by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) vm.error = "通知未获允许。消息仍会保存，可在系统设置中开启通知。"
    }
    var showAddMenu by remember { mutableStateOf(false) }
    var exportConversationId by rememberSaveable { mutableStateOf<String?>(null) }
    var showExport by remember { mutableStateOf(false) }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        cardBatch.start(context,uris,vm.activeWorldline,entryMode?:"dialogue")
    }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val id = exportConversationId
        exportConversationId = null
        if (uri != null && id != null) vm.exportCard(id, uri)
    }

    var textFileRoleId by rememberSaveable { mutableStateOf<String?>(null) }
    var textFileMode by rememberSaveable { mutableStateOf("dialogue") }
    val textFileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val id = textFileRoleId
        textFileRoleId = null
        if (uri != null && id != null) vm.readTextFile(id, textFileMode, uri)
    }
    val textExportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val text = vm.pendingTextExport
        vm.pendingTextExport = null
        if (uri != null && text != null) vm.exportText(uri, text)
        else if (uri != null) vm.error = "待导出内容已失效，请重新选择回复导出。"
    }
    var reviewedQueueId by rememberSaveable {mutableStateOf<String?>(null)}
    fun finishQueueReview(){reviewedQueueId?.let(vm::discardQueueReview);reviewedQueueId=null}
    fun sendCandidateAsChat(candidate:Triple<String,String,String>,withoutAttachments:Boolean=false):Boolean {
        val queued=reviewedQueueId?.takeIf {vm.queuedReview(candidate.first,candidate.second)?.let {row->row.optString("id")==it&&row.optString("text")==candidate.third}==true}
        return if(queued!=null)vm.sendQueueReviewAsChat(queued,withoutAttachments).also {if(it)reviewedQueueId=null} else vm.enqueueMessage(candidate.first,candidate.second,candidate.third.trim())
    }
    var researchCandidate by remember{mutableStateOf<Triple<String,String,String>?>(null)}
    var continuationCandidate by remember{mutableStateOf<ChatContinuationRequest?>(null)}
    var researchAttachedDraft by remember{mutableStateOf<List<ChatAttachment>?>(null)}
    var researchDetail by remember{mutableStateOf<Pair<String,String>?>(null)}
    var outcomesOwner by rememberSaveable{mutableStateOf<String?>(null)}
    var exportReply by remember{mutableStateOf<Pair<String,ChatMessage>?>(null)}
    var preferredReplyExport by remember{mutableStateOf("")}
    var localDelivery by remember{mutableStateOf<LocalDelivery?>(null)}
    var deliveryOwner by rememberSaveable{mutableStateOf<String?>(null)}
    var healthOwner by rememberSaveable{mutableStateOf<String?>(null)}
    var routingOwner by rememberSaveable{mutableStateOf<String?>(null)}
    var openedChatToolReviews by remember{mutableStateOf<Set<String>>(emptySet())}
    continuationCandidate?.let{request->ChatContinuationDialog(vm,request,accepted={continuationCandidate=null;reviewedQueueId=null}){continuationCandidate=null;reviewedQueueId=null}}
    researchCandidate?.let{candidate->
        val operation=researchChatCommand(candidate.third)?.operation
        if(operation in setOf("continue-create","continue-report"))ChatContinuationDialog(vm,ChatContinuationRequest(candidate.first,candidate.third,if(operation=="continue-report")"report"else"create",reviewId=reviewedQueueId),accepted={reviewedQueueId=null;researchCandidate=null}){researchCandidate=null;reviewedQueueId=null}
        else ResearchChatRequestDialog(vm,candidate.first,candidate.third,reviewedQueueId,
            attachments=researchAttachedDraft.orEmpty(),
            sendTextOnly={
                sendCandidateAsChat(candidate,withoutAttachments=true).also { sent ->
                    if(sent&&draftFor(vm.drafts,candidate.first,candidate.second)==candidate.third)
                        vm.updateDraft(candidate.first,candidate.second,"")
                }
            },
            accepted={researchAttachedDraft?.let{vm.consumeChatAttachments(candidate.first,candidate.second,candidate.third,it)};researchAttachedDraft=null;reviewedQueueId=null;researchCandidate=null}
        ){researchAttachedDraft=null;researchCandidate=null;reviewedQueueId=null}
    }
    researchDetail?.let{(owner,id)->ResearchChatResultDialog(vm,owner,id){researchDetail=null}}
    var workflowCandidateRelay by remember{mutableStateOf<Pair<Triple<String,String,String>,TaskIntent>?>(null)}
    var skillCandidate by remember{mutableStateOf<Triple<String,String,String>?>(null)}
    skillCandidate?.let{candidate->ChatSkillRequestDialog(vm,candidate.first,candidate.third,ready={intent->skillCandidate=null;workflowCandidateRelay=intent}){skillCandidate=null;reviewedQueueId=null}}
    var commandTask by remember {mutableStateOf<Triple<String,String,String>?>(null)}
    var chatFollowup by remember {mutableStateOf<ChatFollowupRequest?>(null)}
    chatFollowup?.let {request->key(request){ChatTaskFollowupDialog(vm,request,onAccepted={reviewedQueueId?.let(vm::discardQueueReview);reviewedQueueId=null}){chatFollowup=null;reviewedQueueId=null}}}
    var detectedTaskIntent by remember {mutableStateOf<TaskIntent?>(null)}
    var taskAnalysisIssue by remember {mutableStateOf<Pair<Triple<String,String,String>,String>?>(null)}
    var naturalTask by remember {mutableStateOf<Triple<String,String,String>?>(null)}
    var clarifyTask by remember {mutableStateOf<Pair<Triple<String,String,String>,String>?>(null)}
    var stagedCandidate by remember{mutableStateOf<Pair<Triple<String,String,String>,TaskIntent>?>(null)}
    var mixedCandidate by remember{mutableStateOf<Triple<String,String,List<ChatAttachment>>?>(null)}
    mixedCandidate?.let{(owner,request,files)->key(owner,request){
        DependentWorkflowDialog(vm,owner,files.map{it.name to it.text},mixedWorkflowCommand(request).orEmpty(),
            mixedInitial=true,mixedChatRequest=request,onMixedChatAccepted={
                vm.consumeChatAttachments(owner,"dialogue",request,files)
            }){mixedCandidate=null}
    }}
    stagedCandidate?.let{(candidate,intent)->key(candidate){
        val pythonOnly=intent.kind=="python_workflow"
        val steps=if(pythonOnly)pythonWorkflowEditorText(intent) else intent.pythonGoals.joinToString("\n")
        DependentWorkflowDialog(vm,candidate.first,emptyList(),steps,
            stagedIntent=intent.takeUnless{pythonOnly},reviewId=reviewedQueueId,
            pythonRequest=candidate.third.takeIf{pythonOnly}){stagedCandidate=null;reviewedQueueId=null}
    }}
    var workflowCandidate by remember{mutableStateOf<Pair<Triple<String,String,String>,TaskIntent>?>(null)}
    LaunchedEffect(workflowCandidateRelay){workflowCandidateRelay?.let{workflowCandidate=it;workflowCandidateRelay=null}}
    var chatWorkflowFocus by remember{mutableStateOf<Pair<String,String>?>(null)}
    var chatWorkflowTaskFocus by remember{mutableStateOf<Pair<String,String>?>(null)}
    chatWorkflowFocus?.let{(owner,id)->ComputerWorkflowsDialog(vm,owner,onOpenTask={task->chatWorkflowTaskFocus=owner to task},initialWorkflowId=id){chatWorkflowFocus=null}}
    chatWorkflowTaskFocus?.let{(owner,id)->AssistantTasksDialog(vm,owner,export={vm.pendingTextExport=it;textExportLauncher.launch("KivotosChat-task.txt")},initialTaskId=id){chatWorkflowTaskFocus=null}}
    workflowCandidate?.let{(candidate,intent)->key(candidate){ChatWorkflowDialog(vm,candidate.first,candidate.third,intent,reviewedQueueId,saved={id->
        if(draftFor(vm.drafts,candidate.first,candidate.second)==candidate.third)vm.updateDraft(candidate.first,candidate.second,"")
        reviewedQueueId=null;workflowCandidate=null;chatWorkflowFocus=candidate.first to id
    }){workflowCandidate=null;reviewedQueueId=null}}}
    fun analyzeCandidate(candidate: Triple<String,String,String>,supplemented: Boolean=false) {
        val c=vm.conversations.firstOrNull{it.id==candidate.first}
        if(c!=null && vm.selectedMobileTool(c,candidate.second,candidate.third)!=null){
            if(vm.enqueueMessage(candidate.first,candidate.second,candidate.third.trim()) && draftFor(vm.drafts,candidate.first,candidate.second)==candidate.third)vm.updateDraft(candidate.first,candidate.second,"")
            return
        }
        vm.analyzeTaskIntent(candidate.first,candidate.second,candidate.third) {intent,issue ->
            when {
                issue!=null -> taskAnalysisIssue=candidate to issue
                intent?.kind=="research" -> researchCandidate=candidate
                intent?.kind=="workflow_skill" -> skillCandidate=candidate
                intent?.kind in setOf("text","computer_files","computer_snapshots","computer_documents","computer_web","computer_desktop","python","image","video") -> {detectedTaskIntent=intent;naturalTask=candidate}
                intent!=null && intent.kind in setOf("staged_workflow","python_workflow") -> stagedCandidate=candidate to intent
                intent?.kind=="workflow" -> workflowCandidate=candidate to intent
                intent?.kind=="followup" -> chatFollowup=ChatFollowupRequest(candidate.first,candidate.third,intent)
                intent?.kind=="clarify" -> clarifyTask=candidate to intent.reason
                intent?.kind=="unsupported" -> taskAnalysisIssue=candidate to intent.reason
                intent?.kind=="chat" && supplemented -> taskAnalysisIssue=candidate to "补充后识别为普通聊天，没有创建或执行任务。请核对内容，再选择编辑或作为聊天发送。"
                intent?.kind=="chat" -> if(vm.enqueueMessage(candidate.first,candidate.second,candidate.third.trim()) && draftFor(vm.drafts,candidate.first,candidate.second)==candidate.third) vm.updateDraft(candidate.first,candidate.second,"")
                else -> taskAnalysisIssue=candidate to "未取得有效的任务分析结果。"
            }
        }
    }
    clarifyTask?.let {(candidate,reason)->key(candidate) {
        val (owner,mode,original)=candidate
        fun keep(text: String): Boolean {
            if(draftFor(vm.drafts,owner,mode)!=original) {clarifyTask=null;vm.error="输入框内容已变化，保留当前草稿，请重新发送识别。";return false}
            vm.updateDraft(owner,mode,text);clarifyTask=null;return true
        }
        TaskClarificationDialog(original,reason,vm.busy,submit={text->if(keep(text)) analyzeCandidate(Triple(owner,mode,text),true)},back={keep(it)})
    }}
    taskAnalysisIssue?.let { (candidate,reason) ->
        val (owner,mode,original)=candidate
        AlertDialog(onDismissRequest={taskAnalysisIssue=null;reviewedQueueId=null},title={Text("任务分析提示")},text={Text(reason+if(reviewedQueueId!=null)"\n\n原消息保存在此会话待确认队列，可取回编辑或作为普通聊天发送。" else "\n\n原消息保留在输入框。你可以补充要求后重发，或明确选择作为普通聊天发送。")},confirmButton={TextButton(onClick={val id=reviewedQueueId;if(id==null||vm.editQueueReview(id)){reviewedQueueId=null;taskAnalysisIssue=null}}) {Text("返回编辑")}},dismissButton={TextButton(onClick={
            if(sendCandidateAsChat(candidate)) {if(draftFor(vm.drafts,owner,mode)==original) vm.updateDraft(owner,mode,"");taskAnalysisIssue=null}
        }) {Text("作为普通聊天发送")}})
    }
    naturalTask?.let {candidate ->
        val (owner,mode,original)=candidate
        val mobileIntent=detectedTaskIntent?.takeIf {it.kind in mobileRouteKinds}
        val files=detectedTaskIntent?.let {it.kind=="computer_files"} ?: requestedComputerFileTask(original)
        val snapshots=detectedTaskIntent?.let {it.kind=="computer_snapshots"} ?: requestedComputerSnapshotTask(original)
        val documents=detectedTaskIntent?.let {it.kind=="computer_documents"} ?: requestedComputerDocumentTask(original)
        var directDeliveryFormats by remember(candidate){mutableStateOf<Set<String>>(emptySet())}
        var documentPath by remember(candidate) {mutableStateOf(suggestedDocumentPath(original))}
        val desktop=detectedTaskIntent?.kind=="computer_desktop"
        val web=detectedTaskIntent?.kind=="computer_web"
        val executor=if(files || snapshots || documents || web || desktop) "openclaw" else requestedTaskExecutor(original)
        val goal=detectedTaskIntent?.goal?.takeIf {it.isNotBlank()} ?: original.trim()
        AlertDialog(onDismissRequest={naturalTask=null;reviewedQueueId=null},title={Text("确认助手任务")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            routeByKind(detectedTaskIntent?.kind.orEmpty())?.let {route->Text("所选工具："+route.title,style=MaterialTheme.typography.titleMedium)}
            if(executor=="openclaw" && mobileIntent==null)Text("目标电脑："+desktopEnvironmentLabel(vm.desktopEnvironment)+" · OpenClaw")
            Text(
            (if(mobileIntent!=null) (routeByKind(mobileIntent.kind)?.requirement.orEmpty()+"\n选择原因："+mobileIntent.reason+"\n编写后端："+(if(vm.usesHermes(owner))"主电脑 Hermes（电脑需在线）"else"原云端 API")+"；Python执行策略："+(if(vm.mobileExecutionTarget(owner)=="android")"手机执行"else"主电脑优先、手机后备")+"。\n") else if(desktop) DESKTOP_TASK_NOTICE else if(web) WEB_TASK_NOTICE else if(documents) DOCUMENT_TASK_NOTICE else if(snapshots) "只读查询电脑保护快照或校验指定版本，不修改或恢复文件。" else if(files) "将在电脑工作目录内实际创建、读取或修改文件；修改前要求备份。" else "将作为文字任务处理。")+
            (if(mobileIntent!=null)"确认后只创建这一项制作／检索任务，进度和真实附件回到原会话。" else "确认后，这句话会留在当前对话，进度和结果也会回到这里；任务中心保留记录。"+(if(executor=="openclaw")"会额外调用当前API生成角色回应，失败时保留事实回执。"else"只调用一次模型整理，完成后直接显示角色结果。")+"")+
            (if(mobileIntent!=null)""else if(executor=="openclaw") "电脑需要在线，停止手机等待不会取消电脑任务。" else "将调用当前API。")+"\n\n原话："+original+(if(goal!=original.trim()) "\n\n识别的执行要求（请核对）："+goal else ""))
            if(executor=="direct"&&mobileIntent==null){
                Text("文字完成后自动制作文件（可选）")
                Row{listOf("word","xlsx","pptx").forEach{f->FilterChip(selected=f in directDeliveryFormats,onClick={directDeliveryFormats=if(f in directDeliveryFormats)directDeliveryFormats-f else directDeliveryFormats+f},label={Text(deliveryFormats[f].orEmpty())})}}
                if("xlsx" in directDeliveryFormats)Text("Excel使用结果中的Markdown表格；建议任务要求明确写出要列哪些列。",style=MaterialTheme.typography.bodySmall)
            }
            if(documents) OutlinedTextField(documentPath,{documentPath=it.take(400)},Modifier.fillMaxWidth(),label={Text("输出Office相对路径")},singleLine=true)
        }},
            confirmButton={TextButton(enabled=!vm.busy && (!documents || validDocumentPath(documentPath)),onClick={
                if(mobileIntent!=null){
                    try {if(vm.confirmMobileGoal(owner,mode,original,mobileIntent,reviewedQueueId)){if(draftFor(vm.drafts,owner,mode)==original)vm.updateDraft(owner,mode,"");reviewedQueueId=null;naturalTask=null}}catch(e:Exception){vm.error=e.message}
                }else vm.queueTextTask(owner,("任务："+goal.lineSequence().first()).take(80),goal,"",{
                    if(draftFor(vm.drafts,owner,mode)==original) vm.updateDraft(owner,mode,"")
                    finishQueueReview();naturalTask=null
                },startNow=true,executor=executor,computerFiles=files,computerSnapshots=snapshots,computerDocuments=documents,computerWeb=web,computerDesktop=desktop,documentPath=documentPath,chatText=original,chatMode=mode,deliverFormats=if(executor=="direct")directDeliveryFormats else emptySet())
            }) {Text("确认并执行")}},
            dismissButton={Column {
                FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){TextButton(enabled=!vm.busy,onClick={commandTask=candidate;naturalTask=null}) {Text("修改要求")}
                    TextButton(onClick={naturalTask=null;reviewedQueueId=null}) {Text("返回聊天")}
                }
                TextButton(enabled=!vm.busy,onClick={
                    if(sendCandidateAsChat(candidate)) {
                        if(draftFor(vm.drafts,owner,mode)==original) vm.updateDraft(owner,mode,"")
                        naturalTask=null
                    }
                }) {Text("作为普通聊天发送")}
            }})
    }
    commandTask?.let { (owner,mode,original) -> key(owner,mode,original) {
        val query=remember {searchCommand(original)}
        val message=remember {if(query==null) ChatMessage(text=detectedTaskIntent?.goal?.takeIf {it.isNotBlank()} ?: taskCommand(original) ?: original.trim(),mine=true,mode=mode) else null}
        TextTaskEditor(vm,owner,query!=null,message=message,initialQuery=query,chatText=original,chatMode=mode,suggestedFiles=detectedTaskIntent?.let {it.kind=="computer_files"},suggestedSnapshots=detectedTaskIntent?.let {it.kind=="computer_snapshots"},suggestedDocuments=detectedTaskIntent?.let {it.kind=="computer_documents"},suggestedWeb=detectedTaskIntent?.let {it.kind=="computer_web"},suggestedDesktop=detectedTaskIntent?.let {it.kind=="computer_desktop"},onSaved={
            if(draftFor(vm.drafts,owner,mode)==original) vm.updateDraft(owner,mode,"")
            finishQueueReview();vm.error="任务已保存，状态会显示在当前对话。"
        }) {commandTask=null;reviewedQueueId=null}
    }}
    var finishDocumentTask by remember {mutableStateOf<Pair<String,AssistantTask>?>(null)}
    finishDocumentTask?.let {(owner,task) ->key(owner,task.id) {DocumentFinishDialog(vm,owner,task) {finishDocumentTask=null}}}
    var reviewDraftTask by remember {mutableStateOf<Pair<String,AssistantTask>?>(null)}
    reviewDraftTask?.let {(owner,task) ->key(owner,task.id) {ReviewDraftEditor(vm,owner,task) {reviewDraftTask=null}}}
    var messageTask by remember {mutableStateOf<Pair<String,ChatMessage>?>(null)}
    messageTask?.let { (owner,message) -> key(owner,message.id) {
        TextTaskEditor(vm,owner,false,message=message) {messageTask=null}
    }}
    var taskOwner by rememberSaveable {mutableStateOf<String?>(null)}
    var taskFocusId by rememberSaveable {mutableStateOf<String?>(null)}
    var workflowResultId by rememberSaveable {mutableStateOf<String?>(null)}
    outcomesOwner?.let{owner->ConversationOutcomesDialog(vm,owner,{row->when(row.kind){
        "研读"->researchDetail=owner to row.id
        "制作"->{mobileResultOwner=owner;mobileResultId=row.id}
        "流程"->workflowResultId=row.id
        "电脑"->{taskOwner=owner;taskFocusId=row.id}
        "回复"->vm.conversations.firstOrNull{it.id==owner}?.let{c->c.messages.firstOrNull{it.id==row.id}?.let{exportReply=c.name to it}}
    }}){outcomesOwner=null}}
    vm.deliveryDetailId?.let{DeliveryJobDetail(vm,it){vm.showDeliveryDetail(null)}}
    localDelivery?.let{LocalDeliveryResultDialog(it){localDelivery=null}}
    deliveryOwner?.let{DeliveryCenterScreen(vm,it){deliveryOwner=null}}
    healthOwner?.let{owner->ConversationHealthScreen(vm,owner,{healthOwner=null}){key->healthOwner=null;assistantHubEntry=key;assistantHubOwner=owner}}
    routingOwner?.let{owner->ToolDispatchDialog(vm,owner,{routingOwner=null}){key->routingOwner=null;assistantHubEntry=key;assistantHubOwner=owner}}
    exportReply?.let{(name,message)->vm.conversations.firstOrNull{c->(c.messages.any{it.id==message.id}||c.assistantTasks.any{message.id==it.id+"-result"})}?.id?.let{owner->ConversationExportDialog(vm,owner,name,message,preferredReplyExport){exportReply=null;preferredReplyExport=""}}}
    taskOwner?.let {id -> AssistantTasksDialog(vm,id,{text -> vm.pendingTextExport=text;textExportLauncher.launch("KivotosChat-task.txt")},initialTaskId=taskFocusId) {taskOwner=null;taskFocusId=null} }
    mobileToolsOwner?.let{owner->MobileCompanionDialog(vm,owner){mobileToolsOwner=null}}
    mobileResultOwner?.let{owner->PythonWorkshopDialog(vm,owner,focusId=mobileResultId){mobileResultOwner=null;mobileResultId=null}}
    workflowResultId?.let{id->WorkflowResultsDialog(vm,id){workflowResultId=null}}
    assistantHubOwner?.let { owner -> AssistantHubPages(vm,owner,{text->vm.pendingTextExport=text;textExportLauncher.launch("KivotosChat-export.txt")},initialRoute=assistantHubEntry){assistantHubOwner=null;assistantHubEntry=""} }
    assistantCenterOwner?.let {owner->AssistantCenterDialog(vm,owner,export={text->vm.pendingTextExport=text;textExportLauncher.launch("KivotosChat-task.txt")},exportReport={text->vm.pendingTextExport=text;textExportLauncher.launch("KivotosChat-status-report.txt")},backup={showBackup=true}){assistantCenterOwner=null}}
    vm.textFilePreview?.takeUnless{vm.textFileHidden}?.let { preview -> TextFileDialog(vm, preview) { text ->
        vm.pendingTextExport = text
        textExportLauncher.launch("KivotosChat-summary.txt")
    } }

    val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) vm.inspectBackup(uri) }
    vm.backupPreview?.let { backup ->
        var restoreAppearance by rememberSaveable(backup.createdAt) { mutableStateOf(false) }
        var restoreSocialSettings by rememberSaveable(backup.createdAt) { mutableStateOf(false) }
        TaskPage("备份恢复预览", vm::dismissBackupPreview, footer = {
            Button(enabled = !busy, onClick = { vm.restoreBackup(restoreAppearance, restoreSocialSettings) }, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                Text(if (busy) "正在恢复…" else "恢复为副本")
            }
        }) {
            val date = backup.createdAt.takeIf { it > 0 }?.let { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(Date(it)) }
            date?.let { Text("备份时间 · $it", style = MaterialTheme.typography.titleMedium) }
            Text("${backup.conversations.size} 个会话 · ${backup.conversations.sumOf { it.messages.size }} 条消息 · ${backup.drafts.size} 份草稿")
            if (backup.relationships.isNotEmpty()) Text("${backup.relationships.size} 条角色关系 · 恢复到副本")
            Text("${backup.images.size} 张图片" + if (backup.missingImageCount > 0) " · 缺失 ${backup.missingImageCount} 张" else "",
                color = if (backup.missingImageCount > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
            Text("恢复为独立副本，当前会话保留。服务器连接、旧约定和 ${backup.skippedQueue} 条待发送消息不恢复。",
                style = MaterialTheme.typography.bodySmall)
            backup.preferences?.let {
                ToolSection("应用设置") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(restoreAppearance, { restoreAppearance = it }, enabled = !busy)
                        Text("同时恢复主题和在线陪伴总开关")
                    }
                }
            }
            backup.social?.let { social ->
                ToolSection("个人资料与动态") {
                    Text("${social.postCount} 条我的动态 · 合并到对应世界线")
                    if (social.profile != null || social.rules != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(restoreSocialSettings, { restoreSocialSettings = it }, enabled = !busy)
                            Text("同时替换本机个人资料与动态设置")
                        }
                    }
                }
            }
            if (backup.conversations.isNotEmpty()) AppGroup("备份中的会话") {
                backup.conversations.take(8).forEach { conversation ->
                    Text(conversation.name, Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                        maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                }
                if (backup.conversations.size > 8) Text("还有 ${backup.conversations.size - 8} 个会话", Modifier.padding(14.dp),
                    style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    val backupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri -> if (uri != null) vm.exportBackup(uri) }
    if (showBackup) AlertDialog(onDismissRequest = { showBackup = false }, title = { Text("导出本地备份") }, text = {
        Text("包含角色、聊天、记忆、关系环、剧情状态、摘要、表情图片、输入草稿、个人资料、动态设置、我的动态和待发送队列。聊天内容可能涉及隐私，请妥善保管。API 设置与服务器令牌不导出。恢复时创建独立会话副本。")
    }, confirmButton = { TextButton(enabled = !busy, onClick = { showBackup = false; backupLauncher.launch("KivotosChat-" + SimpleDateFormat("yyyyMMdd-HHmm", Locale.ROOT).format(Date()) + ".zip") }) { Text("选择保存位置") } }, dismissButton = { TextButton(onClick = { showBackup = false }) { Text("取消") } })

    LaunchedEffect(vm.requestedConversationId, loaded) {
        val requested = vm.requestedConversationId
        if (loaded && requested != null) {
            showChapters = false
            showGlobalActivity = false
            showInteractionDetails=false;showInteraction=false;showGroupSettings=false
            val owner = conversations.firstOrNull { it.id == requested }
            val target = vm.requestedMessageId
            if (owner != null) {
                val message = owner.messages.firstOrNull { it.id == target && it.status != "context" }
                vm.selectWorldline(owner.worldline.id)
                closeWorldlines()
                selectedId = owner.id
                entryMode = message?.mode ?: vm.requestedMode ?: owner.mode
                memoryConversationId = null
                showSettings = false; showDirectorySettings = false; showCloud = false
                showOutreach = false; showDiagnostics = false; showMore = false
                if (target != null && message == null) {
                    vm.requestedMessageId = null
                    vm.error = "要定位的原消息已不在当前记录中。"
                }
            } else {
                vm.requestedMessageId = null
                vm.error = "通知对应的角色已不存在。"
            }
            vm.requestedMode = null
            vm.requestedConversationId = null
        }
    }
    val memoryConversation = conversations.find { it.id == memoryConversationId }
    if (memoryConversation != null) {
        MemoryScreen(vm, memoryConversation) { memoryConversationId = null }
        return
    }



    var showCreate by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(selectedId) { modeNotice = null }
    val selected = conversations.find { it.id == selectedId }?.let { it.copy(mode = if(it.interaction.kind=="world")"story"else entryMode ?: it.mode) }
    val modelContext=androidx.compose.ui.platform.LocalContext.current
    val profilePrefs=remember(modelContext){messageActionPrefs(modelContext)}
    var profileRevision by remember{mutableIntStateOf(0)}
    DisposableEffect(profilePrefs,selected?.id){
        val owner=selected?.id
        val listener=android.content.SharedPreferences.OnSharedPreferenceChangeListener{_,k->if(k=="chat-profile:$owner")profileRevision++}
        profilePrefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose{profilePrefs.unregisterOnSharedPreferenceChangeListener(listener)}
    }
    val profileId=remember(selected?.id,profileRevision){selected?.let{vm.roomProfile(it.id)}.orEmpty()}
    val effectiveConfig=if(profileId.isBlank())vm.config else key(profileId){
        val value by produceState(ApiConfig(),profileId,vm.config,showSettings){value=vm.configStore.loadProfiles().profiles.firstOrNull{it.id==profileId}?.config?:ApiConfig()}
        value
    }

    SideEffect { vm.setVisibleChat(selected?.id, selected?.mode) }
    var showRoomScene by rememberSaveable(selectedId) { mutableStateOf(false) }
    var showForceRoomScene by rememberSaveable(selectedId) { mutableStateOf(false) }
    var showTemporaryBranch by rememberSaveable(selectedId) { mutableStateOf(false) }
    if (showForceRoomScene && selected != null) {
        ForceRoomSceneDialog(vm, selected) { showForceRoomScene = false }
    }
    if (showTemporaryBranch && selected != null) {
        AlertDialog(
            onDismissRequest = { showTemporaryBranch = false },
            title = { Text("新建临时对话") },
            text = { Text("从当前${if (selected.mode == "story") "剧情" else "对话"}复制已完成的聊天和已保存的记忆。分支会单独保存，之后两边各自继续。") },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    vm.branchTemporaryConversation(selected.id, selected.mode) { id ->
                        showTemporaryBranch = false
                        entryMode = selected.mode
                        selectedId = id
                    }
                }) { Text("创建并进入") }
            },
            dismissButton = { TextButton(onClick = { showTemporaryBranch = false }) { Text("取消") } }
        )
    }
    val openRoomScene = selectedId?.let { it in vm.roomSceneOpenRequests } == true
    LaunchedEffect(selectedId, openRoomScene) {
        val owner = selectedId
        if (owner != null && openRoomScene) {
            showRoomScene = true
            vm.consumeRoomSceneOpen(owner)
        }
    }
    if (showRoomScene && selected != null) {
        RoomSceneDraftDialog(vm, selected.id) { showRoomScene = false }
    }
    val localDeliveries=rememberDeliveryList(selected?.id,vm.deliveryRevision)
    var showCardRecords by rememberSaveable{mutableStateOf(false)}
    var showFailureRaw by remember {mutableStateOf(false)}
    var rawRequestsFirst by remember {mutableStateOf(false)}
    if(showCardRecords){
        var query by remember{mutableStateOf("")};var opened by remember{mutableStateOf("")}
        val clipboard=androidx.compose.ui.platform.LocalClipboardManager.current
        TaskPage("角色卡记录",{showCardRecords=false}){
            OutlinedTextField(query,{query=it},modifier=Modifier.fillMaxWidth(),singleLine=true,label={Text("搜索角色或世界线")})
            vm.conversations.filter{it.members.isEmpty()&&it.interaction.kind!="world"&&(it.name+it.worldline.name).contains(query,true)}.forEach{r->
                OutlinedButton({opened=if(opened==r.id)"" else r.id},modifier=Modifier.fillMaxWidth()){RoleAvatar(r.name,r.avatarId,Modifier.size(32.dp));Text(r.name+" · "+r.worldline.name)}
                if(opened==r.id){RecordSection("个人签名",r.contactCard.introduction.ifBlank{"未设置"});RecordSection("角色设定",r.persona);RecordSection("开场白",r.greeting)
                    val card=remember(r.sourceCardJson){runCatching{parseCharacterCard(r.sourceCardJson)}.getOrNull()}
                    card?.alternateGreetings?.forEachIndexed{i,g->Text("备用开场白 "+(i+1));Text(g)}
                    card?.notes?.takeIf{it.isNotBlank()}?.let{RecordSection("作者备注",it)}
                    if(r.worldBook.entries.isNotEmpty()){RecordSection("世界书",r.worldBook.entries.joinToString("\n\n"){it.title+"\n"+it.content})}
                    var expanded by remember(r.id){mutableStateOf(false)}
                    if(r.sourceCardJson.isNotBlank()){TextButton({expanded=!expanded}){Text(if(expanded)"收起原始 JSON" else "查看原始 JSON")};if(expanded)RecordSection("完整 JSON",r.sourceCardJson)}
                    FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){TextButton({clipboard.setText(androidx.compose.ui.text.AnnotatedString(r.persona))}){Text("复制设定")}
                    TextButton({exportConversationId=r.id;exportLauncher.launch(r.name+".json")}){Text("导出 JSON")}
                    TextButton({showCardRecords=false;showDirectorySettings=false;vm.openConversationMessage(r.id,r.mode,r.messages.lastOrNull()?.id);selectedId=r.id}){Text("前往聊天")}}
                }
            }
        };return
    }
    if(showFailureRaw)RawReplyDialog(vm,selectedId,rawRequestsFirst) {showFailureRaw=false;rawRequestsFirst=false}
    val finalFailure=selected?.let {vm.finalFailure(it.id,it.mode)}
    if(finalFailure!=null&&!showFailureRaw)AlertDialog(onDismissRequest={},title={Text(finalFailure.optString("title","本轮处理未完成"))},text={Text(finalFailure.getString("message")+"\n\n原消息与任务编号已保留。隐藏进度不隐藏最终结果；不会自动重做电脑操作。")},confirmButton={TextButton(onClick={vm.dismissFinalFailure(finalFailure.getString("owner"),finalFailure.getString("id"))}){Text("知道了")}},dismissButton={TextButton(onClick={vm.dismissFinalFailure(finalFailure.getString("owner"),finalFailure.getString("id"));showFailureRaw=true}){Text("查看RAW")}})

    fun selectExchangeMode(mode:String){
        showModePicker=false
        if(selected?.members?.isNotEmpty()==true||selected?.interaction?.kind=="world")return
        manageDirectory=false;directorySelection=emptySet();showMore=false
        val changed=entryMode!=mode
        entryMode=mode
        if(changed){modeNotice="已切换为${shortModeLabel(mode)}模式";modeNoticeVersion++}
        if(selected!=null&&!busy&&selected.mode!=mode)vm.changeMode(selected.id,mode)
    }
    if(showModePicker)ModePickerDialog(entryMode ?: "dialogue",::selectExchangeMode){showModePicker=false}
    val visibleMessages = selected?.messages?.filter { it.mode == selected.mode && it.status != "context" }.orEmpty()
    val queuedMessages = selected?.let { vm.queuedMessages(it.id, it.mode) }.orEmpty()
    val roomFiles=remember(vm.deviceFiles,selected?.id,selected?.mode){
        vm.deviceFiles.filter{selected!=null && !it.optBoolean("removed") && !it.optBoolean("draft") && it.optString("room")==selected.id && normalizeMode(it.optString("mode"))==selected.mode}
            .associateBy{"device-file-"+it.getString("id")}
    }
    val chatFileScope=rememberCoroutineScope()
    var readingCard by remember(selected?.id,selected?.mode){mutableStateOf<ChatAttachment?>(null)}
    readingCard?.let{file->
        AlertDialog(onDismissRequest={readingCard=null},title={Text(file.name)},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){androidx.compose.foundation.text.selection.SelectionContainer{Text(file.text)}}},
            confirmButton={TextButton(onClick={
                try{selected?.let{vm.addChatAttachments(it.id,it.mode,listOf(file))};readingCard=null}
                catch(e:Exception){vm.error=e.message}
            }){Text("附到输入框")}},dismissButton={TextButton(onClick={readingCard=null}){Text("关闭")}})
    }
    val ranges=selected?.let{scriptRanges(it.id+":"+it.mode)}.orEmpty()
    val displayMessages=remember(visibleMessages,queuedMessages,roomFiles,ranges){
        val showing=if(ranges.isEmpty())visibleMessages else visibleMessages.filter{m->ranges.all{m.id in it}}
        deviceCardTimeline(showing,roomFiles,selected?.mode?:"dialogue")+queuedMessages
    }
    if (deletingIds.isNotEmpty()) AlertDialog(onDismissRequest = { if (!busy) deletingIds = emptySet() }, title = { Text("确认删除${deletingIds.size}个会话？") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text(conversations.filter { it.id in deletingIds }.joinToString("\n") { it.name })
            Text("将删除这些会话的本地聊天、记忆、摘要、剧情状态和待发送消息，无法直接撤销；需要保留时请先导出备份。其他角色与现有群成员设定快照不受影响。\n连接过服务器的角色会先暂停联系；已知QQ绑定先暂停，外部配置和历史保留，可到QQ接入页单独管理。已经发出的通知或QQ消息可能仍存在。")
        }
    }, confirmButton = { TextButton(enabled = !busy, onClick = {
        vm.deleteConversations(deletingIds) { if (selectedId in deletingIds) selectedId = null; directorySelection=directorySelection-deletingIds;deletingIds = emptySet();if(directorySelection.isEmpty())manageDirectory=false }
    }) { Text("确认删除") } }, dismissButton = { TextButton(enabled = !busy, onClick = { deletingIds = emptySet() }) { Text("取消") } })
    directoryMenuId?.let { id -> conversations.firstOrNull{it.id==id}?.let{role->RoleDirectoryMenu(role,!busy,id in vm.pinnedConversations,vm.isConversationMuted(id),action={key->
        directoryMenuId=null
        when(key){
            "pin"->vm.toggleConversationPin(id)
            "mute"->vm.toggleConversationMute(id)
            "archive"->vm.toggleConversationArchive(id)
            "read"->vm.markRepliesSeen(id,directoryMode(role,entryMode ?: "dialogue"))
            "relationships"->relationshipCenter=id
            "unread"->{
                val mode = directoryMode(role, entryMode ?: "dialogue")
                vm.firstUnreadReply(id, mode)?.let { vm.openConversationMessage(id, mode, it.id) }
            }
            "settings"->if(role.interaction.kind=="world"){selectedId=id;entryMode="story";showInteraction=true}else if(role.members.isEmpty()){editingId=id;showCreate=true}else{selectedId=id;entryMode="dialogue";showGroupSettings=true}
            "copy"->copyRoleId=id
            "delete"->deletingIds=setOf(id)
            "tools"->assistantHubOwner=id
        }
    },close={directoryMenuId=null},hasUnread=vm.unreadReplies(id,directoryMode(role,entryMode ?: "dialogue"))>0,
        archived=id in vm.archivedConversations)} }
    relationshipCenter?.let { RelationshipRingPage(vm, it) { relationshipCenter = null } }
    relationshipReviewMessage?.let { id ->
        RelationshipUpdateReview(vm, relationshipReviewOwner.orEmpty(), id) {
            relationshipReviewMessage = null
            relationshipReviewOwner = null
        }
    }
    if (showQuickWorldlines && selectedId == null && directoryTab == "messages") {
        WorldlineQuickPicker(vm, dismiss = { showQuickWorldlines = false }, manage = {
            showQuickWorldlines = false
            showWorldlines = true
        }) { line ->
            vm.selectWorldline(line.id)
            showQuickWorldlines = false
        }
    }
    if (showWorldlines) WorldlinePage(vm, close = ::closeWorldlines,
        initialPoint = worldlinePointOwner?.let { owner -> worldlinePointMessage?.let { StoryBranchPoint(owner, it) } },
        openTimeline = showWorldlineTimeline) {
        closeWorldlines()
        showDirectorySettings = false
        selectedId = null
        contactProfileId = null
        momentsAuthorId = null
        manageDirectory = false
        directorySelection = emptySet()
    }
    copyRoleId?.let{id->conversations.firstOrNull{it.id==id}?.let{CopyRoleDialog(vm,it){copyRoleId=null}}}
    if(showWorld)CreateWorldDialog(vm,{showWorld=false}){selectedId=it;entryMode="story"}
    if(showInteractionDetails&&selected!=null)InteractionDetailsDialog(vm,selected,{showInteractionDetails=false;showInteraction=true}){showInteractionDetails=false}
    if(showInteraction&&selected!=null)InteractionSettingsDialog(vm,selected){showInteraction=false}
    if (showGroupSettings && selected != null) GroupSettingsDialog(vm, selected) { showGroupSettings = false }
    if (showGroup) CreateGroupDialog(vm, { showGroup = false }) { selectedId = it; entryMode = "dialogue" }
    if (showAvatar && selected != null) AvatarDialog(vm, selected) { showAvatar = false }
    if (showSearch && selected != null) ChatSearchDialog(selected, favoritesInitially = openFavorites, canEdit = !busy, onFavorite = { vm.favoriteMessage(selected.id, it) }) { showSearch = false }
    if (showSharedEvents && selected != null) SharedEventsDialog(vm,selected) { showSharedEvents=false }
    roleLibraryOwner?.let {owner->RoleLibraryDialog(vm,owner,dismiss={roleLibraryOwner=null})}
    rolePreferencesOwner?.let {owner->RoleExperienceDialog(vm,owner){rolePreferencesOwner=null}}
    if (showSummary && selected != null) ContextSummaryDialog(vm, selected) { showSummary = false }
    if (showStickers && selected != null) StickerDialog(vm, selected) { showStickers = false }
    if (showSceneProposal && selected != null) SceneProposalDialog(vm, selected) { showSceneProposal = false }
    if (showCastProposal && selected != null) CastProposalDialog(vm, selected) { showCastProposal = false }
    if (showSceneCast && selected != null) SceneCastDialog(vm, selected) { showSceneCast = false }
    if (showScene && selected != null) SceneDialog(vm, selected) { showScene = false }
    if (showAppointments && selected != null) AppointmentDialog(vm, selected) { showAppointments = false }
    if(vm.deviceSyncSettings.tier == 3 && showMessaging && selected!=null)MessagingDialog(vm,selected.id){showMessaging=false}
    if (vm.deviceSyncSettings.tier == 3 && showCloud && selected != null) CloudDialog(vm, selected) { showCloud = false }
    if (showOutreach && selected != null) RoleOutreachSettings(vm,selected.id){showOutreach=false}
    if (showDiagnostics) AlertDialog(onDismissRequest = { showDiagnostics = false }, title = { Text("运行诊断") },
        text = { Column(Modifier.verticalScroll(rememberScrollState())){androidx.compose.foundation.text.selection.SelectionContainer{Text(RequestDiagnostics.read(context))}} }, confirmButton = { TextButton(onClick = { showDiagnostics = false }) { Text("关闭") } })
    knowledgeOwner?.let {owner->SharedKnowledgeDialog(vm,owner){knowledgeOwner=null}}
    worldBookOwner?.let {owner->WorldBookDialog(vm,owner){worldBookOwner=null}}
    textKnowledgeOwner?.let {owner->KnowledgeBookDialog(vm,owner){textKnowledgeOwner=null}}
    knowledgeSources?.let {(owner,refs)->KnowledgeSourcesDialog(vm.conversations.firstOrNull {it.id==owner}?.knowledgeBook ?: KnowledgeBook(),refs){knowledgeSources=null}}
    vm.cardReplacement?.let {CardUpgradeDialog(vm,it)}
    restoreCardOwner?.let {owner->RestoreCardDialog(vm,owner){restoreCardOwner=null}}
    if(cardBatch.active){
        CardBatchPreview(cardBatch,vm::saveCardBatch,vm.conversations.filter{it.worldline.id==vm.activeWorldline}.map{it.name}.toSet()){count,id->
            if(id.isNotBlank())selectedId=id
            android.widget.Toast.makeText(context,if(count==0)"已清空导入队列" else "已导入 $count 个角色",android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    if (showExport && selected != null) {
        AlertDialog(onDismissRequest = { showExport = false }, title = { Text("导出角色卡") },
            text = { Text("导出 ${selected.name} 的设定、开场白及保留的原卡字段。不包含聊天记录、长期记忆、API 配置或 PNG 图片资源。") },
            confirmButton = { TextButton(enabled = !busy, onClick = {
                showExport = false; exportConversationId = selected.id
                val filename = selected.name.replace(Regex("[^\\p{L}\\p{N}_-]"), "_").take(50).ifBlank { "character" }
                exportLauncher.launch("$filename.json")
            }) { Text("选择保存位置") } }, dismissButton = { TextButton(onClick = { showExport = false }) { Text("取消") } })
    }

    LaunchedEffect(vm.error) {
        vm.error?.let { message ->
            val result=snackbar.showSnackbar(message,actionLabel="详情",withDismissAction=true,duration=SnackbarDuration.Long)
            if(result==SnackbarResult.ActionPerformed)noticeDetail=message
            if (vm.error == message) vm.error = null
        }
    }
    BackHandler(selectedId != null) { selectedId = null }
    BackHandler(selectedId==null&&manageDirectory){manageDirectory=false;directorySelection=emptySet()}
    fun openModelSetup() {
        startModelSetup = true
        showSettings = true
    }
    planSource?.let{(id,m)->
        val room=vm.rolesInWorldline().firstOrNull{it.id==id}
        if(room!=null){
            key(id,m.id){StoryPlanEditor(vm,room,m){planSource=null}}
            return
        }
        LaunchedEffect(id){planSource=null}
    }
    if (appearanceSettings) { AppearanceSettings { appearanceSettings=false }; return }
    if (presenceSettings) { PresenceSettings(vm) { presenceSettings=false }; return }
    if (showSettings) {
        ApiSettings(configStore, canActivate = vm.canChangeDefaultApi(),
            onActivated = { vm.config = it }, onDismiss = { showSettings = false; startModelSetup = false },
            startSetup = startModelSetup, onFirstSaved = {
                showSettings = false
                showDirectorySettings = false
                startModelSetup = false
                if (entryMode == null) entryMode = "dialogue"
                if (conversations.isEmpty()) {
                    editingId = null
                    showCreate = true
                }
            })
        return
    }
    if (showChapters) {
        key(vm.activeWorldline) {
            ChapterNotebook(vm.conversations, vm.activeWorldline, vm.userProfile.visibleId, onOriginal = { room, message ->
                showChapters = false
                vm.openConversationMessage(room.id, message.mode, message.id)
            }, close = { showChapters = false })
        }
        return
    }
    if (showGlobalActivity) {
        GlobalActivityPage(vm.activityLog) { showGlobalActivity = false }
        return
    }
    if (showMomentSettings) {
        MomentRulesPage(vm.momentRules, vm::saveMomentRules) { showMomentSettings = false }
        return
    }
    if (showAffinitySettings) {
        WorldlineAffinityPage(vm) { showAffinitySettings = false }
        return
    }
    if (deviceChatFiles && selected != null && vm.deviceSyncSettings.tier >= 2) {
        DeviceSyncPage(vm, selected.id, selected.mode) { deviceChatFiles = false }
        return
    }
    if(showPlugins){
        androidx.compose.ui.window.Dialog(onDismissRequest={showPlugins=false},properties=androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth=false)){
            RequestPluginPage(selected?.let{draftKey(it.id,it.mode)}){showPlugins=false}
        }
    }
    if (showDeviceSync) { DeviceSyncPage(vm) { showDeviceSync = false }; return }
    if (showContextInspector) { RoleContextPage(vm,inspectedOwner) { showContextInspector=false }; return }
    if (showHistoryRebuild) {
        HistoryRebuildPage(vm,close={showHistoryRebuild=false},inspect={inspectedOwner=it;showContextInspector=true})
        return
    }
    if (showDirectorySettings && !showPlugins) {
        androidx.compose.ui.window.Dialog(onDismissRequest={showDirectorySettings=false},properties=androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth=false)){
        chatPageStates.SaveableStateProvider("settings:" + (selected?.id ?: "directory")) {
        SettingsHome(config, editable = !busy, close = { showDirectorySettings = false }, backupWorking = vm.backupIoWorking,
            conversationSections = selected?.let { conversationSettings(it, busy, vm.batchDelaySeconds) }.orEmpty()) { key ->
            if (selected != null) when (key) {
                "mode-link" -> showModeContinuity = true
                "send-delay" -> vm.cycleBatchDelay()
                "phone-message" -> { showDirectorySettings = false; vm.requestReply(selected.copy(mode = "dialogue"), null) }
                "appointments" -> showAppointments = true
                "story-cast" -> showSceneCast = true
                "story-state" -> showScene = true
                "group-settings" -> showGroupSettings = true
                "interaction-settings" -> showInteraction = true
                "role-avatar" -> showAvatar = true
                "edit-role" -> { showDirectorySettings = false; editingId = selected.id; showCreate = true }
                "role-templates" -> roleLibraryOwner = selected.id
                "replace-card" -> {
                    cardUpdateOwner = selected.id
                    cardUpdatePicker.launch(arrayOf("application/json", "image/png", "application/octet-stream"))
                }
                "restore-card" -> restoreCardOwner = selected.id
                "export-card" -> showExport = true
                "read-text" -> {
                    textFileRoleId = selected.id
                    textFileMode = selected.mode
                    textFileLauncher.launch(arrayOf("text/*", "application/json"))
                }
                "export-text" -> roleConversationHistory(selected.messages).lastOrNull {
                    !it.mine && it.mode == selected.mode && canQuoteChatMessage(it)
                }?.let { vm.pendingTextExport = it.text; textExportLauncher.launch("KivotosChat-reply.txt") }
                "remove-conversation" -> deletingIds = setOf(selected.id)
            }
            if(key=="room-world-book"){if(selected!=null)worldBookOwner=selected.id else settingsRoomPicker="world-book"}
            if(key=="file-room"){if(selected!=null)assistantSettingsOwner=selected.id else settingsRoomPicker="assistant"}
            if(key=="chat-history"){if(selected!=null)historyRoomId=selected.id else settingsRoomPicker="history"}
            if(key=="file-default")showFileDefault=true
            if(key=="context-inspector") { inspectedOwner=null; showContextInspector=true }
            if(key=="memory-reindex") showHistoryRebuild=true
            else if (key == "api") {
                if (config.model.isBlank()) openModelSetup() else showSettings = true
            }
            else if (key == "relationships") {
                relationshipCenter = selected?.id.orEmpty()
            } else if (key == "worldlines") {
                showWorldlines = true
            } else {
                // Keep the settings page mounted beneath child dialogs and document pickers.
                when (key) {
                    "reset-local" -> showLocalReset = true
                    "plugins" -> showPlugins=true
                    "device-sync" -> showDeviceSync = true
                    "backup" -> showBackup = true
                    "restore" -> restoreLauncher.launch(arrayOf("application/zip","application/octet-stream"))
                    "clean" -> {
                        deletingIds = vm.rolesInWorldline().filter { it.name.endsWith("（恢复副本）") }.map { it.id }.toSet()
                        if (deletingIds.isEmpty()) vm.error = "没有找到恢复副本。"
                    }
                    "affinity" -> showAffinitySettings = true
                    "moments" -> showMomentSettings = true
                    "card-records" -> showCardRecords=true
                    "raw-history" -> {rawRequestsFirst=true;showFailureRaw=true}
                    "diagnostics" -> showDiagnostics = true
                    "online-quick", "offline-quick", "online-default", "offline-default" -> outreachManager = key
                    "appearance" -> appearanceSettings = true
                    "presence" -> presenceSettings = true
                    "profile" -> directoryProfile = true
                    "activity" -> showGlobalActivity = true
                    "display" -> directoryDisplay = true
                    "manage" -> { showDirectorySettings = false; manageDirectory = true; directorySelection = emptySet() }
                }
            }
        }
        }
        }
    }

    if (loaded && entryMode == null) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
            val short = maxHeight < 410.dp
            val buttonHeight = if (short) 48.dp else 56.dp
            Column(Modifier.align(Alignment.Center).widthIn(max = 460.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                .heightIn(min = maxHeight).padding(horizontal = 28.dp, vertical = if (short) 8.dp else 24.dp),
                verticalArrangement = Arrangement.Center) {
                KivotosWelcomeMark(Modifier.align(Alignment.CenterHorizontally), shortViewport = short)
                Spacer(Modifier.height(if (short) 12.dp else 28.dp))
                val scheme = MaterialTheme.colorScheme
                Button(
                    onClick = { entryMode = "dialogue" },
                    modifier = Modifier.fillMaxWidth().heightIn(min = buttonHeight),
                    colors = ButtonDefaults.buttonColors(containerColor = scheme.onSurface, contentColor = scheme.surface)
                ) { Text("进入手机对话") }
                Spacer(Modifier.height(if (short) 6.dp else 10.dp))
                OutlinedButton(
                    onClick = { entryMode = "story" },
                    modifier = Modifier.fillMaxWidth().heightIn(min = buttonHeight),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = scheme.onSurface),
                    border = BorderStroke(1.dp, scheme.outlineVariant)
                ) { Text("进入剧情") }
                if (config.model.isBlank()) TextButton(
                    onClick = ::openModelSetup,
                    modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = if (short) 4.dp else 12.dp),
                    colors = ButtonDefaults.textButtonColors(contentColor = scheme.onSurfaceVariant)
                ) { Text("配置聊天模型") }
            }
            Box(Modifier.align(Alignment.TopEnd).padding(8.dp)){ AppIconButton(UiGlyph.Settings,"综合设置",onClick={showDirectorySettings=true}) }
            }
        }
        return
    }
    val profile = conversations.find { it.id == contactProfileId && it.worldline.id == vm.activeWorldline && relationshipRole(it) }
    if (selected == null && profile != null) {
        BackHandler {
            if (momentsAuthorId == profile.id) momentsAuthorId = null else contactProfileId = null
        }
        if (momentsAuthorId == profile.id) {
            RoleMomentsPage(vm, conversations, vm.activeWorldline, profile, Modifier.fillMaxSize(),
                back = { momentsAuthorId = null }, openProfile = {})
        } else {
            ContactProfilePage(vm, profile, Modifier.fillMaxSize(),
                back = { contactProfileId = null },
                openMoments = { momentsAuthorId = profile.id },
                sendMessage = {
                    vm.restoreConversationCard(profile.id)
                    if (!busy && profile.mode != entryMode) vm.changeMode(profile.id, entryMode)
                    selectedId = profile.id
                },
                roleSettings = { editingId = profile.id; showCreate = true })
            if (showCreate && editingId == profile.id) RoleEditor(vm, profile) { _, _ ->
                showCreate = false
                editingId = null
            }
        }
        return
    }
    if(transferOpen && selected==null){TransferPage(vm){transferOpen=false};return}
    Box(Modifier.fillMaxSize()) {
    Scaffold(
        modifier = Modifier.fillMaxSize().imePadding(),
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            Column {
            TopAppBar(colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface), title = {
                Column {
                    if (selected != null || manageDirectory) Text(
                        selected?.let { it.name + if (it.temporary) " · 临时" else "" } ?: "管理角色",
                        fontWeight = FontWeight.SemiBold, maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    if(selected!=null) Text(if (vm.chatIsReplying(selected.id,selected.mode) && !vm.storyHasOwnProgress(selected.id, selected.mode)) (if(vm.summaryNotice=="正在自动压缩较早聊天…") "正在整理上下文…" else vm.liveReplyPreview.takeIf{vm.replyingKey==draftKey(selected.id,selected.mode)&&it.isNotBlank()} ?: "正在回复…") else if (!vm.hasComputerChatBackend(selected.id) && effectiveConfig.model.isBlank()) "尚未配置模型" else modeLabel(selected.mode),
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium,maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                }
            }, navigationIcon = {
                if (selected != null) AppIconButton(UiGlyph.Back,"返回",onClick={selectedId=null})
                else if(manageDirectory)TextButton(onClick={manageDirectory=false;directorySelection=emptySet()}){Text("完成")}
                else TextButton(onClick = { directoryProfile = true }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                    RoleAvatar(vm.userProfile.visibleId, vm.userProfile.avatarId, Modifier.size(28.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(vm.userProfile.visibleId, Modifier.widthIn(max = 64.dp), maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                }
            }, actions = {
                WifiSyncBadge(vm)
                if(selected==null&&directoryTab!="moments"||selected!=null&&selected.members.isEmpty()&&selected.interaction.kind!="world")ModeSwitchButton(entryMode ?: "dialogue",loaded,
                    switch={selectExchangeMode(otherChatMode(entryMode ?: "dialogue"))},choose={showModePicker=true})
                if (selected == null) {
                    if(manageDirectory)TextButton(enabled=directorySelection.isNotEmpty()&&!busy,onClick={deletingIds=directorySelection.intersect(conversations.map{it.id}.toSet())}){Text("删除(${directorySelection.size})")}
                    Box {
                        AppIconButton(UiGlyph.More,"消息页面菜单",onClick={directoryMore=true})
                        DropdownMenu(directoryMore,{directoryMore=false}) {
                            if (directoryTab != "moments" || manageDirectory) {
                                DropdownMenuItem(text={Text("过滤会话")},onClick={directoryMore=false;directoryFilters=true})
                                if (directoryTab != "contacts" || manageDirectory)
                                    DropdownMenuItem(text={Text("会话排序")},onClick={directoryMore=false;directorySortPicker=true})
                            }
                            DropdownMenuItem(text={Text("章节手记")},onClick={directoryMore=false;showChapters=true})
                            DropdownMenuItem(text={Text("@我的消息")},onClick={directoryMore=false;showMentionInbox=true})
                            DropdownMenuItem(text={Text("世界线 · "+(worldlines(conversations).firstOrNull{it.id==vm.activeWorldline}?.name ?: "本"))},onClick={directoryMore=false;showWorldlines=true})
                        }
                    }
                    RoleDirectoryActions(loaded,loaded&&!busy,settings={showDirectorySettings=true},add={key->when(key){
                        "create"->{editingId=null;showCreate=true}
                        "import"->importLauncher.launch(arrayOf("application/json","image/png","application/zip","application/x-zip-compressed","application/octet-stream","text/*"))
                        "group"->showGroup=true
                        "world"->showWorld=true
                        "online-quick","offline-quick","online-default","offline-default"->outreachManager=key
                    }})
                } else {
                    var floorTool by remember(selected.id,selected.mode){mutableStateOf("")}
                    if(floorTool=="delete")FloorDeleteDialog(vm,selected){floorTool=""}
                    if(floorTool=="model")RoomModelDialog(vm,selected){floorTool=""}
                    Box {
                        var toolsOpen by remember {mutableStateOf(false)}
                        AppIconButton(UiGlyph.Model,"会话模型与楼层操作"){toolsOpen=true}
                        DropdownMenu(toolsOpen,{toolsOpen=false}){
                            DropdownMenuItem(text={Text("会话模型")},leadingIcon={AppGlyph(UiGlyph.Model)},onClick={toolsOpen=false;floorTool="model"})
                            DropdownMenuItem(text={Text("删除楼层")},leadingIcon={AppGlyph(UiGlyph.DeleteFloor)},enabled=!busy,onClick={toolsOpen=false;floorTool="delete"})

                        }
                    }
                    AppIconButton(UiGlyph.Settings, "综合设置", onClick = { showDirectorySettings = true })
                    Box {
                        AppIconButton(UiGlyph.More, "更多", onClick = { showMore = true })
                        DropdownMenu(expanded = showMore, onDismissRequest = { showMore = false }) {
                            DropdownMenuItem(text = { Text("切换世界线 · ${selected.worldline.name}") },
                                enabled = !busy, onClick = { showMore = false; showWorldlines = true })
                            DropdownMenuItem(text = { Text("会话操作") },
                                onClick = { showMore = false; directoryMenuId = selected.id })
                            DropdownMenuItem(text = { Text("搜索聊天记录") },
                                onClick = { showMore = false; openFavorites = false; showSearch = true })
                            DropdownMenuItem(text = { Text("章节手记") }, onClick = { showMore = false; showChapters = true })
                            DropdownMenuItem(text = { Text("收藏消息") },
                                onClick = { showMore = false; openFavorites = true; showSearch = true })
                            if (selected.members.isNotEmpty()) DropdownMenuItem(text = { Text("提到我的消息") },
                                onClick = { showMore = false; showMentionInbox = true })
                            if (selected.members.isNotEmpty() || selected.interaction.kind == "world") {
                                DropdownMenuItem(text = { Text("互动进度") },
                                    onClick = { showMore = false; showInteractionDetails = true })
                                DropdownMenuItem(text = { Text("强制切换场景与剧情") }, enabled = !busy,
                                    onClick = { showMore = false; showForceRoomScene = true })
                            } else DropdownMenuItem(text = { Text("分支为临时对话") }, enabled = !busy,
                                onClick = { showMore = false; showTemporaryBranch = true })
                        }
                    }
                }
            })
            selected?.let{ScriptSlotItems("header",it.id+":"+it.mode)}
            selected?.let { ChatBackendStatus(vm, it.id) }
            }
        },
        bottomBar = {
            if(selected==null&&!manageDirectory)NavigationBar(containerColor=MaterialTheme.colorScheme.surface) {
                NavigationBarItem(selected=directoryTab=="messages",onClick={directoryTab="messages"},icon={AppGlyph(UiGlyph.Smile)},label={Text("消息")})
                NavigationBarItem(selected=directoryTab=="contacts",onClick={directoryTab="contacts"},icon={AppGlyph(UiGlyph.Person)},label={Text("联系人")})
                NavigationBarItem(selected=directoryTab=="moments",onClick={directoryTab="moments"},icon={AppGlyph(UiGlyph.Cloud)},label={Text("动态")})
            }
        }
    ) { padding ->
        if (selected == null && directoryTab == "moments" && !manageDirectory) {
            chatPageStates.SaveableStateProvider("moments:${vm.activeWorldline}") {
                RoleMomentsPage(vm, conversations, vm.activeWorldline, null, Modifier.padding(padding),
                    openProfile = { contactProfileId = it })
            }
        } else if (selected == null) {
            val directoryModeKey = if (directoryTab == "messages") entryMode.orEmpty() else ""
            chatPageStates.SaveableStateProvider("conversation-directory:${vm.activeWorldline}:$directoryTab:$directoryModeKey") {
            ConversationDirectory(
                vm, vm.rolesInWorldline().let{rooms->if(directoryTab=="contacts")rooms.filterNot{it.scriptContactDetached} else rooms}, entryMode ?: "dialogue", manageDirectory, directorySelection,
                rememberLazyListState(), Modifier.padding(padding),
                openTransfer = {transferOpen=true}, contacts = directoryTab=="contacts", showFilters=directoryFilters,onFiltersDismiss={directoryFilters=false},showSort=directorySortPicker,onSortDismiss={directorySortPicker=false},
                openQuickWorldlines = { showQuickWorldlines = true },
                setupModel = if (config.model.isBlank()) ::openModelSetup else null,
                selectAll = { directorySelection = it }, mentions = { showMentionInbox = true },
                setArchived = { enabled ->
                    vm.setConversationsArchived(directorySelection, enabled)
                    directorySelection = emptySet()
                },
                markSelectedRead = { vm.markDirectorySelectionSeen(directorySelection, entryMode ?: "dialogue") },
                openMessage = { c, message -> vm.openConversationMessage(c.id, message.mode, message.id) },
                open = { c ->
                    if (manageDirectory) directorySelection = toggleDirectorySelection(directorySelection,c.id)
                    else if (directoryTab == "contacts") contactProfileId = c.id
                    else {
                        vm.restoreConversationCard(c.id)
                        selectedId=c.id
                        if(c.interaction.kind=="world")entryMode="story"
                        else if(c.members.isNotEmpty())entryMode="dialogue"
                        else if(!busy&&c.mode!=entryMode)vm.changeMode(c.id,entryMode)
                    }
                },
                manage = { c ->
                    if(manageDirectory)directorySelection=toggleDirectorySelection(directorySelection,c.id)
                    else directoryMenuId=c.id
                }
            )
            }
        } else {
            chatPageStates.SaveableStateProvider("chat:${selected.id}:$entryMode") {
                var showMentions by remember { mutableStateOf(false) }
                var dismissedMention by remember { mutableStateOf<MentionQuery?>(null) }
                var showStickerTray by rememberSaveable { mutableStateOf(false) }
                DisposableEffect(selected.id, selected.mode) {
                    vm.openInteractionComposer(selected.id, selected.mode)
                    onDispose { vm.closeInteractionComposer(selected.id, selected.mode) }
                }
                val showScriptViews=rememberExtensionLibrary().optJSONObject("extension")?.optString("id")=="tavern-helper"
                var openScriptView by remember(selected.id,selected.mode){ mutableStateOf("") }
                val draft = draftFor(vm.drafts, selected.id, selected.mode)
                val attachedFiles=vm.chatAttachments(selected.id,selected.mode)
                val readingKey = selected.id + ":" + selected.mode
                val readingStore = remember(context) { ChatReadingStore(context) }
                var quoteId by remember(readingKey) { mutableStateOf(readingStore.quote(readingKey)) }
                fun setDraftQuote(id: String?) {
                    quoteId = id
                    readingStore.saveQuote(readingKey, id)
                }
                vm.worldlineConflict?.takeIf { it.owner == selected.id && selected.mode == "story" }?.let { pending ->
                    WorldlineConflictDialog(vm, selected.worldline, pending, sent = { setDraftQuote(null) })
                }
                val quote = selected.messages.lastOrNull { it.id == quoteId && it.mode == selected.mode && canQuoteChatMessage(it) }
                var editor by rememberSaveable(selected.id, selected.mode, stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(draft)) }
                val latestDraft by rememberUpdatedState(draft)
                LaunchedEffect(draft) { editor = reconcileDraft(editor,latestDraft) }
                val members = remember(selected.members,selected.sceneCast,selected.interaction.actors) { mentionMembers(selected) }
                val mentionQuery = activeMention(editor)
                val mentionMatches = filterMentionMembers(members, if(showMentions) "" else mentionQuery?.query.orEmpty())
                val mentionVisible = members.isNotEmpty() && (showMentions || (mentionQuery != null && mentionQuery != dismissedMention && mentionMatches.isNotEmpty()))
                fun pickMention(member: GroupMember) {
                    val next=insertMention(editor,member,activeMention(editor))
                    editor=next;vm.updateDraft(selected.id,selected.mode,next.text)
                    showMentions=false;dismissedMention=null
                }
                val lastReceived=visibleMessages.lastOrNull {!it.mine&&it.status !in setOf("streaming","context")}
                LaunchedEffect(selected.id,selected.mode,lastReceived?.id,lastReceived?.status){vm.markRepliesSeen(selected.id,selected.mode)}
                val taskLocked=vm.taskConversationLocked(selected.id)
                fun sendComposerDraft(draft:String) {
                    if(!loaded || taskLocked || (draft.isBlank() && attachedFiles.isEmpty()))return
                    try {
                        if(attachedFiles.isEmpty() && vm.convertRecentChatFile(selected,draft))return
                        if (mixedWorkflowCommand(draft) != null) {
                            require(selected.mode == "dialogue" && selected.fileAssistantEnabled) {
                                "请在已开启文件助手的对话模式使用混合流程。"
                            }
                            require(quoteId == null) { "混合流程使用此处所选的文件。请先移除消息引用。" }
                            mixedCandidate = Triple(selected.id, draft, attachedFiles.toList())
                            return
                        }
                        if (quoteId != null) {
                            val target = requireNotNull(quote) { "原消息已不可引用，请移除引用后再发送。" }
                            val sent = if (attachedFiles.isNotEmpty())
                                vm.sendChatAttachments(selected.id, selected.mode, draft, target.id)
                            else vm.enqueueMessage(selected.id, selected.mode, draft.trim(), quoteId = target.id)
                            if (sent) {
                                if (attachedFiles.isEmpty()) vm.updateDraft(selected.id, selected.mode, "")
                                setDraftQuote(null)
                            }
                            return
                        }
                        if(attachedFiles.isEmpty()&&officeCopyCommand(draft)){officeCopyOwner=selected.id;vm.updateDraft(selected.id,selected.mode,"");return}
                        if(attachedFiles.isEmpty()){
                            if(draft.trim().removeSuffix("。") in setOf("查看记忆与主动联系","检查记忆与主动联系","查看召回状态")){healthOwner=selected.id;vm.updateDraft(selected.id,selected.mode,"");return}
                            if(draft.trim().removeSuffix("。") in setOf("查看工具能力","检查工具能力","按目标选工具")){routingOwner=selected.id;vm.updateDraft(selected.id,selected.mode,"");return}
                            if(draft.trim().removeSuffix("。") in setOf("查看交付文件","打开交付预设","查看交付预设")){deliveryOwner=selected.id;vm.updateDraft(selected.id,selected.mode,"");return}
                            deliveryRecipeCommand(draft)?.let{recipe->
                                require(DeliveryRecipes(context).rows(selected.id).any{it.name==recipe}){"未找到交付预设：$recipe。先在回复交付页保存一个预设。"}
                                val target=deliverySource(selected) ?: error("还没有可用的完整回复。")
                                preferredReplyExport="recipe:$recipe";exportReply=selected.name to target;vm.updateDraft(selected.id,selected.mode,"");return
                            }
                            if(conversationOutcomesCommand(draft)){outcomesOwner=selected.id;vm.updateDraft(selected.id,selected.mode,"");return}
                            conversationDeliveryFormats(draft)?.let{formats->
                                val target=deliverySource(selected) ?: error("本会话还没有可交付的完整回复。")
                                preferredReplyExport="formats:"+formats.joinToString(",");exportReply=selected.name to target;vm.updateDraft(selected.id,selected.mode,"");return
                            }
                            conversationReplyExportKind(draft)?.let{kind->
                                val target=deliverySource(selected)
                                if(target==null)vm.error="本会话还没有可保存的完整回复。"else{preferredReplyExport=kind;exportReply=selected.name to target;vm.updateDraft(selected.id,selected.mode,"")}
                                return
                            }
                        }
                        if(attachedFiles.isNotEmpty()){
                            require(chatContinuationOperation(draft)==null){"续办使用原任务中的资料；请先移除新附件，或明确分析本次新附件。"}
                            if(selected.mode=="dialogue"&&researchChatCommand(draft)?.operation in setOf("read","analyze")){
                                researchAttachedDraft=attachedFiles;reviewedQueueId=null;researchCandidate=Triple(selected.id,selected.mode,draft)
                            }else vm.sendChatAttachments(selected.id,selected.mode,draft)
                            return
                        }
                        val goal=taskCommand(draft) ?: searchCommand(draft)
                        val sendPath=outgoingMessagePath(goal!=null,if (vm.deviceSyncSettings.tier == 3) vm.selectedMobileTool(selected,selected.mode,draft) else null,vm.deviceSyncSettings.tier == 3 && vm.shouldRecognizeTool(selected,selected.mode,draft),isTextTaskCandidate(draft,selected.mode,selected.fileAssistantEnabled && vm.deviceSyncSettings.tier == 3))
                        if(sendPath=="command") {
                            require(selected.fileAssistantEnabled) {"请先在角色或群设置中开启文件助手。"}
                            require(!busy) {"请等待当前操作完成后再创建任务。"}
                            detectedTaskIntent=null
                            commandTask=Triple(selected.id,selected.mode,draft)
                        } else if(sendPath=="mobile") {
                            if(vm.enqueueMessage(selected.id,selected.mode,draft.trim()))vm.updateDraft(selected.id,selected.mode,"")
                        } else if(sendPath=="analyze") {
                            require(vm.goalToolIntent(selected,selected.mode,draft)!=null || vm.hasComputerChatBackend(selected.id)||vm.chatBackendFallingBack(selected.id)||vm.config.intentModel.isNotBlank()) {"请先配置快速任务识别模型。明确的已有工具要求无需额外识别模型。"}
                            if(vm.enqueueMessage(selected.id,selected.mode,draft.trim(),recognize=true))vm.updateDraft(selected.id,selected.mode,"")
                        } else if(sendPath=="task") {
                            detectedTaskIntent=null
                            naturalTask=Triple(selected.id,selected.mode,draft)
                        } else if (vm.enqueueMessage(selected.id, selected.mode, draft.trim())) vm.updateDraft(selected.id, selected.mode, "")
                    } catch(e:Exception) {vm.error=e.message}
                }
                val review=vm.queuedReview(selected.id,selected.mode)
                LaunchedEffect(selected.id,review?.optString("id")){
                    val original=review ?: return@LaunchedEffect
                    val id=original.getString("id");val kind=original.optJSONObject("review")?.optJSONObject("intent")?.optString("kind")
                    if(id !in openedChatToolReviews && draft.isBlank() && kind in setOf("research","workflow_skill") && original.getJSONObject("review").optString("issue").isBlank()){
                        openedChatToolReviews=openedChatToolReviews+id;reviewedQueueId=id
                        val candidate=Triple(selected.id,selected.mode,original.getString("text"))
                        if(kind=="research")researchCandidate=candidate else skillCandidate=candidate
                    }
                }
                val listState = rememberLazyListState()
                var quoteReturnId by rememberSaveable(selected.id, selected.mode) { mutableStateOf<String?>(null) }
                val uiScope=rememberCoroutineScope()
                 val keyboard = LocalSoftwareKeyboardController.current
                 val focus = LocalFocusManager.current
                 val lifecycle = LocalLifecycleOwner.current.lifecycle
                 val dismissComposer = rememberUpdatedState {
                     focus.clearFocus(force = true)
                     keyboard?.hide()
                 }
                 DisposableEffect(lifecycle, selected.id, selected.mode) {
                     val observer = LifecycleEventObserver { _, event ->
                         if (event == Lifecycle.Event.ON_PAUSE) dismissComposer.value()
                     }
                     lifecycle.addObserver(observer)
                     onDispose { lifecycle.removeObserver(observer) }
                 }
                 val relationshipNotice = vm.relationshipChatNotice(selected)
                Column(Modifier.fillMaxSize().padding(padding)) {
                    if (config.model.isBlank() && !vm.hasComputerChatBackend(selected.id)) {
                        TextButton(onClick = ::openModelSetup, modifier = Modifier.padding(horizontal = 12.dp)) {
                            Text("配置聊天模型")
                        }
                    }
                    val unreadMention=vm.mentions().firstOrNull{it.owner==selected.id&&it.message.mode==selected.mode&&!vm.mentionRead(it.message)}
                    if (relationshipNotice != null || unreadMention != null || selected.pendingMemories.isNotEmpty() || selected.castProposal != null || selected.sceneProposal != null) {
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                             relationshipNotice?.let { (messageId, record) ->
                                 AssistChip(onClick = {
                                     when {
                                         record.state == "confirmed" -> {
                                             vm.markRelationshipNoticeSeen(selected.id, selected.mode, messageId)
                                             relationshipCenter = selected.id
                                         }
                                         record.isRelationshipOnly() -> {
                                             relationshipReviewOwner = selected.id
                                             relationshipReviewMessage = messageId
                                         }
                                         else -> {
                                             showWorldlineTimeline = true
                                             showWorldlines = true
                                         }
                                     }
                                 }, label = { Text(if (record.state == "proposed") "关系环待更新 · 查看"
                                     else "关系环已更新 · " + relationshipLinkLabel(record.relation?.label.orEmpty())) })
                             }
                             if(unreadMention!=null)AssistChip(onClick={vm.openUserMention(unreadMention)},label={Text("有人提到你")})
                            if(selected.pendingMemories.isNotEmpty())AssistChip(enabled=!busy,onClick={memoryConversationId=selected.id},label={Text("待审核记忆 ${selected.pendingMemories.size}")})
                            if(selected.castProposal!=null)AssistChip(enabled=!busy,onClick={showCastProposal=true},label={Text("出入场建议")})
                            if(selected.sceneProposal!=null)AssistChip(enabled=!busy,onClick={showSceneProposal=true},label={Text("剧情状态更新")})
                        }
                    }
                    quoteReturnId?.takeIf { id -> displayMessages.any { it.id == id } }?.let { id ->
                        TextButton(onClick = {
                            quoteReturnId = null
                            vm.requestedMessageId = id
                        }, modifier = Modifier.padding(horizontal = 12.dp)) { Text("返回引用前的消息") }
                    }
                    val latestEditableId=remember(selected.messages,selected.mode){selected.latestReplyFloor(selected.mode)?.id}
                    val visibleQuotes = remember(displayMessages, selected.mode) { visibleChatQuotes(displayMessages, selected.mode) }
                    ChatTimeline(displayMessages,listState,Modifier.weight(1f).fillMaxWidth()
                         .pointerInput(selected.id, selected.mode) {
                             // Observe the tap without consuming it, so quotes and message menus still work.
                             awaitEachGesture {
                                 val start = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                 var tap = true
                                 do {
                                     val event = awaitPointerEvent(PointerEventPass.Initial)
                                     val pointer = event.changes.firstOrNull { it.id == start.id } ?: break
                                     if (event.changes.size != 1 || (pointer.position - start.position).getDistance() > viewConfiguration.touchSlop)
                                         tap = false
                                     if (!pointer.pressed && tap && pointer.uptimeMillis - start.uptimeMillis < viewConfiguration.longPressTimeoutMillis)
                                         dismissComposer.value()
                                 } while (pointer.pressed)
                             }
                         },focusMessageId=vm.requestedMessageId.takeIf { vm.requestedConversationId == null },onFocusReached={target->highlightedMention=target;vm.markMentionRead(target);vm.requestedMessageId=null},readingKey=readingKey,empty={
                        Column(Modifier.fillMaxWidth().padding(vertical = 48.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            RoleAvatar(selected.name, selected.avatarId, Modifier.size(64.dp))
                            Text(selected.name, style = MaterialTheme.typography.titleLarge)
                            Text("从一句问候开始", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }) {message->
                            val resultKey=message.id.substringAfter('-',"")
                            if((message.id.startsWith("answer-device-file-") || message.id.startsWith("review-device-file-")) && roomFiles.containsKey(resultKey)){
                                Column(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=6.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
                                    val card=roomFiles.getValue(resultKey)
                                    val actor=fileActor(selected,card.optString("instruction"),message.speakerId.ifBlank{card.optString("actorId")})
                                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically){
                                        RoleAvatar(actor.name,actor.avatarId,Modifier.size(28.dp))
                                        Text(if(message.id.startsWith("review-"))message.speaker else card.optString("actorName").ifBlank{actor.name},style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.primary)
                                    }
                                    Surface(shape=MaterialTheme.shapes.medium){Text(message.text,Modifier.padding(14.dp))}
                                }
                                return@ChatTimeline
                            }
                            roomFiles[message.id]?.let { card->
                                Card(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=4.dp)){
                                    Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){
                                        if(card.optBoolean("artifact"))Text("文件助手工作区 · "+card.optString("actorName").ifBlank{selected.name},style=MaterialTheme.typography.labelSmall)
                                        Text(card.getString("name"),style=MaterialTheme.typography.titleMedium)
                                        Text(if(card.optBoolean("ready")||card.optString("owner")=="android")"本机原件可用" else "已收到文件卡片",style=MaterialTheme.typography.labelSmall)
                                        if(card.optBoolean("ready")){
                                            Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                                                FilledTonalButton(onClick={chatFileScope.launch{
                                                    openDeviceBlobFile(context,card.getString("id"),card.getString("name")).onFailure{vm.error=it.message}
                                                }}){Text("打开文件")}
                                                TextButton(onClick={chatFileScope.launch{
                                                    try{readingCard=vm.readDeviceChatFile(card.getString("id"),selected.id)}
                                                    catch(e:kotlinx.coroutines.CancellationException){throw e}catch(e:Exception){vm.error=e.message}
                                                }}){Text("阅读正文")}
                                            }
                                        }else TextButton(onClick={vm.requestDeviceFile(card.getString("id"))}){Text("下载原件")}
                                        TextButton(onClick={deviceChatFiles=true}){Text("查看会话文件")}
                                    }
                                }
                                return@ChatTimeline
                            }
                            if(showScriptViews && message.status!="withdrawn") for(card in scriptFrames(selected.id+":"+selected.mode,message,"render_before")) key(card.id){RichCardFloor(card)}
                            val linkedTask=taskForReceipt(selected,message)
                            val progressTask=linkedTask?.takeIf {message.id==taskWaitReceiptId(selected,it)}
                            val researchRow=researchChatLinkId(message.detail,vm.researchChatScope())?.let{id->vm.researchChatRows(selected.id).firstOrNull{it.optString("id")==id}}
                            val taskSummary=completedChatTaskSummary(message,linkedTask,researchRow)
                            val taskContents: @Composable () -> Unit = {
                            if(message.detail.startsWith("dependent-workflow:")){
                                val source=companionSourceKey(vm.cloudConfig)
                                val flowId=workflowLinkId(message.detail,source)
                                val progress=flowId?.let(vm::workflowStatus)
                                val issue=flowId?.let(vm::workflowIssue)
                                LaunchedEffect(source,flowId,vm.foreground){
                                    if(vm.foreground&&flowId!=null&&progress==null)vm.refreshWorkflowMessages(flowId)
                                }
                                WorkflowReceiptCard(flowId,progress,issue,{workflowResultId=flowId},{flowId?.let{vm.refreshWorkflowMessages(it)}})
                                if(!workflowCanCollapse(progress,issue))flowId?.let{fid->stagedFlowLink(selected,source,fid)?.let{link->
                                    if(link.computerFlow.isBlank()){
                                        Text("制作完成后可从产物页进入电脑阶段。",Modifier.padding(horizontal=16.dp),style=MaterialTheme.typography.bodySmall)
                                    }else{
                                        TextButton(onClick={chatWorkflowFocus=selected.id to link.computerFlow}){Text("打开关联电脑阶段")}
                                    }
                                }}
                            }else MessageBubble(
                                if (isFileAssistantReceipt(message) && (message.speaker.isBlank() || message.speaker==FILE_ASSISTANT_LABEL)) signedReceipt(selected,message) else message,
                                selected.name, chatMessageAvatar(selected,message), !busy,
                                displayText=if(showScriptViews)scriptDisplayText(selected.id+":"+selected.mode,message) else null,
                                showProgress=vm.showGenerationControls,showQueue=vm.showQueueControls,
                                highlighted=(!message.mine&&message.replyToId in highlightedAnchors)||message.id==highlightedMention,
                                userProfile=vm.userProfile,
                                quotedAvatarId=visibleQuotes[message.id]?.let { chatMessageAvatar(selected,it) }.orEmpty(),
                                quoted=visibleQuotes[message.id]?.takeIf {
                                    message.mine || selected.members.isNotEmpty() || (it.mine && vm.userProfile.hasChatIdentity)
                                },
                                onQuote={
                                    quoteReturnId = message.id
                                    vm.requestedMessageId = it
                                },
                                onQuoteReply=if(canQuoteChatMessage(message)) ({ setDraftQuote(message.id) }) else null,
                                onMention={val name=message.speaker.ifBlank {selected.name};val current=draftFor(vm.drafts,selected.id,selected.mode);vm.updateDraft(selected.id,selected.mode,current+(if(current.isNotBlank()&&!current.last().isWhitespace())" " else "")+"@$name ")},
                                onLocate=if(message.mine)({highlightedAnchors=vm.replyAnchors(selected.id,message.id);highlightVersion++;val at=displayMessages.indexOfFirst {it.replyToId in highlightedAnchors};if(at>=0){vm.requestedMessageId=displayMessages[at].id}else vm.error="尚未找到这条消息的回复。"})else null,
                                onWithdraw=if(vm.canWithdraw(selected.id,message))({vm.withdrawMessage(selected.id,message)})else null,
                                onStoryBranch = if (selected.mode == "story" && !selected.temporary &&
                                    message.status == "complete" && !message.taskPending) ({
                                    worldlinePointOwner = selected.id
                                    worldlinePointMessage = message.id
                                    showWorldlines = true
                                }) else null,
                                onStoryChange=if(message.id==latestEditableId)({storyRevision=selected.id to message})else null,
                                onEdit=if(vm.canEditLast(selected.id,message))({editingMessage=selected.id to message})else null,
                                onTask=if(selected.fileAssistantEnabled && message.mine) ({
                                    try {messageTaskInstruction(message);messageTask=selected.id to message} catch(e:Exception) {vm.error=e.message}
                                }) else null,
                                onOpenTask=linkedTask?.let {task -> {taskFocusId=task.id;taskOwner=selected.id}},
                                progressTask=progressTask,
                                monitoring=progressTask!=null && vm.busy && vm.remoteCheckOwner==selected.id && vm.remoteCheckTaskId==progressTask.id,
                                onRefresh=progressTask?.let {task -> {vm.checkRemoteTask(selected.id,task.id,false)}},
                                onWait=progressTask?.let {task -> {vm.checkRemoteTask(selected.id,task.id,true)}},
                                onStop=vm::cancelAssistantTask,
                                onDraft=progressTask?.takeIf {selected.fileAssistantEnabled && canReviewDraftFollowup(it)}?.let {task -> {reviewDraftTask=selected.id to task}},
                                onFinish=progressTask?.takeIf {selected.fileAssistantEnabled && canFinishDocument(it)}?.let {task -> {finishDocumentTask=selected.id to task}},
                                onExport=if(!message.mine&&message.status=="complete"&&!message.taskPending&&message.text.isNotBlank())({exportReply=selected.name to (deliverySource(selected,message.id) ?: message)})else null,
                                onPlan=if(canMarkPlan(selected,message))({planSource=selected.id to message})else null,
                                onKnowledge=if(message.knowledgeCitations.isNotEmpty())({knowledgeSources=selected.id to message.knowledgeCitations}) else null, onFavorite={ vm.favoriteMessage(selected.id, message.id) }
                            )
                            if(showScriptViews && message.status!="withdrawn") for(card in scriptFrames(selected.id+":"+selected.mode,message,"render_after")) key(card.id){RichCardFloor(card)}
                            if(message.status!="withdrawn") ScriptSlotItems("message",selected.id+":"+selected.mode,message.id)
                            if(showScriptViews && message.status!="withdrawn") ChatScriptActions(selected.id+":"+selected.mode,message)
                            if(showScriptViews && message.status !in setOf("withdrawn","revoked","streaming","pending","error") && chatHtmlPattern.containsMatchIn(message.text)){
                                TextButton(onClick={openScriptView=if(openScriptView==message.id)"" else message.id}){
                                    Text(if(openScriptView==message.id)"收起楼层界面" else "打开楼层界面")
                                }
                                if(openScriptView==message.id && message.detail!=scriptFloorStamp(message.text) && !remember(message.text,selected.sourceCardJson){installedFloor(message.text,selected.sourceCardJson)})key(message.id){
                                    RichCardFloor(CardFloor(message.id,"",floorHtml(message.text),""))
                                } else if(openScriptView==message.id)key(message.id,message.text){
                                    ChatExtensionPanels(selected,vm.userProfile.visibleId,effectiveConfig,
                                        {text->editor=TextFieldValue(text);vm.updateDraft(selected.id,selected.mode,text)},
                                        {text->if(draft.isBlank() && attachedFiles.isEmpty())vm.enqueueMessage(selected.id,selected.mode,text) else vm.error="请先发送或清空当前草稿"},
                                        nativeDraft={draftFor(vm.drafts,selected.id,selected.mode)},onSubmitDraft=::sendComposerDraft,
                                        onRecords={vm.editChatScriptRecords(selected.id,selected.mode,it)},messageViewId=message.id)
                                }
                            }
                            chatWorkflowId(message,selected)?.let{id->
                                Text(chatWorkflowProgress(selected,id),style=MaterialTheme.typography.bodySmall)
                                WorkflowChatActions(vm,selected.id,id){task->chatWorkflowTaskFocus=selected.id to task}
                                TextButton(onClick={chatWorkflowFocus=selected.id to id}){Text("查看这套分步任务 · 进度／执行")}
                            }
                            message.storyRecord?.takeIf { it.state == "proposed" }?.let { record ->
                                TextButton(onClick = {
                                    if (record.isRelationshipOnly()) {
                                        relationshipReviewOwner = selected.id
                                        relationshipReviewMessage = message.id
                                    } else {
                                        showWorldlineTimeline = true
                                        showWorldlines = true
                                    }
                                }) {
                                    Text(if (record.isRelationshipOnly()) "待确认关系 · ${relationshipLinkLabel(record.relation!!.label)}" else "待确认剧情更新 · 查看")
                                }
                            }
                            GroupPrivateLinks(vm,selected,message)
                            InteractionImageInfo(vm,message)
                            OfficeCopyResult(message)
                            interactionCallbackSource(selected,message.id)?.let{topic->TextButton(onClick={vm.openConversationMessage(selected.id,message.mode,topic.source)}){Text("接着之前的话题 · 查看原话")}}
                            if(message.detail.startsWith("research-chat:")){
                                val rid=researchChatLinkId(message.detail,vm.researchChatScope())
                                FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){TextButton(enabled=rid!=null,onClick={researchDetail=selected.id to rid!!}){Text("来源、引用与报告")};TextButton(enabled=rid!=null,onClick={vm.refreshResearchChat()}){Text("刷新原任务")}}
                                rid?.let{id->vm.researchChatRows(selected.id).firstOrNull{it.optString("id")==id&&it.optString("artifactState")=="ready"}?.let{ResearchDeliveryActions(vm,selected.id,id,compact=true)}}
                                rid?.let{id->vm.researchChatRows(selected.id).firstOrNull{it.optString("id")==id}?.optJSONObject("production")?.takeIf{it.optBoolean("submitted")}?.let{p->TextButton(onClick={mobileResultOwner=selected.id;mobileResultId=p.getString("id")}){Text("查看关联制作任务与真实文件")}}}
                                rid?.let{id->if(vm.researchChatRows(selected.id).firstOrNull{it.optString("id")==id}?.optJSONObject("production")?.optString("state")=="complete")ResearchProductionActions(vm,selected.id,id)}
                                if(rid==null)Text("切回提交时的服务器可查询原研读。",style=MaterialTheme.typography.bodySmall)
                                if(rid!=null&&selected.mode=="dialogue"&&vm.researchChatRows(selected.id).any{it.optString("id")==rid&&it.optString("stage")=="done"&&it.has("analysisJob")})TextButton(onClick={continuationCandidate=ChatContinuationRequest(selected.id,"根据这份研读制作中文图表并附汇总CSV",pinned="research:$rid")}){Text("用这份研读继续制作／汇总")}
                            }
                            LocalDeliveryLinks(localDeliveries,message.id){localDelivery=it}
                            if(message.detail.startsWith("mobile-tool:"))FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){TextButton(onClick={vm.refreshMobileToolMessages()}){Text("只读刷新任务")}
                                TextButton(onClick={mobileResultOwner=selected.id;mobileResultId=mobileTaskId(message.detail,companionSourceKey(vm.cloudConfig))}){Text("查看原任务与产物")}
                            }
                            if(message.detail.startsWith("mobile-tool:")&&selected.mode=="dialogue")TextButton(onClick={mobileTaskId(message.detail,companionSourceKey(vm.cloudConfig))?.let{id->continuationCandidate=ChatContinuationRequest(selected.id,"用这份产物继续整理数据并附CSV",pinned="workshop:$id")}}){Text("接着处理这份产物／汇总 Word")}
                            continuationOrigin(message.detail,selected.id,vm.researchChatScope(),companionSourceKey(vm.cloudConfig))?.let{origin->TextButton(onClick={if(origin.kind=="research")researchDetail=selected.id to origin.id else{mobileResultOwner=selected.id;mobileResultId=origin.id}}){Text("查看接续来源 · "+origin.title.take(30),maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)}}
                            if(selected.fileAssistantEnabled && selected.mode=="dialogue" && linkedTask!=null && (message.id==taskWaitReceiptId(selected,linkedTask) || parseDocumentOpenRecord(linkedTask.documentOpenRecord)?.let{record->message.id==linkedTask.id+"-open-"+record.operationId}==true) && taskFollowupActions(linkedTask).isNotEmpty())TextButton(enabled=!busy,onClick={chatFollowup=ChatFollowupRequest(selected.id,pinnedTaskId=linkedTask.id)}){Text("继续处理这条电脑任务 →")}
                            }
                            if(taskSummary!=null)ChatTaskSummaryCard(message.id,taskSummary,taskContents)else taskContents()
                        }
                    LocalReplyReview(draftKey(selected.id,selected.mode))
                    vm.chatActivityLabel(selected.id,selected.mode)?.let{TaskActivityBar(it,Modifier.padding(horizontal=14.dp,vertical=6.dp))}
                    vm.hermesChatStore.pending(selected.id)?.takeIf{it.optString("scope")==vm.researchChatScope()&&it.optString("mode","dialogue")==selected.mode}?.let{record->
                        Text(hermesPendingStatus(record,vm.hermesObservations[selected.id]),Modifier.padding(horizontal=14.dp),style=MaterialTheme.typography.bodySmall)
                        TextButton(onClick={pendingBackendOwner=selected.id}){Text("核对原回复／查看等待原因")}
                    }
                    if (vm.showGenerationControls && requestingId == selected.id) {
                        TextButton(enabled = !vm.stopPending, onClick = vm::stopReply) {
                            Text(if (vm.stopPending) "正在停止…" else "停止生成")
                        }
                    }
                    if (visibleMessages.lastOrNull()?.status in listOf("stopped", "interrupted") && !busy) {
                        TextButton(onClick = { vm.requestReply(selected, "请接着刚才未完成的内容继续。") }) { Text("继续回复") }
                    }
                    if (visibleMessages.lastOrNull()?.mine == true && queuedMessages.isEmpty() && !busy) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                            Text(requestError ?: "这条消息还没有回复，可重试。", style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = { vm.requestReply(selected, null) }) { Text("重试回复") }
                        }
                    }
                    val ready = vm.eventsByRole[selected.id].orEmpty().firstOrNull { event ->
                        appointmentReady(event, System.currentTimeMillis()) &&
                            event.optString("mode") == "dialogue" &&
                            selected.messages.none { it.status == "context" && it.text.contains("[约定:" + event.optString("id") + "]") }
                    }
                    if(selected.members.isNotEmpty()||selected.interaction.kind=="world")InteractionActivity(vm,selected){showInteractionDetails=true}
                    DeliveryJobPanel(vm,selected.id,selected.mode){localDelivery=it}
                    vm.textFilePreview?.takeIf{vm.textFileHidden&&it.roleId==selected.id&&it.taskId.isBlank()}?.let{
                        TextButton(onClick={vm.reopenUnsavedTextFile()}){Text("返回未提交的文件任务")}
                    }
                    val currentFileTask=selected.assistantTasks.lastOrNull{it.executor=="direct"&&it.kind in setOf("file","text","search")&&it.mode==selected.mode}?.takeUnless{task->
                        task.status !in setOf("running","queued")&&vm.cardHidden("file:"+selected.id+":"+task.id) ||
                            task.status=="completed"&&visibleMessages.any{message->message.id==task.id+"-result"||message.detail=="file-result:"+task.id}
                    }
                    currentFileTask?.let{t->
                        val fileCardContents: @Composable () -> Unit = {
                        OutlinedCard(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=3.dp)){Column(Modifier.padding(10.dp)){
                            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){Text(t.name,Modifier.weight(1f),style=MaterialTheme.typography.titleSmall)
                                if(t.status !in setOf("running","queued"))TextButton(onClick={vm.dismissCard("file:"+selected.id+":"+t.id)}){Text("关闭")}}
                            Text(when(t.status){"running"->"正在处理，结果会回到这里";"completed"->"文字处理已完成";"queued"->"已保存，等待开始";else->t.detail.ifBlank{"本次处理已结束"}},style=MaterialTheme.typography.bodySmall)
                            if(t.status=="running")LinearProgressIndicator(Modifier.fillMaxWidth())
                            FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){TextButton(onClick={vm.reopenTextFile(selected.id,t.id)}){Text("查看处理详情")}
                                if(t.status=="completed")TextButton(onClick={exportReply=selected.name to ChatMessage(id=t.id+"-result",text=t.result,mine=false,mode=t.mode);preferredReplyExport="bundle"}){Text("制作Word／Excel／PPT")}}
                        }}
                        }
                        if(t.status=="completed")Box(Modifier.padding(horizontal=12.dp,vertical=3.dp)){ChatTaskSummaryCard("file:${t.id}",ChatTaskSummary(t.name,"处理完成 · 详情与导出"),fileCardContents)}else fileCardContents()
                    }
                    if(selected.mode=="story"&&selected.members.isEmpty()&&selected.interaction.kind!="world")StoryProgressPanel(vm,selected.id)
                    if (entryMode == "story" && ready != null) TextButton(enabled = !busy, onClick = {
                        vm.requestReply(selected, "请承接我们在另一模式中已到时间的约定：[约定:" + ready.optString("id") + "] " + ready.optString("text") + "。从当前真实时间开始描写，不替我决定行动。")
                    }) { Text("承接已到期约定") }
                    val activityNotice=vm.queueNotice(selected.id,selected.mode)
                    if(vm.showQueueControls&&activityNotice.isNotBlank())Text(activityNotice,Modifier.padding(horizontal=16.dp),style=MaterialTheme.typography.bodySmall)
                    if(vm.showGenerationControls && vm.intentAnalyzing && vm.dispatchingOwner==selected.id)TextButton(onClick=vm::cancelAssistantTask){Text("停止本条意图分析")}
                    if(review!=null)FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){TextButton(onClick={
                            reviewedQueueId=review.getString("id")
                            val candidate=Triple(selected.id,selected.mode,review.optString("text"))
                            val data=review.optJSONObject("review") ?: JSONObject();val intent=data.optJSONObject("intent")?.let {runCatching{parseTaskIntent(it.toString())}.getOrNull()}
                            when {
                                data.optString("issue").isNotBlank()->taskAnalysisIssue=candidate to data.getString("issue")
                                intent?.kind=="research"->researchCandidate=candidate
                                intent?.kind=="workflow_skill"->skillCandidate=candidate
                                intent?.kind in setOf("text","computer_files","computer_snapshots","computer_documents","computer_web","computer_desktop","python","image","video")->{detectedTaskIntent=intent;naturalTask=candidate}
                                intent!=null && intent.kind in setOf("staged_workflow","python_workflow")->stagedCandidate=candidate to intent
                                intent?.kind=="workflow"->workflowCandidate=candidate to intent
                                intent?.kind=="followup"->chatFollowup=ChatFollowupRequest(candidate.first,candidate.third,intent)
                                else->taskAnalysisIssue=candidate to (intent?.reason ?: "识别结果未确认，请编辑或作为聊天发送。")
                            }
                        }){Text(if(review.optJSONObject("review")?.optJSONObject("intent")?.optString("kind")in setOf("workflow","staged_workflow","python_workflow"))"查看建议的分步流程"else"查看待确认任务")}
                        TextButton(onClick={vm.discardQueueReview(review.getString("id"))}){Text("移除这条")}
                    }
                    val queued = vm.queuedTexts(selected.id, selected.mode)
                    if (vm.showQueueControls && queued.isNotEmpty()) {
                        Text("待合并发送 ${queued.size} 条：" + queued.last().take(60), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall)
                        FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){TextButton(onClick = { vm.retryBatch() }) { Text("继续发送队列") }
                            TextButton(onClick = { vm.clearBatch(selected.id, selected.mode) }) { Text("清除待发送") }
                        }
                    }
                    var moreComposerActions by rememberSaveable(selected.id, selected.mode) { mutableStateOf(false) }
                    BackHandler(moreComposerActions || showStickerTray || mentionVisible) {
                        when {
                            mentionVisible -> {showMentions=false;dismissedMention=mentionQuery}
                            showStickerTray -> showStickerTray=false
                            else -> moreComposerActions=false
                        }
                    }
                    if (selected.mode == "story" && selected.worldline.strictEnabled && !selected.temporary) {
                        val currentScene = vm.currentStrictScene(selected.worldline.id)
                        StrictWorldlineChip(vm.currentWorldlinePosition(selected.worldline.id), currentScene?.stamp?.present?.size ?: 0,
                            onClick = { showWorldlines = true })
                    }
                    if (queuedMessages.isEmpty()) vm.conversationModeSuggestion(selected)?.let { message ->
                        message.modeSuggestion?.let { suggestion ->
                            ModeTransitionCard(suggestion, canOpen = !busy, open = {
                                vm.dismissModeSuggestion(selected.id, selected.mode, message.id)
                                dismissComposer.value()
                                selectExchangeMode(suggestion.target)
                            }, dismiss = { vm.dismissModeSuggestion(selected.id, selected.mode, message.id) })
                        }
                    }
                    Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 3.dp) {
                        Column(Modifier.padding(bottom = 4.dp)) {
                            ScriptSlotItems("composer",selected.id+":"+selected.mode)
                            if(mentionVisible) MentionPicker(mentionMatches,if(showMentions)"" else mentionQuery?.query.orEmpty(),onPick=::pickMention,onClose={showMentions=false;dismissedMention=mentionQuery})
                            ChatExtensionPanels(selected,vm.userProfile.visibleId,effectiveConfig,{text->
                                editor=TextFieldValue(text);vm.updateDraft(selected.id,selected.mode,text)
                            },{text->if(draft.isBlank() && attachedFiles.isEmpty())vm.enqueueMessage(selected.id,selected.mode,text) else vm.error="请先发送或清空当前草稿"},nativeDraft={draftFor(vm.drafts,selected.id,selected.mode)},onSubmitDraft=::sendComposerDraft,
                                onRecords={request->vm.editChatScriptRecords(selected.id,selected.mode,request)})
                            RoomSceneComposerCard(vm, selected) { showRoomScene = true }
                            if (quoteId != null) {
                                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(quote?.let {
                                        val sender = if (it.mine) vm.userProfile.visibleId else quoteSpeaker(it, selected.name)
                                        "引用 $sender · ${directoryPreview(it)}"
                                    } ?: "原消息已不可引用",
                                        modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                                        maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                    if (quote != null) AppIconButton(UiGlyph.Search, "查看引用原文") {
                                        vm.requestedMessageId = quote.id
                                    }
                                    AppIconButton(UiGlyph.Close, "移除引用", onClick = { setDraftQuote(null) })
                                }
                            }
                            if(attachedFiles.isNotEmpty()){
                                if(selected.mode=="dialogue")AttachmentQuickActions(vm,selected.id,selected.mode)
                                ChatFileChips(attachedFiles){vm.removeChatAttachment(selected.id,selected.mode,it)}
                            }
                            OutlinedTextField(value = editor, onValueChange = { val next=editMentions(editor,it,listOf(selected.name)+members.map{m->m.name}); editor = next; showMentions=false;showStickerTray=false;moreComposerActions=false;vm.updateDraft(selected.id, selected.mode, next.text) },
                                modifier = Modifier.fillMaxWidth().padding(start=12.dp,end=12.dp,top=10.dp), placeholder = { Text(if (selected.mode == "story") "写下现场的对白或行动…" else "发消息…") },
                                maxLines = 5, enabled = loaded, shape = RoundedCornerShape(24.dp),
                                colors=OutlinedTextFieldDefaults.colors(focusedContainerColor=MaterialTheme.colorScheme.surfaceContainer,
                                    unfocusedContainerColor=MaterialTheme.colorScheme.surfaceContainer,
                                    focusedBorderColor=MaterialTheme.colorScheme.primary.copy(alpha=.45f),
                                    unfocusedBorderColor=androidx.compose.ui.graphics.Color.Transparent))
                        Row(Modifier.fillMaxWidth().padding(horizontal=8.dp,vertical=3.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(0.dp)) {
                            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()),verticalAlignment=Alignment.CenterVertically) {
                                ScriptConsoleButton(selected.id+":"+selected.mode)
                                if (members.isNotEmpty()) IconButton(onClick={showMentions=!showMentions;dismissedMention=null;showStickerTray=false;moreComposerActions=false},modifier=Modifier.semantics{contentDescription="提及角色"}) { Text("@",style=MaterialTheme.typography.titleLarge) }
                                ChatAttachmentButton(vm,selected.id,selected.mode, openServerTransfer = {
                                    assistantHubEntry = "file-transfer"
                                    assistantHubOwner = selected.id
                                }){
                                    if (vm.deviceSyncSettings.tier >= 2) deviceChatFiles = true
                                }
                                IconToggleButton(checked=showStickerTray,onCheckedChange={showStickerTray=it;moreComposerActions=false;showMentions=false;dismissedMention=mentionQuery;if(it)dismissComposer.value()},modifier=Modifier.semantics{contentDescription="表情"}) { AppGlyph(UiGlyph.Smile) }
                                IconToggleButton(checked=moreComposerActions,onCheckedChange={moreComposerActions=it;showStickerTray=false;showMentions=false;dismissedMention=mentionQuery;if(it)dismissComposer.value()},modifier=Modifier.semantics{contentDescription="更多操作"}) {
                                    AppGlyph(if(moreComposerActions)UiGlyph.Close else UiGlyph.Plus)
                                }
                                if(selected.mode=="story"&&selected.members.isEmpty()&&selected.interaction.kind!="world")
                                    AppIconButton(UiGlyph.Advance,"推进剧情",enabled=loaded&&!busy&&!taskLocked,onClick={vm.startStoryLife(selected.id,"advance")})
                                if(selected.mode=="story" && selected.members.isEmpty() && selected.interaction.kind!="world")StageEntry(vm,selected)
                            }
                            val sendLabel=if(taskLocked)"任务处理中" else "发送"
                            FilledIconButton(enabled = (draft.isNotBlank()||attachedFiles.isNotEmpty()) && loaded && !taskLocked,
                                modifier=Modifier.size(48.dp).semantics{contentDescription=sendLabel}, onClick = {
                                sendComposerDraft(draft)
                            }) { AppGlyph(UiGlyph.Send) }
                        }
                        androidx.compose.animation.AnimatedVisibility(visible=showStickerTray,
                            enter=androidx.compose.animation.expandVertically(expandFrom=Alignment.Top),
                            exit=androidx.compose.animation.shrinkVertically(shrinkTowards=Alignment.Top)) {
                            StickerTray(vm.stickers,enabled=loaded&&!taskLocked,
                                onManage={showStickers=true},
                                onSend={item->vm.enqueueMessage(selected.id,selected.mode,"[表情：${item.label}]",item.id)})
                        }
                        ComposerActions(expanded=moreComposerActions,
                            onTools={moreComposerActions=false;assistantHubOwner=selected.id},
                            onFiles={moreComposerActions=false;if (vm.deviceSyncSettings.tier >= 2) deviceChatFiles = true},
                            onMemory={moreComposerActions=false;assistantHubEntry="memory";assistantHubOwner=selected.id},
                            onOutcomes={moreComposerActions=false;outcomesOwner=selected.id},showTransfer=vm.deviceSyncSettings.tier >= 2)
                        }
                    }
                }
            }
        }
    }
    modeNotice?.let { notice ->
        Surface(Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top=76.dp),
            shape=RoundedCornerShape(24.dp),color=MaterialTheme.colorScheme.inverseSurface,
            contentColor=MaterialTheme.colorScheme.inverseOnSurface,shadowElevation=3.dp) {
            Text(notice,Modifier.padding(horizontal=16.dp,vertical=10.dp),style=MaterialTheme.typography.labelLarge)
        }
    }
    }
    if (showCreate) RoleEditor(vm, conversations.find { it.id == editingId }) { saved, id ->
        showCreate = false
        editingId = null
        if (saved) selectedId = id
    }
}

@Composable
private fun RoleEditor(vm: ChatViewModel, editing: Conversation?, close: (Boolean, String?) -> Unit) {
        val editingId = editing?.id
        val busy = vm.busy
        var name by rememberSaveable(editingId) { mutableStateOf(editing?.name ?: "") }
        var persona by rememberSaveable(editingId) { mutableStateOf(editing?.persona ?: "") }
        var greeting by rememberSaveable(editingId) { mutableStateOf(editing?.greeting ?: "") }
        var fileAssistant by rememberSaveable(editingId) { mutableStateOf(editing?.fileAssistantEnabled ?: false) }
        var quickRecognition by rememberSaveable(editingId) {mutableStateOf(editing?.quickTaskRecognition ?: false)}
        val valid = name.isNotBlank() && name.length <= 100 && persona.length <= 30000 && greeting.length <= 8000

        RoleEditorPage(editing,name,persona,greeting,fileAssistant,quickRecognition,!busy,valid,
            onName={name=it},onPersona={persona=it},onGreeting={greeting=it},
            onAssistant={fileAssistant=it;if(!it)quickRecognition=false},onRecognition={quickRecognition=it},
            close={if(!busy)close(false,null)},save={
                val first = if (greeting.isBlank()) emptyList() else listOf(ChatMessage(text = renderCardText(greeting.trim(), name.trim()), mine = false))
                val c = editing?.copy(name = name.trim(), persona = persona.trim(), greeting = greeting.trim(), fileAssistantEnabled = fileAssistant,quickTaskRecognition=fileAssistant && quickRecognition)
                    ?: Conversation(name = name.trim(), persona = persona.trim(), greeting = greeting.trim(), messages = first, fileAssistantEnabled = fileAssistant,quickTaskRecognition=fileAssistant && quickRecognition)
                val rows = vm.conversations
                val next = if (editing == null) rows + c else rows.map { if (it.id == c.id) c else it }
                vm.persist(next) { close(true,c.id) }
            })
}

@Composable
private fun Avatar(name: String) {
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.primaryContainer) {
        Box(Modifier.size(52.dp), contentAlignment = Alignment.Center) {
            Text(name.take(1), fontSize = 24.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MessageBubble(message: ChatMessage, characterName: String, avatarId: String, canEdit: Boolean, showProgress:Boolean=false,showQueue:Boolean=false, highlighted:Boolean=false,onMention:(()->Unit)?=null,onLocate:(()->Unit)?=null,onWithdraw:(()->Unit)?=null,onEdit:(()->Unit)?=null,onStoryChange:(()->Unit)?=null, onStoryBranch:(()->Unit)?=null, onTask: (() -> Unit)?=null,onOpenTask: (() -> Unit)?=null,progressTask: AssistantTask?=null,monitoring: Boolean=false,onRefresh: (() -> Unit)?=null,onWait: (() -> Unit)?=null,onStop: (() -> Unit)?=null,onDraft: (() -> Unit)?=null,onFinish: (() -> Unit)?=null, onKnowledge: (() -> Unit)?=null, onExport:(()->Unit)?=null, onFavorite: () -> Unit, quoted: ChatMessage? = null, onQuote: (String) -> Unit = {}, onQuoteReply: (() -> Unit)? = null, userProfile: UserProfile = UserProfile(), quotedAvatarId: String = "",onPlan:(()->Unit)?=null,displayText:String?=null) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val showUser = message.mine && userProfile.hasChatIdentity
    val bubbleWidth = minOf(420.dp, maxWidth - if (message.mine && !showUser) 32.dp else 54.dp)
    val bubbleShape = RoundedCornerShape(topStart = if (message.mine) 20.dp else 6.dp, topEnd = if (message.mine) 6.dp else 20.dp, bottomEnd = 20.dp, bottomStart = 20.dp)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (message.mine) Arrangement.End else Arrangement.Start) {
    if (!message.mine) { RoleAvatar(message.speaker.ifBlank { characterName }, avatarId,Modifier.padding(top = 8.dp).size(34.dp).combinedClickable(onClick={},onLongClick={onMention?.invoke()})); Spacer(Modifier.width(10.dp)) }
    var actions by remember(message.id) {mutableStateOf(false)}
    Column(Modifier.weight(1f), horizontalAlignment = if (message.mine) Alignment.End else Alignment.Start) {
        Row(Modifier.widthIn(max = bubbleWidth), verticalAlignment = Alignment.CenterVertically) {
        if (!message.mine) Text(if (message.text.startsWith("【演示回复】")) "$characterName · 演示" else message.speaker.ifBlank { characterName }, style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false).padding(end = 8.dp))
        val timeLabel = remember(message.time) { SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(message.time)) }
        if (!message.mine) Text(timeLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .8f))
            if (message.status !in listOf("context", "streaming", "withdrawn")) {
                Box {
                    IconButton(onClick = { actions = true }, modifier = Modifier.size(48.dp).semantics { contentDescription = "消息操作" }) {
                        if (message.favorite) Text("★", color = MaterialTheme.colorScheme.primary) else AppGlyph(UiGlyph.More, Modifier.size(18.dp))
                    }
                    DropdownMenu(expanded = actions, onDismissRequest = { actions = false }) {
                        if (message.text.isNotBlank()) DropdownMenuItem(text = { Text("复制正文") }, onClick = {
                            actions = false
                            clipboard.setText(androidx.compose.ui.text.AnnotatedString(message.text))
                        })
                        if(onQuoteReply!=null)DropdownMenuItem(text={Text("引用回复")},onClick={actions=false;onQuoteReply()})
                        if(onWithdraw!=null)DropdownMenuItem(text={Text("撤回消息")},onClick={actions=false;onWithdraw()})
                        if (onStoryBranch != null) DropdownMenuItem(text = { Text("从这里创建世界线") }, enabled = canEdit,
                            onClick = { actions = false; onStoryBranch() })
                        if(onStoryChange!=null)DropdownMenuItem(text={Text("改写最新回复")},enabled=canEdit,onClick={actions=false;onStoryChange()})
                        if(onExport!=null)DropdownMenuItem(text={Text("制作Word／Excel／PPT／交付包")},onClick={actions=false;onExport()})
                        if(onEdit!=null)DropdownMenuItem(text={Text("修改消息")},onClick={actions=false;onEdit()})
                        if(onLocate!=null)DropdownMenuItem(text={Text("标记对应回复（5秒）")},onClick={actions=false;onLocate()})
                        if(onTask!=null) DropdownMenuItem(text={Text("创建助手任务")},enabled=canEdit,onClick={actions=false;onTask()})
                        if(onPlan!=null)DropdownMenuItem(text={Text("记录约定进展")},onClick={actions=false;onPlan()})
                        DropdownMenuItem(text = { Text(if (message.favorite) "取消收藏" else "收藏消息") }, enabled = canEdit, onClick = { actions = false; onFavorite() })
                    }
                }
            }
            if (message.mine) Text(timeLabel, style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .8f))
            if (showUser) Text(userProfile.visibleId, style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false).padding(start = 8.dp))
        }
        if (quoted != null) {
            Surface(onClick = { onQuote(quoted.id) }, shape = RoundedCornerShape(9.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.widthIn(max = bubbleWidth).padding(bottom = 6.dp)) {
                val name = if (quoted.mine) userProfile.visibleId else quoteSpeaker(quoted, characterName)
                Row(Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    if (!quoted.mine || userProfile.hasChatIdentity)
                        RoleAvatar(name, if (quoted.mine) userProfile.avatarId else quotedAvatarId, Modifier.size(16.dp), initialStyle = MaterialTheme.typography.labelSmall)
                    Text("$name · ${directoryPreview(quoted)}", style = MaterialTheme.typography.labelMedium,
                        maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                }
            }
        }
        if(message.attachments.isNotEmpty() && message.status!="withdrawn")ChatFileChips(message.attachments)
        Surface(shape = bubbleShape,
            color = if (message.mine) MaterialTheme.colorScheme.outgoingMessageContainer else MaterialTheme.colorScheme.surface,
            contentColor = if (message.mine) MaterialTheme.colorScheme.onOutgoingMessageContainer else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.widthIn(max = bubbleWidth).then(if(message.mine&&onWithdraw!=null)Modifier.combinedClickable(onClick={},onLongClick={actions=true})else Modifier).then(if(highlighted)Modifier.border(2.dp,MaterialTheme.colorScheme.tertiary,bubbleShape)else Modifier)) {
            val taskPresentation=remember(message.text,message.mine) {taskMessagePresentation(message)}
            if(taskPresentation!=null) {
                var showTypeInfo by rememberSaveable(message.id) {mutableStateOf(false)}
                val receipt=taskPresentation.kind=="任务回执"
                if(receipt && showTypeInfo) AlertDialog(onDismissRequest={showTypeInfo=false},title={Text(taskPresentation.kind)},text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    Text("执行状态与电脑助手报告；手机未独立核验磁盘文件。")
                    Text(taskPresentation.title,style=MaterialTheme.typography.labelMedium)
                    if(onOpenTask!=null) TextButton(onClick={showTypeInfo=false;onOpenTask()}) {Text("查看对应任务详情") }
                }},confirmButton={TextButton(onClick={showTypeInfo=false}) {Text("知道了")}})
                Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    if(receipt) Box(Modifier.size(width=26.dp,height=16.dp)
                        .background(MaterialTheme.colorScheme.primary,RoundedCornerShape(4.dp))
                        .clickable {showTypeInfo=true}.semantics {contentDescription="查看消息类型说明"})
                    androidx.compose.foundation.text.selection.SelectionContainer { Text(taskReceiptDisplayBody(progressTask,message,taskPresentation.body),style=MaterialTheme.typography.bodyLarge) }
                    if(receipt && progressTask!=null) TaskWaitPanel(progressTask,monitoring,canEdit,onRefresh,onWait,onStop,onOpenTask,onDraft,onFinish)
                }
            } else if (message.stickerId.isNotEmpty()) Column {
                if(message.detail.startsWith("interaction:")&&message.text.isNotBlank())androidx.compose.foundation.text.selection.SelectionContainer {Text(message.text,Modifier.padding(14.dp),style=MaterialTheme.typography.bodyLarge)}
                StickerImage(message.stickerId, message.text)
            } else Column {
                val beatLabel = when (message.detail) {
                    "interaction:act" -> "动作"
                    "interaction:scene" -> "场景描写"
                    "interaction:enter" -> "入场"
                    "interaction:exit" -> "离场"
                    FORCED_ROOM_SCENE -> "已切换场景"
                    else -> ""
                }
                if (beatLabel.isNotBlank()) Text(
                    beatLabel, Modifier.padding(start = 14.dp, end = 14.dp, top = 10.dp),
                    color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall
                )
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Text(displayText?:message.text, modifier = Modifier.padding(start = 14.dp, end = 14.dp,
                        top = if (beatLabel.isBlank()) 14.dp else 4.dp, bottom = 14.dp), style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
        if(message.status!="withdrawn"&&message.sharedPassages.isNotEmpty()&&message.knowledgeCitations.isEmpty()){
            var expanded by remember(message.id){mutableStateOf(false)}
            TextButton(onClick={expanded=!expanded}){Text("本轮参考资料 · "+message.sharedPassages.size+"段")}
            if(expanded)message.sharedPassages.forEach{p->Text(p.name+" · 第 "+(p.start+1)+" 字符\n"+p.text)}
        }
        if(message.status!="withdrawn"&&message.knowledgeCitations.isNotEmpty() && onKnowledge!=null)TextButton(onClick=onKnowledge,contentPadding=PaddingValues(0.dp)){Text("本轮参考资料 · ${message.knowledgeCitations.size}段",style=MaterialTheme.typography.labelSmall)}
        if (message.status != "complete" && message.status != "proactive" && message.status != "scene-phone" && (message.status!="streaming"||showProgress) && (message.status!="queued"||showQueue)) Text(
            if(message.status=="withdrawn")"消息已撤回" else if (message.status == "queued") "待发送" else if (message.status == "streaming") "正在生成…" else message.detail.ifBlank { "回复未完成" },
            style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 4.dp))
        if (message.status == "proactive") Text("主动消息", style = MaterialTheme.typography.labelSmall)
        if (message.status == "scene-phone") Text("来自剧情的手机消息", style = MaterialTheme.typography.labelSmall)
    }
    if (showUser) {
        Spacer(Modifier.width(10.dp))
        RoleAvatar(userProfile.visibleId, userProfile.avatarId, Modifier.padding(top = 8.dp).size(30.dp))
    }
    }
    }
}















@Composable private fun RecordSection(label:String,content:String){
    ToolSection(label){androidx.compose.foundation.text.selection.SelectionContainer{Text(content)}}
}
