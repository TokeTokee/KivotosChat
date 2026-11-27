# 批量 ZIP 角色卡导入、选择性卸载、生日/节日策略、后台同步与文件传输助手工单

> **适用仓库**：Windows 桌面端（`C:\kivotosApp`）+ Android 移动端（`C:\ArduinoProject`）。
> **说明**：本文整合 8 项明确功能需求 + 4 项与本轮强相关的高价值顺手优化（标注为「顺手增强」），所有模块均基于当前双端真实代码路径编写，确保一次开发到位、双端行为对齐。

---

## 一、批量角色卡导入升级（支持 ZIP + 多格式文件夹 + 保留多选）

> **现状**：Windows（`src/cardBatch.ts`、`src/App.vue:1820-1858`）与 Android（`RoleCardBatch.kt`、`CardPreview.kt:12-69`）均已具备分页卡片编辑界面，目前仅支持多选 `.json`/`.png`。

### 1.1 支持直接选择 ZIP 与多格式自动识别

1. **文件选择器扩展（保留原有 `.json` / `.png` 多选）**
   - Windows（`src/App.vue:1836`）：`accept=".json,.png,.zip,application/json,image/png,application/zip,application/x-zip-compressed"`，支持一次选单个/多个 `.zip`、`.json`、`.png`（可混选）；复用已有 `src/boundedZip.ts`（`unpackBounded`，注意调高单包上限以容纳带头像的多角色 ZIP，如文件数上限 600、总解压上限 128 MiB，仍做 ZIP 炸弹与路径穿越防护）。
   - Android（`ChatApp.kt:236-238`、`RoleCardBatch.kt`）：`OpenMultipleDocuments()` 增加 `application/zip`、`application/x-zip-compressed`、`application/octet-stream`，使用流式 `ZipInputStream` 带条目数与字节数上限安全解包，在 `Dispatchers.IO` 执行并向 `RoleCardBatch` 汇报解析进度；队列继续由 `ViewModel` 持有，禁止写入 `rememberSaveable` / `Bundle`。
2. **多种打包结构兼容**
   - **结构 A（扁平角色卡包）**：如 109 张 V3 角色卡打包的 ZIP，根目录或任意子目录内直接放 `*.json` / `*.png` 角色卡，选完直接进入现有分页编辑界面，手机端无需先手动解压再全选。
   - **结构 B（按文件夹分组：JSON + 头像 + 简介）**：ZIP 内每个角色一个子文件夹（如 `星野/`），内含：
     - 角色卡本体：`*.json`（或内嵌角色卡的 `*.png`）
     - 头像图片：同文件夹内的 `.png` / `.jpg` / `.jpeg` / `.webp`（如 `avatar.png`、`头像.png`、或非角色卡图片）→ 自动读取并绑定为该角色的头像草稿
     - 角色简介/签名文本：同文件夹内的 `简介.txt` / `bio.txt` / `signature.txt` / `签名.txt`（UTF-8 纯文本，去首尾空白，上限 1200 字）→ 自动填入该角色的「简介」草稿
   - **结构 C（同目录同名配对）**：同一目录下存在 `白子.json` + `白子.png`（非角色卡图）+ `白子.txt`（或 `白子.简介.txt`），按去除后缀后的基础文件名自动配对绑定头像与简介。
   - 忽略系统垃圾条目（`__MACOSX/`、`.DS_Store`、`Thumbs.db`、0 字节目录条目）；损坏文件跳过并在顶部摘要中列出原因，不中断其余有效角色卡。
3. **【顺手增强】大批量队列防重复与快速定位**
   - **同名检测**：队列中与现有角色（同世界线）重名的卡片，顶部显示「已存在同名角色」提示标签，并提供一键**「跳过全部已存在」**快捷操作，避免 109 张合集反复导入产生重复角色。
   - **快搜 / 跳页**：当队列 ≥ 10 张时，在分页栏提供按名称快速搜索/页码跳转，方便在 100+ 张里直接定位某位角色。

---

## 二、角色「简介」改为 QQ 个人签名语义（不再塞入 `creator_notes`）

