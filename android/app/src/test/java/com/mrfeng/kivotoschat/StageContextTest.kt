package com.mrfeng.kivotoschat

import org.junit.Assert.*
import org.junit.Test

class StageContextTest {
    @Test fun guestLinesFollowTheirSpeakerAcrossRoomsAndRespectEvidenceChanges(){
        val guest=Conversation(id="guest",name="新名字",persona="",mode="dialogue")
        val room=Conversation(id="guide",name="向导",persona="")
        val f=StageFrame("书店","library","旧名字","calm","","蓝色书签留在柜台。",emptyList(),listOf("向导","旧名字"),true)
        val answer=ChatMessage(id="answer",mine=true,text="书签放哪？",time=2,mode="story")
        val spoken=ChatMessage(id="spoken",mine=false,text=f.body(),time=3,mode="story",speakerId=guest.id,stage=f,replyToId=answer.id)
        val scene=room.copy(messages=listOf(answer,spoken,spoken.copy(id="off",stage=f.copy(onStage=listOf("向导"))),
            spoken.copy(id="withdrawn",status="withdrawn"),spoken.copy(id="other",speakerId=room.id)))
        val all=listOf(guest,scene,scene.copy(id="elsewhere",worldline=scene.worldline.copy(id="elsewhere")))
        val oldFrame=f.copy(speaker=guest.name,onStage=listOf(guest.name))
        val legacy=room.copy(messages=listOf(spoken.copy(stage=oldFrame,text=oldFrame.body(),speakerId="")))
        assertEquals(1,stageAppearances(listOf(guest,legacy),guest).size)
        assertTrue(stageAppearances(listOf(guest,legacy,guest.copy(id="namesake")),guest).isEmpty())
        val row=stageAppearances(all,guest).single()
        assertEquals("spoken",row.message.id)
        assertEquals(answer.text,row.answer)
        assertTrue(guestStageReference(all,guest,"蓝色书签在哪里？").contains(f.line))
        assertTrue(stageAppearances(listOf(scene.copy(allowRoleLookup=false)),guest).isEmpty())
        assertTrue(stageAppearances(listOf(scene.copy(messages=listOf(spoken.copy(text="改过了")))),guest).isEmpty())
        assertTrue(stageAppearances(all,guest.copy(memoryLearning=guest.memoryLearning.copy(enabled=false))).isEmpty())
        assertEquals("",guestStageReference(all,guest.copy(rolePreferences=guest.rolePreferences.copy(memoryScope="current")),"蓝色书签"))
    }
    @Test fun inlineDecisionsAndOverlapKeepOnlyThePlayableChoice(){
        val names=listOf("阿罗娜（Arona / Aro）")
        val raw=listOf("@01：前台已经打烊。","Aro：我们要走哪条路？","选项A：绕远。｜我来带路。","选项B：直走。｜跟着路灯。","@1/Arona：好。","@01：街上亮起了灯。","Aro：电车正在进站。").joinToString("\n")
        val beats=readShortStage(raw,names,null,null)
        assertEquals(listOf("绕远。","直走。"),beats[1].frame.choices)
        assertEquals(listOf("我来带路。","跟着路灯。"),beats[1].reactions)
        assertEquals(1,beats.count{it.reactions.isNotEmpty()})
        assertTrue(readShortStage(raw.replace("直走。｜跟着路灯。","绕远！｜我来带路！"),names,null,null).all{it.reactions.isEmpty()})
        val next=shortContinuation(beats,listOf(beats.first().frame),true)
        assertEquals(beats.drop(1),next)
        assertEquals(beats,shortContinuation(beats,listOf(beats.first().frame),false))
    }

