package com.mrfeng.kivotoschat
import androidx.compose.runtime.*
import androidx.compose.material3.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import java.net.URI

internal fun privateDesktopEndpoint(config:ApiConfig):String {
    val u=URI(remoteTaskEndpoint(config));return "${u.scheme.lowercase()}://${u.host.lowercase()}:${if(u.port<0)443 else u.port}${u.rawPath.trimEnd('/')}"
}
internal fun privateDesktopDraft(config:ApiConfig,current:ApiConfig):ApiConfig {
    validateOpenClawTaskConfig(config)
    require(config.apiKey.length in 24..512){"请填写独立桌面专用的 APP adapter token。"}
    require(URI(privateDesktopEndpoint(config)).path.endsWith("/assistant-vm/v1")){"请使用专用 /assistant-vm 入口。"}
    if(current.baseUrl.isNotBlank()){
        require(privateDesktopEndpoint(config)!=privateDesktopEndpoint(current)){"独立桌面须使用独立连接地址。"}
        require(config.apiKey!=current.apiKey){"请使用独立桌面令牌，不能复用主电脑令牌。"}
    }
    return config.copy(streaming=false,intentModel="")
}
internal fun privateDesktopPreparationStatus(saved:Boolean)=if(saved)"接入草稿已保存，尚未激活，也未核验虚拟机连接。"else"本地助手已就绪，等待专用隧道与服务器接入。"

