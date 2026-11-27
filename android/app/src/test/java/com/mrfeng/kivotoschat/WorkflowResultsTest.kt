package com.mrfeng.kivotoschat
import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
class WorkflowResultsTest {
    private val root="12bbd7aa-294d-4d93-ad0f-5434f50b5762"
    private val repaired="af3fa532-83cd-44ae-b96b-95bf62a17edf"
    private fun file(name:String="结果.csv")=JSONObject().put("name",name).put("idx",0).put("size",12).put("sha256","a".repeat(64)).put("mime","text/csv")
    private fun value(files:JSONArray=JSONArray().put(file()))=JSONObject().put("id",root).put("state","complete").put("steps",JSONArray().put(JSONObject().put("jobId",root).put("goal","汇总数据").put("state","complete").put("files",files)))
    @Test fun resultUsesActualFileMetadata(){val f=workflowFiles(value()).single();assertEquals(1,f.step);assertEquals(root,f.jobId);assertEquals("结果.csv",f.file.getString("name"))}
    @Test fun repairedFileUsesActualAttempt(){val f=workflowFiles(value(JSONArray().put(file().put("jobId",repaired)))).single();assertEquals(repaired,f.jobId)}
    @Test fun noFilesDoesNotClaimSaved(){val text=workflowMessage(value(JSONArray()));assertTrue(text.contains("暂未取得可用产物清单"));assertFalse(text.contains("已保存"))}
    @Test fun chatSummaryShowsNameCountAndSaveEntry(){val text=workflowMessage(value());assertTrue(text.contains("结果.csv"));assertTrue(text.contains("已生成1份文件"));assertTrue(text.contains("查看流程产物"));assertTrue(text.contains("尚需选择位置保存"))}
    @Test fun wrongHashOrPathIsRejected(){assertThrows(IllegalArgumentException::class.java){workflowFiles(value(JSONArray().put(file("../bad.csv"))))};assertThrows(IllegalArgumentException::class.java){workflowFiles(value(JSONArray().put(file().put("sha256","bad"))))}}
    @Test fun sameNamesFromDifferentStepsRemainSeparate(){val v=value();v.getJSONArray("steps").put(JSONObject().put("jobId",repaired).put("goal","第二步").put("state","complete").put("files",JSONArray().put(file())));assertEquals(listOf(root,repaired),workflowFiles(v).map{it.jobId});assertEquals(listOf(1,2),workflowFiles(v).map{it.step})}

    @Test fun progressFollowsCurrentStepAndCountsRepairedOutput(){
        val flow=value().put("state","running")
        val steps=flow.getJSONArray("steps")
        steps.getJSONObject(0).put("state","repaired")
        steps.put(JSONObject().put("state","generating")).put(JSONObject().put("state","pending"))
        val progress=workflowProgress(flow)
        assertTrue(progress.running)
        assertEquals(1,progress.completed)
        assertEquals(3,progress.total)
        assertEquals(1,progress.fileCount)
        assertEquals("第 2 步 · 正在编写临时程序",progress.current)
        flow.put("state","blocked")
        steps.getJSONObject(1).put("state","failed")
        val blocked=workflowProgress(flow)
        assertFalse(blocked.running)
        assertEquals("停在当前步骤",blocked.label)
        assertEquals("第 2 步 · 未完成，查看错误",blocked.current)
    }

    @Test fun finishedProgressDistinguishesAvailableFilesFromMissingFiles(){
        val finished=workflowProgress(value())
        assertFalse(finished.running)
        assertEquals("流程已完成",finished.label)
        assertEquals(1,finished.fileCount)
        assertEquals("步骤已完成 · 暂无可用文件",workflowProgress(value(JSONArray())).label)
    }

    @Test fun outcomesFindOldWorkflowByOriginalNumberOnItsOwnServer(){
        val detail="dependent-workflow:"+JSONObject().put("id",root).put("source","original")
        val message=ChatMessage(text="旧回执 · 正在编写",mine=false,detail=detail)
        val conversation=Conversation(name="会话",persona="",messages=listOf(message))
        val rows=conversationOutcomes(conversation,emptyList(),"original"){workflowProgress(value())}
        val result=filteredOutcomes(rows,"流程",root.take(8),false).single()
        assertEquals(root,result.id)
        assertEquals("流程已完成",result.state)
        assertFalse(result.active)
        assertTrue(conversationOutcomes(conversation,emptyList(),"other").isEmpty())
    }
}
