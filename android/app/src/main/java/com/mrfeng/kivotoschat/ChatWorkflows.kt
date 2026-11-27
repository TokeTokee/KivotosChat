package com.mrfeng.kivotoschat

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal const val CHAT_WORKFLOW_INTENT="补充分步规划：最新原话明确要求多个有依赖的实际操作时可返回kind=workflow，额外包含title(1至60字)、steps数组(2至6项)，每项仅title、goal、kind、output四个文字字段。goal保留本步完整要求，后一步可依据前一步结果；不能虚构已有文件/数据。允许text/computer_web/computer_files/computer_documents/computer_snapshots/computer_desktop/python交错，其中python使用隔离执行器；中间Python步必须产出供后续用的UTF8 TXT/CSV/JSON文字，不能承诺跨工具自动传递图片或二进制。纯Python的依赖流程也返回同样的步骤结构，kind填python_workflow，限2至5步且所有步骤kind为python。使用标准库和Pillow绘图，中文字体用font(size)，没有matplotlib、numpy或pandas。最后一步前必须同时输出供下一步实际读取的UTF-8 CSV/JSON/TXT；图片保留供查看，不作为下一步输入。纯Python依赖流程中，output可留空或填写一个文件名（如data.csv），仅限隔离输出目录；旧电脑分步流程中，Office输出是工作目录内相对文件名，禁止覆盖，其他步骤output留空。不同步骤不可创建同名Office文件。整体goal保留用户原意，最多1000字。普通闲聊、假设、引用、讲解步骤、被否定的操作不生成流程；一次创建文档中的章节不拆步骤。明确要求超出支持范围时返回clarify，不把搜索图片视频等伪装为Python。步骤不是授权，仍由用户预览修改并确认保存，不输出程序、不执行。单步仍返回原kind/goal/reason；所有分步结构都只写一次reason；不含followupAction/taskId。"

internal fun validateChatWorkflow(title:String,steps:List<ComputerWorkflowDraft>){
    validateWorkflowSkill(WorkflowSkill(name=title,steps=steps))
    require(steps.any{it.kind!="python"}){"纯 Python 多步请从依赖流程提交。"}
    require(workflowSkillParameterNames(WorkflowSkill(name=title,steps=steps)).isEmpty()){"规划步骤不能留下未填写的模板参数。"}
    val paths=steps.filter{it.kind=="computer_documents"}.map{it.output.lowercase()}
    require(paths.distinct().size==paths.size){"文档步骤不能使用重复的输出文件名。"}
    steps.forEach{if(it.kind=="computer_documents")documentTaskInstruction(it.goal,it.output)}
}
internal fun validatePythonWorkflow(intent:TaskIntent){
    val steps=intent.workflowSteps
    require(intent.kind=="python_workflow" && intent.goal.length in 1..1000 && steps.size in 2..5 &&
        steps.all{it.kind=="python"}){"纯 Python 依赖流程需要 2 至 5 个制作步骤。"}
    require(steps.all{it.output.isEmpty() || validWorkshopName(it.output)}){
        "Python 产物请使用受支持的文件名，例如 data.csv；不能填写目录或完整路径。"
    }
    val skill=WorkflowSkill(name=intent.workflowTitle,steps=steps.map{it.copy(output="")})
    validateWorkflowSkill(skill)
    require(workflowSkillParameterNames(skill).isEmpty()){"规划步骤不能留下未填写的模板参数。"}
    require(steps.map{it.goal.trim()}.distinct().size==steps.size){"请合并重复步骤。"}
}

internal fun pythonWorkflowEditorText(intent:TaskIntent):String {
    validatePythonWorkflow(intent)
    val steps=intent.workflowSteps
    return steps.mapIndexed { index, step ->
        val goal=step.goal.trim().lineSequence().joinToString(" ")
        val later=steps.drop(index+1)
        val carry=steps.take(index).map{it.output}
            .filter { name -> name.isNotBlank() && name!=step.output && workshopReadableFile(name) &&
                later.any{it.goal.contains(name)} }.distinct()
        buildString {
            append(goal)
            if(step.output.isNotEmpty())append(" 本步产物保存到隔离输出目录，文件名为 ${step.output}。")
            if(later.isNotEmpty()){
                if(carry.isNotEmpty()){
                    append(" 后续步骤还要使用 ${carry.joinToString("、")}，请从 INPUT_FILES 读取并按原名原样一并输出。")
                }else if(step.output.isEmpty() || !workshopReadableFile(step.output)){
                    append(" 同时输出供下一步读取的 UTF-8 CSV、JSON 或 TXT，保留下一步需要的真实数据。")
                }
            }
        }
    }.joinToString("\n")
}

