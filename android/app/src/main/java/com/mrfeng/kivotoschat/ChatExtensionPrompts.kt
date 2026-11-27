package com.mrfeng.kivotoschat

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray

internal object ChatExtensionPrompts {
    private val rooms = mutableMapOf<String, LinkedHashSet<suspend (List<String>) -> JSONArray>>()
    fun listen(room:String, listener:suspend (List<String>) -> JSONArray): () -> Unit {
        synchronized(rooms){rooms.getOrPut(room){linkedSetOf()}.add(listener)}
        return {synchronized(rooms){rooms[room]?.let{it.remove(listener);if(it.isEmpty())rooms.remove(room)}}}
    }
    suspend fun assemble(room:String, original:List<ApiMessage>,explicitLayout:org.json.JSONObject?=null,onRewrite:((ApiMessage,ApiMessage,(String)->String)->Unit)?=null):List<ApiMessage> {
        val active=synchronized(rooms){rooms[room]?.toList()} ?: return original
        var messages=original
        var layout=explicitLayout
        val sectionIndex=original.indexOfFirst{it.promptSections!=null}
        val first=original.getOrNull(sectionIndex)
        val parts=first?.promptSections
        if(parts!=null && explicitLayout==null){
            val base=parts.joinToString(""){it.second}
            if(first.content.startsWith(base)){
                val sections=mutableListOf<ApiMessage>();val slots=org.json.JSONObject();var budget=30000
                val card=first.cardPromptSource?.takeIf{it.isNotBlank()}?.let{raw->runCatching{org.json.JSONObject(raw)}.getOrNull()}?.let{it.optJSONObject("data")?:it}
                for(slot in listOf("rules","character","examples","author_note","worldbook","memory")){
                    val start=sectionIndex+sections.size
                    val text=(parts.filter{it.first==slot}.joinToString(""){it.second}+(if(slot=="rules")first.content.removePrefix(base) else when(slot){"examples"->card?.optString("mes_example").orEmpty();"author_note"->card?.optJSONObject("extensions")?.optJSONObject("depth_prompt")?.optString("prompt").orEmpty();else->""})).take(budget)
                    if(text.isNotEmpty()){sections.add(ApiMessage("system",text));budget-=text.length}
                    slots.put(slot,start)
                    val label=when(slot){"character"->"character_definition";"examples"->"example_messages";"author_note"->"author_note";else->null}
                    if(label!=null){slots.put("before_"+label,start);slots.put("after_"+label,sectionIndex+sections.size)}
                }
                layout=slots.put("history",sectionIndex+sections.size);messages=original.take(sectionIndex)+sections+original.drop(sectionIndex+1)
            }
        }
        val history=messages.filter { it.role!="system" }.takeLast(24).map{it.content.takeLast(1200)}
        val batches=withContext(Dispatchers.Main.immediate){coroutineScope{active.map{async{try{it(history)}catch(e:kotlinx.coroutines.CancellationException){throw e}catch(_:Exception){JSONArray()}}}.awaitAll()}}
        val seen=mutableSetOf<String>()
        val at=mutableMapOf<Int,MutableList<ApiMessage>>()
        val floor=messages.indexOfFirst{it.role!="system"}.let{if(it<0)messages.size else it}
        val outlets=mutableMapOf<String,MutableList<String>>()
        var budget=20000
        for(batch in batches)for(i in 0 until minOf(batch.length(),128)){
            val value=batch.optJSONObject(i) ?: continue
            val key=value.opt("key") as? String ?: continue
            val text=value.opt("content") as? String ?: continue
            val role=value.optString("role")
            val depth=value.optInt("depth",-1)
            if(key.isEmpty() || text.isEmpty() || text.length>budget || depth<0 || role !in setOf("system","user","assistant") || !seen.add(key))continue
            budget-=text.length
            val position=value.optString("position")
            if(position=="outlet"){
                val name=value.optString("outlet")
                if(name.isNotBlank())outlets.getOrPut(name){mutableListOf()}.add(text)
                continue
            }
            var index=if(position=="before_character_definition")0 else maxOf(floor,messages.size-depth)
            layout?.optInt(position,-1)?.takeIf{it in 0..messages.size}?.let{index=it}
            val anchor=value.optJSONObject("anchor")
            if(anchor!=null){
                if(anchor.has("index")) index=(anchor.optLong("index",1).coerceIn(1L,messages.size+1L)-1L).toInt()
                else {
                    val target=anchor.optString("target")
                    val suffix=anchor.optString("suffix")
                    var remaining=anchor.optInt("occurrence",1)
                    val matched=messages.indexOfFirst{m->
                        if(target.isNotEmpty())m.role==target && --remaining==0 else suffix.isNotEmpty() && m.content.endsWith(suffix)
                    }
                    if(matched<0)continue
                    index=matched+if(anchor.optBoolean("after"))1 else 0
                }
            }
            at.getOrPut(index){mutableListOf()}.add(ApiMessage(role,text))
        }
        if(at.isEmpty()&&outlets.isEmpty())return messages
        val outletMacro=Regex("""\{\{\s*outlet::([^{}]+?)\s*\}\}""",RegexOption.IGNORE_CASE)
        var available=20000-at.values.sumOf{batch->batch.sumOf{it.content.length}}
        fun expand(text:String):String {
            return outletMacro.replace(text){match->
                val value=outlets[match.groupValues[1]]?.joinToString("\n")
                if(value!=null && value.length<=available){available-=value.length;value}else match.value
            }
        }
        fun rewrite(row:ApiMessage,original:Boolean):ApiMessage {
            if(outlets.isEmpty()||!row.content.contains("{{"))return row
            val content=expand(row.content)
            if(content==row.content)return row
            return row.copy(content=content).also{if(original)onRewrite?.invoke(row,it,::expand)}
        }
        return buildList {
            for((i,row) in messages.withIndex()){at[i]?.forEach{add(rewrite(it,false))};add(rewrite(row,true))}
            at[messages.size]?.forEach{add(rewrite(it,false))}
        }
    }
}
