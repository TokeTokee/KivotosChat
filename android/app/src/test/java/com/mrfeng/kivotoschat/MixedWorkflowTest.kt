package com.mrfeng.kivotoschat

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class MixedWorkflowTest {
    @Test fun explicitCommandsOpenPreviewWithoutSwallowingOrdinaryChat() {
        assertEquals("", mixedWorkflowCommand("/混合流程"))
        assertEquals(mixedWorkflowTemplate, mixedWorkflowCommand("安排混合流程：\n$mixedWorkflowTemplate"))
        assertNull(mixedWorkflowCommand("聊聊混合流程怎么设计"))
        assertNull(mixedWorkflowCommand("/流程"))
    }

    @Test fun checksOriginalInputsAndPriorStepReferences() {
        assertEquals(5, mixedWorkflowGoals(mixedWorkflowTemplate, emptySet()).size)
        val read = "研读 资料:raw.csv -> notes.txt\nWord 1:notes.txt -> report.docx"
        assertEquals(2, mixedWorkflowGoals(read, setOf("raw.csv")).size)
        assertTrue(runCatching { mixedWorkflowGoals(read, emptySet()) }.isFailure)
        assertTrue(runCatching { mixedWorkflowGoals(read.replace("1:notes", "2:notes"), setOf("raw.csv")) }.isFailure)
    }

    @Test fun displaysVerifiedSourcesAndKeepsLegacyResultsReadable() {
        val step = JSONObject("""{"kind":"word","sources":[{"step":1,"name":"data.csv","hash":"abcdef123456789"}]}""")
        assertEquals(listOf("第 1 步 · data.csv · SHA256 abcdef123456"), mixedWorkflowSourceLines(step))
        assertEquals("Word · 服务器", mixedWorkflowToolLabel(step.optString("kind")))
        assertTrue(mixedWorkflowSourceLines(JSONObject()).isEmpty())
    }
}
