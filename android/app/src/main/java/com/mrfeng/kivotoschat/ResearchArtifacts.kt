package com.mrfeng.kivotoschat

import org.json.JSONObject
import org.json.JSONArray
import java.io.File
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipOutputStream
import java.util.zip.ZipEntry

internal fun researchHash(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it)}
internal data class ResearchArtifact(val name:String,val mime:String,val bytes:ByteArray){val sha256 get()=researchHash(bytes)}
internal fun researchZip(files:Map<String,ByteArray>):ByteArray{
    val out=ByteArrayOutputStream()
    ZipOutputStream(out).use{z->files.forEach{(name,bytes)->
        require(name.isNotBlank()&&!name.startsWith('/')&&name.split('/').none{it in setOf("..",".","")}&&!name.contains('\\'))
        z.putNextEntry(ZipEntry(name).apply{time=0});z.write(bytes);z.closeEntry()
    }}
    return out.toByteArray()
}
/** Evidence is the immutable read snapshot, never the current selected file or chat history. */
internal fun validateResearchDelivery(run:JSONObject,envelope:JSONObject):JSONObject{
    require(run.getString("stage")=="done"&&run.has("analysisJob")){"分析尚未完成，不能生成报告。"}
    val job=run.getJSONObject("analysisJob")
    require(job.getString("id")==run.getString("analysisId")&&job.getString("state")=="completed"&&job.getString("output").isNotBlank())
    require(job.getString("output").length<=30000&&run.getString("question").length<=1000)
    require(envelope.getString("sourceId")==run.getString("readId")){"来源快照不属于这份报告。"}
    val result=envelope.getJSONObject("result")
    require(result.toString()==run.getJSONObject("readResult").toString()){"原读取结果与来源快照不同，未生成报告。"}
    val checked=researchReadResult(JSONObject().put("id",run.getString("readId")).put("kind","native-page").put("state","completed").put("output",result.toString()))
    require(checked!=null){"来源结构未通过核对。"}
    listOf("readId","analysisId").forEach{require(UUID.fromString(run.getString(it)).toString()==run.getString(it))}
    return result
}

