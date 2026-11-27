package com.mrfeng.kivotoschat

import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import kotlinx.coroutines.runBlocking
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28])
class PdfDocumentsTest{
    private val context get()=RuntimeEnvironment.getApplication()
    private fun fixture():File=File("src/test/resources/pdf-chinese-fixture.pdf")
    private fun imported(file:File,name:String="样例.pdf")=runBlocking{file.inputStream().use{importDocument(context,name,it,ResourceCapacity())}}
    @Test fun realPdfTextAndChineseAreExtractedWithPageLabels(){val row=imported(fixture());try{val result=readDocumentWindow(context,row,0,30000);assertTrue(result.attachment.text.contains("第1页"));assertTrue(result.attachment.text.contains("原任务图表与数据汇总"));assertTrue(result.attachment.text.contains("合计"));assertTrue(result.attachment.text.contains("SHA256"));assertFalse(result.partial)}finally{resourceFileStore(context).remove(row)}}
    @Test fun nextWindowUsesOriginalDocumentWithoutNewImport(){val row=imported(fixture());try{val before=resourceFileStore(context).list().size;val a=readDocumentWindow(context,row,0,180);assertTrue(a.partial);assertNotNull(a.next);val b=readDocumentWindow(context,row,a.next!!,180);assertTrue(b.offset>a.offset);assertEquals(before,resourceFileStore(context).list().size);assertNotEquals(a.attachment.text,b.attachment.text)}finally{resourceFileStore(context).remove(row)}}
    @Test fun pageWithoutTextHasAccurateOcrMessage(){PDFBoxResourceLoader.init(context);val file=File(context.cacheDir,"blank-pdf-test.pdf");PDDocument().use{doc->doc.addPage(PDPage());doc.save(file)};val row=imported(file);try{val error=assertThrows(IllegalArgumentException::class.java){pdfDocumentWindow(context,row,file,0,3000,ResourceCapacity()){""}};assertTrue(error.message.orEmpty().contains("未取到可读文字"));assertFalse(error.message.orEmpty().contains("不支持此类型"))}finally{resourceFileStore(context).remove(row);file.delete()}}
    @Test fun emptyTextLayerIsRoutedThroughOcrAndRetainsPageCitation() {
        PDFBoxResourceLoader.init(context)
        val file=File(context.cacheDir,"scan-pdf-test.pdf")
        PDDocument().use { document -> document.addPage(PDPage()); document.save(file) }
        val row=imported(file)
        try {
            val result=pdfDocumentWindow(context,row,file,0,3000,ResourceCapacity()) { bitmap ->
                assertTrue(bitmap.width > 0 && bitmap.height > 0)
                "图像样本文字"
            }
            assertTrue(result.attachment.text.contains("第1页"))
            assertTrue(result.attachment.text.contains("[本机 OCR]"))
            assertTrue(result.attachment.text.contains("图像样本文字"))
        } finally { resourceFileStore(context).remove(row); file.delete() }
    }
    @Test fun passwordProtectedPdfHasExplicitFailureAndRetainsOriginal(){PDFBoxResourceLoader.init(context);val file=File(context.cacheDir,"protected-pdf-test.pdf");PDDocument.load(fixture()).use{doc->doc.protect(StandardProtectionPolicy("test-owner","test-password",AccessPermission()));doc.save(file)};val row=imported(file);try{val error=assertThrows(IllegalArgumentException::class.java){readDocumentWindow(context,row,0,3000)};assertTrue(error.message.orEmpty().contains("需要密码"));assertTrue(resourceFileStore(context).file(row).exists())}finally{resourceFileStore(context).remove(row);file.delete()}}
    @Test fun corruptPdfFailsInsteadOfClaimingUnsupportedExtension(){val f=File(context.cacheDir,"corrupt-pdf-test.pdf").apply{writeText("not-a-real-pdf")};val row=imported(f);try{assertThrows(Exception::class.java){readDocumentWindow(context,row,0,3000)};assertTrue(resourceFileStore(context).file(row).exists())}finally{resourceFileStore(context).remove(row);f.delete()}}
}
