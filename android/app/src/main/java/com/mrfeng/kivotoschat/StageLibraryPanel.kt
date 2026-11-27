package com.mrfeng.kivotoschat

import android.media.MediaPlayer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable private fun LibraryMenu(label:String,value:String,choices:List<Pair<String,String>>,change:(String)->Unit){
    var open by remember{mutableStateOf(false)}
    Box{TextButton(onClick={open=true}){Text(label+" · "+(choices.find{it.first==value}?.second?:"请选择"))}
        if(choices.size<=24) DropdownMenu(open,{open=false}){choices.forEach{(id,name)->DropdownMenuItem(text={Text(name)},onClick={open=false;change(id)})}}
        else if(open){var query by remember{mutableStateOf("")}
            val results=remember(choices,query){choices.filter{it.second.contains(query,true)}}
            AlertDialog(onDismissRequest={open=false},title={Text(label)},text={Column{
                OutlinedTextField(query,{query=it},singleLine=true,modifier=Modifier.fillMaxWidth(),label={Text("搜索")})
                androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max=350.dp)){items(results.size){i->TextButton(onClick={open=false;change(results[i].first)},modifier=Modifier.fillMaxWidth()){Text(results[i].second)}}}
            }},confirmButton={TextButton(onClick={open=false}){Text("关闭")}})
        }}
}

@Composable internal fun StageLibraryPanel(vm:ChatViewModel,actor:Conversation,room:Conversation,place:String){
    val c=LocalContext.current
    val scope=rememberCoroutineScope()
    val version=StageLibrary.revision
    val packs=remember(version){StageLibrary.packs(c)}
    val people=remember(packs){packs.flatMap{it.people}}
    var key by remember(actor.id,actor.stagePreset){mutableStateOf(actor.stagePreset)}
    var suit by remember(actor.id,actor.stageOutfit){mutableIntStateOf(actor.stageOutfit)}
    var mood by remember{mutableStateOf("calm")}
    val selected=StageLibrary.bound(c,actor.copy(stagePreset=key))
    val file=selected?.outfits?.getOrNull(suit)?.moods?.let{it[mood]?:it["calm"]}
    val preview by produceState<android.graphics.Bitmap?>(null,selected,file,version){value=withContext(Dispatchers.IO){file?.let{runCatching{StageLibrary.image(c,selected?.folder,it)}.getOrNull()}}}
    var imported by remember{mutableStateOf<StagePack?>(null)}
    var working by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf("")}
    val packPicker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->if(uri!=null)scope.launch{
        working=true;try{imported=withContext(Dispatchers.IO){StageLibrary.inspect(c,uri)}}catch(e:Exception){error=e.message.orEmpty()}finally{working=false}
    }}
    val photoPicker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->if(uri!=null)scope.launch{
        try{val id=withContext(Dispatchers.IO){StickerStore(c).add(uri,"演出背景",register=false).id}
            StageLibrary.select(c,room.id,place,"background","photo:"+id)
        }catch(e:Exception){error=e.message.orEmpty()}
    }}
    val pack=imported
    DisposableEffect(pack){onDispose{pack?.folder?.deleteRecursively()}}
    if(pack!=null){
        val thumb=pack.people.firstOrNull()?.outfits?.firstOrNull()?.moods?.get("calm")
        val image by produceState<android.graphics.Bitmap?>(null,pack){value=withContext(Dispatchers.IO){thumb?.let{runCatching{StageLibrary.image(c,pack.folder,it)}.getOrNull()}}}
        AlertDialog(onDismissRequest={if(!working)imported=null},title={Text(pack.title)},text={Column{
            image?.let{Image(it.asImageBitmap(),null,Modifier.height(100.dp))}
            Text("${pack.people.size} 个角色 · ${pack.shared.size} 项通用素材")
            if(packs.any{it.id==pack.id})Text("将更新本机同一素材包，角色绑定沿用。")
        }},confirmButton={TextButton(enabled=!working,onClick={scope.launch{working=true;try{withContext(Dispatchers.IO){StageLibrary.install(c,pack)};imported=null}catch(e:Exception){error=e.message.orEmpty();imported=null}finally{working=false}}}){Text("确认导入")}},
            dismissButton={TextButton(enabled=!working,onClick={imported=null}){Text("取消")}})
    }
    Surface(Modifier.fillMaxWidth().padding(10.dp),shape=MaterialTheme.shapes.medium,color=MaterialTheme.colorScheme.surfaceContainerLow){
        Column(Modifier.padding(10.dp)){
            Row{Text("演出素材库",Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
                TextButton(enabled=!working,onClick={packPicker.launch(arrayOf("application/zip","application/x-zip-compressed","application/octet-stream"))}){Text("导入素材包")}}
            Row{preview?.let{Image(it.asImageBitmap(),selected?.name,Modifier.size(74.dp))}
                Column{LibraryMenu(actor.name,key,listOf("" to "按角色名匹配","-" to "解除绑定")+people.map{it.key to it.name}){key=it;suit=0}
                    selected?.let{v->LibraryMenu("造型",suit.toString(),v.outfits.mapIndexed{i,o->i.toString() to o.name}){suit=it.toInt()}}}}
            Row{LibraryMenu("预览表情",mood,stageMoods.toList()){mood=it}
                TextButton(enabled=!working,onClick={scope.launch{working=true;try{vm.bindStagePreset(actor.id,key,suit)}catch(e:Exception){error=e.message.orEmpty()}finally{working=false}}}){Text("应用到角色")}}
            HorizontalDivider()
            Text("通用素材 · "+place,style=MaterialTheme.typography.labelLarge)
            for((kind,title) in listOf("background" to "地点背景","music" to "背景音乐","sound" to "换幕音效")){
                val current=StageLibrary.design(c,room.id,place,kind)
                val choices=listOf("" to if(kind=="background")"跟随地点" else "关闭")+
                    listOfNotNull((current to "自定义图片").takeIf{current.startsWith("photo:")})+
                    packs.flatMap{it.shared}.filter{it.kind==kind}.map{it.key to it.name}
                LibraryMenu(title,current,choices){StageLibrary.select(c,room.id,place,kind,it)}
            }
            TextButton(onClick={photoPicker.launch(arrayOf("image/*"))}){Text("为此地点选择图片")}
            if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
        }
    }
}

@Composable internal fun StageSound(media:StageMedia?,turn:String,loop:Boolean){
    val c=LocalContext.current
    val lifecycle=LocalLifecycleOwner.current.lifecycle
    var active by remember(lifecycle){mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))}
    DisposableEffect(lifecycle){
        val observer=LifecycleEventObserver{_,_->active=lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)}
        lifecycle.addObserver(observer);onDispose{lifecycle.removeObserver(observer)}
    }
    var previous by remember{mutableStateOf(turn)}
    DisposableEffect(media,if(loop)"" else turn,active){
        val changed=turn!=previous
        previous=turn
        val player=if(media!=null && active && (loop || changed))MediaPlayer() else null
        if(player!=null && media!=null)runCatching{
            if(media.folder==null)c.assets.openFd("stage-library/"+media.file).use{player.setDataSource(it.fileDescriptor,it.startOffset,it.length)}
            else player.setDataSource(java.io.File(media.folder,media.file).path)
            player.isLooping=loop
            player.setVolume(if(loop).32f else .55f,if(loop).32f else .55f)
            player.setOnPreparedListener{it.start()};player.prepareAsync()
        }
        onDispose{player?.setOnPreparedListener(null);player?.release()}
    }
}