> **现状根因**：Windows `src/docText.ts:34` 将 `creator_notes` 截断塞进 `bio`（`bio: size('creator_notes', 160)`），导致角色简介卡片里显示 `【作品性质与版本】…【使用说明】…`；Android `ChatViewModel.kt:6607, 6631, 6649` 脚本接口也把 `creator_notes` 与 `contactCard.introduction` 混映射。

1. **导入解耦**
   - Windows（`src/docText.ts:34`、`src/cardBatch.ts`）与 Android（`CharacterCard.kt`、`RoleCardBatch.kt`）：导入普通 V2/V3 角色卡时，**不再**把 `creator_notes` 写入 `role.bio` / `contactCard.introduction`。
   - 「简介」定位为类似 **QQ 个人签名**：仅在用户手动填写、或文件夹/ZIP 中明确提供签名文本（如 `简介.txt` / `bio.txt` / `signature.txt`）或角色卡含专门签名扩展字段时填充；没有则**默认留空**。
   - `creator_notes` 单独保留在角色卡元数据/备注字段中（例如 `cardNotes` / `CharacterCard.notes`），仅在「卡片详情」与第 5 节的「记录 → 查看角色卡」中展示，不污染个人简介展示页。
2. **批量与单卡编辑统一**
   - Windows 批量导入卡片、Android `CardPreview.kt` 的 `CardDraft` 均补齐可选「简介（个人签名，可留空）」输入框，输入后正确写入 `role.bio` / `contactCard.introduction`，留空即保存为空字符串。

---

## 三、会话扩展支持「选择性卸载」（不再只能一键全卸）

> **现状**：Windows（`src/ChatExtensionSettings.vue:13,51`）与 Android（`ChatExtension.kt:267`）目前只有「卸载扩展及脚本」，一点即清空全部。

1. **将「卸载扩展及脚本」改为「选择卸载…」按钮**（双端一致）
   - 点击后弹出选择卸载弹窗（Windows 使用 `<dialog class="dialog">`，Android 使用 Material 3 `AlertDialog`），支持多选勾选卸载项：
     - **分组 1：已安装脚本（可多选，支持全选/反选）** — 列出每个脚本名称、归属（全局 / 角色专属 / 文件夹名）与启用状态，勾选后仅卸载所选脚本，保留其余脚本与兼容层。
     - **分组 2：酒馆助手兼容层本身** — 可单独选择「仅卸载兼容层（保留脚本列表，待重新导入兼容层后恢复）」或「卸载兼容层及全部脚本」。
     - **【顺手增强】可选勾选「同时清理所选项目的本地存储数据（变量/文件）」**（默认勾选，避免残留垃圾，同时允许只想重装脚本但保数据的用户取消勾选）。
   - 点「确认卸载」前清晰列出本次将被移除的项数与范围；执行完毕等待清理完成后给出明确的反馈提示（同时修掉桌面端 `cleanExtensionData` 静默 fire-and-forget 导致无结果提示的问题）。
   - 即使仅剩孤立脚本而未安装兼容层，也应允许进入选择卸载。

---

## 四、检查并修复「使用强度（Base）」与生日/节日主动联系规则

> **现状实查**：
> - **Android**：`base` 挡位（`allowsProactive = intensity != "base"`）目前在 **4 处**彻底拦截了生日与节日主动联系：`ChatViewModel.kt:1470`（不注册 `greeting`）、`1478`（不执行）、`1567-1570`（主动取消并写「Base 已暂停主动祝福。」）、`7279`（`checkOutreach` 入口直接 return）。
> - **Windows**：`src/companion.ts:97-98`、`src/cloudCompanion.ts:50,151`、`src/CompanionSettings.vue:110` 在 `base` 挡位下禁用全部主动联系与配置控件，且尚未接入生日/节日主动联系。
> - **Pro 服务端（`server/server.py`）**：目前无生日/节日或 `usage_intensity` 逻辑，由客户端本地负责。

### 4.1 明确规则（双端一致，彻底解除 `base` 对生日的误杀）

