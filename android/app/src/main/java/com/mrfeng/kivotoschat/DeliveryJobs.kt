package com.mrfeng.kivotoschat

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

internal fun deliverySource(c:Conversation,chosenId:String?=null):ChatMessage? {
    val last=if(chosenId!=null)c.messages.firstOrNull{it.id==chosenId&&!it.mine} else
        c.messages.lastOrNull{!it.mine&&it.mode==c.mode&&it.status=="complete"&&!it.taskPending&&it.text.isNotBlank()&&!it.id.endsWith("-progress")}
    if(chosenId==null){
        val task=c.assistantTasks.filter{it.status=="completed"&&it.mode==c.mode&&it.result.isNotBlank()}.maxByOrNull{it.createdAt}
        if(task!=null&&(last==null||task.createdAt>last.time))return ChatMessage(id=task.id+"-result",text=task.result,mine=false,mode=task.mode,detail="delivery-task:"+task.id)
    }
    if(last==null)return null
    val task=taskForReceipt(c,last) ?: c.assistantTasks.firstOrNull{last.id.startsWith(it.id+"-voice-end-")}
    if(task!=null){if(task.status!="completed"||task.result.isBlank())return null;return last.copy(text=task.result,detail="delivery-task:"+task.id)}
    if(chosenId!=null||c.members.isEmpty()||last.speakerId !in c.members.map{it.id})return last
    val end=c.messages.indexOf(last)
    val anchor=last.replyToId
    if(anchor.isBlank())return last
    val start=c.messages.take(end+1).indexOfLast{it.mine&&it.mode==last.mode}+1
    val siblings=c.messages.subList(start,end+1).filter{!it.mine&&it.mode==last.mode&&it.status=="complete"&&it.speakerId in c.members.map{m->m.id}&&
        !it.taskPending&&taskForReceipt(c,it)==null&&(anchor.isBlank()||it.replyToId==anchor)}
    return if(siblings.size<=1)last else last.copy(text=siblings.joinToString("\n\n"){"## ${it.speaker}\n${it.text}"},detail="delivery-group:"+siblings.joinToString(","){it.id})
}
internal fun deliveryJobMessage(j:JSONObject)=ChatMessage(id=j.getString("messageId"),text=j.getString("text"),mine=false,mode=j.getString("mode"),detail=j.optString("sourceDetail"))
internal fun newDeliveryJob(owner:String,message:ChatMessage,title:String,formats:Set<String>,totals:Boolean,charts:Boolean)=JSONObject()
    .put("id",UUID.randomUUID().toString()).put("owner",owner).put("messageId",message.id).put("mode",message.mode)
    .put("text",message.text).put("sourceDetail",message.detail).put("sourceHash",researchHash(message.text.toByteArray())).put("title",deliveryTitle(title))
    .put("formats",JSONArray(formats.toList())).put("totals",totals).put("charts",charts).put("created",System.currentTimeMillis()).put("state","queued")
internal fun deliveryJobFormats(j:JSONObject)=j.getJSONArray("formats").let{a->List(a.length()){a.getString(it)}.toSet()}
internal fun sameDeliveryRequest(a:JSONObject,b:JSONObject)=listOf("owner","messageId","mode","sourceHash","title").all{a.optString(it)==b.optString(it)}&&
    deliveryJobFormats(a)==deliveryJobFormats(b)&&a.optBoolean("totals")==b.optBoolean("totals")&&a.optBoolean("charts")==b.optBoolean("charts")
internal class DeliveryJobStore(private val root:File){
    @Synchronized fun trimCompletedPlanning(keep:Int){
        require(keep>=1)
        val completed=root.listFiles().orEmpty().filter{it.extension=="json"}.mapNotNull{f->runCatching{f to JSONObject(f.readText())}.getOrNull()}
            .filter{(_,j)->j.optString("state")=="done"&&j.has("plan")}.sortedBy{it.second.optLong("created")}
        completed.dropLast(keep).forEach{(file,_)->file.delete()}
    }
    @Synchronized fun rows()=root.listFiles().orEmpty().filter{it.extension=="json"}.mapNotNull{runCatching{JSONObject(it.readText())}.getOrNull()}.sortedBy{it.optLong("created")}
    @Synchronized fun put(j:JSONObject){
        val id=j.getString("id");require(UUID.fromString(id).toString()==id);root.mkdirs()
        val target=File(root,"$id.json");val tmp=File(root,"$id.tmp");tmp.writeText(j.toString())
        Files.move(tmp.toPath(),target.toPath(),StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE)
    }
}
internal fun runDeliveryJob(j:JSONObject,files:LocalDeliveryStore,build:(JSONObject)->List<ResearchArtifact>):LocalDelivery {
    require(j.getString("sourceHash")==researchHash(j.getString("text").toByteArray())){"交付来源快照不完整，未继续制作。"}
    // The delivery ID is the job ID. A crash after the manifest cannot create a second output set.
    files.list(j.getString("owner")).firstOrNull{it.id==j.getString("id")}?.let{
        require(it.sourceHash==j.getString("sourceHash")&&it.messageId==j.getString("messageId")&&it.mode==j.getString("mode")){"交付记录来源不符，未混用结果。"}
        it.files.forEach{f->files.read(it,f)};return it
    }
    return files.create(j.getString("owner"),deliveryJobMessage(j),j.getString("title"),build(j),j.getString("id"))
}
internal fun fileTaskPublication(c:Conversation,t:AssistantTask,result:TextFilePreview):Conversation {
    require(t.status=="completed"&&result.summary.isNotBlank())
    val id = t.id + "-result"
    val time = c.messages.firstOrNull { it.id == id }?.time ?: System.currentTimeMillis()
    fun belongs(message: ChatMessage) = message.id == id || message.detail == "file-result:" + t.id
    val insertion = c.messages.indexOfFirst(::belongs).takeIf { it >= 0 } ?: c.messages.size
    val base = c.messages.filterNot(::belongs)
    val published = ChatMessage(id = id, text = result.summary, mine = false, mode = t.mode, time = time,
        detail = "file-result:" + t.id, replyToId = t.id + "-request", speaker = FILE_ASSISTANT_LABEL)
    val at = insertion.coerceAtMost(base.size)
    val reviewId=t.id+"-review"
    val partner=filePartner(c,t.instruction)
    val other=result.replies.firstOrNull{partner!=null && it.speakerId==partner.id}?.copy(id=reviewId,time=time+1,detail="file-review:"+t.id,replyToId=t.id+"-request")
        ?:base.firstOrNull{it.id==reviewId}
    return c.copy(messages=base.take(at).filterNot{it.id==reviewId}+signedReceipt(c,published,t.instruction)+listOfNotNull(other)+base.drop(at).filterNot{it.id==reviewId})
}
