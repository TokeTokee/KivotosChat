package com.mrfeng.kivotoschat

import android.content.Context
import java.io.File
import java.io.Writer
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.rendering.PDFRenderer
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException

private class PdfWindowFull:java.io.IOException()
private class PdfWindowWriter(val skip:Long,val limit:Int):Writer(){
    val text=StringBuilder();var seen=0L
    override fun write(c:CharArray,off:Int,len:Int){for(i in off until off+len){if(seen++<skip)continue;if(text.length>=limit)throw PdfWindowFull();text.append(c[i])}}
    override fun flush(){};override fun close(){}
}
internal fun pdfDocumentWindow(context:Context,row:LocalResourceFile,file:File,cursor:Long,budget:Int,capacity:ResourceCapacity,
    recognize: (android.graphics.Bitmap) -> String = ::recognizeDocumentBitmap
):ResourceTextWindow{
    require(cursor>=0&&budget in 2..1000000)
    PDFBoxResourceLoader.init(context.applicationContext)
    val temp=File(context.cacheDir,"pdf-text-scratch").apply{mkdirs()}
    try{PDDocument.load(file,"",MemoryUsageSetting.setupMixed(8*MIB,capacity.officeMB*MIB).setTempDir(temp)).use{doc->
        require(doc.currentAccessPermission.canExtractContent()){ "此PDF限制文字提取，请使用有权读取的副本。"}
        require(doc.numberOfPages>0);val page=(cursor ushr 32).toInt();val skip=cursor and 0xffffffffL
        require(page in 0 until doc.numberOfPages){"PDF页码超出范围。"}
        val out=StringBuilder();var next:Long?=null;var last=page;var actual=false
        val renderer = PDFRenderer(doc).apply { isSubsamplingAllowed = true }
        var ocrPages = 0
        for(index in page until doc.numberOfPages){
            if(out.length>=budget){next=index.toLong() shl 32;break}
            val heading="\n第${index+1}页\n";val remaining=(budget-out.length-heading.length).coerceAtLeast(1);val omitted=if(index==page)skip else 0L
            val writer=PdfWindowWriter(omitted,remaining+1);var partial=false
            val stripper=PDFTextStripper().apply{startPage=index+1;endPage=index+1;sortByPosition=true}
            try{stripper.writeText(doc,writer)}catch(_:PdfWindowFull){partial=true}
            var text=writer.text.toString();if(text.length>remaining){text=text.take(remaining);partial=true}
            if (text.isBlank() && !partial && (omitted == 0L || writer.seen <= omitted)) {
                if (ocrPages >= 3) { next = index.toLong() shl 32; break }
                ocrPages++
                val box = doc.getPage(index).cropBox
                require(box.width.isFinite() && box.height.isFinite() && box.width > 0f && box.height > 0f) { "PDF 页面尺寸无效。" }
                val longest = maxOf(box.width, box.height)
                require(longest.isFinite() && longest > 0f) { "PDF 页面尺寸无效。" }
                val bitmap = renderer.renderImage(index, (OCR_LONG_EDGE / longest).coerceAtMost(3f))
                val recognized = try { recognize(bitmap) } finally { bitmap.recycle() }
                val tail = recognized.drop(omitted.coerceAtMost(recognized.length.toLong()).toInt())
                text = tail.take(remaining)
                partial = tail.length > remaining
                out.append(heading).append("[本机 OCR]\n")
            } else out.append(heading)
            if(partial&&text.lastOrNull()?.isHighSurrogate()==true)text=text.dropLast(1)
            if(text.isNotBlank()){actual=true;out.append(text)}else out.append("[本页未取到可读文字]\n")
            last=index
            if(partial){next=(index.toLong() shl 32) or (omitted+text.length);break}
        }
        require(actual || next != null || cursor > 0) { "本段未取到可读文字。原件已保留。" }
        val info="[来源 ${row.name}；${row.size}字节；SHA256 ${row.hash}；PDF第${page+1}-${last+1}页；文字层及标记为本机OCR的页面；"+(if(next!=null||cursor!=0L)"仅选定片段，不是全文"else"文字层已到末页")+"]\n"
        return ResourceTextWindow(ChatAttachment(officeTextCopyName(row.name),info+out),cursor,next,next!=null||cursor!=0L)
    }}catch(_:InvalidPasswordException){throw IllegalArgumentException("PDF需要密码，已保留原件；请先用正确密码解锁，再导入可读取副本。")}
}
