package com.mrfeng.kivotoschat

import kotlinx.coroutines.*
import org.json.*
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class InteractionLimitMediaTest {
    private fun room()=Conversation(id="group",name="群",persona="",mode="dialogue",members=listOf(GroupMember("a","阿罗娜","活泼"),GroupMember("b","普拉娜","安静")),interaction=InteractionSettings(kind="group",enabled=true,rounds=1,beats=20,messageLimit=5,gapMs=0))
    private fun raw(count:Int)=JSONObject().put("events",JSONArray((0 until count).map{i->JSONObject().put("speakerId",if(i%2==0)"a"else"b").put("text","接着聊第$i 个想法").put("imageQuery","草莓牛奶").put("afterMs",0)})).put("continue",true).toString()
    @Test fun finiteBudgetCountsAcrossPlansInsteadOfStoppingAtOldRoundCount()=runBlocking{
        var c=room();var calls=0;val budgets=mutableListOf<Int>();var images=0
        val runner=InteractionRunner(this,DeliveryJobStore(Files.createTempDirectory("finite-limit").toFile()),{c},{listOf(c)},{UserProfile()},{true},{"api"},{"source"},{_,f->c=f(c)},
            {_,messages,_,_->calls++;val remaining=5-c.messages.size;budgets+=remaining;assertTrue(messages.first().content.contains("剩余${remaining}条"));raw(minOf(2,remaining))},{},sleep={},afterBeat={_,p,i->if(p.beats[i].imageQuery.isNotBlank())images++})
        runner.start(c.id);while(runner.active(c.id))delay(1);assertEquals(5,c.messages.size);assertEquals(3,calls);assertEquals(listOf(5,3,1),budgets);assertEquals(5,images);assertEquals(5,runner.latest(c.id)!!.getInt("sessionPublished"));assertEquals("done",runner.latest(c.id)!!.getString("state"));runner.close()
    }
    @Test fun pausedFinitePlanResumesRemainingCountWithoutPublishingAgain()=runBlocking{
        var c=room();var available=true;var calls=0;var blocked=true
        val runner=InteractionRunner(this,DeliveryJobStore(Files.createTempDirectory("finite-resume").toFile()),{c},{listOf(c)},{UserProfile()},{available},{"api"},{"s"},{_,f->c=f(c)},{_,_,_,_->calls++;raw(5)},{},sleep={},afterBeat={_,_,i->if(i==1&&blocked){available=false;blocked=false}})
        runner.start(c.id);while(runner.active(c.id))delay(1)
        assertEquals(2,c.messages.size);assertEquals("paused",runner.latest(c.id)!!.getString("state"))
        available=true;runner.start(c.id,true);while(runner.active(c.id))delay(1)
        assertEquals(1,calls);assertEquals(5,c.messages.size);assertEquals(5,c.messages.map{it.id}.distinct().size);assertEquals(5,runner.latest(c.id)!!.getInt("sessionPublished"));runner.close()
    }
    @Test fun continuousIgnoresFiniteBudget(){val s=room().interaction.copy(continuous=true,messageLimit=1);assertFalse(interactionLimitReached(s,999));assertEquals(20,interactionPlanningConversation(room().copy(interaction=s),999).interaction.beats)}
    @Test fun oldRoundSettingsStillHaveTheirOldMeaning(){val s=room().interaction.copy(messageLimit=0);val p=InteractionPlan(emptyList(),emptyList(),false,1000,"");assertNull(interactionNextPause(s,p,0));assertFalse(interactionLimitReached(s,100))}
    @Test fun finitePlanningCannotAskForMoreThanRemainingBudget(){val c=interactionPlanningConversation(room(),4);assertEquals(1,c.interaction.beats);assertEquals(1,c.interaction.messageLimit)}
    @Test fun limitAndMediaSettingsSurviveBackup(){val c=room();val next=conversationsFromJson(conversationsToJson(listOf(c))).single();assertEquals(5,next.interaction.messageLimit);assertTrue(next.interaction.allowImages)}
    @Test fun legacySettingsDoNotSilentlyChangeIntoCountMode(){val j=interactionJson(room().interaction);j.remove("messageLimit");j.remove("allowImages");val s=interactionFromJson(j);assertEquals(0,s.messageLimit);assertTrue(s.allowImages)}
    @Test fun everyMemberCanChooseImagesAndPlansRetainQueries(){val c=room();val p=parseInteractionPlan(raw(2),c,interactionRoster(c,emptyList()));assertEquals(listOf("a","b"),p.beats.map{it.actor});assertTrue(p.beats.all{it.imageQuery=="草莓牛奶"});assertEquals(p,planFromJson(planJson(p)))}
    @Test fun imageSwitchStripsIntentWithoutDroppingSpeech(){val c=room().copy(interaction=room().interaction.copy(allowImages=false));val p=parseInteractionPlan(raw(2),c,interactionRoster(c,emptyList()));assertEquals(2,p.beats.size);assertTrue(p.beats.all{it.imageQuery.isEmpty()})}
    @Test fun actualImageOriginStaysInMessageBackup(){val m=ChatMessage(text="我想找一张猫咪的图片",mine=false,detail="interaction:say\nimage-source:"+JSONObject().put("url","https://commons.wikimedia.org/wiki/File:Cat.jpg").put("license","CC BY"),stickerId="image");val c=room().copy(messages=listOf(m));val restored=conversationsFromJson(conversationsToJson(listOf(c))).single();assertEquals("CC BY",interactionImageSource(restored.messages.single())!!.getString("license"));assertEquals(m.text,restored.messages.single().text)}
    @Test fun downloadsOnlyAcceptExistingVerifiedPublicImageHosts(){assertTrue(validInteractionImage("https://upload.wikimedia.org/wikipedia/commons/1/12/Cat.jpg"));assertTrue(validInteractionImage("https://i0.hdslb.com/bfs/archive/cover.jpg"));assertFalse(validInteractionImage("https://i0.hdslb.com/private.jpg"));assertFalse(validInteractionImage("http://upload.wikimedia.org/wikipedia/commons/a.jpg"));assertFalse(validInteractionImage("https://127.0.0.1/private.jpg"));assertFalse(validInteractionImage("https://upload.wikimedia.org@evil.example/wikipedia/commons/a.jpg"))}
    @Test fun finiteEmptyPlansCannotRunForever()=runBlocking{val c=room();var calls=0;val runner=InteractionRunner(this,DeliveryJobStore(Files.createTempDirectory("finite-empty").toFile()),{c},{listOf(c)},{UserProfile()},{true},{"api"},{"s"},{_,_->},{_,_,_,_->calls++;JSONObject().put("events",JSONArray()).toString()},{},sleep={});runner.start(c.id);while(runner.active(c.id))delay(1);assertEquals(3,calls);assertTrue(runner.latest(c.id)!!.getString("reason").contains("未取得可发布"));runner.close()}
}
