package com.mrfeng.kivotoschat

import org.junit.Assert.*
import org.junit.Test

class StoryPlansTest{
    private val lead=Conversation(id="alpha",name="向导",persona="",mode="dialogue")
    private val friend=lead.copy(id="beta",name="搭档")
    private fun phone(id:String,text:String,time:Long,mine:Boolean=true,parent:String="")=
        ChatMessage(id=id,text=text,mine=mine,mode="dialogue",time=time,replyToId=parent)
    private fun mark(m:ChatMessage,id:String,title:String,status:String,vararg told:String)=m.copy(
        planMark=PlanMark(id,title,status,m.text,memorySourceVersion(m.text),told.toList()))

    @Test fun quotedUpdatesKeepParallelPlansSeparateAndRequireAnActualReply(){
        val root=mark(phone("q","周五一起去还书。",1),"book","还书","proposed",friend.id)
        val second=mark(phone("q2","周末听音乐。",2),"band","音乐","proposed")
        val accepted=phone("a","好的，我带借书证。",3,false,root.id)
        val moved=phone("b","改到周六上午。",4,true,accepted.id)
        val cancelled=phone("c","今天不去了。",5,false,moved.id)
        val room=lead.copy(messages=listOf(root,second,phone("x","改到周一。",8),cancelled,moved,accepted,
            phone("ask","要不要取消这次？",9,true,second.id),phone("question","改到周日吗",9,true,second.id),phone("late","好的！",10,false,root.id)))
        val all=planTracks(listOf(room,friend),room.worldline.id,setOf(room.id))
        assertEquals(listOf("proposed","agreed","changed","cancelled"),all.single{it.id=="book"}.steps.map{it.mark.state})
        assertEquals("proposed",all.single{it.id=="band"}.last.mark.state)
        assertEquals("proposed",planTracks(listOf(room,friend),room.worldline.id,setOf(friend.id)).single().last.mark.state)
        assertTrue(planReference(listOf(room,friend),room,true).contains("已取消"))
        assertFalse(planReference(listOf(room,friend),friend,true).contains("周六"))
        assertTrue(planTracks(listOf(room),room.worldline.id,setOf(room.id),false).isEmpty())
    }

    @Test fun crossRoomKnowledgeAndBufferedStoryChangeOnlyForPeopleTold(){
        val root=mark(phone("s","周五还书。",1),"book","还书","agreed",friend.id)
        val role=lead.copy(messages=listOf(root))
        val update=mark(phone("u","我已经按约归还了。",3),"book","还书","done",lead.id)
        val heard=friend.copy(messages=listOf(update))
        val first=storyHandoff(role,true,listOf(role,friend)).stamp
        val rows=listOf(role,heard)
        assertNotEquals(first,storyHandoff(role,true,rows).stamp)
        assertEquals("done",planTracks(rows,role.worldline.id,setOf(role.id,friend.id)).single().last.mark.state)
        assertTrue(planReference(rows,role,true).contains("已履约"))
        val changed=heard.copy(messages=listOf(update.copy(text=update.text+"刚才说错了。")))
        assertEquals(first,storyHandoff(role,true,listOf(role,changed)).stamp)
        assertEquals(first,storyHandoff(role,true,listOf(role,heard.copy(worldline=heard.worldline.copy(id="outside")))).stamp)
        assertTrue(planTracks(listOf(role,heard),role.worldline.id,setOf("uninformed")).isEmpty())
        assertTrue(planTracks(listOf(role,heard),role.worldline.id,emptySet()).isEmpty())
    }

    @Test fun confirmedStagePromiseRequiresLiveEvidenceAndItsOriginalWitnesses(){
        val line="明天我替你把书还回去。"
        val frame=StageFrame("图书馆","library",lead.name,"calm","",line,emptyList(),listOf(lead.name),true,StageEvent("promise",line,"",""))
        val m=ChatMessage(id="event",text=frame.body(),mine=false,mode="story",speakerId=lead.id,stage=frame,
            storyRecord=StoryRecord("confirmed","",line,line,witnesses=setOf(lead.id),informed=setOf(friend.id)))
        val room=lead.copy(messages=listOf(m))
        assertEquals("agreed",planTracks(listOf(room),room.worldline.id,setOf(friend.id),false).single().last.mark.state)
        val copy=duplicateRole(room,"复制",true,true,true)
        val copied=copy.messages.single()
        assertEquals("e-event",copied.planMark?.thread)
        assertTrue(planStep(copy,copied.copy(storyRecord=m.storyRecord!!.copy(state="proposed")))==null)
        assertNull(planStep(room,m.copy(text="已撤回")))
        assertNull(planStep(room,m.copy(storyRecord=null)))
        assertTrue(stagePlanAudience(listOf(room,friend,friend.copy(id="twin")),room,listOf(friend.name)).isEmpty())
    }

    @Test fun sourceEditsAndConcurrentMarkEditsRejectStaleFormsAndSurviveReload(){
        val m=phone("x","我周六去还书。",2)
        val room=lead.copy(messages=listOf(m))
        val mark=mark(m,"book","还书","agreed",friend.id).planMark!!
        val saved=savePlanMark(room,m.id,mark,mark.version,null)
        val restored=conversationsFromJson(conversationsToJson(listOf(saved))).single()
        assertEquals(mark,restored.messages.single().planMark)
        assertTrue(runCatching{savePlanMark(restored,m.id,null,mark.version,null)}.isFailure)
        assertTrue(runCatching{savePlanMark(room.copy(messages=listOf(m.copy(text=m.text+"取消。"))),m.id,mark,mark.version,null)}.isFailure)
        val cleared=savePlanMark(restored,m.id,null,mark.version,mark)
        assertTrue(planTracks(listOf(cleared),cleared.worldline.id,null).isEmpty())
    }
}
