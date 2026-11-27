package com.mrfeng.kivotoschat

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.json.JSONObject

// Owner and mode are captured at enqueue time; navigation never retargets a request.
internal fun dispatchableBatch(rows:List<JSONObject>,heldOwners:Set<String>):List<JSONObject> {
    val held=heldOwners+rows.filter {it.has("review") || it.optString("dispatchError").isNotBlank()}.map {it.getString("role")}
    val start=rows.indexOfFirst {it.optString("role") !in held}
    if(start<0)return emptyList()
    val batch=nextMessageBatch(rows.drop(start))
    // Keep explicit replies and task recognition tied to their individual input messages.
    fun individual(row: JSONObject) = row.optBoolean("recognize") || row.optString("quoteId").isNotBlank()
    return if (individual(batch.first())) batch.take(1) else batch.takeWhile { !individual(it) }
}
internal fun replyHandoffPending(rows: List<JSONObject>, owner: String, replacement: String): Boolean =
    rows.any { it.optString("role") == owner && it.optString("id") == replacement } &&
        rows.none { it.optString("role") == owner && (it.has("review") || it.optString("dispatchError").isNotBlank()) }

internal fun taskIntentJson(intent:TaskIntent)=JSONObject().put("kind",intent.kind).put("goal",intent.goal).put("reason",intent.reason).apply {
    if(intent.kind=="staged_workflow"){validateStagedWorkflow(intent);put("title",intent.workflowTitle);put("steps",chatWorkflowStepsJson(intent.workflowSteps));put("pythonGoals",org.json.JSONArray(intent.pythonGoals))}
    if(intent.kind=="workflow"){validateChatWorkflow(intent.workflowTitle,intent.workflowSteps);put("title",intent.workflowTitle);put("steps",chatWorkflowStepsJson(intent.workflowSteps))}
    if(intent.kind=="python_workflow"){validatePythonWorkflow(intent);put("title",intent.workflowTitle);put("steps",chatWorkflowStepsJson(intent.workflowSteps))}
    if(intent.kind=="followup"){put("followupAction",intent.followupAction);put("taskId",intent.taskId)}
}
internal fun reconcileDraft(editor:TextFieldValue,draft:String):TextFieldValue = when {
    editor.text==draft -> editor // Keep selection AND the IME's composing range on status updates.
    draft.isEmpty() -> TextFieldValue("")
    else -> TextFieldValue(draft,TextRange(draft.length))
}
internal fun qqHermesCapability(state:JSONObject?,protocol:JSONObject?):Boolean =
    maxOf(state?.optInt("qqHermesVersion",0) ?: 0,protocol?.optInt("qqHermesVersion",0) ?: 0)>=1
internal fun runningConversationTask(c:Conversation?)=c!=null && (c.assistantTasks.any {it.status=="running"} || c.messages.any {it.taskPending})
internal fun mobileTaskRunning(job:JSONObject?)=job?.optString("displayState",job.optString("state")) in setOf("queued","generating","running","repairing")
internal fun uncommittedMessages(rows:List<JSONObject>,conversations:List<Conversation>):List<JSONObject> = rows.filterNot {row->
    conversations.firstOrNull {it.id==row.optString("role")}?.messages?.any {it.mine&&it.id==row.optString("id")&&it.mode==row.optString("mode")}==true
}