1. **生日主动联系：永不取消**
   - 无论使用强度处于 **`base` / `plus` / `pro`** 哪一挡位，只要用户配置了生日，**生日主动联系均不可取消**，始终照常触发。
   - Android 需解除上述 4 处门控中对「生日祝福（`occasion == birthday`）」的拦截：
     - `ChatViewModel.kt:7279`（`checkOutreach`）：即使 `!appPreferences.allowsProactive`，仍需放行进入 `checkStoryLife()` 检查生日/已开启的节日任务（但不跑普通随机主动私聊）。
     - `ChatViewModel.kt:1470, 1478, 1567-1570`：区分任务类型/场景（`birthday` vs `festival`），`birthday` 永远放行，不再取消为「Base 已暂停主动祝福」。
     - UI（`UserProfile.kt`、`PresenceSettings.kt`）：移除关闭生日主动联系的开关或固定开启并注明「生日主动联系在所有使用强度挡位下均自动保留，不可取消」。
2. **节日主动联系：按使用强度每一挡位独立可选**
   - 新增分挡位配置（双端模型 & 持久化对齐）：
     - 例如 `festivalGreetingByIntensity: { base: boolean, plus: boolean, pro: boolean }`（建议默认：`base: true` 或按原 `festivals` 值迁移，`plus: true`，`pro: true`）。
   - 在使用强度设置界面（Android `PresenceSettings.kt` + Windows `CompanionSettings.vue`）的 **`base`、`plus`、`pro` 每一个挡位** 下，都提供一个独立的开关 **「允许节日主动联系」**（切到 `base` 时该开关也必须可编辑，不得被 `<fieldset :disabled="draft.intensity==='base'">` 锁死！）。
   - 调度判定：当今天命中节日时，读取**当前生效使用强度挡位**对应的节日开关；开启则照常发送，关闭则跳过节日问候（仍不影响生日问候）。
3. **Windows 端补齐同步/设置对齐**
   - 核对 Windows 端用户生日/节日配置与 `CompanionSettings.vue`：确保 `base` 挡位下「生日主动联系（始终开启）」和「各挡位节日主动联系开关」可见可配，并随设备同步与 Android 保持一致。

---

## 五、「查看最终发送 RAW」移入「记录」页 + 「记录」页新增「搜索角色并查看角色卡」

### 5.1 统一收口 RAW 查看入口

- **Windows**：
  - 从聊天页模型弹窗 `modal === 'chatModel'`（`src/App.vue:1810-1813`）移除「查看最终发送 RAW」按钮，让聊天工具栏更清爽。
  - 在「设置 → 记录」（`src/App.vue:1729-1731`）中清晰展示「最终发送与接收 RAW」（默认提供「发送的请求」「收到的回复」标签切换、刷新、清空此栏，不再隐藏入口）。
- **Android**：
  - 从聊天顶栏模型/楼层菜单（`ChatApp.kt:988`）移除「查看最终发送 RAW」菜单项。
  - 在「设置 → 记录」（`SettingsHome.kt:41-45`）的「API 原始请求与回复」中支持默认切换「发送的请求（最终发送 RAW）」与「收到的回复」，并保留清空与刷新（出错弹窗里的快捷「查看 RAW」可保留以便排错）。

### 5.2 「记录」页新增「角色卡查看（支持搜索角色）」

- 在双端「设置 → 记录」页新增 **「角色卡记录 / 查看角色卡」** 入口（排除群聊与「文件传输助手」）：
  - 顶部带**搜索框**，支持按角色名称（及世界名）实时搜索过滤。
  - 点击任意角色后展示该角色的完整只读角色卡视图：
    - 角色名称、头像、所属世界、个人简介（QQ 签名，未设则显示「未设置」）
    - 角色设定（人设）、开场白（及备用开场白）
    - 绑定世界书条目预览（如有）
    - **作者备注（`creator_notes`）**（如有，正好承接不再塞进个人简介的版本与使用说明）
  - **【顺手增强】** 底部提供「复制设定」「导出 JSON 角色卡」和「前往聊天」快捷按钮。

---

## 六、Android 后台持续同步保活（Pro 服务器 / Wi-Fi 不断连）

