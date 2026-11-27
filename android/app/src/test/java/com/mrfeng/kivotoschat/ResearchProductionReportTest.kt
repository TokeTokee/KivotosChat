package com.mrfeng.kivotoschat

import org.junit.Test
import org.junit.Assert.*
import org.json.JSONObject
import org.json.JSONArray
import kotlinx.coroutines.runBlocking
import java.util.UUID
import java.io.File
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

class ResearchProductionReportTest{
    private val cfg=ApiConfig(baseUrl="https://example.test",apiKey="a".repeat(40))
    private val identity="ade59854-1f0a-4ac8-a220-0b706f7de197"
    private val png=requireNotNull(javaClass.getResourceAsStream("/workflow-report-chart.png")).readBytes()
    private val csv="名称,值\nA,10\nB,20\n合计,30".toByteArray()
    private fun run():JSONObject{
        val read=UUID.randomUUID().toString();val analysis=UUID.randomUUID().toString()
        val source=JSONObject().put("schema","kivotos-hermes-native-result-v1").put("operation","readset").put("modelCalled",false).put("documents",JSONArray().put(JSONObject().put("id","D1").put("name","data.csv").put("sha256","a".repeat(64)).put("content","1|name,value\n2|A,10\n3|B,20")))
        val metadata=JSONArray().put(JSONObject().put("name","图表.png").put("idx",0).put("size",png.size).put("sha256",researchHash(png))).put(JSONObject().put("name","汇总.csv").put("idx",1).put("size",csv.size).put("sha256",researchHash(csv)))
        return newResearchFlow("role",hermesConfigScope(cfg),"分析数据并制作图表",read,analysis).put("stage","done").put("readResult",source).put("analysisJob",JSONObject().put("id",analysis).put("state","completed").put("output","A为10，B为20，合计30。[D1:2-3]"))
            .put("production",newResearchProduction("制作图表和CSV","cloud","android").put("id",identity).put("state","complete").put("job",JSONObject().put("id",identity).put("state","complete").put("files",metadata)))
    }
    private fun envelope(r:JSONObject)=JSONObject().put("sourceId",r.getString("readId")).put("result",r.getJSONObject("readResult"))
    private fun artifact(request:JSONObject):JSONObject{
        val image=request.getInt("idx")==0;val bytes=if(image)png else csv
        return JSONObject().put("name",if(image)"图表.png"else"汇总.csv").put("sha256",researchHash(bytes)).put("data",java.util.Base64.getEncoder().encodeToString(bytes))
    }
    private fun unzip(b:ByteArray)=buildMap<String,ByteArray>{ZipInputStream(ByteArrayInputStream(b)).use{z->while(true){val e=z.nextEntry ?: break;put(e.name,z.readBytes())}}}
    @Test fun realImageAndCsvAreEmbeddedWithoutAnotherModelCall()=runBlocking{
        val r=run();val requests=mutableListOf<JSONObject>()
        val result=researchProductionWord(cfg,r,envelope(r),{hermesConfigScope(cfg)},fetch={_,b->requests+=b;artifact(b)},imageSize={1100 to 720})
        assertTrue(requests.all{it.getString("action")=="artifact"});assertEquals(2,requests.size)
        val files=unzip(result);assertArrayEquals(png,files.getValue("word/media/image3.png"));val xml=files.getValue("word/document.xml").toString(Charsets.UTF_8);assertTrue(xml.contains("<w:tbl>"));assertTrue(xml.contains("合计"));assertTrue(xml.contains("A为10"))
        File("build/reports/research-production-sample.docx").apply{parentFile!!.mkdirs();writeBytes(result)}
        Unit
    }
    @Test fun changedArtifactBytesStopWordDelivery()=runBlocking{val r=run();try{researchProductionWord(cfg,r,envelope(r),{hermesConfigScope(cfg)},fetch={_,b->artifact(b).put("data",java.util.Base64.getEncoder().encodeToString("bad".toByteArray()))},imageSize={1100 to 720});fail()}catch(_:IllegalArgumentException){}}
    @Test fun unfinishedProductionDoesNotFetchOrDeliver()=runBlocking{val r=run();r.getJSONObject("production").put("state","running");try{researchProductionWord(cfg,r,envelope(r),{hermesConfigScope(cfg)},fetch={_,_->fail();JSONObject()},imageSize={0 to 0});fail()}catch(_:IllegalArgumentException){}}
    @Test fun serverChangeAfterFetchPreventsDelivery()=runBlocking{val r=run();var source=hermesConfigScope(cfg);try{researchProductionWord(cfg,r,envelope(r),{source},fetch={_,b->source="other";artifact(b)},imageSize={1100 to 720});fail()}catch(_:IllegalArgumentException){}}
    @Test fun repairArtifactUsesItsActualChildJobId()=runBlocking{val r=run();val child=UUID.randomUUID().toString();r.getJSONObject("production").getJSONObject("job").getJSONArray("files").getJSONObject(0).put("jobId",child);val used=mutableListOf<String>();researchProductionWord(cfg,r,envelope(r),{hermesConfigScope(cfg)},fetch={_,b->used+=b.getString("id");artifact(b)},imageSize={1100 to 720});assertEquals(child,used.first());assertEquals(identity,used.last())}
}
