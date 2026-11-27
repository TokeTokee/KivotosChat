package com.mrfeng.kivotoschat

import org.json.JSONArray
import org.json.JSONObject

internal val qqEventKinds=listOf("thought" to "角色小想法","game" to "小游戏／脑洞题","callback" to "接回旧话题","image" to "网上找图分享","video" to "B站视频分享")
internal data class QqEventOptions(val enabled:Boolean=false,val limit:Int=3,val chance:Int=50,val kinds:List<String> = listOf("thought","game","callback"),val topics:String="猫，星空，风景")
internal fun qqEventJson(value:QqEventOptions):JSONObject {
    require(value.limit in 1..10 && value.chance in 1..100){"随机事件每日上限为1–10次，抽中概率为1–100%。"}
    require(value.kinds.isNotEmpty() && value.kinds.size<=5 && value.kinds.distinct()==value.kinds && value.kinds.all {key->qqEventKinds.any {it.first==key}}){"请至少选择一种随机事件。"}
    require(value.topics.length<=200){"素材主题最多200字。"}
    return JSONObject().put("enabled",value.enabled).put("limit",value.limit).put("chance",value.chance).put("kinds",JSONArray(value.kinds)).put("topics",value.topics)
}
internal fun qqRandomEventLabel(value:String)=qqEventKinds.firstOrNull {it.first==value}?.second ?: "普通主动联系"
