package com.mrfeng.kivotoschat

internal data class HubEntry(val id:String,val group:String,val title:String,val detail:String,val keywords:String="")
internal data class HubModule(val name:String,val description:String)
internal val hubModules=listOf(
    HubModule("角色与记忆","设定、记忆、世界书和资料"),
    HubModule("主动联系","时段、额度、通知和云端"),
    HubModule("任务与技能","选工具、分步任务和技能模板"),
    HubModule("制作与产物","制作、文件、图表和交付"),
    HubModule("连接与权限","电脑、Hermes 和授权"),
    HubModule("外部聊天","QQ 绑定、记忆和素材"),
    HubModule("诊断与显示","状态、原返回和显示选项")
)
internal val hubGroups=hubModules.map{it.name}
internal val hubEntries=listOf(
    HubEntry("conversation-health","角色与记忆","记忆与主动联系状态","召回、额度与下次检查","记忆 健康 主动 余额 下一次"),
    HubEntry("user-profile","角色与记忆","我的个人资料","偏好、生日和节日祝福","个人 用户 生日 节日 祝福 剧情推进"),
    HubEntry("memory","角色与记忆","长期记忆","保存、审核、搜索和召回","遗忘 偏好 关系"),
    HubEntry("role","角色与记忆","角色相处与设定","称呼、语气和记忆来源"),
    HubEntry("worldbook","角色与记忆","世界书","角色与世界资料"),
    HubEntry("knowledge","角色与记忆","聊天资料库","笔记、文本和带来源检索"),
    HubEntry("events","角色与记忆","角色关联与共同事件","同模式聊天和已确认事件"),
    HubEntry("context","角色与记忆","上下文与摘要","压缩历史和保留策略"),
    HubEntry("outreach","主动联系","手机主动联系","时段、随机事件和额度","联系 节奏"),
    HubEntry("ntfy","主动联系","内置 ntfy 通知","订阅、权限和连接状态","推送 通知 ntfy 接收"),
    HubEntry("cloud","主动联系","云端联系设置","服务器、后台联系和同步"),
    HubEntry("routing","任务与技能","按目标选工具","按目标选路径并检查就绪","调度 自动 能力"),
    HubEntry("workflow-overview","任务与技能","流程总览","待确认、受阻、完成和交接","阶段 原流程"),
    HubEntry("workflows","任务与技能","电脑分步任务","新建、执行和保存成功流程"),
    HubEntry("skills","任务与技能","技能模板库","填参数、预览和复用","模板 参数 复用 技能"),
    HubEntry("tasks","任务与技能","电脑任务中心","Office、文件和桌面任务"),
    HubEntry("recognition","任务与技能","文件助手与智能识别","能力开关和分步识别","自动 拆步 分步"),
    HubEntry("delivery","制作与产物","交付文件与预设","制作、图表、压缩包和预设","导出 文件 预设 合计"),
    HubEntry("file-transfer","制作与产物","原件上传与中转","领取交接文件并核对","编号 文件包 跨端 上传 下载 续传"),
    HubEntry("media-transcription","制作与产物","音视频转写","转写为 TXT 或 SRT","音频 视频 语音 会议 字幕 音频转文字"),
    HubEntry("office-copy","制作与产物","编辑 Office 副本","替换、追加和公式重算","修改 编辑 替换 文档 Word Excel PPT 副本 公式 重算"),
    HubEntry("file-formats","制作与产物","文件读取格式","PDF、Office、网页和文本","文件 导入 PDF 格式 OCR 扫描 文档"),
    HubEntry("tools","制作与产物","制作与素材","绘图、表格、批量和找素材","Python 程序 数据 CSV"),
    HubEntry("python-results","制作与产物","制作任务与产物","队列、设备、预览和附件"),
    HubEntry("flows","制作与产物","分步与混合流程","制作、研读、校验和 Word"),
    HubEntry("hermes-native-delivery","制作与产物","Hermes 原生工具交付","读取、选工具、写入并校验","原生 自动 续办 TXT Markdown 校验"),
    HubEntry("hermes-native","制作与产物","Hermes 原生资料与能力","只读查看资料和工具目录","原生 只读 技能 工具清单"),
    HubEntry("hermes-research","制作与产物","Hermes 多资料研读","多份文本核对和带来源分析","研读 比较 资料分析"),
    HubEntry("assistant-center","连接与权限","助手与后端中心","会话后端、Wi-Fi、服务器与高级局域网直连","后端 Wi-Fi OpenClaw Hermes 测试 连接 服务器"),
    HubEntry("chat-backend","连接与权限","聊天与编写后端","本会话用原 API、Wi-Fi 版或服务器版","模型 切换"),
    HubEntry("hermes","连接与权限","主电脑 Hermes","Hermes（服务器）转发配对、文字通道和原请求","后端 服务器"),
    HubEntry("connection","连接与权限","电脑连接与复连","OpenClaw（服务器）网关、主副电脑和重新连接","502 503 网关 服务器"),
    HubEntry("environment","连接与权限","选择主／副电脑","主电脑或助手独立桌面"),
    HubEntry("access","连接与权限","桌面查看与控制授权","申请、查看和撤销权限"),
    HubEntry("qq","外部聊天","QQ 与外部聊天","绑定、主动联系、素材和记忆"),
    HubEntry("resource-capacity","诊断与显示","容量与资源","中转、缓存、文字窗口和队列","内存 上传 大小 空间 资源 上限 中转 续传"),
    HubEntry("runtime","诊断与显示","运行版本与链路","设备状态、版本和检查时间","在线 离线 诊断"),
    HubEntry("raw","诊断与显示","API 原始请求与回复","查看发送的 JSON、响应正文和错误","RAW"),
    HubEntry("chat-options","诊断与显示","聊天显示选项","队列、进度和停止"),
    HubEntry("overview","诊断与显示","待处理与功能总览","待审核、功能状态和备份")
)
internal fun filterHubEntries(query:String,group:String="全部")=hubEntries.filter{
    (group=="全部"||group==it.group)&&(query.isBlank()||listOf(it.title,it.detail,it.keywords).any{v->v.contains(query.trim(),true)})
}
