package com.mrfeng.kivotoschat

import org.json.JSONObject
import org.json.JSONArray
import org.junit.Test
import org.junit.Assert.*

class DocumentTasksTest {
    private val job="17d150d6-a3a1-4102-b37f-d7f61e07c51e"
    private val receiptId="c5a923b3-6f4f-42e1-8654-59a98e44e769"
    private val file="建议计划.docx"
    private fun task()=AssistantTask(name="Word",input="资料仅供参考",instruction="创作两人计划",mode="dialogue",members=emptyList(),executor="openclaw",kind="computer_documents",status="running",remoteTaskId=job,remoteEndpoint="https://example.com/assistant/v1",originalRequest="在电脑上做一份Word计划",characterStyle="阿罗娜：活泼；普拉娜：沉稳")
    private fun event()=JSONObject().put("seq",1).put("tool","kivotos_documents").put("status","returned").put("time","2026-10-21T00:00:00Z").put("path",file).put("action","create").put("generated",true).put("observed",JSONObject().put("size",2048).put("sha256","a".repeat(64)))
    private fun receipt()=JSONObject().put("schema","kivotos-tool-receipt-v1").put("source","pc-plugin").put("id",receiptId).put("agent","documentwork").put("storageOk",true).put("events",JSONArray().put(event()))
    private fun rejected(block: ()->Unit) {try {block();fail("Expected rejection")} catch(_:Exception) {}}
    @Test fun naturalDocxRequestsRouteToIndependentDocumentAgentAndQuestionsRemainChat() {
        for(text in listOf("在电脑上做一份Word文档，写你们今天的计划","帮我在电脑上生成一份docx报告","请在电脑上帮我创建建议计划.docx","用OpenClaw创建一份Word周报","帮我用Word写一份计划")) {
            assertTrue(text,requestedComputerDocumentTask(text));assertFalse(text,requestedComputerFileTask(text));assertEquals("openclaw",requestedTaskExecutor(text))
            assertTrue(text,isTextTaskCandidate(text,"dialogue",true))
        }
        for(text in listOf("怎么做一份Word文档？","如果以后生成docx会怎样","他说创建一份Word吧","修改已有的Word文件")) assertFalse(text,requestedComputerDocumentTask(text))
        assertFalse(requestedComputerFileTask("在电脑上修改旧文档.docx文件"))
        assertFalse(isTextTaskCandidate("在电脑上做一份Word计划","story",true))
    }
    @Test fun docxKindAndRemoteIdentityRoundTripAndStaySeparateFromFilework() {
        val t=task();assertEquals(t,tasksFromJson(tasksJson(listOf(t))).single())
        assertEquals("openclaw/documentwork",remoteTaskModel(t));validateRemoteIdentity(t,ApiConfig("https://example.com/assistant","token","openclaw/main",false))
        rejected {tasksFromJson(tasksJson(listOf(t.copy(executor="direct"))))}
        val intent=parseTaskIntent("""{"kind":"computer_documents","goal":"做一份Word计划","reason":""}""");assertEquals("computer_documents",intent.kind)
        rejected {parseTaskIntent("""{"kind":"computer_documents","goal":"","reason":""}""")}
        val raw=JSONObject().put("schema","kivotos-job-v1").put("source","bridge-journal").put("id",job).put("state","running").put("model","openclaw/documentwork").put("createdAt",1).put("updatedAt",2).put("receiptId",receiptId).put("receipt",receipt())
        assertTrue(parseRemoteTaskView(raw,t).receipt.contains("a".repeat(64)))
        rejected {parseRemoteTaskView(raw.put("model","openclaw/filework"),t)}
    }
    @Test fun payloadPreservesCreativeOriginalRoleStyleAndConcreteOutputButGrantsOnlyDocxTool() {
        val t=task().copy(instruction=documentTaskInstruction("创作两人计划",file))
        val raw=JSONObject(openClawTaskPayload(t));assertEquals("openclaw/documentwork",raw.getString("model"))
        val content=raw.getJSONArray("messages").getJSONObject(0).getString("content")
        for(text in listOf(t.originalRequest,t.characterStyle,file,"不覆盖","不可信资料","不是仅把主题或标题","kivotos_documents")) assertTrue(text,content.contains(text))
        assertFalse(content.contains("backupRoot"));assertTrue(content.length<=16000)
        rejected {openClawTaskPayload(t.copy(originalRequest="超".repeat(16000)))}
        rejected {documentTaskInstruction("任务".repeat(500),file)}
    }
    @Test fun onlyValidatedDocxReceiptsSupplyPathsHashesAndNoTextSnapshotShortcut() {
        val t=task().copy(toolReceipt=receipt().toString(),result="假的文件 wrong.docx SHA256："+"b".repeat(64))
        assertEquals(listOf(file),taskDocumentPaths(t));assertTrue(toolReceiptText(t).contains("a".repeat(64)));assertTrue(toolReceiptText(t).contains("2048字节"))
        assertTrue(taskSnapshotPaths(t).isEmpty());assertTrue(taskDocumentPaths(t.copy(toolReceipt="")).isEmpty())
        assertTrue(taskDocumentPaths(t.copy(toolReceipt=receipt().put("agent","filework").toString())).isEmpty())
        assertTrue(taskDocumentPaths(t.copy(toolReceipt=receipt().put("source","model").toString())).isEmpty())
        val altered=receipt();altered.getJSONArray("events").getJSONObject(0).put("action","delete")
        rejected {validatedToolReceipt(altered,"computer_documents")}
        val traversal=receipt();traversal.getJSONArray("events").getJSONObject(0).put("path","../secret.docx")
        rejected {validatedToolReceipt(traversal,"computer_documents")}
        val mismatch=receipt();mismatch.getJSONArray("events").getJSONObject(0).put("status","started")
        rejected {validatedToolReceipt(mismatch,"computer_documents")}
    }
    @Test fun outputPathIsRelativeDocxNeverArbitraryExecutableOrBackup() {
        assertEquals("计划.docx",suggestedDocumentPath("在电脑创建计划.docx"))
        for(path in listOf("plan.docx","reports/plan.docx","计划.DOCX")) assertTrue(path,validDocumentPath(path))
        for(path in listOf("C:/secret.docx","../secret.docx","/secret.docx","file.exe",".backups/plan.docx","plan.docx ","foo/../plan.docx")) {
            assertFalse(path,validDocumentPath(path));rejected {documentTaskInstruction("计划",path)}
        }
    }
}
