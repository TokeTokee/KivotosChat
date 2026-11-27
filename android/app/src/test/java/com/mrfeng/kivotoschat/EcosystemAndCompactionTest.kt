package com.mrfeng.kivotoschat
import org.junit.Test
import org.junit.Assert.*
class EcosystemAndCompactionTest {
 @Test fun automaticSettingsDefaultOnButExplicitOptOutSurvivesRestore() {
  val fresh=Conversation(name="测试",persona="")
  val raw=conversationsToJson(listOf(fresh))
  val old=raw.getJSONObject(0)
  listOf("autoCompact","compactMemory","memoryLearning").forEach{old.remove(it)}
  val loaded=conversationsFromJson(raw).single()
  assertTrue(loaded.autoCompact && loaded.compactMemory && loaded.memoryLearning.enabled && loaded.memoryLearning.autoSave)
  val off=fresh.copy(autoCompact=false,compactMemory=false,memoryLearning=MemoryLearning(enabled=false,autoSave=false))
  assertEquals(off,conversationsFromJson(conversationsToJson(listOf(off))).single())
 }
 @Test fun memoryExcerptKeepsTheAnswerAndClosingQualification() {
  val source="老师确认安排。"+"花园里的小路石阶铺得很整齐。".repeat(25)+"约定周三在北门见面。"+"灯光逐渐暗了下来。".repeat(5)+"如果下雨需要重新商量。"
  val result=compactRecallText(source,"北门见面")
  assertTrue(result.length<source.length && result.contains("周三在北门") && result.endsWith("如果下雨需要重新商量。"))
 }
 @Test fun compressionPreservesRecentMessagesAndFullStoredHistory() {
  val rows=(0..39).map {ChatMessage(text="x".repeat(400),mine=it%2==0)}
  val c=Conversation(name="测试",persona="",messages=rows,autoCompact=true)
  val sources=automaticSources(c);assertEquals(28,sources.size)
  val next=c.copy(automaticSummary="前情摘要",summaryThroughId=sources.last().id)
  assertEquals(rows.takeLast(12),compactHistory(next));assertEquals(40,next.messages.size)
  val restored=conversationsFromJson(conversationsToJson(listOf(next))).single()
  assertEquals(next,restored);assertEquals(rows,compactHistory(next.copy(autoCompact=false)))
 }
 @Test fun missingBoundaryAndOversizedPrefixNeverDropHistory() {
  val rows=(0..39).map {ChatMessage(text="x".repeat(400),mine=true)}
  val c=Conversation(name="测试",persona="",messages=rows,autoCompact=true,automaticSummary="旧摘要",summaryThroughId="missing")
  assertEquals(rows,compactHistory(c));assertFalse(effectiveSummary(c).contains("旧摘要"))
  assertTrue(automaticSources(c.copy(messages=listOf(ChatMessage(text="x".repeat(25000),mine=true))+rows)).isEmpty())
  assertTrue(automaticSources(c.copy(autoCompact=false)).isEmpty())
 }
 @Test fun officeFormatsAndWebRouteAreKeptInBackupAndPayload() {
  for(ext in listOf("xlsx","pptx")) {assertTrue(validDocumentPath("计划.$ext"));assertFalse(validDocumentPath("../计划.$ext"))}
  assertTrue(suggestedDocumentPath("生成Excel表格").endsWith(".xlsx"));assertTrue(suggestedDocumentPath("生成PPT演示").endsWith(".pptx"))
  val t=AssistantTask(name="网页",input="无参考",instruction="读取https://example.com",mode="dialogue",members=emptyList(),executor="openclaw",kind="computer_web")
  assertEquals("openclaw/webtrial",remoteTaskModel(t));assertEquals(t,tasksFromJson(tasksJson(listOf(t))).single());assertTrue(openClawTaskPayload(t).contains("只读网页任务"));assertEquals("",toolReceiptText(t))
 }
 @Test fun librarySourcesRouteWithoutGrantingPermissions() {
  assertTrue(webGoalHasSource("列出已授权的目录"));assertTrue(webGoalHasSource("读取资料库project中的note.txt"));assertFalse(webGoalHasSource("随便聊一下"))
  val t=AssistantTask(name="读取资料库",input="无参考",instruction="读取资料库project中的note.txt",mode="dialogue",members=emptyList(),executor="openclaw",kind="computer_web")
  assertTrue(openClawTaskPayload(t).contains("kivotos_library"));assertEquals("openclaw/webtrial",remoteTaskModel(t))
 }
}
