package com.mrfeng.kivotoschat

import org.json.JSONObject
import java.util.UUID

internal const val STAGED_WORKFLOW_PROMPT="两阶段方案补充：若用户先要求Python计算/绘图，再要求电脑Word/文件处理，可以返回kind=staged_workflow，字段只能是kind,goal,reason,title,pythonGoals,steps。pythonGoals是2至5项非空字符串，制作阶段应输出真实UTF8 CSV/JSON/TXT交接数据和所需PNG；steps是2至6个既有电脑步骤(title/goal/kind/output)。仅支持先Python后电脑，同样需要预览与确认；不把步骤当授权。不支持倒序或任意交错。电脑阶段只接收已核验文本，不能读取或嵌入PNG；制作流程会保留原图与现有带图Word汇总报告。如用户明确要电脑嵌图或不能忠实满足原目标，返回clarify，不改变要求或虚构能力。阶段完成状态只能依据原任务记录。"

internal fun validateStagedWorkflow(intent:TaskIntent){
    require(intent.kind=="staged_workflow"&&intent.goal.trim().length in 1..1000&&intent.reason.length<=200)
    require(intent.pythonGoals.size in 2..5 && intent.pythonGoals.all{it.trim().length in 1..1400&&!it.contains('\u0000')}){"制作阶段需要2至5步，每步最多1400字。"}
    require(intent.pythonGoals.distinct().size==intent.pythonGoals.size)
    require(intent.workflowSteps.none{it.kind=="python"})
    validateChatWorkflow(intent.workflowTitle,intent.workflowSteps)
    val serialized=JSONObject().put("kind",intent.kind).put("goal",intent.goal).put("reason",intent.reason).put("title",intent.workflowTitle).put("pythonGoals",org.json.JSONArray(intent.pythonGoals)).put("steps",chatWorkflowStepsJson(intent.workflowSteps))
    require(serialized.toString().length<=6000){"两阶段方案超过6000字，请精简步骤；不会截断保存。"}
}
internal fun parseStagedWorkflow(data:JSONObject,goal:String,reason:String):TaskIntent{
    require(data.keys().asSequence().toSet()==setOf("kind","goal","reason","title","pythonGoals","steps"))
    val python=data.getJSONArray("pythonGoals");require(python.length() in 2..5)
    val computer=JSONObject(data.toString()).apply{remove("pythonGoals");put("kind","workflow")}
    return parseChatWorkflow(computer,goal,reason).copy(kind="staged_workflow",pythonGoals=(0 until python.length()).map{require(python.get(it) is String);python.getString(it)}).also(::validateStagedWorkflow)
}
internal fun localStagedWorkflowIntent(text:String,clauses:List<String>,routes:List<String>):TaskIntent?{
    val split=routes.indexOfFirst{it.startsWith("computer_")}
    if(split<=0||routes.take(split).none{it=="python"}||routes.take(split).any{it !in setOf("python","text")}||routes.drop(split).any{it in mobileRouteKinds})return null
    if(Regex("嵌入|插入图片|插图|带图|含图|包含图片").containsMatchIn(text))return null
    val python=clauses.take(split).map{it+"。同时输出可核对的UTF-8文字或CSV交接数据；无原始数据则只写明图形说明与限制，不编造数据。"}.toMutableList()
    if(python.size==1)python+="读取前一步真实文字产物核对来源与限制，输出供后续电脑使用的UTF-8 handoff.csv 或说明 handoff.txt；原图保留供查看，不读取PNG、不编造数据、不运行Office。"
    val computer=clauses.drop(split).mapIndexed{i,g->val k=routes[split+i]
        ComputerWorkflowDraft("电脑第${i+1}步",g,k,if(k=="computer_documents")suggestedDocumentPath(g)else "")
    }.toMutableList()
    if(computer.size==1)computer.add(0,ComputerWorkflowDraft("核对交接资料","仅依据已核验的文字快照核对数据、来源与限制，为后一步准备结论；原图未传入，不声称已读取图片。","text"))
    return runCatching{TaskIntent("staged_workflow",text.trim(),"先制作真实产物，再核验交接给电脑；第二阶段需重新确认。",workflowTitle="制作与电脑处理",workflowSteps=computer,pythonGoals=python).also(::validateStagedWorkflow)}.getOrNull()
}

internal data class StagedFlowLink(val owner:String,val messageId:String,val flow:String,val source:String,val intent:TaskIntent,val computerFlow:String)
internal fun stagedFlowLink(c:Conversation,source:String,flow:String):StagedFlowLink?{
    val matches=c.messages.mapNotNull{m->runCatching{
        if(workflowLinkId(m.detail,source)!=flow)return@runCatching null
        val d=JSONObject(m.detail.substringAfter(':'))
        if(d.optString("handoffOwner")!=c.id||!d.has("computerPlan"))return@runCatching null
        val intent=parseTaskIntent(d.getJSONObject("computerPlan").toString());validateStagedWorkflow(intent)
        val computer=d.optString("computerFlow");require(computer.isEmpty()||UUID.fromString(computer).toString()==computer)
        StagedFlowLink(c.id,m.id,flow,source,intent,computer)
    }.getOrNull()}
    return matches.singleOrNull()
}
internal fun stagedFlowLink(all:List<Conversation>,source:String,flow:String):StagedFlowLink?=all.mapNotNull{stagedFlowLink(it,source,flow)}.singleOrNull()

internal fun registerStagedMessage(c:Conversation,id:String,source:String,intent:TaskIntent,goals:List<String>,message:ChatMessage):Conversation{
    UUID.fromString(id);require(message.mine&&message.mode=="dialogue"&&message.text==intent.goal&&c.mode=="dialogue")
    require(c.messages.none{it.id==message.id||it.id=="workflow-$id"}){"原消息已有流程记录，请按原编号查询，不重复登记。"}
    val saved=intent.copy(pythonGoals=goals).also(::validateStagedWorkflow)
    val marker="dependent-workflow:"+JSONObject().put("id",id).put("source",source).put("handoffOwner",c.id).put("computerPlan",taskIntentJson(saved)).put("computerFlow","")
    val receipt=ChatMessage(id="workflow-$id",text="两阶段流程 · ${saved.workflowTitle}\n制作阶段登记中 · ${id.take(8)}。未确认完成；电脑阶段尚未开始。请按原编号查询。",mine=false,mode="dialogue",detail=marker,speaker=FILE_ASSISTANT_LABEL,replyToId=message.id)
    return c.copy(messages=c.messages+message.asAssistantOperation()+receipt)
}
internal fun attachStagedComputerFlow(c:Conversation,source:String,flow:String,computer:String):Conversation{
    val link=stagedFlowLink(c,source,flow) ?: error("未找到当前会话的两阶段方案，请返回原会话。")
    require(link.computerFlow.isEmpty()){"已经建立电脑阶段：${link.computerFlow.take(8)}；请查看原流程，不重复创建。"}
    UUID.fromString(computer)
    require(c.assistantTasks.any{it.workflowId==computer})
    return c.copy(messages=c.messages.map{m->if(m.id!=link.messageId)m else m.copy(detail="dependent-workflow:"+JSONObject(m.detail.substringAfter(':')).put("computerFlow",computer))}+ChatMessage(id="computer-flow-$computer",text="电脑阶段已保存 · ${link.intent.workflowTitle}\n来源制作流程：${flow.take(8)}。执行状态见下方原流程入口。",mine=false,mode="dialogue",detail="computer-workflow:$computer"))
}
