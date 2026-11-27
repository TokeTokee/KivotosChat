package com.mrfeng.kivotoschat

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

internal val deliveryFormats=linkedMapOf("word" to "Word","xlsx" to "Excel","pptx" to "PPT","md" to "Markdown","csv" to "CSV")
internal const val LOCAL_DELIVERY_REFERENCE="应用提供手机本地交付：已收到的回复可从回复上方⋯制作Word、Excel、含数据图表的PPT、Markdown、CSV和ZIP。Excel需正文中有Markdown表格，可识别数字并生成合计；完整数值表可以生成可编辑柱状图；这些本机交付不要求电脑在线。用户要新内容时先正常给出完整正文和表格，需要导出可说明这个入口；未取得应用产物记录时不声称已经制作或保存文件。\n"
internal data class DeliveryRecipe(val id:String=UUID.randomUUID().toString(),val name:String,val formats:Set<String>,val totals:Boolean=true,val charts:Boolean=true)
internal fun deliveryRecipeJson(r:DeliveryRecipe)=JSONObject().put("id",r.id).put("name",r.name).put("formats",JSONArray(r.formats.toList())).put("totals",r.totals).put("charts",r.charts)
internal fun deliveryRecipeFromJson(j:JSONObject):DeliveryRecipe {
    val a=j.getJSONArray("formats");return DeliveryRecipe(j.getString("id"),j.getString("name"),List(a.length()){a.getString(it)}.toSet(),j.optBoolean("totals",true),j.optBoolean("charts",true)).also{
        require(it.name.isNotBlank()&&it.name.length<=80&&it.formats.isNotEmpty()&&it.formats.all{f->f in deliveryFormats})
    }
}
internal fun deliveryRecipeCommand(text:String):String?=Regex("^(?:请)?(?:用|使用)交付预设[：: ]+(.{1,80})$").matchEntire(text.trim().removeSuffix("。"))?.groupValues?.get(1)?.trim()
internal fun conversationDeliveryFormats(text:String):Set<String>? {
    val q=text.trim().replace(Regex("\\s+"),"")
    if(!Regex("^(?:请)?(?:把|将)?(?:刚才|上条|这条|上一次)(?:的)?(?:回复|回答|答复|结果)(?:保存|导出|整理|做)(?:为|成)").containsMatchIn(q))return null
    val tail=q.replace(Regex("^(?:请)?(?:把|将)?(?:刚才|上条|这条|上一次)(?:的)?(?:回复|回答|答复|结果)(?:保存|导出|整理|做)(?:为|成)"),"")
    val formats=buildSet{if(Regex("word|docx",RegexOption.IGNORE_CASE).containsMatchIn(tail))add("word");if(Regex("excel|xlsx",RegexOption.IGNORE_CASE).containsMatchIn(tail))add("xlsx");if(Regex("ppt|演示文稿",RegexOption.IGNORE_CASE).containsMatchIn(tail))add("pptx");if(Regex("markdown|(?<![a-z])md(?![a-z])",RegexOption.IGNORE_CASE).containsMatchIn(tail))add("md");if(Regex("csv",RegexOption.IGNORE_CASE).containsMatchIn(tail))add("csv")}
    if(formats.isEmpty())return null
    val remaining=tail.replace(Regex("(?i)powerpoint|markdown|docx|word|excel|xlsx|pptx|ppt|csv|md|演示文稿|文件|打包给我|打包|给我|并|和|与|及|、|，|,|。|！|!|\\+"),"")
    return formats.takeIf{remaining.isBlank()}
}
internal fun deliveryTitle(value:String)=value.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"),"_").trim().trimEnd('.').take(70).ifBlank{"会话交付"}
internal fun replyDeliveryArtifacts(title:String,message:ChatMessage,formats:Set<String>,totals:Boolean=true,charts:Boolean=true):List<ResearchArtifact>{
    require(formats.isNotEmpty()&&formats.all{it in deliveryFormats})
    val safe=deliveryTitle(title);val tables=replyTables(message.text);val source="消息 ${message.id} · ${modeLabel(message.mode)}"
    require(formats.intersect(setOf("xlsx","csv")).isEmpty()||tables.isNotEmpty()){"这条回复没有Markdown表格，先让角色整理为表格，再生成Excel／CSV。"}
    return buildList{
        for(format in deliveryFormats.keys.filter{it in formats})when(format){
            "word"->add(ResearchArtifact("$safe.docx","application/vnd.openxmlformats-officedocument.wordprocessingml.document",withDeliveryCharts(conversationWord(safe,message.text,source),"word",if(charts)deliveryChartPlans(tables)else emptyList())))
            "xlsx"->add(ResearchArtifact("$safe.xlsx","application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",withDeliveryCharts(conversationWorkbook(safe,tables,source,totals),"xlsx",if(charts)deliveryChartPlans(tables)else emptyList())))
            "pptx"->add(ResearchArtifact("$safe.pptx","application/vnd.openxmlformats-officedocument.presentationml.presentation",withDeliveryCharts(conversationPresentation(safe,message.text,source),"pptx",if(charts)deliveryChartPlans(tables)else emptyList())))
            "md"->add(ResearchArtifact("$safe.md","text/markdown",message.text.toByteArray(Charsets.UTF_8)))
            "csv"->tables.forEachIndexed{i,t->add(ResearchArtifact("$safe-表格${i+1}.csv","text/csv",replyCsv(t)))}
        }
    }
}
internal data class DeliveryFile(val name:String,val mime:String,val size:Int,val hash:String)
internal data class LocalDelivery(val id:String,val owner:String,val mode:String,val messageId:String,val sourceHash:String,val title:String,val created:Long,val files:List<DeliveryFile>,val sourceIds:List<String> = listOf(messageId))
internal fun deliveryJson(d:LocalDelivery)=JSONObject().put("id",d.id).put("owner",d.owner).put("mode",d.mode).put("messageId",d.messageId).put("sourceIds",JSONArray(d.sourceIds)).put("sourceHash",d.sourceHash).put("title",d.title).put("created",d.created).put("files",JSONArray(d.files.map{JSONObject().put("name",it.name).put("mime",it.mime).put("size",it.size).put("sha256",it.hash)}))
internal fun deliveryFromJson(j:JSONObject):LocalDelivery {val a=j.getJSONArray("files");return LocalDelivery(j.getString("id"),j.getString("owner"),j.getString("mode"),j.getString("messageId"),j.getString("sourceHash"),j.getString("title"),j.getLong("created"),List(a.length()){i->val f=a.getJSONObject(i);DeliveryFile(f.getString("name"),f.getString("mime"),f.getInt("size"),f.getString("sha256"))},j.optJSONArray("sourceIds")?.let{ids->List(ids.length()){ids.getString(it)}} ?: listOf(j.getString("messageId")))}
internal class LocalDeliveryStore(private val root:File){
    private fun ownerDir(owner:String)=File(root,researchHash(owner.toByteArray()))
    private fun directory(owner:String,id:String):File {require(UUID.fromString(id).toString()==id);return File(ownerDir(owner),id)}
    fun list(owner:String):List<LocalDelivery> = ownerDir(owner).listFiles().orEmpty().filter{it.isDirectory}.mapNotNull{d->runCatching{deliveryFromJson(JSONObject(File(d,"manifest.json").readText())).takeIf{it.owner==owner&&it.id==d.name}}.getOrNull()}.sortedByDescending{it.created}
    fun create(owner:String,message:ChatMessage,title:String,artifacts:List<ResearchArtifact>,id:String=UUID.randomUUID().toString()):LocalDelivery {
        require(artifacts.isNotEmpty()&&artifacts.map{it.name}.distinct().size==artifacts.size)
        val dir=directory(owner,id);if(dir.exists()&&!File(dir,"manifest.json").exists())dir.deleteRecursively();check(dir.mkdirs())
        try{
            val files=artifacts.map{a->require(a.name==File(a.name).name&&!a.name.contains('\\')&&!a.name.contains('/')&&a.name !in setOf(".","..","manifest.json"));File(dir,a.name).writeBytes(a.bytes);DeliveryFile(a.name,a.mime,a.bytes.size,a.sha256)}
            val sourceIds=if(message.detail.startsWith("delivery-group:"))message.detail.removePrefix("delivery-group:").split(',')else listOf(message.id)
            val record=LocalDelivery(id,owner,message.mode,message.id,researchHash(message.text.toByteArray()),title,System.currentTimeMillis(),files,sourceIds)
            File(dir,"manifest.json").writeText(deliveryJson(record).toString());return record
        }catch(e:Exception){dir.deleteRecursively();throw e}
    }
    fun read(record:LocalDelivery,file:DeliveryFile):ResearchArtifact {
        require(file in record.files&&File(file.name).name==file.name&&!file.name.contains('\\'))
        val data=File(directory(record.owner,record.id),file.name).readBytes()
        require(data.size==file.size&&researchHash(data)==file.hash){"本机产物已变化或不完整，请保留原记录，重新选择制作。"}
        return ResearchArtifact(file.name,file.mime,data)
    }
    fun bundle(record:LocalDelivery):ResearchArtifact {
        val files=record.files.associate{it.name to read(record,it).bytes}.toMutableMap()
        files["交付清单.json"]=deliveryJson(record).toString(2).toByteArray(Charsets.UTF_8)
        return ResearchArtifact(deliveryTitle(record.title)+"-交付包.zip","application/zip",researchZip(files))
    }
}
internal fun localDeliveryStore(context:android.content.Context)=LocalDeliveryStore(File(context.filesDir,"local-deliveries-v1"))
internal class DeliveryRecipes(context:android.content.Context){
    private val prefs=context.getSharedPreferences("delivery-recipes-v1",0)
    fun rows(owner:String):List<DeliveryRecipe>{return validDeliveryRecipes(prefs.getString(owner,"[]").orEmpty())}
    fun save(owner:String,recipe:DeliveryRecipe){deliveryRecipeFromJson(deliveryRecipeJson(recipe));val rows=rows(owner).filterNot{it.id==recipe.id||it.name==recipe.name}+recipe;check(prefs.edit().putString(owner,JSONArray(rows.map(::deliveryRecipeJson)).toString()).commit())}
    fun remove(owner:String,id:String){check(prefs.edit().putString(owner,JSONArray(rows(owner).filterNot{it.id==id}.map(::deliveryRecipeJson)).toString()).commit())}
    fun copy(source:String,target:String,id:String):DeliveryRecipe {require(source!=target);val old=rows(source).first{it.id==id};return old.copy(id=UUID.randomUUID().toString()).also{save(target,it)}}
}

internal fun validDeliveryRecipes(raw:String):List<DeliveryRecipe>{
    val array=runCatching{JSONArray(raw)}.getOrNull()?:return emptyList()
    return (0 until array.length()).mapNotNull{runCatching{deliveryRecipeFromJson(array.getJSONObject(it))}.getOrNull()}
}
