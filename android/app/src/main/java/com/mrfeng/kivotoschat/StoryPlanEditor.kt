package com.mrfeng.kivotoschat

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StoryPlanEditor(vm:ChatViewModel,room:Conversation,message:ChatMessage,close:()->Unit){
    val version=remember{memorySourceVersion(message.text)}
    val saved=message.planMark
    val initial=remember{planTracks(listOf(room),room.worldline.id,null).asSequence().flatMap{it.steps.asSequence()}.firstOrNull{it.message.id==message.id}?.mark ?: saved}
    val rooms=vm.rolesInWorldline(room.worldline.id)
    val tracks=remember(rooms){planTracks(rooms,room.worldline.id,null)}
    var thread by remember{mutableStateOf(initial?.thread.orEmpty())}
    var title by remember{mutableStateOf(initial?.title.orEmpty())}
    var state by remember{mutableStateOf(initial?.state ?: "proposed")}
    var quote by remember{mutableStateOf(initial?.quote?.takeIf{it in message.text} ?: (message.stage?.event?.quote ?: message.stage?.line ?: message.text).take(200))}
    var told by remember{mutableStateOf(saved?.told.orEmpty())}
    var choose by remember{mutableStateOf(false)}
    var chooseState by remember{mutableStateOf(false)}
    var audience by remember{mutableStateOf(false)}
    var search by remember{mutableStateOf("")}
    var saving by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf("")}
    val scope=rememberCoroutineScope()
    fun save(remove:Boolean){
        if(saving)return
        saving=true
        scope.launch{
            try{
                val mark=if(remove)null else PlanMark(thread.ifEmpty{UUID.randomUUID().toString()},title.trim(),state,quote.trim(),version,told)
                vm.markStoryPlan(room.id,message.id,mark,version,saved);close()
            }catch(e:kotlinx.coroutines.CancellationException){throw e}
            catch(e:Exception){error=e.message ?: "保存失败，请重试。"}
            finally{saving=false}
        }
    }
    BackHandler { if(!saving)close() }
    Scaffold(
        topBar={TopAppBar(
            title={Text("记录约定进展")},
            navigationIcon={TextButton(enabled=!saving,onClick=close){Text("返回")}},
            actions={TextButton(enabled=!saving && title.isNotBlank() && quote.isNotBlank() && quote.trim() in message.text,
                onClick={save(false)}){Text("保存")}}
        )}
    ){insets->
        Column(Modifier.fillMaxSize().padding(insets).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement=Arrangement.spacedBy(8.dp)){
            if(tracks.isNotEmpty()){
                OutlinedTextField(search,{search=it},label={Text("查找已有约定")},singleLine=true,modifier=Modifier.fillMaxWidth())
                Box{OutlinedButton(onClick={choose=true}){Text(if(thread.isEmpty())"归入约定 · 新建约定" else "归入约定 · "+title)}
                    DropdownMenu(expanded=choose,onDismissRequest={choose=false}){
                        DropdownMenuItem(text={Text("新建约定")},onClick={thread="";title="";choose=false})
                        tracks.filter{it.last.mark.title.contains(search.trim(),true)}.forEach{t->
                            DropdownMenuItem(text={Text(t.last.mark.title+" · "+t.last.room.name+" · "+planLabels[t.last.mark.state])},onClick={thread=t.id;title=t.last.mark.title;choose=false})
                        }
                    }}
            }
            OutlinedTextField(title,{title=it.take(60)},label={Text("约定名称")},singleLine=true,modifier=Modifier.fillMaxWidth())
            Box{OutlinedButton(onClick={chooseState=true}){Text("这条原话代表 · "+planLabels[state])}
                DropdownMenu(expanded=chooseState,onDismissRequest={chooseState=false}){
                    planLabels.forEach{(key,label)->DropdownMenuItem(text={Text(label)},onClick={state=key;chooseState=false})}
                }}
            OutlinedTextField(quote,{quote=it.take(200)},label={Text("引用原话")},modifier=Modifier.fillMaxWidth())
            TextButton(onClick={audience=!audience}){Text("额外告知角色 · "+told.size)}
            if(audience)rooms.filter{relationshipRole(it) && (message.stage!=null || it.id!=room.id)}.forEach{actor->
                FilterChip(selected=actor.id in told,onClick={told=if(actor.id in told)told-actor.id else told+actor.id},label={Text(actor.name)})
            }
            if(saved!=null)TextButton(enabled=!saving,onClick={save(true)}){Text("移除此条标记")}
            if(error.isNotEmpty())Text(error,color=MaterialTheme.colorScheme.error)
        }
    }
}
