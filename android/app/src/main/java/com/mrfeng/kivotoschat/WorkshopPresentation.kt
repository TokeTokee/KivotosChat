package com.mrfeng.kivotoschat

import org.json.JSONObject

internal fun workshopIssueSummary(error:String):String {
    val lower=error.lowercase()
    return when {
        "runtime-startup-timeout" in lower->"Python、Pillow或字体准备超过120秒，程序可能尚未开始；请查看原阶段记录。"
        "program-execution-timeout" in lower->"准备已完成，但程序运行超过75秒；需核对原代码是否有长循环或过重计算。"
        "executor-total-timeout" in lower->"执行器总时限已到，错误末尾保留最后阶段；原任务不自动重做。"
        "execution-timeout" in lower->"旧执行器把准备和运行共用75秒，无法区分阶段；更新执行器后用新任务验证，原任务保留。"
        error.isBlank()->"尚无错误详情，请只读刷新原任务。"
        "cannot open resource" in lower||"bundled-font" in lower->"字体资源未能打开。请确认执行器已更新字体修复；原任务未重做。"
        "modulenotfounderror" in lower||"no module named" in lower->"程序使用了当前执行环境没有的库，需要调整程序。"
        "syntaxerror" in lower||"indentationerror" in lower->"程序存在语法或缩进错误，需要调整程序。"
        "nameerror" in lower->"程序引用了未定义的名称，需要调整程序。"
        "output-limit" in lower->"生成的文件数量或大小超过本次限制。"
        "no-output-files" in lower->"程序没有返回可接收的产物文件。"
        "空正文" in error->"程序生成未完成：模型返回空正文。"
        "traceback" in lower->error.lineSequence().map{it.trim()}.filter{it.isNotBlank()}.lastOrNull()?.take(180) ?: "程序执行失败，请查看完整错误。"
        else->error.take(220)
    }
}

internal fun workshopTaskBucket(job:JSONObject):String=when(job.optString("displayState",job.optString("state"))) {
    "complete","repaired"->"已完成"
    "failed","unknown","expired","cancelled"->"需查看"
    else->"进行中"
}

internal fun workshopTaskMatches(job:JSONObject,filter:String,query:String):Boolean {
    val q=query.trim()
    return (filter=="全部"||workshopTaskBucket(job)==filter)&&(q.isEmpty()||
        listOf(job.optString("id"),job.optString("title")).any{it.contains(q,true)})
}

internal fun workshopDraftFromTitle(job:JSONObject):String? = job.optString("title").trim().takeIf{
    it.isNotBlank()&&job.optString("state") in setOf("failed","expired","cancelled","complete")
}?.take(1600)
