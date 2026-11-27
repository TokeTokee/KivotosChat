package com.mrfeng.kivotoschat

import org.json.JSONArray
import org.json.JSONObject

internal const val MAX_CLOUD_KNOWLEDGE_BYTES=192*1024
internal data class KnowledgeCloud(val enabled:Boolean=false,val documentIds:Set<String> = emptySet(),val pending:Boolean=false,val error:String="",val syncedAt:Long=0,val retryAt:Long=0)
internal fun knowledgeCloudJson(s:KnowledgeCloud):JSONObject {
    require(s.documentIds.size<=30 && s.documentIds.all {it.isNotBlank() && it.length<=100})
    return JSONObject().put("enabled",s.enabled).put("documentIds",JSONArray(s.documentIds.sorted())).put("pending",s.pending).put("error",s.error.take(300)).put("syncedAt",s.syncedAt).put("retryAt",s.retryAt)
}
internal fun knowledgeCloudFromConversation(root:JSONObject):KnowledgeCloud {
    if(!root.has("knowledgeCloud"))return KnowledgeCloud()
    val o=root.getJSONObject("knowledgeCloud");require(o.get("enabled") is Boolean && o.get("pending") is Boolean)
    val ids=o.getJSONArray("documentIds");require(ids.length()<=30)
    val rows=(0 until ids.length()).map {require(ids.get(it) is String);ids.getString(it)}
    require(rows.distinct().size==rows.size)
    return KnowledgeCloud(o.getBoolean("enabled"),rows.toSet(),o.getBoolean("pending"),o.getString("error").take(300),o.getLong("syncedAt").coerceIn(0,253402300799999L),o.getLong("retryAt").coerceIn(0,253402300799999L)).also(::knowledgeCloudJson)
}
internal fun knowledgeCloudRevision(enabled:Boolean,budget:Int,documents:JSONArray):String {
    val digest=java.security.MessageDigest.getInstance("SHA-256")
    digest.update("kivotos-knowledge-v1".toByteArray(Charsets.UTF_8))
    fun field(s:String){val bytes=s.toByteArray(Charsets.UTF_8);digest.update((bytes.size.toString()+":").toByteArray(Charsets.US_ASCII));digest.update(bytes)}
    field(if(enabled)"1" else "0");field(budget.toString())
    for(i in 0 until documents.length()){val d=documents.getJSONObject(i);for(k in listOf("id","title","scope","text"))field(d.getString(k))}
    return digest.digest().joinToString(""){"%02x".format(it)}
}
internal fun knowledgeCloudContext(c:Conversation):JSONObject {
    val active=c.knowledgeCloud.enabled && c.knowledgeBook.enabled && c.members.isEmpty()
    val docs=JSONArray()
    if(active)c.knowledgeBook.documents.filter {it.enabled && it.id in c.knowledgeCloud.documentIds}.forEach {d->
        validateKnowledgeDoc(d);docs.put(JSONObject().put("id",d.id).put("title",d.title).put("text",d.text).put("scope",d.scope))
    }
    return JSONObject().put("enabled",active).put("budget",c.knowledgeBook.budget).put("documents",docs)
        .put("revision",knowledgeCloudRevision(active,c.knowledgeBook.budget,docs)).also {
            require(it.toString().toByteArray(Charsets.UTF_8).size<=MAX_CLOUD_KNOWLEDGE_BYTES){"所选云端资料超过192KB，请减少勾选；未上传任何部分。"}
        }
}
internal fun markKnowledgeCloudSync(before:List<Conversation>,after:List<Conversation>,owned:Set<String>)=after.map {c->
    val old=before.firstOrNull {it.id==c.id}
    fun relevant(v:Conversation)=listOf(v.knowledgeCloud.enabled,v.knowledgeCloud.documentIds,v.knowledgeBook.enabled,v.knowledgeBook.budget,v.members.isEmpty(),v.knowledgeBook.documents.filter {it.id in v.knowledgeCloud.documentIds}.map {listOf(it.id,it.title,it.text,it.scope,it.enabled)})
    if(c.id in owned && old!=null && (old.knowledgeCloud.enabled || c.knowledgeCloud.enabled || old.knowledgeCloud.pending) && relevant(old)!=relevant(c))
        c.copy(knowledgeCloud=c.knowledgeCloud.copy(pending=true,error="",retryAt=0)) else c
}
internal fun knowledgeCloudStatus(s:KnowledgeCloud):String=when {
    s.pending->"待服务器确认。"+s.error+"服务器可能仍保留上次同步的副本。"
    s.syncedAt==0L->"尚未上传资料。"
    s.enabled->"服务器已确认本次资料版本；已暂停或删除的资料不再用于后续生成。"
    else->"服务器已确认移除本角色当前可引用的资料正文。"
}
