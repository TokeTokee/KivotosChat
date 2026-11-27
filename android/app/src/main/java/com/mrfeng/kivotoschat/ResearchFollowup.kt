package com.mrfeng.kivotoschat

import org.json.JSONObject

/** Follow-ups reuse a completed local read receipt, never the currently selected file. */
internal fun researchFollowupQuestion(text:String):String? {
    val q=text.trim().replace(Regex("^(?:请帮我|帮我|请)\\s*"),"")
    return Regex("^(?:/追问资料\\s+|追问(?:刚才|这份|上次)?资料[：:，, ]+|基于(?:刚才|这份|上次)资料[：:，, ]+)([\\s\\S]+)$")
        .matchEntire(q)?.groupValues?.get(1)?.trim()?.takeIf{it.length in 1..1000}
}
internal fun researchFollowupResult(parent:JSONObject):JSONObject {
    require(parent.optString("mode")=="dialogue" && parent.optString("stage")=="done"){"请先选择已完成的本会话资料记录。"}
    val result=parent.optJSONObject("readResult") ?: error("原记录没有资料来源，请重新读取后再追问。")
    val kind=if(result.optString("searchScope")=="selected-copy-full-text")"native-search"else"native-page"
    return researchReadResult(JSONObject().put("kind",kind).put("state","completed").put("output",result.toString()))
        ?: error("原资料来源结构未通过核对，未提交追问。")
}
internal fun researchCanFollowup(row:JSONObject)=runCatching{researchFollowupResult(row)}.isSuccess
internal fun researchAnalysisQuery(run:JSONObject):Boolean = run.optBoolean("analysisSubmitted") || run.has("analysisJob") ||
    (if(run.optString("stage")=="unknown"||run.optString("stage")=="failed")run.optString("lastPhase")else run.optString("stage")) in setOf("analysis-submitting","analyzing","stopping-analysis")
internal fun researchFollowupSourceLabel(row:JSONObject):String=buildString {
    append(row.optString("question").take(140))
    append("\n来源读取编号："+row.optString("readId").take(8))
    val docs=row.optJSONObject("readResult")?.optJSONArray("documents")
    for(i in 0 until (docs?.length() ?: 0))append("\n"+docs!!.getJSONObject(i).optString("id")+" · "+docs.getJSONObject(i).optString("name"))
}
