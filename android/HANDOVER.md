# KivotosChat 代码审查与优化交接文档

## 一、项目概况

- **包名** `com.mrfeng.kivotoschat`，Android 原生应用
- **技术栈** Kotlin + Jetpack Compose + Material3
- **规模** ~298 个 Kotlin 文件，~43,527 行；服务器 `server/server.py` ~9,950 行
- **核心文件** `ChatViewModel.kt`（6,958 行）、`ChatApp.kt`（1,621 行）
- **无 Git 版本控制**；编译使用 `JAVA_HOME=C:\Program Files\Android\Android Studio\jbr`，`--max-workers=1 --offline`，Kotlin daemon `-Xmx4096m`
- **尚未编译或运行测试**

---

## 二、已完成的修改

### 2.1 前端文案精简

| 文件 | 改动 |
|---|---|
| `AssistantModules.kt` | 重写 `hubModules`（7 组）和 `hubEntries`（~40 条），缩短标题和 detail，重排分组顺序。保留所有 `id` 和 `keywords`。 |
| `SettingsHome.kt` | 缩短条目标题/detail；合并「主动联系」+「动态」→「主动与动态」；「角色与个人资料」→「角色」。6 组→5 组。 |
| `CompanionWorkbenchScreen.kt` | 删除 3 个常驻 `ToolExplanation`（"如何使用这页"等）；状态数字收进一行；section 标题缩短；header「对话模式」→「对话」。 |
| `PresenceSettings.kt` | 删除独立 Text "下列开关自动保存到本机。"；强度/接管/后台/群聊说明全部缩短；section subtitle 精简。 |
| `MessageActions.kt` | 「这些选项影响什么？」下两段合并为一句。 |
| `AssistantHub.kt` | 行高 76→64、72→56，垂直 padding 14→10，列表更紧凑。 |
| `AppChrome.kt` | `AppGroup` 标题样式 `labelLarge` → `titleSmall`，层级更清晰。 |
| `ConversationDirectory.kt` | 会话卡片行高 88→76，垂直 padding 14→10。 |

### 2.2 主题色统一（浅色 + 深色）

| 文件 | 改动 |
|---|---|
| `ChatApp.kt` | 任务回执标记 `Color(0xFF245B86)` → `MaterialTheme.colorScheme.primary` |
| `DirectoryFilters.kt` | 右滑「置顶」蓝 / 「删除」红 / 「已读」绿 三个固定色 → `colors.primary` / `colors.error` / `colors.tertiary` |
| `TaskActivityBar.kt` | 进度条 `Color(0xFF428DFF)` → `MaterialTheme.colorScheme.primary`；移除 `import Color` |

> 舞台演出 `StageCinema.kt` / `StoryStageWindow.kt` / `RoleSocialUi.kt` 的固定色属于画面本身，未动。

### 2.3 互动演出解析加固

