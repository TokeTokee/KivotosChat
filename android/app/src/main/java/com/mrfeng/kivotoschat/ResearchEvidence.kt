package com.mrfeng.kivotoschat

import org.json.JSONObject
import org.json.JSONArray
import java.io.File
import java.util.UUID
import java.security.MessageDigest

internal data class ResearchCitation(val token:String,val located:Boolean,val evidence:String)
internal fun researchCitations(answer:String,snapshot:JSONObject?):List<ResearchCitation>{
    val docs=snapshot?.optJSONArray("documents") ?: JSONArray()
    return Regex("\\[D([1-9][0-9]{0,2}):([0-9]{1,6})(?:-([0-9]{1,6}))?\\]").findAll(answer).take(100).map{m->
        val id="D"+m.groupValues[1];val first=m.groupValues[2].toInt();val last=m.groupValues[3].toIntOrNull() ?: first
        val d=(0 until docs.length()).map{docs.getJSONObject(it)}.firstOrNull{it.optString("id")==id}
        val observed=mutableMapOf<Int,String>()
        if(d!=null){val text=d.optString("content")+"\n"+(d.optJSONArray("matches")?.let{a->(0 until a.length()).joinToString("\n"){a.optString(it)}} ?: "")
            text.lineSequence().forEach{line->Regex("^\\s*([0-9]+)\\|(.*)$").find(line)?.let{it.groupValues[1].toIntOrNull()?.let{n->observed[n]=it.groupValues[2]}}}}
        val valid=first>=1 && last>=first && last-first<1000 && (first..last).all{it in observed}
        ResearchCitation(m.value,valid,if(valid)(first..last).joinToString("\n"){"$it|${observed[it]}"}.take(3000) else "未在本次来源快照中定位这些行")
    }.distinctBy{it.token}.toList()
}
internal fun researchReport(job:JSONObject,snapshot:JSONObject?):String{
    require(job.optString("state")=="completed"){"只导出已完成分析。"}
    val text=job.optString("output");val checks=researchCitations(text,snapshot)
    return buildString{
        append("# Hermes研读报告\n\n原分析编号：${job.getString("id")}\n\n## 分析正文\n\n$text\n\n## 引用定位\n\n")
        append("行号可定位只证明本次片段包含这些行，不证明模型论断或引文含义正确。\n\n")
        if(checks.isEmpty())append("未找到可检查的[D1:行号]引用。\n")
        checks.forEach{append("${it.token}：${if(it.located)"行号可定位" else "未定位"}\n${it.evidence}\n\n")}
        val docs=snapshot?.optJSONArray("documents")
        append("## 本次来源快照\n\n")
        if(docs==null)append("没有本机来源快照，不能自动核对引用。\n")
        else for(i in 0 until docs.length())docs.getJSONObject(i).let{d->append("### ${d.optString("id")} · ${d.optString("name")}\n\nSHA256：${d.optString("sha256")}\n\n${if(d.optBoolean("truncated"))"部分内容" else "本次副本已读完"}\n\n${d.optString("content")}\n\n")}
    }
}
/** Local immutable evidence, namespaced by server credential digest; no credentials are stored. */
internal class ResearchEvidenceStore(private val root:File,scope:String){
    private val folder=File(root,MessageDigest.getInstance("SHA-256").digest(scope.toByteArray()).joinToString(""){"%02x".format(it)})
    private fun file(id:String):File{require(UUID.fromString(id).toString()==id);return File(folder,"$id.json")}
    @Synchronized fun save(id:String,value:JSONObject){
        require(value.toString().length<=25000)
        check(folder.isDirectory||folder.mkdirs())
        val target=file(id)
        if(target.exists()){require(target.readText()==value.toString()){"原分析来源快照已存在且不同。"};return}
        require(folder.listFiles{f->f.extension=="json"}!!.size<100){"本机已保存100份来源快照，请先导出报告；不会自动删除旧证据。"}
        val temp=File(folder,".$id.tmp")
        try{java.io.FileOutputStream(temp).use{it.write(value.toString().toByteArray(Charsets.UTF_8));it.fd.sync()};check(temp.renameTo(target))}finally{temp.delete()}
    }
    @Synchronized fun load(id:String):JSONObject?=runCatching{val p=file(id);if(p.isFile&&p.length()<=100000)JSONObject(p.readText()) else null}.getOrNull()
    @Synchronized fun remove(id:String):Boolean {val p=file(id);return !p.exists()||p.delete()}
}
