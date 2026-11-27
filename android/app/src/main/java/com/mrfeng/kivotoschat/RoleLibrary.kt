package com.mrfeng.kivotoschat

import android.content.Context
import android.util.AtomicFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.UUID

internal const val MAX_ROLE_LIBRARY_BYTES=6*1024*1024
internal data class RoleTemplate(val id:String=UUID.randomUUID().toString(),val title:String,val name:String,
    val persona:String,val greeting:String="",val preferences:RolePreferences=RolePreferences(),val updatedAt:Long=System.currentTimeMillis())
internal data class RoleExample(val id:String=UUID.randomUUID().toString(),val title:String,val text:String,
    val updatedAt:Long=System.currentTimeMillis())
internal data class RoleLibrary(val templates:List<RoleTemplate> = emptyList(),val examples:List<RoleExample> = emptyList())
internal val starterRoleExamples=listOf(
    RoleExample("starter-natural","自然接话","用户示例：今天有点累。\n角色示例：那就先歇一会儿吧。不用急着找话题，聊点轻松的也好。",0),
    RoleExample("starter-greeting","少催促的主动问候","角色示例：突然想到一个有趣的问题：如果能去故事里的一个地方，你会选哪里？有空再聊就好。",0),
    RoleExample("starter-response","轻松回应","用户示例：我把计划做完了。\n角色示例：那这次可以安心给自己放个小假了。最让你满意的是哪一段？",0))

internal fun decodeRoleLibrary(bytes:ByteArray):RoleLibrary {
    require(bytes.size<=MAX_ROLE_LIBRARY_BYTES) { "模板库超过6MB。" }
    val raw=Charsets.UTF_8.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
        .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(bytes)).toString()
    return parseRoleLibrary(raw)
}

private fun libraryTitle(s:String)=s.trim().lowercase(Locale.ROOT)
internal fun validateRoleTemplate(t:RoleTemplate) {
    require(t.id.isNotBlank() && t.id.length<=100 && t.title.isNotBlank() && t.title==t.title.trim() && t.title.length<=60) { "模板名称需为1–60字。" }
    require(t.name.isNotBlank() && t.name.length<=100 && t.persona.length<=30000 && t.greeting.length<=8000) { "角色名称、设定或开场白超过长度限制。" }
    require(t.updatedAt in 0..253402300799999L)
    validateRolePreferences(t.preferences)
}
internal fun validateRoleExample(e:RoleExample) {
    require(e.id.isNotBlank() && e.id.length<=100 && e.title.isNotBlank() && e.title==e.title.trim() && e.title.length<=60) { "示例名称需为1–60字。" }
    require(e.text.isNotBlank() && e.text.length<=1200) { "语气示例需为1–1200字。" }
    require(e.updatedAt in 0..253402300799999L)
}
internal fun validateRoleLibrary(l:RoleLibrary) {
    require(l.templates.size<=30 && l.examples.size<=100) { "模板最多30份，语气示例最多100条。" }
    l.templates.forEach(::validateRoleTemplate);l.examples.forEach(::validateRoleExample)
    require(l.templates.map {it.id}.distinct().size==l.templates.size && l.examples.map {it.id}.distinct().size==l.examples.size) { "库中编号重复。" }
    require(l.templates.map {libraryTitle(it.title)}.distinct().size==l.templates.size && l.examples.map {libraryTitle(it.title)}.distinct().size==l.examples.size) { "库中名称重复，请改名。" }
}
internal fun upsertRoleTemplate(l:RoleLibrary,t:RoleTemplate):RoleLibrary =
    l.copy(templates=if(l.templates.any {it.id==t.id})l.templates.map {if(it.id==t.id)t else it} else l.templates+t).also(::validateRoleLibrary)
internal fun upsertRoleExample(l:RoleLibrary,e:RoleExample):RoleLibrary =
    l.copy(examples=if(l.examples.any {it.id==e.id})l.examples.map {if(it.id==e.id)e else it} else l.examples+e).also(::validateRoleLibrary)

