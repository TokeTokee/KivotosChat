package com.mrfeng.kivotoschat

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.zIndex
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
private fun StageActorPortrait(person:Conversation?,name:String,mood:String,speaking:Boolean,highResolution:Boolean,modifier:Modifier){
    val context=LocalContext.current
    val revision=StageLibrary.revision
    val preset=remember(person?.stagePreset,person?.name,revision){StageLibrary.bound(context,person)}
    val costume=preset?.outfits?.getOrNull(person?.stageOutfit?:0)?:preset?.outfits?.firstOrNull()
    val file=costume?.moods?.get(mood)?:costume?.moods?.get("calm")
    val imageId=person?.stagePortraits?.get(mood)?:person?.stagePortraits?.get("calm")?.takeIf{file==null}
    val bitmap by produceState<android.graphics.Bitmap?>(null,imageId,file,preset?.folder,revision,highResolution){
        value=withContext(Dispatchers.IO){
            imageId?.let{stickerFile(context,it)}?.takeIf{it.isFile}?.let{BitmapFactory.decodeFile(it.path)} ?: file?.let{runCatching{StageLibrary.image(context,preset?.folder,it,if(highResolution)2560 else 1600)}.getOrNull()}
        }
    }
    val focus by animateFloatAsState(if(speaking)1f else .94f,label="发言焦点")
    val light by animateFloatAsState(if(speaking)1f else .70f,label="发言明暗")
    Box(modifier.semantics{contentDescription=name},contentAlignment=Alignment.TopCenter){
        val image=bitmap
        if(image!=null){
            val sprite=remember(image){image.asImageBitmap()}
            Canvas(Modifier.fillMaxSize().testTag("stage-portrait:"+name)){
                val h=(size.height*1.62f*focus).toInt().coerceAtLeast(1)
                val w=(h.toFloat()*sprite.width/sprite.height).toInt().coerceAtLeast(1)
                val focusX=if(imageId==null)costume?.focusX?:.5f else .5f
                val focusY=if(imageId==null)costume?.focusY?:.18f else .18f
                val left=(size.width*.5f-w*focusX).toInt()
                val top=(size.height*.28f-h*focusY).toInt()
                drawImage(sprite,dstOffset=androidx.compose.ui.unit.IntOffset(left,top),
                    dstSize=androidx.compose.ui.unit.IntSize(w,h),filterQuality=androidx.compose.ui.graphics.FilterQuality.Medium,
                    colorFilter=androidx.compose.ui.graphics.ColorFilter.tint(Color(light,light,light),androidx.compose.ui.graphics.BlendMode.Modulate))
            }
        }else RoleAvatar(name,person?.avatarId.orEmpty(),Modifier.align(Alignment.Center).size(80.dp))
    }
}

