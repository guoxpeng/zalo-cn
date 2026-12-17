# zalo-cn-modified (1).zip 审阅结论与问题清单

> 审阅时间：2026-12-15 22:46~22:55
> 审阅对象：`D:\下载\zalo-cn-modified (1).zip`（212KB，21 文件）及同目录旧包 `zalo-cn-modified.zip`（147KB，20 文件）
> 当前 PC 已装版本：**v1.0.16**（`D:\Zalo\Zalo-26.12.10\resources\app.asar`），fuse 已关闭、CSP 已放行、运行正常。
> 本文供接手方（另一 AI）对齐用。**工作区已回滚到干净状态，没有安装任何降级包。**

---

## 一、最重要的结论：这个包的 PC 侧没有任何新东西，不能原样安装

### 1.1 PC 三个核心文件与旧包逐字节相同

| 文件 | 新包 MD5 | 旧包 MD5 | 结论 |
|---|---|---|---|
| `pc/work/translate/zalocn-translate.js` | `06a96e8f...` | `06a96e8f...` | 完全相同 |
| `pc/work/auto_patch.py` | `a056d6c2...` | `a056d6c2...` | 完全相同 |
| `pc/installer/main.go` | `425df0f8...` | `425df0f8...` | 完全相同 |
| `pc/work/bing/worker.js` | — | — | 完全相同 |

### 1.2 包内 PC 脚本是 v1.0.12，比已装的 v1.0.16 旧 4 个大版本

新增的 `zalo-cn-fixes.patch` 里，PC 段只做两件事：
- `zalocn-translate.js`：v1.0.11 → v1.0.12，以及 `cacheKey = 目标语言|原文` 的缓存隔离
- 这两个改动**上一轮已 cherry-pick 进 v1.0.14**（见 `translate/zalocn-translate.js` 版本注释）

**原样安装 = 降级**，会丢失以下已验证修复：

| 已装功能 | 降级后丢失 |
|---|---|
| Electron fuse `EnableEmbeddedAsarIntegrityValidation=off`（26.12.10 换包必需，否则无法启动） | ✅ 丢失，且 `auto_patch.py` 旧版不含 `ensure_asar_integrity_off()` |
| CSP `connect-src` 放行 bilibili/mymemory/google 翻译域名 | ✅ 丢失，手动翻译再次失败 |
| 设置面板：边输边自动保存（400ms 防抖）、点面板外/Esc 自动关闭 | ✅ 丢失 |
| 撤回追溯：正式文案 `【已撤回·原文追溯】`（去自检标记）、历史 DOM 迁移 | ✅ 丢失 |
| 设置面板"显示撤回信息"开关（`showRecall` + BroadcastChannel 跨上下文同步） | ✅ 丢失 |
| 撤回原文非默认语言自动翻译 | ✅ 丢失 |

**结论：不要整包覆盖 PC。** 如果另一 AI 要"对齐"，应反向操作——把上面这些已装修复同步到它的版本。

---

## 二、包里真正的新东西全在 Android 侧（值得吸收）

改动规模（patch 统计 +/- 行）：

| 文件 | 改动 | 说明 |
|---|---|---|
| `RecallOriginal.java` | **+2148 / -1044**（58KB→109KB） | 架构级重写，核心修复（见下） |
| `MessageArchive.java` | +126 / -7 | 存档层增强 |
| `MessageHook.java` | +122 / -58 | 消息捕获增强 |
| `HookUtil.java` | +88 / -11 | 深层 hook 能力 |
| `ArchiveReceiver.java` | +74 / -43 | 跨进程存档、线程池 |
| `NetBind.java` | +52 / -14 | IPv4 兜底 |
| `FreeTranslateClient.java` | +41 / -10 | 翻译客户端 |
| 其余（Config/HostConfig/Ipv4Fallback/MainHook/TransRouter/TranslateSettings） | 各 +1~11 | 小修 |

### Android 新版 `RecallOriginal` 的核心机制（三层捕获，专治极速撤回）