internal fun roleLibraryJson(l:RoleLibrary):String {
    validateRoleLibrary(l)
    val templates=JSONArray(l.templates.map {t->JSONObject().put("id",t.id).put("title",t.title).put("name",t.name)
        .put("persona",t.persona).put("greeting",t.greeting).put("rolePreferences",rolePreferencesJson(t.preferences)).put("updatedAt",t.updatedAt)})
    val examples=JSONArray(l.examples.map {e->JSONObject().put("id",e.id).put("title",e.title).put("text",e.text).put("updatedAt",e.updatedAt)})
    return JSONObject().put("format","kivotos-role-library").put("version",1).put("templates",templates).put("examples",examples).toString(2)
        .also {require(it.toByteArray(Charsets.UTF_8).size<=MAX_ROLE_LIBRARY_BYTES) { "模板库超过6MB。" }}
}
internal fun parseRoleLibrary(raw:String):RoleLibrary {
    require(raw.toByteArray(Charsets.UTF_8).size<=MAX_ROLE_LIBRARY_BYTES) { "模板库超过6MB。" }
    checkJsonDepth(raw)
    val root=JSONObject(raw.removePrefix("\uFEFF"))
    fun keys(o:JSONObject,expected:Set<String>) {require(o.keys().asSequence().toSet()==expected) { "库文件含未知或缺失字段，请使用本应用导出的模板库。" }}
    fun text(o:JSONObject,key:String):String {require(o.get(key) is String);return o.getString(key)}
    fun timestamp(o:JSONObject):Long {require(o.get("updatedAt") is Long || o.get("updatedAt") is Int);return o.getLong("updatedAt")}
    keys(root,setOf("format","version","templates","examples"))
    require(root.get("format")=="kivotos-role-library" && root.get("version")==1) { "不支持此模板库格式。" }
    val t=root.getJSONArray("templates");val e=root.getJSONArray("examples")
    require(t.length()<=30 && e.length()<=100) { "模板或示例数量超过上限。" }
    return RoleLibrary((0 until t.length()).map {i->val row=t.getJSONObject(i)
        keys(row,setOf("id","title","name","persona","greeting","rolePreferences","updatedAt"))
        val prefs=row.getJSONObject("rolePreferences")
        keys(prefs,setOf("address","relationship","style","examples","replyLength","memoryScope"))
        RoleTemplate(text(row,"id"),text(row,"title"),text(row,"name"),text(row,"persona"),text(row,"greeting"),rolePreferencesFromConversation(row),timestamp(row))
    },(0 until e.length()).map {i->val row=e.getJSONObject(i)
        keys(row,setOf("id","title","text","updatedAt"));RoleExample(text(row,"id"),text(row,"title"),text(row,"text"),timestamp(row))
    }).also(::validateRoleLibrary)
}

internal data class RoleConfiguration(val name:String,val persona:String,val greeting:String,val preferences:RolePreferences)
internal fun roleConfiguration(c:Conversation)=RoleConfiguration(c.name,c.persona,c.greeting,c.rolePreferences)
internal fun templateFromRole(c:Conversation,title:String):RoleTemplate {
    require(c.members.isEmpty()) { "请从单人角色保存模板。" }
    return RoleTemplate(title=title.trim(),name=c.name,persona=c.persona,greeting=c.greeting,preferences=c.rolePreferences).also(::validateRoleTemplate)
}
internal val roleTemplateFields=listOf("name" to "角色名称","persona" to "角色设定","greeting" to "开场白配置",
    "address" to "对你的称呼","relationship" to "相处约定","style" to "说话风格","examples" to "说话示例",
    "replyLength" to "回复长度","memoryScope" to "记忆来源策略")
