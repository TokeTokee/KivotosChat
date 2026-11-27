package com.mrfeng.kivotoschat

import android.annotation.SuppressLint
import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.os.*
import android.webkit.*
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.net.URI

internal fun workshopJobLabel(state:String)=when(state){
    "repairing"->"代码错误已确认，正在修正一次";"repaired"->"修正后已生成文件";"generating"->"正在编写临时程序";"queued"->"等待主电脑，离线时可由安卓接手";"running"->"执行中";"complete"->"程序已生成文件";"failed"->"未完成，查看错误";"unknown"->"执行结果未确认，不会自动重做";"cancelled"->"已停止";"expired"->"等待超过24小时";else->state
}
internal fun workshopArtifactJob(job:JSONObject,file:JSONObject)=file.optString("jobId").ifBlank{job.getString("id")}
internal fun workshopCanStop(job:JSONObject):Boolean {
    if(job.optString("displayState",job.optString("state")) in listOf("queued","running","generating","unknown","repairing"))return true
    val files=job.optJSONArray("files") ?: return false
    return (0 until files.length()).any{files.getJSONObject(it).optString("delivery")=="pending"}
}
internal fun validWorkshopName(name:String)=Regex("[\\w\\u3400-\\u9fff ()-]{1,100}\\.(png|jpg|jpeg|txt|csv|json|docx|xlsx|pptx|pdf)").matches(name) && !Regex("(?i)^(con|prn|aux|nul|com[1-9]|lpt[1-9])\\.").containsMatchIn(name)
internal fun workshopPairCommand(server:String,code:String,kind:String="host"):String {
    require(kind in listOf("host","private"))
    val uri=URI(server);require(uri.scheme=="https" && !uri.host.isNullOrBlank() && uri.rawUserInfo==null && uri.rawQuery==null && uri.rawFragment==null && uri.path.orEmpty() in listOf("","/"))
    require(Regex("[A-Za-z0-9_-]{10,100}").matches(code))
    return "powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\\connect-host.ps1 -Server \"${uri.toASCIIString().trimEnd('/')}\" -PairCode \"$code\"" + if(kind=="private")" -Environment private" else ""
}
internal suspend fun workshopRpc(config:ApiConfig,body:JSONObject):JSONObject {
    try{return cloudRequest(config,"/cloud/workshop/owner",body,20000)}catch(e:Exception){if(e.message?.contains("HTTP 404")==true)error("请先升级服务器临时工具组件。");throw e}
}