1. **Layer 1 — SQLite 底层抢快照**：hook `insertWithOnConflict` / `updateWithOnConflict` / `delete` / `execSQL`，在 Zalo 把消息写入 ChatContent 时即时缓存原文；**在撤回 UPDATE/DELETE 覆盖原文之前，同一数据库连接抢先 SELECT 并保存**。这是解决"极速撤回原文来不及抓"的根本手段。
2. **Layer 2 — 全构造器/工厂捕获**：按 `CliMsgId` / `GlbMsgId` / rowid 多键索引。
3. **Layer 3 — 近时兜底 + 重试**：每会话近 18 秒对方消息环缓存；极速撤回（seq<=0 / 落库竞态）时按 CliMsgId 反查真实 rowid、近时同发送者配对；350ms / 1200ms 短时自动重试；写库即刻唤醒等待中的撤回行。
4. **防错配**：`ALIVE_NORMAL_SEQS` / `PAIRED_ORIG_ROW` 防止"连发 A、B 后撤回 A"错配成 B；`WAITING_BY_THREAD` 弱引用持有 View，防 Activity 泄漏与 RecyclerView 复用串行。
5. **撤回原文自动翻译**：语言与目标语言不一致时复用 TranslateStore 缓存 / TransRouter 后台翻译，追加 `译文：` 行；`NO_TRANS_NEEDED` 哨兵避免重复展示。
6. **文案统一**：`RECALL_LABEL = "【已撤回·原文追溯】"`、`TRANS_PREFIX = "\n译文："`，并兼容旧构建里 "ZH自检" 占位文字的替换。

---

## 三、PC 端待修的根因：22:23 那条极速撤回为什么没显示（已定位）

### 3.1 现象
截图 `PixPin_2026-12-15_22-24-59.png`：14:35 那条追溯正常（能显示"原文: 抓到了什么"），22:23 那条只显示 Zalo 原生"消息被召回"，无追溯原文。

### 3.2 根因（有诊断证据）
- 诊断数据 `Partitions/zalo/Local Storage/leveldb` 里的 `__zht_hits`：只有 tag `M`（main-startup）命中过一次，且 `txt` 已是越南语"Tin nhắn ... bị thu hồi"（消息被召回）。
- 现有 PC 引擎的存档只挂在 `addMessagesByConversationId`（reducer 入库层）；撤回 hook 在 `convertToRecalled(X)` **之后**才调用 `recover`。
- `convertToRecalled(X)` 是**原地修改**：把 `X.message` 从原文改成"消息被召回"。极速撤回时消息还没走过 reducer 入库，`recover` 时 `st.get(msgId)` 返回空 → **原文永久丢失**。
- 另注：compact bundle 当前**没有注入自检引擎本体**（只有 `Z.recover(...)` 调用），依赖 worker/startup 注入的全局 `st`；这也是 compact 的 C1/D/E 从未命中、只有 M 生效的原因之一。

### 3.3 正确的修复方向（等价于 Android Layer 1）

**在所有 `convertToRecalled(X)` 调用之前，插入 `snap(X)` 抢存原文**——此刻 `X.message` 仍是原文，无论多快撤回都能抓到。三个 bundle 的 8 个 hook 点：

| bundle | hook 点 | 变量 |
|---|---|---|
| compact | C1 / D×2 / E | `e` / `n` / `a` |
| shared-worker | W1 / W2×2 / W3 | `e` / `n` / `a` |
| main-startup | M（`case"recall":`） | `s` |

配套增强：
- `snap` 多键索引：`msgId` + `globalMsgId` + `cliMsgId`（撤回行 id 与原消息 id 可能不一致）
- `recover` 未精确命中时，60s 内同发送者近时消息环缓存兜底
- 未命中时 350ms / 1200ms 短时重试（对象还在内存，快照可能晚到）

---

## 四、我这边移植时踩过的坑（请接手方务必避开）

