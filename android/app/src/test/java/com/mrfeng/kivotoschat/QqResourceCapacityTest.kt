package com.mrfeng.kivotoschat
import org.junit.Test
import org.junit.Assert.*
import org.json.JSONObject

class QqResourceCapacityTest{
    private val defaults=mapOf("historyStored" to 100,"historyTurns" to 30,"historyChars" to 32000,"messageChars" to 12000,"mergeChars" to 32000,"memoryEntries" to 1000,"stickerEntries" to 256,"stickerRouteMB" to 128,"stickerGlobalMB" to 512)
    private fun state()=JSONObject().put("qqCapacityVersion",1).put("revision",7).put("values",JSONObject(defaults)).put("ranges",JSONObject().apply{defaults.keys.forEach{put(it,JSONObject().put("min",1).put("max",1000000))}})
    private fun edits()=defaults.mapValues{it.value.toString()}
    @Test fun saveCarriesServerRevisionAndEveryActualValue(){val body=qqCapacitySave(state(),edits());assertEquals("capacity-save",body.getString("action"));assertEquals(7,body.getInt("revision"));assertEquals(9,body.getJSONObject("values").length());assertEquals(1000,body.getJSONObject("values").getInt("memoryEntries"));assertFalse(body.has("route"))}
    @Test fun unsupportedServerCannotBeWritten(){assertThrows(Exception::class.java){qqCapacitySave(state().put("qqCapacityVersion",0),edits())}}
    @Test fun missingOrUnknownFieldsAreNotSilentlySaved(){assertThrows(Exception::class.java){qqCapacitySave(state(),edits()-"historyChars")};assertThrows(Exception::class.java){qqCapacitySave(state(),edits()+mapOf("unknown" to "1"))}}
    @Test fun invalidAndOverflowNumbersAreRejected(){for(value in listOf("", "-1","abc","999999999999","1000001"))assertThrows(Exception::class.java){qqCapacitySave(state(),edits()+mapOf("historyChars" to value))}}
    @Test fun serverRangeControlsValidation(){val s=state();s.getJSONObject("ranges").getJSONObject("memoryEntries").put("max",500);assertThrows(Exception::class.java){qqCapacitySave(s,edits())}}
    @Test fun crossFieldConstraintsPreventContradictoryPolicies(){for(changes in listOf(mapOf("historyStored" to "10"),mapOf("mergeChars" to "3000"),mapOf("stickerGlobalMB" to "16")))assertThrows(Exception::class.java){qqCapacitySave(state(),edits()+changes)}}
}
