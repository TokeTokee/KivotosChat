package com.mrfeng.kivotoschat

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class HermesWorkshopTest {
    private fun plan(goals:List<String>)=JSONObject().put("steps",JSONArray(goals.map {JSONObject().put("title","任务").put("goal",it)})).put("note","独立任务")
    private fun job(hash:String="a".repeat(64),state:String="complete",child:String="original")=JSONObject().put("id","root").put("state",state).put("files",JSONArray().put(JSONObject().put("jobId",child).put("idx",0).put("name","数据.csv").put("sha256",hash)))
    @Test fun validPlanningKeepsIndependentOriginalGoals(){val result=parseWorkshopPlan(plan(listOf("汇总CSV","绘制图表")).toString());assertEquals(listOf("汇总CSV","绘制图表"),result.steps.map {it.goal})}
    @Test fun unsupportedPlanningHasNoExecutableSteps(){assertTrue(parseWorkshopPlan(plan(emptyList()).put("note","离线环境不能联网下载视频").toString()).steps.isEmpty())}
    @Test fun missingUnsupportedReasonIsRejected(){try{parseWorkshopPlan(plan(emptyList()).put("note","").toString());fail()}catch(_:IllegalArgumentException){}}
    @Test fun overlongDuplicateAndTooManyStepsAreRejected(){
        for(raw in listOf(plan(List(6){it.toString()}),plan(listOf("repeat","repeat")),plan(listOf("x".repeat(1601)))))try{parseWorkshopPlan(raw.toString());fail()}catch(_:IllegalArgumentException){}
    }
    @Test fun invalidGoalTypeCannotBeInterpretedAsProgram(){
        val raw=JSONObject().put("steps",JSONArray().put(JSONObject().put("title","任务").put("goal",JSONObject().put("code","x"))))
        try{parseWorkshopPlan(raw.toString());fail()}catch(_:IllegalArgumentException){}
    }
    @Test fun productionRejectsChangedArtifactHashAndRepairSource(){
        assertTrue(workshopReviewVersionMatches(job(),job()))
        assertFalse(workshopReviewVersionMatches(job(),job(hash="b".repeat(64))))
        assertFalse(workshopReviewVersionMatches(job(),job(child="repair-child")))
    }
    @Test fun cancelledOrUnfinishedArtifactCannotAcceptAnOldReview(){
        for(state in listOf("queued","running","generating","cancelled","failed","unknown"))assertFalse(workshopReviewVersionMatches(job(),job(state=state)))
    }
    @Test fun textPreviewDoesNotGuessBinaryOrImageContents(){assertTrue(workshopReadableFile("结果.CSV"));assertFalse(workshopReadableFile("结果.png"));assertFalse(workshopReadableFile("结果.docx"))}
    @Test fun malformedUtf8DoesNotBecomeInventedText(){try{workshopTextBytes(byteArrayOf(0xC3.toByte(),0x28));fail()}catch(_:java.nio.charset.CharacterCodingException){}}
    @Test fun generatorStatusDistinguishesOfflineWritingAndUnknown(){
        val value=JSONObject().put("generationBackend","hermes").put("hermesGenerationState","queued").put("hermesOnline",false)
        assertTrue(workshopGenerationLabel(value).contains("尚未编写"))
        value.put("hermesGenerationState","running");assertTrue(workshopGenerationLabel(value).contains("正在编写"))
        value.put("hermesGenerationState","unknown");assertTrue(workshopGenerationLabel(value).contains("不重建"))
    }
    @Test fun workshopPendingCannotBeConsumedByAnotherPhaseOrMode(){
        val record=JSONObject().put("phase","toolPlan").put("mode","story").put("digest","original")
        assertFalse(hermesPhaseMatches(record,"reply"));assertFalse(hermesModeMatches(record,"toolPlan","dialogue"));assertFalse(hermesAuxiliarySourceMatches(record,"toolPlan","changed"))
        record.put("phase","artifactReview");assertFalse(hermesPhaseMatches(record,"toolPlan"))
    }
}
