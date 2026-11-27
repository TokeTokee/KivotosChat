package com.mrfeng.kivotoschat
import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject
import org.json.JSONArray
class PythonToolLoopTest {
    @Test fun repairedArtifactUsesActualAttemptId(){assertEquals("child",workshopArtifactJob(JSONObject().put("id","parent"),JSONObject().put("jobId","child")));assertEquals("parent",workshopArtifactJob(JSONObject().put("id","parent"),JSONObject()))}
    @Test fun repairInProgressIsNotLabelledComplete(){assertFalse(workshopJobLabel("repairing").contains("已生成"));assertTrue(workshopJobLabel("repaired").contains("已生成"));assertTrue(workshopJobLabel("unknown").contains("不会自动重做"))}
    @Test fun repairAndPendingDeliveryCanBeStopped(){assertTrue(workshopCanStop(JSONObject().put("state","failed").put("displayState","repairing")));assertTrue(workshopCanStop(JSONObject().put("state","complete").put("files",JSONArray().put(JSONObject().put("delivery","pending")))));assertFalse(workshopCanStop(JSONObject().put("state","complete").put("files",JSONArray().put(JSONObject().put("delivery","sent")))))}
    @Test fun repairSettingRequiresMatchingServerCapability(){val route=JSONObject().put("id","route").put("revision",2).put("controlStatus",JSONObject().put("version",1).put("toolLoopVersion",1));val id="7cfb010e-c23c-4b98-b687-faa7728f3db5";assertTrue(qqQuickControlPayload(route,"python-repair-setting",id).getBoolean("enabled"));route.getJSONObject("controlStatus").remove("toolLoopVersion");try{qqQuickControlPayload(route,"python-repair-setting",id);fail()}catch(_:IllegalArgumentException){}}
}
