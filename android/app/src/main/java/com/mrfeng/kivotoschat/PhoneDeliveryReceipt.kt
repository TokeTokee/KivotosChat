package com.mrfeng.kivotoschat

import org.json.JSONObject

internal fun phoneSavedReceipt(id:String,mode:String,parts:Int,at:Long):JSONObject {
    require(id.length in 1..100 && mode in setOf("dialogue","story") && parts in 1..20 && at in 0..253402300799999L)
    return JSONObject().put("id",id).put("mode",mode).put("parts",parts).put("at",at)
}
internal fun phoneSavedReceiptLabel(raw:String?):String = try {
    if(raw.isNullOrBlank())""else {
        val r=JSONObject(raw);phoneSavedReceipt(r.getString("id"),r.getString("mode"),r.getInt("parts"),r.getLong("at"))
        val time=java.text.SimpleDateFormat("MM-dd HH:mm",java.util.Locale.getDefault()).format(java.util.Date(r.getLong("at")))
        "手机最近保存：$time（本机时间） · ${modeLabel(r.getString("mode"))} · ${r.getInt("parts")}段 · 原编号 ${r.getString("id").take(8)}。这表示已写入本机聊天，未表示你已阅读。"
    }
}catch(_:Exception){"手机保存记录未通过核对，请在原会话查看；没有重新收取或执行。"}
