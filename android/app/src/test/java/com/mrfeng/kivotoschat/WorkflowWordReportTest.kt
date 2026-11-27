package com.mrfeng.kivotoschat

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

class WorkflowWordReportTest {
    private val id="12bbd7aa-294d-4d93-ad0f-5434f50b5762"
    private fun part(name:String="结果.csv",bytes:ByteArray="名称,数值\nA,10\nB,20\n合计,30".toByteArray(),width:Int=0,height:Int=0)=WorkflowReportPart(1,id,name,MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it)},bytes,width,height)
    private fun unzip(bytes:ByteArray):Map<String,ByteArray> = buildMap {ZipInputStream(ByteArrayInputStream(bytes)).use{z->while(true){val e=z.nextEntry ?: break;put(e.name,z.readBytes())}}}
    @Test fun realCsvProducesValidPackageAndSourceRecords(){val files=unzip(workflowWordReport(id,"数据报告",listOf(part())));assertTrue(files.keys.containsAll(listOf("[Content_Types].xml","_rels/.rels","word/document.xml","word/styles.xml")));files.filterKeys{it.endsWith(".xml")||it.endsWith(".rels")}.forEach{(_,bytes)->DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(ByteArrayInputStream(bytes))};val xml=files.getValue("word/document.xml").toString(Charsets.UTF_8);assertTrue(xml.contains("<w:tbl>"));assertTrue(xml.contains("合计"));assertTrue(xml.contains(id));assertTrue(xml.contains(part().hash));assertFalse(xml.contains("TargetMode"))}
    @Test fun rfcCsvQuotedCommasAndMultiline(){assertEquals(listOf(listOf("a","b"),listOf("hello, world","two\nlines")),reportCsv("a,b\r\n\"hello, world\",\"two\nlines\""))}
    @Test fun malformedCsvCannotPretendSuccess(){assertThrows(IllegalArgumentException::class.java){reportCsv("a,b\n\"open,x")}}
    @Test fun xmlTextEscapesAndRemovesInvalidControls(){assertEquals("A&lt;&amp;&gt;🙂",reportXml("A<&>\u0001🙂"))}
    @Test fun tamperedFileStopsEntireReport(){assertThrows(IllegalArgumentException::class.java){workflowWordReport(id,"报告",listOf(part().copy(hash="0".repeat(64))))}}
    @Test fun unsupportedDocumentNotSilentlyIgnored(){assertThrows(IllegalArgumentException::class.java){workflowWordReport(id,"报告",listOf(part("other.docx")))}}
    @Test fun excessiveFilesRefused(){assertThrows(IllegalArgumentException::class.java){workflowWordReport(id,"报告",List(16){part()})}}
    @Test fun emptySelectionRefused(){assertThrows(IllegalArgumentException::class.java){workflowWordReport(id,"报告",emptyList())}}
    @Test fun tableLimitsAreExplicitAndFormulaIsText(){val data="名称,值\n"+(1..40).joinToString("\n"){"第${it}项,=1+1"};val xml=unzip(workflowWordReport(id,"数据报告",listOf(part(bytes=data.toByteArray())))).getValue("word/document.xml").toString(Charsets.UTF_8);assertTrue(xml.contains("前26行"));assertFalse(xml.contains("第40项"));assertTrue(xml.contains("=1+1"));assertFalse(xml.contains("<w:fldChar"))}
    @Test fun realChartEmbeddedAndSampleWritten(){
        val png=requireNotNull(javaClass.getResourceAsStream("/workflow-report-chart.png")).readBytes()
        val image=part("数据图表.png",png,1100,720)
        val report=workflowWordReport(id,"数据图表与汇总报告",listOf(part(),image.copy(step=2),part("说明.txt","数值来自原始CSV。图表展示A与B的数据。\n本段是产物原文。".toByteArray()).copy(step=2)))
        val files=unzip(report);assertArrayEquals(png,files.getValue("word/media/image2.png"));val xml=files.getValue("word/_rels/document.xml.rels").toString(Charsets.UTF_8);assertTrue(xml.contains("media/image2.png"));assertFalse(xml.contains("TargetMode=\"External\""))
        File("build/reports/workflow-report-sample.docx").apply{parentFile.mkdirs();writeBytes(report)}
    }
}