1. **锚点必须带完整方法前缀**。`convertToRecalled` 在 bundle 里是 `Al.default.convertToRecalled(s)` / `A.default.convertToRecalled(e)` / `c.default.convertToRecalled(n)` 等形式。若用裸 `convertToRecalled(X)` 做字符串锚点，会把 snap 插到方法名中间，生成 `Al.default.globalThis.__ZH_SELFTEST__&&...snap(s,"M"),convertToRecalled(s)`——**语法检查能过，但语义完全错**，运行时会破坏原表达式。正确做法：锚点写全 `XXX.default.convertToRecalled(var)`。
2. **snap 必须用括号包住整个调用，不能简单前置**。两种前置写法都是错的：
   - 赋值场景（D/E/W2/W3/M 是 `n=xxx.convertToRecalled(n)`）：前置会变成 `n=snap(n),xxx.convertToRecalled(n)`——逗号运算符让 snap 的返回值被赋给 n，原调用拿到 undefined。
   - 逻辑与场景（C1/W1 是 `cond&&xxx.convertToRecalled(e)`）：前置会变成 `cond&&snap(e),xxx.convertToRecalled(e)`——逗号优先级最低，convertToRecalled 变成**无条件执行**，改变原逻辑。
   - **正确写法**：把 `PREFIX.convertToRecalled(var)` 整体替换为 `(snap(var,tag), PREFIX.convertToRecalled(var))`，括号保证 `&&` / 赋值优先级不变。已修正的参考实现见 `09_port_fast_recall.py`（dry-run 验证通过）。
3. **snap 调用必须做空值保护**：compact bundle 没有引擎本体，写 `globalThis.__ZH_SELFTEST__&&globalThis.__ZH_SELFTEST__.snap(x,tag)` 才安全。
4. **build 目录不要重跑 `08_build_26_12_10.py`**：会二次注入（HTML script、CSP、bundle 标记重复）。应直接对 `build_26_12_10/pc-dist` 现有文件做增量修改再打包。
5. **改完必须同步三份源**：`build_26_12_10/pc-dist/zalocn-translate.js`、`_selftest_src/pc-dist/zalocn-translate.js`、`translate/zalocn-translate.js`，MD5 要一致，否则下次构建从旧源覆盖回退。
6. **打包后必须先从已装 asar 里解析校验**，不要信"安装成功"四个字。可用 Python 直接解析 asar（16 字节头 + JSON 目录 + 数据区，`files` 嵌套要逐层取）核对标记与版本。
7. **打包前关 Zalo**：exe 被进程占用时写 fuse / 换包会 EBUSY。
8. **不要用 bash 里的 `tasklist /FI`**：Git Bash 会把 `/FI` 路径改写。查进程用 PowerShell `Get-Process Zalo`。
9. **装完要 `update_meta.json` 同步 SHA1**，否则下次 Zalo 更新校验失败会自动回滚补丁。

---

## 五、建议的下一步（给接手方）

1. **不要安装这个 zip 的 PC 部分**；以本工作区 `build_26_12_10` + `dist_26_12_10/app_zh.asar`（v1.0.16）为基线。
2. 若要修 22:23 极速撤回：按 §3.3 在 3 个 bundle 的 8 个 hook 点做"覆盖前 snap"，按 §4.1/§4.2 用完整前缀锚点并用括号包裹；增量改 build 目录，不改 `_selftest_src` 干净源。
3. 若要吸收 Android 能力：把 §2 的三层捕获思想翻译到 PC（PC 无 SQLite hook，用"消息对象到达即快照 + 覆盖前 snap"等价实现）。
4. 改完按 §4.6 校验 asar 内容，再按 §4.7/§4.8 安装。
5. Android 侧若要编译新包：包里只有 Java 源码，无 APK；需在 LSPosed 环境编译，且手机 adb 当前连不上（屏幕损坏），需要用户现场配合。

---

## 附：关键路径速查

| 用途 | 路径 |
|---|---|
| 工作目录 | `D:\project\zalo\zalopc\work` |
| 当前 build（v1.0.16 基线） | `work\build_26_12_10\pc-dist` |
| 移植前干净备份 | `work\build_26_12_10_pre_port` |
| 已打包 asar | `work\dist_26_12_10\app_zh.asar` |
| 安装脚本 | `work\install_26_12_10.py` |
| 追溯引擎源模板 | `work\07_selftest.py`（已回滚干净） |
| 已装 Zalo | `D:\Zalo\Zalo-26.12.10\Zalo.exe` |
| 新包 | `D:\下载\zalo-cn-modified (1).zip` |
| patch 全文 | 包内 `zalo-cn-fixes.patch` |
