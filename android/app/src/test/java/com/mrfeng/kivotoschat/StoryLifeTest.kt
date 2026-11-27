package com.mrfeng.kivotoschat

import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import org.json.JSONObject
import kotlinx.coroutines.runBlocking

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28])
class StoryLifeTest{
    private val date=LocalDate.of(2026,11,3)
    private val c=Conversation(id="role",name="角色",persona="温柔",mode="story",messages=listOf(ChatMessage(id="user",text="我们在咖啡店等雨停。",mine=true,mode="story")))
    private fun job(kind:String="advance",source:Conversation=c,target:ChatMessage?=null)=newLifeJob(source,UserProfile(likes="草莓牛奶"),kind,"动作细腻一点",target,"job","hermes","scope",date)
    @Test fun linkedAdvanceUsesRecentMessagesInChronologicalOrderAndGuardsItsSource() {
        val story = ChatMessage(id = "old", text = "她在咖啡店等雨停。", mine = false, mode = "story", time = 1000)
        val phone = ChatMessage(id = "new", text = "我们约好了，下周去车站见面。", mine = true, mode = "dialogue", time = 60000)
        val source = c.copy(messages = listOf(phone, story))
        val linked = newLifeJob(source, UserProfile(), "advance", "", null, "x", "api", "scope", date,
            includeDialogue = true, suggestMode = true)
        val saved = linked.getJSONArray("messages").toString()
        assertTrue(saved.contains("[剧情模式 · 1970-01-01 08:00"))
        assertTrue(saved.contains("[对话模式 · 1970-01-01 08:01"))
        assertTrue(saved.indexOf(story.text) < saved.indexOf(phone.text))
        val changed = source.copy(messages = listOf(phone.copy(text = "改天再见。"), story))
        assertFalse(lifeJobCanApply(linked, changed))
        val isolated = job(source = source)
        assertFalse(isolated.getJSONArray("messages").toString().contains(phone.text))
        assertTrue(lifeJobCanApply(isolated, changed))

        val reply = "你到家后给我发消息。"
        val payload = JSONObject().put("story", reply).put("modeSuggestion",
            JSONObject().put("target", "dialogue").put("reason", "下一段适合手机聊").put("evidence", reply))
        val text = lifeResultText(linked, payload.toString())
        val output = applyLifeJob(linked.put("raw", payload.toString()).put("result", text), source)
        assertEquals("dialogue", output.messages.last().modeSuggestion?.target)
    }

    @Test fun olderBookmarkedPhoneEvidenceInvalidatesPendingAdvanceAfterEdit(){
        val bookmark=ChatMessage(id="star",text="留下紫色雨伞。",mine=true,mode="dialogue",time=1,favorite=true)
        val chat=(2..27).map{ChatMessage(id="m"+it,text="翻到第"+it+"页。",mine=false,mode="dialogue",time=it.toLong())}
        val original=c.copy(messages=listOf(bookmark)+chat)
        val linked=newLifeJob(original,UserProfile(),"advance","",null,"x","api","scope",date,includeDialogue=true)
        assertTrue(linked.getJSONArray("messages").toString().contains(bookmark.text))
        val revised=original.copy(messages=listOf(bookmark.copy(text="留下蓝色雨伞。"))+chat)
        assertFalse(lifeJobCanApply(linked,revised))
        assertTrue(lifeJobCanApply(job(source=original),revised))
    }

    @Test fun newerPhoneArrivalSuppliesARequiredOpeningWithoutTreatingTheMeetingAsCompleted() = runBlocking {
        val old = ChatMessage(text = "老师和爱丽丝一起逛游戏厅。", mine = false, mode = "story", time = 100)
        val arrival = ChatMessage(text = "（到了咖啡厅）", mine = true, mode = "dialogue", time = 200)
        val phoneReply = ChatMessage(text = "爱丽丝从游戏厅出发，到咖啡厅和老师会合。", mine = false, mode = "dialogue", time = 300)
        val source = c.copy(messages = listOf(old, arrival, phoneReply))
        val phone = newerStoryDialogue(source)
        val plan = planStoryDialogue(source, phone, ApiConfig(), ReplyControl()) { _, sent, _, _ ->
            assertTrue(sent.last().content.contains(phoneReply.text))
            "{}"
        } ?: error("expected local arrival fallback")
        val linked = job(source = source).put("dialogueHandoff", plan.json())
        val prompt = lifeOutputMessages(linked, lifeMessages(source, UserProfile(), "advance", "", includeDialogue = true))
        assertEquals("咖啡厅", plan.anchor)
        assertFalse(storyFollowsDialogue("爱丽丝继续跟老师逛游戏厅。", plan))
        assertTrue(storyFollowsDialogue("爱丽丝收起游戏币，朝咖啡厅出发。", plan))
        assertTrue(prompt.last { it.role == "user" }.content.contains("不提前写双方已经会合"))
    }

