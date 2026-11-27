package com.mrfeng.kivotoschat

internal val workflowParameterPattern=Regex("(?<!\\{)\\{\\{([A-Za-z\u3400-\u9fff][A-Za-z0-9_\u3400-\u9fff]{0,19})\\}\\}(?!\\})")
internal fun workflowParameterNames(text:String):List<String>{
    val clean=workflowParameterPattern.replace(text,"")
    require(!clean.contains("{{")&&!clean.contains("}}")){"参数格式应为 {{主题}}，名称最多20字，不能嵌套或留空。"}
    return workflowParameterPattern.findAll(text).map{it.groupValues[1]}.distinct().toList()
}
internal fun workflowSkillParameterNames(skill:WorkflowSkill):List<String> = skill.steps.flatMap{workflowParameterNames(it.title)+workflowParameterNames(it.goal)}.distinct().also{
    require(it.size<=8){"每个技能最多8个参数。"}
    require(skill.steps.none{d->d.output.contains("{{")||d.output.contains("}}")}){"Office输出名由系统生成，不能在输出路径中设置参数。"}
}
internal fun expandWorkflowParameters(text:String,values:Map<String,String>):String = workflowParameterPattern.replace(text){m->values.getValue(m.groupValues[1]).trim()}

internal fun requireCurrentWorkflowSkill(current:WorkflowSkill?,shown:WorkflowSkill){
    require(current==shown){"模板已修改或删除，请重新打开；本次没有提交任务。"}
}
internal fun editedWorkflowSkill(current:WorkflowSkill?,original:WorkflowSkill,name:String,steps:List<ComputerWorkflowDraft>):WorkflowSkill{
    requireCurrentWorkflowSkill(current,original)
    require(steps.size==original.steps.size && steps.zip(original.steps).all{(a,b)->a.kind==b.kind&&a.output==b.output}){"本页只编辑名称和步骤要求，不改变工具或输出路径。"}
    return original.copy(name=name.trim(),steps=steps,sourceWorkflow="",revision=original.revision+1).also(::validateWorkflowSkill)
}
