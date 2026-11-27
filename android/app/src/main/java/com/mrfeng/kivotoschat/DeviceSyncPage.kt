package com.mrfeng.kivotoschat

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val DEVICE_LAN_PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK"
internal fun confirmsLocalDeviceReset(value: String) = value == "1568"
internal fun deviceLanAllowed(context: Context) = Build.VERSION.SDK_INT < 37 ||
    context.checkSelfPermission(DEVICE_LAN_PERMISSION) == PackageManager.PERMISSION_GRANTED

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun DeviceSyncPage(vm: ChatViewModel, room: String = "", mode: String = "dialogue", close: () -> Unit) {
    val context = LocalContext.current
    var wifiAddress by remember{mutableStateOf(wifiPeerAddress(context))}
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var manual by rememberSaveable { mutableStateOf(false) }
    val keepContext=androidx.compose.ui.platform.LocalContext.current
    var draft by remember { mutableStateOf(vm.deviceSyncSettings) }
    var lastSettings by remember { mutableStateOf(vm.deviceSyncSettings) }
    LaunchedEffect(vm.deviceSyncSettings) {
        draft = if (draft == lastSettings) vm.deviceSyncSettings else draft.copy(paused = vm.deviceSyncSettings.paused)
        lastSettings = vm.deviceSyncSettings
    }
    var allowed by remember { mutableStateOf(deviceLanAllowed(context)) }
    var search by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val searchScope = rememberCoroutineScope()
    LaunchedEffect(draft) { search?.cancel(); search = null }
    var routeMessage by rememberSaveable {mutableStateOf("")}
    var routeBusy by remember {mutableStateOf(false)}
    fun routeAction(cloud:Boolean,test:Boolean=false){
        if(routeBusy)return
        routeBusy=true
        searchScope.launch{
            try{
                require(draft==vm.deviceSyncSettings){"请先保存已修改的连接设置。"}
                if(test){
                    require(draft.tier==3&&draft.code.isNotBlank()&&draft.server.isNotBlank()&&draft.token.isNotBlank()){"请先保存 Pro 配对码、服务器地址和访问令牌。"}
                    checkPairingRelay(draft,DeviceConnectionInfo(draft.desktop,draft.code))
                    routeMessage="服务器同步接口已通过验证。对端上线后才能确认接收。"
                }else{
                    vm.startStageTransfer(cloud)
                    routeMessage=if(cloud)"素材同步请求已提交。对端上线后通过服务器交换缺少的素材。" else "已开始通过 Wi-Fi 核对两端的演出素材。"
                }
            }catch(e:kotlinx.coroutines.CancellationException){throw e}
            catch(e:Exception){routeMessage=e.message?.takeIf{it.isNotBlank()}?:"连接失败，请检查地址、令牌和网络。"}
            finally{routeBusy=false}
        }
    }
    if(routeMessage.isNotBlank())AlertDialog(onDismissRequest={routeMessage=""},title={Text("设备同步")},text={Text(routeMessage)},confirmButton={TextButton(onClick={routeMessage=""}){Text("知道了")}})
    var showBackup by remember { mutableStateOf(false) }
    var diagnosis by remember { mutableStateOf("") }
    var diagnosing by remember { mutableStateOf(false) }
    var wifiAssistant by remember {mutableStateOf(false)}
    if(wifiAssistant)WifiAssistantDialog(vm,room=room){wifiAssistant=false}
    var showCode by remember { mutableStateOf(false) }
    var showReset by remember { mutableStateOf(false) }
    var copyNotice by remember { mutableStateOf("") }
    var invite by remember { mutableStateOf<DeviceConnectionInfo?>(null) }
    var showConnection by remember { mutableStateOf(false) }
    var connectionText by remember { mutableStateOf("") }
    var connectionError by remember { mutableStateOf("") }
    var showHistory by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.loadDeviceSyncHistory() }
    if (showConnection) AlertDialog(onDismissRequest = { showConnection = false; connectionText = "" },
        title = { Text("粘贴电脑连接信息") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("在电脑点「复制连接信息」，将整段内容粘贴在这里。")
                OutlinedTextField(connectionText, { connectionText = it.take(600); connectionError = "" }, Modifier.fillMaxWidth(),
                    label = { Text("连接信息") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
                if (connectionError.isNotBlank()) Text(connectionError, color = MaterialTheme.colorScheme.error)
            }
        }, confirmButton = { TextButton(onClick = {
            runCatching { parseDeviceConnectionInfo(connectionText) }.onSuccess {
                invite = it
                showConnection = false; connectionText = ""
            }.onFailure { connectionError = it.message.orEmpty() }
        }) { Text("验证电脑") } }, dismissButton = { TextButton(onClick = { showConnection = false; connectionText = "" }) { Text("取消") } })
    vm.deviceImportPreview?.let { preview ->
        AlertDialog(onDismissRequest = vm::dismissDeviceImport, title = { Text("确认合并交换包") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("新增 ${preview.added} 条，保留本机已有 ${preview.kept} 条。")
                if (preview.worlds.isNotEmpty()) Text(preview.worlds.joinToString("、", limit = 8, truncated = "…"))
                listOf("世界线", "会话", "消息", "记忆", "关系", "手记", "动态", "评论", "赞").forEachIndexed { index, label -> Text("$label · ${preview.counts[index]}") }
                Text("新增手机对话 ${preview.dialogue} 条 · 剧情 ${preview.story} 条", style = MaterialTheme.typography.bodySmall)
                Text("只添加缺少的记录。文件原件、API 密钥与设备设置不在此交换包内。", style = MaterialTheme.typography.bodySmall)
            }
        }, confirmButton = { TextButton(enabled = !vm.deviceBackupWorking, onClick = vm::confirmDeviceImport) { Text(if (vm.deviceBackupWorking) "正在合并…" else "确认合并") } },
            dismissButton = { TextButton(enabled = !vm.deviceBackupWorking, onClick = vm::dismissDeviceImport) { Text("取消") } })
    }
    if (showReset) LocalDeviceResetDialog { showReset = false }
    val access = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        allowed = deviceLanAllowed(context)
        if (allowed && invite == null) vm.requestDeviceSync()
    }
    var scopeTarget by remember { mutableStateOf<DeviceSyncSettings?>(null) }
    fun openScope(next:DeviceSyncSettings){vm.editingDeviceScope=true;vm.deviceTransferLocked=false;scopeTarget=next}
    DisposableEffect(Unit){onDispose{vm.editingDeviceScope=false}}
    scopeTarget?.let{target->
        var initial by remember(target){mutableStateOf<SyncScope?>(null)}
        LaunchedEffect(target){
            initial=try{vm.inspectDeviceScope(target)}catch(e:kotlinx.coroutines.CancellationException){throw e}
            catch(e:Exception){copyNotice=e.message.orEmpty();target.scope}
        }
        val closeScope={scopeTarget=null;vm.editingDeviceScope=false}
        val choice=initial
        if(choice==null)AlertDialog(onDismissRequest=closeScope,title={Text("同步设置")},text={Text("正在读取两端的角色目录…")},confirmButton={TextButton(onClick=closeScope){Text("取消")}})
        else SyncScopeEditor(choice,vm.conversations.map{it.id to (it.name+(if(it.temporary)" · 临时" else "")+" · "+it.worldline.name)},vm.devicePeerRoles,closeScope){selected->
            val next=target.copy(scope=selected)
            closeScope();draft=next;tab=1
            if(next==vm.deviceSyncSettings)vm.requestDeviceSync() else vm.saveDeviceSync(next)
        }
    }
    invite?.let { target ->
        VerifyComputerDialog(target, draft, allowed, { access.launch(DEVICE_LAN_PERMISSION) }, vm.deviceSettingsSaving, { invite = null }) {
            invite=null
            openScope(draft.copy(tier=maxOf(2,draft.tier),desktop=target.address,code=target.code,paused=false))
        }
    }
    var exportWorld by rememberSaveable { mutableStateOf<String?>(null) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) vm.exportDeviceData(uri, exportWorld)
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importDeviceData(uri)
    }
    androidx.activity.compose.BackHandler(onBack = close)
    Scaffold(topBar = { TopAppBar(actions = { WifiSyncBadge(vm) }, title = { Text(if (room.isEmpty()) "设备同步" else "跨端文件") }, navigationIcon = {
        AppIconButton(UiGlyph.Back, "返回", onClick = close)
    }) }) { insets ->
        Column(Modifier.fillMaxSize().padding(insets)) {
            if (room.isEmpty()) PrimaryTabRow(selectedTabIndex = tab) {
                listOf("连接设置", "同步概览", "文件与数据").forEachIndexed { index, title ->
                    Tab(selected = tab == index, onClick = { tab = index }, text = { Text(title) })
                }
            }
            key(tab) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if(copyNotice.isNotBlank()) Text(copyNotice,style=MaterialTheme.typography.bodySmall)
                    val labels = listOf("Base", "Plus", "Pro")
                    val details = listOf("本地与模型 API", "同一 Wi-Fi 同步", "局域网和服务器同步")
                    if (room.isEmpty()) {
                        if (tab == 0) {
                            ToolSection("功能档位") {
                                val current=vm.deviceSyncSettings
                                Text("当前策略 · "+when{current.paused->"已暂停";current.tier==1->"手动导入或导出";current.tier==2->"Wi-Fi 直连";current.relayOnly->"仅服务器中继";else->"Wi-Fi 优先，无法直连时使用服务器中继"})
                                labels.forEachIndexed { index, label ->
                                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                        RadioButton(draft.tier == index + 1, onClick = { draft = draft.copy(tier = index + 1) })
                                        Column {
                                            Text(label, style = MaterialTheme.typography.titleSmall)
                                            Text(details[index], style = MaterialTheme.typography.bodySmall)
                                        }
                                    }
                                }
                            }
                            if (draft.tier >= 2) {
                                ToolSection("连接与配对"){
                                Text("首次连接请扫描电脑上的配对二维码。配对会保留，以后两端打开时自动同步。", style = MaterialTheme.typography.bodySmall)
                                ScanComputerCode(onInvite = { invite = it }, onError = { copyNotice = it })

                                Button(enabled = search != null || (allowed && !draft.paused && !vm.deviceSettingsSaving && draft.code.matches(Regex("[0-9a-f]{64}"))), onClick = {
                                    if (search != null) {
                                        search?.cancel(); search = null; copyNotice = "已取消查找"
                                    } else {
                                        val requested = draft
                                        search = searchScope.launch {
                                            try {
                                                copyNotice = "正在验证已保存的地址，随后查找同一 Wi-Fi 上的电脑…"
                                                val address = findSyncDesktop(context, requested)
                                                if (draft != requested) return@launch
                                                val next = requested.copy(desktop = address)
                                                copyNotice = "已识别配对电脑 · $address"
                                                draft = next
                                                if (next == vm.deviceSyncSettings) vm.requestDeviceSync() else vm.saveDeviceSync(next)
                                            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                                            catch (e: Exception) { copyNotice = e.message ?: "查找失败" }
                                            finally { if (search == coroutineContext[kotlinx.coroutines.Job]) search = null }
                                        }
                                    }
                                }) { Text(if (search != null) "取消查找" else "查找电脑并同步") }
                                
                                OutlinedButton(onClick = { showConnection = true }) { Text("粘贴电脑连接信息") }
                                TextButton(onClick = { manual = !manual }) { Text(if (manual) "收起手动配对" else "手动配对与备用连接") }
                                if (manual) {
                                    OutlinedTextField(draft.desktop, { draft = draft.copy(desktop = it.trim().take(40)) },
                                        Modifier.fillMaxWidth(), label = { Text("电脑局域网地址") }, placeholder = { Text("192.168.1.10:18766") }, singleLine = true)
                                    OutlinedTextField(draft.code, { draft = draft.copy(code = it.trim().lowercase().take(64)) },
                                        Modifier.fillMaxWidth(), label = { Text("电脑配对码") }, singleLine = true,
                                        supportingText = { Text("${draft.code.length} / 64") },
                                        visualTransformation = if (showCode) VisualTransformation.None else PasswordVisualTransformation())
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        TextButton(onClick = { showCode = !showCode }) { Text(if (showCode) "隐藏配对码" else "显示配对码") }
                                        TextButton(enabled = draft.code.length == 64, onClick = {
                                            val clip = android.content.ClipData.newPlainText("KivotosChat 配对码", draft.code)
                                            if (Build.VERSION.SDK_INT >= 33) clip.description.extras = android.os.PersistableBundle().apply {
                                                putBoolean("android.content.extra.IS_SENSITIVE", true)
                                            }
                                            context.getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(clip)
                                            copyNotice = "已复制完整配对码。"
                                        }) { Text("复制配对码") }
                                    }
                                    TextButton(enabled = draft.code.length == 64 && draft.desktop.isNotBlank(), onClick = {
                                        runCatching { deviceConnectionInfo(draft) }.onSuccess {
                                            copyDeviceInfo(context, it, true)
                                            copyNotice = "已复制连接信息。内含配对码，请勿公开分享。"
                                        }.onFailure { copyNotice = it.message.orEmpty() }
                                    }) { Text("复制连接信息") }
                                    TextButton(onClick = { showBackup = !showBackup }) { Text("蓝牙备用连接") }
                                    if (showBackup) {
                                        Text("在系统中配对手机与电脑，手机开启「蓝牙网络共享」，Windows 在此手机下加入「个人区域网络」。", style = MaterialTheme.typography.bodySmall)
                                        OutlinedTextField(draft.panAddress, { draft = draft.copy(panAddress = it.trim().take(40)) },
                                            Modifier.fillMaxWidth(), label = { Text("电脑蓝牙 PAN 地址") }, singleLine = true,
                                            supportingText = { Text("从电脑连接诊断复制。保存后 Wi-Fi 不通时自动尝试，清空可停用。") })
                                    }
                                }
                                OutlinedButton(enabled = !diagnosing, onClick = {
                                    diagnosing = true
                                    val snapshot = draft
                                    searchScope.launch {
                                        try { diagnosis = diagnoseDeviceLink(context, snapshot) }
                                        catch (e: kotlinx.coroutines.CancellationException) { throw e }
                                        catch (e: Exception) { diagnosis = e.message ?: "无法读取网络状态" }
                                        finally { diagnosing = false }
                                    }
                                }) { Text(if (diagnosing) "正在诊断…" else "连接诊断") }
                                if (diagnosis.isNotBlank()) {
                                    Text(diagnosis)
                                    TextButton(onClick = { copyDeviceInfo(context, diagnosis, false) }) { Text("复制诊断结果") }
                                }
                                if (!allowed) OutlinedButton(onClick = { access.launch(DEVICE_LAN_PERMISSION) }) { Text("允许局域网访问") }
                                }
                                ToolSection("同步策略"){
                                Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                    Switch(draft.autoFiles, { draft = draft.copy(autoFiles = it) })
                                    Text("默认同步我分享的小文件原件", Modifier.padding(start = 10.dp))
                                }
                                }
                                ToolSection("后台与局域网工具"){
                                DeviceSyncService.preferenceRevision
                                ToolToggle("后台保持同步",DeviceSyncService.enabled(keepContext),{DeviceSyncService.enabled(keepContext,it)})
                                OutlinedButton(enabled=!routeBusy,onClick={routeAction(false)}){Text("通过 Wi-Fi 同步素材")}
                                OutlinedButton(onClick={routeMessage=runCatching{vm.startWifiAddons();"正在通过 Wi-Fi 同步插件"}.getOrElse{it.message.orEmpty()}}){Text("Wi-Fi 同步插件")}
                                if(draft.tier==3)OutlinedButton(enabled=!routeBusy,onClick={routeAction(true)}){Text("通过服务器同步素材")}
                                Text("仅同步本次两端已导入的素材，接收完成后自动安装。")
                                Text("本机 Wi-Fi 地址 · "+(wifiAddress?:"未取得"))
                                TextButton(onClick={wifiAddress=wifiPeerAddress(context);wifiAddress?.let{copyDeviceInfo(context,it,false)}}){Text("刷新并复制手机地址")}
                                if(draft.tier==2)TextButton(onClick={draft=draft.copy(tier=3)}){Text("公共 Wi-Fi 无法互访？配置 Pro 中继")}
                            }
                            }
                            if (draft.tier == 3) ToolSection("Pro 服务器中继") {
                                Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
                                    Switch(draft.relayOnly,{draft=draft.copy(relayOnly=it)})
                                    Text(if(draft.relayOnly)"仅使用服务器" else "Wi-Fi 优先，服务器备用",Modifier.padding(start=10.dp))
                                }
                                OutlinedButton(enabled=!routeBusy,onClick={routeAction(true,true)}){Text("测试服务器同步连接")}
                                OutlinedTextField(draft.server, { draft = draft.copy(server = it.trim().take(300)) }, Modifier.fillMaxWidth(),
                                    label = { Text("HTTPS 服务器根地址") }, singleLine = true)
                                OutlinedTextField(draft.token, { draft = draft.copy(token = it.trim().take(512)) }, Modifier.fillMaxWidth(),
                                    label = { Text("服务器访问令牌") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                            }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                                Button(enabled = draft != vm.deviceSyncSettings && !vm.deviceSettingsSaving, onClick = {
                                    if(draft.tier>=2 && draft.code.length==64 && (draft.code!=vm.deviceSyncSettings.code || vm.deviceSyncSettings.tier<2))openScope(draft)
                                    else vm.saveDeviceSync(draft)
                                    if (draft.tier >= 2 && draft.code.length == 64 && !deviceLanAllowed(context)) access.launch(DEVICE_LAN_PERMISSION)
                                }) { Text(if (vm.deviceSettingsSaving) "保存中…" else "保存档位") }
                            }
                        }
                        if (tab == 1) {
                            Text(vm.deviceSyncStatus.ifEmpty { "当前档位 · " + labels[vm.deviceSyncSettings.tier - 1] }, style = MaterialTheme.typography.titleMedium)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                                if (vm.deviceSyncSettings.tier == 1 || vm.deviceSyncSettings.code.isBlank())
                                    Button(onClick = { if (draft.tier == 1) draft = draft.copy(tier = 2); tab = 0 }) { Text("连接电脑") }
                                else if (!vm.deviceSyncSettings.paused)
                                    OutlinedButton(onClick = {
                                        allowed = deviceLanAllowed(context)
                                        if (!allowed && vm.deviceSyncSettings.desktop.isNotBlank()) access.launch(DEVICE_LAN_PERMISSION)
                                        else openScope(vm.deviceSyncSettings)
                                    }) { Text("立即同步") }
                                if (vm.deviceSyncSettings.tier >= 2)
                                    OutlinedButton(enabled = !vm.deviceSettingsSaving, onClick = vm::pauseDeviceSync) {
                                        Text(if (vm.deviceSyncSettings.paused) "继续同步" else "暂停同步")
                                    }
                            }
                            if(vm.deviceProgressTotal>0 && draft.tier>=2){
                                val total=vm.deviceProgressTotal;val done=(total-vm.deviceRemaining).coerceIn(0,total)
                                LinearProgressIndicator(progress={done.toFloat()/total},modifier=Modifier.fillMaxWidth())
                                Text("本机待发记录已确认 $done / $total")
                            }else if(vm.deviceTransferLocked)LinearProgressIndicator(modifier=Modifier.fillMaxWidth())
                            vm.devicePeerProgress?.takeIf{it.first>0 && draft.tier>=2}?.let{(total,left)->
                                val done=(total-left).coerceIn(0,total)
                                LinearProgressIndicator(progress={done.toFloat()/total},modifier=Modifier.fillMaxWidth())
                                Text("电脑待发记录已确认 $done / $total")
                            }
                            if (vm.deviceSyncSettings.tier >= 2) {
                                val contact = vm.deviceSyncHistory.lastOrNull { it.route in setOf("wifi", "pan", "server") }
                                ToolSection("同步概览") {
                                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text("最近连通 · " + (contact?.let { deviceReportTime(it.at) } ?: "尚未连通"))
                                        Text("设备文件 ${vm.deviceFiles.size} 份 · 本机 " + deviceSize(vm.deviceFiles.sumOf { if (it.optBoolean("ready")) it.optLong("size") else it.optLong("offset") }))
                                    }
                                }
                            }
                            TextButton(onClick = { showHistory = !showHistory }) { Text("同步记录 · ${vm.deviceSyncHistory.size}") }
                            if (showHistory) ToolSection("最近同步记录") {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                                    TextButton(onClick = {
                                        copyDeviceInfo(context, "KivotosChat · ${labels[vm.deviceSyncSettings.tier - 1]}\n" + vm.deviceSyncHistory.joinToString("\n") { deviceReportTime(it.at) + " " + it.text() }, false)
                                        copyNotice = "已复制同步记录，不含配对码、密钥与聊天内容。"
                                    }) { Text("复制记录") }
                                    TextButton(onClick = vm::clearDeviceSyncHistory) { Text("清空记录") }
                                }
                                if (vm.deviceSyncHistory.isEmpty()) Text("连接与重试结果会显示在这里。", Modifier.padding(14.dp))
                                Column(Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    vm.deviceSyncHistory.asReversed().forEach { row ->
                                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Text(deviceReportTime(row.at), style = MaterialTheme.typography.labelSmall)
                                            Text(row.text(), style = MaterialTheme.typography.bodySmall)
                                        }
                                    }
                                }
                            }
                        }
                        if (tab == 2) {
                            var maintenance by rememberSaveable { mutableStateOf(false) }
                            TextButton(onClick = { maintenance = !maintenance }) { Text(if (maintenance) "收起备份与维护" else "交换包、备份与维护") }
                            if (maintenance) {
                                ToolSection("图片与表情"){
                                    var preparing by remember{mutableStateOf(false)};var result by remember{mutableStateOf("")}
                                    TextButton(enabled=!preparing,onClick={preparing=true;vm.prepareDevicePreviews{result=it;preparing=false}}){Text(if(preparing)"正在准备缩略图…" else "加入本世界线图片与表情预览")}
                                    if(result.isNotBlank())Text(result)
                                }
                                ToolSection("世界线研读与待审核建议") {
                                    var expanded by remember { mutableStateOf(false) };var refresh by remember { mutableIntStateOf(0) }
                                    var picked by remember(vm.activeWorldline){mutableStateOf("")};var question by remember(picked){mutableStateOf("")}
                                    var sending by remember {mutableStateOf(false)};var result by remember{mutableStateOf("")}
                                    TextButton(onClick={expanded=!expanded;refresh++}){Text(if(expanded)"收起" else "查看记录")}
                                    if(expanded){
                                        TextButton(enabled=!sending,onClick={sending=true;vm.includeCompletedStudies{result=it;sending=false;refresh++}}){Text("加入本世界线已完成的手机研读")}
                                        val line=vm.activeWorldline
                                        val records=remember(refresh,line,vm.conversations){ DeviceContinuity.records("study",line).sortedByDescending {it.optLong("at")} }
                                        records.groupBy {it.optString("session")}.forEach{(session,items)->
                                            TextButton(onClick={picked=if(picked==session)"" else session}){Text(items.first().optString("title"))}
                                            if(picked==session){
                                                for(t in items.asReversed()){Text(t.optString("question"));Text(t.optString("answer"))
                                                    val quotes=t.getJSONArray("quotes");for(i in 0 until quotes.length()){val q=quotes.getJSONObject(i);Text(q.optString("name")+" · "+q.optString("text"))}}
                                                OutlinedTextField(question,{question=it.take(3000)},modifier=Modifier.fillMaxWidth(),label={Text("继续追问")})
                                                TextButton(enabled=!sending&&question.isNotBlank(),onClick={sending=true;vm.continueSharedStudy(line,items.first(),question){result=it;sending=false;refresh++}}){Text("用当前模型回答")}
                                            }
                                        }
                                        val proposals=vm.rolesInWorldline().flatMap{r->(DeviceContinuity.records("review",r.id)+nativeReviews(r)).distinctBy{it.optString("id")}.map{r to it}}
                                        proposals.forEach{(r,v)->Text(r.name+" · "+v.optString("value"));Text("来源 · "+v.optString("quote"))
                                            Row{for(accept in listOf(true,false))TextButton(enabled=!sending,onClick={sending=true;vm.decideDeviceReview(r.id,v,accept){result=it;sending=false;refresh++}}){Text(if(accept)"采用建议" else "忽略")}}
                                        }
                                        if(records.isEmpty()&&proposals.isEmpty())Text("当前世界线暂无同步记录。")
                                        if(result.isNotEmpty())Text(result)
                                    }
                                }
                                ToolSection("主动消息发送设备") {
                                    var actor by remember { mutableStateOf("") };var device by remember { mutableStateOf("") }
                                    var confirming by remember { mutableStateOf(false) };var result by remember { mutableStateOf("") }
                                    var choosing by remember { mutableStateOf(false) }
                                    val candidates=vm.rolesInWorldline().filter(::supportsOnlineOutreach)
                                    val picked=candidates.find { it.id==actor }
                                    TextButton(onClick={choosing=!choosing}){Text(picked?.name?:"选择要交接的角色")}
                                    if(choosing)candidates.forEach { r-> TextButton(onClick={actor=r.id;choosing=false;confirming=false}){Text(r.name)} }
                                    if(picked!=null){
                                        OutlinedTextField(device,{device=it.trim().lowercase().take(12);confirming=false},modifier=Modifier.fillMaxWidth(),label={Text("电脑「主动联系」页的发送设备编号")},singleLine=true)
                                        Button(onClick={confirming=true},enabled=Regex("[a-f0-9]{12}").matches(device)){Text("交给电脑主动发送")}
                                        if(confirming) AlertDialog(onDismissRequest={confirming=false},title={Text("交接 "+picked.name+"？")},
                                            text={Text("手机停止主动发送。编号 "+device+" 的电脑收到同步记录后接手，聊天记录沿用原编号。")},
                                            confirmButton={TextButton(onClick={confirming=false;vm.giveDesktopSender(picked.id,device){_,msg->result=msg}}){Text("确认交接")}},
                                            dismissButton={TextButton(onClick={confirming=false}){Text("取消")}})
                                    }
                                    if(result.isNotBlank())Text(result)
                                }
                                AppGroup("双端交换包") {
                                    AppRow("导出双端交换包", "保存文字、角色、记忆、关系和世界线", !vm.deviceBackupWorking, UiGlyph.Folder) {
                                        exportWorld = null
                                        export.launch("KivotosChat-双端交换.json")
                                    }
                                    HorizontalDivider()
                                    AppRow("仅导出当前世界线", "保存这条世界线的会话、记忆和关系", !vm.deviceBackupWorking, UiGlyph.Folder) {
                                        exportWorld = vm.activeWorldline
                                        export.launch("KivotosChat-单世界线.json")
                                    }
                                    HorizontalDivider()
                                    AppRow("合并双端交换包", "按原记录 ID 合并", !vm.deviceBackupWorking, UiGlyph.ArrowDown) {
                                        import.launch(arrayOf("application/json", "application/octet-stream"))
                                    }
                                }
                                if (vm.deviceSyncSettings.tier >= 2 && vm.deviceSyncSettings.code.isNotBlank())
                                    OutlinedButton(enabled = !vm.deviceFileWorking, onClick = vm::resendDeviceData) { Text("重新发送本机数据") }
                                TextButton(onClick = { showReset = true }) {
                                    Text("清除所有数据", color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                    if ((room.isNotEmpty() || tab == 2) && vm.deviceSyncSettings.tier >= 2 && (room.isEmpty() || vm.conversations.any { it.id == room && it.fileAssistantEnabled })) {
                        AppGroup("共享资料") {
                            AppRow("Wi-Fi 文件助手", "阅读电脑共享的文件，收集摘录或对照资料", true, UiGlyph.Folder) { wifiAssistant = true }
                        }
                    }
                    if ((room.isNotEmpty() || tab == 2) && vm.deviceSyncSettings.tier >= 2 && vm.deviceSyncSettings.code.isNotBlank()) {
                        DeviceFileCards(vm, room, mode)
                    }
                }
            }
        }
    }
}

