package com.mrfeng.kivotoschat

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.coroutineContext

class ReplyControl {
    internal var requestRoom:String?=null
    @Volatile internal var finishReason = ""
    @Volatile internal var responseModel = ""
    @Volatile internal var promptBytes = 0
    @Volatile internal var stageUsage:StageUsage? = null
    private val stopped = AtomicBoolean(false)
    private val connection = AtomicReference<HttpURLConnection?>(null)
    val isStopped get() = stopped.get()
    fun stop() {
        stopped.set(true)
        connection.getAndSet(null)?.let { active -> disconnectExecutor.execute { active.disconnect() } }
    }
    internal fun attach(active: HttpURLConnection) {
        checkStopped()
        connection.set(active)
        if (stopped.get()) { stop(); checkStopped() }
    }
    internal fun detach() { connection.set(null) }
    internal fun checkStopped() { if (stopped.get()) throw CancellationException("用户停止生成") }
    companion object {
        private val disconnectExecutor = Executors.newCachedThreadPool { task ->
            Thread(task, "reply-disconnect").apply { isDaemon = true }
        }
    }
}

internal fun nativeJsonRequest(config:ApiConfig):JSONObject? {
    if(config.compatibilityMode)return null
    if(config.shortStageOutput){
        return JSONObject().put("max_tokens",config.responseTokens).also{
            if(URI(completionEndpoint(config.baseUrl)).host.equals("api.deepseek.com",true))it.put("thinking",JSONObject().put("type","disabled"))
        }
    }
    val tokenBudget=if(config.stageOutput)JSONObject().put("max_tokens",config.responseTokens.coerceIn(1,32768)) else null
    if(config.stageOutput && URI(completionEndpoint(config.baseUrl)).host.equals("api.deepseek.com",true))
        tokenBudget?.put("response_format",JSONObject().put("type","json_object"))
    if(!(config.jsonOutput||config.disableThinking)||!URI(completionEndpoint(config.baseUrl)).host.equals("api.deepseek.com",true))return tokenBudget
    require(config.responseTokens in 1..32768)
    return JSONObject().put("max_tokens",config.responseTokens).put("thinking",JSONObject().put("type","disabled")).also{
        if(config.jsonOutput || config.stageOutput)it.put("response_format",JSONObject().put("type","json_object"))
    }
}
internal fun completionChoice(raw:String):JSONObject {
    val envelope=try{JSONObject(raw)}catch(_:org.json.JSONException){throw ResponseEnvelopeError("接口未返回兼容的响应包：HTTP 200，但正文不是JSON；请检查接口地址／代理。")}
    return completionChoice(envelope)
}

private fun completionChoice(envelope:JSONObject):JSONObject {
    val providerError=envelope.optJSONObject("error")
    if(providerError?.optString("code") in setOf("content_filter","content_policy_violation","safety_violation"))throw ProviderRefusal(providerError!!.optString("message",providerError.optString("code")))
    return envelope.optJSONArray("choices")?.optJSONObject(0) ?: throw ResponseEnvelopeError("接口未返回兼容的响应包：缺少choices，尚未取得模型正文。")
}

// Peek only far enough to recognize an event prefix. Preserve the first event for SseDecoder.
internal fun modelResponseIsStream(reader: java.io.BufferedReader, contentType: String?): Boolean {
    reader.mark(256)
    try {
        var skipped = 0
        var ch = reader.read()
        while (skipped < 200 && ch >= 0 && (ch.toChar().isWhitespace() || ch == 0xfeff)) {
            ch = reader.read()
            skipped++
        }
        if (ch == '<'.code) throw ResponseEnvelopeError("接口返回了网页。请核对聊天请求地址、中转站 API 路径和代理分流。")
        if (ch == '{'.code || ch == '['.code) return false
        if (contentType?.substringBefore(';')?.trim().equals("text/event-stream", true)) return true
        if (ch == ':'.code) return true
        val suffix = when (ch) {
            'd'.code -> "ata:"
            'e'.code -> "vent:"
            'i'.code -> "d:"
            'r'.code -> "etry:"
            else -> return false
        }
        return suffix.all { reader.read() == it.code }
    } finally { reader.reset() }
}

internal class RequestHttpError(val status: Int, reason: String) : IOException("HTTP $status：$reason。")

