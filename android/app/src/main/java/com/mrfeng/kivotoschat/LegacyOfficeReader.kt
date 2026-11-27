package com.mrfeng.kivotoschat

import org.apache.poi.hslf.record.Record
import org.apache.poi.hslf.record.Document
import org.apache.poi.hslf.record.Slide
import org.apache.poi.hslf.record.TextBytesAtom
import org.apache.poi.hslf.record.TextCharsAtom
import org.apache.poi.hslf.usermodel.HSLFSlideShowImpl
import org.apache.poi.hssf.usermodel.HSSFWorkbook
import org.apache.poi.ss.usermodel.DataFormatter
import org.apache.poi.hwpf.HWPFDocument
import org.apache.poi.poifs.filesystem.POIFSFileSystem
import java.io.File
import java.io.IOException

internal val legacyOfficeExtensions = setOf("doc", "xls", "ppt")
private const val LEGACY_INPUT_LIMIT = 12 * 1024 * 1024
private const val LEGACY_TEXT_LIMIT = 1_000_000

internal fun extractLegacyOffice(file: File, extension: String): String {
    require(extension in legacyOfficeExtensions && file.length() in 512..LEGACY_INPUT_LIMIT.toLong()) {
        "旧 Office 文件须在 512 字节至 12 MiB 范围内。"
    }
    try {
        val text = when (extension) {
            "doc" -> file.inputStream().use { input -> HWPFDocument(input).use { doc ->
                val range=doc.range
                buildString {
                    for(i in 0 until range.numParagraphs()){
                        val paragraph=range.getParagraph(i)
                        require(length.toLong()+paragraph.endOffset-paragraph.startOffset+1<=LEGACY_TEXT_LIMIT){"旧 Office 提取正文超过上限。"}
                        appendLine(paragraph.text().trimEnd('\r'))
                    }
                }
            } }
            "xls" -> POIFSFileSystem(file,true).use { fs -> HSSFWorkbook(fs,true).use { book ->
                val formatter=DataFormatter().apply{setUseCachedValuesForFormulaCells(true)}
                buildString {
                    for(sheet in book){
                        appendLine(sheet.sheetName)
                        for(row in sheet){
                            var previous=-1
                            for(cell in row){
                                val value=formatter.formatCellValue(cell)
                                val tabs=cell.columnIndex-previous-1 + if(previous>=0)1 else 0
                                require(length.toLong()+tabs+value.length+1<=LEGACY_TEXT_LIMIT){"旧 Office 提取正文超过上限。"}
                                repeat(tabs){append('\t')}
                                append(value)
                                previous=cell.columnIndex
                            }
                            appendLine()
                            require(length<=LEGACY_TEXT_LIMIT){"旧 Office 提取正文超过上限。"}
                        }
                    }
                }
            } }
            else -> file.inputStream().use { input -> HSLFSlideShowImpl(input).use { deck ->
                buildString {
                    var visited = 0
                    var slide = 0
                    fun collect(record: Record, depth: Int) {
                        require(depth <= 48 && ++visited <= 100_000) { "幻灯片记录结构异常。" }
                        when (record) {
                            is TextCharsAtom -> appendLine(record.text)
                            is TextBytesAtom -> appendLine(record.text)
                        }
                        require(length <= LEGACY_TEXT_LIMIT) { "旧 Office 提取正文超过上限。" }
                        record.childRecords?.forEach { collect(it, depth + 1) }
                    }
                    val list = deck.records.filterIsInstance<Document>().lastOrNull()?.slideSlideListWithText
                    list?.slideAtomsSets?.forEach { group ->
                        appendLine("【幻灯片 " + (++slide) + "】")
                        group.slideRecords.forEach { collect(it, 0) }
                    }
                    val slides = deck.records.filterIsInstance<Slide>()
                    if (slides.isNotEmpty()) appendLine("【幻灯片文本框】")
                    slides.forEach { shape ->
                        shape.ppDrawing?.textboxWrappers?.forEach { collect(it, 0) }
                    }
                }
            } }
        }.replace("\r\n", "\n").replace('\r', '\n').replace("\u0000", "").trim()
        require(text.isNotBlank() && text.length <= LEGACY_TEXT_LIMIT) { "正文为空或超过旧 Office 提取上限。" }
        return text
    } catch (e: LinkageError) {
        throw IOException("此设备的旧 Office 读取运行库无法加载。", e)
    }
}