private fun deviceReportTime(at: Long) = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(java.util.Date(at))
private fun copyDeviceInfo(context: Context, text: String, sensitive: Boolean) {
    val clip = android.content.ClipData.newPlainText("KivotosChat", text)
    if (sensitive && Build.VERSION.SDK_INT >= 33) clip.description.extras = android.os.PersistableBundle().apply {
        putBoolean("android.content.extra.IS_SENSITIVE", true)
    }
    context.getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(clip)
}

@Composable
internal fun LocalDeviceResetDialog(close: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var code by remember { mutableStateOf("") }
    var clearing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { if (!clearing) close() },
        title = { Text("清除这台手机的所有 KivotosChat 数据？") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("将删除本机聊天、设置、模型密钥、配对和文件缓存，随后关闭应用。电脑里的数据和手动导出的文件会保留。")
                Text("请输入下面的文字 1568")
                OutlinedTextField(code, { code = it.take(4) }, Modifier.fillMaxWidth(),
                    label = { Text("确认文字") }, enabled = !clearing, singleLine = true,
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number))
                if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(enabled = confirmsLocalDeviceReset(code) && !clearing, onClick = {
                if (!confirmsLocalDeviceReset(code)) return@TextButton
                clearing = true
                scope.launch {
                    val accepted = withContext(Dispatchers.IO) {
                        runCatching { context.getSystemService(android.app.ActivityManager::class.java)?.clearApplicationUserData() == true }
                            .getOrDefault(false)
                    }
                    if (!accepted) { error = "系统未接受清除请求，请重试。"; clearing = false }
                }
            }) { Text(if (clearing) "正在清除…" else "确认清除", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(enabled = !clearing, onClick = close) { Text("取消") } }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DeviceFileCards(vm: ChatViewModel, room: String, mode: String) {
    var choose by remember { mutableStateOf(false) }
    var auto by remember { mutableStateOf(false) }
    var saveId by remember { mutableStateOf("") }
    var search by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("全部") }
    var collapsed by rememberSaveable { mutableStateOf(false) }
    var limit by remember(search, filter) { mutableIntStateOf(2) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.shareDeviceFile(uri, auto, room, mode)
    }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null && saveId.isNotEmpty()) vm.exportDeviceFile(saveId, uri)
    }
    val openContext = LocalContext.current
    val openScope = rememberCoroutineScope()
    val visibleAll = vm.deviceFiles.filterNot { it.has("stagePack") }
    val files = visibleAll.filter { row ->
        (room.isBlank() || row.optString("room") == room && row.optString("mode") == mode) &&
        row.optString("name").contains(search.trim(), ignoreCase = true) && when (filter) {
            "传输中" -> row.optString("wanted").isNotBlank() || row.optJSONObject("demand") != null
            "已暂停" -> row.optBoolean("paused")
            "本机可用" -> row.optBoolean("ready")
            else -> true
        }
    }.sortedByDescending { it.optLong("created") }
    val shown = if (room.isBlank()) files.take(limit) else files
    ToolSection("设备文件 · ${files.size} 项") {
        Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text(if (collapsed) "已收起文件列表" else "显示 ${shown.size} / ${files.size} 项", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = { collapsed = !collapsed }) { Text(if (collapsed) "展开" else "收起") }
        }
        if (!collapsed) {
        if (room.isBlank() && visibleAll.isNotEmpty()) {
            OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(), placeholder = { Text("搜索文件名") }, singleLine = true)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                for (name in listOf("全部", "传输中", "已暂停", "本机可用")) FilterChip(filter == name, { filter = name }, label = { Text(name) })
            }
            if (files.isEmpty()) Text("没有符合条件的文件。", style = MaterialTheme.typography.bodySmall)
        }
        AppRow("分享文件", "大于 32 MiB 时先分享卡片", !vm.deviceFileWorking, UiGlyph.Folder) {
            auto = vm.deviceSyncSettings.autoFiles
            choose = true
        }
        for (file in shown) {
            HorizontalDivider()
            val id = file.getString("id")
            val ready = file.optBoolean("ready")
            val waiting = file.optString("wanted").isNotEmpty()
            val paused = file.optBoolean("paused")
            val size = file.getLong("size")
            val name = file.getString("name")
            val fileRoom = file.optString("room")
            val sourceLabel = when {
                fileRoom == TRANSFER_ID -> "文件传输助手"
                file.optBoolean("artifact") -> "文件助手工作区"
                fileRoom.isNotEmpty() -> vm.conversations.firstOrNull { it.id == fileRoom }?.name ?: "会话文件"
                else -> "跨端共享"
            }
            Column(Modifier.fillMaxWidth().padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                Text(name, style = MaterialTheme.typography.titleSmall)
                if (room.isBlank()) Text("来源 · $sourceLabel", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                file.optString("instruction").takeIf { it.isNotBlank() }?.let { Text(it) }
                Text((if (file.optString("owner") == "android") "此手机分享" else "电脑分享") + " · " + deviceSize(size), style = MaterialTheme.typography.bodySmall)
                Text(when { ready -> "本机原件可用"; paused -> "下载已暂停"; waiting -> "等待原件或正在接收"; else -> "仅有卡片" }, style = MaterialTheme.typography.bodySmall)
                if ((waiting || paused) && !ready) {
                    val progress = (file.optLong("offset").toFloat() / maxOf(1, size)).coerceIn(0f, 1f)
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
                    Text("${deviceSize(file.optLong("offset"))} / ${deviceSize(size)} · 已下载部分会保留", style = MaterialTheme.typography.labelSmall)
                }
                if (file.optString("owner") == "android" && file.optLong("sentBytes") > 0)
                    Text("对端已接收 ${deviceSize(file.optLong("sentBytes"))} / ${deviceSize(size)}", style = MaterialTheme.typography.bodySmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (ready) FilledTonalButton(enabled = !vm.deviceFileWorking, onClick = {
                        openScope.launch { openDeviceBlobFile(openContext, id, name).onFailure { vm.error = it.message } }
                    }) { Text("打开文件") }
                    if (!waiting || ready) TextButton(enabled = !vm.deviceFileWorking, onClick = {
                        if (ready) {
                            saveId = id
                            exporter.launch(name.map { if (it in "/\\:*?\"<>|" || it.isISOControl()) '_' else it }.joinToString("").take(150))
                        } else vm.requestDeviceFile(id)
                    }) { Text(if (ready) "另存文件" else if (paused) "继续下载" else "下载原件") }
                    TextButton(enabled = !vm.deviceFileWorking, onClick = { vm.removeDeviceFileCard(id) }) { Text("从本机移除卡片") }
                    if (waiting && !ready) TextButton(enabled = !vm.deviceFileWorking, onClick = { vm.pauseDeviceFile(id) }) { Text("暂停下载") }
                }
            }
        }
        if (room.isBlank() && files.size > 2) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (files.size > limit) OutlinedButton(onClick = { limit += 5 }) { Text("展开更多（+${minOf(5, files.size - limit)}，剩余 ${files.size - limit} 项）") }
                if (limit > 2) TextButton(onClick = { limit = 2 }) { Text("收起到 2 项") }
            }
        }
        }
    }
    if (room.isNotEmpty()) Text(vm.deviceSyncStatus)
    if (choose) AlertDialog(onDismissRequest = { choose = false }, title = { Text("分享文件") },
        text = { Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Checkbox(auto, { auto = it }); Text("同步原件到另一端")
        } }, confirmButton = { TextButton(onClick = { choose = false; picker.launch(arrayOf("*/*")) }) { Text("选文件并发送") } },
        dismissButton = { TextButton(onClick = { choose = false }) { Text("取消") } })
}
