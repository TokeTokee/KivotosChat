package com.mrfeng.kivotoschat

import org.junit.Test
import org.junit.Assert.*
import org.json.JSONObject
import java.time.LocalDate
import kotlinx.coroutines.runBlocking

class RoleDirectoryTest{
    private val c=Conversation(id="role",name="角色",persona="设定",greeting="你好，{{user}}",mode="dialogue",avatarId="avatar",rolePreferences=RolePreferences(style="简短"),worldBook=WorldBook(enabled=true,entries=listOf(WorldEntry(id="entry",title="常识",content="背景"))))
    private fun greeting(kind:String="preview",occasion:String="生日")=newLifeJob(c,UserProfile(),kind,occasion,null,"local","api","s",LocalDate.of(2026,11,3))
    @Test fun birthdayRequestIsExplicitAtTheEndWithoutOldConversationQuestions(){val source=c.copy(messages=listOf(ChatMessage(text="继续聊冷知识还是餐厅？",mine=true,mode="dialogue")));val rows=lifeMessages(source,UserProfile(),"preview","");assertTrue(rows.last().content.contains("生日祝福"));assertTrue(rows.last().content.contains("不接续"));assertEquals(1,rows.count{it.role=="user"});assertFalse(rows.any{it.role=="assistant"})}
    @Test fun realFestivalRequestNamesTheOccasion(){val rows=lifeMessages(c,UserProfile(),"greeting","万圣节");assertTrue(rows.last().content.contains("万圣节"));assertTrue(rows.last().content.contains("直接给祝福"))}
    @Test fun screenshotOffTopicRepliesCannotBeCompletedOrInserted(){for(text in listOf("老师，我一直在的。你想继续聊冷知识，还是先确认餐厅怎么安排？","你还没说要生成哪段内容，是继续发冷知识吗？")){val j=greeting().put("result",text);assertThrows(Exception::class.java){validateLifeContent(j,text)};assertThrows(Exception::class.java){applyLifeJob(j,c)}}}
    @Test fun actualBirthdayBlessingPasses(){validateLifeContent(greeting(),"老师，生日快乐！愿你新的一岁每天都开心。");validateLifeContent(greeting(),"Happy Birthday! I wish you happiness.")}
    @Test fun combinedOccasionsNeedBothGreetings(){val j=greeting("greeting","生日、万圣节");assertThrows(Exception::class.java){validateLifeContent(j,"生日快乐！")};validateLifeContent(j,"生日快乐，万圣节也要玩得开心！")}
    @Test fun repairIsBoundedAndPreservesLocalDeliveryIdentity(){val j=greeting().put("attempted",true).put("raw","bad");val remote=mutableSetOf(j.getString("remoteId"));repeat(3){assertTrue(prepareLifeCorrection(j,"旧话题"));assertEquals("local",j.getString("id"));assertFalse(j.getBoolean("attempted"));assertFalse(j.has("raw"));assertTrue(remote.add(j.getString("remoteId")));assertTrue(j.getJSONArray("messages").getJSONObject(j.getJSONArray("messages").length()-1).getString("content").contains("生日祝福"))};assertFalse(prepareLifeCorrection(j,"旧话题"));assertEquals(3,j.getJSONArray("rejectedReplies").length())}
    @Test fun storyGenerationDoesNotUseBirthdayCorrections(){val j=greeting("advance");validateLifeContent(j,"她轻轻推开窗户。");assertFalse(prepareLifeCorrection(j,"故事"))}
    @Test fun previewIsNotCountedAsAnUnansweredProactiveMessage(){val j=greeting().put("result","生日快乐，愿你每天开心！");val result=applyLifeJob(j,c);assertEquals("complete",result.messages.last().status);assertEquals(0,unansweredProactive(result.messages))}
    @Test fun oldCompletedBadResultGetsAnHonestLabelWithoutChangingState(){val j=greeting().put("state","done").put("result","继续聊冷知识？");assertTrue(lifeDisplayState(j).contains("偏离"));assertEquals("done",j.getString("state"));assertFalse(j.has("contentRepairs"))}
    @Test fun duplicateKeepsConfigurationAndCreatesIndependentIds(){val copy=duplicateRole(c,"角色副本");assertNotEquals(c.id,copy.id);assertEquals(c.persona,copy.persona);assertEquals(c.avatarId,copy.avatarId);assertEquals(c.rolePreferences,copy.rolePreferences);assertEquals(c.worldBook.entries.single().content,copy.worldBook.entries.single().content);assertNotEquals(c.worldBook.entries.single().id,copy.worldBook.entries.single().id);assertEquals("entry",c.worldBook.entries.single().id)}
    @Test fun duplicateDoesNotCarryHistoryTasksMemoriesPermissionsOrProgress(){val source=c.copy(messages=listOf(ChatMessage(text="私聊",mine=true)),automaticSummary="摘要",contextSummary="旧上下文",scene=SceneState(location="旧地点"),fileAssistantEnabled=true,quickTaskRecognition=true,cloudSharedEvents=true);val copy=duplicateRole(source,"独立副本");assertFalse(copy.messages.any{it.text=="私聊"});assertEquals("",copy.automaticSummary);assertEquals("",copy.contextSummary);assertEquals(SceneState(),copy.scene);assertFalse(copy.fileAssistantEnabled);assertFalse(copy.quickTaskRecognition);assertFalse(copy.cloudSharedEvents);assertTrue(copy.memories.isEmpty());assertTrue(copy.assistantTasks.isEmpty())}
    @Test fun groupCopyHasSameMembersWithoutHistory(){val source=c.copy(members=listOf(GroupMember("a","A",""),GroupMember("b","B","")),messages=listOf(ChatMessage(text="群历史",mine=true)));val copy=duplicateRole(source,"新群");assertEquals(source.members,copy.members);assertTrue(copy.messages.isEmpty());assertNotEquals(source.id,copy.id)}
    @Test fun invalidCopyNameIsRejected(){assertThrows(Exception::class.java){duplicateRole(c,"")};assertThrows(Exception::class.java){duplicateRole(c,"x".repeat(81))}}
    @Test fun selectionTogglesWithoutDeletingAnything(){val source=listOf(c,c.copy(id="b"));var selected=emptySet<String>();selected=toggleDirectorySelection(selected,"role");selected=toggleDirectorySelection(selected,"b");assertEquals(setOf("role","b"),selected);selected=toggleDirectorySelection(selected,"role");assertEquals(setOf("b"),selected);assertEquals(2,source.size)}
    @Test fun offTopicGenerationIsRepairedBeforeTheBirthdayPreviewReachesChat()=runBlocking{
        val j=greeting();var calls=0;var ready=false
        while(!ready){val a=j.getJSONArray("messages");val rows=(0 until a.length()).map{a.getJSONObject(it).let{o->ApiMessage(o.getString("role"),o.getString("content"))}}
            val text=generateModeReply(ApiConfig(),rows,"dialogue",ReplyControl(),requester={_,request,_,_->calls++;assertTrue(request.last{it.role=="user"}.content.contains("生日祝福"));if(calls==1)"{\"message\":\"继续聊冷知识还是餐厅？\"}"else"{\"message\":\"生日快乐！愿你每天都开心。\"}"},repairRetries=0){}
            try{validateLifeContent(j,text);j.put("result",text);ready=true}catch(_:IllegalArgumentException){assertTrue(prepareLifeCorrection(j,text))}
        }
        val result=applyLifeJob(j,c);assertEquals(2,calls);assertEquals(1,result.messages.size);assertTrue(result.messages.single().text.contains("生日快乐"));assertFalse(result.messages.single().text.contains("冷知识"))
    }
}