| 文件 | 改动 |
|---|---|
| `StructuredReply.kt` | 重写 `structuredReplyText`：以 `{` 或 `[` 开头的裸 JSON 原样返回；否则在全文中定位第一个 `` ``` `` 围栏并提取其中内容。修复模型在 JSON 前后加说明时被判「格式不对」的问题。 |

---

## 三、发现的 BUG 与潜在问题

### 3.1 — 严重：`structuredReplyText` 围栏解析太脆（已修复）

- **文件** `StructuredReply.kt`
- **现象** 互动演出、线性剧本、群聊回复等所有结构化路径都经过 `replyObject` → `structuredReplyText`。原实现只在整个字符串以 `` ``` `` 开头时才剥离围栏。但互动演出关闭了接口的 JSON 模式（`interactionApiConfig` 设 `jsonOutput=false`），模型经常输出形如：
  ```
  好的，这是本段互动：
  ```json
  {"events":[...]}
  ```
  ```
  因为 `.trim()` 后不以 `` ``` `` 开头，全文被直接传给 `JSONTokener`，必定抛异常 → `ReplyFormatException("角色正文JSON不完整或无法解析")`。修复重试也常因模型重复这种习惯而浪费全部 3 次机会。
- **已修复** 新版先检查是否以 `{` / `[` 开头（裸 JSON 原样返回），否则在全文中定位第一个 `` ``` `` 围栏并提取。已确认与 `ResultRecoveryTest` 锁定的测试用例兼容。

### 3.2 — 高：`parseInteractionPlan` 中 `speakerId` 缺失直接崩溃

- **文件** `InteractionModel.kt:55`
- **现象** `val id = e.getString("speakerId")` —— 若模型返回了 `"speaker"` 而不是 `"speakerId"`，或者完全缺失该字段，直接抛 `JSONException`。修复循环会把它当格式错误重试，但模型的习惯不会在重试中自动改变。同样的问题存在于 `GroupChat.kt:30` 的 `parseGroupReply`。
- **建议** 在 `parseInteractionPlan` 和 `parseGroupReply` 中加一层回退：`e.optString("speakerId", e.optString("speaker", ""))`，然后尝试按名字查找对应的 actor ID。不过这会稍微放宽校验，需要确认现有测试是否允许。
- **未修复**

### 3.3 — 高：`replyEvent` 类型不匹配时静默丢弃引用

- **文件** `InteractionModel.kt:69`
- **现象** `e.opt("replyEvent").let { (it as? Int)?.takeIf ... }` —— 模型返回字符串 `"0"` 时 `as? Int` 得到 `null`，引用被静默丢弃。不会崩溃，但用户看到的回复丢失了引用关系。
- **建议** 改为 `e.opt("replyEvent")?.let { (it as? Int) ?: (it as? String)?.toIntOrNull() }?.takeIf { ... }`
- **未修复**

### 3.4 — 中：线性剧本 `readStageChapter` 中 `stageFrame` 校验过严

- **文件** `StoryStage.kt:17`
- **现象** `require(data.opt("v") == 1)` —— 模型返回的 JSON 中 `v` 值如果是 `Long(1)` 而不是 `Int(1)`，引用相等性比较为 `false`，整个 beat 被判为 `null` → `stageFrame` 返回 `null` → `decodeStage` 报「缺少完整台词」。`org.json` 在解析时根据数字大小可能用 `Long` 而非 `Int`。
- **建议** 改为 `require((data.opt("v") as? Number)?.toInt() == 1)`
- **未修复**

### 3.5 — 中：`parseDialogueReply` 内部重复剥离围栏

- **文件** `ModeReply.kt:15`
- **现象** `parseDialogueReply` 自己做了一次 `removePrefix("```json").removePrefix("```").removeSuffix("```")`，然后再调用 `replyObject` → `structuredReplyText`，这是双重剥离。如果模型返回 `````json\n{"message":"```example```"}\n`````，外层的手动 `removeSuffix` 会先破坏微妙的嵌套结构。实际中发生概率低，但逻辑不干净。
- **建议** 去掉 `parseDialogueReply` 内部的手动围栏剥离，统一走 `structuredReplyText`。
- **未修复**

### 3.6 — 中：`ChatViewModel` 多处 `.last()` 无空守卫

- **文件** `ChatViewModel.kt` 行 1277、2786、2787、3788、5500、5575、5615、6843
- **现象** 多处对列表调用 `.last()` 而没有先检查 `isEmpty`。如果前置条件未能完全保证列表非空，就会抛 `NoSuchElementException`。例如 `messages.last().content`（行 1277）在空消息列表上崩溃；`value.assistantTasks.last().workflowId`（行 2786-2787）在没有任务时崩溃。
- **建议** 改用 `lastOrNull()` 并处理 null 路径，或者加显式的 `require(list.isNotEmpty())` 并给出有意义的错误消息。
- **未修复**

### 3.7 — 低：互动演出修复重试提示词可能追加失败的原始输出

- **文件** `InteractionEngine.kt:245-246`
- **现象** 修复重试时，将模型原始输出的前 4000 字符作为 assistant 消息追加到 prompt 中：`prompt = base + ApiMessage("assistant", raw.take(4000)) + ApiMessage("user", "修正上一份已完成草稿的JSON结构：${e.message}。...")`。如果原始输出就是一大段非 JSON 说明 + 围栏 JSON，模型看到自己的原始输出很可能继续重复同样的格式。`structuredReplyText` 的修复已缓解这个问题，但修复提示词本身可以更明确地要求「只返回 JSON，不要加解释」。
- **未修复**

### 3.8 — 低：浅色/深色主题下演出窗口 `StoryStageWindow.kt` 有固定色

- **文件** `StoryStageWindow.kt:122, 345`，`StageCinema.kt:72-81, 96-126`
- **现象** 演出窗口的场景标签、对话框背景、按钮色均为固定色值。这些属于画面设计（模拟视觉小说的暗色调），在浅色主题下仍然可用但视觉上偏重。如果有计划支持浅色演出主题，这些需要替换。
- **未修复**（属于设计意图，不是 BUG）

---

## 四、测试约束（修改时必须保留）

| 测试文件 | 锁定的文本 / 行为 |
|---|---|
| `UiRefreshTest.kt` | 断言文本：`"显示说明"`, `"综合设置"`, `"制作与产物"`, `"在线陪伴"`, `hubModules.first().description`（隐藏直到点击显示说明） |
| `HermesNativeTest.kt` | `hubEntries` id `hermes-native` 必须属于组 `"制作与产物"` |
| `ResultRecoveryTest.kt:50-51` | `replyObject("\uFEFF\`\`\`json\n{\"message\":\"\u4f60\u597d\"}\n\`\`\`")` 解析成功；`"{\"message\":\"a\"}{}"`, `"{\"message\":"`, `"[]"` 必须失败 |
| `MessageActionsTest.kt` | `structuredAttempts` 重试 3 次后仍失败抛 `ReplyFormatException` |
| 多个互动测试 | `"队列状态与操作"`, `"已切换为对话模式"` (assertDoesNotExist), `"阿罗娜"`, `"进入手机对话"`|
| `StoryStageTest.kt:690` | `"删除消息卡片，保留角色与聊天记录"` 必须与 `DirectorySwipeAction` 的 description 一致 |

所有 route ID、entry ID、`localAssistantRoutes` 集合不可改动，完整列表见会话摘要中的 Key Identifiers 部分。

---

## 五、待办事项

1. **编译与测试** — 所有修改都未经过编译或测试运行。优先级最高。
2. **补上 `speakerId` 回退逻辑** — 让 `parseInteractionPlan` 和 `parseGroupReply` 在找不到 `speakerId` 时尝试用角色名反查 ID。
3. **修复 `stageFrame` 中 `v` 字段的类型比较** — `(data.opt("v") as? Number)?.toInt() == 1`。
4. **清理 `parseDialogueReply` 重复围栏剥离** — 统一走 `structuredReplyText`。
5. **审查 `ChatViewModel` 中的 `.last()` 调用** — 补上空列表守卫。
6. **服务器端 `server.py` 完整审查** — 本次未完成，建议单独安排。
7. **剩余冗余文案** — `ConversationDirectory.kt` 和其他页面的长说明还有可以精简的地方。

