package com.mrfeng.kivotoschat
import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
class WorkshopContinuationTest {
    private fun row(n:String,t:String)=JSONObject().put("name",n).put("text",t)
    private fun data()=JSONObject().put("inputs",JSONArray().put(row("data.csv","x,y\n1,2"))).put("artifacts",JSONArray().put(row("result.csv","x,y\n3,4")))
    @Test fun originalInputsAreCarriedWithoutOutputsByDefault(){assertEquals(listOf("data.csv" to "x,y\n1,2"),continuationInputs(data(),true,emptySet()))}
    @Test fun outputNeedsExplicitSelection(){assertEquals(listOf("result.csv" to "x,y\n3,4"),continuationInputs(data(),false,setOf(0)))}
    @Test fun canSelectBoth(){assertEquals(2,continuationInputs(data(),true,setOf(0)).size)}
    @Test fun invalidArtifactIndexIsRejected(){assertThrows(IllegalArgumentException::class.java){continuationInputs(data(),false,setOf(9))}}
    @Test fun duplicateNameIsNotSilentlyOverwritten(){val d=data().put("artifacts",JSONArray().put(row("data.csv","different")));assertThrows(IllegalArgumentException::class.java){continuationInputs(d,true,setOf(0))}}
    @Test fun totalLimitIsEnforced(){val d=data().put("inputs",JSONArray().put(row("data.txt","x".repeat(6001))));assertThrows(IllegalArgumentException::class.java){continuationInputs(d,true,emptySet())}}
    @Test fun emptyInputsCanStillPrepareGoal(){assertTrue(continuationInputs(JSONObject(),true,emptySet()).isEmpty())}
}
