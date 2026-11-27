package com.mrfeng.kivotoschat

internal fun normalizeMode(value: String) = if (value == "dialogue") "dialogue" else "story"
internal fun modeLabel(mode: String) = if (normalizeMode(mode) == "dialogue") "对话模式" else "剧情模式"
internal const val MODE_CHANNEL_CONTRACT =
    "模式由交流媒介决定。dialogue 模拟故事中用手机发送文字消息；当面说话、日常相处、见面和线下行动都属于 story，即使整段只有闲聊。"

internal fun modeInstruction(mode: String): String =
    (if (normalizeMode(mode) == "dialogue")
        "当前为对话模式：写角色在手机里实际发出的文字，只呈现消息本身。可以用文字报告自己的位置、约见或谈论剧情，不在消息里演出面对面场景。不要动作、表情或场景旁白，不用括号或星号描写动作，不加说话人标签。"
    else "当前为剧情模式：承接实际发生的线下互动。哪怕只有当面闲聊，也在此模式自然接话。可以描写角色动作、表情和场景；不替用户决定行动、台词或心理，让角色按自己的目标采取行动，把需要老师决定的事留给老师。") +
    MODE_CHANNEL_CONTRACT +
    "两种模式沿用同一世界线的关系和已确认经历。\n"
