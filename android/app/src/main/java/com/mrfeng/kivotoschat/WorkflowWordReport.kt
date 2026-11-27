package com.mrfeng.kivotoschat

import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal data class WorkflowReportPart(val step:Int,val jobId:String,val name:String,val hash:String,val bytes:ByteArray,val width:Int=0,val height:Int=0)
internal fun reportXml(text:String):String=buildString {
    text.codePoints().forEach{c->if(c==9||c==10||c==13||c in 32..0xD7FF||c in 0xE000..0xFFFD||c in 0x10000..0x10FFFF)appendCodePoint(c)}
}.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;").replace("'","&apos;")

internal fun reportCsv(text:String):List<List<String>> {
    val rows=mutableListOf<List<String>>();var row=mutableListOf<String>();val cell=StringBuilder();var quoted=false;var i=0
    while(i<text.length&&rows.size<26){val c=text[i]
        when{
            c=='"'&&quoted&&i+1<text.length&&text[i+1]=='"'->{cell.append('"');i++}
            c=='"'->quoted=!quoted
            c==','&&!quoted->{row.add(cell.toString());cell.clear()}
            (c=='\n'||c=='\r')&&!quoted->{row.add(cell.toString());cell.clear();rows.add(row);row=mutableListOf();if(c=='\r'&&i+1<text.length&&text[i+1]=='\n')i++}
            else->cell.append(c)
        };i++
    }
    if(rows.size<26&&(row.isNotEmpty()||cell.isNotEmpty())){row.add(cell.toString());rows.add(row)}
    require(!quoted||rows.size==26){"CSV引号未闭合，无法生成可靠表格。"}
    return rows
}