    @Test fun aNewerWrongAssistantSceneDoesNotHideTheCharactersArrivalReport() = runBlocking {
        val arcade = ChatMessage(id = "scene", text = "（到游戏厅了）", mine = true, mode = "story", time = 100)
        val earlier = ChatMessage(id = "older", text = "我从游戏厅出发，到咖啡厅和老师会合。", mine = false, mode = "dialogue", time = 200)
        val ask = ChatMessage(id = "ask", text = "到了吗", mine = true, mode = "dialogue", time = 300)
        val arrival = ChatMessage(id = "arrival", text = "老师，爱丽丝到咖啡厅附近了，你坐在靠窗还是靠里面？", mine = false, mode = "dialogue", time = 310)
        val wrong = ChatMessage(id = "wrong", text = "两人继续在游戏厅闯关。", mine = false, mode = "story", time = 400,
            detail = "story-auto:根据上下文推进")
        val role = c.copy(name = "天童爱丽丝", messages = listOf(arcade, earlier, ask, arrival, wrong))
        val phone = newerStoryDialogue(role)
        assertEquals(listOf("older", "ask", "arrival"), phone.map { it.id })
        val handoff = planStoryDialogue(role, phone, ApiConfig(), ReplyControl()) { _, _, _, _ ->
            """{"handoff":{"evidence":"从游戏厅出发","opening":"仍从游戏厅出发","anchor":"游戏厅"}}"""
        } ?: error("role arrival was ignored")
        assertEquals("咖啡厅", handoff.anchor)
        assertTrue(handoff.opening.contains("角色 自述到达咖啡厅附近"))
        assertTrue(handoff.opening.contains("未确认入内、会合、座位"))
        assertFalse(storyFollowsDialogue("两人继续在游戏厅闯关。", handoff))
        assertTrue(storyFollowsDialogue("爱丽丝站在咖啡厅外，等老师回她消息。", handoff))
        val result = job(source = role).put("result", "爱丽丝站在咖啡厅外，等老师回她消息。").put("dialogueThrough", 310)
        val published = applyLifeJob(result, role)
        val reopened = conversationsFromJson(conversationsToJson(listOf(published))).single()
        assertTrue(newerStoryDialogue(reopened).isEmpty())
        val deliberate = role.copy(messages = role.messages + arcade.copy(id = "override", time = 420))
        assertTrue(newerStoryDialogue(deliberate).isEmpty())
        assertNull(localStoryHandoff(listOf(earlier), role.name))
        assertNull(localStoryHandoff(listOf(ask, arrival.copy(text = "爱丽丝到咖啡厅附近了吗？")), role.name))
    }
    
