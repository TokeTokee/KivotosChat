package com.mrfeng.kivotoschat

import org.json.JSONArray
import org.json.JSONObject

internal data class PassageSnapshot(val file:String,val name:String,val start:Int,val text:String)
internal fun readPassages(rows:JSONArray?):List<PassageSnapshot>{
    if(rows==null)return emptyList()
    require(rows.length()<=4)
    return List(rows.length()){i->val p=rows.getJSONObject(i)
        PassageSnapshot(p.getString("file"),p.getString("name"),p.getInt("start"),p.getString("text")).also {
            require(it.file.length in 1..100&&it.name.length<=120&&it.start in 0..128000&&it.text.length<=1500)
        }
    }
}
internal fun passageRows(rows:List<PassageSnapshot>)=JSONArray(rows.map{
    JSONObject().put("file",it.file).put("name",it.name).put("start",it.start).put("text",it.text)
})
internal fun completedStudyTurn(run:JSONObject,snapshot:JSONObject?):JSONObject?{
    if(run.optString("stage")!="done"||!run.has("analysisJob")||run.optString("answer").isBlank())return null
    val q=run.getString("question");val answer=run.getString("answer");val docs=snapshot?.optJSONArray("documents")?:JSONArray()
    val quotes=JSONArray()
    for(hit in researchCitations(answer,snapshot).filter{it.located}.take(15)){
        val token=hit.token.substringAfter('[').substringBefore(':')
        val doc=(0 until docs.length()).map{docs.getJSONObject(it)}.find{it.optString("id")==token}?:continue
        quotes.put(JSONObject().put("name",doc.optString("name")+" "+hit.token).put("digest",doc.optString("sha256")).put("offset",0).put("text",hit.evidence).put("locator",hit.token))
    }
    require(answer.length<=64000){"研读答复超过双端交换上限。"}
    return JSONObject().put("id",run.getString("analysisId")).put("session",run.getString("readId")).put("title",run.optString("sourceQuestion",q).take(160))
        .put("created",run.getLong("created")).put("at",run.getLong("created")).put("stage","complete")
        .put("question",q).put("answer",answer).put("quotes",quotes)
}

