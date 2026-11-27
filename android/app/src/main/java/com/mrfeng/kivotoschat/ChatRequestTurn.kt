package com.mrfeng.kivotoschat

import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

private val turnLogLock=Any()
private const val turnLogKey="turn-diagnostics-v1"
private fun turnLog(c:android.content.Context):JSONArray=runCatching{
    JSONArray(c.getSharedPreferences("chat-extensions-v1",0).getString(turnLogKey,"[]"))
}.getOrElse{JSONArray()}
internal fun requestDiagnosticExport():JSONObject=synchronized(turnLogLock){
    JSONObject().put("schema","kivotos.request-diagnostics.v1").put("turns",ChatRuntime.context()?.let{turnLog(it)}?:JSONArray())
}
private fun recordTurnDiagnostic(entry:JSONObject){
    val c=ChatRuntime.context()?:return
    synchronized(turnLogLock){
        val log=turnLog(c)
        while(log.length()>=60)log.remove(0)
        c.getSharedPreferences("chat-extensions-v1",0).edit().putString(turnLogKey,log.put(entry).toString()).apply()
    }
}
internal val requestTrace=androidx.compose.runtime.mutableStateListOf<String>()
private fun traceRequest(value:String){android.os.Handler(android.os.Looper.getMainLooper()).post{if(requestTrace.size>=60)requestTrace.removeAt(0);requestTrace.add(value.take(1600))}}
internal data class RequestSlot(val index:Int,val phase:String)
internal class RequestPeer(val room:String,val id:String,val order:Int,@Volatile var slots:List<RequestSlot>,@Volatile var observe:Boolean,
    val authorized:()->Boolean,val canSwitch:()->Boolean,val invoke:suspend(RequestSlot,JSONObject)->JSONObject?,
    val notify:(String,Any)->Unit){@Volatile var attached=true}
internal object ChatRequestPeers {
    val active=java.util.concurrent.ConcurrentHashMap<String,ChatRequestTurn>()
    fun stop(room:String,id:String){val t=active[room]?:return;if(id=="*"||t.turnId==id)t.control.stop()}
    val peers=CopyOnWriteArrayList<RequestPeer>()
    fun inRoom(room:String)=if(peers.isEmpty())emptyList() else peers.filter{it.room==room && it.authorized()}.sortedBy{it.order}
}
internal fun safeProvider(id:String,c:ApiConfig)=JSONObject().put("id",id).put("model",c.model)
    .put("baseHost",runCatching{URI(c.baseUrl).host}.getOrNull().orEmpty())
