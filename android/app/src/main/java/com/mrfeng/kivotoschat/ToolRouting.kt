package com.mrfeng.kivotoschat

/** Models plan; these routes identify the real execution channel, never a new grant. */
internal data class ToolRoute(val kind:String,val title:String,val reason:String,val requirement:String)
internal val toolRoutes=listOf(
    ToolRoute("reply-delivery","手机本地交付","把已收到回复制作Word、Excel、PPT、CSV或ZIP","使用本机已有正文，不需要电脑在线，不调用模型；预设只保存格式选项。"),
    ToolRoute("research","聊天资料研读","选定资料的比较、读取、分页／全文查找、来源核对与报告","主电脑Hermes原生读取及文字分析；聊天内选资料并确认，结果回原会话。"),
    ToolRoute("python","隔离 Python 制作","计算、绘图、文本/CSV处理和小型批量制作","沿用所选编写后端；手机或主电脑隔离执行器运行，返回核验附件。"),
    ToolRoute("image","公开图片检索","找现成图片、照片或壁纸","服务器检索公开来源；不依赖桌面授权。"),
    ToolRoute("video","B站视频检索","找视频与公开链接","服务器检索；返回标题、来源和可用封面，不下载完整视频。"),
    ToolRoute("computer_documents","Office 文档","创建 Word、Excel、PowerPoint 文件","所选电脑的 OpenClaw 文档工具；先确认，不覆盖旧文件。Excel文字表格、PPT文字页。"),
    ToolRoute("computer_web","浏览器与资料阅读","搜索、读网页/PDF、提取并注明来源","所选电脑的 OpenClaw 研究工具；仅公开或已授权资料，登录/提交另行处理。"),
    ToolRoute("computer_files","工作目录文件","在已批准目录读写文本文件","所选电脑的 OpenClaw 文件工具；修改保护保留，不扩大目录权限。"),
    ToolRoute("computer_snapshots","保护快照查询","查看文件历史版本","只读查询；恢复必须到历史版本页预览并确认。"),
    ToolRoute("computer_desktop","桌面与软件","打开软件、鼠标键盘及 Office 窗口操作","所选电脑在线，并在电脑上确认查看/控制授权；打开已有文件沿用版本核对。")
)
internal val mobileRouteKinds=setOf("python","image","video")
internal fun routeByKind(kind:String)=toolRoutes.firstOrNull {it.kind==kind}

internal fun goalToolRoute(text:String):ToolRoute? {
    if(conversationDeliveryFormats(text)!=null||conversationReplyExportKind(text)!=null||deliveryRecipeCommand(text)!=null)return routeByKind("reply-delivery")
    if(researchChatCommand(text)?.operation in setOf("read","analyze","next","skills","skill","export","export-word","export-bundle","status","continue-create","continue-report","followup"))return routeByKind("research")
    val q=text.trim().lowercase().replace(Regex("\\s+"),"")
    // Questions about a method, negation, quotations and roleplay are not execution authority.
    if(q.isBlank() || Regex("^(?:怎么|如何|为什么|假如|假设|例如|比如)|(?:不要|不用|别).{0,16}(?:画|找|搜|运行|创建|创造|生成|制作|打开|发|分享)|只.{0,4}(?:讲|解释|给代码)|[“\"].{0,120}(?:生成|制作|打开).{0,120}[”\"]").containsMatchIn(q))return null
    val action=Regex("画|绘制|生成|制作|创建|创造|导出|整理|汇总|计算|分析|处理|转换|合并|拆分|提取|读取|搜索|检索|找|搜|推荐|打开|启动|点击|输入|写入|修改|查看|查询|检查|保存|做|写|(?:发|分享).{0,16}(?:照片|图片|自拍|壁纸)").containsMatchIn(q)
    if(!action)return null
    val kind=when {
        Regex("恢复.{0,20}(?:快照|备份|历史版本)").containsMatchIn(q)->return null
        Regex("(?:打开|启动|点击|最小化|最大化|切换窗口|在.{0,12}输入).{0,30}(?:软件|窗口|记事本|浏览器|word|docx|excel|xlsx|ppt|powerpoint)|(?:鼠标|键盘|桌面).{0,20}(?:点击|输入|操作)").containsMatchIn(q)->"computer_desktop"
        Regex("快照|历史版本|备份记录").containsMatchIn(q)->"computer_snapshots"
        Regex("(?:生成|制作|创建|导出|写|做|保存).{0,45}(?:word|docx|excel|xlsx|ppt|powerpoint|演示文稿)|(?:word|docx|excel|xlsx|ppt|powerpoint).{0,25}(?:生成|制作|创建|导出)").containsMatchIn(q)->"computer_documents"
        Regex("(?:找|搜|推荐|分享).{0,30}(?:视频|b站|bilibili)|(?:b站|bilibili).{0,25}(?:找|搜|推荐)").containsMatchIn(q)->"video"
        Regex("(?:找|搜|推荐|分享|发送|发).{0,30}(?:图片|照片|壁纸|自拍)|(?:图片|照片|壁纸).{0,25}(?:找|搜)").containsMatchIn(q)->"image"
        Regex("(?:网页|网站|https?://|pdf|知识库)|(?:搜索|检索|上网搜|网上查).{1,60}").containsMatchIn(q)->"computer_web"
        Regex("(?:工作目录|文本文件|\\.txt|\\.md).{0,30}(?:读|写|改)|(?:创建|写入|修改|读取).{0,30}(?:文本文件|\\.txt|\\.md)|(?:创建|新建|写).{0,15}txt").containsMatchIn(q)->"computer_files"
        Regex("python|(?:画|绘制)(?:一|几)?[个张只盒杯幅条]|(?:画|绘制).{0,35}(?:张|图|曲线|插画|柱状|饼图|盒|杯|只)|保存.{0,25}\\.csv|(?:生成|制作|创建|导出|整理|汇总|计算|分析|处理|转换|合并|拆分).{0,40}(?:csv|图表|数据|文件|插画|表格)|(?:数据|csv).{0,25}(?:汇总|合并|分析|计算|转换|处理)").containsMatchIn(q)->"python"
        else->return null
    }
    return routeByKind(kind)
}

