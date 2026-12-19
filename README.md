# Zalo中文增强模块（com.zalocn）

> Zalo 界面汉化 + 聊天消息实时翻译 + 撤回消息原文还原的 Xposed 模块。界面越南语/英文一键中文化，越南语消息自动译成中文，输入中文点「译」即可翻成越南语，对方撤回的消息能看到原文。

[![Build APK](https://github.com/guoxpeng/zalo-cn/actions/workflows/build.yml/badge.svg)](https://github.com/guoxpeng/zalo-cn/actions/workflows/build.yml)

**当前版本：v3.0.12**（完整变更见 [RELEASE_NOTES_v3.0.12.md](RELEASE_NOTES_v3.0.12.md)）

> ⚠️ **Zalo 26.12.01 适配说明**：26.12.01 起 Zalo 内部混淆名再次大改（消息对象 `ry3/vv3` → `h04`，译文槽 `mdg/p7g` → `gmg`(挂在 `h04.n3`) + `bmg`(挂在 `h04.o3`)，菜单项 `b96` → `hb6`，菜单渲染 `G6()` → `H6()`，点击分发 → `m9d.h(hb6)`）。**关键差异**：26.12.01 的 Zalo 原生翻译渲染带了「由 Zalo AI 翻译 · 更改语言」品牌标签，会破坏模块「原文在上、译文在下、无标签」的紧凑双行效果。因此本仓库在 26.12.01 上改用**气泡内双行**注入（译文直接拼进 `h04.f`，气泡自绘成两行纯文本），**不触发 Zalo 原生翻译**；26.11.x 及更早仍走旧 `o3` 槽位。自动翻译 / 点消息重翻 / 长按菜单「隐藏译文·重新翻译」均可正常工作。

## 功能

- **界面汉化**：12697 条离线词表，设置/聊天/群组/通知/我的文档等全覆盖；跟随 Zalo 内建语言开关，越南语模式不介入。
- **消息翻译**：收到的消息自动翻译，原文在上、译文在下，独立双行显示；11 种目标语言可选（中/英/泰/老/柬/缅/马来/印尼/日/韩/越）。点任意消息可强制重翻。
- **输入框「译」按钮**：中文翻成选定语言后填回输入框，检查后再发送，不自动发。
- **撤回消息显示原文**：对方撤回消息后，在撤回提示下方还原出**被撤回的原文**（淡黄色区分），气泡样式与正常消息完全一致。详见下方说明。
- **消息存档**：消息到达即落盘，重开应用后依然可查；存档只存在本机，不上传服务器。
- **翻译引擎**：内置免费引擎（Google/Bing/MyMemory），也支持自定义 OpenAI 兼容大模型 API；设置页可测试 API 连通性。
- **提示词模板**：每个大模型模板独立保存 API 数据，提示词全局共用。
- **设置面板**：分区卡片、跟随系统暗色模式、改动自动保存。

## 撤回消息显示原文（v3.0.12 新增）

### 效果

对方撤回一条消息后，原本只显示一句「消息被撤回」。本模块能在撤回提示下方还原出**原文**，用**淡黄色**区分；气泡的边框、圆角、背景、字号、行距与普通消息**完全一致**，普通消息**不会**被添加任何额外抬头或特效。

### 原理（基于 Zalo 内部结构的实测结论）

对方撤回一条消息后，Zalo 的会话库里会留下**两行**：

| 行 | `rowid` | `MsgType` | `MsgContent` |
|---|---|---|---|
| 原消息行 | `N` | 0（文本） | **原文完整保留** |
| 撤回事件行 | `N+1` | 36（撤回提示） | 空 |

由此得到两条可靠结论：

1. **被撤回的标记是 `MsgType=36`**（撤回事件行），不是 `MsgStatus`。
2. **撤回行的 `rowid` 恒等于被撤回消息的 `rowid + 1`** —— 按 `rowid-1` 就能精确取回原文，不靠猜测、不依赖消息到达时机。

取原文时会额外过滤 `SenderId <> 我的uid`，确保「自己撤回自己」时不会显示不相干的消息。

> ⚠️ **一个容易踩的坑**：`MsgStatus` 的真实含义是 **3 = 自己发的、4 = 对方发来的**（见 Zalo 内部 `ry3` 对该字段的赋值逻辑），**与「被撤回」无关**。用 `MsgStatus==4` 当判据会误判成「对方发来的所有文本消息」，导致每条对方消息下面都多出一份淡黄原文。本模块已修正为按 `MsgType==36` 判定。

### 启动自检

模块启动后会自动验证整条链路并写 logcat（tag `ZALO-ZH`），**不用打开界面就能确认功能是否生效**：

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
app/src/main/java/com/zalocn/   模块源码
app/src/main/java/de/robv/      Xposed API 编译期 stub（仅 javac 用，不进 dex）
build/build_module.sh           一键构建
build/classes_dex_empty.dex     空壳主 dex（Xposed 要求存在）
data/translations.json          界面汉化词表
data/src_map_compact.json       源串映射表
pc/                             PC 端汉化工具链
```

## 已知限制

- Zalo 原生「更改语言」只支持越↔英；模块自己的接收翻译目标语言走大模型 API，不受此限制。
- 钱包 H5 页面（交易记录、Card）为服务端网页，模块汉化不涉及。
- 日志中 `OnScrollListener not found`、`XResources not present` 为非致命告警，不影响使用。

## 协议

MIT。与 Zalo（VNG Corporation）无关。
