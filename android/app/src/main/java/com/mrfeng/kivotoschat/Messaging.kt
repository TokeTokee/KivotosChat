package com.mrfeng.kivotoschat

import org.json.JSONArray
import org.json.JSONObject

internal fun validQqId(value:String)=Regex("[1-9][0-9]{4,14}").matches(value)
internal fun qqAllowedUsers(kind:String,peer:String,users:String):List<String> {
    require(kind in setOf("private","group") && validQqId(peer)){"请填写有效的QQ号或群号。"}
    val ids=if(kind=="private")listOf(peer) else users.split(Regex("[,，;；\\s]+" )).filter {it.isNotBlank()}.distinct()
    require(ids.size in 1..20 && ids.all(::validQqId)){"群聊需填写1–20个允许回应的成员QQ号，以逗号或空格分隔。"}
    return ids
}
internal val qqMoodLabels=listOf("smile" to "微笑","happy" to "开心","sad" to "难过","comfort" to "安慰","thanks" to "感谢","cheer" to "加油","confused" to "疑问","surprised" to "惊讶","shy" to "害羞","love" to "喜欢","applause" to "鼓掌")
internal data class QqProactiveOptions(val enabled:Boolean=false,val min:Int=60,val max:Int=180,val start:Int=9,val end:Int=22,val limit:Int=5,val maxUnanswered:Int=2,val focus:String="",val groupConsent:Boolean=false,val startMinute:Int=0,val endMinute:Int=0)
internal fun qqProactiveJson(p:QqProactiveOptions,kind:String):JSONObject {
    require(p.min in 1..1440 && p.max in p.min..1440 && p.start in 0..23 && p.end in 0..23 && p.startMinute in 0..59 && p.endMinute in 0..59 && p.start*60+p.startMinute!=p.end*60+p.endMinute){"请检查QQ主动联系间隔和允许时段。"}
    require(p.limit in 1..100 && p.maxUnanswered in 1..10 && p.focus.length<=400){"请检查主动联系尝试上限、未回复上限和偏好长度。"}
    require(!p.enabled || kind!="group" || p.groupConsent){"在QQ群主动发言需要单独勾选允许。"}
    return JSONObject().put("enabled",p.enabled).put("min",p.min).put("max",p.max).put("start",p.start).put("end",p.end).put("limit",p.limit).put("maxUnanswered",p.maxUnanswered).put("focus",p.focus).put("groupConsent",p.groupConsent).put("startMinute",p.startMinute).put("endMinute",p.endMinute)
}
internal data class QqTurnOptions(val mergeSeconds:Int=0,val judgeEnabled:Boolean=false,val multiSend:Boolean=false,val maxParts:Int=3,val gapSeconds:Int=1,val randomExtra:Int=0)
internal fun qqTurnJson(t:QqTurnOptions):JSONObject {
    require(t.mergeSeconds in 0..30 && (!t.judgeEnabled || t.mergeSeconds>0)){"AI判断是否说完需要先开启消息合并，延时需为1–30秒。"}
    require(t.maxParts in 1..8 && t.gapSeconds in 1..5 && t.randomExtra in 0..4){"每轮最多1–8条，随机追加0–4段，发送间隔需为1–5秒。"}
    return JSONObject().put("mergeSeconds",t.mergeSeconds).put("judgeEnabled",t.judgeEnabled).put("multiSend",t.multiSend).put("maxParts",t.maxParts).put("gapSeconds",t.gapSeconds).put("randomExtra",t.randomExtra)
}
internal data class QqMemoryOptions(val enabled:Boolean=false,val autoUse:Boolean=false)
internal fun qqMemoryJson(m:QqMemoryOptions):JSONObject {
    require(!m.autoUse || m.enabled){"自动启用日常记忆需要先开启QQ长期记忆。"}
    return JSONObject().put("enabled",m.enabled).put("autoUse",m.autoUse)
}
internal fun qqRoutePayload(c:Conversation,id:String,peer:String,kind:String,users:String,enabled:Boolean,dailyLimit:Int,includeReferences:Boolean,revision:Int,mediaEnabled:Boolean=false,generationRetries:Int=2,faceSending:Boolean=false,stickerSending:Boolean=false,expressionEvery:Int=3,stickerCollect:Boolean=false,proactive:QqProactiveOptions=QqProactiveOptions(),stickerVisualCollect:Boolean=false,turns:QqTurnOptions=QqTurnOptions(),memory:QqMemoryOptions=QqMemoryOptions(),contextEnabled:Boolean=false,reminders:QqReminderOptions=QqReminderOptions(),events:QqEventOptions=QqEventOptions(),pythonWorkshop:Boolean=false,replyBackend:String="deepseek"):JSONObject {
    require(replyBackend in setOf("deepseek","hermes")){"请选择已支持的QQ回复后端。"}
    require(c.members.isEmpty()){ "请从单角色会话配置外部绑定。" }
    require(id.isNotBlank() && id.length<=100 && revision>=0 && dailyLimit in 1..200)
    require(generationRetries in 0..3){"自动重试次数需为0–3次。"}
    require(expressionEvery in 1..10){"表情发送间隔需为1–10条回复。"}
    require(!stickerCollect || mediaEnabled){"自动收藏表情包需要先开启图片识别。"}
    require(!stickerVisualCollect || (stickerCollect && mediaEnabled)){"视觉收藏需要同时开启图片识别和自动收藏。"}
    val allowed=qqAllowedUsers(kind,peer,users)
    val destination=c.copy(mode="dialogue")
    val profile=JSONObject().put("name",c.name).put("persona",rolePersona(c)).put("rolePreferences",rolePreferencesJson(c.rolePreferences))
        .put("memories",if(includeReferences)eligibleRoleMemories(destination).filter {it.enabled}.take(30).joinToString("\n"){memoryLine(it)}.take(10000) else "")
        .put("worldBook",worldBookJson(if(includeReferences)worldBookForCloud(destination) else WorldBook(enabled=false)))
        .put("knowledgeContext",knowledgeCloudContext(if(includeReferences)destination else destination.copy(knowledgeCloud=KnowledgeCloud())))
    return JSONObject().put("id",id).put("roleId",c.id).put("peer",peer).put("kind",kind).put("enabled",enabled).put("allowedUsers",JSONArray(allowed)).put("dailyLimit",dailyLimit)
        .put("includeReferences",includeReferences).put("profile",profile).put("expectedRevision",revision).put("mediaEnabled",mediaEnabled).put("generationRetries",generationRetries)
        .put("faceSending",faceSending).put("stickerSending",stickerSending).put("expressionEvery",expressionEvery).put("stickerCollect",stickerCollect).put("stickerVisualCollect",stickerVisualCollect).put("proactive",qqProactiveJson(proactive,kind)).put("turns",qqTurnJson(turns)).put("memory",qqMemoryJson(memory)).put("context",JSONObject().put("enabled",contextEnabled)).put("reminders",qqReminderJson(reminders,kind)).put("events",qqEventJson(events)).put("pythonWorkshop",pythonWorkshop).put("replyBackend",replyBackend).also {
            require(it.toString().toByteArray(Charsets.UTF_8).size<=240*1024){"角色资料包超过240KB，请关闭附带参考资料或减少资料内容。"}
        }
}
internal fun qqDeliveryLabel(state:String)=when(state){"queued"->"收集／排队中";"merged"->"已合并到同一轮消息";"pending"->"等待按顺序发送";"sending"->"本条已提交，等待确认";"partial"->"已发送部分消息，后续已停止";"retrying"->"等待有限重试";"processing"->"正在处理与生成";"delivering"->"正在按顺序发送／等待确认";"sent"->"QQ协议端已确认发送";"unknown"->"发送结果未确认，不会自动重试发送";"failed"->"未完成，本条处理已停止";"cancelled"->"已停止本条处理";"limited"->"达到今日上限";else->"尚无处理记录"}
internal fun qqRecordDeliveryLabel(state:String,kind:String)=if(state=="sent" && kind.startsWith("fallback-"))"服务提示已送达，本条未生成角色回答" else qqDeliveryLabel(state)

