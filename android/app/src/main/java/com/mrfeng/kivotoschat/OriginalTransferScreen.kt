package com.mrfeng.kivotoschat

import android.provider.OpenableColumns
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONObject

@Composable
internal fun OriginalTransferScreen(vm:ChatViewModel, back:()->Unit) {
    val context=LocalContext.current
    val store=remember(context){resourceFileStore(context)}
    val scope=rememberCoroutineScope()
    var selectedId by rememberSaveable { mutableStateOf("") }
    var rows by remember { mutableStateOf(emptyList<LocalResourceFile>()) }
    var importing by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }
    suspend fun refresh() { rows=withContext(Dispatchers.IO){store.list()} }
    val pick=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if(uri!=null && !importing) {
            importing=true
            notice=""
            scope.launch {
                try {
                    val row=withContext(Dispatchers.IO) {
                        val resolver=context.contentResolver
                        val name=resolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)
                            ?.use { if(it.moveToFirst()) it.getString(0) else null }
                            ?: error("无法取得文件名。")
                        val active=currentCoroutineContext()
                        resolver.openInputStream(uri)?.use {
                            store.import(name,it,ResourceSettings.current,reuseIdentical=true,progress={active.ensureActive()})
                        } ?: error("无法读取原件。")
                    }
                    refresh()
                    selectedId=row.id
                } catch(e:CancellationException){throw e}
                catch(e:Exception){notice=e.message ?: "无法保存原件。"}
                finally{importing=false}
            }
        }
    }
    LaunchedEffect(store){refresh()}
    TaskPage("原件上传与中转",back){
        key(companionSourceKey(vm.cloudConfig)) {
            FileTransferPanel(vm,rows.firstOrNull{it.id==selectedId},importing,
                pick={pick.launch(arrayOf("*/*"))},refreshLocal={refresh()},localFiles=rows,
                selectLocal={selectedId=it.id;notice=""},importNotice=notice)
        }
    }
}

@Composable
internal fun TransferCacheControls(vm:ChatViewModel,store:ResourceFileStore) {
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var confirmation by remember { mutableStateOf(false) }
    var includeServer by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var localNote by remember { mutableStateOf("") }
    var serverNote by remember { mutableStateOf("") }
    fun size(bytes:Long)=Formatter.formatShortFileSize(context,bytes)
    fun showStatus(info:JSONObject) {
        status="服务器已用 ${size(info.getLong("storedBytes"))}，已占用额度 ${size(info.getLong("reservedBytes"))} / ${size(info.getLong("limitBytes"))} · 磁盘剩余 ${size(info.getLong("freeBytes"))}"
    }

    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            Text("文件缓存",style=MaterialTheme.typography.titleMedium)
            Text("可清理本机提取缓存和中断的下载，也可同时清理服务器中转库。保留本机完整原件、Office 副本和任务结果。")
            FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){TextButton(enabled=!busy,onClick={
                    val config=vm.cloudConfig.copy()
                    busy=true
                    serverNote=""
                    scope.launch {
                        try { showStatus(fileTransferRpc(config,JSONObject().put("action","storage"))) }
                        catch(e:CancellationException){throw e}
                        catch(e:Exception){status="";serverNote="无法读取服务器空间。请检查服务器连接和更新状态。"}
                        finally{busy=false}
                    }
                }){Text("查看服务器空间")}
                TextButton(enabled=!busy,onClick={includeServer=false;confirmation=true}){Text("清除所有缓存")}
            }
            if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
            if(status.isNotBlank())Text(status)
            if(localNote.isNotBlank())Text(localNote)
            if(serverNote.isNotBlank())Text(serverNote)
        }
    }
    if(confirmation)AlertDialog(onDismissRequest={confirmation=false},title={Text("清除所有文件缓存？")},
        text={
            Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
                Text("本机已提取的文字会重新生成，清除的下载片段需从头下载。")
                Row {
                    Checkbox(checked=includeServer,onCheckedChange={includeServer=it})
                    Text("同时清理服务器中转库",Modifier.padding(top=12.dp))
                }
                if(includeServer)Text("其他设备将无法下载已清理的中转文件，旧的续传记录也会清除。服务器会保留近期上传、下载和正在校验的文件。")
            }
        },confirmButton={TextButton(onClick={
            val clearServer=includeServer
            val config=vm.cloudConfig.copy()
            confirmation=false
            busy=true
            localNote=""
            serverNote=""
            scope.launch {
                try {
                    try {
                        val local=clearLocalTransferCache(context,store)
                        localNote="本机已清理 ${local.files} 份缓存，释放 ${size(local.bytes)}。"+
                            (if(local.failed>0)" ${local.failed} 份未能清理。" else "")
                    } catch(e:CancellationException){throw e}
                    catch(e:Exception){localNote="本机缓存清理未完成。"}
                    if(clearServer){
                        status=""
                        try {
                            val remote=fileTransferRpc(config,JSONObject().put("action","clear-cache"))
                            serverNote="服务器已清理 ${remote.getInt("deleted")} 份，释放 ${size(remote.getLong("deletedBytes"))}。"+
                                (if(remote.getInt("skipped")>0)" 保留 ${remote.getInt("skipped")} 份近期传输或正在校验的文件。" else "")+
                                (if(remote.getInt("failed")>0)" ${remote.getInt("failed")} 份未能清理。" else "")
                            showStatus(remote)
                        } catch(e:CancellationException){throw e}
                        catch(e:Exception){serverNote="服务器清理未确认，请检查连接或更新后，先查看剩余空间。"}
                    }
                } finally {busy=false}
            }
        }){Text("确认清理")}},dismissButton={TextButton(onClick={confirmation=false}){Text("取消")}})
}

