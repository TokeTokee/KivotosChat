package com.mrfeng.kivotoschat

import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Assemble existing verified products; this never calls a model or executes the program again. */
internal suspend fun researchProductionWord(
    config:ApiConfig,run:JSONObject,envelope:JSONObject,currentScope:()->String,
    fetch:suspend (ApiConfig,JSONObject)->JSONObject=::workshopRpc,
    imageSize:suspend (ByteArray)->Pair<Int,Int> = {bytes->withContext(Dispatchers.IO){val b=android.graphics.BitmapFactory.Options().apply{inJustDecodeBounds=true};android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.size,b);b.outWidth to b.outHeight}}
):ByteArray{
    validateResearchDelivery(run,envelope)
    val production=run.getJSONObject("production");require(production.getString("state")=="complete")
    val job=production.getJSONObject("job");require(job.getString("id")==production.getString("id"))
    val files=job.getJSONArray("files");require(files.length() in 1..10)
    val parts=mutableListOf<WorkflowReportPart>()
    fun text(name:String,body:String){val b=body.toByteArray(Charsets.UTF_8);parts+=WorkflowReportPart(1,run.getString("analysisId"),name,researchHash(b),b)}
    text("研读分析.txt",run.getJSONObject("analysisJob").getString("output"))
    text("资料来源说明.txt",researchReport(run.getJSONObject("analysisJob"),envelope.getJSONObject("result")))
    val selected=(0 until files.length()).map{files.getJSONObject(it)}.filter{it.getString("name").substringAfterLast('.').lowercase() in setOf("png","jpg","jpeg","csv","txt","md","json","tsv")}
    require(selected.isNotEmpty()&&selected.sumOf{it.getLong("size")}<=4*1024*1024){"没有可汇编产物，或产物超过4MB。"}
    for(file in selected){
        require(hermesConfigScope(config)==currentScope()){"服务器已变化，未继续取文件。"}
        val identity=workshopArtifactJob(job,file)
        val response=fetch(config,JSONObject().put("action","artifact").put("id",identity).put("idx",file.getInt("idx")))
        val bytes=workshopVerifiedBytes(response,file.getString("name"),file.getString("sha256"))
        val size=if(file.getString("name").substringAfterLast('.').lowercase() in setOf("png","jpg","jpeg"))imageSize(bytes)else 0 to 0
        parts+=WorkflowReportPart(2,identity,file.getString("name"),file.getString("sha256"),bytes,size.first,size.second)
    }
    require(hermesConfigScope(config)==currentScope()){"服务器已变化，未使用旧来源继续。"}
    return withContext(Dispatchers.Default){workflowWordReport(production.getString("id"),"资料分析与图表报告",parts)}
}
