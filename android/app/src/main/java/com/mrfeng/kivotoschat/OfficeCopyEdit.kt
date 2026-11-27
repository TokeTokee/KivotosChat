package com.mrfeng.kivotoschat

import java.io.File
import java.io.ByteArrayOutputStream
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import java.util.zip.ZipEntry
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.w3c.dom.Document

private const val CW="http://schemas.openxmlformats.org/wordprocessingml/2006/main"
private const val CA="http://schemas.openxmlformats.org/drawingml/2006/main"
private const val CC="http://schemas.openxmlformats.org/drawingml/2006/chart"
private const val CS="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
private const val CR="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
internal data class OfficeCopyPlan(val kind:String="replace",val find:String="",val replacement:String="",val append:String="",val sheet:String="",val cell:String="",val value:String="",val includeSupportingText:Boolean=false,val recalculateAfterEdit:Boolean=false,
    val alignment:String="center",val chartNumber:Int=1,val seriesNumber:Int=1,val seriesColor:String="4472C4",
    val chartPoint:Int=1, val legend:String="right", val showLabels:Boolean=true,
    val paragraphSpacing:Int=8, val pageBreak:Boolean=false)
internal data class OfficeCopyReport(val changed:Int,val changedParts:List<String>,val note:String)
private fun Element.edits(ns:String,tag:String):List<Element>{val a=getElementsByTagNameNS(ns,tag);return List(a.length){a.item(it) as Element}}
private fun officeEditBytes(doc:Document):ByteArray=ByteArrayOutputStream().also{out->TransformerFactory.newInstance().newTransformer().transform(DOMSource(doc),StreamResult(out))}.toByteArray()
internal fun officeWorkbookSheetNames(source:File):List<String> = ZipFile(source).use { zip ->
    val entry=zip.getEntry("xl/workbook.xml") ?: error("未找到 Excel 工作表目录。")
    val doc=zip.getInputStream(entry).use{parseOfficeXml(readBounded(it,1024*1024))}
    doc.documentElement.edits(CS,"sheet").map{it.getAttribute("name")}.filter{it.isNotBlank()}
        .also{require(it.isNotEmpty()){"此 Excel 未包含工作表。"}}
}
/** Replace from right to left so matches may span styled runs without flattening other formatting. */
private fun replaceOfficeRuns(nodes:List<Element>,find:String,replacement:String):Int{
    val original=nodes.map{it.textContent};val joined=original.joinToString("");val positions=mutableListOf<Int>();var from=0
    while(from<=joined.length-find.length){val at=joined.indexOf(find,from);if(at<0)break;positions+=at;from=at+find.length}
    val starts=mutableListOf<Int>();var total=0;original.forEach{starts+=total;total+=it.length}
    positions.asReversed().forEach{at->val end=at+find.length
        val first=original.indices.first{at<starts[it]+original[it].length};val last=original.indices.last{end>starts[it]&&original[it].isNotEmpty()}
        val prefix=nodes[first].textContent.take(at-starts[first]);val suffix=nodes[last].textContent.drop(end-starts[last])
        nodes[first].textContent=prefix+replacement+if(first==last)suffix else ""
        nodes[first].setAttributeNS("http://www.w3.org/XML/1998/namespace","xml:space","preserve")
        if(first!=last){for(i in first+1 until last)nodes[i].textContent="";nodes[last].textContent=suffix}
    };return positions.size
}
private fun officeParagraphRuns(root:Element,ns:String,container:String,text:String)=root.edits(ns,container).map{parent->parent.edits(ns,text).filter{node->
    var p=node.parentNode;while(p is Element&&!(p.namespaceURI==ns&&p.localName==container))p=p.parentNode;p===parent
}}
private fun Element.direct(ns:String,tag:String):Element? =
    (0 until childNodes.length).map { childNodes.item(it) }.filterIsInstance<Element>()
        .firstOrNull { it.namespaceURI==ns && it.localName==tag }

