package com.mrfeng.kivotoschat
import org.junit.Test
import org.junit.Assert.*
import org.json.JSONObject

class WorkbenchTest {
 private val cfg=ApiConfig(baseUrl="https://example.com/assistant/v1",apiKey="fixture-adapter-token-1234567890",model="openclaw/main")
 private fun task()=workbenchTask(Conversation(name="角色",persona="",fileAssistantEnabled=true),cfg,workbenchRequest("launch").put("app","notepad"),"打开记事本")
 private fun outcome(t:AssistantTask,state:String="requested",operation:String="launch")=JSONObject().put("schema","kivotos-workbench-v1").put("source","pc-plugin").put("action","status").put("id",workbenchTaskRecord(t).getJSONObject("request").getString("id")).put("state",state).put("operation",operation).put("code","")
 private fun rejected(block:()->Unit){try{block();fail("Invalid operation accepted")}catch(_:IllegalArgumentException){}catch(_:org.json.JSONException){}}
 @Test fun fixedSchemaRejectsShellArbitraryPathsAndAdditionalArguments(){
  validateWorkbenchRequest(workbenchRequest("launch").put("app","word"))
  for(p in listOf(workbenchRequest("launch").put("app","powershell"),workbenchRequest("launch").put("app","notepad").put("args","cmd"),workbenchRequest("focus").put("listing",java.util.UUID.randomUUID().toString()).put("window",50),JSONObject().put("action","preview-save").put("file","../secret.docx").put("destination","new.docx")))rejected{validateWorkbenchRequest(p)}
 }
 @Test fun operationSurvivesStorageRecoveryAndBackupWithOriginalId(){
  val t=task();assertEquals(t,tasksFromJson(tasksJson(listOf(t))).single())
  val recovered=recoverTask(t);assertEquals("interrupted",recovered.status);assertTrue(recovered.detail.contains("原电脑操作编号"))
  val restored=restoreCopies(listOf(Conversation(name="角色",persona="",fileAssistantEnabled=true,assistantTasks=listOf(t))),emptyMap()).single().assistantTasks.single()
  assertEquals(workbenchTaskRecord(t).toString(),workbenchTaskRecord(restored).toString())
 }
 @Test fun unconfirmedStateRemainsQueryableAndDoesNotEraseCompletedResult(){
  val t=task();assertEquals("interrupted",applyWorkbenchResult(t,outcome(t,"unknown")).status)
  val completed=applyWorkbenchResult(t,outcome(t));assertEquals("completed",completed.status)
  assertEquals(completed,applyWorkbenchResult(completed,outcome(t,"unknown")))
  assertTrue(taskDisplayResult(completed).contains("请求已发出"));assertFalse(taskDisplayResult(completed).contains("窗口已打开"))
 }
 @Test fun independentResponseMustMatchOriginalIdOperationAndSource(){
  val t=task();for(p in listOf(outcome(t).put("id",java.util.UUID.randomUUID().toString()),outcome(t).put("source","model"),outcome(t,operation="focus")))rejected{applyWorkbenchResult(t,p)}
 }
 @Test fun savedCopyRequiresHashBackupAndUnchangedOriginal(){
  val t=task().copy(input=workbenchTaskRecord(task()).put("request",workbenchRequest("save-copy").put("previewId",java.util.UUID.randomUUID().toString())).toString())
  val raw=outcome(t,"succeeded","save-copy").put("file","new.docx").put("sha256","a".repeat(64)).put("size",300).put("originalFile","old.docx").put("originalSha256","b".repeat(64)).put("originalUnchanged",true).put("backupId","1792700000000-"+java.util.UUID.randomUUID())
  val saved=applyWorkbenchResult(t,raw);assertTrue(taskDisplayResult(saved).contains("SHA256"));rejected{applyWorkbenchResult(t,JSONObject(raw.toString()).put("originalUnchanged",false))};rejected{openedWorkbenchCopy(saved)}
 }
 @Test fun reviewingSavedCopyRequiresSeparateMatchingOpenAcknowledgement(){
  val saved=java.util.UUID.randomUUID().toString();val p=workbenchRequest("open-copy").put("saved",saved)
  val t=workbenchTask(Conversation(name="角色",persona="",fileAssistantEnabled=true),cfg,p,"打开副本")
  val raw=outcome(t,"requested","open-copy").put("file","new.xlsx").put("sha256","a".repeat(64)).put("size",200).put("savedOperation",saved)
  val opened=applyWorkbenchResult(t,raw);val source=openedWorkbenchCopy(opened)
  assertEquals("new.xlsx",source.file);assertEquals("review",source.workMode);assertEquals(saved,source.sourceJob)
  rejected{openedWorkbenchCopy(opened.copy(result=JSONObject(raw.toString()).put("savedOperation",java.util.UUID.randomUUID().toString()).toString()))}
 }
}
