package com.mrfeng.kivotoschat

import java.math.BigDecimal

private const val OFFICE_REL="http://schemas.openxmlformats.org/officeDocument/2006/relationships/"
private const val PACKAGE_REL="http://schemas.openxmlformats.org/package/2006/relationships"
private const val SS="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
internal fun excelColumn(index:Int):String {var n=index+1;var out="";while(n>0){out=('A'+(n-1)%26)+out;n=(n-1)/26};return out}
/** Identifiers with leading zeros and long account numbers remain text. */
internal fun officeNumber(value:String):BigDecimal? {
    val s=value.trim()
    if(!Regex("-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?").matches(s)||s.count{it.isDigit()}>15)return null
    return s.toBigDecimalOrNull()
}
private fun officeRelationships(vararg rows:Triple<String,String,String>)="<Relationships xmlns=\"$PACKAGE_REL\">"+rows.joinToString(""){(id,type,target)->"<Relationship Id=\"$id\" Type=\"$OFFICE_REL$type\" Target=\"${reportXml(target)}\"/>"}+"</Relationships>"
internal fun conversationWorkbook(title:String,tables:List<ReplyTable>,source:String,totals:Boolean=true):ByteArray {
    require(tables.size in 1..20){"Excel需有1—20张表格。请先让角色把数据列成Markdown表格。"}
    val parts=linkedMapOf<String,ByteArray>();fun part(name:String,value:String){parts[name]=value.toByteArray(Charsets.UTF_8)}
    part("_rels/.rels",officeRelationships(Triple("rId1","officeDocument","xl/workbook.xml")))
    part("xl/workbook.xml","<workbook xmlns=\"$SS\" xmlns:r=\"${OFFICE_REL.removeSuffix("/")}\"><sheets>"+tables.indices.joinToString(""){"<sheet name=\"表格${it+1}\" sheetId=\"${it+1}\" r:id=\"rId${it+1}\"/>"}+"</sheets><calcPr fullCalcOnLoad=\"1\"/></workbook>")
    part("xl/_rels/workbook.xml.rels",officeRelationships(*(tables.indices.map{Triple("rId${it+1}","worksheet","worksheets/sheet${it+1}.xml")}+Triple("styles","styles","styles.xml")).toTypedArray()))
    part("xl/styles.xml","""<styleSheet xmlns="$SS"><fonts count="2"><font><sz val="11"/><name val="Microsoft YaHei"/></font><font><b/><sz val="11"/><color rgb="FFFFFFFF"/><name val="Microsoft YaHei"/></font></fonts><fills count="3"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill><fill><patternFill patternType="solid"><fgColor rgb="FF2254A8"/><bgColor indexed="64"/></patternFill></fill></fills><borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders><cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs><cellXfs count="3"><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"><alignment wrapText="1" vertical="top"/></xf><xf numFmtId="0" fontId="1" fillId="2" borderId="0" xfId="0"><alignment wrapText="1"/></xf><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/></cellXfs><cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles></styleSheet>""")
    tables.forEachIndexed{i,t->
        require(t.header.isNotEmpty()&&t.header.size<=16384&&t.rows.size<1048575&&t.rows.all{it.size==t.header.size}){"表格行列不完整或超出Excel范围。"}
        fun textCell(address:String,value:String,style:Int=0)="<c r=\"$address\" s=\"$style\" t=\"inlineStr\"><is><t xml:space=\"preserve\">${reportXml(value)}</t></is></c>"
        val rows=StringBuilder("<row r=\"1\">"+t.header.mapIndexed{col,value->textCell(excelColumn(col)+"1",value,1)}.joinToString("")+"</row>")
        t.rows.forEachIndexed{r,row->rows.append("<row r=\"${r+2}\">");row.forEachIndexed{col,value->val n=officeNumber(value);val at=excelColumn(col)+(r+2);rows.append(if(n!=null)"<c r=\"$at\" s=\"2\" t=\"n\"><v>${n.toPlainString()}</v></c>"else textCell(at,value))};rows.append("</row>")}
        val hasSummary=t.rows.any{row->row.any{Regex("(?i)^(?:合计|总计|小计|汇总|平均|平均值|平均数|total|subtotal|average)(?:[（(:：].*)?$").matches(it.trim())}}
        if(totals&&t.rows.isNotEmpty()&&!hasSummary){
            val columns=t.header.indices.filter{col->t.rows.all{it[col].isBlank()||officeNumber(it[col])!=null}&&t.rows.any{officeNumber(it[col])!=null}}
            if(columns.isNotEmpty()){
                val row=t.rows.size+2;rows.append("<row r=\"$row\">")
                t.header.indices.forEach{col->val at=excelColumn(col)+row
                    rows.append(if(col in columns){val sum=t.rows.mapNotNull{officeNumber(it[col])}.fold(BigDecimal.ZERO,BigDecimal::add);"<c r=\"$at\" t=\"n\"><f>SUM(${excelColumn(col)}2:${excelColumn(col)}${row-1})</f><v>${sum.toPlainString()}</v></c>"}else textCell(at,if(col==0)"合计"else""))
                };rows.append("</row>")
            }
        }
        part("xl/worksheets/sheet${i+1}.xml","<worksheet xmlns=\"$SS\"><sheetViews><sheetView workbookViewId=\"0\"><pane ySplit=\"1\" topLeftCell=\"A2\" activePane=\"bottomLeft\" state=\"frozen\"/></sheetView></sheetViews><cols>"+t.header.indices.joinToString(""){"<col min=\"${it+1}\" max=\"${it+1}\" width=\"24\" customWidth=\"1\"/>"}+"</cols><sheetData>$rows</sheetData><autoFilter ref=\"A1:${excelColumn(t.header.lastIndex)}${t.rows.size+1}\"/></worksheet>")
    }
    // Provenance is ordinary package metadata, never a live URL or external connection.
    part("docProps/core.xml","<cp:coreProperties xmlns:cp=\"http://schemas.openxmlformats.org/package/2006/metadata/core-properties\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:title>${reportXml(title)}</dc:title><dc:description>${reportXml(source)}</dc:description><dc:creator>KivotosChat</dc:creator></cp:coreProperties>")
    parts["_rels/.rels"]=String(parts.getValue("_rels/.rels"),Charsets.UTF_8).replace("</Relationships>","<Relationship Id=\"metadata\" Type=\"http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties\" Target=\"docProps/core.xml\"/></Relationships>").toByteArray()
    part("[Content_Types].xml","<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/>"+listOf("/xl/workbook.xml" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml","/xl/styles.xml" to "application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml","/docProps/core.xml" to "application/vnd.openxmlformats-package.core-properties+xml").plus(tables.indices.map{"/xl/worksheets/sheet${it+1}.xml" to "application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"}).joinToString(""){(path,type)->"<Override PartName=\"$path\" ContentType=\"$type\"/>"}+"</Types>")
    return researchZip(parts)
}