private fun alignOfficeParagraphs(doc:Document,ext:String,find:String,alignment:String):Int {
    val word=ext=="docx"
    val ns=if(word) CW else CA
    val prefix=if(word) "w" else "a"
    val paragraphs=doc.documentElement.edits(ns,"p")
    val runs=officeParagraphRuns(doc.documentElement,ns,"p","t")
    return paragraphs.zip(runs).count { (paragraph,text) ->
        if(!text.joinToString(""){it.textContent}.contains(find)) return@count false
        val properties=paragraph.direct(ns,"pPr") ?: doc.createElementNS(ns,"$prefix:pPr").also {
            paragraph.insertBefore(it,paragraph.firstChild)
        }
        if(word){
            val justification=properties.direct(CW,"jc") ?: doc.createElementNS(CW,"w:jc").also {
                val successors=setOf("textDirection","textAlignment","textboxTightWrap","outlineLvl","divId","cnfStyle","rPr","sectPr","pPrChange")
                val next=(0 until properties.childNodes.length).map { i -> properties.childNodes.item(i) }
                    .firstOrNull { child -> child.namespaceURI==CW && child.localName in successors }
                properties.insertBefore(it,next)
            }
            justification.setAttributeNS(CW,"w:val",alignment)
        }else{
            properties.setAttribute("algn",when(alignment){"left"->"l";"center"->"ctr";else->"r"})
        }
        true
    }
}

private fun officeSeries(doc:Document,seriesNumber:Int)=
    doc.documentElement.edits(CC,"ser").getOrNull(seriesNumber-1) ?: error("图表没有这个系列。")

private fun setOfficeSeriesValue(doc:Document,seriesNumber:Int,point:Int,number:String,excel:Boolean):Pair<String,String>? {
    val series=officeSeries(doc,seriesNumber)
    val values=series.direct(CC,"val") ?: series.direct(CC,"yVal") ?: error("这个系列没有可编辑的数值。")
    val ref=values.direct(CC,"numRef")
    val source=if(ref==null)null else {
        require(excel && doc.documentElement.direct(CC,"externalData")==null){"此图表连接到外部或嵌入数据源，请在 Office 修改源表。"}
        chartWorksheetCell(ref.direct(CC,"f")?.textContent.orEmpty(),point)
    }
    val literal=values.direct(CC,"numLit") ?: ref?.direct(CC,"numCache") ?: error("未找到可修改的图表数值。")
    val entry=literal.edits(CC,"pt").firstOrNull{it.getAttribute("idx").toIntOrNull()==point-1}
    val value=entry?.direct(CC,"v") ?: error("这个数据点不存在。")
    value.textContent=number
    return source
}

