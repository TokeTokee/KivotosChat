package com.mrfeng.kivotoschat

import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal suspend fun continuationWorkshopWord(
    config:ApiConfig,data:JSONObject,currentScope:()->String,
    fetch:suspend(ApiConfig,JSONObject)->JSONObject=::workshopRpc,
    imageSize:suspend(ByteArray)->Pair<Int,Int> = {bytes->withContext(Dispatchers.IO){val b=android.graphics.BitmapFactory.Options().apply{inJustDecodeBounds=true};android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.size,b);b.outWidth to b.outHeight}}
):ByteArray{
    val ref=data.getJSONObject("origin");val source=ref.getString("scope");val job=data.getJSONObject("job")
    require(ref.getString("kind")=="workshop"&&ref.getString("id")==job.getString("id"))
    require(job.optString("displayState",job.optString("state")) in setOf("complete","repaired"))
    val all=job.getJSONArray("files");require(all.length() in 1..20)
    val files=(0 until all.length()).map{all.getJSONObject(it)}.filter{it.getString("name").substringAfterLast('.').lowercase() in setOf("png","jpg","jpeg","csv","txt","json")}
    require(files.size in 1..10&&files.sumOf{it.getLong("size")}<=4*1024*1024){"可汇总文件为1至10份、合计4MB以内；其他文件保留在原任务。"}
    val note=("来源任务："+job.getString("id")+"\n来源标题："+ref.getString("title")+"\n本报告仅汇集已经生成且校验通过的图片、表格和文字，不重新调用模型或执行程序。文本与CSV按汇总组件预览上限展示，完整文件请另存原产物。\n未纳入报告的文件："+(0 until all.length()).map{all.getJSONObject(it).getString("name")}.filter{name->files.none{it.getString("name")==name}}.joinToString("、").ifBlank{"无"}).toByteArray()
    val parts=mutableListOf(WorkflowReportPart(1,job.getString("id"),"来源说明.txt",researchHash(note),note))
    fun check(){require(hermesConfigScope(config)==source&&currentScope()==source){"服务器连接已变化，未混用来源。"}}
    check()
    for(file in files){
        check();val id=workshopArtifactJob(job,file)
        val value=fetch(config,JSONObject().put("action","artifact").put("id",id).put("idx",file.getInt("idx")));check()
        val bytes=workshopVerifiedBytes(value,file.getString("name"),file.getString("sha256"));require(bytes.size.toLong()==file.getLong("size")){"文件大小与原记录不同。"}
        val ext=file.getString("name").substringAfterLast('.').lowercase()
        val bounds=if(ext in setOf("png","jpg","jpeg"))imageSize(bytes)else 0 to 0
        if(ext in setOf("png","jpg","jpeg"))require(bounds.first in 1..8192&&bounds.second in 1..8192&&bounds.first.toLong()*bounds.second<=32000000){"图片尺寸不适合汇总，请保存原图查看。"}
        else Charsets.UTF_8.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(bytes))
        parts+=WorkflowReportPart(2,id,file.getString("name"),file.getString("sha256"),bytes,bounds.first,bounds.second)
    }
    check()
    return withContext(Dispatchers.Default){workflowWordReport(job.getString("id"),"原任务图表与数据汇总",parts,compact=true)}
}