@Composable
internal fun PrivateDesktopDialog(vm:ChatViewModel,dismiss:()->Unit){
    val scope=rememberCoroutineScope()
    var host by remember{mutableStateOf("")};var address by remember{mutableStateOf("")};var token by remember{mutableStateOf("")}
    var loading by remember{mutableStateOf(true)};var saved by remember{mutableStateOf(false)};var notice by remember{mutableStateOf("")}
    var proof by remember{mutableStateOf<PrivateDesktopIdentity?>(null)}
    var confirm by remember{mutableStateOf<String?>(null)}
    var editing by remember{mutableStateOf(false)}
    fun candidate()=ApiConfig(baseUrl=address.trim(),apiKey=token.trim(),model="openclaw/main",streaming=false)
    LaunchedEffect(Unit){try{
        val current=vm.openClawStore.loadHost();host=current.baseUrl
        val draft=if(vm.desktopEnvironment=="private")vm.openClawStore.loadGuest() else vm.openClawStore.loadDraft().let{if(it.baseUrl.isBlank())vm.openClawStore.loadGuest() else it}
        address=draft.baseUrl.ifBlank{privateDesktopDefaultUrl(current)};token=draft.apiKey;saved=draft.baseUrl.isNotBlank()
    }catch(e:Exception){notice=e.message?:"连接读取失败"}finally{loading=false}}
    confirm?.let{target->AlertDialog(onDismissRequest={confirm=null},title={Text("切换到"+desktopEnvironmentLabel(target)+"？")},
        text={Text("之后确认的新电脑任务会发往这台电脑。已创建任务保留原电脑来源，查看和控制权限仍需在对应电脑确认。")},
        confirmButton={TextButton(enabled=!vm.busy&&!loading,onClick={
            confirm=null;loading=true
            vm.switchDesktopEnvironment(target,if(target=="private")candidate() else null,proof){result->notice=result;loading=false}
        }){Text("确认切换")}},dismissButton={TextButton(onClick={confirm=null}){Text("取消")}})}
    TaskPage(if(editing)"副电脑连接配置" else "电脑环境",{if(editing)editing=false else dismiss()}){
        if(!editing){
            ToolSection("OpenClaw 任务电脑", "当前选择："+desktopEnvironmentLabel(vm.desktopEnvironment)) {
                Text("此处选择仅用于电脑任务；Hermes 仍由已配对的主电脑处理。",style=MaterialTheme.typography.bodySmall)
                AppRow("主电脑",if(host.isBlank())"尚未填写主电脑连接" else "切换前需要确认",enabled=!loading&&!vm.busy&&host.isNotBlank(),glyph=UiGlyph.Screen,selected=vm.desktopEnvironment=="host"){confirm="host"}
                AppRow("副电脑 · 独立虚拟机","核验身份后确认切换",enabled=!loading&&!vm.busy&&token.isNotBlank(),glyph=UiGlyph.Screen,selected=vm.desktopEnvironment=="private"){
                    loading=true;scope.launch{try{
                        val checked=privateDesktopDraft(candidate(),vm.openClawStore.loadHost());proof=requestPrivateDesktopIdentity(checked);confirm="private"
                    }catch(e:Exception){notice=friendlyApiError(e)}finally{loading=false}}
                }
                Text("当前选择不代表在线；副电脑断线不会自动改用主电脑。",style=MaterialTheme.typography.bodySmall)
            }
            ToolSection("副电脑连接") {
                Text(when{proof!=null->"本次身份核验通过；尚未据此提交任务。";saved->"已有连接配置，尚未在本页核验在线状态。";else->"尚未保存副电脑连接。"},style=MaterialTheme.typography.bodySmall)
                AppRow("编辑与核验连接","独立 HTTPS 地址、专用令牌与身份核验",glyph=UiGlyph.Tools){editing=true}
            }
            ToolExplanation("副电脑与授权说明") {
                Text("副电脑为独立虚拟机 Kivotos-Assistant。Windows、Office 与本地助手已安装；仍需专用隧道与服务器接入。")
                Text("电脑上可随时进入 VirtualBox 查看；手机画面与操作权限沿用对应电脑的本人确认。切换只影响之后确认的新任务。")
            }
        }else ToolSection("副电脑 · OpenClaw", "保存草稿 → 只读核验 → 确认切换") {
        Text("需要独立地址与专用 APP adapter token，不能复用主电脑令牌。草稿加密保存；保存不会切换电脑。",style=MaterialTheme.typography.bodySmall)
        OutlinedTextField(address,{address=it;saved=false;proof=null},enabled=!loading&&!vm.busy,label={Text("独立桌面 HTTPS 地址")},placeholder={Text("https://服务器地址/assistant-vm")},singleLine=true,modifier=Modifier.fillMaxWidth())
        OutlinedTextField(token,{token=it;saved=false;proof=null},enabled=!loading&&!vm.busy,label={Text("独立桌面 APP adapter token")},visualTransformation=PasswordVisualTransformation(),singleLine=true,modifier=Modifier.fillMaxWidth())
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
            OutlinedButton(enabled=!loading&&!vm.busy&&address.isNotBlank()&&token.isNotBlank(),onClick={loading=true;scope.launch{try{
                vm.openClawStore.saveDraft(candidate());saved=true;notice="独立草稿已加密保存，当前电脑选择未改变。"
            }catch(e:Exception){notice=friendlyApiError(e)}finally{loading=false}}}){Text("保存草稿")}
            Button(enabled=!loading&&!vm.busy&&address.isNotBlank()&&token.isNotBlank(),onClick={loading=true;proof=null;scope.launch{try{
                val checked=privateDesktopDraft(candidate(),vm.openClawStore.loadHost())
                proof=requestPrivateDesktopIdentity(checked);notice="身份核验通过。尚未切换，也没有提交任务。"
            }catch(e:Exception){notice=friendlyApiError(e)}finally{loading=false}}}){Text("只读核验")}
        }
        proof?.let{id->
            Text("虚拟机：Kivotos-Assistant\n安装：${id.installId.takeLast(8)}\n节点：${id.nodeId.take(12)}…")
            Button(enabled=!loading&&!vm.busy,onClick={confirm="private"}){Text("使用助手独立桌面")}
        }
        Text("身份核验只读取连接信息，不提交任务，也不授予桌面权限。",style=MaterialTheme.typography.bodySmall)
        }
        if(loading||vm.busy)LinearProgressIndicator(Modifier.fillMaxWidth())
        if(notice.isNotBlank())Text(notice)
    }
}