> **现状根因**：Android 目前没有任何 `DeviceSync` 前台服务，同步轮询挂在 Compose `LaunchedEffect(vm.foreground, ...)`（`ChatApp.kt:97-106`），且 `ChatViewModel.kt:5078, 5084, 5101, 5104` 在 `!foreground` 时直接中断同步，导致 App 切后台立即断连停摆。

1. **新增 `DeviceSyncService` 前台服务**
   - 在 `AndroidManifest.xml` 注册 `DeviceSyncService`（沿用已有 `FOREGROUND_SERVICE_SPECIAL_USE` + `PROPERTY_SPECIAL_USE_FGS_SUBTYPE`，避开 Android 15 `dataSync` 6 小时强制超时限制；已有 `FOREGROUND_SERVICE` / `WAKE_LOCK` / `POST_NOTIFICATIONS` 权限）。
   - 显示低打扰常驻通知（标题如「KivotosChat 后台同步中」，副标题显示当前连接方式：Wi-Fi 直连 / 服务器中继，以及最近同步状态），通知栏附「停止后台同步」操作按钮。
   - 在活跃传输窗口内合理持有短暂 `PARTIAL_WAKE_LOCK` / `WifiLock`，空闲轮询时释放并适当拉长后台心跳间隔以省电。
2. **解耦同步轮询与 Activity 前台生命周期**
   - 在设备同步页提供「后台保持同步」开关（当已连接 Pro 服务器或已启用 Wi-Fi 同步时默认开启或一键开启，用户可随时关闭）。
   - 当服务运行时，将 `ChatViewModel.kt:5078, 5084, 5101, 5104`（及 `receiveCloud` 必要同步路径）的 `foreground` 判断改为 `foreground || backgroundDeviceSyncRunning`，确保切后台、锁屏或切去别的 App 传文件时，正在传输的文件与消息**不中断**，且后台仍能持续收发。
   - **关键约束**：后台同步轮询期间**绝不**调用 `ExtensionTransfer.reconcile()`（其内部会创建主线程 `WebView`），避免后台崩溃或耗电；当用户暂停同步、取消配对或关闭开关时自动 `stopSelf()` 彻底退出服务。
   - 启动前景服务时做好 `ForegroundServiceStartNotAllowedException` 捕获与回退（与 `OnlineOutreachService` 保持一致模式）。

---

## 七、设备同步页新增「Wi-Fi 同步插件」按钮（默认不同步插件）

> **现状**：双端目前把 `"addons"` 放在 `SyncScopeEditor` 里，一旦勾上就会在每次 Wi-Fi 和 Pro 服务器同步时自动跑插件同步。

1. **默认彻底关闭自动插件同步**
   - 双端日常自动同步（Wi-Fi 定时轮询、Pro 服务器中继、普通「立即同步」）**默认均不同步插件**，不再把 `"addons"` 暴露在常态 `SyncScope` 自动同步项中，且在服务端中继（`cloud === true`）路径明确屏蔽 `addon/*`。
2. **新增显式手动按钮「Wi-Fi 同步插件」**（对齐已有「通过 Wi-Fi 同步素材」实现）
   - Windows（`src/DeviceSyncSettings.vue`）与 Android（`DeviceSyncPage.kt`）：在「设备同步」页新增 **「Wi-Fi 同步插件」** 按钮（配简短说明：「默认不同步插件；仅在局域网 Wi-Fi 连通时点击此按钮手动同步双端会话扩展与脚本」）。
   - 点击后：
     1. 校验局域网 Wi-Fi 直连可达（非纯中继模式且对端在线，不通则给出清晰提示）；
     2. 启动一次性的局域网插件同步会话（仅同步本轮 `addon/*` 与脚本存储，传输完成后自动结束会话并回到「默认不同步」状态）；
     3. 同步完成后提示结果，并沿用既有安全机制（对端下发的新/改脚本默认不自动授予敏感权限，需用户核对启用）。

---

## 八、新增默认系统联系人：「文件传输助手」

