package com.mrfeng.kivotoschat
import org.junit.Test
import org.junit.Assert.*
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DocumentImportsTest{
    @get:Rule val folder=TemporaryFolder()
    @Test fun selectedZipMemberReadsActualTextWithArchiveProvenance() {
        val source = pkg("a/report.txt" to "甲方计划", "b/report.txt" to "乙方计划", "a/run.exe" to "binary")
        val store = ResourceFileStore(folder.newFolder())
        val limits = ResourceCapacity()
        val archive = source.inputStream().use { store.import("项目.zip", it, limits, free = { 256 * MIB }) }
        assertEquals(listOf("a/report.txt", "b/report.txt"), archiveMembers(store.file(archive),archive.name,limits).map { it.path })
        val member = importArchiveMember(store, archive, "b/report.txt", limits)
        val window = archiveSourceWindow(documentTextWindow(member, store.file(member), 0, 100), archive, listOf("b/report.txt"))
        assertTrue(window.attachment.text.contains("项目.zip / b/report.txt"))
        assertTrue(window.attachment.text.endsWith("乙方计划"))
        assertFalse(window.attachment.text.contains("甲方计划"))
        assertThrows(IllegalArgumentException::class.java) { archiveMembers(pkg("../report.txt" to "outside"),"bad.zip",limits) }
    }
    private fun file(bytes:ByteArray)=folder.newFile().apply{writeBytes(bytes)}
    private fun pkg(vararg entries:Pair<String,String>)=file(ByteArrayOutputStream().also{out->ZipOutputStream(out).use{z->entries.forEach{(name,text)->z.putNextEntry(ZipEntry(name));z.write(text.toByteArray());z.closeEntry()}}}.toByteArray())
    @Test fun registryAcceptsCommonDocumentsAndSources(){for(n in listOf("a.PDF","a.docx","a.xlsx","a.pptx","a.odt","a.ods","a.odp","a.epub","a.html","a.htm","a.xhtml","a.rtf","a.yaml","a.jsonl","a.ipynb","a.kt","a.ps1","a.srt","a.eml","a.ics","a.vcf","a.zip","a.rar","a.7z","a.png","a.jpg","README",".env"))assertTrue(n,supportedDocumentName(n));assertTrue(readableTextExtensions.size>40)}
    @Test fun legacyOfficeHasAnExplicitReaderAndExecutablesAreRejected() {
        for (file in listOf("a.doc", "a.xls", "a.ppt")) {
            assertTrue(file, supportedDocumentName(file))
            assertFalse(file, file.substringAfterLast('.') in readableTextExtensions)
        }
        for (file in listOf("a.exe","a.dll")) assertFalse(file, supportedDocumentName(file))
    }
    @Test fun utf8AndUtf16AndChineseLegacyEncodingsAreDetected(){for(cs in listOf(Charsets.UTF_8,Charsets.UTF_16LE,Charsets.UTF_16BE,java.nio.charset.Charset.forName("GB18030"))){val body=(if(cs==Charsets.UTF_16LE||cs==Charsets.UTF_16BE)"\uFEFF"else"")+"中文内容测试";val f=file(body.toByteArray(cs));val row=LocalResourceFile("id","source.txt",f.length(),"sha",0);assertTrue(documentTextWindow(row,f,0,1000).attachment.text.endsWith("中文内容测试"))}}
    @Test fun textWindowsPreserveEmojiAndExplicitPartialStatus(){val f=file(("x".repeat(99)+"😀中文").toByteArray());val row=LocalResourceFile("id","source.py",f.length(),"hash",0);val w=documentTextWindow(row,f,0,100);assertEquals(99L,w.next);assertTrue(w.partial);assertTrue(w.attachment.text.contains("不能当作已读全文"));assertTrue(documentTextWindow(row,f,w.next!!,100).attachment.text.endsWith("😀中文"))}
    @Test fun nullBytesAreRejectedAsBinary(){val f=file(byteArrayOf(1,0,2,0));assertThrows(Exception::class.java){documentTextWindow(LocalResourceFile("id","a.txt",4,"h",0),f,0,100)}}
    @Test fun htmlExtractsBodyWithoutScriptsOrRemoteLoads(){val text=htmlDocumentText("<html><head><style>secret-css</style></head><body><h1>标题</h1><p>中文 &amp; 内容</p><script>secret-script()</script><iframe src='https://example.com/private'>external</iframe><img src='https://example.com/x.png'></body></html>");assertTrue(text.contains("标题"));assertTrue(text.contains("中文 & 内容"));assertFalse(text.contains("secret"));assertFalse(text.contains("external"))}
    @Test fun malformedHtmlStillReadsText(){assertTrue(htmlDocumentText("<p>第一段<b>粗体<p>第二段").contains("第二段"))}
    @Test fun rtfUnicodeFallbackDoesNotDuplicateQuestionMarks(){assertEquals("你好\n测试",rtfDocumentText("{\\rtf1\\ansi\\uc1 \\u20320?\\u22909?\\par 测试}"))}
    @Test fun rtfCodepageEscapesDecodeChinese(){assertEquals("中文",rtfDocumentText("{\\rtf1\\ansi\\ansicpg936 \\'d6\\'d0\\'ce\\'c4}"))}
    @Test fun rtfSkipsPicturesFontsAndObjectInstructions(){assertEquals("正文\t结束",rtfDocumentText("{\\rtf1{\\fonttbl hidden-font}{\\pict hidden-image}{\\object hidden-object}正文\\tab 结束}"))}
    @Test fun rtfEscapedBracesAndSlashSurvive(){assertEquals("{a}\\b",rtfDocumentText("{\\rtf1 \\{a\\}\\\\b}"))}
    @Test fun brokenRtfIsRejected(){for(s in listOf("not rtf","{\\rtf1 broken","{\\rtf1\\bin999 abc}"))assertThrows(Exception::class.java){rtfDocumentText(s)}}
    @Test fun odtKeepsParagraphOrder(){val f=pkg("content.xml" to "<office:document-content xmlns:office='o' xmlns:text='t'><office:body><office:text><text:h>标题</text:h><text:p>第一段</text:p><text:p>第二段</text:p></office:text></office:body></office:document-content>");val t=packageDocumentText(f,"odt",100000);assertTrue(t.indexOf("第一段")<t.indexOf("第二段"))}
    @Test fun odsShowsCachedFormulaAndRepeatsWithoutExpanding(){val f=pkg("content.xml" to "<office:document-content xmlns:office='o' xmlns:table='b' xmlns:text='t'><office:spreadsheet><table:table table:name='Sheet1'><table:table-row><table:table-cell office:value='42' table:formula='of:=SUM(A1)' table:number-columns-repeated='3'/></table:table-row></table:table></office:spreadsheet></office:document-content>");val t=packageDocumentText(f,"ods",100000);assertTrue(t.contains("42 [公式缓存，未重算] [重复列×3]"))}
    @Test fun odpShowsPageOrder(){val f=pkg("content.xml" to "<office:document-content xmlns:office='o' xmlns:draw='d' xmlns:text='t'><draw:page draw:name='One'><text:p>第一页</text:p></draw:page><draw:page draw:name='Two'><text:p>第二页</text:p></draw:page></office:document-content>");val t=packageDocumentText(f,"odp",100000);assertTrue(t.indexOf("第一页")<t.indexOf("第二页"))}
    @Test fun epubUsesSpineInsteadOfArchiveOrder(){val f=pkg("META-INF/container.xml" to "<container><rootfiles><rootfile full-path='OEBPS/book.opf'/></rootfiles></container>","OEBPS/book.opf" to "<package><manifest><item id='a' href='a.xhtml'/><item id='b' href='b.xhtml'/></manifest><spine><itemref idref='b'/><itemref idref='a'/></spine></package>","OEBPS/a.xhtml" to "<p>Alpha</p>","OEBPS/b.xhtml" to "<p>Bravo</p><script>hidden()</script>");val t=packageDocumentText(f,"epub",100000);assertTrue(t.indexOf("Bravo")<t.indexOf("Alpha"));assertFalse(t.contains("hidden"))}
    @Test fun epubNeverFetchesExternalChapters(){val f=pkg("META-INF/container.xml" to "<container><rootfile full-path='book.opf'/></container>","book.opf" to "<package><manifest><item id='x' href='https://example.com/private'/></manifest><spine><itemref idref='x'/></spine></package>");assertThrows(Exception::class.java){packageDocumentText(f,"epub",100000)}}
    @Test fun packageDtdAndTraversalAreRefused(){val d=pkg("content.xml" to "<!DOCTYPE x [<!ENTITY e SYSTEM 'file:///secret'>]><x/>");assertThrows(Exception::class.java){packageDocumentText(d,"odt",100000)};val p=pkg("../escape.txt" to "private");assertThrows(Exception::class.java){packageDocumentText(p,"zip",100000)}}
    @Test fun zipIsClearlyOnlyAnInventory(){val f=pkg("folder/data.csv" to "name,value\nsecret,42");val t=packageDocumentText(f,"zip",100000);assertTrue(t.contains("未读取内部文件正文"));assertTrue(t.contains("folder/data.csv"));assertFalse(t.contains("secret"))}
    @Test fun parseBudgetDoesNotSilentlyTruncate(){val f=pkg("content.xml" to "x".repeat(10000));assertThrows(Exception::class.java){packageDocumentText(f,"odt",100)}}
    @Test fun largeTextDoesNotNeedWholeFileAllocation(){val f=file("x".repeat(100000).toByteArray());val w=documentTextWindow(LocalResourceFile("id","log.log",f.length(),"hash",0),f,0,6000);assertNotNull(w.next);assertTrue(w.attachment.text.length<7000)}
    @Test fun pdfAndBookGoalsUseExistingResearchRoute(){for(q in listOf("分析这个PDF文档","总结附件.epub的重点","比较这两份ODT文档"))assertEquals("analyze",researchChatCommand(q)?.operation);assertNull(researchChatCommand("不要读取PDF文档"))}
    @Test fun remotePdfKeepsTheWebReaderInsteadOfOpeningALocalPicker(){assertNull(researchChatCommand("读取 https://example.com/report.pdf 并总结"));assertEquals("computer_web",goalToolRoute("读取 https://example.com/report.pdf 并总结")?.kind);assertNull(researchChatCommand("读取 C:\\Documents\\report.pdf"))}
    @Test fun truncatedRtfEscapeFailsWithoutSpinning(){assertThrows(Exception::class.java){rtfDocumentText("{\\rtf1 \\'")}}
    @Test fun blankLeadingTextWindowCanAdvanceToTheActualText(){val f=file(("\n".repeat(100)+"正文").toByteArray());val row=LocalResourceFile("id","a.txt",f.length(),"h",0);val a=documentTextWindow(row,f,0,100);assertEquals(100L,a.next);assertTrue(a.attachment.text.contains("只有空白"));assertTrue(documentTextWindow(row,f,a.next!!,100).attachment.text.endsWith("正文"))}
    @Test fun epubNamespacePrefixesAndEncodedChapterNamesWork(){val f=pkg("META-INF/container.xml" to "<c:container xmlns:c='c'><c:rootfile full-path='book.opf'/></c:container>","book.opf" to "<o:package xmlns:o='o'><o:manifest><o:item id='x' href='chapter%20one.xhtml'/></o:manifest><o:spine><o:itemref idref='x'/></o:spine></o:package>","chapter one.xhtml" to "<p>章节正文</p>");assertTrue(packageDocumentText(f,"epub",100000).contains("章节正文"))}
    @Test fun odsAlternatePrefixesAndHeaderGroupsKeepValues(){val f=pkg("content.xml" to "<o:document-content xmlns:o='o' xmlns:t='t'><t:table t:name='日期'><t:table-header-rows><t:table-row><t:table-cell o:date-value='2026-11-03'/></t:table-row></t:table-header-rows></t:table></o:document-content>");assertTrue(packageDocumentText(f,"ods",100000).contains("2026-11-03"))}
    @Test fun imageOnlyEpubIsNotReportedAsRead(){val f=pkg("META-INF/container.xml" to "<container><rootfile full-path='book.opf'/></container>","book.opf" to "<package><manifest><item id='x' href='a.xhtml'/></manifest><spine><itemref idref='x'/></spine></package>","a.xhtml" to "<img src='page.png'>");assertTrue(assertThrows(Exception::class.java){packageDocumentText(f,"epub",100000)}.message.orEmpty().contains("OCR"))}
    @Test fun extractionCacheIsReusedAndRemovedWithTheOriginal(){val store=ResourceFileStore(folder.newFolder());val row=store.import("a.html","<p>正文</p>".byteInputStream(),ResourceCapacity(),free={1000*MIB});var calls=0;val first=store.derive(row,ResourceCapacity()){calls++;"正文"};val second=store.derive(row,ResourceCapacity()){calls++;error("should not re-extract")};assertEquals(first,second);assertEquals(1,calls);store.remove(row);assertFalse(first.exists());assertTrue(store.list().isEmpty())}
}
