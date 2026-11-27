package com.mrfeng.kivotoschat
import org.junit.Test
import org.junit.Assert.*
import org.json.JSONObject
import org.json.JSONArray

class RuntimeStatusTest {
    @Test fun acceptedReceiptNeverClaimsClientVisibility() {
        val text=qqSendReceiptLines(JSONObject().put("state","sent").put("sent_id","-12345")).joinToString()
        assertTrue(text.contains("-12345"));assertTrue(text.contains("不证明"));assertTrue(text.contains("避免直接重复发送"))
    }
    @Test fun multipartKeepsEachNumberAndUnknownStateVisible() {
        val row=JSONObject().put("state","unknown").put("parts",JSONArray().put(JSONObject().put("part",0).put("state","sent").put("sent_id","101")).put(JSONObject().put("part",1).put("state","unknown")))
        val lines=qqSendReceiptLines(row)
        assertEquals(2,lines.size);assertTrue(lines.first().contains("101"));assertTrue(lines.last().contains("第2段"))
        assertFalse(lines.joinToString().contains("客户端已经显示"))
    }
    @Test fun maintenanceWorkerIsNeverShownAsReadyForNewJobs() {
        val worker=JSONObject().put("kind","host").put("enabled",true).put("online",true).put("draining",true).put("ageSeconds",2)
        assertTrue(runtimeWorkerLabel(worker).contains("暂停领取"));assertFalse(runtimeWorkerLabel(worker).contains("执行器在线"))
    }
}
