package com.mrfeng.kivotoschat

import org.junit.Assert.*
import org.junit.Test

class ChatOrderTest {
    @Test fun alternatingDevicesKeepRepliesWithTheirTurn(){
        fun rows(turn:ChatTurn,wall:Long)=List(3){part->
            val id=if(part==0)turn.id else turn.id+part
            ChatMessage(id=id,text=id,mine=part==0,time=wall+part,turn=turn.copy(part=part))
        }
        val first=rows(ChatOrder.next("six", emptyList(), emptyList(),20000),20000)
        val second=rows(ChatOrder.next("seven",first,emptyList(),10000),10000)
        val ordered=deviceCardTimeline((second+first).reversed(),emptyMap(),"dialogue")
        assertEquals(listOf("six","six1","six2","seven","seven1","seven2"),ordered.map{it.id})
        assertEquals(second.last().turn, ChatTurn.read(second.last().turn!!.json()))
        val room=Conversation(id="test-group",name="群聊",persona="",messages=first+second)
        val packets=syncRows(DeviceRows(listOf(room),emptyList())).filter{it.key.startsWith("message/")}
            .map{SyncEvent(it.key,30000L,"desktop",it.value)}
        val empty=DeviceRows(listOf(room.copy(messages=emptyList())),emptyList())
        val merged=(packets.reversed()+packets).fold(empty){state,event->
            mergeDeviceRows(state,listOf(event),org.json.JSONObject())
        }
        assertEquals(ordered.map{it.id to it.turn},merged.room.single().messages.map{it.id to it.turn})

    }
}