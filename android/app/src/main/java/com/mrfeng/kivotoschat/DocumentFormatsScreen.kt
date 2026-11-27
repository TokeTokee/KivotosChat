package com.mrfeng.kivotoschat
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable internal fun DocumentFormatsScreen(back:()->Unit){TaskPage("文件读取格式",back){
    Text("聊天文件、研读与制作共用读取",style=MaterialTheme.typography.titleLarge)
    Text("先保存本机原件、提取并预览文字，再确认交给后端。文件大小沿用容量与资源设置；长文字按选定片段处理，不能把片段当成已读全文。")
    listOf(
        "PDF" to "读取文字层并标明页码，可继续下一片段；不执行脚本或打开外部链接。没有文字层的页面自动尝试本机 OCR。密码保护文件请先解锁。",
        "图片 OCR" to "PNG、JPEG、WebP、BMP 及本机能解码的 HEIC/HEIF，可在手机上识别中英文文字。",
        "Word / Excel / PowerPoint" to "DOCX、XLSX、PPTX正文与单元格文字。读取时展示公式缓存；可在编辑副本里重算常用数值公式。旧 DOC／XLS／PPT 可在手机提取正文或单元格文字（单份 12 MiB）。音视频请使用音视频转写。",
        "OpenDocument" to "ODT、ODS、ODP文字、表格和幻灯片；重复行列会注明次数，不无限展开；公式只读现有缓存。",
        "EPUB" to "按书籍spine阅读顺序提取章节文字；不加载封面图片、脚本、音视频或在线链接。",
        "网页 / RTF" to "HTML、HTM、XHTML正文，不运行网页脚本；基本RTF文字、Unicode和常见控制符，不执行嵌入对象。",
        "文本 / 配置 / 数据 / 源代码" to "TXT、CSV、TSV、Markdown、JSON/JSONL、XML、YAML、TOML、INI、日志、SQL、常见源代码、字幕、ICS、VCF、EML、IPYNB等按源文字读取；不会运行代码、笔记本、日历操作或邮件附件。支持UTF-8、UTF-16及自动回退GB18030，预览请核对编码。",
        "ZIP / 7z / RAR" to "选择压缩包成员后读正文，支持逐层进入最多四层。加密、分卷和部分特殊压缩方式需先解包。"
    ).forEach{(title,body)->OutlinedCard(Modifier.fillMaxWidth()){Column(Modifier.padding(14.dp)){Text(title,style=MaterialTheme.typography.titleMedium);Text(body)}}}
    Text("QQ文件下载及其数据输入接口仍使用QQ自己的格式/大小限制；此页说明的是手机的本机读取引擎。")
}}