internal fun paymentRequired(error: Throwable): Boolean =
    generateSequence(error) { it.cause }.any {
        (it is RequestHttpError && it.status == 402) ||
            it.message?.contains(Regex("(?:^|[：: ])HTTP 402(?![0-9])")) == true
    }

internal const val PAYMENT_REQUIRED_NOTICE = "HTTP 402：服务商拒绝请求，请检查 API 账户余额或计费状态。"

internal suspend fun generateReply(
    config: ApiConfig,
    messages: List<ApiMessage>,
    control: ReplyControl,
    onText: suspend (String) -> Unit
): String {
    val room=control.requestRoom
    if(room==null||!config.chatPlugins||config.stageOutput||config.shortStageOutput||config.model=="openclaw/main")
        return generateTransport(config,messages,control,null,null,onText)
    require(messages.size in 1..100 && messages.sumOf{it.content.toByteArray().size}<=240000){"对话上下文过长"}
    val ctx=ChatRuntime.context()
    val profiles=if(ctx!=null&&ChatRequestPeers.inRoom(room).isNotEmpty())ApiConfigStore(ctx).loadProfiles().profiles else emptyList()
    val turn=ChatRequestTurn(room,control,config,profiles)
    val retries=ctx?.getSharedPreferences("chat-extensions-v1",0)?.getInt("continuations",1)?.coerceIn(0,3)?:1
    var diagnosticError:String?=null
    ChatRequestPeers.active[room]=turn
    try{
        for(i in 0..retries){
            control.checkStopped();turn.attempt=i
            val previousConfig=turn.config
            val previousProvider=turn.providerId
            val previousModel=control.responseModel
            val history=if(i==0)messages else (turn.initialHistory?:messages)+listOf(ApiMessage("assistant",turn.accumulated),ApiMessage("user","请从上一段结束处继续，只输出新增内容。"))
            try{
                val part=generateTransport(turn.config,history,control,null,null,{preview->
                    if(!turn.after)onText(if(i==0)preview else mergeReplyText(turn.accumulated,preview))
                },turn)
                val merged=mergeReplyText(turn.accumulated,part)
                require(merged.toByteArray().size<=200000){"合并正文超过 200000 字节"}
                turn.accumulated=merged
            }catch(e:CancellationException){throw e}catch(e:Exception){
                if(i==0||turn.accumulated.isEmpty())throw e
                turn.config=previousConfig;turn.providerId=previousProvider
                turn.finish="length";control.finishReason="length";control.responseModel=previousModel;if(ctx!=null)RequestDiagnostics.record(ctx,"自动续写未完成，已保留先前正文："+friendlyApiError(e));turn.notify("diagnostic","continuation · "+(e.message?:"请求失败").take(120));break
            }
            if(turn.finish !in setOf("length","max_tokens","max_output_tokens")||turn.accumulated.isBlank())break
        }
        control.checkStopped();return turn.complete().also{control.checkStopped();if(turn.after||turn.legacyAfter!=null||turn.finish=="tool_calls")onText(it)}
    }catch(e:CancellationException){diagnosticError="cancelled";turn.stopped();throw e}
    catch(e:Exception){diagnosticError="failed";throw e}
    finally{ChatRequestPeers.active.remove(room,turn);runCatching{turn.recordOutcome(messages.sumOf{it.content.toByteArray().size},diagnosticError)}}
}

internal suspend fun generateExtensionCompletion(config:ApiConfig, messages:JSONArray, options:JSONObject, control:ReplyControl):JSONObject {
    require(messages.length() in 1..100 && messages.toString().toByteArray().size<=2_000_000 && options.toString().toByteArray().size<=128_000){"脚本上下文过长"}
    val allowed=setOf("response_format","tools","tool_choice","max_tokens","temperature","top_p","frequency_penalty","presence_penalty","top_k")
    require(options.keys().asSequence().all{it in allowed}){"不支持的脚本生成参数"}
    return JSONObject(generateTransport(config.copy(streaming=false,chatPlugins=true),emptyList(),control,messages,options,{}))
}

