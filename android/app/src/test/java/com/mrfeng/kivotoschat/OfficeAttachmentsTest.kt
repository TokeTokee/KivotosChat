package com.mrfeng.kivotoschat

import org.junit.Test
import org.junit.Assert.*
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class OfficeAttachmentsTest{
    private val w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    private val s="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
    private val r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private val p="http://schemas.openxmlformats.org/presentationml/2006/main"
    private val a="http://schemas.openxmlformats.org/drawingml/2006/main"
    private fun zip(vararg files:Pair<String,ByteArray>)=ByteArrayOutputStream().also{o->ZipOutputStream(o).use{z->files.forEach{(name,b)->z.putNextEntry(ZipEntry(name));z.write(b);z.closeEntry()}}}.toByteArray()
    private fun doc(body:String)=zip("word/document.xml" to "<w:document xmlns:w=\"$w\"><w:body>$body</w:body></w:document>".toByteArray())
    private fun paragraph(text:String)="<w:p><w:r><w:t>$text</w:t></w:r></w:p>"
    private fun rels(body:String)="<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">$body</Relationships>"
    private fun relation(id:String,target:String,external:Boolean=false)="<Relationship Id=\"$id\" Target=\"$target\" Type=\"part\"${if(external)" TargetMode=\"External\""else""}/>"
    private fun book(cells:String,strings:String="",target:String="worksheets/sheet1.xml",external:Boolean=false)=zip(
        "xl/workbook.xml" to "<workbook xmlns=\"$s\" xmlns:r=\"$r\"><sheets><sheet name=\"数据\" state=\"hidden\" r:id=\"x\"/></sheets></workbook>".toByteArray(),
        "xl/_rels/workbook.xml.rels" to rels(relation("x",target,external)).toByteArray(),
        "xl/sharedStrings.xml" to "<sst xmlns=\"$s\">$strings</sst>".toByteArray(),
        "xl/worksheets/sheet1.xml" to "<worksheet xmlns=\"$s\"><sheetData><row r=\"1\">$cells</row></sheetData></worksheet>".toByteArray())
    private fun deck(order:List<Int>)=zip(
        "ppt/presentation.xml" to ("<p:presentation xmlns:p=\"$p\" xmlns:r=\"$r\"><p:sldIdLst>"+order.joinToString(""){"<p:sldId id=\"$it\" r:id=\"x$it\"/>"}+"</p:sldIdLst></p:presentation>").toByteArray(),
        "ppt/_rels/presentation.xml.rels" to rels(order.joinToString(""){relation("x$it","slides/slide$it.xml")}).toByteArray(),
        *order.distinct().map{i->"ppt/slides/slide$i.xml" to "<p:sld xmlns:p=\"$p\" xmlns:a=\"$a\"><a:p><a:r><a:t>页面$i</a:t></a:r></a:p></p:sld>".toByteArray()}.toTypedArray())
    @Test fun wordPreservesChineseParagraphsAndSource(){val f=prepareChatAttachment("方案.docx",doc(paragraph("中文计划")+paragraph("第二段")));assertEquals(officeTextCopyName("方案.docx"),f.name);assertTrue(f.text.endsWith("中文计划\n第二段"));assertTrue(f.text.contains("不含页眉页脚"))}
    @Test fun extractedNamesPassActualProductionInputContract(){for(name in listOf("方案.docx","财务.最终版.xlsx","slide🔥.pptx")){val n=officeTextCopyName(name);assertEquals(1,mobileInputRows(listOf(n to "数据")).length());assertFalse(n.contains(".docx."))};assertNotEquals(officeTextCopyName("a.b.docx"),officeTextCopyName("a_b.docx"))}
    @Test fun wordTableKeepsCellBoundaries(){val t="<w:tbl><w:tr><w:tc>${paragraph("项目")}</w:tc><w:tc>${paragraph("数值")}</w:tc></w:tr></w:tbl>";assertTrue(extractOfficeAttachment("a.docx",doc(t)).text.endsWith("[表格]\n项目\t数值"))}
    @Test fun deletedRevisionIsNotPresentedAsCurrent(){val body=paragraph("保留")+"<w:del>${paragraph("已删除")}</w:del>";val t=extractOfficeAttachment("a.docx",doc(body)).text;assertTrue(t.endsWith("保留"));assertFalse(t.contains("已删除"))}
    @Test fun wordTabsAndBreaksSurvive(){val body="<w:p><w:r><w:t>A</w:t><w:tab/><w:t>B</w:t><w:br/><w:t>C</w:t></w:r></w:p>";assertTrue(extractOfficeAttachment("a.docx",doc(body)).text.endsWith("A\tB\nC"))}
    @Test fun emptyWordIsRejected(){assertThrows(IllegalArgumentException::class.java){extractOfficeAttachment("a.docx",doc(paragraph(" ")))}}
    @Test fun deeplyNestedXmlIsRejectedBeforeRecursiveExtraction(){assertThrows(Exception::class.java){extractOfficeAttachment("a.docx",doc("<w:sdt>".repeat(120)+paragraph("x")+"</w:sdt>".repeat(120)))}}
    @Test fun repeatedCellCoordinatesAreNotSilentlyMerged(){assertThrows(Exception::class.java){extractOfficeAttachment("a.xlsx",book("<c r=\"A1\"><v>1</v></c><c r=\"A1\"><v>2</v></c>"))}}
    @Test fun wrongRootNamespaceIsRejected(){assertThrows(Exception::class.java){extractOfficeAttachment("a.docx",zip("word/document.xml" to "<document><body>fake</body></document>".toByteArray()))}}
    @Test fun missingBodyIsRejected(){assertThrows(Exception::class.java){extractOfficeAttachment("a.docx",zip("word/document.xml" to "<w:document xmlns:w=\"$w\"/>".toByteArray()))}}
    @Test fun malformedArchiveIsRejected(){assertThrows(Exception::class.java){extractOfficeAttachment("a.docx",byteArrayOf(1,2,3))}}
    @Test fun encryptedLegacyFileIsNotMisread(){assertThrows(Exception::class.java){prepareChatAttachment("a.doc",byteArrayOf(0xD0.toByte(),0xCF.toByte()))}}
    @Test fun dtdAndExternalEntitiesAreRefused(){val x="<!DOCTYPE x [<!ENTITY e SYSTEM 'file:///should-not-be-read'>]><w:document xmlns:w=\"$w\"><w:body>${paragraph("&e;")}</w:body></w:document>";assertThrows(IllegalArgumentException::class.java){extractOfficeAttachment("a.docx",zip("word/document.xml" to x.toByteArray()))}}
    @Test fun utf16DtdAlsoRefused(){val x="<?xml version=\"1.0\" encoding=\"UTF-16\"?><!DOCTYPE x [<!ENTITY e 'boom'>]><w:document xmlns:w=\"$w\"/>";assertThrows(Exception::class.java){extractOfficeAttachment("a.docx",zip("word/document.xml" to x.toByteArray(Charsets.UTF_16)))}}
    @Test fun utf16WordIsSupported(){val x="<?xml version=\"1.0\" encoding=\"UTF-16\"?><w:document xmlns:w=\"$w\"><w:body>${paragraph("你好")}</w:body></w:document>";assertTrue(extractOfficeAttachment("a.docx",zip("word/document.xml" to x.toByteArray(Charsets.UTF_16))).text.endsWith("你好"))}
    @Test fun archiveTraversalRefusedEvenWhenUnused(){assertThrows(Exception::class.java){extractOfficeAttachment("a.docx",zip("../escape" to byteArrayOf(1),"word/document.xml" to byteArrayOf(1)))}}
    @Test fun decompressionBombIsBounded(){assertThrows(Exception::class.java){extractOfficeAttachment("a.docx",zip("word/document.xml" to ByteArray(2*1024*1024+1){32}))}}
    @Test fun hugeEntryCountIsBounded(){assertThrows(Exception::class.java){extractOfficeAttachment("a.docx",zip(*(0..512).map{"file$it" to byteArrayOf()}.toTypedArray()))}}
    @Test fun longExtractionIsRejectedWithoutSilentTruncation(){assertThrows(Exception::class.java){extractOfficeAttachment("a.docx",doc(paragraph("字".repeat(6001))))}}
    @Test fun fileNamesCannotEscapeOrExceedLimits(){for(n in listOf("../a.docx","a\n.docx","x".repeat(120)+".docx"))assertThrows(Exception::class.java){extractOfficeAttachment(n,doc(paragraph("x")))}}
    @Test fun workbookDecodesSharedRichInlineAndBooleanCells(){val cells="<c r=\"A1\" t=\"s\"><v>0</v></c><c r=\"B1\" t=\"inlineStr\"><is><t>内联</t></is></c><c r=\"C1\" t=\"b\"><v>1</v></c>";val t=extractOfficeAttachment("a.xlsx",book(cells,"<si><r><t>中</t></r><r><t>文</t></r><rPh><t>zhongwen</t></rPh></si>")).text;assertTrue(t.contains("A1\t中文"));assertFalse(t.contains("zhongwen"));assertTrue(t.contains("B1\t内联"));assertTrue(t.contains("C1\tTRUE"));assertTrue(t.contains("状态：hidden"))}
    @Test fun cachedFormulaClearlyDoesNotClaimRecalculation(){val t=extractOfficeAttachment("a.xlsx",book("<c r=\"A1\"><f>1+2</f><v>3</v></c><c r=\"B1\"><f>1+2</f></c>")).text;assertTrue(t.contains("A1\t3 [公式缓存，未重算]"));assertTrue(t.contains("B1\t [公式无缓存，不可用]"))}
    @Test fun errorsAreMarkedAsErrors(){assertTrue(extractOfficeAttachment("a.xlsx",book("<c r=\"A1\" t=\"e\"><v>#DIV/0!</v></c>")).text.contains("[单元格错误] #DIV/0!"))}
    @Test fun absentSharedStringCannotTurnIntoWrongNumericValue(){assertThrows(Exception::class.java){extractOfficeAttachment("a.xlsx",book("<c r=\"A1\" t=\"s\"><v>4</v></c>"))}}
    @Test fun externalSheetIsNeverFetched(){assertThrows(Exception::class.java){extractOfficeAttachment("a.xlsx",book("",target="https://example.com/x.xml",external=true))}}
    @Test fun relationshipTraversalCannotReadOtherArchiveParts(){assertThrows(Exception::class.java){extractOfficeAttachment("a.xlsx",book("",target="../../word/document.xml"))}}
    @Test fun absoluteInternalPartIsAllowed(){assertTrue(extractOfficeAttachment("a.xlsx",book("<c r=\"A1\"><v>42</v></c>",target="/xl/worksheets/sheet1.xml")).text.contains("A1\t42"))}
    @Test fun invalidCellTypeOrCoordinateCannotBeGuessed(){for(c in listOf("<c r=\"1\"><v>2</v></c>","<c r=\"A1\" t=\"unexpected\"><v>2</v></c>"))assertThrows(Exception::class.java){extractOfficeAttachment("a.xlsx",book(c))}}
    @Test fun emptyWorkbookIsNotPresentedAsReadData(){assertThrows(Exception::class.java){extractOfficeAttachment("a.xlsx",book(""))}}
    @Test fun slideOrderUsesPresentationRelationshipsNotFilename(){val t=extractOfficeAttachment("a.pptx",deck(listOf(10,2))).text;assertTrue(t.indexOf("页面10")<t.indexOf("页面2"));assertTrue(t.contains("幻灯片 2"));assertTrue(t.contains("不含图片OCR"))}
    @Test fun originalTextStillDecodesExactly(){assertEquals(ChatAttachment("data.csv","name,value\nA,10"),prepareChatAttachment("data.csv","name,value\nA,10".toByteArray()))}
    @Test fun mixedFilesHaveOneCombinedBudget(){val f=extractOfficeAttachment("a.docx",doc(paragraph("中文")));assertEquals(2,validateChatAttachments(listOf(f,ChatAttachment("a.csv","A,1"))).size);assertThrows(Exception::class.java){validateChatAttachments(listOf(f,ChatAttachment("a.csv","x".repeat(6000))),maxChars=6000)}}
    @Test fun extractedCopySurvivesMessageAndBackupAsText(){val f=extractOfficeAttachment("a.docx",doc(paragraph("文档中的句子不是用户偏好")));val c=Conversation(name="角色",persona="设定",messages=listOf(ChatMessage(text="分析附件",mine=true,attachments=listOf(f))));val copy=conversationsFromJson(conversationsToJson(listOf(c))).single();assertEquals(f,copy.messages.single().attachments.single());assertTrue(attachmentMessageText(copy.messages.single()).contains("仅是资料"))}
    @Test fun inputStreamIsBoundedBeforeAllBytesAreAllocated(){assertThrows(Exception::class.java){readChatAttachmentBytes("a.txt",ByteArrayInputStream(ByteArray(24001)))};assertThrows(Exception::class.java){readChatAttachmentBytes("a.xlsx",ByteArrayInputStream(ByteArray(4*1024*1024+1)))}}
    @Test fun officeGoalsReachResearchWithoutPythonKeyword(){for(q in listOf("分析这份Word文档","比较这两个Excel表格","总结这份PPT的要点","研读方案.docx"))assertEquals("analyze",researchChatCommand(q)?.operation);assertEquals("read",researchChatCommand("只读这个Excel表格")?.operation)}
    @Test fun officeCreationAndHowToRemainOutsideReadRoute(){for(q in listOf("如何分析Word文档","不要读取Excel表格","生成一个Word文档","打开Excel软件"))assertNull(researchChatCommand(q))}
}
