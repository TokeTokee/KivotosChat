# 兼容「直接依赖酒馆本体」的脚本：现状与方案

结论：**能适应一部分，但要补一层"酒馆本体 shim"**。适不适合，取决于脚本用的是哪一层 API。

## 一、先分清三类依赖

| 依赖层 | 例子 | 现在能否用 |
| --- | --- | --- |
| 模块导入 `/script.js`、`/scripts/extensions.js`、`/scripts/popup.js` | `import { getContext, eventSource } from '../../../script.js'` | 大部分可用，路径已映射 |
| `SillyTavern.getContext()` 的字段 | `ctx.chat`、`ctx.saveChat`、`ctx.name1`、`ctx.eventSource` | 子集可用 |
| 酒馆全局对象 | `extension_settings`、`oai_settings`、`power_user`、`chat_metadata`、`event_types`、`this_chid`、`saveSettingsDebounced` | **多数缺失** |
| 酒馆服务端接口 | `/api/settings/get`、`/api/secrets/*`、`/api/images/*` | 多数返回 501 |
| 整站 DOM / 主题 / 扩展目录 | `#extensions_settings2` 布局、`renderExtensionTemplateAsync` | 显示可以，布局不可控 |

## 二、现状盘点（已具备）

- 模块映射：`/script.js`（`getRequestHeaders`、`getContext`、`eventSource`、`event_types`、`name1/name2`）、`/scripts/extensions.js`（`loadExtensionSettings`、`extension_settings`、`writeExtensionField`）、`/scripts/st-context.js`、`/scripts/popup.js`、`/scripts/i18n.js` 及常用 SlashCommand 类。
- 上下文：`chat`、`saveChat`、`eventSource`、`extensionSettings`、`chatMetadata`、`name1/name2`、`substituteParams`、`generateQuietPrompt`、`characters`、`characterId`、`groupId`、`messageFormatting`、`uuidv4`、`getCurrentLocale`、`isMobile`。
- 镜像 DOM：`#chat`、`.mes[mesid]`、`#send_form`、`#send_textarea`、`#send_but`、`#extensions_settings(2)`、`#extensionsMenu`、`#leftSendForm`、`#rightSendForm`。
- 事件：`tavern_events`（`message_received` 等）与 `eventSource.on/once/emit`。

## 三、缺口清单（按出现频率排序）

### 3.1 全局对象（最影响兼容性）

很多酒馆扩展不 import，直接用全局：

| 全局 | 用途 | 建议实现 |
| --- | --- | --- |
| `extension_settings` | 扩展自己的设置对象 | 指向 `ctx.extensionSettings`（按扩展名分命名空间） |
| `event_types` | 事件名映射 | 指向 `tavern_events` 同款表 |
| `chat_metadata` | 会话元数据 | 指向 `ctx.chatMetadata` |
| `name1` / `name2` / `this_chid` / `characters` | 当前身份与角色列表 | 由 `host.current` + `api.getCharacterIds()` 生成只读对象 |
| `saveSettingsDebounced` / `saveMetadata` / `saveChat` | 保存 | 指向 `ctx` 上对应方法 |
| `getRequestHeaders` | 请求头 | 返回 `{ 'Content-Type': 'application/json' }` |
| `substituteParams` | 宏替换 | 已有 `ctx.substituteParams`，挂全局 |
| `oai_settings` / `power_user` | 采样与界面设置 | 只读最小对象：`{ openai_model, temp_openai, openai_max_tokens, max_context }` 等，值取宿主当前配置 |
| `generateQuietPrompt` | 后台生成 | 已有 `ctx.generateQuietPrompt`，挂全局 |
| `setExtensionPrompt` / `getExtensionPrompt` | 深度注入 | 已有 `ctx.setExtensionPrompt`（仅 in_chat） |
| `renderExtensionTemplateAsync` | 扩展模板 | 用 30 行的 `{{key}}` 替换实现，不引入新依赖 |

### 3.2 模块导出补全

`/script.js` 追加导出：`oai_settings`、`power_user`、`chat_metadata`、`saveSettingsDebounced`、`saveMetadata`、`substituteParams`、`generateQuietPrompt`、`this_chid`、`characters`、`extension_prompt_types`。
`/scripts/extensions.js` 追加：`renderExtensionTemplateAsync`、`saveMetadata`。

### 3.3 服务端接口

按实际脚本补，优先级：

1. `/api/settings/get`、`/api/settings/save` → 映射到本机插件设置；
2. `/api/characters/edit`、`/api/characters/edit-attribute` → 已有角色写入接口；
3. `/api/secrets/*` → 不实现，明确返回 403 并提示"依赖密钥接口的扩展不可用"；
4. `/api/images/*`、`/api/openai/*` → 不实现。

### 3.4 UI 槽

`#extensions_settings2` 现在是镜像节点，脚本插进去的控件能显示但没有布局；改成真正的挂载区（参考 `mountControl('settings')`），让扩展的设置面板可以直接渲染。

## 四、实施顺序

1. **全局 shim（半天）**：新增 `st-shim.mjs`，在 `activate()` 末尾把这些全局挂到 frame 的 `globalThis` 与 `window` 视图上；只读对象用 `Object.freeze`，需要写的（`extension_settings`）用 Proxy 转 `ctx.extensionSettings`。
2. **模块导出补全（两小时）**：改 `module-linker.mjs` 的映射表，让 `import { oai_settings } from '/script.js'` 这类写法能解析。
3. **能力探测（一天）**：脚本启动后前 5 秒用 Proxy 记录访问了但没定义的全局/属性，在诊断里列"缺失能力"，以后换脚本不用猜。
4. **服务端映射（按需）**：先做 settings 与 characters 两组，其余返回明确错误。
5. **UI 槽（一天）**：`#extensions_settings2` 升级为真实挂载区。

## 五、做不到的边界（写进兼容说明）

- 依赖酒馆整站 CSS、主题变量、任意选择器布局的扩展；
- 依赖酒馆 Node 服务端、密钥接口、第三方后端的扩展；
- 依赖其它扩展的私有服务、而那个扩展本身跑不起来的；
- 需要真实 `renderExtensionTemplateAsync` 复杂模板（partials、helpers）的扩展——只支持简单的 `{{key}}`。

## 六、验收

1. 一个只 `import` 自 `/script.js` 的扩展能加载并运行；
2. 使用 `extension_settings` / `event_types` / `chat_metadata` 全局的扩展能保存设置并在重启后恢复；
3. 能力探测能报出缺失的全局名；
4. 依赖 `/api/secrets/*` 的扩展得到明确提示，而不是静默失败。