internal fun mergeReplyText(first:String,next:String):String{
    if(first.isEmpty()||next.isEmpty())return first+next
    val end=first.substring(first.offsetByCodePoints(first.length,-minOf(200,first.codePointCount(0,first.length))))
    val head=next.substring(0,next.offsetByCodePoints(0,minOf(200,next.codePointCount(0,next.length))))
    for(size in minOf(end.length,head.length) downTo 1)if(end.regionMatches(end.length-size,head,0,size))return first+next.substring(size)
    return first+next
}
internal class ChatRequestTurn(val room:String,val control:ReplyControl,var config:ApiConfig,val profiles:List<ApiProfile>){
    var providerId=profiles.firstOrNull{it.config.baseUrl==config.baseUrl&&it.config.model==config.model&&it.config.apiKey==config.apiKey}?.id.orEmpty()
    val peers=ChatRequestPeers.inRoom(room)
    val after=peers.any{it.slots.any{s->s.phase=="after"}}
    val turnId by lazy{UUID.randomUUID().toString()}
    var attempt=0
    var initialHistory:List<ApiMessage>?=null
    var accumulated=""
    var finish=""
    var legacyAfter:((String)->String)?=null
    var reasoning=""
    var tools:JSONArray?=null
    var calls=JSONArray()
    private var model:String?=null
    private var responseId:String?=null
    private var fingerprint:String?=null
    private var usage:JSONObject?=null
    private var firstToken:Long?=null
    private val hookDeadline=maxOf(5000L,(ChatRuntime.context()?.getSharedPreferences("chat-extensions-v1",0)?.getInt("hook-wait-ms",4500)?:4500).coerceIn(1000,15000)+500L)
    private var bodyBytes=0L
    private var prepareMs:Long?=null
    var responseType:String?=null
    fun sending(bytes:Int){bodyBytes+=bytes;if(prepareMs==null)prepareMs=elapsed()}
    private var waited=0L
    private var timedOut=false
    private val started=System.nanoTime()
    private fun elapsed()=(System.nanoTime()-started)/1000000L
    fun recordOutcome(inputTextBytes:Int,error:String?){
        recordTurnDiagnostic(JSONObject().put("turnId",turnId).put("inputTextBytes",inputTextBytes)
            .put("bodyBytes",bodyBytes).put("responseType",responseType?:JSONObject.NULL)
            .put("error",error?:JSONObject.NULL).put("dropReason",if(timedOut)"timeout" else JSONObject.NULL)
            .put("timings",JSONObject().put("prepareMs",prepareMs?:JSONObject.NULL).put("waitMs",waited).put("totalMs",elapsed())))
    }
    fun first(){if(firstToken==null)firstToken=elapsed().coerceAtLeast(1)}
    fun capture(obj:JSONObject){
        if(peers.isEmpty())return
        (obj.opt("model") as? String)?.let{model=it};(obj.opt("id") as? String)?.let{responseId=it}
        (obj.opt("system_fingerprint") as? String)?.let{fingerprint=it};obj.optJSONObject("usage")?.let{usage=it}
    }
    private fun base()=JSONObject().put("chatId",room).put("turnId",turnId).put("attempt",attempt)
    private suspend fun chain(phase:String,event:()->JSONObject,accept:(JSONObject,RequestPeer,JSONObject)->Unit){
        for(peer in peers)for(slot in peer.slots.filter{it.phase==phase}){
            control.checkStopped();if(!ChatRequestPeers.peers.contains(peer)||!peer.authorized())continue
            val start=System.nanoTime()
            try{
                val e=event()
                val result=coroutineScope {
                    val call=async(Dispatchers.Main.immediate){withTimeout(hookDeadline){peer.invoke(slot,e)}}
                    try{while(!call.isCompleted){delay(25);control.checkStopped()};call.await()}finally{call.cancel()}
                }
                control.checkStopped()
                traceRequest("$room · ${peer.id} · $phase · ${(System.nanoTime()-start)/1000000} ms")
                if(result!=null && peer.attached&&peer.authorized())accept(result,peer,e)
            }catch(t:Exception){
                if(t is TimeoutCancellationException)timedOut=true
                control.checkStopped()
                traceRequest("$room · ${peer.id} · $phase · ${t.message?.take(120)}")
                if(t is CancellationException && t !is TimeoutCancellationException)throw t
                notifyPeer(peer,"diagnostic",peer.id+" · "+phase+" · "+(t.message?:"补丁无效").take(120)+" · "+(System.nanoTime()-start)/1000000+" ms")
            }finally{waited+=(System.nanoTime()-start)/1000000}
        }
        control.checkStopped()
    }
    private fun notifyPeer(peer:RequestPeer,name:String,value:Any){android.os.Handler(android.os.Looper.getMainLooper()).post{if(ChatRequestPeers.peers.contains(peer)&&peer.authorized())peer.notify(name,value)}}
    fun notify(name:String,value:Any){peers.forEach{notifyPeer(it,name,value)}}
    fun stopped(){notify("generation_stopped",base())}
    suspend fun before(body:JSONObject,exchange:PluginExchange){
        if(peers.none{p->p.slots.any{it.phase=="before"}}){control.checkStopped();return}
        chain("before",{
            val history=body.getJSONArray("messages")
            val clipped=history.length()>100||(0 until history.length()).sumOf{history.getJSONObject(it).getString("content").toByteArray().size}>240000
            val rows=if(!clipped)history else JSONArray().apply{for(i in (history.length()-24).coerceAtLeast(0) until history.length()){
                val row=history.getJSONObject(i)
                val text=row.getString("content")
                val end=text.offsetByCodePoints(0,minOf(1200,text.codePointCount(0,text.length)))
                put(JSONObject().put("role",row.getString("role")).put("content",text.substring(0,end)))
            }}
            val options=JSONObject();body.keys().forEach{if(it !in setOf("messages","model","stream"))options.put(it,body.get(it))}
            base().put("messages",rows).put("model",config.model).put("stream",config.streaming).put("provider",safeProvider(providerId,config))
                .put("options",options).put("headers",exchange.headers).put("truncatedContext",clipped).put("truncated",attempt>0).put("layout",JSONObject.NULL)
        }){patch,peer,event->
            require(!(event.getBoolean("truncatedContext")&&patch.has("messages"))){"历史已裁剪，不能整段覆盖"}
            require(!patch.has("patchId")){"请求钩子不接受 patchId"}
            val target=if(patch.has("providerId")){
                require(peer.canSwitch()){"未授权切换渠道"}
                val id=patch.remove("providerId");requireNotNull(profiles.firstOrNull{it.id==id&&it.config.model!="openclaw/main"}){"渠道不存在"}
            }else null
            val ex=PluginExchange(target?.config?.baseUrl?:config.baseUrl)
            exchange.headers.keys().forEach{ex.headers.put(it,exchange.headers.get(it))}
            val sameChannel=target!=null&&target.id==providerId
            val switching=target!=null&&target.config.baseUrl!=config.baseUrl
            val candidate=if(switching)JSONObject().put("model",target!!.config.model).put("messages",body.getJSONArray("messages")).put("stream",body.get("stream")) else body
            if(switching)ex.headers.keys().asSequence().toList().forEach{ex.headers.remove(it)}
            ex.patch(candidate,patch,JSONObject().put("headerPatch",true).put("toolPatch",true))
            if(switching){body.keys().asSequence().toList().forEach{body.remove(it)};candidate.keys().forEach{body.put(it,candidate.get(it))}
                exchange.headers.keys().asSequence().toList().forEach{exchange.headers.remove(it)}}
            ex.headers.keys().forEach{exchange.headers.put(it,ex.headers.get(it))}
            if(target!=null){
                providerId=target.id
                config=config.copy(baseUrl=target.config.baseUrl,model=target.config.model,apiKey=target.config.apiKey,compatibilityMode=target.config.compatibilityMode,streaming=target.config.streaming)
                body.put("model",config.model).put("stream",config.streaming);if(!sameChannel)notify("model_changed",safeProvider(target.id,config));notifyPeer(peer,"diagnostic",peer.id+" · allowModelSwitch · "+target.id+" · 0 ms")
            }
        }
    }
    suspend fun complete():String{
        var result=if(finish=="tool_calls")"" else accumulated
        if(peers.isEmpty()){
            val output=if(finish=="tool_calls")pluginOutput(calls,tools) else result.also{require(it.isNotBlank()){"模型未返回正文"}}
            return legacyAfter?.invoke(output)?:output
        }
        val extracted=if(finish=="tool_calls")runCatching{pluginOutput(calls,tools)} else null
        result=extracted?.getOrNull()?:result
        if(result.isNotEmpty())result=legacyAfter?.invoke(result)?:result
        val total=elapsed();val duration=total-(firstToken?:0);val tokens=usage?.opt("completion_tokens") as? Number
        val res=base().put("textSource",if(extracted==null)"content" else if(extracted.isSuccess)"tool_arguments" else "tool_calls").put("text",result).put("reasoning",reasoning).put("finishReason",finish).put("toolCalls",calls)
            .put("requestModel",config.model).put("responseModel",model?:JSONObject.NULL).put("responseId",responseId?:JSONObject.NULL)
            .put("systemFingerprint",fingerprint?:JSONObject.NULL).put("usage",usage?:JSONObject.NULL)
            .put("timings",JSONObject().put("ttftMs",firstToken?:JSONObject.NULL).put("totalMs",total)
                .put("tps",if(duration>0&&tokens!=null)tokens.toDouble()*1000/duration else JSONObject.NULL))
        chain("after",{res}){patch,_,_->require(patch.keys().asSequence().all{it=="text"||it=="reasoning"} && (!patch.has("reasoning") || (patch.opt("reasoning") as? String)?.toByteArray()?.size?.let{it<=200000}==true) && patch.opt("text") is String){"回复补丁无效"}
            val s=patch.getString("text");require(s.isNotBlank()&&s.toByteArray().size<=200000){"回复正文无效"};result=s;res.put("text",s);if(patch.has("reasoning"))res.put("reasoning",patch.getString("reasoning"))}
        if(result.isBlank()&&extracted!=null){notify("diagnostic","tool_calls · 工具调用没有可用正文");extracted.getOrThrow()}
        require(result.isNotBlank()){"模型未返回正文"}
        traceRequest("$room · ${config.model} → ${model?:"?"} · ${res.optJSONObject("timings")} · ${usage?:""}")
        notify("generation_ended",res.put("text",result));return result
    }
}
