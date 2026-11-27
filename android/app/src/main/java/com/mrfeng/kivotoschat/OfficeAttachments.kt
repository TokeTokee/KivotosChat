package com.mrfeng.kivotoschat

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource

internal val officeAttachmentExtensions=setOf("docx","xlsx","pptx")
internal fun officeTextCopyName(name:String):String{
    val stem=name.replace(Regex("[^\\w\\u3400-\\u9fff ()-]"),"_").take(60).ifBlank{"office"}
    val hash=java.security.MessageDigest.getInstance("SHA-256").digest(name.toByteArray()).take(4).joinToString(""){"%02x".format(it)}
    return "$stem-$hash.txt"
}
internal fun chatAttachmentReadLimit(name:String)=if(name.substringAfterLast('.').lowercase() in officeAttachmentExtensions)4*1024*1024 else 24000
internal fun readChatAttachmentBytes(name:String,input:InputStream):ByteArray{
    val limit=chatAttachmentReadLimit(name);val out=ByteArrayOutputStream();val buffer=ByteArray(8192)
    while(true){val n=input.read(buffer);if(n<0)break;require(out.size()+n<=limit){"附件超过读取上限（Office 4MB，文本24KB），未添加。"};out.write(buffer,0,n)}
    return out.toByteArray()
}
private fun Element.nodes(name:String,ns:String):List<Element>{val n=getElementsByTagNameNS(ns,name);return (0 until n.length).map{n.item(it) as Element}}
private fun Element.children():List<Element> = (0 until childNodes.length).map{childNodes.item(it)}.filterIsInstance<Element>()
private const val W="http://schemas.openxmlformats.org/wordprocessingml/2006/main"
private const val S="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
private const val P="http://schemas.openxmlformats.org/presentationml/2006/main"
private const val A="http://schemas.openxmlformats.org/drawingml/2006/main"
private const val R="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
private const val PKG="http://schemas.openxmlformats.org/package/2006/relationships"

internal fun parseOfficeXml(raw: ByteArray): org.w3c.dom.Document {
    require(!(raw.size>=4&&((raw[0]==0.toByte()&&raw[1]==0.toByte())||(raw[2]==0.toByte()&&raw[3]==0.toByte())))){"不支持UTF-32 Office XML。"}
    // Normalize XML encoding before checking declarations, including UTF-16 packages.
    val prefix=when{raw.size>=2&&raw[0]==(-1).toByte()&&raw[1]==(-2).toByte()->raw.toString(Charsets.UTF_16LE)
        raw.size>=2&&raw[0]==(-2).toByte()&&raw[1]==(-1).toByte()->raw.toString(Charsets.UTF_16BE)
        raw.size>=4&&raw[0]==0.toByte()->raw.toString(Charsets.UTF_16BE)
        raw.size>=4&&raw[1]==0.toByte()->raw.toString(Charsets.UTF_16LE)
        else->raw.toString(Charsets.UTF_8)}
    require(!Regex("<!\\s*(?:DOCTYPE|ENTITY)",RegexOption.IGNORE_CASE).containsMatchIn(prefix)){"Office XML包含不支持的声明。"}
    // Refuse pathological depth before constructing a DOM or recursively reading runs.
    var depth=0
    for(tag in Regex("<!--[\\s\\S]*?-->|<!\\[CDATA\\[[\\s\\S]*?]]>|<[^>]*>").findAll(prefix)){
        val t=tag.value
        if(t.startsWith("<?")||t.startsWith("<!"))continue
        if(t.startsWith("</"))depth-- else if(!t.endsWith("/>"))depth++
        require(depth in 0..96){"Office XML嵌套过深，未提取。"}
    }
    val factory=DocumentBuilderFactory.newInstance();factory.isNamespaceAware=true;factory.isExpandEntityReferences=false
    runCatching{factory.setFeature("http://xml.org/sax/features/external-general-entities",false)}
    runCatching{factory.setFeature("http://xml.org/sax/features/external-parameter-entities",false)}
    val parser=factory.newDocumentBuilder();parser.setEntityResolver{_,_->throw IllegalArgumentException("不允许外部XML内容")}
    return parser.parse(InputSource(ByteArrayInputStream(raw)))
}