    @Test fun recapKeepsOnlyPlayedScenesAndCastAtTheEnd() {
        val frame=StageFrame("甲","cafe","向导","calm","", "早安",listOf("未选内容","另一个选项"),listOf("向导","来宾"))
        fun row(n:Int,place:String)=ChatMessage(id="m"+n,mine=false,mode="story",text="早安",stage=frame.copy(place=place))
        val answer=ChatMessage(id="reply",mine=true,mode="story",text="备好车票")
        val final=row(5,"丁").copy(stage=frame.copy(place="丁",line="😀".repeat(90),onStage=listOf("向导")))
        val recap=playedScenes(archiveTurns(listOf(row(1,"甲"),row(2,"乙"),row(3,"丙"),answer,row(4,"丁").copy(replyToId="reply"),final,row(6,"隐藏").copy(status="failed"))))
        assertEquals(listOf("乙","丙","丁"),recap.map{it.place})
        assertEquals(listOf("向导"),recap.last().cast)
        assertEquals("备好车票",recap.last().answer)
        assertEquals("😀".repeat(79)+"…",recap.last().line)
        assertFalse(recap.last().recap().contains("未选内容"))
    }
    @Test fun contextSearchFindsAcrossPagesAndLiteralSymbols(){
        val text="甲".repeat(999)+"😀Ab[1]结束 ab[1]"
        val pages=promptPages(text)
        val hits=promptMatches(text,"😀aB[1]")
        assertEquals(listOf(999),hits)
        assertEquals(0,promptHitPage(pages,hits.single()))
        assertEquals(listOf(1001,1009),promptMatches(text,"Ab[1]"))
        assertEquals(1,promptHitPage(pages,1001))
        assertTrue(promptMatches(text," ").isEmpty())
    }
    @Test fun archiveMatchesSpokenAndNarratedOriginals(){
        val frame=StageFrame("书店","cafe","向导","calm","钟响了","书签[1]",listOf("秘密","尚未选择"),listOf("来宾"))
        val row=ArchiveTurn("one",1,frame,"我听到了",true)
        assertEquals("向导",archiveMatch(row,"[1]")?.source)
        assertEquals("发言人",archiveMatch(row,"向导")?.source)
        assertEquals("我",archiveMatch(row,"听到")?.source)
        assertEquals("旁白",archiveMatch(row,"钟")?.source)
        assertNull(archiveMatch(row,"秘密"))
        assertEquals("在场",archiveMatch(row,"来宾")?.source)
    }
    @Test fun playedAnswersAndEventsSurviveAmbientDedupAndKeepTheirSources(){
        var c=configureMemoryLearning(Conversation(id="guide",name="向导",persona="",mode="story"),true,4,true)
        val first=StageFrame("书店","cafe","向导","calm","","书到了。",emptyList(),listOf("向导"))
        fun play(id:String,f:StageFrame,reply:String=""){
            val msg=ChatMessage(id=id,mine=false,time=100,mode="story",text=f.narration+f.line,stage=f,speakerId=c.id,replyToId=reply)
            c=learnPlayedScene(c.copy(messages=c.messages+msg),msg)
        }
        play("visit",first);play("ambient",first.copy(line="请坐吧。"))
        val user=ChatMessage(id="answer",mine=true,time=101,mode="story",text="把蓝色书签留给我。")
        c=c.copy(messages=c.messages+user)
        play("react",first.copy(line="我先给你收好。"),user.id)
        val narr="向导把门关上后离开。"
        play("leave",first.copy(narration=narr,line="明天见。",event=StageEvent("departure",narr,"","")))
        assertEquals(3,c.memories.size)
        val reaction=c.memories.single{"react" in it.sourceIds}
        assertEquals(listOf("answer","react"),reaction.sourceIds)
        assertTrue(reaction.text.contains(user.text));assertTrue(stageMemoryProof(c,reaction))
        assertFalse(stageMemoryProof(c.copy(messages=c.messages.map{if(it.id=="react")it.copy(replyToId="visit") else it}),reaction))
        val event=c.memories.single{"leave" in it.sourceIds}
        assertTrue(event.topic.startsWith("离场"));assertTrue(stageMemoryProof(c,event));assertFalse(event.text.contains("向导说"))
        assertEquals(c,learnPlayedScene(c,c.messages.last()))
    }
    @Test fun longAnswersKeepReadableExcerptsAndACompleteLineInTheDirectorDraft(){
        val frame=StageFrame("书店","cafe","向导","calm","","我会等你。",emptyList())
        val answer="星".repeat(219)+"😀"+"风".repeat(770)
        val excerpt=ArchiveTurn("one",1,frame,answer,false).directorExcerpt()
        assertTrue(excerpt.length<1000);assertTrue(excerpt.contains("…"));assertTrue(excerpt.endsWith("我会等你。」。"))
        assertFalse(stageQuotePrefix(answer,220).last().isSurrogate())
    }
    @Test fun usageCountsScalarsAndActualWireRoles() {
        val usage=promptUsage(listOf(ApiMessage("system","abcd"),ApiMessage("user","老师😀"),ApiMessage("user","a")))
        assertEquals(8,usage.characters)
        assertEquals(mapOf("system" to 4,"user" to 4),usage.byRole)
        assertEquals(5,usage.estimatedTokens)
        assertEquals("",narrativePreset("old-version").guide)
        assertTrue(narrativePreset("ensemble").guide.isNotBlank())
    }
}
