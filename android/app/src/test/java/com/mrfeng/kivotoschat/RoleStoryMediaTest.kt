package com.mrfeng.kivotoschat

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.*
import org.junit.Test

class RoleStoryMediaTest {
    private val name="天童爱丽丝"
    private fun value(text:String,pos:Int=text.length)=TextFieldValue(text,TextRange(pos))
    @Test fun backspaceLastNameCharacterRemovesWholeMention(){assertEquals("你好  ",editMentions(value("你好 @$name ",9),value("你好 @天童爱丽 ",8),listOf(name)).text)}
    @Test fun backspaceAtEndRemovesTokenWithoutDeletingOtherText(){assertEquals("你好 ",editMentions(value("你好 @$name"),value("你好 @天童爱丽"),listOf(name)).text)}
    @Test fun deleteAtMentionStartRemovesEntireToken(){assertEquals(" 前后",editMentions(value("@$name 前后",0),value("$name 前后",0),listOf(name)).text)}
    @Test fun deletionOfSeparatorDoesNotRemoveMention(){assertEquals("@$name",editMentions(value("@$name "),value("@$name"),listOf(name)).text)}
    @Test fun ordinaryTextIsNotAToken(){assertEquals("爱丽",editMentions(value("爱丽丝"),value("爱丽"),listOf(name)).text)}
    @Test fun typingDoesNotAutodeleteMention(){assertEquals("@$name 好",editMentions(value("@$name "),value("@$name 好"),listOf(name)).text)}
    @Test fun composedChineseInputIsPreserved(){val next=TextFieldValue("@天童爱丽 ",TextRange(6),TextRange(1,6));assertEquals(next,editMentions(value("@$name "),next,listOf(name)))}
    @Test fun deletionOfFirstTokenKeepsSecondToken(){assertEquals("@乙",editMentions(value("@甲 @乙"),value("@乙",0),listOf("甲","乙")).text)}
    @Test fun selectionReplacingMentionWithTextPreservesReplacement(){assertEquals("好 ",editMentions(value("@$name ",0),value("好 ",1),listOf(name)).text)}
    @Test fun similarNameIsNotConsumed(){assertEquals("@爱丽丝同",editMentions(value("@爱丽丝同学"),value("@爱丽丝同"),listOf("爱丽丝")).text)}
    private val user=ChatMessage(id="u",text="我喜欢草莓牛奶",mine=true,mode="story")
    private val answer=ChatMessage(id="a",text="她把牛奶放在桌上。",mine=false,mode="story",detail="story-auto:根据上下文推进",replyToId="u")
    private val memory=MemoryEntry(id="mem",topic="饮品",text="喜欢草莓牛奶",autoKind="explicit",sourceIds=listOf("u"),autoEvidence=listOf(MemoryEvidence("u","喜欢草莓牛奶")))
    private fun source()=Conversation(id="role",name=name,persona="认真",messages=listOf(user,answer),memories=listOf(memory),contextSummary="到达办公室",automaticSummary="摘要",summaryThroughId="a",scene=SceneState(location="办公室"))
    @Test fun independentCopyOptionsHaveFourCombinations(){for(history in listOf(false,true))for(memories in listOf(false,true)){val c=duplicateRole(source(),"副本",history,memories);assertEquals(if(history)2 else 0,c.messages.size);assertEquals(if(memories)1 else 0,c.memories.size);assertEquals(if(history)"办公室"else"",c.scene.location);assertTrue(c.assistantTasks.isEmpty())}}
    @Test fun contextCopyRemapsRepliesAndSummaryAnchor(){val c=duplicateRole(source(),"副本",true,true);assertNotEquals("u",c.messages[0].id);assertEquals(c.messages[0].id,c.messages[1].replyToId);assertEquals(c.messages[1].id,c.summaryThroughId);assertEquals(c.messages[0].id,c.memories[0].autoEvidence[0].messageId);validateMemory(c.memories[0])}
    @Test fun memoryOnlyIsIndependentWithoutDanglingSource(){val c=duplicateRole(source(),"副本",false,true);assertTrue(c.memories.single().sourceIds.isEmpty());assertTrue(c.memories.single().autoEvidence.isEmpty());assertEquals("",c.memories.single().autoKind);assertEquals(memory.text,c.memories.single().text);validateMemory(c.memories.single());assertEquals("u",source().memories[0].sourceIds[0])}
    @Test fun unfinishedAndToolTasksDoNotBecomeCopiedHistory(){val s=source().copy(messages=source().messages+listOf(ChatMessage(text="等待",mine=false,taskPending=true),ChatMessage(text="生成中",mine=false,status="streaming"),ChatMessage(text="任务回执",mine=false,detail="mobile-tool:1")));assertEquals(2,duplicateRole(s,"副本",true,false).messages.size)}
    @Test fun contextOnlyDoesNotBringMemories(){val c=duplicateRole(source(),"副本",true,false);assertTrue(c.memories.isEmpty());assertEquals("到达办公室",c.contextSummary);assertEquals("摘要",c.automaticSummary)}
    @Test fun copyPersistsThroughStorageRoundtrip(){val c=duplicateRole(source(),"副本",true,true);assertEquals(c,conversationsFromJson(conversationsToJson(listOf(c))).single())}
    @Test fun exactStoryRepeatIsDetectedIgnoringWhitespace(){assertEquals(1.0,storyOverlap("她打开了窗户。","她 打开了窗户！"),.001);assertTrue(repeatedStory(answer.text,source()))}
    @Test fun newActionDoesNotMatchOldParagraph(){assertFalse(repeatedStory("门外忽然传来轻轻的敲门声。她起身走过去，发现是一份写给老师的信。",source()))}
    @Test fun storyOverlapDetectsNearCopy(){val text="你们回到夏莱，办公室里弥漫着闷热的空气。爱丽丝走到桌边，替你整理散乱的文件，又从一旁拉来椅子坐在你身侧。她抬起头，看着窗外明亮的天空。";assertTrue(storyOverlap(text,text+"老师，开始工作吧。")>.68)}
    @Test fun continuationEndsWithSpecificNextActionRequest(){val rows=lifeMessages(source(),UserProfile(),"advance","");assertTrue(rows.last().content.contains("最后一个动作"));assertTrue(rows.last().content.contains(answer.text));assertTrue(rows.last().content.contains("不要重述"))}
    @Test fun revisionStillUsesUserAdvice(){val rows=lifeMessages(source(),UserProfile(),"revise","改为雨天",answer);assertTrue(rows.first().content.contains("改为雨天"));assertFalse(rows.last().content.contains("继续下一小段"))}
    @Test fun repetitiveDraftGetsOneCorrectionWithSameLocalDeliveryId(){val c=source();val j=newLifeJob(c,UserProfile(),"advance","",null,"local","hermes","scope",java.time.LocalDate.of(2026,11,4)).put("attempted",true).put("raw",answer.text);val oldRemote=j.getString("remoteId");assertTrue(prepareStoryCorrection(j,answer.text,c));assertEquals("local",j.getString("id"));assertNotEquals(oldRemote,j.getString("remoteId"));assertFalse(j.getBoolean("attempted"));assertFalse(j.has("raw"));assertEquals(answer.text,j.getString("rejectedStory"));assertFalse(prepareStoryCorrection(j,answer.text,c))}
    @Test fun longStoryCorrectionStillFitsHermesEntry(){val c=source().copy(messages=listOf(answer.copy(text="长剧情".repeat(2000))));val j=newLifeJob(c,UserProfile(),"advance","",null,"local","hermes","scope",java.time.LocalDate.of(2026,11,4));prepareStoryCorrection(j,"重复的草稿",c);val a=j.getJSONArray("messages");val rows=List(a.length()){i->val o=a.getJSONObject(i);ApiMessage(o.getString("role"),o.getString("content"))};assertTrue(rows.last().content.length<=2000);assertEquals(j.getString("remoteId"),lifeRequestBody(j,rows).getString("id"))}
    @Test fun copiedRelationPointsToCopiedRole(){val a=user.copy(text="请和我结婚吧");val b=answer.copy(text="我愿意。");val relation=memory.copy(autoKind="role-relation",subjects=listOf("role"),sourceIds=listOf(a.id,b.id),autoEvidence=listOf(MemoryEvidence(a.id,a.text),MemoryEvidence(b.id,b.text)));val c=duplicateRole(source().copy(messages=listOf(a,b),memories=listOf(relation)),"副本",true,true);assertEquals(c.id,c.memories.single().subjects.single());validateMemory(c.memories.single())}
    @Test fun imageSampleHandlesVeryLargeImage(){assertEquals(16,imageSample(24000,16000,2048));assertEquals(1,imageSample(500,300,512));assertThrows(IllegalArgumentException::class.java){imageSample(-1,100,512)}}
    @Test fun ntfyUsesJsonStreamAndOriginalBasePath(){assertEquals("https://example.com/ntfy/kivotos-chat/json?since=abc",ntfyEndpoint("https://example.com/ntfy/","kivotos-chat","abc"))}
    @Test fun ntfyReadOnlyProbeDoesNotPublish(){assertEquals("https://example.com/chat/json?poll=1&since=latest",ntfyEndpoint("https://example.com","chat","latest",true))}
    @Test fun ntfyDoesNotAcceptCredentialsInAddress(){for(base in listOf("http://example.com","https://user:password@example.com","https://example.com?token=x"))assertThrows(IllegalArgumentException::class.java){ntfyEndpoint(base,"chat")}}
    @Test fun ntfyTopicCannotAlterRequestPath(){for(topic in listOf("../secret","a/b","x?token=y",""))assertThrows(IllegalArgumentException::class.java){ntfyEndpoint("https://example.com",topic)}}
    @Test fun ntfyIgnoresKeepaliveAndPreservesChineseText(){assertNull(parseNtfyMessage("{\"event\":\"keepalive\"}"));val m=parseNtfyMessage("{\"event\":\"message\",\"id\":\"n1\",\"time\":42,\"title\":\"角色消息\",\"message\":\"老师，早上好。\",\"click\":\"https://example.com/evil\"}")!!;assertEquals("老师，早上好。",m.text);assertNull(m.owner);assertEquals(42L,m.time)}
}
