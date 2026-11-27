package com.mrfeng.kivotoschat

import org.json.JSONArray
import org.json.JSONObject

internal data class CompanionFeature(val id:String,val title:String,val state:String,val detail:String,val action:String,val test:String,val supported:Boolean,val enabled:Boolean?)
internal data class CompanionAttention(val id:String,val text:String,val action:String,val problem:Boolean=false)
internal data class CompanionReview(val status:String,val basis:String,val time:Long)
internal val companionReviewStatuses=setOf("passed","issue","skipped")
internal val companionFeatureIds=setOf("chat","images","stickers","turns","memory","context","proactive","reminders","references")
internal fun companionSourceKey(config:ApiConfig)=knowledgeHash(JSONArray(listOf(config.baseUrl.trim().trimEnd('/'),config.apiKey)).toString())
internal fun companionTrustedState(state:JSONObject?,source:String,current:String)=state?.takeIf {source.isNotBlank() && source==current}
internal fun companionCount(value:JSONObject?,key:String):Int? {
    val n=value?.opt(key)
    return if(n is Number && n.toDouble().isFinite() && n.toDouble()>=0 && n.toDouble()<=Int.MAX_VALUE && n.toDouble()==n.toInt().toDouble())n.toInt() else null
}
internal fun companionMaskPeer(value:String)=if(validQqId(value))"****"+value.takeLast(4) else "未读取"
internal fun companionTime(value:Long)=java.time.Instant.ofEpochMilli(value).atZone(java.time.ZoneId.of("Asia/Shanghai")).format(java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm"))+"（北京时间）"
internal fun companionSnapshotLabel(time:Long,now:Long=System.currentTimeMillis()):String=when {
    time<=0->"尚未读取服务器状态"
    now<time->"读取时间需重新核对，请刷新"
    now-time>300000->"上次读取：${companionTime(time)}；快照较早，请刷新"
    else->"读取于${companionTime(time)}；显示的是当时状态"
}
internal fun companionQqFeatures(route:JSONObject,protocol:JSONObject?):List<CompanionFeature> {
    fun bool(o:JSONObject?,key:String)=o?.opt(key) as? Boolean
    fun feature(id:String,title:String,version:String,min:Int,enabled:Boolean?,detail:String,action:String,test:String):CompanionFeature {
        val v=companionCount(protocol,version)
        val supported=v!=null && v>=min
        val state=when {v==null->"接口状态未读取";!supported->"服务端需升级";enabled==null->"设置状态未读取";enabled->"已开启";else->"未开启"}
        return CompanionFeature(id,title,state,detail,action,test,supported,enabled)
    }
    val mem=route.optJSONObject("memory");val memory=route.optJSONObject("memoryStatus");val context=route.optJSONObject("contextStatus")
    val sticker=route.optJSONObject("stickerStatus");val reminders=route.optJSONObject("reminderStatus");val pro=route.optJSONObject("proactiveStatus");val turns=route.optJSONObject("turns")
    fun count(o:JSONObject?,key:String)=companionCount(o,key)?.toString() ?: "未读取"
    val turnEnabled=if(turns==null || (companionCount(turns,"mergeSeconds")==null && bool(turns,"multiSend")==null))null else (companionCount(turns,"mergeSeconds")?.let {it>0} ?: false) || bool(turns,"multiSend")==true
    return listOf(
        feature("chat","普通回复","messagingVersion",1,bool(route,"enabled"),"今日模型尝试${count(route,"attemptsToday")}/${count(route,"dailyLimit")}；QQ登录需另行检查。","records","在QQ发一句普通问候，检查收到的角色、内容和重复情况。"),
        feature("images","图片识别","messagingVersion",2,bool(route,"mediaEnabled"),"识图依赖实际收到的画面；读取失败可在处理记录看原因。","settings","发一张普通图片或表情，检查她说的画面是否与图片一致。"),
        feature("stickers","表情包素材","qqStickerVersion",1,bool(route,"stickerSending"),"素材${count(sticker,"total")}张，可自动搭配${count(sticker,"automatic")}张，待分类${count(sticker,"pending")}张。","stickers","打开素材库看缩略图和大预览；在QQ要求发一张，检查实际收到的图片。"),
        feature("turns","连续收发","qqTurnsVersion",1,turnEnabled,"消息合并和分条发送各有开关，实际生成次数看处理记录。","settings","连发两三句，检查合并后的理解；开启分条后检查顺序与新消息打断。"),
        feature("memory","长期记忆","qqMemoryVersion",1,bool(mem,"enabled"),"可用${count(memory,"active")}条，待审核${count(memory,"candidates")}条；"+(if(bool(mem,"enabled")==null)"整理模式未读取" else qqMemoryModeLabel(bool(mem,"enabled")==true,bool(mem,"autoUse")==true)),"memory","普通聊天说一条新偏好，在记忆页检查原话与状态；纠正后再问一次。"),
        feature("context","话题摘要","qqContextVersion",1,bool(route.optJSONObject("context"),"enabled"),"已保留${count(context,"count")}条原话话题，与长期记忆分别管理。","context","查看新话题摘录与来源；换话题后承接旧话题，检查没有把计划当作已完成。"),
        feature("proactive","主动联系","qqProactiveVersion",1,bool(route.optJSONObject("proactive"),"enabled"),pro?.optString("reason")?.takeIf {it.isNotBlank()} ?: "等待原因未读取；打开功能不代表已实际送达。","settings","按正常使用观察一次主动联系，检查时间、话题以及未回复后是否停止催促。"),
        feature("reminders","提醒与约定","qqRemindersVersion",2,bool(route.optJSONObject("reminders"),"enabled"),"待确认${count(reminders,"draft")}条，已安排${count(reminders,"scheduled")}条，结果不明${count(reminders,"unknown")}条。","reminders","创建一条短提醒并回复确认，检查只到达一次；另建一条取消或改期。"),
        feature("references","已发布参考资料","messagingVersion",1,bool(route,"includeReferences"),"QQ使用你最后发布的资料快照；手机角色卡更新后需重新发布。","settings","询问一条已授权资料中的内容，核对来源；未发布的手机聊天不应被引用。")
    )
}
internal fun companionQqAttention(route:JSONObject):List<CompanionAttention> {
    val rows=mutableListOf<CompanionAttention>();val reminders=route.optJSONObject("reminderStatus");val mem=route.optJSONObject("memoryStatus");val stickers=route.optJSONObject("stickerStatus")
    fun count(o:JSONObject?,key:String)=companionCount(o,key) ?: 0
    val uncertain=count(reminders,"unknown")
    if(uncertain>0)rows+=CompanionAttention("reminder-unknown","$uncertain 条提醒发送结果不明，先在QQ核对，避免重复安排。","reminders",true)
    val last=route.optJSONObject("last");val state=last?.optString("state")
    val deliveryKind=last?.optString("delivery_kind").orEmpty()
    if((state in setOf("unknown","failed","partial","limited") || (state=="sent" && deliveryKind.startsWith("fallback-"))) && !(state=="unknown" && deliveryKind=="scheduled-reminder" && uncertain>0))rows+=CompanionAttention("delivery","最近处理：${qqRecordDeliveryLabel(state.orEmpty(),deliveryKind)}","records",true)
    if(count(reminders,"draft")>0)rows+=CompanionAttention("reminder-draft","${count(reminders,"draft")} 条提醒还在等待确认。","reminders")
    if(count(mem,"candidates")>0)rows+=CompanionAttention("memory-candidates","${count(mem,"candidates")} 条候选记忆待审核。","memory")
    if(count(mem,"active")+count(mem,"candidates")>=200)rows+=CompanionAttention("memory-full","长期记忆容量已满，先整理已有条目。","memory")
    if(count(stickers,"pending")>0)rows+=CompanionAttention("sticker-pending","${count(stickers,"pending")} 张素材待分类或未启用。","stickers")
    if(route.optBoolean("stickerSending") && count(stickers,"total")==0 && stickers!=null)rows+=CompanionAttention("sticker-empty","已允许发表情包，素材库目前为空。","stickers")
    if(route.optBoolean("enabled") && companionCount(route,"dailyLimit")?.let {it>0 && count(route,"attemptsToday")>=it}==true)rows+=CompanionAttention("quota","今日模型尝试额度已达到上限，查看记录后再决定是否调整。","settings")
    return rows
}
internal fun companionReviewScope(owner:String,source:String,route:String):String {
    require(owner.isNotBlank() && source.isNotBlank() && route.isNotBlank())
    return knowledgeHash(JSONArray(listOf("companion-review-v1",owner,source,route)).toString())
}
internal fun companionReviewBasis(route:JSONObject,protocol:JSONObject?,source:String,id:String):String {
    require(id in companionFeatureIds)
    val versions=listOf("messagingVersion","qqStickerVersion","qqTurnsVersion","qqMemoryVersion","qqContextVersion","qqProactiveVersion","qqRemindersVersion","qqStickerReviewVersion","qqMemoryPreviewVersion","companionBehaviorVersion").map {companionCount(protocol,it) ?: -1}
    return knowledgeHash(JSONArray(listOf("companion-review-v1",source,id,route.optString("id"),route.optInt("revision",-1),JSONArray(versions))).toString())
}
internal fun companionReviewJson(review:CompanionReview):JSONObject {
    require(review.status in companionReviewStatuses && Regex("[a-f0-9]{64}").matches(review.basis) && review.time in 1..253402300799999L)
    return JSONObject().put("status",review.status).put("basis",review.basis).put("time",review.time)
}
internal fun companionReviewFromJson(raw:String?):CompanionReview?=runCatching {
    if(raw==null)return@runCatching null
    require(raw.length<=512);val obj=JSONObject(raw)
    CompanionReview(obj.getString("status"),obj.getString("basis"),obj.getLong("time")).also(::companionReviewJson)
}.getOrNull()
internal fun companionReviewLabel(review:CompanionReview?,basis:String):String=when {
    review==null->"待验证"
    review.basis!=basis->"配置已变化，需复核"
    review.status=="passed"->"手动标记通过"
    review.status=="issue"->"记录有问题"
    else->"暂不使用"
}
internal fun companionStatusReport(routes:List<JSONObject>,protocol:JSONObject?,checkedAt:Long,source:String,owner:String,reviews:Map<String,CompanionReview>,now:Long=System.currentTimeMillis()):String {
    fun number(key:String)=companionCount(protocol,key)?.toString() ?: "未读取"
    val lines=mutableListOf("Kivotos 功能状态报告","生成：${companionTime(now)}",companionSnapshotLabel(checkedAt,now),"范围：当前角色的QQ绑定","接口：QQ ${number("messagingVersion")}，记忆 ${number("qqMemoryVersion")}，摘要 ${number("qqContextVersion")}，提醒 ${number("qqRemindersVersion")}","以下为设置快照和手动验收记录，未自动发送测试消息。")
    if(routes.isEmpty())lines+="当前没有已读取的QQ绑定。"
    routes.forEach {route->
        lines+="";lines+="${if(route.optString("kind")=="group")"群" else "私聊"} ${companionMaskPeer(route.optString("peer"))} · 绑定${if(route.optBoolean("enabled"))"开启" else "暂停"} · 发布版本${route.optInt("revision",-1)}"
        fun count(o:JSONObject?,key:String)=companionCount(o,key)?.toString() ?: "未读取"
        lines+="计数：记忆可用${count(route.optJSONObject("memoryStatus"),"active")}／待审${count(route.optJSONObject("memoryStatus"),"candidates")}；话题${count(route.optJSONObject("contextStatus"),"count")}；素材${count(route.optJSONObject("stickerStatus"),"total")}；提醒待确认${count(route.optJSONObject("reminderStatus"),"draft")}／已安排${count(route.optJSONObject("reminderStatus"),"scheduled")}／不明${count(route.optJSONObject("reminderStatus"),"unknown")}"
        val scope=companionReviewScope(owner,source,route.getString("id"))
        companionQqFeatures(route,protocol).forEach {feature->
            val basis=companionReviewBasis(route,protocol,source,feature.id)
            lines+="${feature.title}：${feature.state}；${companionReviewLabel(reviews[scope+":"+feature.id],basis)}"
        }
        companionQqAttention(route).forEach {lines+="待处理："+it.text}
    }
    lines+="";lines+="报告只含开关、计数、状态和手动验收标记。聊天、角色设定、图片、服务器地址、令牌与详细错误正文未写入。"
    return lines.joinToString("\n")
}
