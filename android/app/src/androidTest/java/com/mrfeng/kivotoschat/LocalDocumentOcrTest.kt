package com.mrfeng.kivotoschat

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream

@RunWith(AndroidJUnit4::class)
class LocalDocumentOcrTest {
    @Test fun recognizesChineseImageAndPdfWithNoTextLayer() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val bitmap = Bitmap.createBitmap(1250, 420, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 100f }
        canvas.drawText("库存报告 1234", 64f, 170f, paint)
        canvas.drawText("中文测试", 64f, 320f, paint)
        val limits = ResourceCapacity()
        val store = resourceFileStore(context)
        val png = ByteArrayOutputStream().use { output ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
            output.toByteArray()
        }
        val image = png.inputStream().use { store.import("扫描图片.png", it, limits) }
        try {
            val text = readDocumentWindow(context, image, 0, 5000, limits).attachment.text
            assertTrue(text, text.contains("库存") && text.contains("1234"))
        } finally { store.remove(image) }

        PDFBoxResourceLoader.init(context)
        val pdf = ByteArrayOutputStream().use { output ->
            PDDocument().use { document ->
                val page = PDPage()
                document.addPage(page)
                PDPageContentStream(document, page).use { stream ->
                    stream.drawImage(LosslessFactory.createFromImage(document, bitmap), 20f, 420f, 570f, 192f)
                }
                document.save(output)
            }
            output.toByteArray()
        }
        bitmap.recycle()
        val scan = pdf.inputStream().use { store.import("扫描文档.pdf", it, limits) }
        try {
            val text = readDocumentWindow(context, scan, 0, 5000, limits).attachment.text
            assertTrue(text, text.contains("[本机 OCR]") && text.contains("库存") && text.contains("1234"))
        } finally { store.remove(scan) }
    }
}
