package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONObject

internal data class ToolReadiness(val state:String,val detail:String)
internal fun hermesToolReadiness(worker:JSONObject,native:Boolean):ToolReadiness=when{
    !worker.optBoolean("connected")->ToolReadiness("设备离线","主电脑连接未在线；原任务保留编号等待领取。")
    worker.optBoolean("maintenance")->ToolReadiness("维护中","电脑连接存在，正在维护，暂不领取新任务。")
    native&&!nativeReady(worker)->ToolReadiness("原生目录未就绪","电脑在线，但原生工具目录尚未核对通过；可到Hermes原生资料页检查。")
    !worker.optBoolean("ready")->ToolReadiness("模型接口未就绪",hermesReadyLabel(worker.optString("readyReason")))
    else->ToolReadiness("检查通过",if(native)"Hermes文字接口与原生工具目录均已核对。"else"Hermes文字接口就绪；编写与实际执行仍是两个阶段。")
}
internal fun pythonToolReadiness(workers:org.json.JSONArray,target:String,androidRunning:Boolean):ToolReadiness{
    val rows=List(workers.length()){workers.getJSONObject(it)}
    val host=rows.any{it.optString("kind")=="host"&&it.optBoolean("enabled")&&it.optBoolean("online")&&!it.optBoolean("draining")}
    return when{
        target=="android"&&androidRunning->ToolReadiness("手机执行器运行中","这次指定在手机执行；任务完成以真实产物为准。")
        target=="android"->ToolReadiness("需要开启手机执行器","这次指定手机执行，但手机后备服务尚未开启。")
        host->ToolReadiness("主电脑执行器在线","主电脑可领取隔离Python任务。")
        androidRunning->ToolReadiness("手机后备运行中","主电脑执行器未在线，可由手机后备处理轻量任务。")
        else->ToolReadiness("等待执行设备","主电脑执行器离线，手机后备也未开启；可到制作任务页开启手机执行器。")
    }
}

@Composable internal fun ToolReadinessPanel(vm:ChatViewModel,owner:String,kind:String,navigate:(String)->Unit){
    val c=vm.conversations.firstOrNull{it.id==owner} ?: return
    val cfg=vm.cloudConfig.copy();val environment=vm.desktopEnvironment;val coroutine=rememberCoroutineScope()
    var status by remember(owner,kind,cfg,environment){mutableStateOf<ToolReadiness?>(null)};var busy by remember{mutableStateOf(false)}
    val permission=routePermissionIssue(c,kind,vm.mobileToolEnabled(owner,"python"),vm.mobileToolEnabled(owner,"media"))
    val local=kind=="reply-delivery"
    OutlinedCard(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
        Text("本次路径与就绪检查",style=MaterialTheme.typography.titleSmall)
        if(local)Text("手机本地交付可用 · 制作已收到回复的Word／Excel／PPT／ZIP，不要求电脑在线。")
        else{
            if(permission!=null)Text("会话能力未开启：$permission",color=MaterialTheme.colorScheme.error)
            Text(status?.let{it.state+"\n"+it.detail} ?: "尚未读取当前设备状态；设置已开启不代表执行器在线。")
            OutlinedButton(enabled=!busy,onClick={busy=true;val source=vm.cloudConfig.copy();val selectedEnvironment=vm.desktopEnvironment;coroutine.launch{try{
                val read=when{
                    kind=="research"->hermesToolReadiness(hermesRpc(source,JSONObject().put("action","hermes-list").put("thread",owner)).getJSONObject("worker"),true)
                    kind=="python"->{val r=workshopRpc(source,JSONObject().put("action","runtime-status"));pythonToolReadiness(r.optJSONArray("workers") ?: org.json.JSONArray(),vm.mobileExecutionTarget(owner),PythonWorkshopService.running)}
                    kind in setOf("image","video")->{val r=cloudRequest(source,"/cloud/status",JSONObject());ToolReadiness("服务可访问","云端接口可访问；公开素材是否能取得以本次检索结果为准。服务版本 "+r.optInt("proactiveVersion"))}
                    else->{val connection=vm.openClawStore.load();require(connection.baseUrl.isNotBlank()){"尚未配置所选电脑。"};val value=checkOpenClaw(connection)
                        if(kind=="computer_desktop"){
                            val control=ReplyControl();val access=try{requestDesktopAccess(connection,desktopAccessRequest("status"),control)}finally{control.stop()}
                            if(!access.optBoolean("brokerOnline"))ToolReadiness("确认服务离线",value+"\n请先恢复电脑确认服务。")else if(!access.optBoolean("controlEnabled"))ToolReadiness("需要电脑授权",value+"\n电脑在线，尚未允许桌面操作。")else ToolReadiness("检查通过",value+"\n桌面确认服务在线，控制已开启。")
                        }else ToolReadiness("网关可访问",value+"\n具体工具是否安装与执行成功仍看原工具记录。")
                    }
                }
                if(vm.cloudConfig==source&&vm.desktopEnvironment==selectedEnvironment)status=read
            }catch(e:CancellationException){throw e}catch(e:Exception){status=ToolReadiness("本次未确认",friendlyApiError(e))}finally{busy=false}}}){Text(if(busy)"正在读取…"else"检查这条路径（只读）")}
        }
        Row{
            TextButton(onClick={navigate(if(local)"delivery"else if(kind=="research")"hermes-native"else if(kind=="python")"python-results"else if(kind=="computer_desktop")"access"else"connection")}){Text(if(local)"打开交付文件与预设"else"打开对应设置")}
            if(!local)TextButton(onClick={navigate("runtime")}){Text("检查全部环境")}
        }
    }}
}
