package com.mrfeng.kivotoschat
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
class QqHermesToolsTest {
    @Test fun missingVersionDoesNotAdvertiseNewTools(){assertTrue(qqHermesToolsLabel(JSONObject()).contains("未确认"))}
    @Test fun oldTextVersionDoesNotImplyProgramSupport(){assertTrue(qqHermesToolsLabel(JSONObject().put("hermesStatus",JSONObject().put("linkVersion",2))).contains("未确认"))}
    @Test fun confirmedToolsDescribeActualExecutionBoundary(){val text=qqHermesToolsLabel(JSONObject().put("hermesStatus",JSONObject().put("toolsVersion",1)));assertTrue(text.contains("隔离执行器"));assertTrue(text.contains("云端识图"))}
    @Test fun oldRecordsHaveNoInventedProgramTask(){assertTrue(qqHermesToolRecordLines(JSONObject()).isEmpty())}
    @Test fun ungrantedProgramIsNotDescribedAsAuthorized(){val text=qqHermesToolRecordLines(JSONObject().put("toolChoiceWithReply",true).put("programAllowed",false)).single();assertTrue(text.contains("不允许"))}
    @Test fun generationAndExecutionAreDistinct(){val lines=qqHermesToolRecordLines(JSONObject().put("toolChoiceWithReply",true).put("programAllowed",true).put("toolTaskId","12345678-long"));assertEquals(2,lines.size);assertTrue(lines[1].contains("两个阶段"));assertTrue(lines[1].contains("12345678"))}
}