internal fun defaultTemplateFields(t:RoleTemplate):Set<String> = buildSet {
    if(t.preferences.style.isNotBlank())add("style")
    if(t.preferences.examples.isNotBlank())add("examples")
    add("replyLength")
}
internal fun applyRoleTemplate(c:Conversation,t:RoleTemplate,fields:Set<String>):Conversation {
    validateRoleTemplate(t)
    require(fields.isNotEmpty() && fields.all {key->roleTemplateFields.any {it.first==key}}) { "请至少选择一项要应用的设置。" }
    require(c.members.isEmpty() || fields.none {it in setOf("name","persona","greeting")}) { "群聊只可套用相处偏好。" }
    val p=c.rolePreferences;val q=t.preferences
    fun chosen(key:String,old:String,new:String)=if(key in fields)new else old
    return c.copy(name=chosen("name",c.name,t.name),persona=chosen("persona",c.persona,t.persona),greeting=chosen("greeting",c.greeting,t.greeting),
        rolePreferences=RolePreferences(chosen("address",p.address,q.address),chosen("relationship",p.relationship,q.relationship),chosen("style",p.style,q.style),
            chosen("examples",p.examples,q.examples),chosen("replyLength",p.replyLength,q.replyLength),chosen("memoryScope",p.memoryScope,q.memoryScope)))
}
internal fun newRoleFromTemplate(t:RoleTemplate):Conversation {
    validateRoleTemplate(t)
    val c=Conversation(name=t.name,persona=t.persona,greeting=t.greeting,rolePreferences=t.preferences)
    return if(c.greeting.isBlank())c else c.copy(messages=listOf(ChatMessage(text=renderCardText(c.greeting,c.name,c.rolePreferences.address.ifBlank {"老师"}),mine=false,mode=c.mode)))
}
internal fun roleTemplateFieldValue(c:Conversation,key:String):String = when(key) {
    "name"->c.name;"persona"->c.persona;"greeting"->c.greeting;"address"->c.rolePreferences.address
    "relationship"->c.rolePreferences.relationship;"style"->c.rolePreferences.style;"examples"->c.rolePreferences.examples
    "replyLength"->when(c.rolePreferences.replyLength){"short"->"简短";"detailed"->"适当展开";else->"自然"}
    "memoryScope"->roleMemoryScopeLabel(c.rolePreferences.memoryScope)
    else->error("未知模板字段")
}
internal fun withRoleExample(c:Conversation,e:RoleExample,append:Boolean):Conversation {
    validateRoleExample(e)
    val previous=c.rolePreferences.examples
    val text=if(!append || previous.isBlank())e.text else {
        require(previous.trim()!=e.text.trim()) { "当前已使用这段示例，无需重复追加。" }
        previous+"\n\n"+e.text
    }
    val prefs=c.rolePreferences.copy(examples=text)
    validateRolePreferences(prefs)
    return c.copy(rolePreferences=prefs)
}

internal data class RoleLibraryImport(val base:RoleLibrary,val merged:RoleLibrary,val addedTemplates:Int,val addedExamples:Int,val skipped:Int)
internal fun planRoleLibraryImport(base:RoleLibrary,incoming:RoleLibrary):RoleLibraryImport {
    validateRoleLibrary(base);validateRoleLibrary(incoming)
    var result=base;var templates=0;var examples=0;var skipped=0
    fun uniqueTitle(title:String,existing:List<String>):String {
        if(existing.none {libraryTitle(it)==libraryTitle(title)})return title
        for(i in 2..132){val next=title.take(48)+"（导入$i）";if(existing.none {libraryTitle(it)==libraryTitle(next)})return next}
        error("无法生成导入名称")
    }
    incoming.templates.forEach {t->
        if(result.templates.any {it.name==t.name && it.persona==t.persona && it.greeting==t.greeting && it.preferences==t.preferences})skipped++
        else {result=upsertRoleTemplate(result,t.copy(id=UUID.randomUUID().toString(),title=uniqueTitle(t.title,result.templates.map {it.title})));templates++}
    }
    incoming.examples.forEach {e->
        if(result.examples.any {it.text.trim()==e.text.trim()})skipped++
        else {result=upsertRoleExample(result,e.copy(id=UUID.randomUUID().toString(),title=uniqueTitle(e.title,result.examples.map {it.title})));examples++}
    }
    return RoleLibraryImport(base,result,templates,examples,skipped)
}

internal class RoleLibraryStore(context:Context) {
    private val file=AtomicFile(File(context.filesDir,"role-library-v1.json"))
    suspend fun load():RoleLibrary=withContext(Dispatchers.IO) {
        val bytes=try{file.openRead().use {readBounded(it,MAX_ROLE_LIBRARY_BYTES)}}catch(_:java.io.FileNotFoundException){return@withContext RoleLibrary()}
        decodeRoleLibrary(bytes)
    }
    suspend fun save(l:RoleLibrary)=withContext(Dispatchers.IO) {
        val bytes=roleLibraryJson(l).toByteArray(Charsets.UTF_8)
        val stream=file.startWrite()
        try{stream.write(bytes);file.finishWrite(stream)}catch(e:Exception){file.failWrite(stream);throw e}
    }
}
