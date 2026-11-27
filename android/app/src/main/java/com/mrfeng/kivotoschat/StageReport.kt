package com.mrfeng.kivotoschat

import org.json.JSONObject
import java.util.Locale

internal data class StageUsage(val input:Long?,val output:Long?,val cached:Long?)
internal fun stageUsage(raw:JSONObject?):StageUsage? {
    if(raw==null)return null
    fun count(value:Any?):Long? {
        val n=(value as? Number)?.toDouble() ?: return null
        return n.toLong().takeIf{n.isFinite() && n>=0 && n<=2_147_483_647 && n==it.toDouble()}
    }
    val input=count(raw.opt("prompt_tokens"))
    val cached=count(raw.opt("prompt_cache_hit_tokens")) ?: count(raw.optJSONObject("prompt_tokens_details")?.opt("cached_tokens"))
    return StageUsage(input,count(raw.opt("completion_tokens")),cached?.takeIf{input==null || it<=input})
}
internal data class StageSample(val world:String,val owner:String,val model:String,val action:String,val elapsed:Long,
    val result:String,val usage:StageUsage?)
internal fun stageReport(rows:List<StageSample>,waits:List<String> = emptyList()):String{
    if(rows.isEmpty())return "本次运行尚无短线性请求记录。"
    val covered=rows.filter{it.usage?.input!=null && it.usage.cached!=null}
    val inputs=covered.sumOf{it.usage!!.input!!}
    val rate=if(inputs>0)"%.1f%%".format(Locale.ROOT,100.0*covered.sumOf{it.usage!!.cached!!}/inputs) else "未提供"
    return buildList{
        add("最近 "+rows.size+" 次请求 · 输入缓存命中率 "+rate+"（有数据 "+covered.size+"/"+rows.size+"）")
        addAll(waits.filter{it.isNotBlank()})
        rows.forEach{r->
            val seconds="%.1f".format(Locale.ROOT,r.elapsed/1000.0)
            add(r.action+" · "+r.model+" · "+seconds+" 秒 · "+r.result+"\n输入 "+(r.usage?.input ?: "—")+" · 输出 "+(r.usage?.output ?: "—")+" · 缓存命中 "+(r.usage?.cached ?: "—"))
        }
    }.joinToString("\n\n")
}