private val unavailableChartLibrary=Regex("(?i)\\bmatplotlib\\b")

internal fun prepareTaskIntentForReview(intent:TaskIntent,original:String):TaskIntent =
    if(intent.kind=="python_workflow" && !unavailableChartLibrary.containsMatchIn(original))
        intent.copy(workflowSteps=intent.workflowSteps.map{step->step.copy(goal=step.goal.replace(unavailableChartLibrary,"Pillow"))})
    else intent

internal fun parseChatWorkflow(data:JSONObject,goal:String,reason:String):TaskIntent{
    require(data.keys().asSequence().toSet()==setOf("kind","goal","reason","title","steps")){"分步规划字段不完整或包含未知操作。"}
    val title=data.getString("title");val a=data.getJSONArray("steps");require(a.length() in 2..6)
    val rows=(0 until a.length()).map(a::getJSONObject)
    val pythonOnly=data.getString("kind").equals("python_workflow",true) || rows.all{it.optString("kind")=="python"}
    val steps=rows.map{d->
        val required=setOf("title","goal","kind")
        val keys=d.keys().asSequence().toSet()
        require(keys==required+"output" || pythonOnly && keys==required)
        require(keys.all{d.get(it) is String})
        ComputerWorkflowDraft(d.getString("title"),d.getString("goal"),d.getString("kind"),d.optString("output",""))
    }
    require(goal.isNotBlank())
    if(pythonOnly){
        return TaskIntent("python_workflow",goal,reason,workflowTitle=title,workflowSteps=steps).also(::validatePythonWorkflow)
    }
    validateChatWorkflow(title,steps)
    return TaskIntent("workflow",goal,reason,workflowTitle=title,workflowSteps=steps)
}
internal fun chatWorkflowStepsJson(steps:List<ComputerWorkflowDraft>)=JSONArray(steps.map{d->JSONObject().put("title",d.title).put("goal",d.goal).put("kind",d.kind).put("output",d.output)})

internal fun explicitWorkflowRequest(text:String):Boolean =
    Regex("(?:^|[，。；,;\\s])(?:请|用|按|请用)?(?:分步任务|分步流程|依赖流程)(?:连续)?(?:执行|运行|处理)[。！!\\s]*$").containsMatchIn(text)

internal fun mayNeedWorkflowPlanning(text:String):Boolean = text.trim().length in 1..1000 &&
    !Regex("怎么|如何|假如|假设|例如|比如|不要|不用|别|[“”\"]").containsMatchIn(text) &&
    Regex("先.+(?:然后|再|最后|接着)|(?:然后|接着|最后)|并(?:且)?(?=搜索|检索|整理|汇总|生成|制作|创建|核对|读取|保存|打开|写)").containsMatchIn(text)
