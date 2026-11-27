package com.mrfeng.kivotoschat

import org.junit.Test
import org.junit.Assert.*
import org.json.JSONObject
import org.json.JSONArray
import kotlinx.coroutines.runBlocking
import java.util.zip.ZipInputStream
import java.io.ByteArrayInputStream
import java.io.File

class ChatContinuationReportTest{
    private fun unzip(bytes:ByteArray)=buildMap<String,ByteArray>{ZipInputStream(ByteArrayInputStream(bytes)).use{z->while(true){val e=z.nextEntry ?: break;put(e.name,z.readBytes())}}}
    @Test fun actualImagesTablesAndSourceHashesBecomeCompactWord()=runBlocking{
        val f=ContinuationFixture();val bytes=continuationWorkshopWord(f.cfg,f.data(),{f.source},f::rpc){1100 to 720}
        assertTrue(f.requests.all{it.getString("action")=="artifact"});assertEquals(2,f.requests.size)
        val files=unzip(bytes);assertTrue(files.values.any{it.contentEquals(f.png)});val xml=files.getValue("word/document.xml").toString(Charsets.UTF_8)
        assertTrue(xml.contains("<w:tbl>"));assertTrue(xml.contains("合计"));assertTrue(xml.contains(researchHash(f.text.toByteArray())));assertFalse(xml.contains("w:type=\"page\""));assertTrue(xml.contains("原任务图表与数据汇总"))
        File("build/reports/chat-continuation-sample.docx").apply{parentFile!!.mkdirs();writeBytes(bytes)}
        Unit
    }
    @Test fun changedArtifactBytesCannotBeReportedAsVerified()=runBlocking{val f=ContinuationFixture();try{continuationWorkshopWord(f.cfg,f.data(),{f.source},{c,b->f.rpc(c,b).put("data",java.util.Base64.getEncoder().encodeToString("tampered".toByteArray()))}){1100 to 720};fail()}catch(_:IllegalArgumentException){}}
    @Test fun metadataSizeMismatchCannotBeIgnored()=runBlocking{val f=ContinuationFixture();f.job.getJSONArray("files").getJSONObject(0).put("size",1);try{continuationWorkshopWord(f.cfg,f.data(),{f.source},f::rpc){1100 to 720};fail()}catch(_:IllegalArgumentException){}}
    @Test fun anotherJobCannotBeAttachedToSelectedSource()=runBlocking{val f=ContinuationFixture();val d=f.data();d.getJSONObject("origin").put("id",f.child);try{continuationWorkshopWord(f.cfg,d,{f.source},f::rpc){1100 to 720};fail()}catch(_:IllegalArgumentException){};assertTrue(f.requests.isEmpty())}
    @Test fun incompleteJobDoesNotProduceWord()=runBlocking{val f=ContinuationFixture();f.job.put("state","unknown");try{continuationWorkshopWord(f.cfg,f.data(),{f.source},f::rpc){1100 to 720};fail()}catch(_:IllegalArgumentException){};assertTrue(f.requests.isEmpty())}
    @Test fun serverChangeDuringFetchCannotMixReports()=runBlocking{val f=ContinuationFixture();var source=f.source;try{continuationWorkshopWord(f.cfg,f.data(),{source},{c,b->f.rpc(c,b).also{source="other"}}){1100 to 720};fail()}catch(_:IllegalArgumentException){};assertEquals(1,f.requests.size)}
    @Test fun oversizedImageIsNotDecodedIntoAReport()=runBlocking{val f=ContinuationFixture();try{continuationWorkshopWord(f.cfg,f.data(),{f.source},f::rpc){100000 to 100000};fail()}catch(_:IllegalArgumentException){}}
    @Test fun repairedArtifactKeepsItsChildIdentity()=runBlocking{val f=ContinuationFixture();f.job.put("displayState","repaired");f.job.getJSONArray("files").getJSONObject(0).put("jobId",f.child);continuationWorkshopWord(f.cfg,f.data(),{f.source},f::rpc){1100 to 720};assertEquals(f.child,f.requests.first().getString("id"));assertEquals(f.id,f.requests.last().getString("id"))}
    @Test fun noSupportedFilesDoesNotCreateAnEmptyReport()=runBlocking{val f=ContinuationFixture();f.job.put("files",JSONArray().put(f.file("原文件.pdf","pdf".toByteArray(),0)));try{continuationWorkshopWord(f.cfg,f.data(),{f.source},f::rpc){1100 to 720};fail()}catch(_:IllegalArgumentException){};assertTrue(f.requests.isEmpty())}
    @Test fun generatedPackageHasNoExternalImageRelationship()=runBlocking{val f=ContinuationFixture();val files=unzip(continuationWorkshopWord(f.cfg,f.data(),{f.source},f::rpc){1100 to 720});assertFalse(files.getValue("word/_rels/document.xml.rels").toString(Charsets.UTF_8).contains("TargetMode=\"External\""))}
}
