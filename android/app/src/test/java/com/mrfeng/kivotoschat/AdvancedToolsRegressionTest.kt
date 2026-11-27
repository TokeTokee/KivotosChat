package com.mrfeng.kivotoschat

import org.apache.poi.hssf.usermodel.HSSFWorkbook
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.zip.ZipFile

class AdvancedToolsRegressionTest {
    @Test fun chartTitleAndLegendKeepOriginalSeries() {
        val ns = "http://schemas.openxmlformats.org/drawingml/2006/chart"
        val drawing = "http://schemas.openxmlformats.org/drawingml/2006/main"
        val part = "xl/charts/chart1.xml"
        val data = """<c:chartSpace xmlns:c="$ns"><c:chart><c:plotArea>
            <c:barChart><c:ser><c:val><c:numLit><c:pt idx="0"><c:v>21</c:v></c:pt></c:numLit></c:val></c:ser></c:barChart>
            </c:plotArea><c:plotVisOnly val="1"/></c:chart></c:chartSpace>"""
        val source = File.createTempFile("chart-src-", ".xlsx")
        val output = File.createTempFile("chart-out-", ".xlsx")
        try {
            source.writeBytes(researchZip(mapOf(part to data.toByteArray())))
            fun verify(plan: OfficeCopyPlan, check: (org.w3c.dom.Document) -> Unit) {
                editOfficeCopy(source,"xlsx",plan,output)
                ZipFile(output).use { zip ->
                    val xml = zip.getInputStream(zip.getEntry(part)).use { parseOfficeXml(it.readBytes()) }
                    assertEquals("21",xml.getElementsByTagNameNS(ns,"v").item(0).textContent)
                    check(xml)
                }
            }
            verify(OfficeCopyPlan(kind="chart-title",value="库存")) {
                assertEquals("库存",it.getElementsByTagNameNS(drawing,"t").item(0).textContent)
            }
            verify(OfficeCopyPlan(kind="chart-legend",legend="bottom")) {
                assertEquals("b",it.getElementsByTagNameNS(ns,"legendPos").item(0).attributes.getNamedItem("val").nodeValue)
            }
            verify(OfficeCopyPlan(kind="chart-labels",showLabels=true)) {
                assertEquals("1",it.getElementsByTagNameNS(ns,"showVal").item(0).attributes.getNamedItem("val").nodeValue)
            }
        } finally { source.delete(); output.delete() }
    }

    @Test fun legacyXlsReadsActualUnicodeCells() {
        val tmp = File.createTempFile("legacy-xls-", ".xls")
        try {
            HSSFWorkbook().use { book ->
                book.createSheet("测试库存").createRow(0).apply {
                    createCell(0).setCellValue("草莓牛奶")
                    createCell(1).setCellValue(14.0)
                }
                tmp.outputStream().use { book.write(it) }
            }
            assertTrue(extractLegacyOffice(tmp, "xls").contains("草莓牛奶"))
            assertTrue(supportedDocumentName("原表.xls"))
        } finally { tmp.delete() }
    }

    @Test fun subtitleUsesActualTimestampsAndRejectsInvalidOrdering() {
        val raw = """{"text":"你好","segments":[{"start":0.123, "end":2.6,"text":"你好"}]}"""
        assertEquals("1\n00:00:00,123 --> 00:00:02,600\n你好\n\n", transcriptionResult(raw).subtitles)
        assertNull(transcriptionResult("""{"text":"仅文本"}""").subtitles)
        assertThrows(IllegalArgumentException::class.java) {
            transcriptionResult(raw.replace("2.6", "0.01"))
        }
        assertThrows(IllegalArgumentException::class.java) { transcriptionEndpoint("https://fake@sample.test/audio/transcriptions") }
    }

    @Test fun hermesChoosesKnownToolAndRejectsWrongArtifactBytes() {
        val plan = parseNativeDeliveryPlan("""{"tool":"markdown","text":"# 报告"}""")
        val data = plan.text.toByteArray()
        val raw = org.json.JSONObject().put("schema","kivotos-hermes-delivery-v1").put("name",plan.name)
            .put("text",plan.text).put("size",data.size).put("sha256",researchHash(data))
        assertArrayEquals(data, verifyNativeDelivery(raw.toString(),plan).bytes)
        assertThrows(IllegalArgumentException::class.java) { verifyNativeDelivery(raw.put("size",1).toString(),plan) }
        assertThrows(IllegalStateException::class.java) { parseNativeDeliveryPlan("""{"tool":"shell","text":"拒绝"}""") }
    }

    @Test fun wordSectionPreservesUnchangedPartsAndPlacesPageBreakBeforeHeading() {
        val ns = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
        val original = researchZip(mapOf(
            "word/document.xml" to """<w:document xmlns:w="$ns"><w:body><w:sectPr/></w:body></w:document>""".toByteArray(),
            "word/media/image1.png" to byteArrayOf(2, 3)))
        val source = File.createTempFile("section-src-", ".docx")
        val output = File.createTempFile("section-out-", ".docx")
        try {
            source.writeBytes(original)
            editOfficeCopy(source,"docx", OfficeCopyPlan(kind="word-section",find="结论",append="材料整理",pageBreak=true), output)
            ZipFile(output).use { zip ->
                val xml = zip.getInputStream(zip.getEntry("word/document.xml")).use { parseOfficeXml(it.readBytes()) }
                assertEquals(1,xml.getElementsByTagNameNS(ns,"pageBreakBefore").length)
                assertEquals("sectPr",xml.getElementsByTagNameNS(ns,"body").item(0).lastChild.localName)
                assertArrayEquals(byteArrayOf(2,3),zip.getInputStream(zip.getEntry("word/media/image1.png")).use { it.readBytes() })
            }
            assertArrayEquals(original,source.readBytes())
        } finally { source.delete(); output.delete() }
    }
}
