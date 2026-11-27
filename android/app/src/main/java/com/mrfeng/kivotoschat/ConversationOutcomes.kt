package com.mrfeng.kivotoschat
import org.json.JSONObject
internal data class ConversationOutcome(val kind:String,val id:String,val title:String,val preview:String,val time:Long,val active:Boolean,val state:String)
internal fun conversationOutcomes(c:Conversation,research:List<JSONObject>,source:String,workflowStatus:(String)->WorkflowProgress?={null}):List<ConversationOutcome>{
    val result=mutableListOf<ConversationOutcome>()
    research.filter{it.optString("owner")==c.id}.forEach{r->val active=r.optString("stage") !in researchChatTerminal;result+=ConversationOutcome("研读",r.getString("id"),r.optString("question"),r.optString("answer").ifBlank{r.optString("error")},r.optLong("created"),active,if(active)"处理中"else when(r.optString("stage")){"done"->"已完成";"failed"->"未完成";"cancelled"->"已停止";else->"结果未确认"})}
    c.messages.filter{!it.mine}.forEach{m->
        val flow=workflowLinkId(m.detail,source)
        if(flow!=null){
            val progress=workflowStatus(flow)
            val preview=progress?.let{
                "已完成 ${it.completed}/${it.total} 步 · ${it.fileCount} 份文件"+
                    if(it.current.isNotBlank())"\n"+it.current else ""
            }
            result+=ConversationOutcome("流程",flow,"依赖流程 · "+flow.take(8),preview ?: "打开后按原编号核对。",m.time,progress?.running==true,progress?.label ?: "待核对")
            return@forEach
        }
        val id=mobileTaskId(m.detail,source)
        if(id!=null)result+=ConversationOutcome("制作",id,m.text.lineSequence().firstOrNull().orEmpty().take(100),m.text,m.time,m.taskPending,if(m.taskPending)"处理中"else"查看返回结果")
        else if(m.mode==c.mode&&m.status=="complete"&&m.detail.isBlank()&&!m.taskPending&&m.text.isNotBlank())result+=ConversationOutcome("回复",m.id,m.speaker.ifBlank{c.name}+"的回复",m.text,m.time,false,"可保存Word／表格")
    }
    c.assistantTasks.forEach{t->result+=ConversationOutcome("电脑",t.id,t.name,t.result.ifBlank{t.instruction},t.createdAt,t.status in setOf("running","queued"),taskLabel(t))}
    return result.distinctBy{it.kind+":"+it.id}.sortedByDescending{it.time}
}
internal fun filteredOutcomes(rows:List<ConversationOutcome>,kind:String,query:String,activeOnly:Boolean)=rows.filter{(kind=="全部"||it.kind==kind)&&(!activeOnly||it.active)&&(query.isBlank()||it.title.contains(query,true)||it.preview.contains(query,true)||it.id.contains(query,true))}
