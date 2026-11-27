package com.mrfeng.kivotoschat

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.*

@Composable internal fun ResearchProductionActions(vm:ChatViewModel,owner:String,id:String){
    val row=vm.researchChatRows(owner).firstOrNull{it.optString("id")==id} ?: return
    val production=row.optJSONObject("production") ?: return
    val scope=rememberCoroutineScope();val context=LocalContext.current
    var busy by remember{mutableStateOf(false)};var notice by remember{mutableStateOf("")};var confirm by remember{mutableStateOf(false)}
    var bytes by remember{mutableStateOf<ByteArray?>(null)}
    val export=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.wordprocessingml.document")){uri->
        if(uri!=null)scope.launch{busy=true;try{val content=bytes ?: error("待保存报告已失效，请重新生成汇总");withContext(Dispatchers.IO){context.contentResolver.openOutputStream(uri,"wt")?.use{it.write(content)} ?: error("无法保存文件")};notice="图文汇总报告已保存；未重新执行程序或调用模型。"}catch(e:CancellationException){throw e}catch(e:Exception){notice=friendlyApiError(e)}finally{busy=false;bytes=null}}
        else{notice="已取消保存，原制作产物保留。";bytes=null}
    }
    Column{
        if(production.getString("state")=="blocked")TextButton(enabled=!busy,onClick={confirm=true}){Text(if(production.optBoolean("submitted"))"继续只读核对原制作编号"else"核对后继续尚未提交的制作")}
        if(production.getString("state")=="complete")OutlinedButton(enabled=!busy,onClick={busy=true;scope.launch{try{bytes=vm.prepareResearchProductionReport(owner,id);export.launch("图文报告-${production.getString("id").take(8)}.docx")}catch(e:CancellationException){throw e}catch(e:Exception){notice=friendlyApiError(e)}finally{busy=false}}}){Text("保存分析与图表汇总 Word")}
        if(production.getString("state")=="complete")Text("汇总只取原任务中已核验的PNG和文本产物；分析、来源文本按原汇总组件各预览6000字，完整内容仍在原研读报告。",style=MaterialTheme.typography.bodySmall)
        if(busy)LinearProgressIndicator()
        if(notice.isNotBlank())Text(notice,style=MaterialTheme.typography.bodySmall)
    }
    if(confirm)AlertDialog(onDismissRequest={confirm=false},title={Text("继续原制作步骤？")},text={Text("沿用原目标、编写后端和执行设备。尚未提交的步骤重新检查权限后开始；已经有提交标记的步骤只查询原编号，不重新发送。没有重做读取或分析。")},confirmButton={TextButton(onClick={vm.resumeResearchProduction(id);confirm=false}){Text("确认继续")}},dismissButton={TextButton(onClick={confirm=false}){Text("取消")}})
}
