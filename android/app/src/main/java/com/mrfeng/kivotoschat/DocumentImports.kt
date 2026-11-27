package com.mrfeng.kivotoschat

import android.content.Context
import java.io.File
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.zip.ZipFile
import org.jsoup.Jsoup
import org.jsoup.parser.Parser

internal val readableTextExtensions=setOf("txt","text","csv","tsv","md","markdown","rst","json","jsonl","ndjson","xml","svg","yaml","yml","toml","ini","cfg","conf","properties","log","sql","py","js","jsx","ts","tsx","java","kt","kts","c","cpp","cc","h","hpp","cs","go","rs","rb","php","r","sh","ps1","bat","cmd","tex","srt","vtt","ass","ics","vcf","eml","ipynb")
internal val documentPackageExtensions=setOf("odt","ods","odp","epub","zip")
internal val formattedTextExtensions=setOf("html","htm","xhtml","rtf")
internal fun supportedDocumentName(name:String)=name.substringAfterLast('.').lowercase() in readableTextExtensions+officeAttachmentExtensions+legacyOfficeExtensions+documentPackageExtensions+formattedTextExtensions+archiveExtensions+ocrImageExtensions+setOf("pdf")||name.lowercase() in setOf("readme","license","licence","makefile","dockerfile",".gitignore",".env")