1. **双端固定身份与自动内置**
   - 定义双端完全一致的固定系统 ID（例如 `id = "kivotos-file-transfer-assistant"`，位于 `base` 世界，名称固定为 `文件传输助手`，专属文件传输图标头像，固定 `dialogue` 模式）。
   - 新用户首次启动与老用户升级加载时均自动确保该联系人存在（置顶或固定排在联系人/会话顶部），**禁止删除、禁止归档/改名/拉入群聊/复制到分支世界**。
2. **纯传输、零模型调用（严格隔离所有 AI 与扩展链路）**
   - **无需配置任何 API 模型即可随时发送**：用户可在「文件传输助手」中直接发送文字、链接、图片、表情与各类文件/附件，消息与文件立即落库并触发双端同步（支持 Wi-Fi 直连与 Pro 服务器同步）。
   - **以下全部模块必须跳过「文件传输助手」**（使用统一判断函数 `isFileTransferAssistant(role)`）：
     - 严禁调用任何 LLM 模型、附件自动分析/AI 提问、推进、重试、改写、舞台模式、斜杠指令；
     - 严禁运行记忆提取、历史重建、关系圈、朋友圈互动、主动联系、生日/节日祝福、云端托管与 QQ 绑定；
     - 严禁挂载任何酒馆助手脚本、请求钩子、内联面板、控制台按钮或暴露给 `characters.*` 脚本接口；
     - 聊天界面隐藏模型选择、剧情模式切换、推进/重生成、角色设置/记忆/世界书等无关按钮，保持极简纯粹的传输体验。
3. **【顺手增强】文件传输助手实用快捷操作**
   - 文本消息提供一键「复制」按钮；文件卡片保留一键打开/保存（不展示「让角色阅读并回复」）；
   - 右上角提供「清空传输记录」按钮（带二次确认，仅清消息列表、不删联系人本身）。

---

## 九、验收清单与收尾要求

1. **批量导入与简介**：
   - 双端直接选择包含 109 张 V3 角色卡的 ZIP，流畅进入分页编辑界面，无 OOM / `TransactionTooLargeException`；测试「文件夹格式（JSON + 头像 PNG + 简介 TXT）」自动绑定头像和简介；测试普通角色卡导入后「简介」为空、`creator_notes` 不再污染简介。
   - 验证原有 JSON / PNG 多选、翻页保留草稿、删卡二次确认、取消不落库、全部确定批量创建、同名检测与跳页全部正常。
2. **选择性卸载**：
   - 双端可只勾选删除部分脚本而不卸载兼容层，或仅卸载兼容层保留脚本，或全量卸载并可选清理存储。
3. **生日/节日与使用强度**：
   - 双端切换至 `base` 挡位时：生日主动联系依然正常触发且不可关闭；`base` / `plus` / `pro` 每一档都可独立开关节日主动联系并按当前挡位生效。
4. **记录页与角色卡查看**：
   - 聊天顶栏/模型弹窗不再出现「查看最终发送 RAW」，在「记录」页可查看发送/接收 RAW；在「记录」页可搜索角色并查看完整角色卡（含 `creator_notes`）。
5. **后台同步与 Wi-Fi 插件同步**：
   - Android 切后台/锁屏期间，Wi-Fi 与 Pro 服务器同步持续收发不中断；关闭后台同步或断开后 `DeviceSyncService` 彻底停止不驻留。
   - 日常同步不触发插件同步；点「Wi-Fi 同步插件」后通过局域网完成双端插件同步，结束后自动回归不同步状态。
6. **文件传输助手**：
   - 双端在**未配置任何模型**的情况下，在「文件传输助手」互发文字与文件均零报错、零模型请求（抓包/RAW 验证 0 API 调用），并在另一端正常同步收到。
7. **回归与收尾（严守 `AGENTS.md`）**：
   - 补齐双端单元测试，全量回归（Windows 前端、插件、Rust、Android 单元与必要模拟器实测）通过并打包更新最新成品归档目录。
   - 测试结束后关闭本次启动的 Android 模拟器、ADB、测试服务与重型构建进程，核对均已退出，保留用户原有进程与设备。
