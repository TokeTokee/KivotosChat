package com.mrfeng.kivotoschat

import org.json.JSONObject
import org.json.JSONArray
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancel

internal suspend fun researchRefreshPair(read:suspend ()->JSONObject,analysis:suspend ()->JSONObject,publishRead:(JSONObject)->Unit,publishAnalysis:(JSONObject)->Unit,error:(String,Exception)->Unit)=coroutineScope{
    launch{try{publishRead(read())}catch(e:CancellationException){this@coroutineScope.cancel("刷新已取消",e);throw e}catch(e:Exception){error("读取",e)}}
    launch{try{publishAnalysis(analysis())}catch(e:CancellationException){this@coroutineScope.cancel("刷新已取消",e);throw e}catch(e:Exception){error("分析",e)}}
}

internal fun researchReadResult(job:JSONObject):JSONObject? = runCatching{
    if(job.optString("state")!="completed" || job.optString("kind") !in setOf("native-set","native-page","native-search"))return null
    val r=JSONObject(job.getString("output"));require(r.optString("schema")=="kivotos-hermes-native-result-v1"&&r.optString("operation")=="readset"&&!r.optBoolean("modelCalled",true))
    require(r.toString().length<=20000)
    val docs=r.getJSONArray("documents");require(docs.length() in 1..5)
    for(i in 0 until docs.length()){val d=docs.getJSONObject(i);require(d.optString("id")=="D${i+1}"&&d.has("content")&&Regex("[0-9a-f]{64}").matches(d.getString("sha256")))}
    if(job.optString("kind")=="native-search"){
        require(r.optString("searchScope")=="selected-copy-full-text")
        for(i in 0 until docs.length()){val d=docs.getJSONObject(i)
            require(d.opt("scanComplete") is Boolean && d.opt("matchCount") is Int && d.opt("shownMatches") is Int)
            require(d.getInt("matchCount")>=d.getInt("shownMatches") && d.getInt("shownMatches") in 0..12)
        }
    }
    r
}.getOrNull()

internal fun researchMergeJobs(latest:List<JSONObject>,queried:List<JSONObject>):List<JSONObject> =
    (queried+latest).distinctBy{it.optString("id")}.sortedByDescending{it.optDouble("created")}

internal fun researchWaitingLabel(job:JSONObject,worker:JSONObject):String {
    val state=job.optString("state")
    if(state!="queued")return hermesStateLabel(state)
    if(!worker.optBoolean("connected"))return "已排队 · 等待主电脑连接上线"
    if(job.optString("kind").startsWith("native")){
        val need=when(job.optString("kind")){"native-search"->6;"native-page"->5;else->4}
        if(worker.optInt("linkVersion")<need)return "已排队 · 电脑组件版本不足，需要v$need"
        if(worker.optJSONObject("nativeCatalog")?.optBoolean("ready")!=true)return "已排队 · 电脑原生读取组件尚未通过自检"
    }else if(!worker.optBoolean("ready"))return "已排队 · Hermes文字网关尚未就绪"
    return "已排队 · 等待电脑领取原任务"
}

internal fun newResearchFlow(owner:String,scope:String,question:String,readId:String,analysisId:String):JSONObject {
    listOf(readId,analysisId).forEach{require(UUID.fromString(it).toString()==it&&UUID.fromString(it).version()==4)}
    require(readId!=analysisId && owner.isNotBlank() && scope.isNotBlank() && question.trim().length in 1..1200)
    return JSONObject().put("id",readId).put("owner",owner).put("scope",scope).put("readId",readId).put("analysisId",analysisId).put("question",question.trim()).put("stage","reading").put("created",System.currentTimeMillis())
}

/** Pure decision: a durable analysis-submitting marker is never treated as permission to resubmit. */
internal fun researchFlowAction(run:JSONObject,read:JSONObject?,analysis:JSONObject?):String {
    val stage=run.getString("stage")
    if(stage in setOf("done","failed","cancelled","unknown"))return "none"
    val job=if(stage in setOf("analysis-submitting","analyzing","stopping-analysis"))analysis else read
    if(job==null)return "wait"
    require(job.getString("id")==run.getString(if(stage in setOf("analysis-submitting","analyzing","stopping-analysis"))"analysisId" else "readId"))
    val state=job.optString("state")
    if(stage.startsWith("stopping-"))return if(state in setOf("completed","failed","cancelled","interrupted","expired","unknown"))"cancelled" else "wait"
    if(state=="unknown")return "unknown"
    if(state in setOf("failed","cancelled","interrupted","expired"))return "failed"
    if(state!="completed")return "wait"
    if(stage=="reading")return if(researchReadResult(job)!=null)"prepare-analysis" else "failed"
    return if(job.optString("output").isNotBlank())"done" else "failed"
}
internal fun researchFlowLabel(stage:String)=when(stage){
    "reading"->"第1步：读取与定位资料"
    "analysis-submitting"->"第2步：分析提交已记录，核对原编号"
    "analyzing"->"第2步：等待Hermes分析结果"
    "done"->"两步已完成 · 可查看分析与导出报告"
    "failed"->"流程已停止 · 查看原任务错误"
    "cancelled"->"流程已停止，不再继续后续步骤"
    "unknown"->"结果未确认 · 不会自动重做"
    else->"正在核对停止请求，不再启动后续步骤"
}
internal fun researchMaySubmitAnalysis(run:JSONObject?)=run?.optString("stage")=="reading"
