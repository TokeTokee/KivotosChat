package com.mrfeng.kivotoschat

import org.json.JSONObject

internal fun requireDesktopControlReady(raw: JSONObject,now: Long=System.currentTimeMillis()) {
    screenViewEnvelope(raw,"status")
    for(key in listOf("configured","connected","controlEnabled","viewEnabled")) {
        require(raw.opt(key) is Boolean) {"电脑状态格式不匹配，请检查桌面接口更新。"}
    }
    require(raw.getBoolean("configured")) {"电脑尚未绑定桌面节点，请先完成电脑端安装。"}
    require(raw.getBoolean("connected")) {"桌面节点未连接，请确认电脑开机并已登录Windows。"}
    require(raw.getBoolean("controlEnabled")) {"电脑桌面控制授权未开启或已到期。请在电脑运行manage-desktop.ps1 -Mode Enable；仅开启查看画面不能执行任务。"}
    val expires=raw.opt("controlExpiresAt")
    require(expires is Long || expires is Int) {"电脑控制授权时间无效，请重新开启短时授权。"}
    val deadline=(expires as Number).toLong()
    require(deadline>now && deadline-now<=30*60*1000) {"电脑控制授权已到期或无效，请重新开启短时授权。"}
}

internal suspend fun preflightDesktopTask(task: AssistantTask,submit: Boolean,probe: suspend ()->JSONObject,now: ()->Long=System::currentTimeMillis) {
    if(!submit || task.executor!="openclaw" || task.kind!="computer_desktop")return
    require(task.remoteTaskId.isEmpty()) {"任务已有远端编号，请只读查询原结果，不会重新提交。"}
    requireDesktopControlReady(probe(),now())
}
