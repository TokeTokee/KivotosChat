package com.mrfeng.kivotoschat

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.*
import java.io.File

@Composable
internal fun StageArchiveScreen(room:Conversation,roles:List<Conversation>,reading:StageReading,
    favorite:suspend (String)->Unit,useAsNote:(String)->Unit,close:()->Unit){
    val rows=remember(room.messages){archiveTurns(room.messages)}
    val recap=remember(rows){playedScenes(rows)}
    var showRecap by rememberSaveable(room.id){mutableStateOf(false)}
    val byId=remember(rows){rows.associateBy{it.id}}
    var query by rememberSaveable(room.worldline.id,room.id){mutableStateOf("")}
    var stars by rememberSaveable(room.worldline.id,room.id){mutableStateOf(false)}
    val filtered=remember(rows,query,stars){filterArchive(rows,query,stars)}
    val scenes=remember(filtered){filtered.groupBy{it.scene}.entries.toList()}
    var playlist by remember{mutableStateOf(emptyList<String>())}
    var selected by remember{mutableStateOf("")}
    val playing=remember(playlist,byId){playlist.mapNotNull(byId::get)}
    val index=playing.indexOfFirst{it.id==selected}
    val current=playing.getOrNull(index)
    var auto by remember{mutableStateOf(false)}
    var saving by remember{mutableStateOf(false)}
    var status by remember{mutableStateOf("")}
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var exportFile by rememberSaveable{mutableStateOf("")}
    val exporter=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")){uri->
        val name=exportFile
        exportFile=""
        if(name.matches(Regex("stage-script-[a-zA-Z0-9-]+[.]md")))scope.launch{
            val file=File(context.cacheDir,name)
            try{if(uri!=null){
                withContext(Dispatchers.IO){file.inputStream().use{input->checkNotNull(context.contentResolver.openOutputStream(uri,"wt")).use{input.copyTo(it)}}}
                status="已导出剧本"
            }}catch(e:CancellationException){throw e}catch(_:Exception){status="导出失败，请重新选择位置"}
            finally{file.delete();saving=false}
        }
    }
    fun export(){
        if(saving || exportFile.isNotEmpty() || filtered.isEmpty())return
        saving=true
        val snapshot=filtered
        scope.launch{
            var file:File?=null
            try{
                val name="stage-script-"+java.util.UUID.randomUUID()+".md"
                file=File(context.cacheDir,name)
                withContext(Dispatchers.IO){file.bufferedWriter().use{writeStageScript(it,room.worldline.name,room.name,snapshot)}}
                exportFile=name
                exporter.launch("演出剧本.md")
            }catch(e:Exception){file?.delete();exportFile="";saving=false;if(e is CancellationException)throw e;status="无法导出剧本"}
        }
    }
    fun start(turns:List<ArchiveTurn>,at:String=turns.first().id){playlist=turns.map{it.id};selected=at;auto=false;status=""}
    fun back(){if(selected.isNotEmpty()){auto=false;selected="";playlist=emptyList();status=""}else close()}
    BackHandler{back()}
    val lifecycle=LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle){
        val observer=LifecycleEventObserver{_,event->if(event==Lifecycle.Event.ON_PAUSE)auto=false}
        lifecycle.addObserver(observer);onDispose{lifecycle.removeObserver(observer)}
    }
    LaunchedEffect(current?.id,auto,playing,reading.speed){
        if(!auto)return@LaunchedEffect
        if(current==null || index>=playing.lastIndex || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)){auto=false;return@LaunchedEffect}
        delay(stageReadingDelay(current.frame.line.length+current.frame.narration.length+(current.answer?.length?:0),reading.speed))
        selected=playing[index+1].id
    }
    Column(Modifier.fillMaxSize().padding(12.dp)){
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            TextButton(onClick={back()}){Text(if(selected.isEmpty())"返回演出" else "返回目录")}
            Text("场记",Modifier.weight(1f),style=MaterialTheme.typography.titleLarge)
            if(current!=null)TextButton(enabled=!saving,onClick={
                saving=true;scope.launch{try{favorite(current.id)}catch(e:CancellationException){throw e}catch(e:Exception){status=e.message.orEmpty()}finally{saving=false}}
            }){Text(if(current.favorite)"取消收藏" else "收藏此幕")}
        }
        if(current!=null){
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
                StageScenery(current.frame,room.name,roles,room.id,current.id){}
                Text("第 "+current.scene+" 场 · "+(index+1)+" / "+playing.size,style=MaterialTheme.typography.labelMedium)
                current.answer?.let{Text("我　"+it,color=MaterialTheme.colorScheme.primary)}
                Text(current.frame.narration,style=MaterialTheme.typography.bodyMedium.copy(fontSize=(13+reading.size*2).sp))
                Text(current.frame.speaker,style=MaterialTheme.typography.titleMedium)
                Text(current.frame.line,style=MaterialTheme.typography.bodyLarge.copy(fontSize=(16+reading.size*2).sp,lineHeight=(25+reading.size*2).sp))
                FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){TextButton(enabled=index>0,onClick={auto=false;selected=playing[index-1].id}){Text("上一幕")}
                    TextButton(enabled=index<playing.lastIndex,onClick={auto=!auto}){Text(if(auto)"暂停回放" else "自动回放")}
                    TextButton(enabled=index<playing.lastIndex,onClick={auto=false;selected=playing[index+1].id}){Text("下一幕")}
                }
                TextButton(onClick={
                    auto=false
                    useAsNote(current.directorExcerpt())
                }){Text("带入剧情建议")}
                if(index==playing.lastIndex)Text("回放结束",style=MaterialTheme.typography.labelMedium)
            }
        }else{
            LaunchedEffect(selected){if(selected.isNotEmpty()){playlist=emptyList();selected="";auto=false}}
            OutlinedTextField(query,{query=it},Modifier.fillMaxWidth(),singleLine=true,placeholder={Text("搜索地点、角色或原话")})
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                FilterChip(stars,{stars=!stars},label={Text("仅收藏")})
                Spacer(Modifier.weight(1f))
                TextButton(enabled=filtered.isNotEmpty(),onClick={start(filtered)}){Text("顺序回放")}
                TextButton(enabled=filtered.isNotEmpty()&&!saving&&exportFile.isEmpty(),onClick={export()}){Text("导出剧本")}
            }
            if(scenes.isEmpty())Text(if(rows.isEmpty())"演过的片段会出现在这里。" else "没有匹配的片段。",Modifier.padding(12.dp))
            LazyColumn(Modifier.weight(1f)){
                if(query.isBlank() && recap.isNotEmpty()) item {
                    TextButton(onClick={showRecap=!showRecap}){Text(if(showRecap)"收起前情提要" else "前情提要")}
                    if(showRecap) recap.forEach { scene ->
                        OutlinedCard(onClick={start(rows.filter{it.scene==scene.number})},modifier=Modifier.fillMaxWidth().padding(vertical=3.dp)) {
                            Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                                Text("第 "+scene.number+" 场 · "+scene.place,style=MaterialTheme.typography.titleSmall)
                                Text("画面中 "+scene.cast.joinToString("、"),style=MaterialTheme.typography.bodySmall)
                                scene.answer?.let { Text("我　"+it) }
                                Text(scene.speaker+"　"+scene.line)
                            }
                        }
                    }
                }
                if(query.isNotBlank()){
                    item { Text("匹配 "+filtered.size+" 幕",style=MaterialTheme.typography.labelMedium) }
                    items(filtered,key={it.id}){turn->
                        val hit=remember(turn,query){archiveMatch(turn,query)} ?: return@items
                        OutlinedCard(onClick={start(rows,turn.id)},modifier=Modifier.fillMaxWidth().padding(vertical=3.dp)){
                            Column(Modifier.padding(12.dp)){
                                Text("第 "+turn.scene+" 场 · "+turn.frame.place,style=MaterialTheme.typography.labelSmall)
                                Text(hit.source+"　"+hit.excerpt,style=MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }else items(scenes,key={it.key}){(number,turns)->
                    val cast=remember(turns){turns.flatMap{it.cast}.distinct().joinToString("、")}
                    Card(onClick={start(turns)},modifier=Modifier.fillMaxWidth().padding(vertical=3.dp)){
                        Column(Modifier.padding(14.dp)){
                            Text("第 "+number+" 场 · "+turns.first().frame.place,style=MaterialTheme.typography.titleMedium)
                            Text("${turns.size} 幕 · $cast",maxLines=2,style=MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
        if(status.isNotBlank())Text(status,style=MaterialTheme.typography.bodySmall)
    }
}
