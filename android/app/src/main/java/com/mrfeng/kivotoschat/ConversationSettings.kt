package com.mrfeng.kivotoschat

internal fun conversationSettings(role: Conversation, busy: Boolean, batchSeconds: Int): List<Pair<String, List<SettingsEntry>>> {
    val single = role.members.isEmpty() && role.interaction.kind != "world"
    val people = if (role.interaction.kind == "world") "自由世界" else if (single) "角色" else "群聊"
    return listOf(
        "对话与剧情" to buildList {
            add(SettingsEntry("send-delay", "连发等待", "当前 $batchSeconds 秒 · 点按切换", "合并 批量 发消息"))
            if (single) {
                add(SettingsEntry("mode-link", "对话与剧情联动", "模式切换建议和推进剧情的参考范围", "承接 推进 手机消息"))
                add(SettingsEntry("story-state", "剧情状态", "当前场景与人物动向", "地点 时间", !busy))
                add(SettingsEntry("story-cast", "剧情出场角色", "管理额外出场人物", "人物 名单", !busy))
                if (role.mode == "story") add(SettingsEntry("phone-message", "手动生成手机消息", enabled = !busy))
            } else {
                add(SettingsEntry(if (people == "自由世界") "interaction-settings" else "group-settings",
                    people + "设置", "成员与互动偏好", "群聊 进场 自由互动", !busy))
            }
        },
        "$people· ${role.name}" to buildList {
            add(SettingsEntry("role-avatar", "设置头像", aliases = "图片 资料", enabled = !busy))
            if (single && !role.temporary) {
                add(SettingsEntry("edit-role", "角色设定", "姓名、人物设定和开场白", "角色卡 人设", !busy))
                add(SettingsEntry("role-templates", "角色模板与语气示例库", aliases = "角色卡 语气 示例", enabled = !busy))
                add(SettingsEntry("replace-card", "升级 / 更换角色卡", "从 JSON 或 PNG 更新", "导入 角色卡", !busy))
                add(SettingsEntry("restore-card", "恢复上一版角色卡", enabled = !busy && role.previousCard != null))
                add(SettingsEntry("export-card", "导出角色卡", enabled = !busy))
            }
            add(SettingsEntry("remove-conversation", "删除$people", enabled = !busy))
        },
        "约定" to if (single && !role.temporary) listOf(
            SettingsEntry("appointments", "查看与管理约定", aliases = "预约 主动联系 计划 提醒", enabled = !busy)
        ) else emptyList(),
        "本地文件" to buildList {
            add(SettingsEntry("read-text", "读取文本文件", aliases = "打开 TXT JSON", enabled = !busy))
            add(SettingsEntry("export-text", "最新回复另存为文本", aliases = "导出 TXT 聊天", enabled = !busy &&
                roleConversationHistory(role.messages).any { !it.mine && it.mode == role.mode && canQuoteChatMessage(it) }))
        }
    )
}
