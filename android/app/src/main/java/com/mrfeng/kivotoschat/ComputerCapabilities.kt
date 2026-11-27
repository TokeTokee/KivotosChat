package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

internal data class ComputerCapability(val title:String,val description:String,val kind:String,val goal:String,val file:String="")
internal fun computerCapabilities():List<ComputerCapability> = listOf(
    ComputerCapability("文字与推理","通过电脑助手整理文字、提取要点。","text","只回复：电脑助手连接测试成功。不调用工具、不读写文件、不操作桌面。"),
    ComputerCapability("网页检索与阅读","检索公开来源、阅读网页；实际结果应包含来源链接。","computer_web","搜索OpenClaw官方文档，给出3条有关工具调用的实际来源链接及简短说明。"),
    ComputerCapability("文件与保护快照","在已批准工作目录内读写文件，修改前保护旧内容。","computer_files","只读取工作目录的AGENTS.md，简要说明其中的文件操作约定；不修改任何文件。"),
    ComputerCapability("Office文档","生成Word、Excel或PPT；打开、修改草稿、保存副本需另行确认。","computer_documents","创建一份简短的中文Word文档，标题为助手能力验收，写明本次只测试文档生成与读取校验，不执行其他操作。","kivotos-capability-${java.util.UUID.randomUUID().toString().take(8)}.docx"),
    ComputerCapability("研究知识库","明确保存资料后，使用独立研究知识库查询和读回。","computer_web","只读查询研究知识库中的项目约定；不存在就如实说明，不新增记录，不读取聊天或私人文件。"),
    ComputerCapability("PDF阅读","读取助手目录内的文本PDF并提取要点；扫描件需另行OCR能力。","computer_web","读取工作目录中的example.pdf并总结要点；不存在就停止，不下载、不新建、不修改文件。"),
    ComputerCapability("桌面与常用软件","查看与控制需电脑本地确认；可操作记事本及已支持的Office软件。","computer_desktop","打开记事本，确认实际窗口出现后，在新建空白文档中输入：独立桌面测试成功。不保存、不关闭其他窗口。"))

@Composable
internal fun ComputerCapabilitiesDialog(vm:ChatViewModel,owner:String,onWorkflow:()->Unit,dismiss:()->Unit) {
    val entries=remember {computerCapabilities()}
    var selected by remember {mutableStateOf<ComputerCapability?>(null)}
    selected?.let {item->TextTaskEditor(vm,owner,false,suggestedFiles=item.kind=="computer_files",suggestedSnapshots=false,suggestedDocuments=item.kind=="computer_documents",suggestedWeb=item.kind=="computer_web",suggestedDesktop=item.kind=="computer_desktop",initialGoal=item.goal,initialTitle=item.title+"验收",initialDocumentPath=item.file.takeIf {it.isNotBlank()},template=if(item.kind=="text")AssistantTask(name=item.title,input="",instruction=item.goal,mode="dialogue",members=emptyList(),executor="openclaw",kind="text",status="queued",attempts=0) else null){selected=null}}
    TaskPage("电脑能力与验收",dismiss) {
        Text("这些是现有功能入口。打开此页不会调用模型或执行操作；点击后先核对任务要求，再由你确认执行。")
        Text("本页不把已配置等同于已验收。请在实际结果和工具记录中核对；助手报告不能代替磁盘或画面证据。")
        entries.forEach {item->Card(Modifier.fillMaxWidth()){Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text(item.title,style=MaterialTheme.typography.titleMedium);Text(item.description)
            OutlinedButton(enabled=!vm.busy,onClick={selected=item}){Text("准备验收任务")}
        }}}
        OutlinedButton(onClick=onWorkflow){Text("分步任务与组合验收")}
        Text("163邮箱已按你的选择搁置；TTS后续再做。当前不包含任意软件兼容或无人确认的自动操作。",style=MaterialTheme.typography.bodySmall)
    }
}