private fun chartWorksheetCell(formula:String,point:Int):Pair<String,String>{
    val match=Regex("""(?:'((?:[^']|'')+)'|([^'!:\[\]]+))!\$?([A-Z]{1,3})\$?([1-9][0-9]{0,6})(?::\$?([A-Z]{1,3})\$?([1-9][0-9]{0,6}))?""").matchEntire(formula.trim())
        ?: error("仅支持当前 Excel 文件内单一行或单一列的图表来源。")
    val sheet=match.groupValues[1].replace("''","'").ifBlank{match.groupValues[2]}
    require(sheet.none{it in "[]:"}){"不支持外部图表来源。"}
    fun column(letters:String)=letters.fold(0){v,c->v*26+(c-'A'+1)}
    val left=column(match.groupValues[3])
    val top=match.groupValues[4].toInt()
    val right=match.groupValues[5].takeIf{it.isNotEmpty()}?.let(::column) ?: left
    val bottom=match.groupValues[6].toIntOrNull() ?: top
    require(left<=right && right<=16384 && top<=bottom && bottom<=1048576 && (left==right || top==bottom)){"图表来源需为有效的单行或单列。"}
    val col=if(top==bottom)left+point-1 else left
    val row=if(left==right && top!=bottom)top+point-1 else top
    require(col<=right && row<=bottom){"该数据点超出了源表范围。"}
    return sheet to (excelColumn(col-1)+row)
}
private fun setOfficeSeriesColor(doc:Document,seriesNumber:Int,color:String) {
    val series=officeSeries(doc,seriesNumber)
    val chart=series.parentNode.localName
    require(chart in setOf("barChart","bar3DChart","areaChart","area3DChart","lineChart","line3DChart","scatterChart","radarChart","bubbleChart")) {
        "此图表类型的颜色由各数据点控制。"
    }
    val style=series.direct(CC,"spPr") ?: doc.createElementNS(CC,"c:spPr").also {
        val next=(0 until series.childNodes.length).map { i -> series.childNodes.item(i) }
            .firstOrNull { child -> child is Element && child.localName !in setOf("idx","order","tx") }
        series.insertBefore(it,next)
    }
    val target=if(chart in setOf("lineChart","line3DChart","scatterChart","radarChart")) {
        style.direct(CA,"ln") ?: doc.createElementNS(CA,"a:ln").also {
            val next=(0 until style.childNodes.length).map { i -> style.childNodes.item(i) }
                .firstOrNull { child -> child.namespaceURI==CA && child.localName in setOf("effectLst","effectDag","scene3d","sp3d","extLst") }
            style.insertBefore(it,next)
        }
    }else style
    val fills=setOf("noFill","solidFill","gradFill","blipFill","pattFill","grpFill")
    val old=(0 until target.childNodes.length).map { target.childNodes.item(it) }.filter { it.namespaceURI==CA && it.localName in fills }
    val solid=doc.createElementNS(CA,"a:solidFill")
    solid.appendChild(doc.createElementNS(CA,"a:srgbClr").apply { setAttribute("val",color.uppercase()) })
    val afterFill=setOf("ln","effectLst","effectDag","scene3d","sp3d","extLst","prstDash","custDash","round","bevel","miter","headEnd","tailEnd")
    val next=old.firstOrNull() ?: (0 until target.childNodes.length).map { target.childNodes.item(it) }
        .firstOrNull { child -> child.namespaceURI==CA && child.localName in afterFill }
    target.insertBefore(solid,next)
    old.forEach { target.removeChild(it) }
}
private fun wordSection(doc: Document, plan: OfficeCopyPlan): Int {
    val body = doc.documentElement.edits(CW, "body").single()
    val section = body.direct(CW, "sectPr")
    fun word(tag: String) = doc.createElementNS(CW, "w:$tag")
    fun paragraph(line: String, heading: Boolean) {
        val element = word("p")
        val properties = word("pPr")
        if (heading) {
            properties.appendChild(word("keepNext"))
            if (plan.pageBreak) properties.appendChild(word("pageBreakBefore"))
        }
        properties.appendChild(word("spacing").apply {
            setAttributeNS(CW, "w:after", (plan.paragraphSpacing * 20).toString())
        })
        if (heading) properties.appendChild(word("outlineLvl").apply { setAttributeNS(CW, "w:val", "0") })
        element.appendChild(properties)
        val run = word("r")
        if (heading) run.appendChild(word("rPr").apply {
            appendChild(word("b"))
            appendChild(word("sz").apply { setAttributeNS(CW, "w:val", "32") })
        })
        run.appendChild(word("t").apply {
            setAttributeNS("http://www.w3.org/XML/1998/namespace", "xml:space", "preserve")
            textContent = line
        })
        element.appendChild(run)
        body.insertBefore(element, section)
    }
    paragraph(plan.find.trim(), true)
    val lines = plan.append.trim().lines()
    lines.forEach { paragraph(it, false) }
    return 1 + lines.size
}