internal fun documentCharset(file:File):Charset{
    val b=file.inputStream().use{input->val buffer=ByteArray(65536);var size=0;while(size<buffer.size){val n=input.read(buffer,size,buffer.size-size);if(n<0)break;size+=n};buffer.copyOf(size)}
    if(b.size>=2&&b[0]==(-1).toByte()&&b[1]==(-2).toByte())return Charsets.UTF_16LE
    if(b.size>=2&&b[0]==(-2).toByte()&&b[1]==(-1).toByte())return Charsets.UTF_16BE
    if(b.size>=4){val sample=b.take(200);val even=sample.filterIndexed{i,_->i%2==0}.count{it==0.toByte()};val odd=sample.filterIndexed{i,_->i%2==1}.count{it==0.toByte()};if(odd>sample.size/5&&even==0)return Charsets.UTF_16LE;if(even>sample.size/5&&odd==0)return Charsets.UTF_16BE}
    val decoder=Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
    val result=decoder.decode(ByteBuffer.wrap(b),java.nio.CharBuffer.allocate(b.size+1),false)
    return if(result.isError)Charset.forName("GB18030")else Charsets.UTF_8
}
internal fun documentTextWindow(row:LocalResourceFile,file:File,offset:Long,budget:Int,description:String=""):ResourceTextWindow{
    val charset=documentCharset(file);require(offset>=0&&budget in 2..1000000)
    val content=InputStreamReader(file.inputStream(),charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)).use{reader->
        var skipped=0L;val buffer=CharArray(8192);while(skipped<offset){val n=reader.read(buffer,0,minOf(buffer.size.toLong(),offset-skipped).toInt());require(n>=0){"文字片段已到末尾。"};skipped+=n}
        val out=StringBuilder();while(out.length<=budget){val n=reader.read(buffer,0,minOf(buffer.size,budget+1-out.length));if(n<0)break;out.append(buffer,0,n)};out.toString()
    }
    var count=minOf(budget,content.length);val more=content.length>budget;if(more&&content[count-1].isHighSurrogate())count--
    val selected=content.take(count).removePrefix(if(offset==0L)"\uFEFF"else"")
    require((selected.isNotBlank()||more)&&selected.none{it.isISOControl()&&it !in setOf('\n','\r','\t','\u000C')}){"本段没有可读文字，或文件不是所选格式的文本。"}
    val info="[来源 ${row.name}；${row.size}字节；SHA256 ${row.hash}；字符${offset+1}-${offset+count}；${charset.name()}；"+(if(more||offset>0)"仅选定片段，不能当作已读全文"else"文字副本已到末尾")+if(description.isBlank())"]\n"else"；$description]\n"
    return ResourceTextWindow(ChatAttachment(officeTextCopyName(row.name),info+if(selected.isBlank())"[本片段只有空白，后面仍有内容；可选择下一片段。]"else selected),offset,if(more)offset+count else null,more||offset>0)
}
internal fun htmlDocumentText(html:String):String{
    val doc=Jsoup.parse(html);doc.select("script,style,noscript,iframe,object,embed,svg,template").remove()
    return doc.body().wholeText().replace(Regex("[ \\t]+")," ").replace(Regex("\n{3,}"),"\n\n").trim()
}
internal fun readBoundedDocument(file:File,limit:Long):String{
    require(file.length()<=limit){"格式解析内容超过当前解析预算；原件已保留，可在容量与资源调大后重选。"}
    return InputStreamReader(file.inputStream(),documentCharset(file).newDecoder().onMalformedInput(CodingErrorAction.REPORT)).use{reader->val out=StringBuilder();val b=CharArray(8192);while(true){val n=reader.read(b);if(n<0)break;require(out.length.toLong()+n<=limit){"文字超过解析预算。"};out.append(b,0,n)};out.toString().removePrefix("\uFEFF")}
}
private fun org.jsoup.nodes.Element.localTag()=tagName().substringAfter(':')
private fun org.jsoup.nodes.Element.documentTags(name:String)=allElements.filter{it.localTag()==name}
private fun org.jsoup.nodes.Element.documentAttr(name:String)=attributes().firstOrNull{it.key.substringAfter(':')==name}?.value.orEmpty()
internal fun packageDocumentText(file:File,ext:String,limit:Long):String{
    ZipFile(file).use{zip->
        val names=mutableSetOf<String>();val all=zip.entries();while(all.hasMoreElements()){val e=all.nextElement();require(names.size<100000&&names.add(e.name)&&!e.name.startsWith('/')&&!e.name.contains('\\')&&e.name.split('/').none{it==".."}){"压缩包路径或项目数量无效。"}}
        if(ext=="zip")return "ZIP目录清单，未读取内部文件正文：\n"+names.sorted().joinToString("\n"){name->"${name.replace('\n',' ')}\t${zip.getEntry(name).size}字节"}.also{require(it.length<=limit){"ZIP目录超过解析预算。"}}
        var used=0L
        fun entry(name:String):String{val e=zip.getEntry(name) ?: error("文档缺少内部内容：$name");val out=java.io.ByteArrayOutputStream();zip.getInputStream(e).use{input->val b=ByteArray(8192);while(true){val n=input.read(b);if(n<0)break;used+=n;require(used<=limit){"文档解压文字超过解析预算。"};out.write(b,0,n)}};val raw=out.toByteArray();val charset=when{raw.size>=2&&raw[0]==(-1).toByte()&&raw[1]==(-2).toByte()->Charsets.UTF_16LE;raw.size>=2&&raw[0]==(-2).toByte()&&raw[1]==(-1).toByte()->Charsets.UTF_16BE;else->Charsets.UTF_8};return charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(raw)).toString().removePrefix("\uFEFF")}
        fun xml(name:String):org.jsoup.nodes.Document{val s=entry(name);require(!Regex("<!\\s*(DOCTYPE|ENTITY)",RegexOption.IGNORE_CASE).containsMatchIn(s)){"XML声明不支持。"};return Jsoup.parse(s,"",Parser.xmlParser())}
        if(ext=="epub"){
            val container=xml("META-INF/container.xml");val root=container.documentTags("rootfile").firstOrNull()?.attr("full-path") ?: error("EPUB目录缺失")
            require(root in names);val opf=xml(root);val manifest=opf.documentTags("item").associateBy{it.attr("id")};val base=root.substringBeforeLast('/',"")
            fun resolve(href:String):String{require(!href.contains(':')&&!href.startsWith('/')&&!href.contains('\\'));val parts=mutableListOf<String>();for(encoded in (if(base.isBlank())href else "$base/$href").substringBefore('#').split('/')){val p=java.net.URLDecoder.decode(encoded.replace("+","%2B"),"UTF-8");require(p.none{it in ":/\\"||it.isISOControl()});when(p){".."->{require(parts.isNotEmpty());parts.removeAt(parts.lastIndex)};".",""->Unit;else->parts+=p}};return parts.joinToString("/")}
            val out=StringBuilder("EPUB阅读顺序文字，未读取图片、脚本或外部链接：\n")
            var actual=false
            for((i,ref) in opf.documentTags("itemref").withIndex()){val item=manifest[ref.attr("idref")] ?: error("EPUB章节引用缺失");val path=resolve(item.attr("href"));require(path in names);val text=htmlDocumentText(entry(path));if(text.isNotBlank())actual=true;out.append("\n章节${i+1}\n").append(text);require(out.length<=limit)}
            require(actual){"EPUB没有可提取的章节文字，图片章节本轮未做OCR。"};return out.toString()
        }
        val doc=xml("content.xml");val out=StringBuilder("OpenDocument文字副本，图片/原排版未读取，公式只保留文件缓存，未重算：\n")
        fun paragraphs(e:org.jsoup.nodes.Element)=e.allElements.filter{it.localTag() in setOf("p","h")}.joinToString("\n"){it.text()}
        var actual=false
        when(ext){
            "odt"->{val body=doc.documentTags("text").firstOrNull() ?: error("ODT正文缺失");val text=paragraphs(body);actual=text.isNotBlank();out.append(text)}
            "odp"->{for((i,page) in doc.documentTags("page").withIndex()){val text=paragraphs(page);if(text.isNotBlank())actual=true;out.append("\n幻灯片${i+1} ${page.documentAttr("name")}\n").append(text)}}
            "ods"->{for(table in doc.documentTags("table")){out.append("\n工作表 ${table.documentAttr("name")}\n");var index=1L
                for(row in table.documentTags("table-row").filter{it.parents().firstOrNull{p->p.localTag()=="table"}===table}){
                    val repeats=row.documentAttr("number-rows-repeated").ifBlank{"1"}.toLong();require(repeats in 1..1048576)
                    val cells=row.children().filter{it.localTag() in setOf("table-cell","covered-table-cell")}.map{cell->
                        val repeat=cell.documentAttr("number-columns-repeated").ifBlank{"1"}.toLong();require(repeat in 1..16384)
                        (paragraphs(cell).ifBlank{cell.documentAttr("value").ifBlank{cell.documentAttr("string-value").ifBlank{cell.documentAttr("date-value").ifBlank{cell.documentAttr("boolean-value")}}}})+(if(cell.documentAttr("formula").isNotBlank())" [公式缓存，未重算]"else"")+(if(repeat>1)" [重复列×$repeat]"else"")}
                    if(cells.any{it.isNotBlank()}){actual=true;out.append("行$index"+(if(repeats>1)" [重复行×$repeats]"else"")+"\t"+cells.joinToString("\t")+"\n")}
                    index+=repeats;require(index<=1048577)
                }
            }}
        };require(actual){"OpenDocument没有可提取的正文或单元格值，图片本轮未做OCR。"};require(out.length<=limit);return out.toString()
    }
}
internal suspend fun importDocument(context:Context,name:String,input:InputStream,capacity:ResourceCapacity,progress:(Long)->Unit={}):LocalResourceFile{
    require(supportedDocumentName(name)){"此格式暂不支持。可查看工具与设置→文件读取格式。"}
    return resourceFileStore(context).import(name,input,capacity,progress=progress)
}
internal fun readDocumentWindow(context:Context,row:LocalResourceFile,offset:Long,budget:Int,capacity:ResourceCapacity=ResourceSettings.current):ResourceTextWindow{
    val store=resourceFileStore(context);val file=store.file(row);val ext=row.name.substringAfterLast('.').lowercase()
    if(ext=="pdf")return pdfDocumentWindow(context,row,file,offset,budget,capacity)
    if(ext in ocrImageExtensions)return imageDocumentWindow(context,row,file,offset,budget,capacity)
    if(ext in archiveExtensions){
        val listing = resourceFileStore(context).derive(row,capacity) {
            val rows = archiveMembers(file,row.name,capacity)
            buildString {
                appendLine("压缩包目录。请选成员来读取正文。")
                rows.forEach { member ->
                    appendLine("${member.path} · ${member.size} 字节")
                    require(length <= capacity.officeMB * MIB) { "压缩包目录超出解析容量。" }
                }
            }
        }
        return documentTextWindow(row,listing,offset,budget,"仅为压缩包目录")
    }
    if(ext in readableTextExtensions||ext !in officeAttachmentExtensions+legacyOfficeExtensions+documentPackageExtensions+formattedTextExtensions)return documentTextWindow(row,file,offset,budget,"源文字；不运行代码、公式或配置")
    val derived=store.derive(row,capacity){
        val limit=capacity.officeMB*MIB
        when{
            ext in legacyOfficeExtensions -> extractLegacyOffice(file, ext)
            ext in officeAttachmentExtensions->extractOfficeResource(row,file,capacity,(limit/4).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()).text
            ext in documentPackageExtensions->packageDocumentText(file,ext,limit)
            ext=="rtf"->rtfDocumentText(readBoundedDocument(file,limit))
            else->htmlDocumentText(readBoundedDocument(file,limit))
        }.also{require(it.isNotBlank()){"没有提取到正文。"}}
    }
    return documentTextWindow(row,derived,offset,budget,"本机提取的文字副本，非原文件排版")
}
