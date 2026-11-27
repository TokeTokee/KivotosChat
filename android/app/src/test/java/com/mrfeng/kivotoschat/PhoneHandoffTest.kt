package com.mrfeng.kivotoschat

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk=[28])
class PhoneHandoffTest {
    private val guide=Conversation(id="lead",name="向导",persona="",mode="dialogue")
    private fun phone(id:String,text:String,time:Int,mine:Boolean=true)=
        ChatMessage(id=id,text=text,time=time.toLong(),mode="dialogue",mine=mine)

    @Test fun correctionsKeepTheirReplyAndBookmarkAcrossChatterAndWithdrawal(){
        val notes=listOf(phone("a","蓝色书签",1).copy(favorite=true),
            phone("b","换到书店",2),phone("c","行，我带钥匙",3,false).copy(replyToId="b"),
            phone("d","改到展馆西门",4),phone("e","我坐末班车过去",5,false))+
            (6..14).map{phone("m"+it,"晚安"+it,it)}+
            listOf(phone("task","取消晚会",18,false).copy(taskPending=true),phone("gone","换到北门",19).copy(status="withdrawn"))
        val room=guide.copy(messages=notes.reversed())
        val first=phoneHandoff(room,true)
        assertEquals(listOf("a","b","c","d","e","m11","m12","m13","m14"),first.rows.map{it.id})
        val route=StageRoute("head",3,emptyList(),emptyList(),phoneStamp=first.stamp)
        assertFalse(first.stale(route,0))
        val edited=room.copy(messages=notes.map{if(it.id=="d")it.copy(text="改到展馆南门")else it})
        assertTrue(phoneHandoff(edited,true).stale(route,100))
        assertTrue(phoneHandoff(edited.copy(messages=notes.filterNot{it.id=="d"}),true).stale(route,100))
        val off=phoneHandoff(edited,false)
        assertEquals("off",off.stamp);assertTrue(off.rows.isEmpty())
        assertFalse(off.stale(route.copy(phoneStamp="off"),0))
        assertTrue(first.stale(route.copy(phoneStamp=null),5))
        assertFalse(first.stale(route.copy(phoneStamp=null),16))
    }

    @Test fun lastLineKeepsWitnessWhoLeavesAfterwardsAndRequiresConfirmedOriginal(){
        val guest=guide.copy(id="guest",name="客人")
        val later=guide.copy(id="later",name="收信人")
        val outsider=guide.copy(id="outside",name="外人")
        val raw=listOf("在场：@1、@2","@1：我把票拿出来了。","事件摘录：经过｜对不上",
            "@2：要几点开门？","@1：我们六点在西门会合。","事件摘录：约定｜六点在西门会合","退场：@2").joinToString("\n")
        val beats=readShortStage(raw,listOf(guide.name,guest.name),null,null)
        assertNull(beats.first().frame.event)
        val last=beats.last()
        assertEquals(listOf(guide.name),last.frame.onStage)
        assertEquals(listOf(guide.name,guest.name),last.heardBy)
        val old=StageRoute("head",3,emptyList(),listOf(last),phoneStamp="pabc")
        assertEquals(old,readStageRoute(old.json()))
        val people=listOf(guide,guest,later,outsider)
        val rec=stageReview(last.frame,guide,people,guide,people,"r",last.heardBy)!!
        assertEquals(setOf(guide.id,guest.id),rec.witnesses)
        val msg=ChatMessage(id="q",mine=false,text=last.frame.body(),mode="story",stage=last.frame,speakerId=guide.id,storyRecord=rec)
        fun rooms(m:ChatMessage)=listOf(guide.copy(messages=listOf(m)),guest,later,outsider)
        assertTrue(knownStageFacts(guest,rooms(msg)).isEmpty())
        val released=msg.copy(storyRecord=rec.copy(state="confirmed",informed=setOf(later.id)))
        assertEquals("亲历",knownStageFacts(guest.copy(name="新名字"),rooms(released)).single().label)
        assertEquals("事后获知",knownStageFacts(later,rooms(released)).single().label)
        assertTrue(knownStageFacts(outsider,rooms(released)).isEmpty())
        assertTrue(knownStageFacts(guest,rooms(released.copy(text="原话已改"))).isEmpty())
        assertTrue(knownStageFacts(guest.copy(worldline=guest.worldline.copy(id="elsewhere")),rooms(released)).isEmpty())
    }
}
