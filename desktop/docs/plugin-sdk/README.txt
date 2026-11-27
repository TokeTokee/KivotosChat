KivotosChat 请求插件开发指南 · Windows 0.1.57 / Android 1.0.96

快速开始
打开「设置 → 插件 → 插件助手」，点击「导入插件」选择 JSON，再手动启用。发起一轮普通角色私聊或群聊，然后在插件助手刷新最近请求。SDK 中的 example.chat-budget.json 可直接导入，example.chat-hook.json 演示两个 JS 回调。两个客户端各自保存开关与安装顺序。

1. 接入点和调用顺序
用户发送消息 → 应用组装世界书、记忆、上下文和本轮消息 → 读取本次启用插件列表 → 依次应用每个插件的 effects 和 beforeRequest → 原生 HTTP 客户端添加/保管认证并实际发送 → 解析供应商响应或汇总流 → 依次调用 afterResponse → 应用解析角色正文、分段、展示和存储。
这是本应用角色模型请求的传输拦截接口。覆盖标记为角色聊天的首轮生成，包括普通手机对话、剧情对话与群聊。演出备稿、格式修复、自动记忆、模型列表、设备同步、文件传输以及 OpenClaw/Hermes 工具桥有各自的调用协议。后台服务器也不会读取客户端插件。
每阶段按安装顺序执行。下一插件看到上一插件已经应用的结果。同 id 更新保留顺序和开关，新安装默认关闭。正在进行的请求使用开始时的清单快照。

2. 清单
使用 UTF-8 JSON，整份文件不超过 16 KiB，最多安装 32 份。id 使用 1–64 个小写字母、数字、点、下划线或短横线。name 为 1–80 个字符，version 为 1–32 个 UTF-8 字节。清单的未知字段会被拒绝。具体可导入示例和机器可读的 manifest.schema.json 随 SDK 发布，字符数之外还需满足字节限制。
v1 通过 effects 声明参数。maxTokens 为 1–32768 的整数，对应请求体 max_tokens。traceFinish 为布尔值，开启后可查看结束原因和接口提供的用量。nativeThinkingMode 为 preset、allow 或 forbid，仅在适用的官方 DeepSeek 请求中调整原生思考。preset 恢复该次请求原设定。
v2 使用 hooks，至少声明 beforeRequest、afterResponse 中的一个。effects 可省略。每个脚本是一个同步 JavaScript 函数体字符串，最多 12000 个 UTF-8 字节。不要包 export、函数声明或 HTML 标签。用 return 返回补丁，return null 或不返回表示沿用当前值。

3. beforeRequest(event)
event.phase 是 "beforeRequest"，event.method 是 "POST"，event.resource 是 "chat/completions"。event.body 是即将发送的 JSON 快照。model 为实际请求模型 ID，messages 为有序数组，元素含 role 和 content，stream 为布尔值，response_format、thinking、max_tokens 等字段因请求而异。不要假定最后一条是用户发言，群聊末尾可能有系统格式说明。读取最近用户发言可用 event.body.messages.slice().reverse().find(m => m.role === 'user')。
返回对象中的字段将覆盖原请求。可用 temperature（0–2）、top_p（0–1）、max_tokens（1–32768 整数）、messages（完整替换数组）。messages 为 1–100 项，每项只接受 role 与字符串 content；role 可取 system、user、assistant，正文合计最多 240000 个 UTF-8 字节。修改单条应复制其余消息及顺序。直接修改 event 对象需要再返回相应字段才会生效。未知字段、非法值将使整个补丁被跳过。
例：return {top_p: 0.9};
例：const rows = event.body.messages.map(m => ({...m, content:m.content.trimEnd()})); return {messages:rows};

4. afterResponse(event)
event.phase 是 "afterResponse"。event.model 为请求模型 ID。event.text 是已经解出 choices[0].message.content 的完整正文，不含供应商 HTTP 外层。流式回复在此时已收齐。启用此类脚本时，Android 会等待脚本完成再交付本次正文。
可返回 {text: 新正文}。text 须为非空字符串，最多 200000 个 UTF-8 字节。接口错误、取消或未取得有效正文时没有成功回调。保留应用要求的结构：例如剧情正文可能是含 story、phoneMessage、sceneUpdate 的 JSON，群聊可能含 messages、speakerId 等。只改想改的字段，保留未识别字段和角色 ID。不要把完整 JSON 包装成 Markdown 或把多名角色改成单条字符串。
例：const s=event.text.trim(); return s===event.text ? null : {text:s};
要编辑剧情结构时，可在 try 内 JSON.parse(event.text)，检查 typeof obj.story === 'string' 再改动并 JSON.stringify，解析失败返回 null。

5. 运行模型和排查
Windows 使用嵌入式 QuickJS，Android 使用系统 WebView 提供的独立 JavaScriptSandbox（支持情况取决于系统 WebView）。每次回调使用独立环境，不能通过全局变量跨请求保存状态。支持同步 ECMAScript 计算和 JSON，回调不能发起新的 fetch 请求、读取设备文件、DOM、密钥或系统代理配置。Windows 脚本预算 350 ms，Android 每次求值等待最多 500 ms，首次启动服务另计。请避免大型计算、定时器、Promise 和 async 函数。
脚本语法错误、超时、未支持的运行时或无效补丁会跳过该次回调，聊天继续。回到插件助手刷新「脚本诊断」，可看到最近一次失败的插件 ID 与阶段。traceFinish 是传输诊断，不会存储完整聊天正文。若提供商拒绝可选字段，关掉相应插件再测试。
SDK 离线示例测试：在解压的 SDK 目录运行 node check-example.mjs，读入 events.json，验证前后两个钩子的返回值。它检验样例的逻辑；设备端验收还应导入、启用、发送、禁用、再次发送，并检查各自的诊断。

