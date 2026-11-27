package com.mrfeng.kivotoschat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.os.Build
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import java.io.File
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

internal val ocrImageExtensions = setOf("png", "jpg", "jpeg", "webp", "bmp", "heic", "heif")
internal const val OCR_LONG_EDGE = 2400

internal fun imageOcrBitmap(file: File): Bitmap {
    if (Build.VERSION.SDK_INT >= 28) {
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
            val longest = maxOf(info.size.width, info.size.height)
            require(longest > 0) { "图片尺寸无效。" }
            if (longest > OCR_LONG_EDGE) decoder.setTargetSize(
                (info.size.width.toLong() * OCR_LONG_EDGE / longest).toInt().coerceAtLeast(1),
                (info.size.height.toLong() * OCR_LONG_EDGE / longest).toInt().coerceAtLeast(1)
            )
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    }
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, options)
    require(options.outWidth > 0 && options.outHeight > 0) { "此系统无法解码该图片。" }
    val longest = maxOf(options.outWidth, options.outHeight)
    options.inSampleSize = 1
    while (longest / options.inSampleSize > OCR_LONG_EDGE) options.inSampleSize *= 2
    options.inJustDecodeBounds = false
    return BitmapFactory.decodeFile(file.path, options) ?: error("图片解码失败。")
}

internal fun recognizeDocumentBitmap(bitmap: Bitmap): String {
    val recognizer = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    try {
        return Tasks.await(recognizer.process(InputImage.fromBitmap(bitmap, 0)), 45, TimeUnit.SECONDS).text
    } catch (e: ExecutionException) {
        throw IllegalStateException("本机 OCR 无法识别此页。", e.cause)
    } catch (e: TimeoutException) {
        throw IllegalStateException("本机 OCR 等待超时，可以重试这一页。", e)
    } finally {
        recognizer.close()
    }
}

internal fun imageDocumentWindow(
    context: Context, row: LocalResourceFile, file: File, offset: Long, budget: Int, capacity: ResourceCapacity
): ResourceTextWindow {
    val derived = resourceFileStore(context).derive(row, capacity) {
        val bitmap = imageOcrBitmap(file)
        try {
            recognizeDocumentBitmap(bitmap).also { require(it.isNotBlank()) { "图片中未识别出可读文字。" } }
        } finally {
            bitmap.recycle()
        }
    }
    return documentTextWindow(row, derived, offset, budget, "本机 OCR 识别文字，请核对错字")
}
