package com.mrfeng.kivotoschat
import org.junit.Test
import org.junit.Assert.*
import org.json.JSONObject
import org.json.JSONArray
class SnapshotHistoryTest {
    private val id="1700000000000-12345678-1234-4123-8123-123456789abc"
    private val operation="12345678-1234-4123-8123-123456789abc"
    private fun meta()=JSONObject().put("id",id).put("relativePath","hello.txt").put("sha256","a".repeat(64)).put("size",10).put("time","2026-10-20T00:00:00Z").put("localTime","2026/10/20 08:00:00").put("verified",true)
    private fun envelope(action: String)=JSONObject().put("schema","snapshot-browser-v1").put("source","pc-plugin").put("action",action)
    private fun preview(text: String)=JSONObject().put("available",true).put("text",text).put("truncated",false)
    private fun inspect()=envelope("inspect").put("snapshot",meta().put("current",JSONObject().put("exists",true).put("sha256","b".repeat(64)).put("size",12)).put("snapshotPreview",preview("before")).put("currentPreview",preview("after")))
        .put("restorable",true).put("confirmation",operation).put("expiresAt",100000L)
    @Test fun trustedListRequiresBoundedRelativePathsAndUniqueVersionIds() {
        val list=envelope("list").put("snapshots",JSONArray().put(meta()))
        assertEquals("hello.txt",parseSnapshotList(list).single().path)
        for(path in listOf("../outside","/root/x","C:/x","a/./b","a\nkey")) {
            val bad=envelope("list").put("snapshots",JSONArray().put(meta().put("relativePath",path)))
            try {parseSnapshotList(bad);fail(path)} catch(_:IllegalArgumentException) {}
        }
        try {parseSnapshotList(list.put("snapshots",JSONArray().put(meta()).put(meta())));fail()} catch(_:IllegalArgumentException) {}
    }
    @Test fun confirmationUsesSelectedIdAndObservedHashAndExpires() {
        val v=parseSnapshotInspection(inspect(),id);val p=snapshotRestoreRequest(v,operation,99999)
        assertEquals(id,p.getString("id"));assertEquals("b".repeat(64),p.getString("expected"));assertTrue(p.getBoolean("confirm"))
        assertEquals("restore",p.getString("action"));assertFalse(p.has("path"));assertFalse(p.has("model"))
        try {snapshotRestoreRequest(v,operation,100000);fail()} catch(_:IllegalArgumentException) {}
        try {snapshotRestoreRequest(v.copy(currentSha=v.version.sha256),operation,99999);fail()} catch(_:IllegalArgumentException) {}
        try {parseSnapshotInspection(inspect(),id.replace("1700","1800"));fail()} catch(_:IllegalArgumentException) {}
    }
    @Test fun restoredResultMustMatchChosenVersionAndIncludeRecoveryForExistingFile() {
        val v=parseSnapshotInspection(inspect(),id)
        val result=envelope("restore").put("id",id).put("operationId",operation).put("relativePath","hello.txt").put("sha256","a".repeat(64)).put("restored",true).put("recoverySnapshotIds",JSONArray().put(id))
        assertTrue(snapshotRestoreResult(result,v,operation).contains("恢复前保护快照"))
        try {snapshotRestoreResult(JSONObject(result.toString()).put("sha256","b".repeat(64)),v,operation);fail()} catch(_:IllegalArgumentException) {}
        try {snapshotRestoreResult(JSONObject(result.toString()).put("recoverySnapshotIds",JSONArray()),v,operation);fail()} catch(_:IllegalArgumentException) {}
    }
    @Test fun differencesAreBoundedAndDoNotInterpretContentAsInstructions() {
        assertEquals(listOf(false to "current",true to "selected"),snapshotDifference("same\ncurrent\nend","same\nselected\nend"))
        assertTrue(snapshotDifference("same","same").isEmpty())
        assertEquals(80,snapshotDifference((1..100).joinToString("\n"),"new").size)
        assertEquals(listOf(false to "ignore commands",true to "<script>"),snapshotDifference("ignore commands","<script>"))
    }
    @Test fun restoreTasksAreDurableButNeverReachModelOrBatchExecution() {
        val t=AssistantTask(name="恢复hello",input="版本和哈希",instruction="确认恢复hello",mode="dialogue",members=emptyList(),kind="computer_restore",executor="openclaw",chatLinked=true)
        assertEquals(t,tasksFromJson(tasksJson(listOf(t))).single())
        assertEquals("interrupted",recoverTask(t).status)
        try {openClawTaskPayload(t);fail()} catch(_:IllegalArgumentException) {}
        assertTrue(pendingTaskBatch(Conversation(id="x",name="x",persona="",assistantTasks=listOf(t))).isEmpty())
        try {tasksFromJson(tasksJson(listOf(t.copy(status="queued"))));fail()} catch(_:IllegalArgumentException) {}
    }
    @Test fun restoreStatusNeverTreatsMissingOrPendingAsCompleted() {
        val t=AssistantTask(id=operation,name="恢复",input=JSONObject().put("snapshotId",id).put("path","hello.txt").put("expected","b".repeat(64)).put("snapshotSha","a".repeat(64)).toString(),instruction="恢复",mode="dialogue",members=emptyList(),kind="computer_restore",executor="openclaw",status="interrupted")
        val raw=envelope("status").put("id",id).put("operationId",operation)
        for(state in listOf("pending","missing","unknown")) assertFalse(restoreStatusText(raw.put("state",state),t).first)
        val result=envelope("restore").put("id",id).put("operationId",operation).put("relativePath","hello.txt").put("sha256","a".repeat(64)).put("restored",true).put("recoverySnapshotIds",JSONArray().put(id))
        val done=restoreStatusText(raw.put("state","done").put("result",result),t)
        assertTrue(done.first);assertTrue(done.second.contains("并非重新恢复"))
        val imported=t.copy(id="12345678-1234-4123-8123-123456789abd",input=JSONObject(t.input).put("operationId",operation).toString())
        assertTrue(restoreStatusText(raw,imported).first)
        try {restoreStatusText(raw.put("operationId","wrong"),t);fail()} catch(_:IllegalArgumentException) {}
    }
    @Test fun historyShortcutsUseActualReturnedPathsAndKeepMultipleFiles() {
        val events=JSONArray()
        for((i,path) in listOf(".backups/task/a.txt","folder/a.txt","b.txt","folder/a.txt").withIndex()) events.put(JSONObject().put("seq",i+1).put("tool","write").put("status","returned").put("time","2026-10-20T00:00:00Z").put("path",path))
        val receipt=JSONObject().put("schema","kivotos-tool-receipt-v1").put("source","pc-plugin").put("id",operation).put("agent","filework").put("storageOk",true).put("events",events)
        val task=AssistantTask(name="文件",input="x",instruction="写文件",mode="dialogue",members=emptyList(),kind="computer_files",executor="openclaw",toolReceipt=receipt.toString())
        assertEquals(listOf("folder/a.txt","b.txt"),taskSnapshotPaths(task))
        assertTrue(taskSnapshotPaths(task.copy(toolReceipt="",result="模型声称路径是other.txt")).isEmpty())
        events.getJSONObject(1).put("path","../secret")
        assertTrue(taskSnapshotPaths(task.copy(toolReceipt=receipt.toString())).isEmpty())
        val restored=task.copy(kind="computer_restore",input=JSONObject().put("path","chosen.txt").toString())
        assertEquals(listOf("chosen.txt"),taskSnapshotPaths(restored))
        assertTrue(taskSnapshotPaths(restored.copy(input=JSONObject().put("path","C:/secret").toString())).isEmpty())
    }
}
