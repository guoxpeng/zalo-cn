# Zalo中文增强模块（com.zalocn）

> Zalo 界面汉化 + 聊天消息实时翻译 + 撤回消息原文还原的 Xposed 模块。界面越南语/英文一键中文化，越南语消息自动译成中文，输入中文点「译」即可翻成越南语，对方撤回的消息能看到原文。

[![Build APK](https://github.com/guoxpeng/zalo-cn/actions/workflows/build.yml/badge.svg)](https://github.com/guoxpeng/zalo-cn/actions/workflows/build.yml)

**当前版本：v3.0.45**（完整变更见 [RELEASE_NOTES_v3.0.45.md](RELEASE_NOTES_v3.0.45.md)）

> ⚠️ **Zalo 26.12.02.r1 适配与架构说明**：已适配最新 Zalo `26.12.02.r1`（消息类 `j84`、布局上下文 `w64`、静态工厂 `d0,s5`）。源码已重构为分层单 DEX 架构（`com.translationcore` 共享核心 + `com.translationandroid` 网络/IPC/桥接客户端 + `com.zalocn.controller` 控制器）。

## 功能

- **界面汉化**：12697 条离线词表，设置/聊天/群组/通知/我的文档等全覆盖；跟随 Zalo 内建语言开关，越南语模式不介入。
- **消息翻译**：收到的消息自动翻译，原文在上、译文在下，独立双行显示；11 种目标语言可选（中/英/泰/老/柬/缅/马来/印尼/日/韩/越）。点任意消息可强制重翻。
- **输入框「译」按钮**：中文翻成选定语言后填回输入框，检查后再发送，不自动发。
- **撤回消息显示原文**：对方撤回消息后，在撤回提示下方还原出**被撤回的原文**（淡黄色区分），气泡样式与正常消息完全一致。详见下方说明。
- **消息存档**：消息到达即落盘，重开应用后依然可查；存档只存在本机，不上传服务器。
- **翻译引擎**：内置免费引擎（Google/Bing/MyMemory）、讯飞本地桥接（`127.0.0.1:18765`，严格门控仅选中讯飞且断连时按需唤起），也支持自定义 OpenAI 兼容大模型 API；设置页可测试 API 连通性及查看桥接健康状态。
- **提示词模板**：每个大模型模板独立保存 API 数据，提示词全局共用。
- **设置面板**：分区卡片、跟随系统暗色模式、改动自动保存。

## 撤回消息显示原文（v3.0.40 升级为本地持久层防撤回）

### 效果与安全性

对方撤回一条新到达的消息后，在撤回提示下方直接显示被撤回的原文（浅色模式 `#B45309`、深色模式 `#FFD166`）。**纯本地 SQLite 拦截，不改任何网络请求、不发假包、不改已读状态**，服务端无感，不影响账号安全。

### 原理

Zalo 撤回消息是**原地更新** `ChatContent` 行：`MsgType` 改为 `36`、`MsgContent` 清空、`CliMsgId` 保持不变。本模块同时在两层保护：

1. **本地 SQLite 持久层拦截**（`RecallOriginal.installDbAntiRecall`）：Hook `SQLiteDatabase.updateWithOnConflict` / `insertWithOnConflict` / `execSQL`，在 `ChatContent` 被更新为 `MsgType=36` 清空正文前读取原文，单条撤回原地保留 `MsgContent`，并同步写入内存缓存与 `archive.db`（兼容批量撤回）。
2. **精确键回查与存档**：按自身 `threadId|cliMsgId` 匹配，同时通过 `j84` 构造函数与静态工厂 `d0,s5` 捕获新消息；跨进程回查采用带 Android 14 身份共享的有序广播 `sendOrderedBroadcastWithIdentity`。

> 历史未归档且已被 Zalo 清空（`MsgContent` 为 0 字节）的旧撤回消息本地已无原文，无法凭空恢复；升级后新产生的撤回消息均可保留查阅。

### 启动自检

> **v3.0.43 起默认关闭冷启动自动全库自检**（避免每次冷启动扫描 65 个 SQLite 会话库耗电），现按需触发；历史日志示例（tag `ZALO-ZH`）：

```
recall selfcheck: selfUid=417320878
recall selfcheck: dir=/data/data/com.zing.zalo/databases/417320878 exists=true
recall selfcheck: threads=72 recallRows=219 originalHits=109
```

- `selfUid` —— 取到自己的账号 uid
- `dir exists` —— 定位到会话库目录
- `recallRows` —— 扫到的撤回行总数
- `originalHits` —— 其中成功取回原文的条数

### 已知限制

- **连续撤回**（短时间连续撤回多条）时原消息行已不在库里，取不到原文，界面只显示「消息被撤回」。
- **秒撤回**（发出后 1 秒内撤回）时主号侧可能只收到撤回事件而没有正文，同样无法还原。
- 取不到原文时**不会编造内容**，界面老实显示「消息被撤回」。

## 消息存档与隐私

- 存档只落在模块自己的私有目录 `/data/data/com.zalocn/databases/archive.db`，**不上传任何服务器**。
- 模块只读取 Zalo **自己的**会话库，用于取回被撤回消息的原文。
- 不改网络行为、不改账号数据、不接触 Zalo 的账号凭据。
- 存档的「通知监听」通道需要手动开启「设置 → 通知访问 → Zalo中文增强模块」；未开启时由渲染捕获兜底（但从未打开过的会话不会被捕获）。

## 安装

1. 从 [Releases](https://github.com/guoxpeng/zalo-cn/releases) 下载最新 APK 安装（包名 `com.zalocn`）。
2. LSPosed / Vector → 启用模块 → 作用域勾选 Zalo（`com.zing.zalo`）。
3. 强制停止 Zalo 再重开（模块只在进程新建时注入）。

升级覆盖安装即可（同签名）。若提示签名冲突，说明装的是 2026-11-21 轮换证书之前的旧包，需先卸载再装。

## 构建

GitHub Actions 已配置：**每次 push 到 main 都会自动构建并上传 APK 产物**（Actions 页面下载，保留 30 天）；push `v*` tag 会自动发布 Release 附带 APK。

本地构建：JDK 21 + Android SDK（platforms;android-34、build-tools;35.0.0），`bash build/build_module.sh`，签名证书与口令从环境变量传入。

构建脚本会在产物生成后做**完整性校验**：dex 里若混进 Xposed API 类定义（Vector 会直接拒载整个模块）、或关键组件缺失，构建直接失败退出，不会产出残缺 APK。

## 目录结构

```
app/src/main/java/com/zalocn/             模块源码
app/src/main/java/com/zalocn/controller/  控制器层
app/src/main/java/com/translationcore/    跨模块共享核心（路由/缓存/策略）
app/src/main/java/com/translationandroid/ Android 传输/IPC/讯飞桥接客户端
app/src/main/java/de/robv/                Xposed API 编译期 stub（仅 javac 用，不进 dex）
build/build_module.sh                     一键构建
build/classes_dex_empty.dex               空壳主 dex（Xposed 要求存在）
data/translations.json                    界面汉化词表
data/src_map_compact.json                 源串映射表
pc/                                       PC 端汉化工具链
```

## 已知限制

- Zalo 原生「更改语言」只支持越↔英；模块自己的接收翻译目标语言走大模型 API，不受此限制。
- 钱包 H5 页面（交易记录、Card）为服务端网页，模块汉化不涉及。
- 日志中 `OnScrollListener not found`、`XResources not present` 为非致命告警，不影响使用。

## 协议

MIT。与 Zalo（VNG Corporation）无关。