internal fun qqContextAction(action:String,route:JSONObject,state:JSONObject?,item:JSONObject?=null):JSONObject {
    require(action in setOf("context-list","context-clear","context-remove"))
    val body=JSONObject().put("action",action).put("routeId",route.getString("id"))
    if(action!="context-list") {
        require(state!=null && state.getString("routeId")==route.getString("id")){"请先刷新话题摘要。"}
        body.put("revision",state.getInt("revision")).put("epoch",state.getInt("epoch"))
        if(action=="context-remove")body.put("topicId",requireNotNull(item).getString("id"))
    }
    return body
}
internal fun qqMemoryModeLabel(enabled:Boolean,autoUse:Boolean)=if(!enabled)"已关闭：停止整理和引用" else if(autoUse)"自动整理：合适的日常资料与偏好直接启用" else "自动整理：先进入待审核，确认后使用"

internal data class QqReminderOptions(val enabled:Boolean=false,val groupConsent:Boolean=false)
internal fun qqReminderJson(value:QqReminderOptions,kind:String):JSONObject {
    require(!value.enabled || kind!="group" || value.groupConsent){"群内定时提醒需要单独允许。"}
    return JSONObject().put("enabled",value.enabled).put("groupConsent",value.groupConsent)
}
internal fun qqReminderMutation(action:String,route:JSONObject,state:JSONObject,item:JSONObject):JSONObject {
    require(action in setOf("reminder-cancel","reminder-confirm"))
    require(state.getString("routeId")==route.getString("id")){"请先刷新本绑定提醒。"}
    return JSONObject().put("action",action).put("routeId",route.getString("id")).put("revision",state.getInt("revision"))
        .put("reminderId",item.getString("id")).put("itemRevision",item.getInt("revision"))
}
internal fun qqReminderSavePayload(route:JSONObject,state:JSONObject,item:JSONObject?,preview:JSONObject,requestId:String):JSONObject {
    require(state.getString("routeId")==route.getString("id") && preview.getString("routeId")==route.getString("id"))
    val sender=preview.getString("sender");val allowed=route.getJSONArray("allowedUsers")
    require((0 until allowed.length()).any {allowed.getString(it)==sender}){"请选择允许的QQ用户。"}
    require(item==null || item.getString("sender")==sender){"不能把现有提醒转给另一个人。"}
    require(preview.getString("text").length in 1..400 && preview.getString("kind") in setOf("reminder","followup"))
    require(requestId.length in 1..100)
    return JSONObject().put("action","reminder-save").put("routeId",route.getString("id")).put("revision",preview.getInt("revision"))
        .put("reminderId",item?.getString("id").orEmpty()).put("itemRevision",item?.getInt("revision") ?: 0)
        .put("sender",sender).put("due",preview.getDouble("due")).put("text",preview.getString("text")).put("kind",preview.getString("kind")).put("requestId",requestId)
}

internal fun qqBackendName(value:String)=when(value){"hermes"->"主电脑Hermes";"deepseek"->"原云端模型";"cloud-tools"->"现有云端工具生成";"cloud-vision"->"现有云端识图与本轮回复";else->"旧记录未区分"}
internal fun qqHermesRecordLabel(data:JSONObject):String=buildString{
    append("本轮后端："+qqBackendName(data.optString("backend")))
    if(data.optString("jobId").isNotBlank())append(" · 原编号"+data.getString("jobId").take(8)+" · "+when(data.optString("state")){"waiting-capacity"->"等待队列或额度";"preparing"->"等待登记";else->hermesStateLabel(data.optString("state"))})
}
