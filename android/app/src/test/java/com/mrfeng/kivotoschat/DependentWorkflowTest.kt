package com.mrfeng.kivotoschat
import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject
class DependentWorkflowTest {
    @Test fun sequentialGoalsPreserveOrder(){assertEquals(listOf("汇总为clean.csv","读取clean.csv画图"),workflowGoals("汇总为clean.csv\n\n读取clean.csv画图"))}
    @Test fun singleStepIsNotADependency(){assertThrows(IllegalArgumentException::class.java){workflowGoals("只画图")}}
    @Test fun repeatedStepIsRejected(){assertThrows(IllegalArgumentException::class.java){workflowGoals("做数据\n做数据")}}
    @Test fun tooManyStepsAreRejected(){assertThrows(IllegalArgumentException::class.java){workflowGoals((1..6).joinToString("\n"){"步骤$it"})}}
    @Test fun linksBelongToOriginalServer(){val detail="dependent-workflow:"+JSONObject().put("id","test").put("source","one");assertEquals("test",workflowLinkId(detail,"one"));assertNull(workflowLinkId(detail,"two"))}
    @Test fun malformedLinkIsIgnored(){assertNull(workflowLinkId("dependent-workflow:bad","one"));assertNull(workflowLinkId("mobile-tool:{}","one"))}
}
