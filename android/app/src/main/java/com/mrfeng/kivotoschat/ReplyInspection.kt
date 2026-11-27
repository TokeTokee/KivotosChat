package com.mrfeng.kivotoschat

import android.content.Context
import java.io.File
import java.io.IOException
import org.json.JSONObject
import kotlinx.coroutines.CancellationException
import androidx.compose.runtime.*
import androidx.compose.material3.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

internal class ProviderRefusal(message:String):IOException("服务商明确停止或拒绝了本次生成："+message.take(1000))
internal class ResponseEnvelopeError(message:String):IOException(message)
internal fun plainReplyBody(raw:String):String? = raw.trim().takeIf {it.isNotEmpty()&&it.length<=8000&&it.first() !in "{[<"&&!it.startsWith("```")}
internal fun checkProviderRefusal(choice:JSONObject) {
    val refusal=choice.optJSONObject("message")?.optString("refusal").orEmpty().takeUnless {it=="null"}.orEmpty()
    if(refusal.isNotBlank())throw ProviderRefusal(refusal)
    if(choice.optString("finish_reason")=="content_filter")throw ProviderRefusal("content_filter")
}
internal suspend fun <T> structuredAttempts(control:ReplyControl,retries:Int=3,generate:suspend (Int,String)->String,parse:(String)->T):Pair<T,String> {
    var raw=""
    for(attempt in 0..retries.coerceIn(0,3)) {
        control.checkStopped()
        try {raw=generate(attempt,raw);return parse(raw) to raw}
        catch(e:Exception) {
            if(e is CancellationException || e is ProviderRefusal || e is HermesReplyBudgetError)throw e
            if(e !is ReplyFormatException && e !is org.json.JSONException && e !is IllegalArgumentException && e !is ResponseEnvelopeError)throw e
            if(attempt==retries.coerceIn(0,3)) {
                if(e is ResponseEnvelopeError)throw e
                throw ReplyFormatException("最多${retries.coerceIn(0,3)}次修复后仍未满足角色正文约定："+(e.message ?: "字段缺失").take(180))
            }
        }
    }
    error("unreachable")
}
internal object RawReplies {
    private fun folder(context:Context,sent:Boolean)=File(context.noBackupFilesDir,if(sent)"raw-requests" else "raw-replies")
    @Synchronized fun record(context:Context,stage:String,raw:String,key:String="",sent:Boolean=false) {
        try {
            val dir=folder(context,sent).apply {mkdirs()}
            val safe=if(key.isBlank())raw else raw.replace(key,"[API KEY HIDDEN]")
            File(dir,"${System.currentTimeMillis()}-${java.util.UUID.randomUUID()}.txt").writeText("$stage\n${java.time.Instant.now()}\n"+safe.take(128000)+(if(safe.length>128000)"\n[… 已截断 …]" else ""))
            dir.listFiles()?.sortedByDescending {it.name}?.drop(12)?.forEach {it.delete()}
        }catch(_:Exception){} // Diagnostics must not break the request itself.
    }
    @Synchronized fun read(context:Context,sent:Boolean=false)=folder(context,sent).listFiles()?.sortedByDescending {it.name}?.mapNotNull {file->runCatching {file.name to file.readText()}.getOrNull()}.orEmpty()
    @Synchronized fun clear(context:Context,sent:Boolean=false){folder(context,sent).listFiles()?.forEach {it.delete()}}
}
@Composable internal fun RawReplyDialog(vm:ChatViewModel?=null,owner:String?=null,requestsFirst:Boolean=false,allowClear:Boolean=true,close:()->Unit) {
    val context=androidx.compose.ui.platform.LocalContext.current
    var sent by remember {mutableStateOf(requestsFirst)}
    var generation by remember {mutableIntStateOf(0)}
    val records by produceState(initialValue=emptyList<Pair<String,String>>(),sent,generation){value=emptyList();value=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO){RawReplies.read(context,sent)}}
    var selected by remember {mutableStateOf<String?>(null)}
    var preview by remember{mutableStateOf<Pair<String,List<ChatMessage>>?>(null)}
    var notice by remember{mutableStateOf("")}
    val target=vm?.conversations?.firstOrNull{it.id==owner}
    val recoveryScope=rememberCoroutineScope()
    preview?.let{p->AlertDialog(onDismissRequest={preview=null},title={Text("恢复到 ${target?.name.orEmpty()}？")},text={Column(Modifier.heightIn(max=440.dp).verticalScroll(rememberScrollState())){Text("旧RAW不含来源会话编号，请核对这是正确的会话与模式。只恢复下列正文，不重发请求、执行工具或修改记忆；按原时间放回，重复操作不重复插入。");p.second.forEach{Text(it.speaker+"："+it.text)}}},confirmButton={TextButton(onClick={preview=null;recoveryScope.launch{notice=vm?.restoreHermesRaw(owner.orEmpty(),p.first).orEmpty()}}){Text("确认恢复正文")}},dismissButton={TextButton(onClick={preview=null}){Text("取消")}})}
    TaskPage("API 原始请求与回复 · RAW",close) {
        Text("请求和回复各保留最近 12 条，每条最多 128000 个字符，仅保存在这台设备。")
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
            FilterChip(selected=sent,onClick={sent=true;selected=null;notice=""},label={Text("发送的请求")})
            FilterChip(selected=!sent,onClick={sent=false;selected=null;notice=""},label={Text("收到的回复")})
        }
        FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){TextButton(onClick={generation++}){Text("刷新")}
            if(allowClear)TextButton(onClick={val tab=sent;recoveryScope.launch {kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO){RawReplies.clear(context,tab)};selected=null;generation++}}){Text("清空此栏")}
        }
        if(notice.isNotBlank())Text(notice)
        records.forEach {(id,body)->TextButton(onClick={selected=if(selected==id)null else id}){Text(body.lineSequence().firstOrNull().orEmpty()+" · "+body.lineSequence().drop(1).firstOrNull().orEmpty())};if(selected==id){
            if(!sent&&target!=null&&body.startsWith("Hermes模型正文 · reply\n"))TextButton(onClick={try{preview=id to hermesRawMessages(target,id,body)}catch(e:Exception){notice="未恢复："+e.message.orEmpty()}}){Text("预览并恢复到当前会话（不重新生成）")}
            var page by remember(id){mutableIntStateOf(0)}
            val pages=(body.length.coerceAtLeast(1)+3999)/4000
            val clipboard=androidx.compose.ui.platform.LocalClipboardManager.current
            FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){TextButton(onClick={clipboard.setText(androidx.compose.ui.text.AnnotatedString(body.substringAfter('\n').substringAfter('\n')));notice="已复制正文"}){Text("复制正文")}
                if(pages>1){
                    TextButton(enabled=page>0,onClick={page--}){Text("上一页")}
                    Text("${page+1}/$pages")
                    TextButton(enabled=page+1<pages,onClick={page++}){Text("下一页")}
                }
            }
            SelectionContainer {Text(body.substring(page*4000,minOf(body.length,(page+1)*4000)))}
        }}
        if(records.isEmpty())Text("此栏暂无记录。下次发送模型请求后可在这里刷新查看。")
    }
}