internal fun workflowWordReport(id:String,title:String,parts:List<WorkflowReportPart>,compact:Boolean=false):ByteArray {
    require(java.util.UUID.fromString(id).toString()==id&&title.trim().length in 1..80)
    require(parts.size in 1..15&&parts.sumOf{it.bytes.size.toLong()}<=8*1024*1024){"报告最多15份产物，合计8MB。"}
    val body=StringBuilder();val media=linkedMapOf<String,ByteArray>();val rels=StringBuilder()
    fun paragraph(text:String,style:String="Normal",link:Boolean=false)="<w:p><w:pPr><w:pStyle w:val=\"$style\"/>"+(if(link)"<w:keepNext/>"else"")+(if(compact&&style=="Caption")"<w:keepLines/>"else"")+"</w:pPr><w:r><w:t xml:space=\"preserve\">${reportXml(text)}</w:t></w:r></w:p>"
    fun page(){body.append("<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>")}
    body.append(paragraph(title.trim(),"Title"))
    body.append(paragraph("流程产物汇总报告","Subtitle"))
    body.append(paragraph("本报告汇集当前流程中已生成并通过SHA256校验的产物，便于查看数据、图表与来源。报告没有额外调用模型进行分析，表格和正文均来自下列原文件。"))
    body.append(paragraph("流程编号 $id"))
    body.append(paragraph("文件数量 ${parts.size} 份。包含中间产物；同名文件按步骤分别保留。报告采用静态内容，不包含宏、外部图片链接或可执行公式。"))
    parts.forEachIndexed{index,p->
        require(p.step in 1..5&&java.util.UUID.fromString(p.jobId).toString()==p.jobId&&validWorkshopName(p.name))
        require(p.bytes.size in 1..512*1024&&MessageDigest.getInstance("SHA-256").digest(p.bytes).joinToString(""){"%02x".format(it)}==p.hash){"文件校验不一致，报告未生成。"}
        if(!compact)page();body.append(paragraph("第${p.step}步 ${p.name}","Heading1"))
        body.append(paragraph("来源任务 ${p.jobId}","Caption",link=compact))
        val ext=p.name.substringAfterLast('.').lowercase()
        if(ext in setOf("png","jpg","jpeg")){
            val png=p.bytes.size>24&&p.bytes.copyOfRange(0,8).contentEquals(byteArrayOf(-119,80,78,71,13,10,26,10))
            val jpeg=p.bytes.size>3&&p.bytes[0]==(-1).toByte()&&p.bytes[1]==(-40).toByte()&&p.bytes[2]==(-1).toByte()
            require((ext=="png"&&png)||(ext in setOf("jpg","jpeg")&&jpeg))
            require(p.width in 1..8192&&p.height in 1..8192&&p.width.toLong()*p.height<=32000000){"图片尺寸不支持。"}
            val scale=minOf(5486400.0/p.width,4572000.0/p.height)
            val cx=(p.width*scale).toLong();val cy=(p.height*scale).toLong();val rid="image${index+1}";val name="$rid.$ext"
            media[name]=p.bytes;rels.append("<Relationship Id=\"$rid\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/image\" Target=\"media/$name\"/>")
            body.append("""<w:p>${if(compact)"<w:pPr><w:keepNext/></w:pPr>"else""}<w:r><w:drawing><wp:inline><wp:extent cx="$cx" cy="$cy"/><wp:docPr id="${index+1}" name="$rid" descr="${reportXml(p.name)}"/><a:graphic><a:graphicData uri="http://schemas.openxmlformats.org/drawingml/2006/picture"><pic:pic><pic:nvPicPr><pic:cNvPr id="${index+1}" name="$rid"/><pic:cNvPicPr/></pic:nvPicPr><pic:blipFill><a:blip r:embed="$rid"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill><pic:spPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="$cx" cy="$cy"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom></pic:spPr></pic:pic></a:graphicData></a:graphic></wp:inline></w:drawing></w:r></w:p>""")
            body.append(paragraph("图表按比例嵌入，原图文件保持独立保存。","Caption"))
        }else{
            require(ext in setOf("csv","txt","json","md","tsv")){"本批报告支持图片与文本产物。"}
            val text=Charsets.UTF_8.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(p.bytes)).toString().removePrefix("\uFEFF")
            if(ext=="csv"){
                val rows=reportCsv(text);val columns=rows.maxOfOrNull{it.size}?.coerceIn(1,8) ?: 1;val width=9360/columns
                body.append(paragraph("数据预览显示前26行（含表头）、前8列，每格最多160字；完整数据请查看原CSV。","Caption",link=compact))
                body.append("<w:tbl><w:tblPr><w:tblW w:w=\"9360\" w:type=\"dxa\"/><w:tblLayout w:type=\"fixed\"/><w:tblBorders><w:top w:val=\"single\" w:sz=\"4\" w:color=\"CCCCCC\"/><w:bottom w:val=\"single\" w:sz=\"4\" w:color=\"CCCCCC\"/><w:insideH w:val=\"single\" w:sz=\"4\" w:color=\"DDDDDD\"/></w:tblBorders></w:tblPr><w:tblGrid>"+(1..columns).joinToString(""){"<w:gridCol w:w=\"$width\"/>"}+"</w:tblGrid>")
                rows.forEachIndexed{rowIndex,row->body.append("<w:tr><w:trPr><w:cantSplit/>"+(if(rowIndex==0)"<w:tblHeader/>" else "")+"</w:trPr>");repeat(columns){n->body.append("<w:tc><w:tcPr><w:tcW w:w=\"$width\" w:type=\"dxa\"/>"+(if(rowIndex==0)"<w:shd w:fill=\"EAF0F5\"/>"else"")+"</w:tcPr>"+paragraph(row.getOrElse(n){""}.take(160),"TableText")+"</w:tc>")};body.append("</w:tr>")}
                body.append("</w:tbl>")
            }else{
                body.append(paragraph("文本预览最多6000字，保留原文件内容，不自动补写结论。","Caption",link=compact))
                text.take(6000).lines().forEach{body.append(paragraph(it))}
                if(text.length>6000)body.append(paragraph("其余内容请查看原文件。","Caption"))
            }
        }
    }
    if(!compact)page();body.append(paragraph("来源与校验记录","Heading1"))
    parts.forEach{p->if(compact)body.append(paragraph("第${p.step}步 ${p.name} · 任务 ${p.jobId} · ${p.bytes.size}字节 · SHA256 ${p.hash}","Caption"))else{body.append(paragraph("第${p.step}步 ${p.name}"));body.append(paragraph("任务 ${p.jobId}","Caption"));body.append(paragraph("${p.bytes.size}字节 SHA256 ${p.hash}","Caption"))}}
    body.append("<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/><w:pgMar w:top=\"1440\" w:right=\"1273\" w:bottom=\"1440\" w:left=\"1273\"/></w:sectPr>")
    val output=ByteArrayOutputStream()
    ZipOutputStream(output).use{zip->
        fun entry(name:String,bytes:ByteArray){zip.putNextEntry(ZipEntry(name));zip.write(bytes);zip.closeEntry()}
        fun xml(name:String,text:String)=entry(name,("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"+text).toByteArray())
        xml("[Content_Types].xml","""<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Default Extension="png" ContentType="image/png"/><Default Extension="jpg" ContentType="image/jpeg"/><Default Extension="jpeg" ContentType="image/jpeg"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/><Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/></Types>""")
        xml("_rels/.rels","""<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="document" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>""")
        xml("word/_rels/document.xml.rels","""<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="styles" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>$rels</Relationships>""")
        xml("word/document.xml","""<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:wp="http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:pic="http://schemas.openxmlformats.org/drawingml/2006/picture"><w:body>$body</w:body></w:document>""")
        val styles=listOf(Triple("Normal",22,false),Triple("Title",40,true),Triple("Subtitle",26,false),Triple("Heading1",30,true),Triple("Caption",18,false),Triple("TableText",20,false))
        xml("word/styles.xml","""<w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii="Calibri" w:hAnsi="Calibri" w:eastAsia="等线"/><w:sz w:val="22"/></w:rPr></w:rPrDefault></w:docDefaults>"""+styles.joinToString(""){(name,size,bold)->"<w:style w:type=\"paragraph\" w:styleId=\"$name\"><w:name w:val=\"$name\"/><w:pPr><w:spacing w:after=\"160\" w:line=\"300\" w:lineRule=\"auto\"/>"+(if(name in setOf("Title","Heading1"))"<w:keepNext/>"else"")+"</w:pPr><w:rPr><w:color w:val=\"000000\"/><w:sz w:val=\"$size\"/>"+(if(bold)"<w:b/>"else"")+"</w:rPr></w:style>"}+"</w:styles>")
        media.forEach{(name,bytes)->entry("word/media/$name",bytes)}
    }
    return output.toByteArray().also{require(it.size<=9*1024*1024){"报告超过9MB，请减少所选产物。"}}
}