internal fun explicitWorkflowClauses(text:String):List<String>{
    if(text.trim().length !in 1..1000 || Regex("怎么|如何|假如|假设|例如|比如|不要|不用|别|[“”\"]").containsMatchIn(text))return emptyList()
    val actions="搜索|检索|整理|汇总|生成|制作|创建|核对|读取|保存|打开|写|计算|绘制|处理|用Python"
    val parts=text.trim().split(Regex("(?:[，,；;。\\n]\\s*)?(?:首先|然后|接着|最后|之后|(?:并(?:且)?|再|先)(?=$actions))",RegexOption.IGNORE_CASE))
        .map{it.trim(' ','，',',','；',';','。','\n')}.filter{it.isNotBlank()&&it !in listOf("请","请你","帮我","请帮我")}
    if(parts.size !in 2..6)return emptyList()
    if(parts.any{goalToolRoute(it)==null&&!Regex("^(?:整理|总结|汇总|分析|核对).+").matches(it)})return emptyList()
    return parts
}
internal fun localChatWorkflowIntent(c:Conversation,text:String):TaskIntent?{
    if(!c.fileAssistantEnabled||c.mode!="dialogue")return null
    val clauses=explicitWorkflowClauses(text);if(clauses.isEmpty())return null
    val routes=clauses.map{goalToolRoute(it)?.kind ?: "text"}
    if(routes.any{it in mobileRouteKinds})localStagedWorkflowIntent(text,clauses,routes)?.let{return it}
    if(routes.any{it in setOf("image","video","research","reply-delivery")} ||
        routes.any{it=="python"} && Regex("嵌入|插入图片|插图|带图|含图|包含图片").containsMatchIn(text))
        return TaskIntent("clarify",reason="该流程包含不能自动交接的素材或文件。可在制作与产物中分开处理，再选择已核验的产物。")
    val suffix=UUID.randomUUID().toString().take(8)
    val steps=clauses.mapIndexed{i,goal->val kind=routes[i]
        val output=if(kind!="computer_documents")"" else if(Regex("(?i)\\.(docx|xlsx|pptx)").containsMatchIn(goal))suggestedDocumentPath(goal) else "chat-$suffix-${i+1}."+(if(Regex("(?i)excel|xlsx").containsMatchIn(goal))"xlsx" else if(Regex("(?i)ppt|powerpoint|演示文稿").containsMatchIn(goal))"pptx" else "docx")
        ComputerWorkflowDraft("第${i+1}步",goal,kind,output)
    }
    if(routes.all{it=="python"}){
        if(steps.size>5)return TaskIntent("clarify",reason="纯 Python 依赖流程最多 5 步，请拆分后再确认。")
        return TaskIntent("python_workflow",text.trim(),"原话包含多个依赖制作步骤。",workflowTitle="聊天制作流程",workflowSteps=steps)
    }
    return TaskIntent("workflow",text.trim(),"原话包含多个顺序操作，建议分步核对与执行。",workflowTitle="聊天分步任务",workflowSteps=steps)
}
internal fun suggestedWorkflowSkills(c:Conversation,goal:String,steps:List<ComputerWorkflowDraft>):List<WorkflowSkill>{
    val kinds=steps.map{it.kind}.toSet()
    val words=goal.lowercase().windowed(2).filter{it.all{ch->ch.isLetterOrDigit()}}.toSet()
    return c.workflowSkills.map{s->val text=(s.name+s.steps.joinToString{it.goal}).lowercase()
        s to (s.steps.count{it.kind in kinds}+words.count{it in text})
    }.filter{it.second>=3}.sortedByDescending{it.second}.take(3).map{it.first}
}
internal fun chatWorkflowId(message:ChatMessage,c:Conversation):String? = message.detail.takeIf{it.startsWith("computer-workflow:")}?.substringAfter(':')?.takeIf{id->c.assistantTasks.any{it.workflowId==id}}
internal fun newChatWorkflowConversation(c:Conversation,original:String,title:String,steps:List<ComputerWorkflowDraft>,config:ApiConfig,message:ChatMessage,pythonBackend:String="cloud"):Pair<Conversation,String>{
    require(c.mode=="dialogue" && message.mine && message.mode=="dialogue" && message.text==original && original.trim().length in 1..1000){"原消息或对话模式不匹配。"}
    require(c.messages.none{it.id==message.id}){"这条原消息已有保存记录，请查看原流程，不重复创建。"}
    validateChatWorkflow(title,steps)
    val value=newComputerWorkflow(c,title,steps,config,"用户本次原话（保留要求与数据，执行范围以确认步骤为准）：\n"+original,pythonBackend)
    val id=value.assistantTasks.last().workflowId
    val receipt=ChatMessage(id="computer-flow-$id",text="分步任务已保存 · ${title.trim()}\n原流程编号：${id.take(8)}。从下方入口查看进度、核对并确认执行。",mine=false,mode="dialogue",detail="computer-workflow:$id",speaker=FILE_ASSISTANT_LABEL,replyToId=message.id)
    return value.copy(messages=value.messages+message.asAssistantOperation()+receipt) to id
}
internal fun chatWorkflowProgress(c:Conversation,id:String):String{
    val rows=c.assistantTasks.filter{it.workflowId==id}
    if(rows.isEmpty())return "流程记录已移除"
    val complete=rows.count(::workflowAutoStepSucceeded)
    val state=when{complete==rows.size->"全部完成";rows.any{it.status=="running"}->"正在执行";rows.any{it.remoteState=="unknown"||it.status=="completed"&&!workflowAutoStepSucceeded(it)}->"结果待核对";rows.any{it.status !in setOf("queued","completed")}->"当前步骤需处理";else->"等待确认执行"}
    return "$state · 已确认成功 $complete/${rows.size} 步"
}
