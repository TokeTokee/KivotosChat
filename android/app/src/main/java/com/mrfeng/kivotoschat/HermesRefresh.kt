package com.mrfeng.kivotoschat

import org.json.JSONObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class HermesPendingTask(val owner:String,val record:JSONObject)
internal data class HermesTaskObservation(val id:String,val state:String,val checkedAt:Long,val error:String="")
internal fun originalHermesRequestMatches(record:JSONObject?,id:String)=record?.optBoolean("attempted")==true&&record.optJSONObject("body")?.optString("id")==id
internal fun sameHermesPending(a:JSONObject?,b:JSONObject):Boolean = a!=null&&a.optBoolean("attempted")&&
    a.optString("scope")==b.optString("scope")&&a.optString("anchor")==b.optString("anchor")&&
    a.optString("phase","reply")==b.optString("phase","reply")&&a.optString("mode","dialogue")==b.optString("mode","dialogue")&&
    a.optJSONObject("body")?.optString("id")==b.optJSONObject("body")?.optString("id")&&
    a.optJSONObject("body")?.optString("thread")==b.optJSONObject("body")?.optString("thread")
internal fun recoverableHermesReply(c:Conversation,record:JSONObject,source:String):Boolean{
    if(!record.optBoolean("attempted")||record.optString("phase","reply")!="reply"||record.optString("scope")!=source)return false
    if(record.optJSONObject("body")?.optString("thread")!=c.id)return false
    val mode=record.optString("mode","dialogue");if(mode !in setOf("story","dialogue"))return false
    val anchor=record.optString("anchor");if(anchor.isBlank())return false
    if(c.messages.lastOrNull{it.mine&&it.mode==mode&&it.status!="withdrawn"}?.id!=anchor)return false
    return c.messages.none{!it.mine&&it.mode==mode&&it.replyToId==anchor&&it.status=="complete"&&it.text.isNotBlank()}
}
internal fun taskRefreshDelay(active:Boolean,failures:Int=0):Long = if(failures>0)(3000L*(1L shl failures.coerceAtMost(3))).coerceAtMost(24000L)else if(active)3000L else 12000L

/** Only reads existing jobs. Delivery must validate the original owner/anchor again. */
internal class HermesPendingPoller(
    private val rows:()->List<HermesPendingTask>,private val current:(String)->JSONObject?,
    private val source:()->String,private val available:()->Boolean,
    private val rpc:suspend(ApiConfig,JSONObject)->JSONObject,
    private val observe:(String,HermesTaskObservation)->Unit,
    private val deliver:suspend(HermesPendingTask,JSONObject)->Unit,
    private val clock:()->Long=System::currentTimeMillis
){
    private val mutex=Mutex();private var cursor=0
    private val retryAt=mutableMapOf<String,Long>();private val failures=mutableMapOf<String,Int>()
    fun foregroundWake(){retryAt.clear()}
    suspend fun tick(config:ApiConfig)=mutex.withLock{
        val expected=hermesConfigScope(config);if(!available()||source()!=expected)return@withLock
        val candidates=rows().filter{it.record.optBoolean("attempted")&&it.record.optString("scope")==expected&&it.record.optJSONObject("body")?.optString("thread")==it.owner}
        if(candidates.isEmpty())return@withLock
        val currentIds=candidates.map{it.record.getJSONObject("body").getString("id")}.toSet()
        retryAt.keys.retainAll(currentIds);failures.keys.retainAll(currentIds)
        val selection=(0 until minOf(2,candidates.size)).map{candidates[(cursor+it)%candidates.size]};cursor=(cursor+selection.size)%candidates.size
        for(task in selection){
            if(!available()||source()!=expected)break
            if(!sameHermesPending(current(task.owner),task.record))continue
            val id=task.record.getJSONObject("body").getString("id")
            if(clock()<(retryAt[id] ?: 0L))continue
            try{
                val job=rpc(config,JSONObject().put("action","hermes-get").put("id",id).put("thread",task.owner)).getJSONObject("job")
                if(source()!=expected||!sameHermesPending(current(task.owner),task.record))continue
                require(job.getString("id")==id&&job.getString("thread")==task.owner){"返回任务身份不同，未放入原会话。"}
                failures.remove(id);retryAt[id]=clock()+taskRefreshDelay(hermesActive(job.optString("state")))
                observe(task.owner,HermesTaskObservation(id,job.getString("state"),clock()))
                if(available()&&job.getString("state") in setOf("completed","failed","cancelled","expired","interrupted"))deliver(task,job)
            }catch(e:CancellationException){throw e}catch(e:Exception){
                val count=(failures[id] ?: 0)+1;failures[id]=count;retryAt[id]=clock()+taskRefreshDelay(true,count)
                if(source()==expected&&sameHermesPending(current(task.owner),task.record))observe(task.owner,HermesTaskObservation(id,"unavailable",clock(),friendlyApiError(e)))
            }
        }
    }
}