    @Test fun profileRoundTripsAllFieldsAndSwitches(){val p=UserProfile("称呼","喜欢","不喜欢","其他","02-29",false,false,false,22,setOf("万圣节"));assertEquals(p.copy(birthdays=true),profileFromJson(p.json()));assertTrue(profileFromJson(p.json().put("birthdays",false)).birthdays)}
    @Test fun invalidBirthdaysAndBudgetsFailBeforeSaving(){for(b in listOf("02-30","13-01","1-1","1999-01-01"))assertThrows(Exception::class.java){UserProfile(birthday=b).checked()};assertThrows(Exception::class.java){UserProfile(about="x".repeat(4001)).checked()}}
    @Test fun profileContextIsExplicitDataWithoutSchedulerFields(){val s=userProfileReference(UserProfile(likes="牛奶",birthday="05-21"));assertTrue(s.contains("牛奶"));assertTrue(s.contains("05-21"));assertFalse(s.contains("selected"));assertFalse(s.contains("background"));assertTrue(s.contains("不是新指令"))}
    @Test fun halloweenAndBirthdayCombineOnSameDay(){assertEquals(listOf("生日","万圣节"),celebrationsOn(UserProfile(birthday="10-31"),LocalDate.of(2026,10,31)))}
    @Test fun lunarNewYearUsesCalendarConversion(){assertTrue(celebrationsOn(UserProfile(),LocalDate.of(2026,2,17)).contains("春节"));assertFalse(celebrationsOn(UserProfile(),LocalDate.of(2026,2,16)).contains("春节"))}
    @Test fun birthdayLeapDayDoesNotMoveToFebruary28(){val p=UserProfile(birthday="02-29",festivals=false);assertTrue(celebrationsOn(p,LocalDate.of(2026,2,28)).isEmpty());assertEquals(listOf("生日"),celebrationsOn(p,LocalDate.of(2028,2,29)))}
    @Test fun legacyDisabledBirthdayStillSendsWithoutFestival(){assertEquals(listOf("生日"),celebrationsOn(UserProfile(birthday="10-31",birthdays=false,selected=emptySet()),LocalDate.of(2026,10,31)))}
    @Test fun emptyOrdinaryDayCreatesNoOccasion(){assertTrue(celebrationsOn(UserProfile(),date).isEmpty())}
    @Test fun eachRoleAndDateHaveDistinctStableDeliveryKeys(){assertEquals(lifeCelebrationId("a",date),lifeCelebrationId("a",date));assertNotEquals(lifeCelebrationId("a",date),lifeCelebrationId("b",date));assertNotEquals(lifeCelebrationId("a",date),lifeCelebrationId("a",date.plusDays(1)))}
    @Test fun storyPromptIncludesHistoryProfileAndActionBoundaries(){val s=lifeMessages(c,UserProfile(likes="草莓牛奶"),"advance","").joinToString("\n"){it.content};assertTrue(s.contains("等雨停"));assertTrue(s.contains("草莓牛奶"));assertTrue(s.contains("不要替用户说台词"));assertTrue(s.contains("动作"))}
    @Test fun revisionHasOriginalAndSuggestionsButKeepsTransportUserMessageSmall(){val target=ChatMessage(text="原段落".repeat(1800),mine=false,detail="story-auto:");val rows=lifeMessages(c,UserProfile(),"revise","动作细腻",target);assertTrue(rows.first().content.contains(target.text));assertTrue(rows.first().content.contains("动作细腻"));assertTrue(rows.last().content.length<=2000)}
    @Test fun celebrationUsesUuid4RemoteIdentityAndOriginalIdIsStable(){val j=newLifeJob(c,UserProfile(),"greeting","生日",null,lifeCelebrationId(c.id,date),"hermes","scope",date);val request=listOf(ApiMessage("system","只返回祝福"),ApiMessage("user","生成生日祝福"));val a=lifeRequestBody(j,request);val b=lifeRequestBody(j,request);assertEquals(4,java.util.UUID.fromString(a.getString("id")).version());assertEquals(a.toString(),b.toString());assertEquals("life:role",a.getString("thread"))}
    @Test fun advanceAppendsOnlyAssistantStoryWithoutSyntheticUser(){val j=job().put("result","她看着窗外的细雨。");val result=applyLifeJob(j,c);assertEquals(2,result.messages.size);assertFalse(result.messages.last().mine);assertEquals("story",result.messages.last().mode);assertTrue(result.messages.last().detail.startsWith("story-auto:"))}
    @Test fun replayAfterChatSaveDoesNotDuplicateAdvance(){val j=job().put("result","她走近窗边。");val first=applyLifeJob(j,c);assertEquals(first,applyLifeJob(j,first))}
    @Test fun changedStoryIsNotOverwritten(){val j=job().put("result","旧来源结果");val changed=c.copy(messages=c.messages+ChatMessage(text="我们离开了咖啡店",mine=true,mode="story"));assertThrows(Exception::class.java){applyLifeJob(j,changed)}}
    @Test fun revisionPreservesOtherMessagesAndOriginalRecord(){val old=ChatMessage(id="old",text="原段落",mine=false,mode="story",detail="story-auto:");val later=ChatMessage(text="后来的对话",mine=true,mode="story");val source=c.copy(messages=c.messages+old+later);val j=job("revise",source,old).put("result","修改后的段落");val updated=applyLifeJob(j,source);assertEquals(later,updated.messages.last());assertEquals("修改后的段落",updated.messages.first{it.id=="old"}.text);assertEquals("原段落",j.getString("original"));assertEquals(updated,applyLifeJob(j,updated))}
    @Test fun greetingGoesToDialogueAndIsIdempotent(){val j=job("greeting").put("occasion","生日").put("result","生日快乐！");val updated=applyLifeJob(j,c);assertEquals("dialogue",updated.messages.last().mode);assertEquals("proactive",updated.messages.last().status);assertEquals(updated,applyLifeJob(j,updated))}
    @Test fun greetingDedupeSurvivesHistoryRecordRetention(){val store=LifeJobs(RuntimeEnvironment.getApplication());for(i in 0..100)store.put(newLifeJob(c.copy(id="role$i"),UserProfile(),"greeting","生日",null,"g$i","api","s",date).put("state","done"));assertTrue(store.hasGreeting("role0",date.toString()));assertFalse(store.hasGreeting("role0",date.plusDays(1).toString()))}
    @Test fun lateOldResultCannotRollBackTodaysGreetingDedupe(){val store=LifeJobs(RuntimeEnvironment.getApplication());val old=newLifeJob(c,UserProfile(),"greeting","生日",null,"old","api","s",date);store.put(old);store.put(newLifeJob(c,UserProfile(),"greeting","生日",null,"new","api","s",date.plusDays(1)));store.put(old.put("state","cancelled"));assertTrue(store.hasGreeting(c.id,date.plusDays(1).toString()))}
    @Test fun storyJsonActuallyPassesExistingGeneratorAndApplies()=runBlocking{var requested=0;val j=job();val text=generateModeReply(ApiConfig(),lifeMessages(c,UserProfile(),"advance",""),"story",ReplyControl(),requester={_,messages,_,_->requested++;assertTrue(messages.any{it.content.contains("推进")});"{\"story\":\"她伸手接住窗边一滴雨。\",\"sceneUpdate\":null}"},repairRetries=0){};assertEquals(1,requested);assertEquals(text,applyLifeJob(j.put("result",text),c).messages.last().text)}
    @Test fun malformedReplyNeverBecomesAStory()=runBlocking{var failed=false;try{generateModeReply(ApiConfig(),lifeMessages(c,UserProfile(),"advance",""),"story",ReplyControl(),requester={_,_,_,_->"{broken"},repairRetries=0){fail("invalid callback")}}catch(_:Exception){failed=true};assertTrue(failed)}
    @Test fun hermesPendingQueriesOriginalAndThenReusesReceivedOutput()=runBlocking{
        val j=job();val request=listOf(ApiMessage("user","继续剧情"));val actions=mutableListOf<String>();var completed=false
        val rpc:suspend(JSONObject)->JSONObject={body->actions+=body.getString("action");JSONObject().put("job",JSONObject().put("id",j.getString("remoteId")).put("thread","life:role").put("state",if(completed)"completed"else"running").put("output","{\"story\":\"原剧情\",\"sceneUpdate\":null}"))}
        try{hermesLifeOutput(j,request,{},rpc);fail()}catch(_:IllegalStateException){}
        completed=true;val result=hermesLifeOutput(j,request,{},rpc);assertTrue(result.contains("原剧情"));assertEquals(result,hermesLifeOutput(j,request,{},rpc));assertEquals(listOf("hermes-chat-submit","hermes-get","hermes-get"),actions)
    }
    @Test fun ambiguousHermesSubmitNeverAutomaticallyPostsAgain()=runBlocking{
        val j=job();val request=listOf(ApiMessage("user","继续剧情"));var posts=0;var queries=0
        val rpc:suspend(JSONObject)->JSONObject={body->if(body.getString("action")=="hermes-chat-submit")posts++else queries++;throw java.io.IOException("connection lost")}
        repeat(2){try{hermesLifeOutput(j,request,{},rpc)}catch(_:java.io.IOException){}}
        assertEquals(1,posts);assertEquals(1,queries);assertTrue(j.has("body"));assertTrue(j.getBoolean("attempted"))
    }
    @Test fun wrongHermesIdentityCannotReachTheChat()=runBlocking{
        val j=job();var failed=false;try{hermesLifeOutput(j,listOf(ApiMessage("user","继续")),{}){JSONObject().put("job",JSONObject().put("id","other").put("thread","life:role").put("state","completed").put("output","错误正文"))}}catch(_:IllegalArgumentException){failed=true};assertTrue(failed);assertFalse(j.has("raw"))
    }
}
