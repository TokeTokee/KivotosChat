package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

@Composable
internal fun WorkflowPackageDialog(vm:ChatViewModel,config:ApiConfig,flow:JSONObject,close:()->Unit) {
    val id=flow.getString("id")
    val source=companionSourceKey(config)
    val files=remember(id){workflowResultFiles(flow)}
    var selection by remember(id){mutableStateOf(files.indices.take(16).toSet())}
    val bytes=selection.sumOf{files[it].file.getLong("size")}
    val scope=rememberCoroutineScope()
    val clipboard=LocalClipboardManager.current
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<TransferFile?>(null) }
    TaskPage("打包原流程文件",close){
        Text("选择要交接的原件。图片、PDF、表格和报告会保留文件内容；包内附原任务编号和每个文件的 SHA256。")
        Text("最多 16 份、16 MiB。打包只读取现有产物，完成后可从原件中转库取回。",style=MaterialTheme.typography.bodySmall)
        files.forEachIndexed{index,item->
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                Checkbox(index in selection,enabled=!busy,onCheckedChange={checked->
                    selection=if(checked && selection.size<16)selection+index else if(!checked)selection-index else selection
                    result=null
                    notice=""
                })
                Column(Modifier.weight(1f).padding(top=8.dp)){
                    Text(item.file.getString("name"))
                    Text(workflowFileOrigin(item.step),style=MaterialTheme.typography.bodySmall)
                }
            }
        }
        Text("已选 ${selection.size} 份 · $bytes 字节")
        Button(enabled=!busy&&selection.isNotEmpty()&&bytes<=16*MIB,onClick={
            val selected=selection.sorted().map{files[it]}
            busy=true
            notice="正在读取原产物并校验文件包…"
            scope.launch {
                try {
                    require(companionSourceKey(vm.cloudConfig)==source){"服务器已切换，请切回原服务器。"}
                    val body=JSONObject().put("action","workflow-package").put("id",id)
                        .put("files",JSONArray(selected.map{item->
                            JSONObject().put("jobId",item.jobId).put("idx",item.file.getInt("idx"))
                                .put("sha256",item.file.getString("sha256"))
                        }))
                    val response=fileTransferRpc(config,body,90000)
                    require(response.getString("flowId")==id && !response.getBoolean("taskSubmitted"))
                    var remote=TransferFile.read(response.getJSONObject("file"))
                    val original=remote
                    remote=withTimeoutOrNull(90000){
                        while(remote.state=="checking"){
                            delay(1500)
                            remote=TransferFile.read(fileTransferRpc(config,JSONObject().put("action","status")
                                .put("id",original.id)).getJSONObject("file"))
                            require(remote.id==original.id && remote.hash==original.hash && remote.size==original.size)
                        }
                        remote
                    } ?: error("文件包仍在校验，可以按同一选择重新核对。")
                    require(companionSourceKey(vm.cloudConfig)==source){"服务器已切换，请回原服务器核对文件包。"}
                    require(remote.state=="complete"){"文件包尚未校验完成。"}
                    result=remote
                    notice="文件包已校验，可在中转库下载。"
                }catch(e:CancellationException){throw e}
                catch(e:Exception){notice=e.message ?: "文件包状态未确认，可按同一选择再次核对。"}
                finally{busy=false}
            }
        }){Text(if(result==null)"打包并加入中转库" else "核对同一文件包")}
        if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
        if(notice.isNotBlank())Text(notice)
        result?.let{file->
            SelectionContainer{Text(file.name+"\n中转编号 "+file.id+"\nSHA256 "+file.hash)}
            Row {
                TextButton(onClick={clipboard.setText(AnnotatedString(file.id))}){Text("复制中转编号")}
                TextButton(onClick={clipboard.setText(AnnotatedString(file.hash))}){Text("复制 SHA256")}
            }
            Text("在电脑上用文件助手的 workflow-import 命令，指定中转编号和工作目录。",style=MaterialTheme.typography.bodySmall)
        }
    }
}

