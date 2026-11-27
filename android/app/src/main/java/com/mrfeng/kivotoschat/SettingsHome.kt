package com.mrfeng.kivotoschat

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

internal data class SettingsEntry(
    val id: String, val title: String, val detail: String = "", val aliases: String = "",
    val enabled: Boolean = true, val glyph: UiGlyph? = null
)

internal fun matchesSetting(query: String, section: String, entry: SettingsEntry): Boolean {
    val searchable = listOf(section, entry.title, entry.detail, entry.aliases).joinToString(" ")
    return query.trim().split(Regex("\\s+")).all { searchable.contains(it, ignoreCase = true) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsHome(config: ApiConfig, editable: Boolean, close: () -> Unit,
    conversationSections: List<Pair<String, List<SettingsEntry>>> = emptyList(), backupWorking: Boolean = false, open: (String) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable {mutableStateOf("")}
    fun back(){when{query.isNotBlank()->query="";category.isNotBlank()->category="";else->close()}}
    val sections = (listOf("设备同步" to listOf(SettingsEntry("device-sync", "设备同步", "档位、配对和交换包", "局域网 Wi-Fi 服务器 导入 导出", glyph = UiGlyph.Cloud)), "文件助手" to listOf(
        SettingsEntry("file-room","会话文件助手","开关、处理后端与任务识别","工具 Wi-Fi Hermes OpenClaw"),
        SettingsEntry("file-default","默认文件助手后端","Wi-Fi 直连、OpenClaw 或 Hermes","工具 backend 后端")),
        "角色记忆" to listOf(
            SettingsEntry("context-inspector", "查看角色记忆与上下文", "选择角色，分页查看记忆和模型请求", "提示词 历史 召回 预览", glyph = UiGlyph.Folder),
            SettingsEntry("memory-reindex", "AI 重新整理角色记忆", "选择角色，从旧聊天补记", "批量 恢复 扫描 回填 历史", glyph = UiGlyph.Person)
        )) + conversationSections + listOf(
        "应用" to listOf(
            SettingsEntry("plugins","插件助手","安装、启用与管理插件","思考 插件清单 接入说明",glyph=UiGlyph.Folder),
            SettingsEntry("appearance", "外观", "浅色、深色或跟随系统", "主题 颜色 夜间 日间 theme light dark", glyph = UiGlyph.Screen),
            SettingsEntry("presence", "在线陪伴", "强度、后台和群聊", "前台 后台 总开关 关闭 自动 群聊 Base Plus Pro", glyph = UiGlyph.Person)
        ),
        "记录" to listOf(
            SettingsEntry("card-records","角色卡记录","按角色与世界线搜索","角色卡 设定 简介",glyph=UiGlyph.Search),
            SettingsEntry("raw-history","API 原始请求与回复","查看本机发送的 JSON 与收到的正文","RAW 请求 响应 调试",glyph=UiGlyph.Search),
            SettingsEntry("chat-history","消息记录","查看会话原文和收藏","聊天 搜索 消息",glyph=UiGlyph.Search),
            SettingsEntry("activity","活动记录","回复、任务和动态","全局 消息 日志 复制 清空",glyph=UiGlyph.Folder)
        ),
        "聊天" to listOf(
            SettingsEntry("api", "模型与 API", config.model.ifBlank { "尚未配置" }, "服务商 接口 密钥 连接 试连 默认 DeepSeek", glyph = UiGlyph.Cloud),
            SettingsEntry("display", "聊天显示", "队列和处理提示", "发送 生成 进度 意图分析", glyph = UiGlyph.Screen),
            SettingsEntry("diagnostics", "运行诊断", "最近一次请求", "接口 错误 失败 日志")
        ),
        "角色" to listOf(
            SettingsEntry("profile", "我的资料", "头像、ID、喜好和生日", "个人资料 节日 祝福", glyph = UiGlyph.Person),
            SettingsEntry("manage", "管理角色", "批量选择和删除", "角色列表", glyph = UiGlyph.Person),
            SettingsEntry("room-world-book","会话世界书","共享设定、会话专属条目和引用开关","群聊 世界线 关键词",glyph=UiGlyph.Folder),
            SettingsEntry("worldlines", "世界线", "创建、切换和重命名", "分支 剧情 关系环", glyph = UiGlyph.Folder),
            SettingsEntry("affinity", "好感", "开关、分数和分析", "量化 亲密度 好感度 关系 世界线 评分", glyph = UiGlyph.Person),
            SettingsEntry("relationships", "关系环", "查看和编辑人物关系", "角色关系 人物 世界线", glyph = UiGlyph.Person)
        ),
        "主动与动态" to listOf(
            SettingsEntry("online-quick", "在线批量开关", "一次开关多个角色", "快速开关在线主动 陪伴 通知 开启"),
            SettingsEntry("offline-quick", "离线批量开关", "一次开关多个角色", "快速开关离线主动 陪伴 通知 开启"),
            SettingsEntry("online-default", "在线默认规则", "时段和频率", "在线主动默认设置 节奏 模式 AI"),
            SettingsEntry("offline-default", "离线默认规则", "时段和频率", "离线主动默认设置 节奏 模式 AI"),
            SettingsEntry("moments", "动态", "互动、额度和回复节奏", "动态设置 评论 点赞 发动态 自动")
        ),
        "备份与恢复" to listOf(
            SettingsEntry("backup", "导出备份", "角色、聊天和记忆", "本地备份 迁移", !backupWorking, UiGlyph.Folder),
            SettingsEntry("restore", "恢复备份", "导入一份本地副本", "备份副本 导入 迁移", !backupWorking, UiGlyph.ArrowDown),
            SettingsEntry("reset-local", "清除本机数据", "只清这台设备", "清除所有数据 重置 KivotosChat", glyph = UiGlyph.Close),
            SettingsEntry("clean", "清理恢复副本", "删除导入的角色副本", "删除 清除", editable, UiGlyph.Close)
        )
    )).map { (section, entries) -> section to entries.filter { matchesSetting(query, section, it) } }
        .filter { (_, entries) -> entries.isNotEmpty() }
    BackHandler(onBack = ::back)
    Scaffold(topBar = { TopAppBar(title = { Text(category.ifBlank{"综合设置"}) },
        navigationIcon = { AppIconButton(UiGlyph.Back,"返回",onClick=::back) }) }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding).imePadding(), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)) {
            item {
                OutlinedTextField(query, { query = it.take(100) }, Modifier.fillMaxWidth(),
                    label = { Text("搜索设置") }, singleLine = true,
                    leadingIcon = { AppGlyph(UiGlyph.Search) },
                    trailingIcon = if (query.isNotEmpty()) ({ TextButton(onClick = { query = "" }) { Text("清空") } }) else null)
            }
            if (sections.isEmpty()) item {
                Text("没有匹配的设置，试试“模型”“角色”或“备份”。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if(query.isBlank()&&category.isBlank()){
                sections.forEach { (name,items)->item(key=name){if(name=="设备同步")AppRow(name,items.first().detail,true,UiGlyph.Cloud){open("device-sync")} else AppRow(name,items.take(2).joinToString(" · "){it.title}){category=name}} }
            } else sections.filter{query.isNotBlank()||it.first==category}.forEach { (section, entries) ->
                item(key = section) {
                    AppGroup(section) {
                        if (section == "备份与恢复" && backupWorking) {
                            Text("正在处理所选备份文件。", Modifier.padding(14.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        entries.forEachIndexed { index, entry ->
                            if (index > 0) HorizontalDivider()
                            AppRow(entry.title, entry.detail, entry.enabled, entry.glyph) { open(entry.id) }
                        }
                    }
                }
            }
        }
    }
}

