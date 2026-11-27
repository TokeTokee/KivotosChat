package com.mrfeng.kivotoschat

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

@Composable internal fun ResearchDeliveryActions(vm:ChatViewModel,owner:String,id:String,preferred:String="",compact:Boolean=false,saved:(String)->Unit={}){
    val context=LocalContext.current;val coroutine=rememberCoroutineScope()
    var pending by remember{mutableStateOf<ResearchArtifact?>(null)}
    var busy by remember{mutableStateOf(false)};var notice by remember{mutableStateOf("")};var clear by remember{mutableStateOf(false)}
    val r=vm.researchChatRows(owner).firstOrNull{it.getString("id")==id} ?: return
    fun save(uri:Uri?){
        if(uri==null){notice="已取消保存，缓存中的报告仍保留。";pending=null;return}
        val artifact=pending
        if(artifact==null){notice="待保存内容已失效，没有写入空报告；请重新点保存。";return}
        busy=true
        coroutine.launch{try{
            withContext(Dispatchers.IO){context.contentResolver.openOutputStream(uri,"wt")?.use{it.write(artifact.bytes)} ?: error("无法写入保存位置")}
            notice="已保存 ${artifact.name} · ${artifact.bytes.size}字节\nSHA256：${artifact.sha256}";saved("已保存 ${artifact.name}，来自原分析编号 ${r.getString("analysisId")}；未重新调用模型。")
        }catch(e:CancellationException){throw e}catch(e:Exception){notice="保存未完成："+friendlyApiError(e)}finally{busy=false;pending=null}}
    }
    val word=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.wordprocessingml.document"),::save)
    val md=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown"),::save)
    val zip=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip"),::save)
    suspend fun prepare(name:String,launch:(String)->Unit){
        val artifact=vm.readResearchArtifact(owner,id,name)
        pending=artifact;notice="报告已核验，选择保存位置后才算保存。"
        launch("${r.getString("analysisId").take(8)}-${artifact.name}")
    }
    fun action(name:String,launch:(String)->Unit){if(busy)return;busy=true;coroutine.launch{try{prepare(name,launch)}catch(e:CancellationException){throw e}catch(e:Exception){notice=friendlyApiError(e)}finally{busy=false}}}
    Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
        if(!compact){
            Text("交付文件",style=MaterialTheme.typography.titleMedium)
            Text("只复用本次已完成分析与原来源快照，在手机本地排版；不重新询问模型。证据包包含Word、Markdown、引用核对、返回片段与文件哈希，不含完整原文件、聊天或凭据。",style=MaterialTheme.typography.bodySmall)
            if(r.optString("artifactState")=="ready")Text("Word、Markdown、来源证据包已准备。",style=MaterialTheme.typography.bodySmall)
        }
        val choices=if(preferred=="word")listOf("word","zip","md")else if(preferred=="bundle")listOf("zip","word","md")else listOf("word","md","zip")
        if(compact)Row(Modifier.horizontalScroll(rememberScrollState())){
            TextButton(enabled=!busy,onClick={action("研读报告.docx",word::launch)}){Text("保存 Word")}
            TextButton(enabled=!busy,onClick={action("研读报告与来源.zip",zip::launch)}){Text("保存来源证据包")}
        }else choices.forEach{kind->OutlinedButton(enabled=!busy,onClick={when(kind){"word"->action("研读报告.docx",word::launch);"md"->action("研读报告.md",md::launch);else->action("研读报告与来源.zip",zip::launch)}}){Text(when(kind){"word"->"保存 Word 报告";"md"->"保存 Markdown 报告";else->"保存报告与来源证据包 ZIP"})}}
        if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
        if(notice.isNotBlank())Text(notice,style=MaterialTheme.typography.bodySmall)
        if(!compact&&r.optString("artifactState") in setOf("ready","failed"))TextButton(enabled=!busy,onClick={clear=true}){Text("清理这份本机报告缓存")}
    }
    if(clear)AlertDialog(onDismissRequest={clear=false},title={Text("清理本机报告缓存？")},text={Text("仅删除这份报告缓存。原消息、分析任务、来源证据和你已另存的文件保留；以后可用原分析和证据重新排版，不重新调用模型。")},confirmButton={TextButton(enabled=!busy,onClick={clear=false;busy=true;coroutine.launch{try{vm.clearResearchArtifacts(owner,id);notice="本机报告缓存已清理"}catch(e:CancellationException){throw e}catch(e:Exception){notice=friendlyApiError(e)}finally{busy=false}}}){Text("确认清理")}},dismissButton={TextButton(onClick={clear=false}){Text("取消")}})
}