private suspend fun generateTransport(
    initialConfig:ApiConfig, messages:List<ApiMessage>, control:ReplyControl,
    scriptMessages:JSONArray?, scriptOptions:JSONObject?, onText:suspend(String)->Unit,turn:ChatRequestTurn?=null,
):String {
    val lifetime = RequestLifetime.acquire(control)
    try { return withContext(Dispatchers.IO) {
    var config=initialConfig
        val array = JSONArray()
        messages.forEach { array.put(JSONObject().put("role", it.role).put("content", it.content)) }
        val body = JSONObject().put("model", config.model).put("messages", scriptMessages ?: array).put("stream", config.streaming)
        nativeJsonRequest(config)?.let{extra->extra.keys().forEach{key->body.put(key,extra.get(key))}}
        scriptOptions?.let{opts->opts.keys().forEach{body.put(it,opts.get(it))}}
        val context=ChatRuntime.context()
        val plugins=RequestPlugins.active(context,config)
        val transform=plugins.any{it.getJSONObject("manifest").optJSONObject("hooks")?.has("afterResponse")==true}
        val exchange=PluginExchange(completionEndpoint(config.baseUrl).toString())
        val tracePlugin=RequestPlugins.before(context,config,body,plugins,exchange)
        if(turn!=null){
            if(turn.attempt>0)body.remove("max_tokens")
            turn.before(body,exchange)
            if(turn.attempt>0&&body.optInt("max_tokens",1024)<1024)body.remove("max_tokens")
            config=turn.config;turn.tools=body.optJSONArray("tools")
            if(turn.attempt==0 && (turn.peers.isNotEmpty()||plugins.isNotEmpty())){
                val sent=body.getJSONArray("messages")
                turn.initialHistory=(0 until sent.length()).map{val m=sent.getJSONObject(it);ApiMessage(m.getString("role"),m.getString("content"))}
            }
        }
    control.finishReason=""
    control.responseModel=body.optString("model",config.model)
    config.validate()
    val connection = URI(completionEndpoint(config.baseUrl)).toURL().openModelConnection()
    try {
        control.attach(connection)
        connection.requestMethod = "POST"
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 15000
        connection.readTimeout = config.readTimeoutMs.coerceIn(5000,if(config.stageOutput)300000 else 180000)
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        connection.setRequestProperty("Accept", if (config.streaming) "text/event-stream, application/json" else "application/json")
        if (config.apiKey.isNotBlank()) connection.setRequestProperty("Authorization", "Bearer ${config.apiKey}")
        exchange.headers.keys().forEach{k->connection.setRequestProperty(k,exchange.headers.getString(k))}
        control.checkStopped()
        val rawId=java.util.UUID.randomUUID().toString().take(8)
        val requestText=body.toString()
        val payload=requestText.toByteArray(Charsets.UTF_8)
        control.promptBytes=payload.size
        turn?.sending(payload.size)
        context?.let {RawReplies.record(it,"POST · $rawId · "+config.model,requestText,config.apiKey,sent=true)}
        connection.outputStream.use { it.write(payload) }
        val status = connection.responseCode
        control.checkStopped()
        if (status !in 200..299) {
            val reason = when (status) {
                401, 403 -> "密钥无效或没有模型访问权限"
                402 -> "服务商拒绝请求，请检查 API 账户余额或计费状态"
                404 -> "接口路径或模型不存在，请检查 /v1 等路径"
                429 -> "请求过于频繁或账户额度不足"
                in 300..399 -> "接口发生重定向，请填写最终 HTTPS 地址"
                in 500..599 -> "服务商暂时不可用"
                else -> "请求被拒绝，请检查接口兼容性；也可关闭流式回复后手动重试"
            }
            val rawError=connection.errorStream?.bufferedReader()?.use {reader->val chars=CharArray(128000);val size=reader.read(chars);if(size<0)""else String(chars,0,size)}.orEmpty()
            ChatRuntime.context()?.let {RawReplies.record(it,"HTTP $status · $rawId · 错误响应",rawError,config.apiKey)}
            throw RequestHttpError(status, reason)
        }
        val responseReader = connection.inputStream.bufferedReader(Charsets.UTF_8)
        val isSse = modelResponseIsStream(responseReader, connection.contentType)
        turn?.responseType=if(isSse)"sse" else "json"
        var answerBytes=0
            val answer = StringBuilder()
        val reasoning=StringBuilder()
        var calls=JSONArray()
        if (isSse) {
            require(scriptOptions==null){"模型忽略了结构化请求的非流式设置"}
            val toolStream=PluginToolStream(turn?.after==true)
            var finish=""
            var done = false
            var finishedChoice = false
            var reportedModel:String?=null
            var reportedUsage:JSONObject?=null
            var reportedFinish=""
            val decoder = SseDecoder()
            val rawEvents = StringBuilder()
            suspend fun event(data: String) {
                control.checkStopped(); coroutineContext.ensureActive()
                if (data.trim() == "[DONE]") { done = true; return }
                if (data.isBlank()) return
                val json = try{JSONObject(data)}catch(_:org.json.JSONException){throw IOException("接口未返回兼容的流式响应：事件不是JSON，尚不能确认完整模型正文。")}
                turn?.capture(json)
                (json.opt("model") as? String)?.takeIf{it.isNotBlank()}?.let{reportedModel=it;control.responseModel=it}
                if(tracePlugin){
                    json.optJSONObject("usage")?.let{reportedUsage=it}
                }
                if (!json.isNull("error")) throw IOException("接口未完成回复，服务商返回了流式错误。")
                val choices = json.optJSONArray("choices") ?: return
                val choice = (0 until choices.length()).mapNotNull { choices.optJSONObject(it) }
                    .firstOrNull { it.optInt("index", 0) == 0 } ?: return
                val delta=choice.optJSONObject("delta")
                if(!delta?.optString("refusal","").isNullOrBlank() && !delta!!.isNull("refusal"))throw ProviderRefusal("refusal")
                if(transform||turn?.peers?.isNotEmpty()==true)(delta?.opt("reasoning_content") as? String)?.let{reasoning.append(it,0,minOf(it.length,200000-reasoning.length))}
                if(body.has("tools"))delta?.optJSONArray("tool_calls")?.let(toolStream::append)
                val chunk = choice.optJSONObject("delta")?.opt("content") as? String
                if (!chunk.isNullOrEmpty()) {
                    answerBytes+=chunk.toByteArray().size
                    require(answerBytes <= 200000) { "回复过长，已停止接收。" }
                    answer.append(chunk);turn?.first()
                    if(!transform && !body.has("tools"))onText(answer.toString())
                }
                if (!choice.isNull("finish_reason")) {
                    val reason = choice.optString("finish_reason")
                    finish=reason;turn?.finish=reason;control.finishReason=reason
                    if(tracePlugin && reason.isNotBlank() && reason!="null"){
                        reportedFinish=reason
                        RequestPlugins.finished(reason,config.model,reportedModel,reportedUsage)
                    }
                    if (reason == "length" && turn==null) {
                        if(!config.shortStageOutput)throw OutputLengthLimit()
                        val complete=completeShortStageLines(answer.toString())
                        answer.setLength(0);answer.append(complete)
                    }
                    if (reason == "content_filter") throw ProviderRefusal("content_filter")
                    if (reason.isNotBlank()) finishedChoice = true
                }
            }
            try { responseReader.use { reader ->
                // Bound each line before allocating an arbitrary server-provided event.
                val line = StringBuilder()
                var previousCr = false
                while (!done) {
                    control.checkStopped(); coroutineContext.ensureActive()
                    val c = reader.read()
                    if (c < 0) {
                        if (line.isNotEmpty()) decoder.accept(line.toString())?.let { event(it) }
                        decoder.finish()?.let { event(it) }
                        break
                    }
                    if(rawEvents.length<128001+config.apiKey.length)rawEvents.append(c.toChar())
                    if (c == 10 && previousCr) { previousCr = false; continue }
                    previousCr = c == 13
                    if (c == 10 || c == 13) {
                        decoder.accept(line.toString())?.let { event(it) }
                        line.setLength(0)
                    } else {
                        require(line.length < 262144) { "流式事件过大。" }
                        line.append(c.toChar())
                    }
                }
            }
            } finally {
                if (rawEvents.isNotEmpty()) ChatRuntime.context()?.let { RawReplies.record(it,"流式模型响应 · $rawId",rawEvents.toString(),config.apiKey) }
            }
            if(tracePlugin && reportedFinish.isNotBlank())RequestPlugins.finished(reportedFinish,config.model,reportedModel,reportedUsage)
            if(body.has("tools")){
                calls=toolStream.complete(finish)
                if(calls.length()>0 && turn==null){
                    answer.setLength(0)
                    answer.append(pluginOutput(calls,body.optJSONArray("tools")))
                }
            }
            if (!done && !finishedChoice) throw IOException("接口未完成回复：连接提前断开，已保留收到的内容。")
            if(body.has("tools") && !transform && answer.isNotBlank())onText(answer.toString())
        } else {
            val text = responseReader.use { reader ->
                val result = StringBuilder()
                val buffer = CharArray(4096)
                while (true) {
                    control.checkStopped(); coroutineContext.ensureActive()
                    val count = reader.read(buffer)
                    if (count < 0) break
                    require(result.length + count <= 16_000_000) { "接口响应过大。" }
                    result.append(buffer, 0, count)
                }
                result.toString()
            }
            ChatRuntime.context()?.let {RawReplies.record(it,"HTTP $status · $rawId · ${config.model}",text,config.apiKey)}
            val envelope=try{JSONObject(text)}catch(_:org.json.JSONException){
                throw ResponseEnvelopeError(if(config.shortStageOutput)"接口未返回兼容的响应包：正文不是 JSON。" else "接口未返回兼容的响应包：HTTP 200，但正文不是JSON；请检查接口地址／代理。")
            }
            if(config.shortStageOutput)control.stageUsage=stageUsage(envelope.optJSONObject("usage"))
            turn?.capture(envelope)
            val choice=completionChoice(envelope);turn?.finish=choice.optString("finish_reason")
            control.finishReason=choice.optString("finish_reason");(envelope.opt("model") as? String)?.takeIf{it.isNotBlank()}?.let{control.responseModel=it}
            if(tracePlugin)RequestPlugins.finished(choice.optString("finish_reason"),config.model,envelope.opt("model") as? String,envelope.optJSONObject("usage"))
            checkProviderRefusal(choice)
            val msg=choice.optJSONObject("message")
            if(transform||turn?.peers?.isNotEmpty()==true)reasoning.append((msg?.opt("reasoning_content") as? String).orEmpty().take(200000))
            calls=msg?.optJSONArray("tool_calls") ?: JSONArray()
            if(scriptOptions!=null){
                require(msg!=null){"模型未返回完整的结构化回复"}
                val original=msg.opt("content") as? String
                if(transform && original!=null)msg.put("content",PluginHooks.response(context,plugins,config.model,original,exchange.seq,reasoning.toString(),calls))
                control.checkStopped()
                return@withContext JSONObject().put("choices",JSONArray().put(JSONObject().put("message",msg).put("finish_reason",choice.opt("finish_reason")))).toString()
            }
            if(body.has("tools") && calls.length()>0 && choice.optString("finish_reason")!="tool_calls")throw IOException("工具调用未完整结束")
            val content = if(body.has("tools") && choice.optString("finish_reason")=="tool_calls"){if(turn==null)pluginOutput(calls,body.optJSONArray("tools")) else ""}
                else if(turn!=null && turn.finish in setOf("length","max_tokens","max_output_tokens"))completionContentText(msg?.opt("content")).orEmpty()
                else completedReplyText(choice,config.shortStageOutput)
            answer.append(content); if(!transform)onText(content)
        }
        control.checkStopped()
        if(turn!=null){
            turn.calls=calls;turn.reasoning=reasoning.toString()
            turn.legacyAfter=if(transform){text->PluginHooks.response(context,plugins,config.model,text,exchange.seq,turn.reasoning,calls)}else null
            if(turn.finish=="tool_calls")return@withContext ""
            if(answer.isBlank())throw CompletedTextError("empty-content",true)
            return@withContext answer.toString()
        }
        if (answer.isBlank()) throw CompletedTextError("empty-content",true)
        if(transform)PluginHooks.response(context,plugins,config.model,answer.toString(),exchange.seq,reasoning.toString(),calls).also{control.checkStopped();onText(it)}
        else answer.toString()
    } catch (e: Exception) {
        if (!control.isStopped) ChatRuntime.context()?.let {
            RequestDiagnostics.record(it, "前台=${ChatRuntime.peek()?.foreground}；异常=${e.javaClass.simpleName}\n${friendlyApiError(e)}")
        }
        control.checkStopped()
        throw e
    } finally { control.detach(); connection.disconnect() }
}
    } finally { lifetime.close() }
}


