package com.mrfeng.kivotoschat
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import java.util.UUID
import org.json.JSONObject

internal const val TRANSFER_ID="kivotos-file-transfer-assistant"
private data class TransferBubble(val id:String,val time:Long,val text:String,val card:JSONObject?=null)
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable internal fun TransferPage(vm:ChatViewModel,close:()->Unit){
    val c=LocalContext.current
    var draft by rememberSaveable{mutableStateOf("")}
    var clearing by remember{mutableStateOf(false)}
    var exportId by rememberSaveable{mutableStateOf("")}
    LaunchedEffect(vm.deviceSyncSettings){vm.loadDeviceSyncHistory()}
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()){uris->if(uris.isNotEmpty())vm.shareDeviceFiles(uris,true,TRANSFER_ID,"dialogue")}
    val saver=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")){uri->if(uri!=null&&exportId.isNotEmpty())vm.exportDeviceFile(exportId,uri)}
    val cards=vm.deviceFiles.filter{it.optString("room")==TRANSFER_ID&&!it.optBoolean("removed")}
    val shared=DeviceContinuity.shared
    val rows=remember(shared){transferMessages(shared)}
    if(clearing)AlertDialog(onDismissRequest={clearing=false},title={Text("清空传输记录？")},dismissButton={TextButton({clearing=false}){Text("取消")}},confirmButton={TextButton({
        DeviceContinuity.save(c,DeviceContinuity.shared+rows.mapValues{it.value.put("cleared",true).put("text","").toString()})
        vm.clearTransferCards(cards.map{it.getString("id")});clearing=false;vm.requestDeviceSync()
    }){Text("确认清空")}})
    BackHandler(onBack=close)
    val timeline=(rows.values.map{TransferBubble(it.getString("id"),it.getLong("at"),it.getString("text"))}+
        cards.map{TransferBubble(it.getString("id"),it.optLong("created"),it.optString("name"),it)}).sortedWith(compareBy({it.time},{it.id}))
    val scroll=rememberLazyListState()
    LaunchedEffect(timeline.lastOrNull()?.id){if(timeline.isNotEmpty())scroll.scrollToItem(timeline.lastIndex)}
    Scaffold(topBar={TopAppBar(title={Text("文件传输助手")},navigationIcon={AppIconButton(UiGlyph.Back,"返回",onClick=close)},
        actions={AppIconButton(UiGlyph.DeleteFloor,"清空传输记录",onClick={clearing=true})})},
        bottomBar={Surface(tonalElevation=2.dp){Row(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(8.dp),verticalAlignment=Alignment.CenterVertically){
            AppIconButton(UiGlyph.Paperclip,"选择文件或图片",enabled=!vm.deviceFileWorking,onClick={picker.launch(arrayOf("*/*"))})
            OutlinedTextField(draft,{draft=it.take(32000)},Modifier.weight(1f),placeholder={Text("发消息…")},maxLines=4)
            FilledIconButton(modifier=Modifier.semantics{contentDescription="发送"},enabled=draft.isNotBlank(),onClick={val id=UUID.randomUUID().toString()
                DeviceContinuity.save(c,DeviceContinuity.shared+("transfer/base/"+id to JSONObject().put("id",id).put("text",draft.trim()).put("at",System.currentTimeMillis()).toString()))
                draft="";vm.requestDeviceSync()
            }){AppGlyph(UiGlyph.Send)}
        }}}){pad->
        LazyColumn(Modifier.fillMaxSize().padding(pad),state=scroll,contentPadding=PaddingValues(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
            if(vm.deviceSyncStatus.isNotBlank())item(key="transfer-status"){
                Text(vm.deviceSyncStatus,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if(timeline.isEmpty())item{Text("发一条消息，或选择要传到另一端的文件。",color=MaterialTheme.colorScheme.onSurfaceVariant)}
            items(timeline,key={it.id}){row->Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.End){
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    Text(DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT).format(Date(row.time))+" · "+vm.userProfile.visibleId,style=MaterialTheme.typography.labelSmall)
                    RoleAvatar(vm.userProfile.visibleId,vm.userProfile.avatarId,Modifier.size(28.dp))
                }
                Surface(shape=MaterialTheme.shapes.medium,color=MaterialTheme.colorScheme.primaryContainer){
                    Column(Modifier.widthIn(max=310.dp).padding(12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
                        SelectionContainer{Text(row.text)}
                        row.card?.let{f->
                            val ready=f.optBoolean("ready")
                            val waiting=f.optString("wanted").isNotEmpty()
                            val paused=f.optBoolean("paused")
                            val size=f.optLong("size")
                            Text((if(f.optString("owner")=="android")"手机" else "电脑")+" · "+deviceSize(size)+" · "+when{ready->"本机可用";paused->"已暂停";waiting->"接收中";else->"仅有卡片"},style=MaterialTheme.typography.bodySmall)
                            if((waiting||paused)&&!ready){
                                val progress=(f.optLong("offset").toFloat()/maxOf(1L,size)).coerceIn(0f,1f)
                                LinearProgressIndicator(progress={progress},modifier=Modifier.fillMaxWidth())
                                Text("${deviceSize(f.optLong("offset"))} / ${deviceSize(size)}",style=MaterialTheme.typography.labelSmall)
                            }
                            if(f.optString("owner")=="android"&&f.optLong("sentBytes")>0)
                                Text("对端已接收 ${deviceSize(f.optLong("sentBytes"))} / ${deviceSize(size)}",style=MaterialTheme.typography.labelSmall)
                            FlowRow(horizontalArrangement=Arrangement.spacedBy(4.dp)){
                                if(!waiting||ready)TextButton(enabled=!vm.deviceFileWorking,onClick={
                                    exportId=row.id
                                    if(ready){
                                        val safeName=row.text.map{if(it in "/\\:*?\"<>|"||it.isISOControl())'_' else it}.joinToString("").ifBlank{"file"}.take(150)
                                        saver.launch(safeName)
                                    } else vm.requestDeviceFile(exportId)
                                }){Text(if(ready)"另存为" else if(paused)"继续接收" else "接收原件")}
                                if(waiting&&!ready)TextButton(enabled=!vm.deviceFileWorking,onClick={vm.pauseDeviceFile(row.id)}){Text("暂停")}
                                TextButton(enabled=!vm.deviceFileWorking,onClick={vm.removeDeviceFileCard(row.id)}){Text("删除")}
                            }
                        }
                    }
                }
            }}
        }
    }
}

internal fun transferMessages(shared:Map<String,String>):Map<String,JSONObject> =
    shared.entries.filter{it.key.startsWith("transfer/base/")}.mapNotNull{(key,raw)->
        runCatching{JSONObject(raw).takeIf{!it.optBoolean("cleared") && it.getString("id").isNotBlank() && it.getLong("at")>=0 && it.has("text")}?.let{key to it}}.getOrNull()
    }.toMap()
