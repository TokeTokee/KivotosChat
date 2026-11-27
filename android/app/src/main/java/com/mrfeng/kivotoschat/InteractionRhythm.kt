package com.mrfeng.kivotoschat

import org.json.JSONObject
import kotlin.random.Random

internal fun interactionSlow(plan:InteractionPlan)=plan.pace=="slow"||(plan.pace!="lively"&&!plan.continues)
/** Persist the actual next publication time so a reconnect cannot add the same wait again. */
internal fun interactionBeatWait(j:JSONObject,s:InteractionSettings,p:InteractionPlan,index:Int,now:Long=System.currentTimeMillis(),random:Random=Random.Default):Long {
    val slow=s.continuous&&interactionSlow(p)
    if(j.optInt("waitingBeat",-1)!=index){
        if(slow&&!j.has("slowWindowMs"))j.put("slowWindowMs",random.nextLong(s.idleMinSeconds*1000L,s.idleMaxSeconds*1000L+1))
        val gap=if(slow)(j.getLong("slowWindowMs")/(p.beats.size+1)).coerceAtLeast(1000L)else interactionReplyGap(s,p,index,random)
        j.put("waitingBeat",index).put("nextBeatAt",now+gap)
    }
    j.put("state",if(slow)"slow"else"playing").put("nextAt",j.getLong("nextBeatAt"))
    return (j.getLong("nextBeatAt")-now).coerceAtLeast(0)
}
private fun interactionReplyGap(s: InteractionSettings, plan: InteractionPlan, index: Int, random: Random): Long {
    val beat = plan.beats[index]
    if (s.kind != "group" || s.gapMs == 0 || beat.delayMs == 0) return beat.delayMs.toLong()
    val previous = plan.beats.getOrNull(index - 1)
    val base = s.gapMs.toLong()
    val reading = (beat.text.length * 14L).coerceAtMost(1400L)
    val floor = when {
        previous == null -> base / 3
        previous.actor == beat.actor -> base / 2
        else -> base + reading
    }
    val variation = random.nextLong(0, minOf(base / 3, 400L) + 1)
    return (maxOf(beat.delayMs.toLong(), floor) + variation).coerceAtMost(10000L)
}

internal fun interactionStatusTitle(active:Boolean,state:String)=if(!active)when(state){"paused"->"互动已暂停";"done"->"本次互动已结束";else->"准备好一起聊聊"}else when(state){
    "waiting-input"->"等待你输入中…";"slow"->"轻声慢聊";"cooldown"->"正在接下一小段";"recovering"->"连接恢复中";"waiting-task"->"先等你的任务完成";"playing"->"大家正在聊";else->"正在酝酿接话"}
