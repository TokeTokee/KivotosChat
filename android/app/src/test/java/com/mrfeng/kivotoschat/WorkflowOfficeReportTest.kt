package com.mrfeng.kivotoschat
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
class WorkflowOfficeReportTest {
    private fun file(step:Int,job:String,name:String,hash:String="a".repeat(64),size:Int=12)=JSONObject()
        .put("idx",0).put("name",name).put("sha256",hash).put("size",size).put("mime","text/csv").put("jobId",job)
    @Test fun reportFilesKeepChartsOutOfPythonContinuationContract(){
        val job="12bbd7aa-294d-4d93-ad0f-5434f50b5762"
        val value=JSONObject().put("id",job).put("state","complete").put("steps",JSONArray()
            .put(JSONObject().put("jobId",job).put("state","complete").put("files",JSONArray().put(file(1,job,"chart.png")).put(file(1,job,"summary.csv")))))
        val names=reportFiles(value).map{it.file.getString("name")}
        assertTrue(names.contains("chart.png")); assertTrue(names.contains("summary.csv"))
        // PNG remains eligible for Word report, while continuation inputs on server still exclude images.
        assertEquals(job+":complete:1:"+job+":0:chart.png:"+"a".repeat(64)+":12|1:"+job+":0:summary.csv:"+"a".repeat(64)+":12", reportFingerprint(value))
    }
}