/** Bounded local text extraction, never opens Office or follows external relationships. */
internal fun extractOfficeAttachment(name:String,bytes:ByteArray,textLimit:Int=6000,sourceEntries:Map<String,ByteArray>?=null):ChatAttachment{
    require(name.length in 1..116&&name.none{it.isISOControl()||it=='/'||it=='\\'}){"Office文件名无效或过长。"}
    val ext=name.substringAfterLast('.').lowercase();require(ext in officeAttachmentExtensions)
    require(sourceEntries!=null||bytes.size in 1..4*1024*1024){"Office附件最多4MB。"}
    val entries=linkedMapOf<String,ByteArray>();var expanded=0;var count=0
    if(sourceEntries!=null)entries.putAll(sourceEntries)else ZipInputStream(ByteArrayInputStream(bytes)).use{zip->while(true){val e=zip.nextEntry ?: break
        require(++count<=512){"Office压缩包项目过多。"}
        require(e.name.isNotBlank()&&!e.name.startsWith('/')&&!e.name.contains('\\')&&e.name.split('/').none{it==".."||it=="."}){"Office包路径无效。"}
        require(!entries.containsKey(e.name)){"Office包内存在重复文件。"}
        val out=ByteArrayOutputStream();val buf=ByteArray(8192)
        while(true){val n=zip.read(buf);if(n<0)break;expanded+=n;require(expanded<=8*1024*1024&&out.size()+n<=2*1024*1024){"Office解压内容过大，未提取。"};out.write(buf,0,n)}
        entries[e.name]=out.toByteArray()
    }}
    fun xml(path:String):Element{
        val raw=entries[path] ?: error("Office缺少必要内容：$path")
        return parseOfficeXml(raw).documentElement
    }
    fun links(path:String,base:String):Map<String,String>{
        val root=xml(path);require(root.namespaceURI==PKG&&root.localName=="Relationships")
        val map=linkedMapOf<String,String>()
        for(e in root.children()){
            if(e.namespaceURI!=PKG||e.localName!="Relationship")continue
            val id=e.getAttribute("Id");require(id.isNotBlank()&&!map.containsKey(id))
            if(e.getAttribute("TargetMode")=="External")continue
            val t=e.getAttribute("Target");require(t.isNotBlank()&&!t.contains('\\')&&!t.contains(':')&&!t.contains('?')&&!t.contains('#'))
            val resolved=if(t.startsWith('/'))t.removePrefix("/")else "$base/$t"
            val parts=mutableListOf<String>();for(p in resolved.split('/')){if(p=="..")require(parts.isNotEmpty()).also{parts.removeAt(parts.lastIndex)}else if(p!="."&&p.isNotEmpty())parts+=p}
            map[id]=parts.joinToString("/")
        };return map
    }
    val text=StringBuilder();var actual=0
    fun line(s:String){text.append(s).append('\n');require(text.length<=textLimit){"Office文字超过本次${textLimit}字预算，请在容量与资源调大或选较小文件；没有截断添加。"}}
    fun data(s:String){if(s.isNotBlank())actual++;line(s)}
    line("来源文件：$name；仅本地提取的文字副本，未执行文件。")
    when(ext){
        "docx"->{
            line("范围：正文段落与表格（可能含隐藏文字）；不含页眉页脚、批注、图片OCR和原排版。删除修订不带入，其他修订请先在Office确认。")
            val root=xml("word/document.xml");require(root.localName=="document"&&root.namespaceURI==W)
            val body=root.children().singleOrNull{it.localName=="body"&&it.namespaceURI==W} ?: error("Word正文缺失")
            fun content(n:Node):String=when{
                n is Element&&n.namespaceURI==W&&n.localName=="t"->n.textContent
                n is Element&&n.namespaceURI==W&&n.localName=="tab"->"\t"
                n is Element&&n.namespaceURI==W&&n.localName in setOf("br","cr")->"\n"
                n is Element&&n.namespaceURI==W&&n.localName in setOf("del","moveFrom")->""
                else->(0 until n.childNodes.length).joinToString(""){content(n.childNodes.item(it))}
            }
            fun block(e:Element){
                if(e.namespaceURI!=W)return
                when(e.localName){
                    "p"->data(content(e))
                    "tbl"->{line("[表格]");for(row in e.children().filter{it.localName=="tr"})data(row.children().filter{it.localName=="tc"}.joinToString("\t"){cell->cell.nodes("p",W).joinToString(" / "){content(it)}})}
                    "del","moveFrom"->Unit
                    else->e.children().forEach{block(it)}
                }
            }
            body.children().forEach{block(it)}
        }
        "xlsx"->{
            line("范围：全部工作表单元格（含隐藏表）；以单元格坐标标注。公式仅文件缓存值，未重算，可能过期；日期等保留底层值，图片/图表/格式未读取。")
            val workbook=xml("xl/workbook.xml");require(workbook.localName=="workbook"&&workbook.namespaceURI==S)
            val links=links("xl/_rels/workbook.xml.rels","xl")
            fun stringValue(e:Element)=e.children().filter{it.namespaceURI==S&&it.localName in setOf("t","r")}.joinToString(""){if(it.localName=="t")it.textContent else it.nodes("t",S).joinToString(""){t->t.textContent}}
            val strings=if(entries.containsKey("xl/sharedStrings.xml")){val r=xml("xl/sharedStrings.xml");require(r.localName=="sst"&&r.namespaceURI==S);r.nodes("si",S).map{stringValue(it)}}else emptyList()
            val sheets=workbook.nodes("sheet",S);require(sheets.size in 1..20){"工作表数量不支持（最多20张）。"}
            for(sheet in sheets){
                line("工作表：${sheet.getAttribute("name")}；状态：${sheet.getAttribute("state").ifBlank{"visible"}}")
                val path=links[sheet.getAttributeNS(R,"id")] ?: error("工作表关系缺失或为外部引用")
                require(path.startsWith("xl/worksheets/")&&path.endsWith(".xml"))
                val root=xml(path);require(root.localName=="worksheet"&&root.namespaceURI==S)
                val dataRoot=root.children().singleOrNull{it.namespaceURI==S&&it.localName=="sheetData"} ?: error("工作表数据区缺失")
                val seen=mutableSetOf<String>()
                for(c in dataRoot.children().filter{it.namespaceURI==S&&it.localName=="row"}.flatMap{row->row.children().filter{it.namespaceURI==S&&it.localName=="c"}}){
                    val address=c.getAttribute("r");require(Regex("[A-Z]{1,3}[1-9][0-9]{0,6}").matches(address)){"单元格坐标无效。"}
                    require(seen.add(address)){"工作表存在重复坐标，未猜测采用哪个值。"}
                    val children=c.children();val value=children.firstOrNull{it.namespaceURI==S&&it.localName=="v"}?.textContent
                    val formula=children.any{it.namespaceURI==S&&it.localName=="f"}
                    val v=when(c.getAttribute("t")){
                        "s"->{val i=value?.toIntOrNull() ?: error("共享文字索引无效");strings.getOrNull(i) ?: error("共享文字缺失")}
                        "inlineStr"->children.firstOrNull{it.namespaceURI==S&&it.localName=="is"}?.let{stringValue(it)}.orEmpty()
                        "b"->when(value){"1"->"TRUE";"0"->"FALSE";else->error("布尔值无效")}
                        "e"->"[单元格错误] "+value.orEmpty()
                        "","n","str","d"->value.orEmpty()
                        else->error("不支持的单元格类型，未猜测值")
                    }
                    if(v.isNotEmpty()||formula)data("$address\t$v"+(if(formula)if(value==null)" [公式无缓存，不可用]"else" [公式缓存，未重算]"else""))
                }
            }
        }
        "pptx"->{
            line("范围：幻灯片顺序和页面文字；不含图片OCR、讲者备注、母版与动画。")
            val presentation=xml("ppt/presentation.xml");require(presentation.namespaceURI==P&&presentation.localName=="presentation")
            val links=links("ppt/_rels/presentation.xml.rels","ppt");val slides=presentation.nodes("sldId",P)
            require(slides.size in 1..100){"幻灯片数量不支持（最多100页）。"}
            for((i,s) in slides.withIndex()){
                val path=links[s.getAttributeNS(R,"id")] ?: error("幻灯片关系缺失或为外部引用")
                require(path.startsWith("ppt/slides/")&&path.endsWith(".xml"))
                val root=xml(path);require(root.namespaceURI==P&&root.localName=="sld");line("幻灯片 ${i+1}")
                for(p in root.nodes("p",A))data(p.nodes("t",A).joinToString(""){it.textContent})
            }
        }
    }
    require(actual>0){"文件没有可提取的文字。"}
    return ChatAttachment(officeTextCopyName(name),text.toString().trimEnd()).also{validateChatAttachments(listOf(it),maxChars=textLimit)}
}