class PythonWorkshopService:Service() {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private var browser:WebView?=null
    private var active=false
    private var wake:PowerManager.WakeLock?=null
    companion object { @Volatile var running=false; private set }
    override fun onBind(intent:Intent?):IBinder?=null
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        val manager=getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("python-workshop","临时工具后备执行",NotificationManager.IMPORTANCE_LOW))
        val stop=PendingIntent.getService(this,0,Intent(this,PythonWorkshopService::class.java).setAction("stop"),PendingIntent.FLAG_IMMUTABLE)
        val notification=Notification.Builder(this,"python-workshop").setSmallIcon(android.R.drawable.ic_menu_edit).setContentTitle("安卓临时工具后备待命").setContentText("主电脑离线时接手轻量Python任务；可随时停止").setOngoing(true).addAction(Notification.Action.Builder(null,"停止后备",stop).build()).build()
        try{if(Build.VERSION.SDK_INT>=29)startForeground(103,notification,ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else startForeground(103,notification)}catch(_:Exception){stopSelf();return START_NOT_STICKY}
        if(intent?.action=="stop"){stopSelf();return START_NOT_STICKY}
        if(active)return START_NOT_STICKY
        active=true;running=true
        scope.launch {
            while(isActive) {
                try{
                    val cfg=CloudStore(applicationContext).credentials.load()
                    val source=companionSourceKey(cfg)
                    val pending=java.io.File(filesDir,"workshop-pending.json")
                    if(pending.exists()){
                        val saved=JSONObject(withContext(Dispatchers.IO){pending.readText()})
                        require(saved.getString("source")==source){"原执行服务器连接已改变"}
                        workshopRpc(cfg,saved.getJSONObject("report"));pending.delete()
                    }
                    val claimed=workshopRpc(cfg,JSONObject().put("action","phone-claim"))
                    val job=claimed.optJSONObject("job")
                    if(job!=null){
                        val result=execute(job)
                        val report=JSONObject().put("action","phone-result").put("id",job.getString("id")).put("claim",job.getString("claim")).put("result",result)
                        withContext(Dispatchers.IO){val tmp=java.io.File(filesDir,"workshop-pending.tmp");tmp.writeText(JSONObject().put("source",source).put("report",report).toString());check(tmp.renameTo(pending))}
                        require(companionSourceKey(CloudStore(applicationContext).credentials.load())==source)
                        workshopRpc(cfg,report);pending.delete()
                    }
                }catch(_:CancellationException){throw CancellationException()}catch(_:Exception){}
                delay(10000)
            }
        }
        return START_NOT_STICKY
    }
    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun execute(job:JSONObject):JSONObject {
        val completion=CompletableDeferred<JSONObject>()
        val id=job.getString("id")
        require(Regex("[a-f0-9-]{36}").matches(id))
        val origin="https://python-$id.kivotos.invalid"
        wake=getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"KivotosChat:python").apply{acquire(230000)}
        val view=WebView(this);browser=view
        view.settings.apply{javaScriptEnabled=true;allowFileAccess=false;allowContentAccess=false;javaScriptCanOpenWindowsAutomatically=false;setSupportMultipleWindows(false);domStorageEnabled=false;databaseEnabled=false;mediaPlaybackRequiresUserGesture=true;blockNetworkLoads=false;saveFormData=false;mixedContentMode=WebSettings.MIXED_CONTENT_NEVER_ALLOW}
        view.addJavascriptInterface(object {
            @JavascriptInterface fun finish(raw:String){
                if(raw.length>1024*1024)return
                try{val result=JSONObject(raw);if(result.optString("id")!=id)return;scope.launch{completion.complete(result)}}catch(_:Exception){}
            }
        },"WorkshopResult")
        view.webChromeClient=object:WebChromeClient(){override fun onPermissionRequest(request:PermissionRequest){request.deny()}}
        view.webViewClient=object:WebViewClient(){
            override fun shouldOverrideUrlLoading(v:WebView,request:WebResourceRequest)=true
            override fun shouldInterceptRequest(v:WebView,request:WebResourceRequest):WebResourceResponse {
                val u=request.url;val name=u.path.orEmpty().removePrefix("/runtime/")
                if(u.scheme!="https" || u.host!="python-$id.kivotos.invalid" || u.path?.startsWith("/runtime/")!=true || !Regex("[a-zA-Z0-9_.-]{1,150}").matches(name) || request.method!="GET")return WebResourceResponse("text/plain","UTF-8",403,"Blocked",emptyMap(),ByteArrayInputStream(byteArrayOf()))
                return try{
                    val mime=when(name.substringAfterLast('.')){"js"->"text/javascript";"html"->"text/html";"json"->"application/json";"wasm"->"application/wasm";"ttf"->"font/ttf";else->"application/octet-stream"}
                    val headers=mapOf("Content-Security-Policy" to "default-src 'none'; script-src 'self' 'unsafe-eval' 'wasm-unsafe-eval'; connect-src 'self'; worker-src 'self'; img-src data:; object-src 'none'; frame-src 'none'; base-uri 'none'; form-action 'none'","Cache-Control" to "no-store","X-Content-Type-Options" to "nosniff")
                    WebResourceResponse(mime,"UTF-8",200,"OK",headers,assets.open("workshop-runtime/$name"))
                }catch(_:Exception){WebResourceResponse("text/plain","UTF-8",404,"Missing",emptyMap(),ByteArrayInputStream(byteArrayOf()))}
            }
            override fun onPageFinished(v:WebView,url:String){
                if(url!="$origin/runtime/index.html")return
                val data=JSONObject().put("id",id).put("code",job.getString("code"))
                v.evaluateJavascript("window.startJob($data)",null)
            }
            override fun onRenderProcessGone(v:WebView,detail:RenderProcessGoneDetail):Boolean {
                completion.complete(JSONObject().put("ok",false).put("error","手机执行器已退出，可能内存不足").put("files",org.json.JSONArray()))
                return true
            }
        }
        return try{view.loadUrl("$origin/runtime/index.html");withTimeout(220000){completion.await()}}catch(_:TimeoutCancellationException){JSONObject().put("ok",false).put("error","executor-total-timeout：准备或执行超过总时限；原任务未重做").put("files",org.json.JSONArray())}finally{view.removeJavascriptInterface("WorkshopResult");view.stopLoading();view.destroy();WebStorage.getInstance().deleteOrigin(origin);browser=null;if(wake?.isHeld==true)wake?.release();wake=null}
    }
    override fun onTimeout(startId:Int,fgsType:Int){stopSelf()}
    override fun onDestroy(){running=false;active=false;scope.cancel();browser?.destroy();if(wake?.isHeld==true)wake?.release();super.onDestroy()}
}

