package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable internal fun ResearchFollowupDialog(vm:ChatViewModel,owner:String,text:String,reviewId:String?,preferredId:String?=null,accepted:()->Unit,close:()->Unit){
    val coroutine=rememberCoroutineScope()
    val source=remember(owner,text,preferredId){vm.researchChatScope()}
    val rows=vm.researchChatRows(owner).filter(::researchCanFollowup)
    var selectedId by remember(owner,text,preferredId){mutableStateOf(preferredId ?: rows.firstOrNull()?.optString("id").orEmpty())}
    val selected=rows.firstOrNull{it.optString("id")==selectedId}
    var question by remember(owner,text,preferredId){mutableStateOf(researchFollowupQuestion(text).orEmpty())}
    var report by remember{mutableStateOf(false)}
    var showSources by remember{mutableStateOf(false)}
    var choose by remember{mutableStateOf(false)}
    var busy by remember{mutableStateOf(false)};var notice by remember{mutableStateOf("")}
    AlertDialog(onDismissRequest={if(!busy)close()},title={Text("基于原资料继续追问")},text={Column(Modifier.fillMaxWidth().heightIn(max=520.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
        Text("使用这次已核对的资料片段和来源行号，不重读文件，也不重新执行原任务。会新建一次Hermes分析请求并产生模型费用；结果回到本会话。",style=MaterialTheme.typography.bodySmall)
        if(rows.isEmpty())Text("本会话还没有可追问的已完成资料。先说“比较这两份资料”或“在这份资料全文查找，关键词：验收”，完成读取后再来。")
        if(selected!=null){
            OutlinedCard(Modifier.fillMaxWidth()){Column(Modifier.padding(10.dp)){
                Text("本次沿用来源",style=MaterialTheme.typography.titleSmall)
                Text(researchFollowupSourceLabel(selected))
            }}
            TextButton(enabled=!busy,onClick={choose=!choose}){Text(if(choose)"收起来源选择"else"换一份已完成的资料记录")}
            if(choose)rows.take(20).forEach{r->TextButton(enabled=!busy,onClick={selectedId=r.getString("id");choose=false;showSources=false}){Text((if(r.getString("id")==selectedId)"✓ "else"")+r.optString("question").take(90)+" · "+r.getString("id").take(8))}}
            TextButton(onClick={showSources=!showSources}){Text(if(showSources)"收起已保存原文"else"核对这次实际沿用的原文")}
            if(showSources)SelectionContainer{Text(researchReadSummary(researchFollowupResult(selected)))}
        }else if(rows.isNotEmpty())Text("原资料记录已被移除或不再可用。请关闭后重新选择来源；未自动换成其他资料。")
        OutlinedTextField(question,{question=it.take(1000)},Modifier.fillMaxWidth(),enabled=!busy,label={Text("这次想继续问什么？")},minLines=2)
        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
            TextButton(enabled=!busy,onClick={question="哪一条风险最大？请引用原文并说明依据。"}){Text("比较风险")}
            TextButton(enabled=!busy,onClick={question="只按原文列出行动清单，缺少的信息请标为未知。"}){Text("行动清单")}
            TextButton(enabled=!busy,onClick={question="把原文中的费用、时间、要求与风险整理成Markdown表格，保留来源行号；缺少的信息写未知。"}){Text("列成表格")}
        }
        Row{Checkbox(report,{report=it},enabled=!busy);Text("追问完成后准备Word和来源证据包",Modifier.padding(top=10.dp))}
        Text("仍只覆盖这次保存的片段；原文不足会要求新读取。切换资料或加入新附件，请新建研读。旧分析只是参考，不作为原文事实或自动写入记忆。",style=MaterialTheme.typography.bodySmall)
        if(notice.isNotBlank())Text(notice,color=MaterialTheme.colorScheme.error)
        if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
    }},confirmButton={TextButton(enabled=!busy&&selected!=null&&question.isNotBlank(),onClick={busy=true;coroutine.launch{
        try{vm.submitResearchFollowup(owner,selectedId,question,text,source,reviewId,report);accepted()}
        catch(e:CancellationException){throw e}catch(e:Exception){notice=friendlyApiError(e)}finally{busy=false}
    }}){Text("确认并在本会话追问")}},dismissButton={TextButton(enabled=!busy,onClick=close){Text("取消")}})
}