internal fun extractOfficeResource(row:LocalResourceFile,file:java.io.File,capacity:ResourceCapacity,textBudget:Int):ChatAttachment{
    val parts=linkedMapOf<String,ByteArray>();var total=0L;val seen=mutableSetOf<String>()
    java.util.zip.ZipFile(file).use{zip->val entries=zip.entries();var count=0
        while(entries.hasMoreElements()){val e=entries.nextElement();require(++count<=100000){"Office包项目超过100000。"};require(seen.add(e.name)){"Office包有重复项目。"}
            require(!e.name.startsWith('/')&&!e.name.contains('\\')&&e.name.split('/').none{it==".."})
            val needed=e.name in setOf("word/document.xml","xl/workbook.xml","xl/sharedStrings.xml","xl/_rels/workbook.xml.rels","ppt/presentation.xml","ppt/_rels/presentation.xml.rels")||Regex("xl/worksheets/[^/]+[.]xml|ppt/slides/[^/]+[.]xml").matches(e.name)
            if(!needed)continue
            val out=ByteArrayOutputStream();zip.getInputStream(e).use{input->val buffer=ByteArray(65536);while(true){val n=input.read(buffer);if(n<0)break;total+=n;require(total<=capacity.officeMB*MIB){"Office XML超过当前${capacity.officeMB}MB解析预算；原件仍在本机。"};out.write(buffer,0,n)}}
            parts[e.name]=out.toByteArray()
        }
    }
    return extractOfficeAttachment(row.name,byteArrayOf(),textBudget,parts)
}

internal fun prepareChatAttachment(name:String,bytes:ByteArray):ChatAttachment =
    if(name.substringAfterLast('.').lowercase() in officeAttachmentExtensions)extractOfficeAttachment(name,bytes)else decodeChatAttachment(name,bytes)
