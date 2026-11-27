package com.mrfeng.kivotoschat
import org.json.JSONObject
import org.junit.Test
import org.junit.Assert.*

class WorkshopPresentationTest {
    private fun job(state:String)=JSONObject().put("id","75deecb6-example").put("title","草莓牛奶盒").put("state",state)
    @Test fun knownPythonFailuresHaveShortUsefulLabels() {
        assertTrue(workshopIssueSummary("Traceback\nOSError: cannot open resource").contains("字体"))
        assertTrue(workshopIssueSummary("ModuleNotFoundError: No module named numpy").contains("没有的库"))
        assertTrue(workshopIssueSummary("Traceback\nNameError: x is not defined").contains("未定义"))
        assertFalse(workshopIssueSummary("Traceback\nSyntaxError: invalid syntax").contains("Traceback"))
    }
    @Test fun unknownErrorStillHasActualSummaryAndIsBounded() {
        assertEquals("ValueError: bad color",workshopIssueSummary("Traceback\n  File /lib/runtime\nValueError: bad color"))
        assertTrue(workshopIssueSummary("x".repeat(500)).length<=220)
    }
    @Test fun filteringFindsOriginalIdsAndRepairDisplayState() {
        assertTrue(workshopTaskMatches(job("failed"),"需查看","75deecb6"))
        assertFalse(workshopTaskMatches(job("running"),"已完成",""))
        assertTrue(workshopTaskMatches(job("failed").put("displayState","repaired"),"已完成","牛奶"))
        assertEquals("需查看",workshopTaskBucket(job("unknown")))
    }
    @Test fun onlyExplicitTerminalStatesCanPrepareANewTitle() {
        listOf("running","unknown","generating","repairing","queued").forEach{assertNull(workshopDraftFromTitle(job(it)))}
        listOf("failed","expired","cancelled","complete").forEach{assertEquals("草莓牛奶盒",workshopDraftFromTitle(job(it)))}
    }
    @Test fun chatReceiptIsShortAndRetainsOriginalTaskIdentity() {
        val value=job("failed").put("error","Traceback\n"+"runtime line\n".repeat(150)+"OSError: cannot open resource")
        val text=mobileJobMessage(value)
        assertTrue(text.contains("75deecb6"));assertTrue(text.contains("字体"));assertFalse(text.contains("Traceback"));assertTrue(text.length<400)
        assertTrue(value.getString("error").contains("Traceback"))
    }
}