@Composable
internal fun StageScenery(frame:StageFrame?,roomName:String,roles:List<Conversation>,roomId:String="",turn:String="",modifier:Modifier=Modifier.fillMaxWidth().aspectRatio(16f/9f),highResolution:Boolean=false,showLocation:Boolean=true,actions:@Composable BoxScope.()->Unit){
    Box(modifier.testTag("stage-surface").clipToBounds().background(Brush.linearGradient(listOf(Color(0xff84adba),Color(0xff28465c),Color(0xff796b71))))) {
        val bg=when(frame?.backdrop){"cafe"->R.drawable.stage_cafe;"library"->R.drawable.stage_library;else->null}
        if(bg!=null)Image(painterResource(bg),null,Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
        val context=LocalContext.current
        val place=frame?.place?:roomName
        val version=StageLibrary.revision
        val media=remember(roomId,place,version){StageLibrary.resolve(context,roomId,place,"background")}
        val bgKey=remember(roomId,place,version){StageLibrary.design(context,roomId,place,"background")}
        val picture by produceState<android.graphics.Bitmap?>(null,media,bgKey,version,highResolution){value=withContext(Dispatchers.IO){runCatching{
            if(bgKey.startsWith("photo:"))stickerFile(context,bgKey.removePrefix("photo:"))?.let{BitmapFactory.decodeFile(it.path)} else media?.let{StageLibrary.image(context,it.folder,it.file,if(highResolution)2560 else 1600)}
        }.getOrNull()}}
        picture?.let{Image(it.asImageBitmap(),null,Modifier.fillMaxSize(),contentScale=ContentScale.Crop)}
        StageSound(remember(roomId,place,version){StageLibrary.resolve(context,roomId,place,"music")},turn,true)
        StageSound(remember(roomId,place,version){StageLibrary.resolve(context,roomId,place,"sound")},turn,false)
        val speaker=frame?.speaker?:roomName
        val cast=frame?.onStage?:listOf(speaker)
        val retained=remember{mutableStateListOf<String>().apply{addAll(cast)}}
        LaunchedEffect(cast){retained.addAll(cast.filterNot{it in retained});kotlinx.coroutines.delay(320);retained.retainAll(cast.toSet())}
        BoxWithConstraints(Modifier.fillMaxSize()){
            val width=maxWidth/cast.size
            val height=maxHeight
            retained.forEach{name->key(name){
                val index=cast.indexOf(name)
                var visible by remember{mutableStateOf(false)}
                LaunchedEffect(index){visible=index>=0}
                val cue=frame?.motion.takeIf{name==speaker}
                val shift=when(cue){"left"->-.06f;"right"->.06f;else->0f}
                val bounce=remember{androidx.compose.animation.core.Animatable(0f)}
                LaunchedEffect(turn,cue){
                    bounce.snapTo(0f)
                    if(cue=="hop" || cue=="nod"){
                        bounce.animateTo(if(cue=="hop")-.035f else .016f,tween(165))
                        bounce.animateTo(0f,tween(200))
                    }
                }
                val x by animateDpAsState(if(index<0)maxWidth else width*(index+shift+if(visible)0f else .12f),tween(300),label="角色走位")
                val opacity by animateFloatAsState(if(visible)1f else 0f,tween(260),label="角色进退场")
                StageActorPortrait(roles.firstOrNull{it.name==name},name,if(name==speaker)frame?.mood?:"calm" else "calm",name==speaker,highResolution,Modifier.zIndex(if(name==speaker)1f else 0f).offset(x=x+(width-maxWidth)/2,y=height*(.025f+bounce.value)).fillMaxSize().alpha(opacity))
            }}
        }
        val shade=remember{androidx.compose.animation.core.Animatable(0f)}
        LaunchedEffect(place,turn.takeIf{frame?.transition=="fade"}){shade.snapTo(if(frame?.transition=="cut")0f else .65f);shade.animateTo(0f,tween(420))}
        Spacer(Modifier.matchParentSize().background(Color.Black.copy(alpha=shade.value)))
        if(showLocation)Surface(Modifier.then(if(highResolution)Modifier.windowInsetsPadding(WindowInsets.displayCutout) else Modifier).padding(start=69.dp,top=6.dp),shape=CircleShape,color=Color(0xdd1b3852)){Text(frame?.place?:roomName,Modifier.padding(horizontal=12.dp,vertical=5.dp),color=Color.White)}
        actions()
    }
}

@Composable
internal fun StageEntry(vm:ChatViewModel,room:Conversation) {
    var open by rememberSaveable(room.id){mutableStateOf(false)}
    TextButton(onClick={open=true}){Text("互动演出",maxLines=1)}
    if(open) key(room.id){StoryStageWindow(vm,room){open=false}}
}

@Composable
private fun StoryStageWindow(vm:ChatViewModel,room:Conversation,close:()->Unit) {
    val scope=rememberCoroutineScope()
    val pageScroll=rememberScrollState()
    var releaseField by remember{mutableIntStateOf(0)}
    val pages=remember(room.messages){room.messages.filter{it.mode=="story" && !it.mine && it.status!="withdrawn" && it.stage!=null}}
    var looking by rememberSaveable{mutableStateOf("")}
    var localFrame by remember(room.id){mutableStateOf<ChatMessage?>(null)}
    val page=localFrame ?: (if(looking.isEmpty())null else pages.find{it.id==looking}) ?: pages.lastOrNull()
    val frame=page?.stage
    val index=if(localFrame!=null)pages.size else if(looking.isEmpty())pages.lastIndex else pages.indexOf(page)
    val past=index>=0 && index<pages.lastIndex
    val live=frame!=null && page.id==room.stageAnchor()
    val short=room.stageStyle=="short"
    val linear=short || room.stageStyle=="linear"
    val handoff=remember(room,vm.conversations,vm.linkedStoryHistory){storyHandoff(room,vm.linkedStoryHistory,vm.conversations)}
    val changedPhone=linear && live && handoff.stale(room.stageRoute,page?.time ?: 0)
    val route=room.stageRoute?.takeIf{!changedPhone && live && frame?.linear==true && it.anchor==page?.id && it.short==short}
    val options=if(live && (if(linear)route?.reactions?.size==2 else frame?.linear==false))frame?.choices.orEmpty() else emptyList()
    val tap=linear && !past && options.isEmpty()
    val preferences=AppPreferences.get(LocalContext.current)
    val reading=preferences.stageReading
    var archiveOpen by rememberSaveable{mutableStateOf(false)}
    var settingsOpen by rememberSaveable{mutableStateOf(false)}
    var logOpen by rememberSaveable{mutableStateOf(false)}
    var auto by remember{mutableStateOf(false)}
    var expanded by rememberSaveable{mutableStateOf(false)}
    var editorSession by remember{mutableIntStateOf(0)}
    var editor by rememberSaveable{mutableStateOf(false)}
    var landing by rememberSaveable{mutableStateOf("")}
    var phase by rememberSaveable(page?.id){mutableStateOf(if(looking.isNotEmpty() && landing.isNotBlank())landing else if(frame?.narration.isNullOrBlank())"line" else "narration")}
    LaunchedEffect(changedPhone){
        if(changedPhone){
            vm.discardStageBuffer()
            auto=false
            if(phase=="choice")phase="line"
        }
    }
    LaunchedEffect(looking){landing=""}
    var quickReply by rememberSaveable{mutableStateOf(false)}
    var quickText by rememberSaveable{mutableStateOf("")}
    var recall by rememberSaveable{mutableStateOf(false)}
    var memoryOwner by rememberSaveable(room.id){mutableStateOf<String?>(null)}
    var artOnly by rememberSaveable(room.id){mutableStateOf(false)}
    val passage=if(phase=="narration")frame?.narration.orEmpty() else frame?.line.orEmpty()
    val interval=if(looking.isNotEmpty())0L else listOf(62L,32L,15L,0L)[reading.reveal]
    var visibleChars by rememberSaveable(page?.id,phase,passage){mutableIntStateOf(if(interval==0L)passage.length else 0)}
    val revealed by remember(interval,page?.id,phase,passage){derivedStateOf{interval==0L || visibleChars>=passage.length}}
    LaunchedEffect(page?.id,phase,passage,interval,recall,quickReply,editor,memoryOwner,artOnly){
        if(interval==0L){visibleChars=passage.length;return@LaunchedEffect}
        if(recall || quickReply || editor || memoryOwner!=null || artOnly)return@LaunchedEffect
        var last=android.os.SystemClock.uptimeMillis()
        while(visibleChars<passage.length){
            kotlinx.coroutines.delay(interval)
            val now=android.os.SystemClock.uptimeMillis()
            val count=((now-last)/interval).coerceAtLeast(1)
            last+=count*interval
            var end=visibleChars
            var steps=count
            while(steps-- > 0 && end<passage.length)end=passage.offsetByCodePoints(end,1)
            if(end>visibleChars)visibleChars=end
        }
    }
    fun openReply(){auto=false;quickText="";quickReply=true}
    val fallback=short && route?.remaining?.size==1 && options.isEmpty() &&
        pages.takeLast(route.total-1).none{it.stage?.choices?.isNotEmpty()==true}
    var changing by remember{mutableStateOf(false)}
    val roles=remember(vm.conversations,room.worldline.id){vm.rolesInWorldline(room.worldline.id).filter{it.members.isEmpty() && it.interaction.kind!="world"}}
    val actor=if(frame==null)room else roles.firstOrNull{it.name==frame.speaker}
    var speech by rememberSaveable{mutableStateOf("")}
    var opening by remember(room.id){mutableStateOf<List<String>?>(null)}
    val onScreen=frame?.onStage ?: listOf(frame?.speaker ?: room.name)
    var note by rememberSaveable{mutableStateOf("")}
    var fileGuide by rememberSaveable(room.id){mutableStateOf(false)}
    var showNote by rememberSaveable{mutableStateOf(false)}
    var looks by rememberSaveable{mutableStateOf(false)}
    val costumes=(frame?.onStage?:listOf(frame?.speaker?:room.name)).mapNotNull{name->roles.firstOrNull{it.name==name}}
    var dressing by rememberSaveable(page?.id){mutableStateOf("")}
    val costume=costumes.firstOrNull{it.id==dressing} ?: actor ?: costumes.firstOrNull()
    var mood by rememberSaveable{mutableStateOf("calm")}
    var menu by remember{mutableStateOf(false)}
    var issue by remember{mutableStateOf("")}
    var fetching by remember{mutableStateOf(false)}
    var control by remember{mutableStateOf<ReplyControl?>(null)}
    var editing by remember{mutableStateOf(false)}
    var target by rememberSaveable{mutableStateOf("")}
    var targetMood by rememberSaveable{mutableStateOf("calm")}
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        if(uri!=null)scope.launch{
            editing=true
            try{vm.stagePortrait(target,targetMood,uri);looks=false}
            catch(e:CancellationException){throw e}
            catch(e:Exception){issue=e.message.orEmpty()}finally{editing=false}
        }
    }
    DisposableEffect(Unit){onDispose{control?.stop();vm.discardStageBuffer()}}
    LaunchedEffect(reading.prefetch){if(reading.prefetch==0)vm.discardStageBuffer()}
    val bufferRoute=route ?: room.stageRoute?.takeIf{localFrame!=null && it.short==short && it.anchor==room.stageAnchor()}
    val warm=bufferRoute!=null && !past && linear && reading.prefetch>0
    val batch=bufferRoute?.batch.orEmpty()
    var warmIssue by remember(batch,reading.prefetch){mutableStateOf("")}
    var inspectBuffer by rememberSaveable{mutableStateOf(false)}
    var firstWait by remember(room.id,room.stageStyle){mutableStateOf("")}
    var crossingWait by remember(room.id,room.stageStyle){mutableStateOf("")}
    suspend fun prepare(action:StageAction){
        warmIssue=""
        try{vm.stageTurn(room.id,room.stageAnchor(),"","",ReplyControl(),true,action)}
        catch(e:CancellationException){throw e}
        catch(e:Exception){warmIssue=e.message ?: "无法开始备稿"}
    }
    LaunchedEffect(warm,batch,short,bufferRoute?.let{it.remaining.size*2<=it.total},reading.minLines,reading.maxLines,reading.flash,reading.narrative){
        if(warm)prepare(StageAction.Prefetch)
    }
    val buffer=when{
        changedPhone->StageBufferInfo("承接资料已更新 · 点台词续写")
        bufferRoute==null || past->null
        !warm->StageBufferInfo("连续备稿已关闭")
        warmIssue.isNotEmpty()->StageBufferInfo("下一批备稿失败",warmIssue)
        else->vm.stageBufferInfo(batch) ?: StageBufferInfo("尚未开始备稿")
    }
    var retryCount by remember(room.id,batch,short,reading.prefetch){mutableIntStateOf(0)}
    var retryNotice by remember { mutableStateOf("") }
    LaunchedEffect(warm,batch,buffer?.issue,changedPhone,short){
        retryNotice=""
        val message=buffer?.issue.orEmpty()
        if(!warm || changedPhone || message.isBlank() || retryCount>=3 ||
            Regex("401|403|密钥|请先配置|请先在|填写快速|已取消|场景已变化").containsMatchIn(message))return@LaunchedEffect
        val wait=listOf(3L,9L,24L)[retryCount]
        retryNotice=" · "+wait+" 秒后重试"
        kotlinx.coroutines.delay(wait*1000)
        retryCount++
        retryNotice=""
        prepare(StageAction.RetryPrefetch)
    }
    val showBufferDetails={inspectBuffer=true}
    if(inspectBuffer && buffer!=null){
        AlertDialog(onDismissRequest={inspectBuffer=false},title={Text(buffer.label)},
            text={Text(listOfNotNull(route?.let{"本段还可读 "+it.remaining.size+" 句。"},firstWait.takeIf{it.isNotBlank()},crossingWait.takeIf{it.isNotBlank()},buffer.timing.takeIf{it.isNotBlank()},buffer.issue.takeIf{it.isNotBlank()},if(changedPhone)"下一句将按当前手机记录重新备稿。" else if(!warm)"可在演出设置开启连续备稿。" else null).joinToString("\n"))},
            confirmButton={if(!changedPhone && warm && (buffer.issue.isNotBlank() || vm.stageBufferInfo(batch)==null))
                TextButton(onClick={inspectBuffer=false;scope.launch{prepare(StageAction.RetryPrefetch)}}){Text("重新备稿")}
                else TextButton(onClick={inspectBuffer=false}){Text("关闭")}},
            dismissButton={if(!changedPhone && warm && (buffer.issue.isNotBlank() || vm.stageBufferInfo(batch)==null))
                TextButton(onClick={inspectBuffer=false}){Text("返回")}})
    }
    fun switchStyle(next:String){
        if(changing || control!=null || next==room.stageStyle)return
        auto=false
        vm.discardStageBuffer()
        changing=true;issue="";looking=""
        scope.launch{
            try{vm.setStageStyle(room.id,next)}
            catch(e:CancellationException){throw e}
            catch(e:Exception){issue=e.message.orEmpty()}
            finally{changing=false}
        }
    }
    fun useAsNote(excerpt:String){
        val combined=listOf(note,excerpt).filter{it.isNotBlank()}.joinToString("\n")
        archiveOpen=false
        auto=false
        looking=""
        editorSession++
        editor=true
        if(combined.length>1000){issue="建议合并后超过 1000 字。请先缩短草稿，再选这条。";return}
        note=combined
        issue=""
    }
    fun play(line:String,action:StageAction=StageAction.Write,custom:Boolean=false){
        if(control!=null || past || changing)return
        if(action!=StageAction.Auto)auto=false
        if(action==StageAction.Write)releaseField++
        val submittingEditor=editorSession.takeIf{editor && action==StageAction.Write}
        val ctl=ReplyControl()
        control=ctl
        fetching=!(route!=null && (route.remaining.isNotEmpty() || buffer?.ready==true) && action in setOf(StageAction.Choice,StageAction.Next,StageAction.Auto))
        issue=""
        val anchor=room.stageAnchor()
        val openingBatch=linear && route==null
        val crossingBatch=linear && route!=null && route.remaining.isEmpty() && action in setOf(StageAction.Next,StageAction.Auto)
        val started=android.os.SystemClock.elapsedRealtime()
        val direction=if(custom || action==StageAction.Next || action==StageAction.Auto || (linear && action==StageAction.Choice))"" else note
        scope.launch{
            try{vm.stageTurn(room.id,anchor,line.trim(),direction.trim(),ctl,linear,action,
                    openingCast=opening.takeIf{short && editor && action==StageAction.Write && !custom},
                    onLocalFrame={localFrame=it})
                val seconds=(android.os.SystemClock.elapsedRealtime()-started)/1000.0
                if(openingBatch){firstWait="首批等待 %.1f 秒".format(seconds);crossingWait=""}
                if(crossingBatch)crossingWait="最近跨批等待 %.1f 秒".format(seconds)
                if(action==StageAction.Write && editor && !custom)opening=null
                if(custom){quickReply=false;quickText=""}else if(action==StageAction.Write || action==StageAction.QuickStart){
                    val unchanged=speech.trim()==line.trim() && note==direction && (!editor || submittingEditor==editorSession)
                    if(unchanged){speech="";note="";showNote=false;if(submittingEditor==editorSession)editor=false}
                    if(!expanded)pageScroll.scrollTo(0)
                }
                looking=""}
            catch(e:CancellationException){if(!ctl.isStopped)throw e}
            catch(e:Exception){auto=false;if(!ctl.isStopped)issue=e.message?:"演出生成失败。"}
            finally{localFrame=null;fetching=false;control=null}
        }
    }
    fun advance(){
        if(!revealed){visibleChars=passage.length;return}
        if(frame!=null && phase=="narration"){phase="line";return}
        if(control!=null || changing)return
        when{
            past->looking=pages[index+1].id
            options.isNotEmpty() || fallback->{auto=false;phase="choice"}
            linear->play("",StageAction.Next)
            frame==null->play("")
        }
    }
    val batchEndsHere=route!=null && route.remaining.isEmpty() && reading.prefetch==0 && options.isEmpty()
    val canAuto=!changedPhone && !artOnly && memoryOwner==null && !quickReply && !recall && !batchEndsHere && linear && !archiveOpen && !editor && !past && live && phase!="choice" && !showNote && !settingsOpen && !looks && !logOpen && speech.isEmpty() && note.isEmpty()
    val lifecycle=LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle){
        val listener=LifecycleEventObserver{_,event->if(event==Lifecycle.Event.ON_PAUSE)auto=false}
        lifecycle.addObserver(listener)
        onDispose{lifecycle.removeObserver(listener)}
    }
    LaunchedEffect(auto,canAuto,page?.id,phase,control,reading.speed,revealed){
        if(!auto || !revealed)return@LaunchedEffect
        if(batchEndsHere){auto=false;return@LaunchedEffect}
        if(!canAuto || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))return@LaunchedEffect
        if(control!=null)return@LaunchedEffect
        val chars=(frame?.line?.length?:0)+(frame?.narration?.length?:0)
        kotlinx.coroutines.delay(stageReadingDelay(chars,reading.speed))
        if(auto){if(phase=="narration")phase="line" else if(options.isNotEmpty() || fallback){phase="choice";auto=false} else play("",StageAction.Auto)}
    }
    Dialog(onDismissRequest={if(artOnly)artOnly=false else if(memoryOwner!=null)memoryOwner=null else if(quickReply)quickReply=false else if(recall)recall=false else if(editor)editor=false else if(archiveOpen)archiveOpen=false else if(expanded)expanded=false else close()},properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=!expanded)){
        val dialogFocus=androidx.compose.ui.platform.LocalFocusManager.current
        val keyboard=androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
        LaunchedEffect(releaseField){if(releaseField>0){dialogFocus.clearFocus(force=true);keyboard?.hide()}}
        StageLandscape(expanded)
        Box(Modifier.fillMaxSize()){
        if(fileGuide&&room.fileAssistantEnabled)WifiAssistantDialog(vm,room=room.id,onGuide={draft->fileGuide=false;showNote=true;useAsNote(draft)}){fileGuide=false}
        if(memoryOwner!=null){
            RoleMemoryReader((listOfNotNull(actor)+costumes).distinctBy{it.id},memoryOwner.orEmpty(),frame?.let { it.place+" "+it.narration+" "+it.line }.orEmpty(),{text->memoryOwner=null;useAsNote(text)},vm.conversations,vm.linkedStoryHistory){memoryOwner=null}
        }else if(recall){
            Surface(Modifier.fillMaxSize()){
                Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing)){
                    Row(verticalAlignment=Alignment.CenterVertically){
                        TextButton(onClick={recall=false}){Text("返回演出")}
                        Text("剧情回顾",style=MaterialTheme.typography.titleMedium)
                    }
                    StageScriptPanel(room,control==null,recent=true){target,part->landing=part;phase=part;looking=target;recall=false;issue=""}
                }
            }
        }else if(editor){
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant).imePadding()
                .windowInsetsPadding(WindowInsets.displayCutout).padding(12.dp),contentAlignment=Alignment.Center){
                Surface(Modifier.widthIn(max=480.dp).fillMaxWidth(),shape=MaterialTheme.shapes.large){
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                        Row(verticalAlignment=Alignment.CenterVertically){
                            Text("用户指导",Modifier.weight(1f),style=MaterialTheme.typography.titleLarge)
                            if(frame!=null)TextButton(onClick={auto=false;editor=false;artOnly=true}){Text("仅看画面")}
                            if(actor!=null)TextButton(onClick={auto=false;memoryOwner=actor.id}){Text("角色记忆")}
                        }
                        Row(verticalAlignment=Alignment.CenterVertically){
                            Text("演出使用 Flash API",Modifier.weight(1f))
                            Switch(checked=short || reading.flash,enabled=!short,onCheckedChange={preferences.updateStageReading(reading.copy(flash=it))})
                        }
                        Text(if(short)"短线性始终使用快速模型。" else "使用已设置的快速任务识别模型。",style=MaterialTheme.typography.bodySmall)
                        if(short)MovieStageReport(vm,room,firstWait,crossingWait)
                        if(short && frame!=null){
                            Text("下一幕留场角色",style=MaterialTheme.typography.labelLarge)
                            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                                val picked=opening ?: onScreen
                                onScreen.forEach{name->
                                    FilterChip(selected=name in picked,enabled=control==null && (name !in picked || picked.size>1),
                                        onClick={opening=if(name in picked)picked-name else (picked+name).distinct()},label={Text(name)})
                                }
                                if(opening!=null)TextButton(onClick={opening=null}){Text("跟随剧情")}
                            }
                        }
                        OutlinedTextField(speech,{if(it.length<=1000)speech=it},Modifier.fillMaxWidth(),label={Text("自己说……")},maxLines=3)
                        if(room.fileAssistantEnabled&&vm.deviceSyncSettings.tier>=2)TextButton(onClick={auto=false;fileGuide=true}){Text("从 Wi-Fi 文件助手取材")}
                        OutlinedTextField(note,{if(it.length<=1000)note=it},Modifier.fillMaxWidth(),label={Text("剧情建议")},maxLines=3)
                        if(issue.isNotBlank())Text(issue,color=MaterialTheme.colorScheme.error)
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End){
                            TextButton(onClick={editor=false}){Text("返回演出")}
                            Button(enabled=control==null && (speech.isNotBlank()||note.isNotBlank()||(short && opening!=null)),onClick={play(speech)}){Text("发送")}
                        }
                    }
                }
            }
        }else Surface(Modifier.fillMaxSize()){
            if(archiveOpen)StageArchiveScreen(room,roles,reading,{id->vm.favoriteStageTurn(room.id,id)},::useAsNote){archiveOpen=false}
            else Column(Modifier.fillMaxSize().imePadding().then(if(expanded)Modifier else Modifier.verticalScroll(pageScroll))) {
                if(!expanded){
                Row(Modifier.fillMaxWidth().padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically){
                    TextButton(onClick=close){Text("返回")}
                    Column(Modifier.weight(1f)){Text(room.worldline.name,style=MaterialTheme.typography.labelSmall);Text("互动演出",style=MaterialTheme.typography.titleMedium)}
                    TextButton(onClick={auto=false;settingsOpen=!settingsOpen;logOpen=false;looks=false}){Text("演出设置")}
                    if(costume!=null)TextButton(onClick={if(!looks)dressing=actor?.id.orEmpty();auto=false;looks=!looks;settingsOpen=false;logOpen=false}){Text("素材库")}
                }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(5.dp)){
                    FilterChip(selected=!linear,onClick={switchStyle("step")},enabled=control==null&&!changing,label={Text("逐幕互动")})
                    FilterChip(selected=short,onClick={switchStyle("short")},enabled=control==null&&!changing,label={Text("短线性")})
                    FilterChip(selected=linear && !short,onClick={switchStyle("linear")},enabled=control==null&&!changing,label={Text("线性剧情")})
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick={auto=false;logOpen=!logOpen;looks=false;settingsOpen=false}){Text("台词回顾")}
                }
                if(short)Text("Flash · 常规目标 8～10 句，快速开场 4～6 句",Modifier.padding(horizontal=16.dp),style=MaterialTheme.typography.labelMedium)
                if(settingsOpen)StageReadingPanel(reading,preferences::updateStageReading,short)
                if(settingsOpen && short)MovieStageReport(vm,room,firstWait,crossingWait)
                if(logOpen)StageScriptPanel(room,control==null){target,part->landing=part;phase=part;looking=target;logOpen=false;auto=false;issue=""}
                if(looks && costume!=null)Row(Modifier.fillMaxWidth().padding(horizontal=10.dp),verticalAlignment=Alignment.CenterVertically){
                    var castMenu by remember{mutableStateOf(false)}
                    Box(Modifier.weight(1f)){
                        if(costumes.size>1)TextButton(onClick={castMenu=true},modifier=Modifier.semantics{contentDescription="选择立绘角色"}){Text(costume.name,maxLines=2)}
                        else Text(costume.name,maxLines=2)
                        DropdownMenu(castMenu,{castMenu=false}){costumes.forEach{person->
                            DropdownMenuItem(text={Text(person.name)},onClick={dressing=person.id;castMenu=false})
                        }}
                    }
                    Box{TextButton(onClick={menu=true}){Text(stageMoods.getValue(mood))}
                        DropdownMenu(menu,{menu=false}){stageMoods.forEach{(key,label)->DropdownMenuItem(text={Text(label)},onClick={mood=key;menu=false})}}}
                    TextButton(enabled=!editing,onClick={target=costume.id;targetMood=mood;picker.launch(arrayOf("image/*"))}){Text("导入图片")}
                    if(mood in costume.stagePortraits)TextButton(enabled=!editing,onClick={scope.launch{editing=true;try{vm.stagePortrait(costume.id,mood,null)}catch(e:Exception){issue=e.message.orEmpty()}finally{editing=false}}}){Text("移除")}
                }
                if(looks && costume!=null)StageLibraryPanel(vm,costume,room,frame?.place?:room.name)
                }
                BoxWithConstraints(if(expanded)Modifier.fillMaxSize().background(Color.Black) else Modifier.fillMaxWidth().aspectRatio(16f/9f),contentAlignment=Alignment.Center){
                
                StageScenery(frame,room.name,roles,room.id,page?.id.orEmpty(),Modifier.fillMaxSize(),highResolution=expanded,showLocation=!artOnly){
                    if(artOnly){
                        Box(Modifier.matchParentSize().clickable(interactionSource=remember{androidx.compose.foundation.interaction.MutableInteractionSource()},
                            indication=null,onClickLabel="返回演出画面"){artOnly=false})
                    }else StageCinemaOverlay(frame,phase,options,(control==null&&!changing) || (frame!=null && (!revealed || phase=="narration")),expanded,reading.size,auto,linear,canAuto,if(fetching)"正在准备下一幕…" else issue,
                        ::advance,{play(it,StageAction.Choice)},{expanded=!expanded},{auto=!auto},{auto=false;archiveOpen=true},{auto=false;dialogFocus.clearFocus(force=true);editorSession++;opening=null;editor=true},
                        visibleEnd={if(interval==0L)passage.length else visibleChars},fullyShown=revealed,
                        latest=if(past){{auto=false;looking="";landing=""}} else null,
                        review={auto=false;recall=true},speak=if(!past && control==null && !changing) ::openReply else null,
                        fallback=fallback,continueWithoutReply={play("",StageAction.Next)})
                }
                if(expanded && buffer!=null && !editor && !artOnly)Surface(
                    modifier=Modifier.align(Alignment.TopEnd).windowInsetsPadding(WindowInsets.displayCutout).padding(end=8.dp,top=48.dp),
                    shape=RoundedCornerShape(6.dp),color=Color(0xda18334a)){
                    Text(buffer.label+retryNotice+if(buffer.issue.isNotEmpty())" · 查看" else "",Modifier.clickable(onClick=showBufferDetails).padding(horizontal=9.dp,vertical=5.dp),
                        color=Color.White,style=MaterialTheme.typography.labelSmall)
                }
                }
                if(!expanded && !artOnly)
                Column(Modifier.fillMaxWidth().padding(horizontal=18.dp,vertical=10.dp),verticalArrangement=Arrangement.spacedBy(7.dp)){
                    Row(verticalAlignment=Alignment.CenterVertically){
                        Text(frame?.speaker?:room.name,Modifier.weight(1f),style=MaterialTheme.typography.titleMedium,color=MaterialTheme.colorScheme.primary)
                        if(pages.isNotEmpty()){
                            TextButton(enabled=index>0&&control==null,onClick={looking=pages[index-1].id}){Text("上一幕")}
                            Text("${index+1} / ${pages.size}",style=MaterialTheme.typography.labelSmall)
                            TextButton(enabled=past&&control==null,onClick={looking=pages[index+1].id}){Text("下一幕")}
                        }
                    }
                    if(buffer!=null)Text(buffer.label+retryNotice+if(buffer.issue.isNotEmpty())" · 查看" else "",
                        Modifier.clickable(onClick=showBufferDetails).padding(vertical=4.dp),style=MaterialTheme.typography.labelMedium,
                        color=if(buffer.issue.isEmpty())MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                    HorizontalDivider()
                    if(past) TextButton(onClick={looking=""}){Text("回到最新一幕")}
                    else{
                        if(linear)Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                            if(route!=null)Text("本段 ${route.total-route.remaining.size} / ${route.total}",style=MaterialTheme.typography.labelSmall)
                            Spacer(Modifier.weight(1f))
                            if(linear)TextButton(enabled=canAuto||auto,onClick={auto=!auto}){Text(if(auto)"暂停阅读" else "自动阅读")}
                            if(tap && route==null)TextButton(enabled=control==null&&!changing,onClick={play("",StageAction.QuickStart)}){Text("快速开场")}
                            if(tap)TextButton(enabled=control==null&&!changing,onClick={if(short && route==null)play("",StageAction.Next) else advance()}){
                                Text(if(route==null)"开始新段" else if(route.remaining.isEmpty())"续写下一段" else "下一句")
                            }
                        }
                        OutlinedTextField(speech,{if(it.length<=1000)speech=it},Modifier.fillMaxWidth().onFocusChanged{if(it.isFocused)auto=false},placeholder={Text("自己说……")},maxLines=4,
                            trailingIcon={TextButton(enabled=control==null&&speech.isNotBlank(),onClick={play(speech)}){Text("发送")}})
                        Row(verticalAlignment=Alignment.CenterVertically){
                            TextButton(onClick={showNote=!showNote}){Text(if(note.isBlank())"剧情建议" else "已写剧情建议")}
                            if((!linear && options.isEmpty()) || note.isNotBlank())TextButton(enabled=control==null,onClick={play("")}){Text(if(note.isNotBlank())"按建议推进" else if(frame==null)"开始演出" else "承接最新剧情")}
                            if(control!=null)TextButton(onClick={control?.stop()}){Text("停止")}
                        }
                        if(showNote){
                            var rosterOpen by remember{mutableStateOf(false)}
                            val guests=vm.rolesInWorldline(room.worldline.id).filter{it.id!=room.id && it.members.isEmpty() && it.interaction.kind!="world"}
                            if(guests.isNotEmpty())Box{
                                TextButton(onClick={rosterOpen=true}){Text("建议谁到场…")}
                                DropdownMenu(rosterOpen,{rosterOpen=false},modifier=Modifier.heightIn(max=280.dp)){
                                    guests.forEach{guest->DropdownMenuItem(text={Text(guest.name)},onClick={note=(note+" 让"+guest.name+"适时到场。").trim().take(1000);rosterOpen=false})}
                                }
                            }
                        }
                        if(showNote && room.fileAssistantEnabled && vm.deviceSyncSettings.tier>=2)TextButton(onClick={auto=false;fileGuide=true}){Text("从 Wi-Fi 文件助手取材")}
                        if(showNote)OutlinedTextField(note,{if(it.length<=1000)note=it},Modifier.fillMaxWidth(),label={Text("幕后剧情建议")},placeholder={Text("例如让优香稍后到场")},maxLines=4)
                    }
                    if(fetching)Text("正在准备下一幕…",style=MaterialTheme.typography.bodySmall)
                    page?.storyRecord?.takeIf{it.state=="proposed"}?.let{record->
                        var review by remember(page.id){mutableStateOf(false)}
                        TextButton(onClick={auto=false;review=true}){Text("本幕有待确认的变化 · 查看")}
                        if(review && record.isRelationshipOnly())RelationshipUpdateReview(vm,room.id,page.id,record){review=false}
                        else if(review){
                            val revision=vm.storyReviewRevision(room.worldline.id)
                            val snapshot=remember(page.id){revision}
                            AlertDialog(onDismissRequest={review=false},title={Text("核对演出事件")},text={Text(listOf(record.fact,record.evidence,record.relation?.label.orEmpty(),record.moves.joinToString("、"){it.evidence}).filter{it.isNotBlank()}.distinct().joinToString("\n"))},confirmButton={TextButton(enabled=snapshot==revision,onClick={vm.resolveStoryRecord(room.id,page.id,record,true,snapshot){review=false;issue=it.orEmpty()}}){Text("确认保存")}},dismissButton={TextButton(onClick={review=false}){Text("稍后")}})
                        }
                    }
                    if(issue.isNotBlank()){
                        Text(issue,color=MaterialTheme.colorScheme.error)
                        if(listOf("严格","场景","入场","转场").any{it in issue})TextButton(onClick=close){Text("返回剧情处理转场")}
                    }
                }
            }
        }
        if(quickReply){
            Box(Modifier.fillMaxSize().background(Color(0x9918293b)).clickable(interactionSource=remember{androidx.compose.foundation.interaction.MutableInteractionSource()},indication=null){if(control==null)quickReply=false}.imePadding().windowInsetsPadding(WindowInsets.displayCutout).padding(16.dp),contentAlignment=Alignment.Center){
                Surface(Modifier.widthIn(max=480.dp).fillMaxWidth(),shape=RoundedCornerShape(8.dp)){
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(14.dp)){
                        val focus=remember{androidx.compose.ui.focus.FocusRequester()}
                        OutlinedTextField(quickText,{if(it.length<=1000)quickText=it},Modifier.fillMaxWidth().focusRequester(focus),
                            label={Text("我的台词")},placeholder={Text("自己说……")},maxLines=4)
                        LaunchedEffect(Unit){focus.requestFocus();keyboard?.show()}
                        if(issue.isNotBlank())Text(issue,color=MaterialTheme.colorScheme.error)
                        Row(Modifier.align(Alignment.End)){
                            TextButton(enabled=control==null,onClick={quickReply=false}){Text("取消")}
                            Button(enabled=control==null && quickText.isNotBlank(),onClick={play(quickText,custom=true)}){Text("发送")}
                        }
                    }
                }
            }
        }
        }
    }
}


@Composable
private fun MovieStageReport(vm:ChatViewModel,room:Conversation,firstWait:String,crossingWait:String){
    val recent=vm.stageSamples.filter{it.owner==room.id && it.world==room.worldline.id}.take(12)
    StageReportPanel(stageReport(recent,listOf(firstWait,crossingWait)))
}