internal data class ReplySlide(val title:String,val lines:List<String>)
internal fun replySlides(title:String,text:String):List<ReplySlide>{
    val out=mutableListOf<ReplySlide>();var heading=title;val current=mutableListOf<String>()
    fun flush(){if(current.isNotEmpty()){out+=ReplySlide(heading,current.toList());current.clear()}}
    // Wrap by display width; a continuation slide holds at most 14 visual lines.
    for(line in text.lines()){
        val h=Regex("^#{1,3}\\s+(.+)$").matchEntire(line)
        if(h!=null){flush();heading=h.groupValues[1];continue}
        val buffer=StringBuilder();var width=0
        fun push(){current+=buffer.toString();buffer.clear();width=0;if(current.size>=14)flush()}
        for(cp in line.codePoints().toArray()){
            val w=if(cp>255)2 else 1
            if(width+w>72)push()
            buffer.appendCodePoint(cp);width+=w
        };push()
    };flush();if(out.isEmpty())out+=ReplySlide(title,listOf("（无正文）"))
    require(out.size<=100){"内容超过100页幻灯片，请先按章节拆分。"};return out
}
internal fun conversationPresentation(title:String,text:String,source:String):ByteArray{
    val slides=replySlides(title,text);val p="http://schemas.openxmlformats.org/presentationml/2006/main";val a="http://schemas.openxmlformats.org/drawingml/2006/main"
    val parts=linkedMapOf<String,ByteArray>();fun part(name:String,value:String){parts[name]=value.toByteArray(Charsets.UTF_8)}
    fun paragraph(value:String,size:Int,color:String="263347",bold:Boolean=false)="<a:p><a:pPr/><a:r><a:rPr lang=\"zh-CN\" sz=\"$size\" b=\"${if(bold)1 else 0}\"><a:solidFill><a:srgbClr val=\"$color\"/></a:solidFill><a:latin typeface=\"Calibri\"/><a:ea typeface=\"Microsoft YaHei\"/></a:rPr><a:t>${reportXml(value)}</a:t></a:r><a:endParaRPr lang=\"zh-CN\" sz=\"$size\"/></a:p>"
    fun shape(id:Int,name:String,x:Long,y:Long,w:Long,h:Long,lines:String)="<p:sp><p:nvSpPr><p:cNvPr id=\"$id\" name=\"$name\"/><p:cNvSpPr txBox=\"1\"/><p:nvPr/></p:nvSpPr><p:spPr><a:xfrm><a:off x=\"$x\" y=\"$y\"/><a:ext cx=\"$w\" cy=\"$h\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom><a:noFill/></p:spPr><p:txBody><a:bodyPr wrap=\"square\"/><a:lstStyle/>$lines</p:txBody></p:sp>"
    val group="<p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"0\" cy=\"0\"/><a:chOff x=\"0\" y=\"0\"/><a:chExt cx=\"0\" cy=\"0\"/></a:xfrm></p:grpSpPr>"
    slides.forEachIndexed{i,s->
        val body=shape(2,"Title",540000,260000,11000000,700000,paragraph(s.title,2800,"2254A8",true))+shape(3,"Body",540000,1100000,11000000,5100000,s.lines.joinToString(""){paragraph(it,1900)})+shape(4,"Source",540000,6370000,11000000,300000,paragraph("${i+1}/${slides.size} · $source",1000,"6B7280"))
        part("ppt/slides/slide${i+1}.xml","<p:sld xmlns:p=\"$p\" xmlns:a=\"$a\" xmlns:r=\"${OFFICE_REL.removeSuffix("/")}\"><p:cSld><p:bg><p:bgPr><a:solidFill><a:srgbClr val=\"F4F7FC\"/></a:solidFill></p:bgPr></p:bg><p:spTree>$group$body</p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sld>")
        part("ppt/slides/_rels/slide${i+1}.xml.rels",officeRelationships(Triple("layout","slideLayout","../slideLayouts/slideLayout1.xml")))
    }
    part("_rels/.rels",officeRelationships(Triple("rId1","officeDocument","ppt/presentation.xml")))
    part("ppt/presentation.xml","<p:presentation xmlns:p=\"$p\" xmlns:a=\"$a\" xmlns:r=\"${OFFICE_REL.removeSuffix("/")}\"><p:sldMasterIdLst><p:sldMasterId id=\"2147483648\" r:id=\"master\"/></p:sldMasterIdLst><p:sldIdLst>"+slides.indices.joinToString(""){"<p:sldId id=\"${256+it}\" r:id=\"s${it+1}\"/>"}+"</p:sldIdLst><p:sldSz cx=\"12192000\" cy=\"6858000\" type=\"screen16x9\"/><p:notesSz cx=\"6858000\" cy=\"9144000\"/></p:presentation>")
    part("ppt/_rels/presentation.xml.rels",officeRelationships(*(slides.indices.map{Triple("s${it+1}","slide","slides/slide${it+1}.xml")}+Triple("master","slideMaster","slideMasters/slideMaster1.xml")).toTypedArray()))
    val colors="<p:clrMap accent1=\"accent1\" accent2=\"accent2\" accent3=\"accent3\" accent4=\"accent4\" accent5=\"accent5\" accent6=\"accent6\" bg1=\"lt1\" bg2=\"lt2\" folHlink=\"folHlink\" hlink=\"hlink\" tx1=\"dk1\" tx2=\"dk2\"/>"
    part("ppt/slideMasters/slideMaster1.xml","<p:sldMaster xmlns:p=\"$p\" xmlns:a=\"$a\" xmlns:r=\"${OFFICE_REL.removeSuffix("/")}\"><p:cSld><p:spTree>$group</p:spTree></p:cSld>$colors<p:sldLayoutIdLst><p:sldLayoutId id=\"2147483649\" r:id=\"layout\"/></p:sldLayoutIdLst><p:txStyles><p:titleStyle/><p:bodyStyle/><p:otherStyle/></p:txStyles></p:sldMaster>")
    part("ppt/slideMasters/_rels/slideMaster1.xml.rels",officeRelationships(Triple("layout","slideLayout","../slideLayouts/slideLayout1.xml"),Triple("theme","theme","../theme/theme1.xml")))
    part("ppt/slideLayouts/slideLayout1.xml","<p:sldLayout xmlns:p=\"$p\" xmlns:a=\"$a\" type=\"blank\" preserve=\"1\"><p:cSld name=\"Blank\"><p:spTree>$group</p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sldLayout>")
    part("ppt/slideLayouts/_rels/slideLayout1.xml.rels",officeRelationships(Triple("master","slideMaster","../slideMasters/slideMaster1.xml")))
    val palette=listOf("dk1" to "263347","lt1" to "FFFFFF","dk2" to "2254A8","lt2" to "F4F7FC","accent1" to "2254A8","accent2" to "5487D8","accent3" to "3CA897","accent4" to "F2B263","accent5" to "D37C9E","accent6" to "8C82C9","hlink" to "0066CC","folHlink" to "800080")
    part("ppt/theme/theme1.xml","<a:theme xmlns:a=\"$a\" name=\"Kivotos\"><a:themeElements><a:clrScheme name=\"Kivotos\">"+palette.joinToString(""){(k,v)->"<a:$k><a:srgbClr val=\"$v\"/></a:$k>"}+"</a:clrScheme><a:fontScheme name=\"Kivotos\"><a:majorFont><a:latin typeface=\"Calibri\"/><a:ea typeface=\"Microsoft YaHei\"/><a:cs typeface=\"\"/></a:majorFont><a:minorFont><a:latin typeface=\"Calibri\"/><a:ea typeface=\"Microsoft YaHei\"/><a:cs typeface=\"\"/></a:minorFont></a:fontScheme><a:fmtScheme name=\"Kivotos\"><a:fillStyleLst><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill></a:fillStyleLst><a:lnStyleLst><a:ln w=\"12700\"><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill><a:prstDash val=\"solid\"/></a:ln><a:ln w=\"12700\"><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill><a:prstDash val=\"solid\"/></a:ln><a:ln w=\"12700\"><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill><a:prstDash val=\"solid\"/></a:ln></a:lnStyleLst><a:effectStyleLst><a:effectStyle><a:effectLst/></a:effectStyle><a:effectStyle><a:effectLst/></a:effectStyle><a:effectStyle><a:effectLst/></a:effectStyle></a:effectStyleLst><a:bgFillStyleLst><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill></a:bgFillStyleLst></a:fmtScheme></a:themeElements></a:theme>")
    val overrides=linkedMapOf("/ppt/presentation.xml" to "presentation.main","/ppt/slideMasters/slideMaster1.xml" to "slideMaster","/ppt/slideLayouts/slideLayout1.xml" to "slideLayout")
    slides.indices.forEach{overrides["/ppt/slides/slide${it+1}.xml"]="slide"}
    part("[Content_Types].xml","<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/><Override PartName=\"/ppt/theme/theme1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.theme+xml\"/>"+overrides.entries.joinToString(""){(k,v)->"<Override PartName=\"$k\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.$v+xml\"/>"}+"</Types>")
    return researchZip(parts)
}
