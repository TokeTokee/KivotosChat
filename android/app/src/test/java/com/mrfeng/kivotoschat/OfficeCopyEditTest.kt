package com.mrfeng.kivotoschat

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.zip.ZipFile

class OfficeCopyEditTest {
    private val w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    private val word=researchZip(mapOf("word/document.xml" to """<w:document xmlns:w="$w"><w:body><w:p><w:r><w:rPr><w:b/></w:rPr><w:t>草莓</w:t></w:r><w:r><w:t>牛奶和草莓牛奶</w:t></w:r></w:p><w:sectPr/></w:body></w:document>""".toByteArray(),"word/media/image1.png" to byteArrayOf(1,2,3),"[Content_Types].xml" to "<Types/>".toByteArray()))
    private fun runCopy(bytes:ByteArray,ext:String,plan:OfficeCopyPlan,inspect:(File,File,OfficeCopyReport)->Unit){val dir=kotlin.io.path.createTempDirectory("office-edit").toFile();try{val source=File(dir,"原件.$ext");source.writeBytes(bytes);val target=File(dir,"副本.$ext");val r=editOfficeCopy(source,ext,plan,target);inspect(source,target,r)}finally{dir.deleteRecursively()}}
    private fun part(file:File,name:String)=ZipFile(file).use{z->z.getInputStream(z.getEntry(name)).readBytes()}
    private fun xml(file:File,name:String)=javax.xml.parsers.DocumentBuilderFactory.newInstance().apply{isNamespaceAware=true}.newDocumentBuilder().parse(part(file,name).inputStream())
    private fun book()=conversationWorkbook("库存",listOf(ReplyTable(listOf("商品","数量","编号"),listOf(listOf("草莓牛奶","12","001"),listOf("茶","3","002")))),"source")
    @Test fun editorUsesTheWorkbookSheetNameInsteadOfTheFilename(){
        val source=File.createTempFile("different-name-",".xlsx")
        try{
            source.writeBytes(book())
            assertEquals(listOf("表格1"),officeWorkbookSheetNames(source))
        }finally{source.delete()}
    }
    @Test fun replacementsAcrossWordRunsPreserveStylesMediaAndOriginal(){runCopy(word,"docx",OfficeCopyPlan(find="草莓牛奶",replacement="无糖茶")){source,target,r->assertEquals(2,r.changed);assertArrayEquals(word,source.readBytes());val doc=xml(target,"word/document.xml");assertEquals("无糖茶和无糖茶",doc.documentElement.textContent);assertEquals(1,doc.getElementsByTagNameNS(w,"b").length);assertArrayEquals(byteArrayOf(1,2,3),part(target,"word/media/image1.png"))}}
    @Test fun replacingWithEmptyTextReallyDeletesMatchingSpan(){runCopy(word,"docx",OfficeCopyPlan(find="草莓牛奶",replacement="")){_,target,r->assertEquals(2,r.changed);assertEquals("和",xml(target,"word/document.xml").documentElement.textContent)}}
    @Test fun longerReplacementsDontCorruptLaterRuns(){runCopy(word,"docx",OfficeCopyPlan(find="草莓牛奶",replacement="这是一杯更长的热茶")){_,target,_->assertEquals("这是一杯更长的热茶和这是一杯更长的热茶",xml(target,"word/document.xml").documentElement.textContent)}}
    @Test fun wordAppendKeepsSectionPropertiesAtEnd(){runCopy(word,"docx",OfficeCopyPlan(kind="append",append="补充建议\n每周检查库存")){_,target,r->assertEquals(2,r.changed);val body=xml(target,"word/document.xml").getElementsByTagNameNS(w,"body").item(0);assertEquals("sectPr",body.lastChild.localName);assertTrue(body.textContent.endsWith("补充建议每周检查库存"))}}
    @Test fun paragraphAlignmentPreservesTextRunsAndMedia(){
        runCopy(word,"docx",OfficeCopyPlan(kind="align",find="草莓牛奶",alignment="right")){source,target,r->
            assertEquals(1,r.changed)
            val doc=xml(target,"word/document.xml")
            val p=doc.getElementsByTagNameNS(w,"p").item(0)
            assertEquals("pPr",p.firstChild.localName)
            assertEquals("right",p.firstChild.firstChild.attributes.getNamedItemNS(w,"val").nodeValue)
            assertEquals("草莓牛奶和草莓牛奶",p.textContent)
            assertArrayEquals(part(source,"word/media/image1.png"),part(target,"word/media/image1.png"))
        }
    }
    @Test fun chartSeriesColorPreservesNumericValuesAndOtherSeries(){
        val c="http://schemas.openxmlformats.org/drawingml/2006/chart"
        val a="http://schemas.openxmlformats.org/drawingml/2006/main"
        val name="xl/charts/chart1.xml"
        val bytes=researchZip(mapOf(name to """<c:chartSpace xmlns:c="$c" xmlns:a="$a"><c:chart><c:plotArea><c:barChart><c:ser><c:idx val="0"/><c:order val="0"/><c:val><c:numLit><c:pt idx="0"><c:v>12</c:v></c:pt></c:numLit></c:val></c:ser><c:ser><c:idx val="1"/><c:order val="1"/><c:val><c:numLit><c:pt idx="0"><c:v>25</c:v></c:pt></c:numLit></c:val></c:ser></c:barChart></c:plotArea></c:chart></c:chartSpace>""".toByteArray()))
        runCopy(bytes,"xlsx",OfficeCopyPlan(kind="chart-color",seriesNumber=2,seriesColor="f06a80")){_,target,r->
            assertEquals(listOf(name),r.changedParts)
            val series=xml(target,name).getElementsByTagNameNS(c,"ser")
            assertEquals("12",series.item(0).textContent)
            assertEquals("25",series.item(1).textContent)
            assertEquals("spPr",series.item(1).childNodes.item(2).localName)
            assertEquals("F06A80",series.item(1).childNodes.item(2).firstChild.firstChild.attributes.getNamedItem("val").nodeValue)
        }
    }
    @Test fun chartValuesEditExistingLiteralPointOnly(){
        val c="http://schemas.openxmlformats.org/drawingml/2006/chart"
        val name="xl/charts/chart1.xml"
        val series="""<c:chartSpace xmlns:c="$c"><c:ser><c:val><c:numLit><c:pt idx="0"><c:v>12</c:v></c:pt><c:pt idx="1"><c:v>25</c:v></c:pt></c:numLit></c:val></c:ser></c:chartSpace>"""
        val plan=OfficeCopyPlan(kind="chart-value",chartPoint=2,value="-3.5")
        runCopy(researchZip(mapOf(name to series.toByteArray())),"xlsx",plan){_,target,_->
            val values=xml(target,name).getElementsByTagNameNS(c,"v")
            assertEquals(listOf("12","-3.5"),(0 until values.length).map{values.item(it).textContent})
        }
        val linked=series.replace("numLit","numRef")
        assertThrows(IllegalStateException::class.java){
            runCopy(researchZip(mapOf(name to linked.toByteArray())),"xlsx",plan){_,_,_->fail("linked series must be edited at its source")}
        }
    }
    @Test fun excelChartPointUpdatesSourceCellAndCacheTogether(){
        val c="http://schemas.openxmlformats.org/drawingml/2006/chart"
        val name="xl/charts/chart1.xml"
        val formula="'表格1'!\$B\$2:\$B\$3"
        val chart="""<c:chartSpace xmlns:c="$c"><c:ser><c:val><c:numRef><c:f>$formula</c:f><c:numCache><c:pt idx="0"><c:v>12</c:v></c:pt><c:pt idx="1"><c:v>3</c:v></c:pt></c:numCache></c:numRef></c:val></c:ser></c:chartSpace>"""
        val src=File.createTempFile("chart-workbook-",".xlsx")
        val parts=try{
            src.writeBytes(book())
            ZipFile(src).use { z -> z.entries().asSequence().associate { it.name to z.getInputStream(it).use { input -> input.readBytes() } } }
        }finally{src.delete()}
        runCopy(researchZip(parts+(name to chart.toByteArray())),"xlsx",OfficeCopyPlan(kind="chart-value",chartPoint=2,value="25")){_,target,report->
            assertEquals(setOf(name,"xl/workbook.xml","xl/worksheets/sheet1.xml"),report.changedParts.toSet())
            val values=xml(target,name).getElementsByTagNameNS(c,"v")
            assertEquals(listOf("12","25"),(0 until values.length).map{values.item(it).textContent})
            val cells=xml(target,"xl/worksheets/sheet1.xml").getElementsByTagNameNS("*","c")
            val row=(0 until cells.length).map{cells.item(it) as org.w3c.dom.Element}.single{it.getAttribute("r")=="B3"}
            assertEquals("25",row.textContent)
        }
    }
    @Test fun noMatchDoesNotCreateMisleadingOutput(){val dir=kotlin.io.path.createTempDirectory("no-match").toFile();try{val s=File(dir,"in.docx").apply{writeBytes(word)};val t=File(dir,"out.docx");assertThrows(IllegalArgumentException::class.java){editOfficeCopy(s,"docx",OfficeCopyPlan(find="找不到",replacement="新"),t)};assertFalse(t.exists())}finally{dir.deleteRecursively()}}
    @Test fun samePathIsNeverUsedForOutput(){val f=File.createTempFile("same-",".docx");try{f.writeBytes(word);assertThrows(IllegalArgumentException::class.java){editOfficeCopy(f,"docx",OfficeCopyPlan(find="牛奶",replacement="茶"),f)};assertArrayEquals(word,f.readBytes())}finally{f.delete()}}
    @Test fun workbookCellWritesTypedNumberKeepsStyleAndRequestsExcelRecalc(){runCopy(book(),"xlsx",OfficeCopyPlan(kind="cell",sheet="表格1",cell="B2",value="25")){_,target,_->val x=xml(target,"xl/worksheets/sheet1.xml");val cell=x.getElementsByTagNameNS("*","c").let{a->(0 until a.length).map{a.item(it) as org.w3c.dom.Element}.single{it.getAttribute("r")=="B2"}};assertEquals("2",cell.getAttribute("s"));assertEquals("n",cell.getAttribute("t"));assertEquals("25",cell.textContent);assertTrue(String(part(target,"xl/workbook.xml")).contains("fullCalcOnLoad=\"1\""))}}
    @Test fun workbookNewCellPreservesLeadingZerosAsText(){runCopy(book(),"xlsx",OfficeCopyPlan(kind="cell",sheet="表格1",cell="D5",value="0007")){_,target,_->val cells=xml(target,"xl/worksheets/sheet1.xml").getElementsByTagNameNS("*","c");val c=(0 until cells.length).map{cells.item(it) as org.w3c.dom.Element}.single{it.getAttribute("r")=="D5"};assertEquals("inlineStr",c.getAttribute("t"));assertEquals("0007",c.textContent)}}
    @Test fun formulaCellsAreNotSilentlyOverwritten(){val dir=kotlin.io.path.createTempDirectory("formula-keep").toFile();try{val s=File(dir,"in.xlsx").apply{writeBytes(book())};assertThrows(IllegalArgumentException::class.java){editOfficeCopy(s,"xlsx",OfficeCopyPlan(kind="cell",sheet="表格1",cell="B4",value="0"),File(dir,"out.xlsx"))}}finally{dir.deleteRecursively()}}
    @Test fun workbookTextReplacementDoesNotChangeNumericOrFormulaCells(){runCopy(book(),"xlsx",OfficeCopyPlan(find="草莓牛奶",replacement="热茶")){_,target,r->assertEquals(1,r.changed);val x=String(part(target,"xl/worksheets/sheet1.xml"));assertTrue(x.contains("热茶"));assertTrue(x.contains("SUM(B2:B3)"));assertTrue(x.contains(">12</v>"))}}
    @Test fun powerpointReplacementKeepsMastersAndOtherPackageParts(){val bytes=conversationPresentation("补货建议","# 牛奶\n草莓牛奶库存检查","来源");runCopy(bytes,"pptx",OfficeCopyPlan(find="草莓牛奶",replacement="热茶")){source,target,r->assertEquals(1,r.changed);assertTrue(String(part(target,"ppt/slides/slide1.xml")).contains("热茶"));assertArrayEquals(part(source,"ppt/slideMasters/slideMaster1.xml"),part(target,"ppt/slideMasters/slideMaster1.xml"))}}
    @Test fun optInCanEditNotesAndRichChartTitleWithoutTouchingSeries() {
        val a="http://schemas.openxmlformats.org/drawingml/2006/main"
        val c="http://schemas.openxmlformats.org/drawingml/2006/chart"
        val notes="<p:notes xmlns:p='ppt' xmlns:a='$a'><a:p><a:r><a:t>原题</a:t></a:r></a:p></p:notes>".toByteArray()
        val chart="<c:chartSpace xmlns:c='$c' xmlns:a='$a'><c:title><a:p><a:r><a:t>原题</a:t></a:r></a:p></c:title><c:ser><c:v>原题</c:v></c:ser></c:chartSpace>".toByteArray()
        val bytes=researchZip(mapOf("ppt/notesSlides/notesSlide1.xml" to notes,"ppt/charts/chart1.xml" to chart))
        runCopy(bytes,"pptx",OfficeCopyPlan(find="原题",replacement="新题",includeSupportingText=true)) { _,target,report ->
            assertEquals(2,report.changed)
            assertTrue(String(part(target,"ppt/notesSlides/notesSlide1.xml")).contains("新题"))
            val doc=xml(target,"ppt/charts/chart1.xml")
            assertEquals("新题",doc.getElementsByTagNameNS(c,"title").item(0).textContent)
            assertEquals("原题",doc.getElementsByTagNameNS(c,"v").item(0).textContent)
        }
    }
    @Test fun cellAddressesAreBoundedToRealExcelGrid(){val dir=kotlin.io.path.createTempDirectory("grid").toFile();try{val s=File(dir,"in.xlsx").apply{writeBytes(book())};assertThrows(IllegalArgumentException::class.java){editOfficeCopy(s,"xlsx",OfficeCopyPlan(kind="cell",sheet="表格1",cell="XFE1",value="4"),File(dir,"out.xlsx"))}}finally{dir.deleteRecursively()}}
    @Test fun chatEntryDoesNotMisrouteOrdinaryDiscussions(){assertTrue(officeCopyCommand("修改Office副本"));assertTrue(officeCopyCommand("编辑文档副本"));assertFalse(officeCopyCommand("为什么要修改文档副本呢"));assertFalse(officeCopyCommand("请直接删除原件"))}
    @Test fun recalculateUsesEditedInputsAndPreservesOriginalFormula() {
        runCopy(book(),"xlsx",OfficeCopyPlan(kind="cell",sheet="表格1",cell="B2",value="25",recalculateAfterEdit=true)) { source,target,report ->
            assertTrue(report.note.contains("已计算 1"))
            assertArrayEquals(book(),source.readBytes())
            val nodes=xml(target,"xl/worksheets/sheet1.xml").getElementsByTagNameNS("*","c")
            val formula=(0 until nodes.length).map { nodes.item(it) as org.w3c.dom.Element }.single { it.getAttribute("r")=="B4" }
            assertEquals("SUM(B2:B3)",formula.getElementsByTagNameNS("*","f").item(0).textContent)
            assertEquals("28",formula.getElementsByTagNameNS("*","v").item(0).textContent)
        }
    }
    @Test fun recalcSupportsCrossSheetRangesAndLeavesUnsupportedAndCyclesIntact() {
        val ns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
        val rel="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
        val pkg="http://schemas.openxmlformats.org/package/2006/relationships"
        val fixture=researchZip(mapOf(
            "xl/workbook.xml" to """<workbook xmlns="$ns" xmlns:r="$rel"><sheets><sheet name="采购表" r:id="A"/><sheet name="Results" r:id="B"/></sheets></workbook>""".toByteArray(),
            "xl/_rels/workbook.xml.rels" to """<Relationships xmlns="$pkg"><Relationship Id="A" Type="$rel/worksheet" Target="worksheets/sheet1.xml"/><Relationship Id="B" Type="$rel/worksheet" Target="worksheets/sheet2.xml"/></Relationships>""".toByteArray(),
            "xl/worksheets/sheet1.xml" to """<worksheet xmlns="$ns"><sheetData><row><c r="A1"><v>2</v></c><c r="B1"><v>4</v></c></row></sheetData></worksheet>""".toByteArray(),
            "xl/worksheets/sheet2.xml" to """<worksheet xmlns="$ns"><sheetData><row><c r="A1"><f>SUM('采购表'!A1:B1)*2</f><v>1</v></c><c r="B1"><f>IF(1,2,1/0)</f><v>99</v></c><c r="C1"><f>C1+1</f><v>42</v></c></row></sheetData></worksheet>""".toByteArray()
        ))
        runCopy(fixture,"xlsx",OfficeCopyPlan(kind="recalc")) { _,target,report ->
            val sheet=xml(target,"xl/worksheets/sheet2.xml")
            val values=sheet.getElementsByTagNameNS("*","v")
            assertEquals(listOf("12","2","42"),(0 until values.length).map { values.item(it).textContent })
            assertTrue(report.note.contains("另有 1"))
        }
    }
    @Test fun writeFixturesForIndependentOfficeReaders(){val root=File("C:/Users/MrFeng/Documents/Codex/2026-10-12/w1/work/office-copy-fixtures").apply{mkdirs()};val message=ChatMessage(text="# 库存\n\n|商品|数量|\n|---|---|\n|草莓牛奶|12|\n|茶|3|",mine=false);val arts=replyDeliveryArtifacts("库存",message,setOf("word","xlsx","pptx"));arts.forEach{a->val ext=a.name.substringAfterLast('.');val source=File(root,"source.$ext").apply{writeBytes(a.bytes)};editOfficeCopy(source,ext,OfficeCopyPlan(find="草莓牛奶",replacement="无糖茶"),File(root,"edited.$ext"))}}
}
