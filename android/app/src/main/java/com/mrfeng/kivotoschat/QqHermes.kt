package com.mrfeng.kivotoschat
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import androidx.compose.material3.*
import org.json.JSONObject

@Composable internal fun QqHermesBindingStatus(route:JSONObject,compact:Boolean=false){
    Text("角色文字后端："+qqBackendName(route.optString("replyBackend","deepseek")))
    if(route.optString("replyBackend")!="hermes")return
    route.optJSONObject("hermesStatus")?.let{h->
        Text(if(h.optBoolean("ready"))"主电脑Hermes已就绪" else if(h.optBoolean("connected"))"连接在线："+hermesReadyLabel(h.optString("readyReason")) else "主电脑Hermes未在线；文字任务按原编号等待，不自动换后端")
        if(!compact)Text("Hermes近24小时新任务${h.optInt("used24h")}/${h.optInt("limit24h",200)} · 在途${h.optInt("activeJobs")}；与手机共用，等待查询不重复计入。")
    }
    if(!compact){
        Text(qqHermesToolsLabel(route),style=MaterialTheme.typography.bodySmall)
        Text("可直接说：画一张草莓牛奶盒；承接上文说换成蓝色。先开启本绑定临时Python。QQ发 /工具任务 查询、/停止工具 停止最近制作；编写时也能查询停止。Office/桌面仍用电脑任务入口。",style=MaterialTheme.typography.bodySmall)
    }
    if(!compact)Text("云端余额对应服务器密钥，不读取主电脑Hermes模型密钥或余额。",style=MaterialTheme.typography.bodySmall)
}
internal fun qqHermesToolsLabel(route:JSONObject):String =
    if((route.optJSONObject("hermesStatus")?.optInt("toolsVersion") ?: 0)>=1)
        "已支持Hermes选择工具与编写程序；执行和文件回传沿用隔离执行器。图片识别与本轮回复仍用现有云端识图；找图、找视频沿用公开来源检索。"
    else "未确认本批QQ Hermes工具接口；旧服务端仍使用云端辅助制作。请先升级服务端，再核对状态。"

internal fun qqHermesToolRecordLines(b:JSONObject):List<String> = buildList {
    if(b.optBoolean("toolChoiceWithReply"))add(if(b.optBoolean("programAllowed"))"本轮工具选择与回复由同一份Hermes请求处理" else "本轮Hermes仅聊天，不允许提交程序")
    b.optString("toolTaskId").takeIf{it.isNotBlank()}?.let{add("关联制作任务："+it.take(8)+"；生成回复与实际执行是两个阶段")}
}

@Composable internal fun QqHermesRecordStatus(row:JSONObject,vm:ChatViewModel?=null){
    val source=vm?.let{companionSourceKey(it.cloudConfig)}
    val recordKey=row.optJSONObject("backendStatus")?.optString("jobId").orEmpty()
    var raw by remember(recordKey,source){mutableStateOf<String?>(null)}
    var reading by remember(recordKey,source){mutableStateOf(false)}
    var tool by remember(recordKey,source){mutableStateOf<String?>(null)}
    val scope=rememberCoroutineScope()
    LaunchedEffect(source){raw=null;tool=null}
    raw?.let{text->AlertDialog(onDismissRequest={raw=null},title={Text("Hermes原返回 · 只读")},text={SelectionContainer{Column(Modifier.heightIn(max=480.dp).verticalScroll(rememberScrollState())){Text(text)}}},confirmButton={TextButton(onClick={raw=null}){Text("关闭")}})}
    if(vm!=null)tool?.let{id->PythonWorkshopDialog(vm,focusId=id,close={tool=null})}
    row.optJSONObject("backendStatus")?.let{b->
        Text(qqHermesRecordLabel(b));if(b.optString("note").isNotBlank())Text(b.optString("note"),style=MaterialTheme.typography.bodySmall)
        if(b.optString("detail").isNotBlank())Text(b.optString("detail"))
        qqHermesToolRecordLines(b).forEach{Text(it,style=MaterialTheme.typography.bodySmall)}
        if(vm!=null && b.optString("jobId").isNotBlank() && b.optString("thread").isNotBlank())TextButton(enabled=!reading,onClick={
            val cfg=vm.cloudConfig;val requestedSource=companionSourceKey(cfg)
            scope.launch{reading=true;try{
                val result=workshopRpc(cfg,JSONObject().put("action","hermes-get").put("id",b.getString("jobId")).put("thread",b.getString("thread")))
                if(companionSourceKey(vm.cloudConfig)==requestedSource){val j=result.optJSONObject("job") ?: result
                    raw="状态："+hermesStateLabel(j.optString("state"))+"\n原编号："+b.getString("jobId")+"\n\n"+j.optString("output").ifBlank{j.optString("detail").ifBlank{"尚无最终正文；本次查询没有重做。"}}
                }
            }catch(e:Exception){if(e is kotlinx.coroutines.CancellationException)throw e;if(companionSourceKey(vm.cloudConfig)==requestedSource)raw=friendlyApiError(e)}finally{reading=false}}
        }){Text(if(reading)"读取原返回…" else "查看Hermes原返回（不重做）")}
        if(vm!=null && b.optString("toolTaskId").isNotBlank())TextButton(onClick={tool=b.getString("toolTaskId")}){Text("打开关联制作任务与文件")}
        b.optJSONObject("waitNotice")?.let{n->Text(if(n.optString("state")=="sent")"排队服务提示：QQ接口已确认" else if(n.optString("state")=="unknown")"排队服务提示：发送未确认，不补发" else "排队服务提示："+n.optString("state"))}
    }
}

