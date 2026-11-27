package com.mrfeng.kivotoschat

import android.content.Context
import org.json.JSONObject
import kotlin.random.Random

internal fun verifiedPresenceExpiry(reply: JSONObject, ids: List<String>, online: Boolean, started: Long): Long {
    val confirmed = reply.optJSONArray("ids")
    require(reply.optInt("presenceVersion") == 1 && reply.opt("online") == online &&
        confirmed != null && confirmed.length() == ids.size &&
        List(confirmed.length()) { confirmed.optString(it) }.toSet() == ids.toSet())
    if (!online) return 0
    val seconds = reply.optLong("leaseSeconds").coerceAtMost(90) - 15
    require(seconds > 0)
    return started + seconds * 1000
}


internal fun OnlineOutreachSettings.asOutreach()=OutreachSettings(enabled,minMinutes,maxMinutes,startHour,endHour,100,false,10,focus,targetMode,startMinute,endMinute,extraParts,eventLimit,eventChance,lifeEvents,lifeMedia,lifePython)

/** Online contact shares its attempt budget between chat and feed reactions. */
internal fun onlineProactivePlan(c:Conversation,s:OnlineOutreachSettings,now:Long,hour:Int,minute:Int,nextAt:Long,hasDraft:Boolean,attempts:Int=0):ProactivePlan {
    val settings=s.asOutreach()
    val history=outreachSchedulingHistory(c,settings)
    val blocked=when {
        !supportsOnlineOutreach(c)->"仅普通单人会话支持"
        !s.enabled->"本角色在线主动联系已关闭"
        attempts>=s.dailyLimit->"今日在线主动额度已用完"
        !outreachWindow(settings,hour,minute)->"处于免打扰时段"
        history.lastOrNull()?.mine==true||c.messages.any{it.status in setOf("queued","streaming")}->"等待当前回复完成"
        hasDraft->"等待输入框草稿"
        now<outreachQuietUntil(c,settings)->"你刚结束话题，下次顺延"
        else->null
    }
    val earliest=maxOf(nextAt,(history.lastOrNull()?.time?:0)+s.minMinutes*60000L,outreachQuietUntil(c,settings))
    return ProactivePlan(unansweredProactive(history),earliest,"在线陪伴，分享或自然接续话题",blocked,
        if(history.lastOrNull{it.mine}?.let{now-it.time<3600000}==true)OutreachPurpose.ContinueRecent else OutreachPurpose.Share)
}

internal class OnlineOutreachRuntime(context:Context) {
    private val prefs=context.getSharedPreferences("online-outreach-runtime-v1",0)
    fun scheduledAt(id: String): Long = prefs.getLong("next:$id", 0)

    fun next(id:String,s:OnlineOutreachSettings,now:Long,fullInterval:Boolean=false):Long {
        val existing=prefs.getLong("next:$id",0)
        if(existing>0 && existing<=now+s.maxMinutes*60_000L)return existing
        if(fullInterval)return reserve(id,s,now)
        val first = now+Random.nextLong(60_000L,minOf(s.minMinutes*60_000L,180_000L)+1)
        prefs.edit().putLong("next:$id",first).apply()
        return first
    }
    fun reserve(id:String,s:OnlineOutreachSettings,now:Long):Long {
        val next=now+Random.nextLong(s.minMinutes.toLong(),s.maxMinutes.toLong()+1)*60000L
        prefs.edit().putLong("next:$id",next).apply();return next
    }
    fun attempts(id:String):Int =
        if (prefs.getString("attemptDay:$id","") == java.time.LocalDate.now().toString()) prefs.getInt("attempts:$id",0) else 0
    fun beginAttempt(id:String,s:OnlineOutreachSettings,now:Long) {
        reserve(id,s,now)
        prefs.edit().putString("attemptDay:$id",java.time.LocalDate.now().toString())
            .putInt("attempts:$id",attempts(id)+1).putString("last:$id","正在处理本次联系").apply()
    }
    fun record(id:String,result:String) { prefs.edit().putString("last:$id",result).apply() }
    fun lastActivity(id:String) = prefs.getString("last:$id","").orEmpty()
    fun reset(id:String){prefs.edit().remove("next:$id").apply()}
    fun event(id:String,s:OnlineOutreachSettings):String {
        if(!s.lifeEvents||Random.nextInt(100)>=s.eventChance)return ""
        val day=java.time.LocalDate.now().toString()
        val count=if(prefs.getString("day:$id","")==day)prefs.getInt("count:$id",0)else 0
        if(count>=s.eventLimit)return ""
        val kinds=listOf("thought","callback","game")+(if(s.lifeMedia)listOf("image","video")else emptyList())+(if(s.lifePython)listOf("python")else emptyList())
        prefs.edit().putString("day:$id",day).putInt("count:$id",count+1).apply()
        return kinds.random()
    }
}

internal enum class PresenceRoleState(val title: String) {
    Acquired("已接管"), Local("手机本机调度"), Waiting("等待服务器确认"),
    RoleOff("角色未开启在线联系"), Muted("会话免打扰"),
    NoModel("手机聊天模型未配置"), GlobalOff("在线联系总开关已关闭"),
    Background("应用在后台"), Unsupported("当前会话类型不参与")
}

internal fun presenceRoleState(
    supported: Boolean, global: Boolean, onlineActive: Boolean, enabled: Boolean, muted: Boolean,
    configured: Boolean, serverOwned: Boolean, acquired: Boolean
): PresenceRoleState = when {
    !supported -> PresenceRoleState.Unsupported
    !global -> PresenceRoleState.GlobalOff
    !onlineActive -> PresenceRoleState.Background
    !enabled -> PresenceRoleState.RoleOff
    muted -> PresenceRoleState.Muted
    !configured -> PresenceRoleState.NoModel
    !serverOwned -> PresenceRoleState.Local
    acquired -> PresenceRoleState.Acquired
    else -> PresenceRoleState.Waiting
}

internal data class PresenceRoleRow(
    val id: String, val name: String, val serverOwned: Boolean, val state: PresenceRoleState
)

internal fun lowIntensityConversation(c:Conversation)=c.copy(mode="dialogue",interaction=c.interaction.copy(
    kind="group",enabled=true,rounds=1,beats=2,messageLimit=0,continuous=false,background=false,
    gapMs=1800,linkPrivate=false,livingLinks=false,allowImages=false,allowLibrary=false,allowNpcs=false))
internal fun lowIntensityEligible(c:Conversation)=c.members.size>=2&&!c.temporary&&c.interaction.kind!="world"&&c.mode=="dialogue"
internal fun lowIntensitySourceCurrent(original:Conversation,current:Conversation):Boolean =
    current==original