/** Static Word package. File contents are escaped text, never macros, fields or remote links. */
internal fun researchWordReport(run:JSONObject,envelope:JSONObject):ByteArray{
    val result=validateResearchDelivery(run,envelope);val job=run.getJSONObject("analysisJob")
    val body=StringBuilder()
    fun p(text:String,style:String="Normal"){
        body.append("<w:p><w:pPr><w:pStyle w:val=\"$style\"/></w:pPr><w:r><w:t xml:space=\"preserve\">${reportXml(text)}</w:t></w:r></w:p>")
    }
    fun heading(text:String)=p(text,"Heading1")
    p("资料研读报告","Title")
    p(run.getString("question").replace(Regex("\\s+")," "),"Subtitle")
    p("本报告汇集本次资料分析、引用定位和只读来源片段。分析结论由原模型请求生成；报告在手机本地排版，没有再次调用模型。请结合原文核对结论及资料范围。")
    heading("分析结果")
    job.getString("output").lines().forEach{line->
        val m=Regex("^#{1,3}\\s+(.{1,100})$").matchEntire(line)
        if(m!=null)p(m.groupValues[1],"Heading2")else p(line)
    }
    heading("来源范围")
    p("读取编号 ${run.getString("readId")}","Caption");p("分析编号 ${run.getString("analysisId")}","Caption")
    val docs=result.getJSONArray("documents")
    for(i in 0 until docs.length())docs.getJSONObject(i).let{d->
        p("${d.getString("id")} ${d.optString("name")}","Heading2")
        p(if(d.optBoolean("truncated"))"本次仅返回部分片段；不能把未命中当作全文没有。"else"本节保存本次工具返回的内容；范围以原生读取回执为准。")
        p("源副本 SHA256 ${d.getString("sha256")}","Caption")
        d.getString("content").lines().forEach{p(it,"Source")}
        val matches=d.optJSONArray("matches")
        if(matches!=null&&matches.length()>0){p("定位命中片段","Heading2");for(n in 0 until matches.length())matches.getString(n).lines().forEach{p(it,"Source")}}
    }
    heading("引用核对")
    p("行号可定位只表明本次来源片段含有这些行，不证明模型结论或引文含义正确。")
    val citations=researchCitations(job.getString("output"),result)
    if(citations.isEmpty())p("分析正文未包含可自动检查的来源行号引用。")
    citations.forEach{c->p(c.token+if(c.located)" 行号可定位"else" 未定位","Heading2");c.evidence.lines().forEach{p(it,"Source")}}
    body.append("<w:sectPr><w:pgSz w:w=\"12240\" w:h=\"15840\"/><w:pgMar w:top=\"1134\" w:right=\"1134\" w:bottom=\"1134\" w:left=\"1134\"/></w:sectPr>")
    val styles=StringBuilder("""<w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii="Calibri" w:hAnsi="Calibri" w:eastAsia="等线"/><w:color w:val="000000"/><w:sz w:val="22"/></w:rPr></w:rPrDefault><w:pPrDefault><w:pPr><w:spacing w:after="120" w:line="300" w:lineRule="auto"/><w:widowControl/></w:pPr></w:pPrDefault></w:docDefaults>""")
    listOf(Triple("Normal",22,false),Triple("Title",36,true),Triple("Subtitle",24,false),Triple("Heading1",28,true),Triple("Heading2",24,true),Triple("Caption",18,false),Triple("Source",20,false)).forEach{(name,size,bold)->
        styles.append("<w:style w:type=\"paragraph\" w:styleId=\"$name\"><w:name w:val=\"$name\"/><w:pPr>"+(if(name in setOf("Title","Subtitle","Heading1","Heading2"))"<w:keepNext/>"else"")+"<w:spacing w:before=\"${if(name.startsWith("Heading"))200 else 0}\" w:after=\"120\"/></w:pPr><w:rPr><w:color w:val=\"000000\"/><w:sz w:val=\"$size\"/>"+(if(bold)"<w:b/>"else"")+"</w:rPr></w:style>")
    };styles.append("</w:styles>")
    fun xml(s:String)=("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"+s).toByteArray(Charsets.UTF_8)
    return researchZip(linkedMapOf(
        "[Content_Types].xml" to xml("""<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/><Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/></Types>"""),
        "_rels/.rels" to xml("""<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="document" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>"""),
        "word/_rels/document.xml.rels" to xml("""<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="styles" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/></Relationships>"""),
        "word/document.xml" to xml("""<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>$body</w:body></w:document>"""),
        "word/styles.xml" to xml(styles.toString())
    ))
}

internal fun researchDeliverables(run:JSONObject,envelope:JSONObject):List<ResearchArtifact>{
    val result=validateResearchDelivery(run,envelope);val id=run.getString("analysisId")
    val md=ResearchArtifact("研读报告.md","text/markdown",researchReport(run.getJSONObject("analysisJob"),result).toByteArray(Charsets.UTF_8))
    val word=ResearchArtifact("研读报告.docx","application/vnd.openxmlformats-officedocument.wordprocessingml.document",researchWordReport(run,envelope))
    val files=linkedMapOf(word.name to word.bytes,md.name to md.bytes)
    val docs=result.getJSONArray("documents");val sources=JSONArray()
    for(i in 0 until docs.length())docs.getJSONObject(i).let{d->
        val path="sources/${d.getString("id")}.txt"
        val content=("来源名称：${d.optString("name")}\n源副本SHA256：${d.getString("sha256")}\n本次返回${if(d.optBoolean("truncated"))"部分片段"else"的内容"}，不是对原文件持续未变的保证。\n\n${d.getString("content")}\n\n定位片段：\n"+(d.optJSONArray("matches")?.let{a->(0 until a.length()).joinToString("\n"){a.getString(it)}} ?: "")).toByteArray(Charsets.UTF_8)
        files[path]=content;sources.put(JSONObject().put("id",d.getString("id")).put("name",d.optString("name")).put("originalCopySha256",d.getString("sha256")).put("partial",d.optBoolean("truncated")).put("file",path))
    }
    val citations=JSONArray(researchCitations(run.getJSONObject("analysisJob").getString("output"),result).map{JSONObject().put("token",it.token).put("lineLocated",it.located).put("evidence",it.evidence)})
    files["citations.json"]=citations.toString(2).toByteArray(Charsets.UTF_8)
    files["说明.txt"]="本包仅含原分析和本次读取返回的片段，不附带完整原文件、聊天、角色记忆、服务器地址或凭据。源副本哈希与包内片段文件哈希含义不同；行号定位不证明结论正确。生成本包未重新调用模型或执行原任务。".toByteArray(Charsets.UTF_8)
    val manifest=JSONObject().put("schema","kivotos-research-delivery-v1").put("readId",run.getString("readId")).put("analysisId",id).put("sources",sources)
        .put("files",JSONArray(files.map{(name,bytes)->JSONObject().put("name",name).put("size",bytes.size).put("sha256",researchHash(bytes))}))
    files["manifest.json"]=manifest.toString(2).toByteArray(Charsets.UTF_8)
    return listOf(word,md,ResearchArtifact("研读报告与来源.zip","application/zip",researchZip(files)))
}

