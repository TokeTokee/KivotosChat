package com.mrfeng.kivotoschat

import androidx.compose.runtime.*
import androidx.compose.material3.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import org.json.JSONObject
import org.json.JSONArray
import java.nio.charset.CodingErrorAction
import kotlinx.coroutines.launch

internal data class WorkshopPlanStep(val title:String,val goal:String)
internal data class WorkshopPlan(val steps:List<WorkshopPlanStep>,val note:String)
internal fun parseWorkshopPlan(raw:String):WorkshopPlan {
    val data=replyObject(raw);val rows=data.getJSONArray("steps")
    require(rows.length() in 0..5){"规划最多5项独立任务。"}
    val steps=(0 until rows.length()).map {i->val step=rows.getJSONObject(i);require(step.opt("title") is String&&step.opt("goal") is String);WorkshopPlanStep(step.getString("title").trim(),step.getString("goal").trim()).also {require(it.title.length in 1..80&&it.goal.length in 1..1600)}}
    require(steps.map {it.goal}.distinct().size==steps.size){"规划含重复任务，请核对。"}
    require(!data.has("note")||data.opt("note") is String)
    require(steps.isNotEmpty()||data.optString("note").isNotBlank()){ "无法规划时必须给出原因。" }
    return WorkshopPlan(steps,data.optString("note").take(1000))
}
internal fun workshopHermesContext(c:Conversation):String=JSONObject().put("role",c.name).put("persona",rolePersona(c).take(3000)).put("members",membersToJson(c.members.take(5))).put("memories",eligibleRoleMemories(c).filter {it.enabled}.take(12).joinToString("\n"){memoryLine(it)}.take(3000)).toString().take(8000)
internal fun workshopGenerationLabel(job:JSONObject):String = if(job.optString("generationBackend")=="hermes") "编写：主电脑Hermes · "+when(job.optString("hermesGenerationState")){"queued"->if(job.optBoolean("hermesOnline"))"等待Hermes领取" else "等待主电脑Hermes上线，尚未编写";"dispatching","running"->"正在编写";"completed"->"已返回程序结果";"unknown"->"原编写结果未确认，不重建";else->job.optString("hermesGenerationState")} else "编写：原云端模型"
internal fun workshopEvidenceFingerprint(job:JSONObject):String {
    val files=job.getJSONArray("files")
    return job.getString("id")+":"+(0 until files.length()).joinToString("|"){val f=files.getJSONObject(it);workshopArtifactJob(job,f)+":"+f.getInt("idx")+":"+f.getString("name")+":"+f.getString("sha256")}
}
internal fun workshopReviewVersionMatches(before:JSONObject,after:JSONObject)=after.optString("displayState",after.optString("state")) in setOf("complete","repaired")&&workshopEvidenceFingerprint(before)==workshopEvidenceFingerprint(after)
internal fun workshopReadableFile(name:String)=name.substringAfterLast('.').lowercase() in setOf("txt","csv","json","md","tsv")
internal fun workshopTextBytes(bytes:ByteArray)=Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(bytes)).toString()
@Composable internal fun WorkshopTextPreview(config:ApiConfig,jobId:String,file:JSONObject) {
    var text by remember(companionSourceKey(config),jobId,file.optString("sha256")){mutableStateOf<String?>(null)}
    var loading by remember{mutableStateOf(false)};val scope=rememberCoroutineScope()
    TextButton(enabled=!loading,onClick={if(text!=null)text=null else scope.launch {loading=true;try{
        val value=workshopRpc(config,JSONObject().put("action","artifact").put("id",jobId).put("idx",file.getInt("idx")))
        text=workshopTextBytes(workshopVerifiedBytes(value,file.getString("name"),file.getString("sha256"))).take(8000)
    }catch(e:Exception){text=e.message ?: "预览未完成"}finally{loading=false}}}){Text(if(loading)"读取原文件…" else if(text==null)"预览文本／CSV" else "收起预览")}
    text?.let {SelectionContainer {Text(it)}}
}
