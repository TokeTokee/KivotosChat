package com.mrfeng.kivotoschat

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue

class ChatDispatchTest {
    private fun row(id:String,owner:String="a",mode:String="dialogue",recognize:Boolean=false)=JSONObject().put("id",id).put("role",owner).put("mode",mode).put("text",id).put("recognize",recognize)
    private fun ids(rows:List<JSONObject>)=rows.map {it.getString("id")}
    @Test fun taskOnlyHoldsItsOwner(){assertEquals(listOf("b"),ids(dispatchableBatch(listOf(row("a"),row("b","b")),setOf("a"))))}
    @Test fun reviewHoldsLaterMessagesInSameOwner(){assertEquals(listOf("other"),ids(dispatchableBatch(listOf(row("review").put("review",JSONObject()),row("later"),row("other","b")),emptySet())))}
    @Test fun failedOwnerDoesNotBlockOtherConversation(){assertEquals(listOf("b"),ids(dispatchableBatch(listOf(row("a").put("dispatchError","offline"),row("b","b")),emptySet())))}
    @Test fun modeBoundaryIsPreserved(){assertEquals(listOf("one"),ids(dispatchableBatch(listOf(row("one"),row("story",mode="story")),emptySet())))}
    @Test fun recognitionNeverConcatenatesInstructions(){assertEquals(listOf("one"),ids(dispatchableBatch(listOf(row("one",recognize=true),row("two",recognize=true)),emptySet())))}
    @Test fun chatBatchStopsBeforeRecognition(){assertEquals(listOf("one","two"),ids(dispatchableBatch(listOf(row("one"),row("two"),row("task",recognize=true)),emptySet())))}
    @Test fun completelyHeldQueueDoesNotDispatch(){assertTrue(dispatchableBatch(listOf(row("one")),setOf("a")).isEmpty())}
    @Test fun committedUserMessageIsNotSubmittedAgain(){
        val c=Conversation(id="a",name="A",persona="",messages=listOf(ChatMessage(id="one",text="one",mine=true,mode="dialogue")))
        assertEquals(listOf("two"),ids(uncommittedMessages(listOf(row("one"),row("two")),listOf(c))))
        assertEquals(listOf("one"),ids(uncommittedMessages(listOf(row("one","b")),listOf(c))))
        assertEquals(listOf("one"),ids(uncommittedMessages(listOf(row("one",mode="story")),listOf(c))))
    }
    @Test fun composerKeepsCompositionAndSelectionDuringStatusRefresh(){
        val before=TextFieldValue("普拉娜",TextRange(1),TextRange(0,3))
        assertSame(before,reconcileDraft(before,"普拉娜"))
        assertEquals("",reconcileDraft(before,"").text)
        assertNull(reconcileDraft(before,"").composition)
    }
    @Test fun sourceCheckedProtocolCanEnableHermesEvenWithoutListField(){
        assertTrue(qqHermesCapability(JSONObject(),JSONObject().put("qqHermesVersion",1)))
        assertFalse(qqHermesCapability(JSONObject(),JSONObject()))
        assertFalse(qqHermesCapability(null,null))
    }
    @Test fun replyAnchorAndTaskStateSurviveSaveReload(){
        val a=Conversation(id="a",name="A",persona="",messages=listOf(ChatMessage(id="response",text="done",mine=false,replyToId="original",taskPending=true)))
        val restored=conversationsFromJson(conversationsToJson(listOf(a))).single()
        assertEquals("original",restored.messages.single().replyToId)
        assertTrue(runningConversationTask(restored))
        assertFalse(runningConversationTask(restored.copy(messages=restored.messages.map {it.copy(taskPending=false)})))
    }
    @Test fun terminalPythonStatusUnlocksOwner(){
        for(state in listOf("queued","generating","running","repairing"))assertTrue(mobileTaskRunning(JSONObject().put("state",state)))
        for(state in listOf("complete","failed","cancelled","expired","unknown"))assertFalse(mobileTaskRunning(JSONObject().put("state",state)))
    }
    @Test fun reviewIntentRoundtripPreservesFollowupTarget(){
        val original=TaskIntent("followup","query","","query_task","")
        assertEquals(original,parseTaskIntent(taskIntentJson(original).toString()))
    }
}
