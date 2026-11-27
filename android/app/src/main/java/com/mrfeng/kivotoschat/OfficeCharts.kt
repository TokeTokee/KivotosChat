package com.mrfeng.kivotoschat

import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

internal data class DeliveryChart(val tableIndex:Int,val title:String,val labels:List<String>,val series:List<Pair<String,List<String>>>,val columns:List<Int>)
private fun summaryCell(s:String)=Regex("(?i)^(?:合计|总计|小计|汇总|平均|平均值|total|subtotal|average)(?:[（(:：].*)?$").matches(s.trim())
internal fun deliveryChartPlans(tables:List<ReplyTable>):List<DeliveryChart> = tables.mapIndexedNotNull{i,t->
    val rows=t.rows.takeWhile{r->r.none(::summaryCell)}
    if(t.rows.drop(rows.size).any{r->r.none(::summaryCell)})return@mapIndexedNotNull null
    if(t.header.size<2||rows.isEmpty()||rows.size>50||rows.any{it.size!=t.header.size})return@mapIndexedNotNull null
    val columns=t.header.indices.drop(1).filter{col->rows.all{officeNumber(it[col])!=null}}
    if(columns.isEmpty())return@mapIndexedNotNull null
    DeliveryChart(i,"表格${i+1} · ${t.header[0]}",rows.map{it[0]},columns.map{col->t.header[col] to rows.map{officeNumber(it[col])!!.toPlainString()}},columns)
}
private const val C="http://schemas.openxmlformats.org/drawingml/2006/chart"
private const val A="http://schemas.openxmlformats.org/drawingml/2006/main"
private const val R="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
private const val PR="http://schemas.openxmlformats.org/package/2006/relationships"
private fun chartXml(plan:DeliveryChart,embedded:Boolean):String {
    fun cache(values:List<String>,numeric:Boolean):String=if(numeric)"<c:numCache><c:formatCode>General</c:formatCode><c:ptCount val=\"${values.size}\"/>"+values.mapIndexed{i,v->"<c:pt idx=\"$i\"><c:v>${reportXml(v)}</c:v></c:pt>"}.joinToString("")+"</c:numCache>"else"<c:strCache><c:ptCount val=\"${values.size}\"/>"+values.mapIndexed{i,v->"<c:pt idx=\"$i\"><c:v>${reportXml(v)}</c:v></c:pt>"}.joinToString("")+"</c:strCache>"
    val sheet="'表格${if(embedded)1 else plan.tableIndex+1}'!"
    val series=plan.series.mapIndexed{i,(name,values)->
        val col=excelColumn(if(embedded)i+1 else plan.columns[i])
        "<c:ser><c:idx val=\"$i\"/><c:order val=\"$i\"/><c:tx><c:strRef><c:f>${sheet}\$$col\$1</c:f>${cache(listOf(name),false)}</c:strRef></c:tx>"+
        "<c:cat><c:strRef><c:f>${sheet}\$A\$2:\$A\$${plan.labels.size+1}</c:f>${cache(plan.labels,false)}</c:strRef></c:cat>"+
        "<c:val><c:numRef><c:f>${sheet}\$$col\$2:\$$col\$${values.size+1}</c:f>${cache(values,true)}</c:numRef></c:val></c:ser>"
    }.joinToString("")
    return """<c:chartSpace xmlns:c="$C" xmlns:a="$A" xmlns:r="$R"><c:lang val="zh-CN"/><c:chart><c:title><c:tx><c:rich><a:bodyPr/><a:lstStyle/><a:p><a:r><a:rPr lang="zh-CN" sz="1800"/><a:t>${reportXml(plan.title)}</a:t></a:r></a:p></c:rich></c:tx><c:overlay val="0"/></c:title><c:autoTitleDeleted val="0"/><c:plotArea><c:layout/><c:barChart><c:barDir val="col"/><c:grouping val="clustered"/><c:varyColors val="0"/>$series<c:gapWidth val="150"/><c:axId val="123"/><c:axId val="456"/></c:barChart><c:catAx><c:axId val="123"/><c:scaling><c:orientation val="minMax"/></c:scaling><c:delete val="0"/><c:axPos val="b"/><c:tickLblPos val="nextTo"/><c:crossAx val="456"/><c:crosses val="autoZero"/><c:auto val="1"/><c:lblAlgn val="ctr"/><c:lblOffset val="100"/></c:catAx><c:valAx><c:axId val="456"/><c:scaling><c:orientation val="minMax"/></c:scaling><c:delete val="0"/><c:axPos val="l"/><c:majorGridlines/><c:numFmt formatCode="General" sourceLinked="1"/><c:tickLblPos val="nextTo"/><c:crossAx val="123"/><c:crosses val="autoZero"/><c:crossBetween val="between"/></c:valAx></c:plotArea><c:legend><c:legendPos val="b"/><c:layout/><c:overlay val="0"/></c:legend><c:plotVisOnly val="1"/><c:dispBlanksAs val="gap"/></c:chart>${if(embedded)"<c:externalData r:id=\"workbook\"><c:autoUpdate val=\"0\"/></c:externalData>"else""}</c:chartSpace>"""
}
/** Add native, editable charts with cached values, never a screenshot or a network image. */
internal fun withDeliveryCharts(base:ByteArray,kind:String,plans:List<DeliveryChart>):ByteArray {
    if(plans.isEmpty())return base
    require(kind in setOf("word","xlsx","pptx"))
    val files=linkedMapOf<String,ByteArray>()
    ZipInputStream(ByteArrayInputStream(base)).use{z->while(true){val e=z.nextEntry ?: break;files[e.name]=z.readBytes()}}
    fun get(path:String)=files.getValue(path).toString(Charsets.UTF_8)
    fun put(path:String,value:String){files[path]=value.toByteArray(Charsets.UTF_8)}
    fun append(path:String,end:String,value:String){put(path,get(path).replace(end,value+end))}
    fun rel(id:String,type:String,target:String)="<Relationship Id=\"$id\" Type=\"$R/$type\" Target=\"$target\"/>"
    fun rels(path:String,value:String){if(files.containsKey(path))append(path,"</Relationships>",value)else put(path,"<Relationships xmlns=\"$PR\">$value</Relationships>")}
    val prefix=when(kind){"word"->"word";"xlsx"->"xl";else->"ppt"}
    var slideCount=files.keys.count{Regex("ppt/slides/slide[0-9]+\\.xml").matches(it)}
    plans.forEachIndexed{i,plan->
        val n=i+1;val chart="$prefix/charts/chart$n.xml"
        put(chart,chartXml(plan,kind!="xlsx"))
        append("[Content_Types].xml","</Types>","<Override PartName=\"/$chart\" ContentType=\"application/vnd.openxmlformats-officedocument.drawingml.chart+xml\"/>")
        if(kind!="xlsx"){
            val t=ReplyTable(listOf("分类")+plan.series.map{it.first},plan.labels.indices.map{row->listOf(plan.labels[row])+plan.series.map{it.second[row]}})
            files["$prefix/embeddings/chart$n.xlsx"]=conversationWorkbook(plan.title,listOf(t),"图表源数据",false)
            rels("$prefix/charts/_rels/chart$n.xml.rels",rel("workbook","package","../embeddings/chart$n.xlsx"))
        }
        when(kind){
            "word"->{
                rels("word/_rels/document.xml.rels",rel("chart$n","chart","charts/chart$n.xml"))
                val drawing="""<w:p><w:r><w:drawing><wp:inline xmlns:wp="http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing"><wp:extent cx="5800000" cy="3500000"/><wp:docPr id="${100+n}" name="${reportXml(plan.title)}"/><wp:cNvGraphicFramePr/><a:graphic xmlns:a="$A"><a:graphicData uri="$C"><c:chart xmlns:c="$C" xmlns:r="$R" r:id="chart$n"/></a:graphicData></a:graphic></wp:inline></w:drawing></w:r></w:p>"""
                append("word/document.xml","<w:sectPr>",drawing)
            }
            "xlsx"->{
                val sheet=plan.tableIndex+1
                append("xl/worksheets/sheet$sheet.xml","</worksheet>","<drawing xmlns:r=\"$R\" r:id=\"chartDrawing\"/>")
                rels("xl/worksheets/_rels/sheet$sheet.xml.rels",rel("chartDrawing","drawing","../drawings/drawing$n.xml"))
                val col=plan.columns.max()+2
                put("xl/drawings/drawing$n.xml","""<xdr:wsDr xmlns:xdr="http://schemas.openxmlformats.org/drawingml/2006/spreadsheetDrawing" xmlns:a="$A"><xdr:twoCellAnchor><xdr:from><xdr:col>$col</xdr:col><xdr:colOff>0</xdr:colOff><xdr:row>0</xdr:row><xdr:rowOff>0</xdr:rowOff></xdr:from><xdr:to><xdr:col>${col+10}</xdr:col><xdr:colOff>0</xdr:colOff><xdr:row>22</xdr:row><xdr:rowOff>0</xdr:rowOff></xdr:to><xdr:graphicFrame macro=""><xdr:nvGraphicFramePr><xdr:cNvPr id="$n" name="Chart$n"/><xdr:cNvGraphicFramePr/></xdr:nvGraphicFramePr><xdr:xfrm><a:off x="0" y="0"/><a:ext cx="0" cy="0"/></xdr:xfrm><a:graphic><a:graphicData uri="$C"><c:chart xmlns:c="$C" xmlns:r="$R" r:id="chart"/></a:graphicData></a:graphic></xdr:graphicFrame><xdr:clientData/></xdr:twoCellAnchor></xdr:wsDr>""")
                rels("xl/drawings/_rels/drawing$n.xml.rels",rel("chart","chart","../charts/chart$n.xml"))
                append("[Content_Types].xml","</Types>","<Override PartName=\"/xl/drawings/drawing$n.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.drawing+xml\"/>")
            }
            else->{
                slideCount++;val s=slideCount
                put("ppt/slides/slide$s.xml","""<p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" xmlns:a="$A" xmlns:r="$R"><p:cSld><p:spTree><p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/><p:graphicFrame><p:nvGraphicFramePr><p:cNvPr id="2" name="Chart$n"/><p:cNvGraphicFramePr/><p:nvPr/></p:nvGraphicFramePr><p:xfrm><a:off x="500000" y="400000"/><a:ext cx="11100000" cy="5900000"/></p:xfrm><a:graphic><a:graphicData uri="$C"><c:chart xmlns:c="$C" r:id="chart"/></a:graphicData></a:graphic></p:graphicFrame></p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sld>""")
                rels("ppt/slides/_rels/slide$s.xml.rels",rel("layout","slideLayout","../slideLayouts/slideLayout1.xml")+rel("chart","chart","../charts/chart$n.xml"))
                append("ppt/presentation.xml","</p:sldIdLst>","<p:sldId id=\"${255+s}\" r:id=\"chartSlide$n\"/>")
                rels("ppt/_rels/presentation.xml.rels",rel("chartSlide$n","slide","slides/slide$s.xml"))
                append("[Content_Types].xml","</Types>","<Override PartName=\"/ppt/slides/slide$s.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slide+xml\"/>")
            }
        }
    }
    if(kind!="xlsx")append("[Content_Types].xml","</Types>","<Default Extension=\"xlsx\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet\"/>")
    return researchZip(files)
}
