package com.mrfeng.kivotoschat

import org.json.JSONObject

internal data class ChatTurn(val id:String,val at:Long,val part:Int=0){
    fun json()=JSONObject().put("id",id).put("at",at).put("part",part)
    companion object {
        fun read(row:JSONObject?):ChatTurn? {
            if(row==null)return null
            val id=row.optString("id")
            val at=row.optLong("at")
            val part=row.optInt("part",-1)
            return if(id.length in 1..160 && at in 1..253402300799999L && part in 0..65535)ChatTurn(id,at,part) else null
        }
    }
}
internal object ChatOrder {
    private data class Sample(val offset:Long,val measured:Long)
    @Volatile private var sample:Sample?=null

    fun observeRelay(date:Long,started:Long,ended:Long=System.currentTimeMillis()){
        if(date>0 && ended-started in 0..5000)sample=Sample(date+500-(started+(ended-started)/2),ended)
    }
    fun next(id:String,history:List<ChatMessage>,queued:List<ChatTurn>,now:Long):ChatTurn {
        val corrected=now+(sample?.takeIf{kotlin.math.abs(now-it.measured)<300000}?.offset?:0)
        val latest=history.maxOfOrNull{it.turn?.at?:it.time}?:0
        return ChatTurn(id,maxOf(corrected,latest+1,(queued.maxOfOrNull{it.at}?:0)+1))
    }
    val comparator=Comparator<ChatMessage>{a,b->
        val delta=(a.turn?.at?:a.time).compareTo(b.turn?.at?:b.time)
        when {
            delta!=0 -> delta
            a.turn==null -> if(b.turn==null)0 else -1
            b.turn==null -> 1
            a.turn.id!=b.turn.id -> a.turn.id.compareTo(b.turn.id)
            a.turn.part!=b.turn.part -> a.turn.part.compareTo(b.turn.part)
            else -> a.id.compareTo(b.id)
        }
    }
}