private fun editChartPresentation(doc: Document, plan: OfficeCopyPlan) {
    val chart = doc.documentElement.direct(CC, "chart") ?: error("没有可修改的图表。")
    val plot = chart.direct(CC, "plotArea") ?: error("未找到图表的数据区。")
    fun chartElement(tag: String) = doc.createElementNS(CC, "c:$tag")
    fun drawing(tag: String) = doc.createElementNS(CA, "a:$tag")
    when (plan.kind) {
        "chart-title" -> {
            val title = chart.direct(CC, "title") ?: chartElement("title").also { chart.insertBefore(it, chart.firstChild) }
            val tx = title.direct(CC, "tx") ?: chartElement("tx").also { title.insertBefore(it, title.firstChild) }
            val rich = tx.direct(CC, "rich")
            val text = rich?.edits(CA, "t").orEmpty()
            if (text.isNotEmpty()) {
                text.first().textContent = plan.value
                text.drop(1).forEach { it.textContent = "" }
            } else {
                while (tx.hasChildNodes()) tx.removeChild(tx.firstChild)
                tx.appendChild(chartElement("rich").apply {
                    appendChild(drawing("bodyPr"))
                    appendChild(drawing("lstStyle"))
                    appendChild(drawing("p").apply { appendChild(drawing("r").apply {
                        appendChild(drawing("t").apply { textContent = plan.value })
                    }) })
                })
            }
            chart.direct(CC, "autoTitleDeleted")?.setAttribute("val", "0")
        }
        "chart-legend" -> {
            val existing = chart.direct(CC, "legend")
            if (plan.legend == "hidden") {
                require(existing != null) { "图例已隐藏。" }
                chart.removeChild(existing)
            } else {
                val legend = existing ?: chartElement("legend").also { chart.insertBefore(it, plot.nextSibling) }
                val pos = legend.direct(CC, "legendPos") ?: chartElement("legendPos").also { legend.insertBefore(it, legend.firstChild) }
                pos.setAttribute("val", mapOf("right" to "r", "left" to "l", "top" to "t", "bottom" to "b").getValue(plan.legend))
            }
        }
        "chart-labels" -> {
            val candidates = (0 until plot.childNodes.length).map { plot.childNodes.item(it) }.filterIsInstance<Element>()
                .filter { it.namespaceURI == CC && it.localName in setOf("barChart", "lineChart", "areaChart", "scatterChart", "pieChart", "doughnutChart", "radarChart", "bubbleChart") }
            require(candidates.isNotEmpty()) { "此图表没有可编辑的常规数据标签。" }
            for (entry in candidates) {
                val labels = entry.direct(CC, "dLbls") ?: chartElement("dLbls").also {
                    val next = (0 until entry.childNodes.length).map { entry.childNodes.item(it) }
                        .firstOrNull { node -> node is Element && node.localName !in
                            setOf("grouping", "barDir", "varyColors", "scatterStyle", "radarStyle", "ser") }
                    entry.insertBefore(it, next)
                }
                val show = labels.direct(CC, "showVal") ?: chartElement("showVal").also {
                    val next = (0 until labels.childNodes.length).map { labels.childNodes.item(it) }
                        .firstOrNull { node -> node is Element && node.localName in
                            setOf("showCatName", "showSerName", "showPercent", "showBubbleSize", "separator", "showLeaderLines", "leaderLines", "extLst") }
                    labels.insertBefore(it, next)
                }
                show.setAttribute("val", if (plan.showLabels) "1" else "0")
            }
        }
    }
}

private fun planTitleValid(text: String) = text.trim().length in 1..240 && text.none { it.isISOControl() }

private fun checkOfficePlan(ext:String,p:OfficeCopyPlan){
    require(ext in officeAttachmentExtensions)
    when(p.kind){
        "recalc"->require(ext=="xlsx")
        "word-section" -> require(ext == "docx" && planTitleValid(p.find) && p.append.trim().length in 1..20000 &&
            p.paragraphSpacing in 0..48) { "请输入章节标题、正文及 0–48 磅段后距。" }
        "chart-title" -> require(p.chartNumber in 1..9999 && planTitleValid(p.value)) { "请输入图表编号及新标题。" }
        "chart-legend" -> require(p.chartNumber in 1..9999 && p.legend in setOf("right","left","top","bottom","hidden"))
        "chart-labels" -> require(p.chartNumber in 1..9999)
        "align"->require(ext in setOf("docx","pptx") && p.find.isNotBlank() && p.find.length<=1000 && p.alignment in setOf("left","center","right")){"请填写要定位的段落文字和对齐方式。"}
        "chart-color"->require(p.chartNumber in 1..9999 && p.seriesNumber in 1..100 && Regex("[0-9A-Fa-f]{6}").matches(p.seriesColor)){"请输入图表编号、系列编号和六位 RGB 颜色。"}
        "chart-value"->require(p.chartNumber in 1..9999 && p.seriesNumber in 1..100 && p.chartPoint in 1..100000 && p.value.length in 1..40 && officeNumber(p.value)!=null){"请输入图表编号、系列编号、数据点序号和数值。"}
        "replace"->require(p.find.isNotEmpty()&&p.find.length<=1000&&p.replacement.length<=4000){"请填写要替换的原文字（1—1000字），新文字最多4000字。"}
        "append"->require(ext=="docx"&&p.append.trim().length in 1..20000){"追加正文仅支持Word，最多20000字。"}
        "cell"->require(ext=="xlsx"&&p.sheet.isNotBlank()&&Regex("[A-Z]{1,3}[1-9][0-9]{0,6}").matches(p.cell)&&p.value.length<=32767){"请填写工作表名称、A1格式地址和单元格值。"}
        else->error("未知编辑方式。")
    }
}
private fun officeWorksheetPath(workbook:Document,relationships:Document,sheetName:String):String {
    val sheet=workbook.documentElement.edits(CS,"sheet").firstOrNull{it.getAttribute("name")==sheetName}
        ?: error("没有这个工作表。")
    val relId=sheet.getAttributeNS(CR,"id")
    val relation=relationships.documentElement.edits("*","Relationship").single{it.getAttribute("Id")==relId}
    require(relation.getAttribute("TargetMode")!="External")
    val raw=relation.getAttribute("Target")
    val path=if(raw.startsWith("/xl/"))raw.drop(1)else "xl/$raw"
    require(Regex("xl/worksheets/[A-Za-z0-9_-]+[.]xml").matches(path)){"工作表路径不支持。"}
    return path
}