internal fun routePermissionIssue(c:Conversation,kind:String,python:Boolean,media:Boolean):String? = when {
    kind=="python" && !python -> "本会话尚未允许临时 Python；请在制作与产物 → 制作与素材开启后再提交。"
    kind in setOf("image","video") && !media -> "本会话尚未允许公开素材检索；请在制作与产物 → 制作与素材开启。"
    kind !in mobileRouteKinds && kind !in setOf("research","reply-delivery") && routeByKind(kind)!=null -> runCatching {requireAssistantCapability(c,kind)}.exceptionOrNull()?.message
    else -> null
}

internal fun deterministicToolIntent(c:Conversation,text:String,python:Boolean,media:Boolean):TaskIntent? {
    if(c.mode!="dialogue")return null
    researchChatIntent(c,text)?.let{return it}
    localChatWorkflowIntent(c,text)?.let { intent ->
        if(intent.kind=="python_workflow")routePermissionIssue(c,"python",python,media)?.let{
            return TaskIntent("clarify",reason=it)
        }
        return intent
    }
    if(quickTaskRecognitionActive(c,c.mode)&&mayNeedWorkflowPlanning(text))return null
    existingToolFollowup(c,text)?.let {return it}
    val route=goalToolRoute(text) ?: return null
    if(route.kind=="reply-delivery")return null // Handled locally by the composer, not a remote intent.
    val issue=toolGoalIssue(c,route.kind,text,python,media)
    if(issue!=null)return TaskIntent("clarify",reason=issue)
    return TaskIntent(route.kind,text.trim(),route.reason)
}

internal fun toolGoalIssue(c:Conversation,kind:String,text:String,python:Boolean,media:Boolean):String? {
    routePermissionIssue(c,kind,python,media)?.let {return it}
    if(text.trim().length>1000)return "要求超过1000字，请到制作与素材选择输入数据，避免丢失内容。"
    if(kind=="computer_documents" && Regex("(?:含|带|插入|嵌入|包含).{0,10}(?:图片|图表|公式)|(?:图片|图表).{0,16}(?:word|docx|ppt)",RegexOption.IGNORE_CASE).containsMatchIn(text))return "当前直接Office工具只支持文字和表格。含图Word可先制作图表，再在依赖流程产物页生成Word汇总；已有文档操作可走桌面任务。请先核对分步目标。"
    return null
}

internal fun existingToolFollowup(c:Conversation,text:String):TaskIntent? {
    if(c.mode!="dialogue" || text.length>1000)return null
    val targets=followupTargets(c)
    if(targets.isEmpty() || !Regex("刚才|上次|这份|这条|原任务|原编号").containsMatchIn(text))return null
    if(Regex("不要|不用|别|怎么|如何").containsMatchIn(text))return null
    val action=when {
        text.contains("打开") -> "open_document"
        Regex("查询|核对|查看").containsMatchIn(text) && Regex("结果|任务|进度").containsMatchIn(text) -> "query_task"
        else -> return null
    }
    val eligible=targets.filter {action in taskFollowupActions(it)}
    if(eligible.isEmpty())return null
    return TaskIntent("followup",text.trim(),"继续原任务并保留原编号与文件校验",action,eligible.singleOrNull()?.id.orEmpty())
}

internal fun toolRoutingReference(c:Conversation,python:Boolean,media:Boolean):String = buildString {
    append("统一工具选择规则：按目标选实际工具，用户无需说用Python。Hermes/原API负责理解与编写；OpenClaw负责已有电脑工具。模型选择不构成执行成功或权限授予。\n")
    toolRoutes.filter{it.kind!="reply-delivery"}.forEach {route->append(route.kind+"："+route.reason+"；"+route.requirement+"；"+(routePermissionIssue(c,route.kind,python,media) ?: "当前会话允许提交，仍需核对设备实际就绪")+"\n")}
    append("research是已接入的资料研读：只读取用户选择的文本副本、比较/总结、按行分页和来源报告，缺文件时在聊天选文件，不猜电脑路径。workflow_skill只复用本会话已保存模板并填写参数确认；读取Hermes技能目录不等于能执行所有原生技能脚本。普通提问返回chat。绘图/计算/CSV优先python，不把每项任务都交给桌面。只想找现成素材选image/video；需要实际点击软件才选computer_desktop。Office需图片、公式或跨工具依赖而现有文档工具不支持时返回clarify说明分步路径，不能假装能完成。只有已提供的输入可用，不编造文件内容；缺少输入返回clarify。停用能力不改投其他工具来绕过。只输出既有kind/goal/reason结构，kind还可为python/image/video；不执行工具，不输出程序。")
}
