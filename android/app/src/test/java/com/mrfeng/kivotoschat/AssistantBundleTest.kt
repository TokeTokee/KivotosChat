package com.mrfeng.kivotoschat
import org.junit.Assert.*
import org.junit.Test
class AssistantBundleTest {
 @Test fun desktopKindPersistsAndUsesDedicatedAgent() {
  val t=AssistantTask(name="桌面",input="无参考",instruction="在当前记事本输入一行测试文字",mode="dialogue",members=emptyList(),executor="openclaw",kind="computer_desktop")
  assertEquals("openclaw/desktopwork",remoteTaskModel(t))
  assertEquals(t,tasksFromJson(tasksJson(listOf(t))).single())
  assertTrue(openClawTaskPayload(t).contains("frameId"))
  assertTrue(openClawTaskPayload(t).contains("不发送QQ/邮件"))
  assertEquals("",toolReceiptText(t))
 }
 @Test fun desktopIntentNeedsGoalAndStillRequiresTaskConfirmation() {
  assertEquals("computer_desktop",parseTaskIntent("""{"kind":"computer_desktop","goal":"在当前记事本输入测试文字","reason":""}""").kind)
  assertThrows(Exception::class.java){parseTaskIntent("""{"kind":"computer_desktop","goal":"","reason":""}""")}
  assertTrue(DESKTOP_TASK_NOTICE.contains("短时授权"))
 }
 @Test fun researchCanStartFromKeywordsOrWikiWithoutUrl() {
  assertTrue(webGoalHasSource("搜索关于本项目的资料"))
  assertTrue(webGoalHasSource("记入知识库"))
  assertTrue(webGoalHasSource("整理结构化清单"))
  assertFalse(webGoalHasSource("随便聊一下"))
  assertTrue(WEB_TASK_PROMPT.contains("不声称已执行清单"))
 }
}
