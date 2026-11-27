package com.mrfeng.kivotoschat
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SharedPrefsWireTest {
    @Test fun desktopPolicyUsesNativeLaneAndPreservesMinutePrecision(){
        val v=JSONObject().put("min",8).put("max",22).put("start",9).put("end",18).put("limit",7).put("lane","ai")
        val local=OnlineOutreachSettings(startMinute=15,focus="约定")
        val applied=local.withSharedPolicy(v)
        validateOnlineOutreach(applied)
        assertEquals("auto",applied.targetMode);assertEquals(15,applied.startMinute);assertEquals("约定",applied.focus)
        assertEquals(7,applied.dailyLimit)
        val evening=local.withSharedPolicy(v.put("startMinute",40).put("endMinute",5).put("focus","咖啡"))
        assertEquals(40,evening.startMinute);assertEquals(5,evening.endMinute);assertEquals("咖啡",evening.focus)
    }
    @Test fun resetClearsDerivedContextWhilePreservingRoleAndLearningPreference(){
        val room=Conversation(id="test",name="角色",persona="设定",automaticSummary="旧摘要",contextSummary="旧上下文",
            memoryLearning=MemoryLearning(enabled=false,dialogueThrough="old"))
        val clean=room.withResetContext(80)
        assertEquals("",clean.automaticSummary);assertEquals("",clean.contextSummary);assertEquals("",clean.memoryLearning.dialogueThrough)
        assertFalse(clean.memoryLearning.enabled);assertEquals("设定",clean.persona);assertEquals(80L,clean.contextResetAt)
    }
}