internal class ResearchArtifactStore(private val root:File,scope:String){
    private val folder=File(root,researchHash(scope.toByteArray(Charsets.UTF_8)))
    private fun directory(id:String):File{require(UUID.fromString(id).toString()==id);return File(folder,id)}
    @Synchronized fun ensure(run:JSONObject,envelope:JSONObject):JSONObject{
        val id=run.getString("analysisId");val target=directory(id)
        validateResearchDelivery(run,envelope)
        val fingerprint=researchHash((id+"\n"+run.getString("readId")+"\n"+run.getString("question")+"\n"+run.getJSONObject("analysisJob").getString("output")+"\n"+envelope.toString()).toByteArray(Charsets.UTF_8))
        if(target.exists()){
            val old=File(target,"receipt.json");require(old.isFile&&old.length()<=8000){"产物登记缺失，未覆盖。"}
            val existing=JSONObject(old.readText())
            require(existing.getString("schema")=="kivotos-local-research-artifacts-v1"&&existing.getString("analysisId")==id&&existing.getString("sourceFingerprint")==fingerprint){"已存在产物的来源不同，未覆盖。"}
            listOf("研读报告.docx","研读报告.md","研读报告与来源.zip").forEach{read(id,it)}
            return existing
        }
        val values=researchDeliverables(run,envelope)
        val receipt=JSONObject().put("schema","kivotos-local-research-artifacts-v1").put("analysisId",id).put("sourceFingerprint",fingerprint).put("files",JSONArray(values.map{JSONObject().put("name",it.name).put("mime",it.mime).put("size",it.bytes.size).put("sha256",it.sha256)}))
        check(folder.isDirectory||folder.mkdirs());require(folder.listFiles{f->f.isDirectory&&!f.name.startsWith('.')}.orEmpty().size<80){"报告缓存已满，请保存需要的报告并清理旧缓存。"}
        val temp=File(folder,".$id-${UUID.randomUUID()}");check(temp.mkdir())
        try{
            (values.map{it.name to it.bytes}+listOf("receipt.json" to receipt.toString().toByteArray(Charsets.UTF_8))).forEach{(name,bytes)->java.io.FileOutputStream(File(temp,name)).use{it.write(bytes);it.fd.sync()}}
            check(temp.renameTo(target)){"产物保存未完成，未覆盖已有文件。"}
        }finally{temp.listFiles().orEmpty().forEach{it.delete()};temp.delete()}
        return receipt
    }
    @Synchronized fun read(id:String,name:String):ResearchArtifact{
        require(name in setOf("研读报告.docx","研读报告.md","研读报告与来源.zip"))
        val dir=directory(id);val metadata=File(dir,"receipt.json");require(metadata.isFile&&metadata.length()<=8000){"产物登记缺失，请保留原分析编号。"}
        val receipt=JSONObject(metadata.readText());require(receipt.getString("analysisId")==id)
        val list=receipt.getJSONArray("files");val row=(0 until list.length()).map{list.getJSONObject(it)}.single{it.getString("name")==name}
        val file=File(dir,name);require(file.isFile&&file.length()==row.getLong("size")&&file.length()<=2_000_000){"产物文件缺失或大小变化，未当作有效文件。"}
        val bytes=file.readBytes();require(researchHash(bytes)==row.getString("sha256")){"产物校验失败，未发送或覆盖。"}
        return ResearchArtifact(name,row.getString("mime"),bytes)
    }
    @Synchronized fun remove(id:String){
        val dir=directory(id);if(!dir.exists())return
        require(dir.listFiles().orEmpty().all{it.name in setOf("receipt.json","研读报告.docx","研读报告.md","研读报告与来源.zip")&&it.isFile}){"缓存目录包含未知内容，未清理。"}
        dir.listFiles().orEmpty().forEach{check(it.delete())};check(dir.delete())
    }
}
