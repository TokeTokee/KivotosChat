package com.mrfeng.kivotoschat

internal data class ReplyTable(val header:List<String>,val rows:List<List<String>>)
internal fun conversationReplyExportKind(text:String):String? {
    val q=text.trim().replace(Regex("\\s+"),"").removeSuffix("。")
    if(!Regex("^(?:请)?(?:把|将)?(?:刚才|上条|这条|上一次)(?:的)?(?:回复|回答|答复)(?:保存|导出|整理|做)(?:为|成)?(?:Word|word|WORD|docx|Markdown|markdown|md|CSV|csv|表格|Excel|excel|xlsx|PPT|ppt|pptx|演示文稿|交付包|一套文件)(?:文件)?$").matches(q))return null
    return when{Regex("交付包|一套文件").containsMatchIn(q)->"bundle";Regex("Excel|excel|xlsx").containsMatchIn(q)->"xlsx";Regex("PPT|ppt|演示文稿").containsMatchIn(q)->"pptx";Regex("CSV|csv|表格").containsMatchIn(q)->"csv";Regex("Markdown|markdown|md").containsMatchIn(q)->"md";else->"word"}
}
internal fun conversationOutcomesCommand(text:String)=text.trim().removePrefix("请").removeSuffix("。") in setOf("查看本会话成果","打开本会话成果","查看会话成果","打开会话成果")
internal fun markdownCells(line:String):List<String>{
    val s=line.trim().removePrefix("|").removeSuffix("|");val cells=mutableListOf<String>();val b=StringBuilder();var escaped=false;var code=false
    for(c in s){when{escaped->{b.append(c);escaped=false};c=='\\'->escaped=true;c=='`'->{code=!code;b.append(c)};c=='|'&&!code->{cells+=b.toString().trim();b.clear()};else->b.append(c)}}
    if(escaped)b.append('\\');cells+=b.toString().trim();return cells
}
internal fun replyTables(text:String):List<ReplyTable>{
    val lines=text.lines();val result=mutableListOf<ReplyTable>();var i=0;var fenced=false
    while(i<lines.size){
        if(lines[i].trim().startsWith("```")||lines[i].trim().startsWith("~~~")){fenced=!fenced;i++;continue}
        if(!fenced&&i+1<lines.size&&lines[i].contains('|')){
            val h=markdownCells(lines[i]);val sep=markdownCells(lines[i+1])
            if(h.size>=2&&h.size==sep.size&&sep.all{Regex(":?-{3,}:?").matches(it)}){
                i+=2;val rows=mutableListOf<List<String>>()
                while(i<lines.size&&lines[i].isNotBlank()&&lines[i].contains('|')&&!lines[i].trim().startsWith("```")){
                    val row=markdownCells(lines[i]);if(row.size!=h.size)break;rows+=row;i++
                }
                result+=ReplyTable(h,rows);continue
            }
        };i++
    };return result
}
internal fun replyCsv(table:ReplyTable):ByteArray {
    fun cell(value:String):String {
        val first=value.trimStart().firstOrNull()
        val safe=if(first in listOf('=','+','@','-')&&value.trim().toDoubleOrNull()==null)"'$value"else value
        return "\""+safe.replace("\"","\"\"")+"\""
    }
    return ("\uFEFF"+(listOf(table.header)+table.rows).joinToString("\r\n"){it.joinToString(",",transform=::cell)}+"\r\n").toByteArray(Charsets.UTF_8)
}
/** Full message content, local OpenXML; no model, Office process or remote resource. */
internal fun conversationWord(title:String,text:String,source:String):ByteArray {
    fun p(value:String,style:String="Normal")="<w:p><w:pPr><w:pStyle w:val=\"$style\"/></w:pPr><w:r><w:t xml:space=\"preserve\">${reportXml(value)}</w:t></w:r></w:p>"
    val body=StringBuilder(p(title,"Title")+p(source,"Caption"));val lines=text.lines();var i=0;var fenced=false
    while(i<lines.size){
        if(lines[i].trim().startsWith("```")||lines[i].trim().startsWith("~~~")){fenced=!fenced;body.append(p(lines[i]));i++;continue}
        val table=if(!fenced&&i+1<lines.size&&lines[i].contains('|')&&markdownCells(lines[i+1]).all{Regex(":?-{3,}:?").matches(it)})replyTables(lines.drop(i).takeWhile{it.isNotBlank()}.joinToString("\n")).firstOrNull()else null
        if(table!=null&&lines[i].contains('|')&&markdownCells(lines[i+1]).all{Regex(":?-{3,}:?").matches(it)}){
            body.append("<w:tbl><w:tblPr><w:tblBorders><w:top w:val=\"single\" w:sz=\"4\"/><w:bottom w:val=\"single\" w:sz=\"4\"/><w:insideH w:val=\"single\" w:sz=\"4\"/><w:insideV w:val=\"single\" w:sz=\"4\"/></w:tblBorders></w:tblPr>")
            val columnWidth=(9906/table.header.size).coerceAtLeast(1)
            body.append("<w:tblGrid>"+table.header.joinToString(""){"<w:gridCol w:w=\"$columnWidth\"/>"}+"</w:tblGrid>")
            (listOf(table.header)+table.rows).forEachIndexed{rowIndex,row->body.append("<w:tr>"+if(rowIndex==0)"<w:trPr><w:tblHeader/></w:trPr>"else"");row.forEach{body.append("<w:tc><w:tcPr><w:tcW w:w=\"$columnWidth\" w:type=\"dxa\"/></w:tcPr>"+p(it)+"</w:tc>")};body.append("</w:tr>")};body.append("</w:tbl>"+p(""));i+=2+table.rows.size;continue
        }
        val heading=if(fenced)null else Regex("^(#{1,3})\\s+(.+)$").matchEntire(lines[i]);body.append(if(heading!=null)p(heading.groupValues[2],"Heading1")else p(lines[i]));i++
    }
    val doc="<?xml version=\"1.0\" encoding=\"UTF-8\"?><w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>$body<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/><w:pgMar w:top=\"1000\" w:bottom=\"1000\" w:left=\"1000\" w:right=\"1000\"/></w:sectPr></w:body></w:document>"
    val styles="""<w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii="Calibri" w:eastAsia="微软雅黑"/><w:sz w:val="22"/></w:rPr></w:rPrDefault></w:docDefaults><w:style w:type="paragraph" w:styleId="Normal"><w:name w:val="Normal"/></w:style><w:style w:type="paragraph" w:styleId="Title"><w:name w:val="Title"/><w:rPr><w:b/><w:sz w:val="36"/></w:rPr></w:style><w:style w:type="paragraph" w:styleId="Heading1"><w:name w:val="heading 1"/><w:rPr><w:b/><w:sz w:val="28"/></w:rPr></w:style><w:style w:type="paragraph" w:styleId="Caption"><w:name w:val="Caption"/><w:rPr><w:color w:val="666666"/></w:rPr></w:style></w:styles>"""
    return researchZip(mapOf("[Content_Types].xml" to """<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/><Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/></Types>""".toByteArray(),"_rels/.rels" to """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>""".toByteArray(),"word/document.xml" to doc.toByteArray(),"word/styles.xml" to styles.toByteArray(),"word/_rels/document.xml.rels" to """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/></Relationships>""".toByteArray()))
}
internal val attachmentQuickActions=listOf(
    "总结" to "请阅读附件，概括重点，最后列出需要我注意的事项。",
    "对比" to "阅读这几份附件，说明共同点、差异、费用与风险，引用文件名。",
    "提表格" to "把附件中的关键信息整理成Markdown表格，保留数字、单位和文件来源；缺少的信息写未知。",
    "查数据" to "检查附件中的数据，列出缺失、重复、异常和汇总结果，用Markdown表格展示。"
)
