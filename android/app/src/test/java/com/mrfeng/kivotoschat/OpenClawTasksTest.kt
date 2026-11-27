package com.mrfeng.kivotoschat
import org.junit.Test
import org.junit.Assert.*
import org.json.JSONObject

class OpenClawTasksTest {
    private fun task()=AssistantTask(name="测试",input="参考资料",instruction="整理",mode="dialogue",members=emptyList(),kind="text",executor="openclaw",status="queued",attempts=0)
    @Test fun fileTasksAreExplicitAndUseIsolatedAgent() {
        val files=task().copy(kind="computer_files")
        assertEquals(files,tasksFromJson(tasksJson(listOf(files))).single())
        assertEquals("openclaw/filework",JSONObject(openClawTaskPayload(files)).getString("model"))
        assertEquals("openclaw/main",JSONObject(openClawTaskPayload(task())).getString("model"))
        assertTrue(pendingTaskBatch(Conversation(id="c",name="助手",persona="",assistantTasks=listOf(files))).isEmpty())
        assertEquals("interrupted",recoverTask(files.copy(status="running",attempts=1)).status)
        try {tasksFromJson(tasksJson(listOf(files.copy(executor="direct"))));fail()} catch(_:IllegalArgumentException) {}
    }
    @Test fun fileReportsRequireBackupForReportedSuccessfulModification() {
        fun report(path: String="hello.txt",backup: String=".backups/task/hello.txt",status: String="success") = JSONObject().put("schema","file-result-v1").put("summary","结果")
            .put("files",org.json.JSONArray().put(JSONObject().put("path",path).put("action","modify").put("status",status).put("backup",backup).put("detail","已读取核对"))).toString()
        assertEquals(".backups/task/hello.txt",computerFileResult(report())!!.files.single().backup)
        assertNull(computerFileResult(report(backup="")))
        assertNotNull(computerFileResult(report(backup="",status="failed")))
        for(path in listOf("../outside.txt","/root/a","C:/a","a\\b","a//b","a/../b")) assertNull(computerFileResult(report(path=path)))
        assertNull(computerFileResult(report(backup="outside.txt")))
        assertNull(computerFileResult("旧版普通回复"))
    }
    @Test fun filePayloadRequestsUniqueBackupWithoutAffectingTextTasks() {
        val file=task().copy(kind="computer_files")
        fun content(t: AssistantTask)=JSONObject(openClawTaskPayload(t)).getJSONArray("messages").getJSONObject(0).getString("content")
        val first=content(file);val second=content(file)
        assertTrue(first.contains("backupRoot"));assertTrue(first.contains("备份失败必须停止修改"))
        assertNotEquals(first,second)
        assertFalse(content(task()).contains("backupRoot"))
    }
    @Test fun executorPersistsAndLegacyDefaultsToDirect() {
        val rows=tasksJson(listOf(task()))
        assertEquals(task().executor,tasksFromJson(rows).single().executor)
        rows.getJSONObject(0).remove("executor")
        assertEquals("direct",tasksFromJson(rows).single().executor)
    }
    @Test fun remoteTasksNeverJoinBatchOrRecoverAsQueued() {
        val remote=task()
        val normal=remote.copy(id="other",executor="direct")
        val c=Conversation(id="c",name="助手",persona="",fileAssistantEnabled=true,assistantTasks=listOf(remote,normal))
        assertEquals(listOf(normal),pendingTaskBatch(c))
        try {validateBatchTask(c,remote);fail()} catch(_:IllegalArgumentException) {}
        val recovered=recoverTask(remote.copy(status="running",attempts=1))
        assertEquals("interrupted",recovered.status)
        assertTrue(recovered.detail.contains("可能仍在运行"))
    }
    @Test fun payloadHasOnlySupportedFieldsAndNoCharacterMetadata() {
        val p=JSONObject(openClawTaskPayload(task()))
        assertEquals(setOf("model","stream","messages"),p.keys().asSequence().toSet())
        assertEquals("openclaw/main",p.getString("model"))
        assertFalse(p.getBoolean("stream"))
        assertEquals(1,p.getJSONArray("messages").length())
        assertEquals("user",p.getJSONArray("messages").getJSONObject(0).getString("role"))
    }
    @Test fun oversizedInputsAndWrongBackendRejected() {
        for(t in listOf(task().copy(input="x".repeat(12001)),task().copy(executor="direct"),task().copy(kind="search"))) {
            try {openClawTaskPayload(t);fail()} catch(_:IllegalArgumentException) {}
        }
    }
    @Test fun partialResultsNotAcceptedAsSuccess() {
        val complete="""{"choices":[{"finish_reason":"stop","message":{"content":"完成"}}]}"""
        assertEquals("完成",parseOpenClawTaskResult(complete))
        for(raw in listOf(complete.replace("stop","length"),complete.replace("完成",""))) {
            try {parseOpenClawTaskResult(raw);fail()} catch(_:IllegalArgumentException) {}
        }
    }
    @Test fun configurationRejectsControlCharactersAndOtherAgents() {
        val good=ApiConfig("https://example.com/assistant","abc123","openclaw/main",false)
        validateOpenClawTaskConfig(good)
        for(c in listOf(good.copy(apiKey="abc\u001b123"),good.copy(model="openclaw/other"),good.copy(baseUrl="http://example.com"))) {
            try {validateOpenClawTaskConfig(c);fail()} catch(_:IllegalArgumentException) {}
        }
    }
}
