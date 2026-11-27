package com.mrfeng.kivotoschat
import org.junit.Assert.*
import org.junit.Test
class PhoneLifeTest {
 @Test fun markersRemovedAndGoalSeparated(){val p=phoneLifeReply("准备送你一个小图[[make:画草莓牛奶]]",2){9};assertEquals("画草莓牛奶",p.second);assertFalse(p.first.joinToString().contains("make:"))}
 @Test fun planNeverLeaksIntoBubbles(){val p=phoneLifeReply("你好[[next]]想到个小事[[plan:{\"base\":2,\"complexity\":\"simple\"}]]",0);assertEquals(2,p.first.size);assertFalse(p.first.joinToString().contains("plan:"))}
 @Test fun excessPartsAreMergedWithoutLosingAnswer(){val p=phoneLifeReply("A[[next]]B[[next]]C[[plan:{\"base\":1}]]",0);assertEquals(1,p.first.size);assertTrue(p.first[0].contains("C"))}
 @Test fun complexityRaisesExtraWeight(){val raw="A[[next]]B[[next]]C[[plan:{\"base\":1,\"complexity\":\"complex\"}]]";assertEquals(3,phoneLifeReply(raw,2){0}.first.size);assertEquals(1,phoneLifeReply(raw,2){99}.first.size)}
 @Test fun malformedPlanKeepsNormalText(){assertTrue(phoneLifeReply("hello[[plan:bad]]",0).first.single().contains("hello"))}
 @Test fun largeExtraLimitStillBounded(){val p=phoneLifeReply((1..20).joinToString("[[next]]"),100){0};assertTrue(p.first.size<=8)}
 @Test fun multipleBubblesCountAsOneUnansweredRound(){val messages=listOf(ChatMessage(text="a",mine=false,status="proactive",detail="主动轮次:one"),ChatMessage(text="b",mine=false,status="proactive",detail="主动轮次:one"));assertEquals(1,unansweredProactive(messages))}
 @Test fun explicitUserReplyClearsRounds(){assertEquals(0,unansweredProactive(listOf(ChatMessage(text="a",mine=false,status="proactive"),ChatMessage(text="ok",mine=true))))}
 @Test fun pythonPermissionIsExplicit(){assertFalse(phoneLifeGuidance("python",2,false).contains("[[make:"));assertTrue(phoneLifeGuidance("python",2,true).contains("[[make:"))}
 @Test fun invalidEventConfigurationRejected(){assertThrows(IllegalArgumentException::class.java){validateOutreach(OutreachSettings(extraParts=8))}}
 @Test fun executionErrorsDescribeActualStage(){assertTrue(workshopIssueSummary("runtime-startup-timeout").contains("准备"));assertTrue(workshopIssueSummary("program-execution-timeout").contains("75秒"))}
 @Test fun normalChatUsesTheTurnTargetWithoutProactiveToolControl(){val guidance=messageBurstGuidance(2);assertTrue(guidance.contains("2 条"));assertTrue(guidance.contains("[[next]]"));assertFalse(guidance.contains("[[make:"));assertFalse(guidance.contains("[[plan:"))}
 @Test fun cloudLifeRequiresVersionBeforeAnyRoleUpload()=kotlinx.coroutines.runBlocking {
  val paths=mutableListOf<String>();val c=Conversation(id="role",name="角色",persona="设定")
  try{cloudRoleExchange(ApiConfig(),c,OutreachSettings(lifeEvents=true),true,listOf(c),transport={_,path,_,_->paths+=path;org.json.JSONObject()});fail("unsupported server accepted")}catch(_:IllegalArgumentException){}
  assertEquals(listOf("/cloud/status"),paths)
 }
}