/** The editor writes literal numbers or inline strings; read that value back from the saved package. */
internal fun readOfficeCopyCell(file:File,sheet:String,address:String,xmlBudget:Int):String = ZipFile(file).use { zip ->
    fun readXml(path:String):Document {
        val entry=zip.getEntry(path) ?: error("副本缺少工作表内容。")
        return zip.getInputStream(entry).use{parseOfficeXml(readBounded(it,xmlBudget))}
    }
    val path=officeWorksheetPath(readXml("xl/workbook.xml"),readXml("xl/_rels/workbook.xml.rels"),sheet)
    val cell=readXml(path).documentElement.edits(CS,"c").firstOrNull{it.getAttribute("r")==address}
        ?: error("副本中找不到已写入的单元格。")
    when(cell.getAttribute("t")){
        "inlineStr" -> cell.edits(CS,"t").joinToString(""){it.textContent}
        "n" -> cell.direct(CS,"v")?.textContent ?: error("副本缺少单元格数值。")
        else -> error("副本单元格类型与写入记录不符。")
    }
}

internal fun editOfficeCopy(source:File,ext:String,plan:OfficeCopyPlan,target:File,xmlBudget:Int=64*1024*1024):OfficeCopyReport{
    checkOfficePlan(ext,plan);require(source.canonicalFile!=target.canonicalFile){"只能生成新副本。"}
    val changes=linkedMapOf<String,ByteArray>();var changed=0
    var recalc:ExcelRecalculation?=null
    try{ZipFile(source).use{zip->
        val entries=zip.entries().asSequence().toList();require(entries.size<=10000&&entries.map{it.name}.distinct().size==entries.size){"Office包目录异常。"}
        require(entries.none{it.name.startsWith("_xmlsignatures/")}){"这是签名文档；请先在Office中另存未签名副本。"}
        var xmlTotal=0L
        fun readXml(name:String):Document{val e=zip.getEntry(name) ?: error("文档缺少$name");require(e.size<=xmlBudget);val b=zip.getInputStream(e).use{readBounded(it,xmlBudget)};xmlTotal+=b.size;require(xmlTotal<=xmlBudget){"编辑涉及的XML超过文档解析预算。"};return parseOfficeXml(b)}
        fun writeCell(edit:OfficeCopyPlan){
            val workbook=readXml("xl/workbook.xml")
            val path=officeWorksheetPath(workbook,readXml("xl/_rels/workbook.xml.rels"),edit.sheet)
            val doc=readXml(path);val data=doc.documentElement.edits(CS,"sheetData").single();val number=edit.cell.dropWhile{it.isLetter()}.toInt();val col=edit.cell.takeWhile{it.isLetter()}.fold(0){v,c->v*26+(c-'A'+1)};require(col<=16384&&number<=1048576)
            val rows=data.edits(CS,"row");val row=rows.firstOrNull{it.getAttribute("r").toIntOrNull()==number} ?: doc.createElementNS(CS,"row").apply{setAttribute("r",number.toString());data.insertBefore(this,rows.firstOrNull{(it.getAttribute("r").toIntOrNull() ?: 0)>number})}
            fun column(e:Element)=e.getAttribute("r").takeWhile{it.isLetter()}.fold(0){v,c->v*26+(c-'A'+1)}
            val cell=row.edits(CS,"c").firstOrNull{it.getAttribute("r")==edit.cell} ?: doc.createElementNS(CS,"c").apply{setAttribute("r",edit.cell);row.insertBefore(this,row.edits(CS,"c").firstOrNull{column(it)>col})}
            require(cell.edits(CS,"f").isEmpty()){"目标格含公式，本轮保留公式；请选择普通单元格。"}
            while(cell.hasChildNodes())cell.removeChild(cell.firstChild)
            val n=officeNumber(edit.value);cell.setAttribute("t",if(n==null)"inlineStr"else"n")
            if(n!=null){val v=doc.createElementNS(CS,"v");v.textContent=n.toPlainString();cell.appendChild(v)}else{val inline=doc.createElementNS(CS,"is");val t=doc.createElementNS(CS,"t");t.setAttributeNS("http://www.w3.org/XML/1998/namespace","xml:space","preserve");t.textContent=edit.value;inline.appendChild(t);cell.appendChild(inline)}
            doc.documentElement.edits(CS,"dimension").firstOrNull()?.let{dimension->val addresses=doc.documentElement.edits(CS,"c");val maxCol=addresses.maxOf{column(it)};val maxRow=addresses.maxOf{it.getAttribute("r").dropWhile{c->c.isLetter()}.toInt()};dimension.setAttribute("ref","A1:${excelColumn(maxCol-1)}$maxRow")}
            val calc=workbook.documentElement.edits(CS,"calcPr").firstOrNull() ?: workbook.createElementNS(CS,"calcPr").also{workbook.documentElement.appendChild(it)};calc.setAttribute("fullCalcOnLoad","1");calc.setAttribute("forceFullCalc","1");calc.setAttribute("calcMode","auto")
            changes[path]=officeEditBytes(doc);changes["xl/workbook.xml"]=officeEditBytes(workbook);changed++
        }
        if(plan.kind=="replace"){
            val chart = Regex("(word|ppt|xl)/charts/chart[0-9]+[.]xml")
            val names = entries.map { it.name }.filter { name ->
                val main = when (ext) {
                    "docx" -> name == "word/document.xml"
                    "pptx" -> Regex("ppt/slides/slide[0-9]+[.]xml").matches(name)
                    else -> name == "xl/sharedStrings.xml" || Regex("xl/worksheets/sheet[0-9]+[.]xml").matches(name)
                }
                main || plan.includeSupportingText && (chart.matches(name) || when (ext) {
                    "docx" -> Regex("word/(header[0-9]+|footer[0-9]+|footnotes|endnotes)[.]xml").matches(name)
                    "pptx" -> Regex("ppt/(notesSlides/notesSlide|slideMasters/slideMaster|slideLayouts/slideLayout)[0-9]+[.]xml").matches(name)
                    else -> false
                })
            }
            names.forEach { name ->
                val doc = readXml(name)
                val root = doc.documentElement
                val groups = when {
                    chart.matches(name) -> root.edits(CC, "title").flatMap { officeParagraphRuns(it, CA, "p", "t") }
                    ext == "docx" -> officeParagraphRuns(root, CW, "p", "t")
                    ext == "pptx" -> officeParagraphRuns(root, CA, "p", "t")
                    name == "xl/sharedStrings.xml" -> root.edits(CS, "si").map { it.edits(CS, "t") }
                    else -> root.edits(CS,"c").filter { it.edits(CS,"f").isEmpty() }.flatMap { cell ->
                        when (cell.getAttribute("t")) {
                            "inlineStr" -> listOf(cell.edits(CS,"t"))
                            "str" -> listOf(cell.edits(CS,"v"))
                            else -> emptyList()
                        }
                    }
                }
                val count=groups.sumOf{replaceOfficeRuns(it,plan.find,plan.replacement)};if(count>0){changes[name]=officeEditBytes(doc);changed+=count}
            }
        }else if(plan.kind=="align"){
            val names=if(ext=="docx") listOf("word/document.xml") else entries.map{it.name}.filter{Regex("ppt/slides/slide[0-9]+[.]xml").matches(it)}
            for(name in names){
                val doc=readXml(name)
                val count=alignOfficeParagraphs(doc,ext,plan.find,plan.alignment)
                if(count>0){changes[name]=officeEditBytes(doc);changed+=count}
            }
        }else if(plan.kind == "word-section") {
            val part = "word/document.xml"
            val doc = readXml(part)
            changed += wordSection(doc, plan)
            changes[part] = officeEditBytes(doc)
        }else if(plan.kind in setOf("chart-color","chart-value","chart-title","chart-legend","chart-labels")){
            val directory=when(ext){"docx"->"word";"pptx"->"ppt";else->"xl"}
            val path="$directory/charts/chart${plan.chartNumber}.xml"
            val doc=readXml(path)
            if(plan.kind=="chart-color")setOfficeSeriesColor(doc,plan.seriesNumber,plan.seriesColor)
            else if(plan.kind=="chart-value") setOfficeSeriesValue(doc,plan.seriesNumber,plan.chartPoint,officeNumber(plan.value)!!.toPlainString(),ext=="xlsx")?.let{ (sheet,cell) ->
                writeCell(plan.copy(sheet=sheet,cell=cell))
            } else editChartPresentation(doc, plan)
            changes[path]=officeEditBytes(doc);changed++
        }else if(plan.kind=="append"){
            val doc=readXml("word/document.xml");val body=doc.documentElement.edits(CW,"body").single();val section=body.childNodes.let{a->(0 until a.length).map{a.item(it)}.firstOrNull{it is Element&&it.namespaceURI==CW&&it.localName=="sectPr"}}
            plan.append.trim().lines().forEach{line->val p=doc.createElementNS(CW,"w:p");val r=doc.createElementNS(CW,"w:r");val t=doc.createElementNS(CW,"w:t");t.setAttributeNS("http://www.w3.org/XML/1998/namespace","xml:space","preserve");t.textContent=line;r.appendChild(t);p.appendChild(r);body.insertBefore(p,section);changed++};changes["word/document.xml"]=officeEditBytes(doc)
        }else if(plan.kind=="cell"){
            writeCell(plan)
        }
        if (ext=="xlsx" && (plan.kind=="recalc" || plan.recalculateAfterEdit)) {
            val computed=recalculateExcelCopy { part -> changes[part]?.let(::parseOfficeXml) ?: readXml(part) }
            computed.parts.forEach { (path,doc) -> changes[path]=officeEditBytes(doc) }
            changed+=computed.computed
            recalc=computed
        }
        require(changed>0){
            if(plan.kind=="recalc") "没有可由手机求值的数值公式，未生成副本。"
            else "没有找到匹配文字，未生成空修改副本。"
        }
        val buffer=ByteArray(65536)
        var written=0L
        val copyLimit=256L*1024*1024
        ZipOutputStream(target.outputStream().buffered()).use { out ->
            for(entry in entries){
                val name=entry.name.removeSuffix("/")
                require(name.isNotEmpty() && !name.contains('\\') && !name.contains(':') &&
                    name.split('/').none{it.isEmpty()||it=="."||it==".."}){"Office 包包含无效路径。"}
                out.putNextEntry(ZipEntry(entry.name).apply{time=entry.time})
                val replacement=changes[entry.name]
                if(replacement!=null){
                    written+=replacement.size
                    require(written<=copyLimit){"Office 副本解压后超过 256 MiB。"}
                    out.write(replacement)
                } else zip.getInputStream(entry).use { input ->
                    while(true){
                        val n=input.read(buffer)
                        if(n<0)break
                        written+=n
                        require(written<=copyLimit){"Office 副本解压后超过 256 MiB。"}
                        out.write(buffer,0,n)
                    }
                }
                out.closeEntry()
            }
        }
    }
    val calcNote = recalc?.let {
        "手机已计算 ${it.computed} 个公式，保留原公式和样式。另有 ${it.skipped} 个未计算，可用电脑 Excel 重算。"
    } ?: if(ext=="xlsx") "公式需由 Excel 重算。" else ""
    return OfficeCopyReport(changed,changes.keys.toList(),"保留原件及未修改的包内容。"+calcNote)
    }catch(e:Throwable){target.delete();throw e}
}