6. 对照一次 HTTP 交换
下列记录省略长提示词和认证，使用示例角色编号。请求行通常是 POST /v1/chat/completions，路径前缀由供应商地址决定。
请求体示例：{"model":"my-chat","stream":false,"messages":[{"role":"system","content":"请返回本轮角色回复。"},{"role":"user","content":"明天见"}]}
服务商非流式响应示例：{"model":"my-chat","choices":[{"finish_reason":"stop","message":{"role":"assistant","content":"明天见！"}}],"usage":{"total_tokens":52}}
afterResponse 收到 {"phase":"afterResponse","model":"my-chat","text":"明天见！"}。替换回答应返回 {"text":"明天见。"}，不要返回 choices、HTTP Response 或对话气泡对象。
结构化返回时，content 本身是一段序列化的 JSON 字符串。手机普通私聊可能使用 {"message":"晚安"}，剧情使用 {"story":"她挥了挥手。","phoneMessage":"","sceneUpdate":null}，群聊示例为 {"messages":[{"speakerId":"member-a","text":"明天见。"},{"speakerId":"member-b","text":"我会准时到。"}]}。这些是说明边界的例子，真正的成员、字段和条数以该轮系统消息为准。桌面普通聊天也可返回纯文本。想兼容两端时应同时处理纯文本和 JSON 两种正文。
Android 收到 SSE 时从 choices[].delta.content 组装片段，afterResponse 每个完整回答只运行一次。供应商公开返回的 reasoning_content 映射为 reasoning；授权头、原始 HTTP Response 和原始 SSE 分片不会传入。发送 API 请求时通过应用自己的 API 配置选择供应商、地址与密钥。

7. v2 传输扩展（最低版本 Android 1.0.96 / Windows 0.1.57）
beforeRequest 额外提供 url、headers、seq、lastPatchId。url 为最终请求地址，适合用来识别提供商。headers 的键为小写，包含 accept、content-type 和之前插件设置的扩展头。授权头、Cookie 与密钥不向脚本开放。脚本使用字符串方法匹配地址，两端的独立 JS 引擎均不保证提供浏览器 URL 类。
在清单 effects 中声明 "headerPatch":true 后，可通过返回 headers 对象写入 X-Session-Salt、X-Effort-Level、Effort-Level 或 EFFORT_LEVEL。名称大小写不敏感，值为 1–256 个可打印 ASCII 字符。扩展头是否生效取决于供应商；这些头不会自动转换为请求体的 reasoning_effort。
在 effects 中声明 "toolPatch":true 后，可以返回 tools 和 tool_choice。tools 为 1–16 个 OpenAI function 定义，序列化后最多 32768 字节。函数名应唯一，限 1–64 个英文字母、数字、下划线和短横线。parameters 是 type 为 object 的 JSON Schema。tool_choice 可为 none、auto、required，或指向已声明函数的 {"type":"function","function":{"name":"函数名"}}。同一字段以后安装的插件为准；原补丁仍按整体校验。
本接口用于让模型提交结构化结果。正常完成的单个 tool_calls 响应会将 function.arguments 中的完整 JSON 对象作为正文交给 afterResponse，再进入该会话原有的私聊、群聊或剧情解析器。设计参数时请匹配该模式实际需要的字段。Android 支持分片返回。此处不会执行模型指名的本机工具；服务商拒绝、未完成调用和不完整的参数仍走错误处理。
afterResponse 另提供 seq、toolCalls（原始 OpenAI 调用数组或空数组）、reasoning（供应商响应中公开提供的 reasoning_content 字符串，没有时为空串）。可返回 text、reasoning 或两者。reasoning 可设为空串以清除传给后续插件的值，每段返回值上限 200000 个 UTF-8 字节。它只在本次钩子链中流转，聊天界面只使用 text。
seq 是本进程内的请求序号。一次请求的前后钩子共享序号；新请求会取新序号。每个插件可在成功的 beforeRequest 补丁中返回 patchId（1–128 个 UTF-8 字节）。下次 beforeRequest 在 lastPatchId 中读取最近成功提交的标记，初值 null。标记按插件 ID 隔离，跨会话共用，重启或卸载后清空。并发请求按钩子实际运行顺序更新。标记表示本机已应用补丁；服务商是否收到或接受请求要看实际响应。
示例：return {patchId:String(event.seq),headers:{"X-Session-Salt":"demo-session"}};
SDK 内的 example.structured.json 展示一条完整的工具返回链路。端点不支持 tools 时，请在脚本中按 event.url 选择适用范围。

可复制并导入的脚本示例
{
  "schema": "kivotos.plugin.v2",
  "id": "example.chat-hook",
  "name": "角色请求与回复示例",
  "version": "1.0",
  "effects": {
    "traceFinish": true
  },
  "hooks": {
    "beforeRequest": "const rows = event.body.messages;\nif (!rows.some(m => m.role === 'user')) return null;\nreturn { top_p: 0.9 };",
    "afterResponse": "const original = event.text;\nconst clean = original.trim();\nreturn clean === original ? null : { text: clean };"
  }
}
