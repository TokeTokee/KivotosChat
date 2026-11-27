package com.mrfeng.kivotoschat

import kotlinx.coroutines.*
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI

private val remoteIdPattern=Regex("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")
internal fun remoteTaskModel(t: AssistantTask)=when(t.kind) {"computer_files"->"openclaw/filework";"computer_desktop"->"openclaw/desktopwork";"computer_web"->"openclaw/webtrial";"computer_documents"->"openclaw/documentwork";"computer_snapshots"->"openclaw/filehistory";else->"openclaw/main"}
internal fun remoteTaskEndpoint(config: ApiConfig)=openClawModelsEndpoint(config.baseUrl).removeSuffix("/models")
internal suspend fun checkRemoteTaskSupport(config: ApiConfig): Boolean = withContext(Dispatchers.IO) {
    val connection=URI(remoteTaskEndpoint(config)+"/capabilities").toURL().openConnection() as HttpURLConnection
    try {
        connection.instanceFollowRedirects=false;connection.connectTimeout=10000;connection.readTimeout=15000
        connection.setRequestProperty("Authorization","Bearer ${config.apiKey}")
        val code=connection.responseCode
        if(code==404) return@withContext false
        require(code==200) {"任务状态接口HTTP $code；请检查桥接部署。"}
        val raw=JSONObject(connection.inputStream.use {readBounded(it,8192)}.toString(Charsets.UTF_8))
        require(raw.getString("schema")=="kivotos-capabilities-v1")
        raw.getBoolean("taskJournal")
    } finally {connection.disconnect()}
}
internal fun validateRemoteIdentity(t: AssistantTask,config: ApiConfig) {
    require(t.executor=="openclaw" && t.kind in setOf("text","computer_files","computer_snapshots","computer_documents","computer_web","computer_desktop") && remoteIdPattern.matches(t.remoteTaskId)) {"旧任务没有可查询的远端编号，不能自动重新执行。"}
    require(t.remoteEndpoint==remoteTaskEndpoint(config)) {"连接地址已改变，请恢复提交时的网关地址后查询；不会向其他服务器补交任务。"}
}
internal data class RemoteTaskView(val state: String,val text: String="",val receipt: String="",val failureNote: String="")
internal fun remoteFailureNote(value: JSONObject?): String {
    if(value==null)return ""
    return when(value.optString("stage") to value.optString("code")) {
        "identity-check" to "identity-not-confirmed"->if(value.opt("requestSent") == false)
            "桥接记录：虚拟机身份核验未通过，任务尚未转交给电脑助手。没有自动重试，原任务编号已保留。" else ""
        "gateway-request" to "http-error"->{
            val status=value.opt("httpStatus")
            if((status is Int || status is Long) && (status as Number).toLong() in 300L..599L)
                "桥接记录：电脑网关请求返回 HTTP ${status.toLong()}，尚未取得有效最终结果。没有自动重试，请按原编号核对。" else ""
        }
        "gateway-request" to "request-timeout"->"桥接记录：等待电脑网关回复超时，尚未确认最终结果。电脑可能仍在处理；没有自动重试。"
        "gateway-request" to "connection-error"->"桥接记录：连接电脑网关时发生异常，尚未确认最终结果。没有自动重试，请按原编号核对。"
        "final-response" to "invalid-final-response"->"桥接记录：电脑返回的最终回复不符合接口格式。工具记录仍会保留，不能据此认定磁盘操作失败，也不会自动重做。"
        else->""
    }
}
internal fun parseRemoteTaskView(raw: JSONObject,t: AssistantTask): RemoteTaskView {
    require(raw.getString("schema")=="kivotos-job-v1" && raw.getString("source")=="bridge-journal" && raw.getString("id")==t.remoteTaskId) {"远端任务编号或接口格式不匹配。"}
    val state=raw.getString("state");require(state in setOf("running","completed","unknown","missing"))
    if(state=="missing") return RemoteTaskView(state)
    require(raw.getString("model")==remoteTaskModel(t)) {"远端助手与原任务不匹配。"}
    require(raw.getLong("createdAt")>0 && raw.getLong("updatedAt")>=raw.getLong("createdAt"))
    val text=if(state=="completed") {
        val result=raw.getJSONObject("result");require(result.getString("model")==remoteTaskModel(t))
        parseOpenClawTaskResult(result.toString())
    } else ""
    // Only the separate plugin envelope is evidence; ignore a model's nested receipt fields.
    val receipt=try {
        val value=raw.optJSONObject("receipt")
        if(value==null) "" else {
            require(remoteIdPattern.matches(raw.getString("receiptId")) && value.getString("id")==raw.getString("receiptId"))
            validatedToolReceipt(value,t.kind)
        }
    } catch(_:Exception) {""}
    return RemoteTaskView(state,text,receipt,if(state=="unknown")remoteFailureNote(raw.optJSONObject("failure"))else "")
}
internal fun applyRemoteTaskView(t: AssistantTask,v: RemoteTaskView,waiting: Boolean): AssistantTask {
    val receipt=try {
        val old=JSONObject(t.toolReceipt.ifBlank {"{}"});val fresh=JSONObject(v.receipt.ifBlank {"{}"})
        if(fresh.optBoolean("unavailable",true) || fresh.optJSONArray("events")==null ||
            (old.optJSONArray("events")?.length() ?: 0)>(fresh.optJSONArray("events")?.length() ?: 0)) t.toolReceipt else v.receipt
    } catch(_:Exception) {t.toolReceipt}
    if(v.state=="completed") return t.copy(status="completed",result=v.text,toolReceipt=receipt,detail="")
    // Looking up old evidence must never erase an already saved final result.
    if(t.status=="completed") return t.copy(toolReceipt=receipt)
    val note=when(v.state) {
        "running"->"桥接已接收任务，正在等待电脑最终结果。工具记录可反映进度；停止等待不会取消电脑操作。"
        "missing"->"未找到这个编号的桥接记录，不能据此确认电脑未执行。没有补交或重新执行，请核对部署地址与电脑记录。"
        else->v.failureNote.ifBlank {"桥接未确认最终结果（可能发生重启、超时或连接异常）。已保留工具记录；本次查询不会重新执行任务。"}
    }
    return t.copy(status=if(v.state=="running" && waiting) "running" else "interrupted",toolReceipt=receipt,detail=note)
}
internal suspend fun requestRemoteTask(config: ApiConfig,t: AssistantTask,control: ReplyControl,submit: Boolean=false): RemoteTaskView = withContext(Dispatchers.IO) {
    validateOpenClawTaskConfig(config);validateRemoteIdentity(t,config)
    val payload=JSONObject().put("id",t.remoteTaskId)
    if(submit) payload.put("task",JSONObject(openClawTaskPayload(t)))
    val body=payload.toString().toByteArray(Charsets.UTF_8);require(body.size<=65536)
    val connection=URI(t.remoteEndpoint+if(submit) "/tasks" else "/task-status").toURL().openConnection() as HttpURLConnection
    try {
        control.attach(connection);control.checkStopped()
        connection.requestMethod="POST";connection.instanceFollowRedirects=false
        connection.connectTimeout=15000;connection.readTimeout=30000;connection.doOutput=true
        connection.setRequestProperty("Authorization","Bearer ${config.apiKey}");connection.setRequestProperty("Content-Type","application/json; charset=utf-8")
        connection.setFixedLengthStreamingMode(body.size);connection.outputStream.use {it.write(body)}
        val code=connection.responseCode
        require(code==if(submit) 202 else 200) {when(code) {
            404->"服务器尚未安装任务状态新版，请先更新桥接。不会回退旧接口重新提交。"
            409->"电脑执行位正忙或编号内容冲突。请按原编号只读核对，不要直接重复任务。"
            else->"任务接口HTTP $code；请检查连接，稍后按原编号取回结果。"
        }}
        val raw=connection.inputStream.use {readBounded(it,256*1024)}.toString(Charsets.UTF_8);control.checkStopped()
        parseRemoteTaskView(JSONObject(raw),t)
    } finally {control.detach();connection.disconnect()}
}
internal suspend fun waitRemoteTask(config: ApiConfig,t: AssistantTask,control: ReplyControl,initial: RemoteTaskView?=null,progress: suspend (RemoteTaskView)->Unit): RemoteTaskView {
    var view=initial ?: requestRemoteTask(config,t,control)
    val deadline=System.nanoTime()+12L*60*1_000_000_000
    while(true) {
        control.checkStopped();progress(view)
        if(view.state!="running") return view
        require(System.nanoTime()<deadline) {"已停止本轮等待，可稍后按原编号继续取回；电脑任务没有被取消。"}
        delay(3000);control.checkStopped();view=requestRemoteTask(config,t,control)
    }
}
