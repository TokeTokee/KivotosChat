<div align="center">

<img src="desktop/public/favicon.png" width="96" height="96" alt="KivotosChat Logo" />

# KivotosChat

**~~I~~ We can fix that**

一款跨平台 AI 角色对话、互动演出与双端文件/任务协作应用（Windows 桌面端 + Android 安卓端）

[![Latest Release](https://img.shields.io/github/v/release/TokeTokee/KivotosChat?color=E11D2E&label=Release)](https://github.com/TokeTokee/KivotosChat/releases)
![Platform](https://img.shields.io/badge/Platform-Windows%20%7C%20Android-09090B)
![Desktop](https://img.shields.io/badge/Desktop-Tauri%202%20%2B%20Vue%203-24C8DB)
![Android](https://img.shields.io/badge/Android-Kotlin%20%2B%20Compose-7F52FF)

[下载安装包 (Releases)](https://github.com/TokeTokee/KivotosChat/releases) · [快速上手](#快速上手) · [仓库结构](#仓库结构) · [从源码构建](#从源码构建) · [致谢与免责](#开源致谢与免责声明)

</div>

---

## 核心特性

- **沉浸式角色对话与群聊**：支持单聊、多角色群聊接话与角色朋友圈/资料页，支持批量导入 SillyTavern V3 角色卡 ZIP，并原生适配透明背景表情包与灯箱预览。
- **互动演出与世界线模式**：内置独立剧情与互动演出舞台，支持一键导入完整场景/立绘素材图集，并可开启严格世界线与角色在场状态追踪。
- **酒馆助手兼容层与脚本扩展**：支持导入兼容层与自定义脚本/角色卡，双端本地持久化容量上限提升至 **1 GiB**。
- **统一的助手与后端中心**：在一个界面集中切换本会话后端、一键全检所有助手在线状态，支持在任务卡片与文件卡片中**一键打开本地文件**：
  - **Wi-Fi 文件助手**：同局域网免服务器直连，手机与电脑互传文件并协作完成文档生成任务；
  - **高级 Wi-Fi 助手**：支持同 Wi-Fi 直连 `Wi-Fi 版 OpenClaw` / `Wi-Fi 版 Hermes`；
  - **服务器转发模式**：配合自建 Linux 服务端，支持跨网设备同步及 `OpenClaw（服务器）` / `Hermes（服务器）`。

---

## 快速上手

### 1. 下载成品安装包
前往 **[GitHub Releases](https://github.com/TokeTokee/KivotosChat/releases)** 按需下载：

| 附件 | 用途 |
| :--- | :--- |
| `KivotosChat_*_x64-setup.exe` | Windows 64 位电脑端安装程序 |
| `KivotosChat-*-release.apk` | Android 手机端正式签名安装包（Android 8.0+） |
| `Kivotos-Stage-Atlas.zip` | 互动演出素材图集（两端「互动演出 → 素材库 → 导入素材包」直接选择 ZIP） |
| 角色卡合集 ZIP | 109 张 V3 角色卡（在「新建会话 / 角色目录 ＋ → 从角色卡批量创建」直接选择 ZIP） |
| `tavern-helper.json` | 酒馆助手兼容层插件（在两端「插件助手 → 酒馆助手与脚本」直接导入，也位于仓库 `desktop/plugins/tavern-helper/tavern-helper.json`） |
| `KivotosChat-server.zip` | *(进阶)* Linux 自建同步/中转服务端部署包 |
| `KivotosChat-PC-Service.zip` | *(进阶)* Windows 主电脑远程任务接收器 |

### 2. 配置模型、脚本与双端协同
1. 打开客户端「设置 → 模型配置」，填入兼容 OpenAI 协议的 API 地址、API Key 和模型名称。
2. 如需运行酒馆脚本：在两端进入「插件助手 / 会话扩展 → 导入扩展或酒馆脚本」，先导入 **`tavern-helper.json`** 启用酒馆助手兼容层，再导入需要的脚本或带脚本的角色卡并开启开关即可。
3. 手机与电脑连接同一 Wi-Fi 后，打开「助手与后端中心」（安卓端位于「工具」页），配对后即可使用 Wi-Fi 文件助手或局域网直连版 OpenClaw / Hermes。
4. 如需跨网同步或公网远程执行电脑任务，可参考 Release 正文中的 Linux 服务端部署说明配置自建服务器与 HTTPS 反向代理。

---

## 仓库结构

```text
KivotosChat/
├── desktop/                # Windows 桌面端（Tauri 2 + Rust + Vue 3 + TypeScript）
│   ├── src/                # 前端界面与交互逻辑
│   ├── src-tauri/          # Rust 后端、本地文件/同步与系统集成
│   └── public/             # 静态资源与品牌图标
└── android/                # Android 客户端（Kotlin + Jetpack Compose）
    ├── app/                # 安卓主工程源码与资源
    └── server/             # Linux 同步与中转服务端源码
```

---

## 从源码构建

### Windows 桌面端 (`desktop/`)
环境要求：Node.js 20+、Rust 工具链、WebView2（Windows 10/11 通常已内置）。

```powershell
cd desktop
npm install

# 开发模式运行
npm run tauri dev

# 构建 Windows NSIS 安装包
npm run tauri build -- --bundles nsis
```

### Android 安卓端 (`android/`)
环境要求：JDK 17+、Android SDK（或直接使用 Android Studio 打开 `android/` 目录）。

```powershell
cd android

# 构建 Debug 包
.\gradlew.bat :app:assembleDebug

# 构建未签名 Release 包（需使用你自己的签名密钥对齐并签名）
.\gradlew.bat :app:assembleRelease '-Pkotlin.incremental=false'
```

---

## 开源致谢与免责声明

### 酒馆助手兼容层与二次开发声明
- 本项目提供的 `tavern-helper.json`（酒馆助手兼容层）及配套脚本支持，系参考 **SillyTavern** 与 **酒馆助手（Tavern Helper / JS-Slash-Runner）** 等社区公开接口规范进行的**第三方兼容适配与二次开发**，旨在让 KivotosChat 原生宿主能够运行常见的酒馆脚本、状态栏与模板，**并非 SillyTavern、酒馆助手或任何上游插件的官方版本，亦与原项目作者无官方隶属关系**。
- **问题反馈边界**：凡在本软件中使用兼容层出现的脚本报错、界面差异或功能异常，均属于本项目的兼容适配问题，**请在本仓库提交 Issue，请勿前往 SillyTavern、酒馆助手、MVU 等上游项目打扰原作者**。
- **上游致谢与开源许可**：
  - 本项目严格尊重并保留所有上游项目与开源库的著作权及原始许可协议（完整许可全文见 `desktop/plugins/tavern-helper/` 目录下的 `*-LICENSE.txt`、`可选脚本/第三方来源与许可.txt` 以及 `tavern-helper.json` 内置的 `licenses` 字段）；
  - 特别感谢 **SillyTavern** 社区、**酒馆助手（Tavern Helper）** 社区、**[MagVarUpdate (MVU)](https://github.com/MagicalAstrogy/MagVarUpdate)**（MIT License）、**[ST-Prompt-Template](https://github.com/zonde306/ST-Prompt-Template)** 以及 Vue、Pinia、jQuery、Lodash、EJS、Acorn、Showdown、YAML、Zod 等开源项目作者的贡献；
  - 若任何上游作者或权利人认为存在署名疏漏、许可协议冲突或希望下架相关文件，请联系仓库维护者，将在第一时间核实并修正或移除。

### 通用免责声明
1. **非官方与版权声明**：本项目为个人学习与兴趣开发的开源软件，与《蔚蓝档案 / Blue Archive》及其版权方（NEXON Games、Yostar 等）无任何官方关联。相关角色卡与演出素材仅限个人学习与非商业用途，版权归原作者及版权方所有；如涉及侵权请联系仓库维护者及时移除。
2. **AI 生成内容免责**：本软件不内置大模型服务，所有对话与文本均由用户自行配置的第三方大模型 API 生成，不代表开发者观点，请自行甄别其合法性与准确性。
3. **本地执行与网络安全提示**：文件助手、OpenClaw / Hermes、PC 任务接收器及自建服务端涉及本机目录读写与网络传输。请仅在可信局域网或做好 HTTPS 与强访问令牌保护的自建环境中使用，并妥善保管 API Key、服务令牌与个人重要文件备份。
4. **按“现状”提供（AS IS）**：本软件及配套工具包按“现状”免费提供，不附带任何明示或暗示的担保。因使用、配置错误、第三方脚本或第三方服务变动导致的任何直接或间接损失，均由使用者自行承担。
