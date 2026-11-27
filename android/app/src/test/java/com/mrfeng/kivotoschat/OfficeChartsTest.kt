package com.mrfeng.kivotoschat

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

class OfficeChartsTest {
    private val table=ReplyTable(listOf("名称","数量","编号","金额"),listOf(listOf("苹果","12","001","25.5"),listOf("梨","3","002","-4")))
    private val text="## 库存报告\n\n|名称|数量|编号|金额|\n|---|---|---|---|\n|苹果|12|001|25.5|\n|梨|3|002|-4|\n\n需要补充梨。"
    private fun unzip(b:ByteArray):Map<String,ByteArray>{val m=linkedMapOf<String,ByteArray>();ZipInputStream(ByteArrayInputStream(b)).use{z->while(true){val e=z.nextEntry?:break;m[e.name]=z.readBytes()}};return m}
    @Test fun chartUsesOnlyFullNumericSeriesAndKeepsIdentifiersAsText(){val p=deliveryChartPlans(listOf(table)).single();assertEquals(listOf("数量","金额"),p.series.map{it.first});assertEquals(listOf("苹果","梨"),p.labels);assertEquals(listOf("25.5","-4"),p.series[1].second);assertEquals(listOf(1,3),p.columns)}
    @Test fun summaryRowsAreNotCountedTwice(){val p=deliveryChartPlans(listOf(table.copy(rows=table.rows+listOf(listOf("合计","15","","21.5"))))).single();assertEquals(2,p.labels.size);assertEquals(listOf("12","3"),p.series[0].second)}
    @Test fun middleSummaryDoesNotSilentlyDropLaterData(){val t=table.copy(rows=listOf(table.rows[0],listOf("合计","12","","25.5"),table.rows[1]));assertTrue(deliveryChartPlans(listOf(t)).isEmpty())}
    @Test fun nonNumericalMissingAndVeryLongChartsAreNotInvented(){val t=ReplyTable(listOf("名称","状态"),listOf(listOf("苹果","未知")));assertTrue(deliveryChartPlans(listOf(t)).isEmpty());assertTrue(deliveryChartPlans(listOf(table.copy(rows=List(51){table.rows[0]}))).isEmpty())}
    @Test fun excelNativeChartReferencesActualColumnsAndValues(){val m=unzip(withDeliveryCharts(conversationWorkbook("报告",listOf(table),"source"),"xlsx",deliveryChartPlans(listOf(table))));val chart=String(m.getValue("xl/charts/chart1.xml"));assertTrue(chart.contains("'表格1'!\$B\$2:\$B\$3"));assertTrue(chart.contains("'表格1'!\$D\$2:\$D\$3"));assertTrue(chart.contains("<c:v>25.5</c:v>"));assertTrue(String(m.getValue("xl/worksheets/sheet1.xml")).contains("chartDrawing"));assertTrue(m.containsKey("xl/drawings/_rels/drawing1.xml.rels"))}
    @Test fun wordChartIsInlineAndCarriesAnEditableWorkbook(){val m=unzip(withDeliveryCharts(conversationWord("报告",text,"source"),"word",deliveryChartPlans(listOf(table))));assertTrue(String(m.getValue("word/document.xml")).contains("<w:drawing>"));assertTrue(m.containsKey("word/embeddings/chart1.xlsx"));assertTrue(String(m.getValue("word/charts/chart1.xml")).contains("externalData"));assertTrue(String(m.getValue("word/_rels/document.xml.rels")).contains("charts/chart1.xml"))}
    @Test fun pptAddsChartSlidesWithoutRemovingOriginalText(){val base=conversationPresentation("报告",text,"source");val original=unzip(base).keys.count{Regex("ppt/slides/slide[0-9]+\\.xml").matches(it)};val m=unzip(withDeliveryCharts(base,"pptx",deliveryChartPlans(listOf(table))));assertEquals(original+1,m.keys.count{Regex("ppt/slides/slide[0-9]+\\.xml").matches(it)});assertTrue(m.containsKey("ppt/embeddings/chart1.xlsx"));assertTrue(String(m.getValue("ppt/presentation.xml")).contains("chartSlide1"))}
    @Test fun chartsCanBeTurnedOffForTheWholeDelivery(){val msg=ChatMessage(text=text,mine=false);for(f in replyDeliveryArtifacts("报告",msg,setOf("word","xlsx","pptx"),charts=false))assertTrue(unzip(f.bytes).keys.none{it.contains("/charts/")})}
    @Test fun noEligibleChartsLeavesOriginalPackageBytesUnchanged(){val base=conversationWord("普通","正文","source");assertArrayEquals(base,withDeliveryCharts(base,"word",emptyList()))}
    @Test fun everyRichPackageXmlIsWellFormed(){val factory=DocumentBuilderFactory.newInstance().apply{isNamespaceAware=true};for(f in replyDeliveryArtifacts("图表报告",ChatMessage(text=text,mine=false),setOf("word","xlsx","pptx")))for((path,b)in unzip(f.bytes))if(path.endsWith(".xml")||path.endsWith(".rels"))factory.newDocumentBuilder().parse(ByteArrayInputStream(b))}
    @Test fun multipleTablesRetainCorrectSheetRelationship(){val m=unzip(withDeliveryCharts(conversationWorkbook("报告",listOf(table,table),"source"),"xlsx",deliveryChartPlans(listOf(table,table))));assertTrue(String(m.getValue("xl/charts/chart2.xml")).contains("'表格2'!"));assertTrue(String(m.getValue("xl/worksheets/_rels/sheet2.xml.rels")).contains("drawing2.xml"))}
    @Test fun generateIndependentOfficeChartFixtures(){val root=File("C:/Users/MrFeng/Documents/Codex/2026-10-12/w1/work/charted-delivery-fixtures");root.mkdirs();for(f in replyDeliveryArtifacts("图表报告",ChatMessage(id="chart-source",text=text,mine=false),setOf("word","xlsx","pptx")))File(root,f.name).writeBytes(f.bytes)}
}