@Composable
internal fun PythonWorkshopDialog(vm:ChatViewModel,owner:String?=null,focusId:String?=null,close:()->Unit) {
    val context=LocalContext.current;val scope=rememberCoroutineScope()
    val config=vm.cloudConfig
    var state by remember{mutableStateOf<JSONObject?>(null)}
    var notice by remember{mutableStateOf("刷新后查看执行器与任务。")}
    var prompt by remember{mutableStateOf("")}
    var createId by remember{mutableStateOf("")}
    var repairCandidate by remember{mutableStateOf<JSONObject?>(null)}
    var filter by rememberSaveable {mutableStateOf("全部")}
    var search by rememberSaveable {mutableStateOf("")}
    var draftTask by remember {mutableStateOf<JSONObject?>(null)}
    var continuation by remember{mutableStateOf<JSONObject?>(null)}
    var continuationSeed by remember{mutableStateOf<Pair<String,List<Pair<String,String>>>?>(null)}
    var selectedId by rememberSaveable(focusId){mutableStateOf(focusId)}
    var settings by rememberSaveable{mutableStateOf(false)}
    val back:()->Unit={
        when {
            settings->settings=false
            selectedId!=null->selectedId=null
            else->close()
        }
    }
    var busy by remember{mutableStateOf(false)}
    var pair by remember{mutableStateOf("")}
    var serviceRunning by remember{mutableStateOf(PythonWorkshopService.running)}
    var lastAutoCheck by remember{mutableStateOf(0L)}
    var save by remember{mutableStateOf<JSONObject?>(null)}
    fun readBody()=if(selectedId==null)JSONObject().put("action","list") else JSONObject().put("action","job").put("id",selectedId)
    fun call(body:JSONObject,done:(JSONObject)->Unit={}){
        if(busy)return;busy=true
        scope.launch{try{if(body.optString("action")=="cancel")vm.stopContinuationLocally(body.optString("id"));val result=workshopRpc(config,body);if(result.has("jobs"))state=result;done(result);notice="服务器已确认。"}catch(e:Exception){notice=e.message ?: "请求未确认，请刷新核对。"}finally{busy=false}}
    }
    val export=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")){uri->
        val file=save;save=null
        if(uri!=null && file!=null)scope.launch{try{withContext(Dispatchers.IO){val bytes=android.util.Base64.decode(file.getString("data"),android.util.Base64.DEFAULT);require(bytes.size<=512*1024);val hash=java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it)};require(hash==file.getString("sha256"));context.contentResolver.openOutputStream(uri)?.use{it.write(bytes)} ?: error("无法写入所选位置")};notice="已保存并核对SHA256。"}catch(e:Exception){notice=e.message ?: "保存失败"}}
    }
    LaunchedEffect(config){if(vm.loaded&&!vm.busy)vm.messagingAction(JSONObject().put("action","list"))}
    val jobsForRefresh=state?.optJSONArray("jobs")
    TaskPageAutoRefresh(listOf(config,selectedId),vm.foreground,(0 until (jobsForRefresh?.length() ?: 0)).any{mobileTaskRunning(jobsForRefresh!!.getJSONObject(it))},{
        if(!busy){val fresh=workshopRpc(config,readBody());require(companionSourceKey(vm.cloudConfig)==companionSourceKey(config)){"连接已变化，未显示旧任务。"};state=fresh;serviceRunning=PythonWorkshopService.running;lastAutoCheck=System.currentTimeMillis()}
    },{notice=friendlyApiError(it)})
    var mobileTools by rememberSaveable {mutableStateOf(false)}
    val chosenOwner=owner ?: vm.conversations.firstOrNull{it.members.isEmpty()}?.id
    if(mobileTools&&chosenOwner!=null){MobileCompanionDialog(vm,chosenOwner,initialPrompt=continuationSeed?.first.orEmpty(),initialFiles=continuationSeed?.second ?: emptyList()){mobileTools=false;continuationSeed=null};return}
    continuation?.let{data->WorkshopContinuationDialog(data,chosenOwner?.let{id->vm.conversations.firstOrNull{it.id==id}?.name}.orEmpty(),close={continuation=null}){goal,inputs->
        continuationSeed=goal to inputs;continuation=null;mobileTools=true
    }}
    draftTask?.let{original->AlertDialog(onDismissRequest={draftTask=null},title={Text("准备一项新任务？")},text={Text("只将原任务标题带入输入框，原始完整要求和输入文件不会自动附带。请补充要求后再点提交；原编号、结果和错误都保留。")},confirmButton={TextButton(onClick={prompt=workshopDraftFromTitle(original).orEmpty();createId="";draftTask=null;selectedId=null;notice="标题已填入上方输入框，尚未创建或执行。"}){Text("填入标题")}},dismissButton={TextButton(onClick={draftTask=null}){Text("取消")}})}
    repairCandidate?.let {job->AlertDialog(onDismissRequest={repairCandidate=null},title={Text("让Hermes修正一次程序？")},text={Text("将原程序、明确的执行错误和原输入数据交给Hermes，可能产生一次模型费用。原程序和错误保留；修正后新程序由原设备策略执行，不重跑旧程序，不自动再次修正。")},confirmButton={TextButton(enabled=!busy,onClick={repairCandidate=null;call(JSONObject().put("action","workshop-hermes-repair").put("id",job.getString("id"))){notice="一次修正已登记，请观察原任务的新子尝试。"}}){Text("确认修正一次")}},dismissButton={TextButton(onClick={repairCandidate=null}){Text("取消")}})}
    TaskPage(when{settings->"执行器与权限";selectedId!=null->"Python 任务详情";else->"临时 Python 工具"},back){
        if(lastAutoCheck>0)Text("自动核对 · 最近 "+java.text.SimpleDateFormat("HH:mm:ss",java.util.Locale.getDefault()).format(java.util.Date(lastAutoCheck)),style=MaterialTheme.typography.bodySmall)
        ToolSection("当前状态") {
            Text(notice,style=MaterialTheme.typography.bodyMedium)
            OutlinedButton(enabled=!busy,onClick={call(readBody());if(!vm.busy)vm.messagingAction(JSONObject().put("action","list"))}){Text("刷新状态")}
        }
        if(settings) {
        ToolExplanation("执行策略与文件输入说明") {
            Text("手机新建任务默认由本手机执行；提交时启动常驻执行服务。QQ任务仍主电脑优先，主电脑离线后手机可接手。程序由所选后端编写，服务器调度和转发文件。")
            Text("QQ数据输入：开启绑定临时Python后，可在私聊发送文本/CSV文件，或发 /输入 data.csv 后换行粘贴数据。收到导入回执再提出制作要求；/输入文件 查看，/清空输入 移除。最多5份、总计6000字，24小时有效。群文件消息需同时@机器人；群上传通知尚不自动导入。",style=MaterialTheme.typography.bodySmall)
        }
        Text("运行版本："+(state?.optInt("pythonWorkshopVersion")?.toString() ?: "未读取")+"；5起支持手机输入数据、素材检索和QQ主动程序。")
        ToolSection("QQ绑定权限") {
        val routes=vm.trustedMessagingState()?.optJSONArray("routes")
        if(routes==null)Text("正在读取QQ绑定权限，请稍候或点击刷新。") else for(i in 0 until routes.length()){QqPythonPermission(vm,routes.getJSONObject(i))}
        }
        ToolSection("主电脑执行器") {
        val workers=state?.optJSONArray("workers")
        if(workers==null || workers.length()==0)Text("尚未配对。解压本轮主电脑执行器包，获取配对命令后运行。")
        else for(i in 0 until workers.length()){
            val w=workers.getJSONObject(i)
            Row{Text((if(w.optString("kind")=="private")"副电脑复连接收器" else w.getString("name"))+if(w.optBoolean("online"))" · 在线" else " · 离线／已停用",Modifier.weight(1f));TextButton(enabled=!busy&&w.optBoolean("enabled"),onClick={call(JSONObject().put("action","worker-disable").put("id",w.getString("id")))}){Text("撤销执行器")}}
        }
        TextButton(enabled=!busy,onClick={call(JSONObject().put("action","pair-code")){pair=workshopPairCommand(config.baseUrl,it.getString("code"))}}){Text("生成5分钟有效的主电脑配对命令")}
        if(pair.isNotBlank()){SelectionContainer{Text(pair)};Text("此命令在解压后的执行器目录运行，只配对临时工具权限。过期后重新生成。")}
        }
        ToolSection("手机执行器","可接手 QQ 任务；常驻通知中可随时停止。") {
        ToolToggle("手机执行器（也可接手 QQ 任务）",serviceRunning,{enabled->try{if(enabled){val intent=Intent(context,PythonWorkshopService::class.java);context.startForegroundService(intent)}else context.stopService(Intent(context,PythonWorkshopService::class.java));serviceRunning=enabled}catch(e:Exception){notice=e.message ?: "无法开启后备"}})
        Text("开启后显示常驻通知，可在通知里停止。手机需联网；关屏、系统省电或后台服务时限可能影响及时接手，手机重启后请重新开启。执行仅使用离线Python内存文件系统，不访问相册或电脑目录。")
        }
        }
        if(!settings && selectedId==null) {
        ToolSection("制作新文件","描述目标后编写小程序，由手机执行。") {
        OutlinedTextField(prompt,{prompt=it.take(1600);createId=""},label={Text("让她制作什么？例如绘制正弦曲线并附CSV")},minLines=3,enabled=!busy,modifier=Modifier.fillMaxWidth())
        Text("提交会发送制作要求并调用一次模型，可能产生费用；手机入口每日最多30次。提交时启动手机常驻执行服务。",style=MaterialTheme.typography.bodySmall)
        Button(modifier=Modifier.fillMaxWidth(),enabled=!busy&&prompt.isNotBlank()&&(owner==null||!vm.usesHermes(owner)||(state?.optInt("hermesWorkshopVersion",0) ?: 0)>=1),onClick={try{context.startForegroundService(Intent(context,PythonWorkshopService::class.java))}catch(e:Exception){notice="执行器未启动："+e.javaClass.simpleName;return@Button};if(createId.isBlank())createId=java.util.UUID.randomUUID().toString();call(JSONObject().put("action","create").put("executionTarget","android").put("id",createId).put("prompt",prompt).put("generationBackend",if(owner!=null&&vm.usesHermes(owner))"hermes"else"cloud").put("hermesContext",vm.conversations.firstOrNull {it.id==owner}?.let {workshopHermesContext(it)}.orEmpty())){notice="已创建临时程序任务。编写会调用一次模型，手机入口每日最多30次。";prompt="";createId=""}}){Text("编写并交给执行器")}
        if(owner!=null&&vm.usesHermes(owner))Text("本会话由主电脑Hermes编写程序，电脑离线会保留原编号。服务端工具接口版本：${state?.optInt("hermesWorkshopVersion",0) ?: 0}；v0需先升级本批服务器包，不会悄悄改用云端。")
        ToolExplanation("支持格式与执行限制") {
            Text("支持Python标准库和Pillow，当前不包含matplotlib／pandas。程序最多75秒，最多3份PNG、文本、CSV或Office／PDF文件，总计512KB。QQ使用时点击本页绑定旁的“开启临时Python”，结果会发回原会话。")
            Text("QQ可发 /工具任务、/工具进度、/停止工具；查进度也可以说“刚才那张图好了没”。查询不调用模型、不重做任务。")
        }
        }
        if(chosenOwner!=null)OutlinedButton(modifier=Modifier.fillMaxWidth(),onClick={mobileTools=true}){Text("手机工具与素材 · 数据与批量任务")}
        }
        if(!settings) {
        OutlinedButton(modifier=Modifier.fillMaxWidth(),onClick={settings=true}){Text("执行器与 QQ 权限")}
        Text(if(selectedId==null)"最近任务" else "任务与产物",style=MaterialTheme.typography.titleMedium)
        if(selectedId==null){
            OutlinedTextField(search,{search=it},Modifier.fillMaxWidth(),singleLine=true,label={Text("搜索任务标题或编号")})
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(5.dp)){
                listOf("全部","进行中","需查看","已完成").forEach{label->FilterChip(filter==label,{filter=label},label={Text(label)})}
            }
        }
        val jobs=state?.optJSONArray("jobs")
        if(selectedId!=null)Text("已定位原任务："+selectedId.orEmpty().take(8)+"。刷新和保存不会重做。",style=MaterialTheme.typography.bodySmall)
        val visibleJobs=(0 until (jobs?.length() ?: 0)).map{jobs!!.getJSONObject(it)}.filter {j->
            if(selectedId!=null)j.getString("id")==selectedId else workshopTaskMatches(j,filter,search)
        }
        if(visibleJobs.isEmpty())Text(if(selectedId!=null)"暂未读取到此任务，请刷新核对原编号。" else "暂无符合条件的任务。可修改筛选或创建任务。")
        for(j in visibleJobs){
            if(selectedId==null){
                ToolSection(j.getString("title"),"编号 · "+j.getString("id").take(8)) {
                    Text(workshopJobLabel(j.optString("displayState",j.getString("state"))),style=MaterialTheme.typography.bodyMedium)
                    Text(workshopGenerationLabel(j),style=MaterialTheme.typography.bodySmall)
                    if(mobileTaskRunning(j))TaskActivityBar("正在编写或执行，自动核对原任务…")
                    Text("${j.getJSONArray("files").length()} 份产物",style=MaterialTheme.typography.bodySmall)
                    OutlinedButton(modifier=Modifier.fillMaxWidth(),onClick={selectedId=j.getString("id")}){Text("查看任务与产物")}
                }
                continue
            }
            ToolSection(j.getString("title")) {
                Text(workshopJobLabel(j.optString("displayState",j.getString("state")))+" · "+if(j.optString("worker")=="android")"安卓" else if(j.optString("worker").isNotBlank())"主电脑" else "等待分配")
                Text(workshopGenerationLabel(j),style=MaterialTheme.typography.bodySmall)
                if(mobileTaskRunning(j))TaskActivityBar("正在编写或执行，自动核对原任务…")
                if(j.optString("generationBackend")=="hermes"&&j.optString("hermesJobId").isNotBlank()) {
                    var rawRecord by remember(j.getString("id"),companionSourceKey(config)){mutableStateOf<String?>(null)}
                    TextButton(enabled=!busy,onClick={if(rawRecord!=null)rawRecord=null else call(JSONObject().put("action","hermes-get").put("id",j.getString("hermesJobId")).put("thread",j.getString("hermesThread"))){r->val original=r.getJSONObject("job");require(original.getString("id")==j.getString("hermesJobId"));rawRecord="原生成编号："+original.getString("id")+"\n状态："+original.getString("state")+"\n"+original.optString("detail")+"\n"+original.optString("output")}}){Text(if(rawRecord==null)"查看Hermes编写原记录（只读）"else"收起原记录")}
                    ToolPageBackHandler(rawRecord!=null){rawRecord=null}
                    rawRecord?.let {SelectionContainer {Text(it)}}
                }
                val repair=j.optJSONObject("repair")
                if(j.optString("source")=="phone"&&j.optString("generationBackend")=="hermes"&&j.optString("state")=="failed"&&repair==null&&j.optString("code").isNotBlank())TextButton(enabled=!busy,onClick={repairCandidate=j}){Text("让Hermes修正一次程序（先确认）")}
                if(owner!=null&&vm.usesHermes(owner)&&j.getJSONArray("files").length()>0&&j.optString("displayState",j.getString("state")) in setOf("complete","repaired")) {
                    var reviewId by rememberSaveable(j.getString("id")){mutableStateOf("")}
                    var review by remember(j.getString("id"),companionSourceKey(config)){mutableStateOf("")}
                    TextButton(enabled=!busy&&!vm.busy,onClick={scope.launch {busy=true;try {
                        if(reviewId.isBlank())reviewId=vm.hermesChatStore.pending(owner)?.takeIf {it.optString("phase")=="artifactReview"}?.getString("anchor") ?: java.util.UUID.randomUUID().toString()
                        review=vm.reviewHermesWorkshop(owner,reviewId,j.getString("id"));notice="解释已回到当前手机会话；只依据实际元数据与文本，未看图片画面。"
                    }catch(e:Exception){notice="解释未确认："+e.message+"。原编号保留，未重新制作文件。"}finally{busy=false}}}){Text("发送产物文本给Hermes解释（不执行）")}
                    if(review.isNotBlank())SelectionContainer {Text(review)}
                }
                if(repair!=null){
                    Text("独立修正尝试："+workshopJobLabel(repair.optString("state"))+" · "+repair.optString("reason"))
                    var attempts by remember(j.getString("id")){mutableStateOf<org.json.JSONArray?>(null)}
                    TextButton(enabled=!busy,onClick={call(JSONObject().put("action","attempts").put("id",j.getString("id"))){r->attempts=r.getJSONArray("attempts")}}){Text("查看原程序与修正记录")}
                    ToolPageBackHandler(attempts!=null){attempts=null}
                    attempts?.let{rows->for(a in 0 until rows.length()){val attempt=rows.getJSONObject(a);Text((if(a==0)"原程序" else "一次修正程序")+" · "+workshopJobLabel(attempt.getString("state")));if(attempt.optString("error").isNotBlank())Text(attempt.getString("error"));SelectionContainer{Text(attempt.getString("code"))}}}
                }else if(j.optString("error").isNotBlank()){
                    Text(workshopIssueSummary(j.getString("error")),color=MaterialTheme.colorScheme.error)
                    var showError by rememberSaveable(j.getString("id")){mutableStateOf(false)}
                    TextButton(onClick={showError=!showError}){Text(if(showError)"收起完整错误" else "查看完整错误")}
                    ToolPageBackHandler(showError){showError=false}
                    if(showError)SelectionContainer{Text(j.getString("error"))}
                }
                if(j.optString("state")=="unknown")Text("执行端可能已经执行，尚未确认结果。请先核对原编号；本页不会自动重做。")
                if(j.optString("state")=="queued"&&!serviceRunning)OutlinedButton(onClick={try{
                    context.startForegroundService(Intent(context,PythonWorkshopService::class.java));serviceRunning=true;notice="已申请开启手机执行服务，请观察常驻通知和原任务状态。"
                }catch(e:Exception){notice="手机执行服务未确认开启："+(e.message ?: "系统拒绝")}}){Text("开启手机执行器接收任务")}
                if(chosenOwner!=null && (state?.optInt("crossFileVersion") ?: 0)>=1)TextButton(enabled=!busy,onClick={val source=companionSourceKey(config);call(JSONObject().put("action","continuation-inputs").put("id",j.getString("id"))){r->if(companionSourceKey(vm.cloudConfig)==source)continuation=r}}){Text("带原输入／文本产物继续制作")}
                else if(chosenOwner!=null)Text("继续制作需先升级本批服务器文件接口。",style=MaterialTheme.typography.bodySmall)
                if(workshopDraftFromTitle(j)!=null)TextButton(enabled=!busy,onClick={draftTask=j}){Text("用此标题准备新任务")}

                var codeVisible by remember(j.getString("id")){mutableStateOf(false)}
                TextButton(onClick={codeVisible=!codeVisible}){Text(if(codeVisible)"收起程序" else "查看生成的程序")}
                ToolPageBackHandler(codeVisible){codeVisible=false}
                if(codeVisible)SelectionContainer{Text(j.getString("code"))}
                val files=j.getJSONArray("files")
                for(f in 0 until files.length()){
                    val file=files.getJSONObject(f)
                    Text(file.getString("name")+" · ${file.getInt("size")}字节"+if(j.getString("source")=="qq")" · QQ "+qqDeliveryLabel(file.optString("delivery")) else " · 可保存")
                    SelectionContainer{Text("SHA256："+file.getString("sha256"),style=MaterialTheme.typography.bodySmall)}
                    if(workshopReadableFile(file.getString("name")))WorkshopTextPreview(config,workshopArtifactJob(j,file),file)
                    if(file.optString("mime") in listOf("image/png","image/jpeg"))WorkshopArtifactPreview(config,workshopArtifactJob(j,file),file)
                    TextButton(enabled=!busy,onClick={call(JSONObject().put("action","artifact").put("id",workshopArtifactJob(j,file)).put("idx",file.getInt("idx"))){r->require(validWorkshopName(r.getString("name")));save=r;export.launch(r.getString("name"))}}){Text("保存文件")}
                    TextButton(enabled=!busy,onClick={
                        busy=true
                        scope.launch {
                            try{
                                val response=fileTransferRpc(config,JSONObject().put("action","workshop-import")
                                    .put("job",workshopArtifactJob(j,file)).put("index",file.getInt("idx")).put("sha256",file.getString("sha256")))
                                val remote=TransferFile.read(response.getJSONObject("file"))
                                require(remote.hash==file.getString("sha256"))
                                notice=when(remote.state){
                                    "complete"->"已加入中转库，可在容量与资源查看。"
                                    "checking"->"已送入中转库校验。请在容量与资源刷新查看。"
                                    else->"中转尚未完成，请在容量与资源核对。"
                                }
                            }catch(e:CancellationException){throw e}
                            catch(e:Exception){notice=e.message ?: "中转未确认。"}
                            finally{busy=false}
                        }
                    }){Text("加入文件中转")}
                }
                if(workshopCanStop(j))TextButton(enabled=!busy,onClick={call(JSONObject().put("action","cancel").put("id",j.getString("id")))}){Text("停止本任务")}
            }
        }
        }
    }
}
