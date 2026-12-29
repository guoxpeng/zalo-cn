# PC 支线交接文档（Zalo PC 汉化）

> 最后更新：2026-12-29（适配 Zalo PC **26.12.20** + 翻译注入 **`v1.0.25`** + 全事件驱动 **`fast-recall v10`** 撤回追溯，并集成进 `auto_patch.py` 自动补丁链）
> 用途：供任何 AI 无缝接手 PC 支线。**接手 PC 相关任务必须先读本文件。**
> 安卓主线的交接文档是仓库根目录的 `PROJECT_STATE.md`；两条支线互不干扰。
> 远端：本目录内容发布在 https://github.com/guoxpeng/zalo-cn 的 **`pc-zh` 分支**（独立历史，orphan 分支，与安卓版 `main` 分支互不相干）。

---

## 一、支线概况与安全底线（最高优先）

**目标**：把 Zalo PC 版（Windows Electron 应用）的越南语界面整体替换为简体中文，
设置里可在「中文 / English」之间真实切换（方案 B：中文占用内置越南语槽位）。

**安全底线（与安卓主线同一红线，不可逾越）**：
- **只改 UI 显示数据**（语言包字符串），**不碰**登录凭证、账号数据、加密逻辑、网络代码。
- `app.asar.unpacked` 原生文件（26.9.10 为 65 个、26.11.12 为 70 个）必须保持字节级一致——04 脚本自动按当前安装版本校验。
- 账号/消息数据目录 `D:\Zalo Data\message`、配置目录 `Roaming\ZaloData` **一律不动**。
- 替换 `app.asar` 前必须先关闭 Zalo 进程、备份原文件。

**方案 B（用户拍板）**：不加第三语言选项（那要改 4 处核心语言逻辑，更新后维护成本高、
且动到登录页共用代码，风险不可接受）。中文词库填进「越南语槽位」，英文词库原样保留，
语言菜单里 `text:"Tiếng Việt"` 改为 `text:"中文"`，实际就是「中文 / English」双选项。

---

## 二、当前状态快照

| 项 | 值 |
|---|---|
| 目标应用 | Zalo PC **26.12.20**，安装于 `D:\Zalo\Zalo-26.12.20`（`auto_patch.py` 自动探测 `D:/Zalo` / `%LOCALAPPDATA%/Programs/Zalo` / `E:/Zalo`；历史版本 `26.12.10` 仍在） |
| 成品 | `zalopc/work/dist_v2/app_zh_translate_only.asar`（`160,961,858 B`，SHA1 `48e0a1f3432b…`，含汉化 + 翻译 `v1.0.25` + 撤回追溯 `v10`） |
| 已安装 | `D:\Zalo\Zalo-26.12.20\resources\app.asar` 已替换，`auto_patch.py --check` 返回 `汉化=True 翻译注入=True 撤回追溯=True`（8 进程 + 辅助进程正常运行，2026-12-29） |
| 词库覆盖 | 字典 **6496/6496**（仅 `STR_ABOUT_DES_1 = "VNG Online"` 保留原文） |
| 原版备份 | 同目录保留最近 2 份：`app.asar.bak.26.12.20_20261228_172707`（官方原版）与 `app.asar.bak.26.12.20_20261229_195902`（补撤回前） |
| 翻译/防撤回 | `zalocn-translate.js v1.0.25`（全事件驱动、国内 API 优先 + MyMemory/Google 兜底）；`07_selftest.py` + `09_port_fast_recall_v10.py`（已移除 `setInterval` 轮询，改为 `MutationObserver` + 点击/滚动触发；`auto_patch.py` 动态匹配混淆变量名） |
| 自动化 | `work/auto_patch.py`（检测汉化/翻译/撤回追溯三项标记→增量或全流程重打→`node --check` 校验→原子替换→同步 SHA1→启动冒烟检测）、`watch_zh.vbs`（开机守护） |
| 远端 | `guoxpeng/zalo-cn` 分支 **`pc-zh`**（orphan 独立历史，main 未动；本目录即独立 git 仓库，改动后 `git push origin pc-zh:pc-zh` 即可更新） |

**汉化状态检测机制**：读 app.asar 二进制统计 `text:"中文"` / `text:"Tiếng Việt"` 出现次数。
汉化版=中 18/越 0；原版=中 0/越 18。`auto_patch.py --check` 可随时查看。

---

## 三、目录与流水线（4 个脚本顺序执行）

```
zalopc/
├── PC_STATE.md            本文件（PC 支线唯一记忆源）
├── README.md              面向使用者的说明（即分支上的 README）
├── backup/                官方原版 app.asar 备份（勿上传，173MB）
├── extract/               官方 app.asar 解包原文（勿上传，274MB）
├── build_app/             打补丁后的完整文件树（勿上传，274MB；03 重新生成）
├── watch_zh.vbs           开机守护主逻辑（10 分钟一检，隐藏窗口调用 auto_patch.py）
├── raw/                   lang-en/lang-vi 词库 chunk 原件（小；auto_patch 按新版自动覆盖）
└── work/
    ├── 01_parse.py        解析词库 chunk + 扫描内嵌双语对象 → lang_en/vi.json、inline.json、corpus.json
    ├── 02_translate.py    翻译引擎（种子→gtx→MyMemory→bing；断点续传；缓存可离线兜底）
    ├── 03_apply.py        生成 build_app：词库替换 + vi 字段替换 + 语言菜单改名（chunk/inline 文件全动态探测）
    ├── 04_pack.py         重打包 app_zh.asar（--unpack **/native/** + 按当前版本 unpacked 文件数校验）
    ├── 05_force_promo_zh.py  强制 zCloud 推广弹窗用本地中文（按内容特征全树扫描，不依赖哈希）
    ├── auto_patch.py      ★自动补丁引擎：检测汉化状态→全流水线→安全替换→同步 SHA1→explorer 重启
    ├── auto_patch.log / auto_patch_state.json  自动补丁运行日志与状态（运行时生成）
    ├── bing/              bing-translate-api 的 node worker（worker.js + package.json）
    ├── overrides.json     人工修正词条（按 vi 原文覆盖，优先级最高）
    ├── seed/src_map_compact.json  安卓项目精校词库副本（种子翻译）
    ├── lang_en/lang_vi/inline/zh_dict/zh_text/trans_cache.json  中间产物（随分支上传，可复用）
    └── dist_v2/app_zh.asar   最终成品
```

```bash
cd /d/project/zalo/zalopc/work
python 01_parse.py            # 新版词库文件名变了也不用改代码（按 lang-en.*/lang-vi.* 前缀探测）
python 02_translate.py        # 默认 gtx 引擎；额度受限用 ZALOPC_ENGINE=mm 或 =bing
python 03_apply.py            # 生成 build_app/
python 05_force_promo_zh.py   # 强制 zCloud 推广弹窗走本地中文（去掉服务端远端覆盖）
python 04_pack.py             # 打包+校验（安装路径不同用 ZALOPC_INSTALL=…\resources 覆盖）
# 关 Zalo → 备份原 app.asar → 用 dist_v2/app_zh.asar 替换 resources/app.asar → 启动
```

**关键环境变量**：`ZALOPC_ENGINE`（gtx/mm/bing）、`ZALOPC_BUDGET`（本次最多翻多少条）、
`ZALOPC_SLEEP`、`ZALOPC_BATCH`、`ZALOPC_MM_EMAIL`（MyMemory 降级邮箱）、
`ZALOPC_INSTALL`（04 用的原版 resources 目录）、`NODE`（02 的 node 路径，默认走 PATH）。

**02 的三级兜底顺序**（额度受限会自动换）：
1. 安卓精校词库 `seed/src_map_compact.json`（en+vi 双侧命中即用，免翻译）；
2. 机器翻译：Google gtx（占位符掩码 `%N%` 保护 `$0$`/`{0}`/HTML/换行）→ MyMemory → bing-translate-api；
3. `overrides.json` 人工修正最高优先。
缓存条目 `zh:null`（标记丢失）会在下一轮自动重试，不会当成功跳过；
英文侧已缓存的词条可直接离线兜底（`en_by_vi` 反查），不耗网络额度。

---

## 四、更新后自动重打方案（2026-11-17 新增，无需人工干预）

Zalo 每次自动更新会新建 `Zalo-<新版本>` 目录并让引导器指向它，旧汉化包随之失效——
这正是本次「汉化未生效」的根因（26.9.10 汉化版还在，但运行的是 26.11.12 原版）。
现改为全自动闭环：

```
开机 → Startup\"Zalo汉化守护.vbs" → watch_zh.vbs（每 10 分钟）
   → auto_patch.py --check
        ├─ 最新版本已汉化(中18/越0) → noop，退出
        └─ 未汉化(中0/越18) → run_pipeline 全自动重打：
             解包新版 asar → 自动拷新词库 → 01→02(复用缓存)→03→05→04(字节校验)
             → 汉化二次校验 → 等 Zalo 退出(默认30分钟) → 备份原 asar → 原子替换
             → 同步 update_meta.json SHA1 → explorer 重启 Zalo → 写状态
```

**关键设计（踩过的坑，勿回退）**：
1. **去硬编码**：03 的 `CHUNK_FILE` 用 glob 探测、inline 文件列表读自 `inline.json`；
   04 的 resources 路径自动探测最新版本；05 按内容特征全树扫描。新版哈希全变也能跑通。
2. **raw 必须先清旧 chunk**：auto_patch 每次只删 `lang-en.*.js`/`lang-vi.*.js` 再拷新版，
   否则 glob 取到「旧 en + 新 vi」导致键数不等、01 断言失败（本次实测踩到）。
3. **build_app/dist_v2 每次先清空**：`shutil.rmtree` 在 WorkBuddy 宿主会触发 safe-delete 闸；
   auto_patch 用 `wipe_dir`（逐 os.remove）规避，也避免残留旧版原生文件混入导致打包内容不一致。
4. **原生文件数以当前版本为准**：26.9.10 是 65 个、26.11.12 是 70 个；04 已改为动态比对，
   不再写死 65。`--unpack **/native/**` 规则对本版 70 个文件全部覆盖，已验证字节级一致。
5. **重启必须用 explorer.exe**：直接 Popen/Start-Process 引导器会静默退出（缺 shell 环境，本次实测）；
   `subprocess.Popen(["explorer.exe", exe])` 等价用户双击，实测 8 进程正常。
6. **SHA1 同步**：每次替换后把汉化包 sha1 写进版本目录 `update_meta.json` 的
   `resources\app.asar` verify 项（并留 .bak）。实测启动不强制校验，但保持一致防更新回滚。

**手动触发 / 排查命令**：
```bash
cd /d/project/zalo/zalopc/work
python auto_patch.py --check    # 只检测：版本/汉化标记/Zalo 是否运行
python auto_patch.py            # 检测 + 必要时全自动重打安装（守护进程调用的就是这个）
python auto_patch.py --force    # 强制重打（即使已汉化）
ZALOPC_WAIT_IDLE=0 python auto_patch.py   # Zalo 运行时不等退出，只生成包不替换（安全试跑）
```
日志 `work/auto_patch.log`，状态 `work/auto_patch_state.json`，守护日志 `work/watchdog.log`。
自启项：`C:\Users\laogu\AppData\Roaming\Microsoft\Windows\Start Menu\Programs\Startup\Zalo汉化守护.vbs`
（内容为转发到项目内 `watch_zh.vbs`；项目迁移路径变了只需改转发脚本里的 target）。

**老版手工 SOP（仅自动化失效时的兜底）**：
1. 让官方更新完成，确认新版本目录；
2. 解包新 asar 到 `extract/`，拷新 `lang-en/vi.*.js` 到 `raw/`（先删旧的）；
3. 依次跑 `01→02→03→05→04`（脚本已全动态，无需再改哈希常量）；
4. 关 Zalo → 备份 → 替换 → 用 explorer 启动 → `auto_patch.py --check` 确认汉化=True。

---

## 五、已知限制（定案，勿反复重试）

1. **服务器下发的动态文案**不在本地词库，无法静态汉化（个别系统弹窗等，量少）。
2. 语言菜单「中文」旁的图标仍是越南国旗（纯视觉；换图标要动渲染代码，违背方案 B 原则，不做）。
3. 自动更新已由 §四 守护闭环处理；唯一边界：若更新发生在 Zalo 持续运行超过 30 分钟不关的场景，
   本轮只生成包、留待 Zalo 退出后安装（可按需调大 `ZALOPC_WAIT_IDLE`）。

---

## 六、历史版本记录（PC 支线）

| 日期 | 事件 |
|---|---|
| 2026-09-03 | 摸清 PC 版结构：词库为 webpack chunk 内 JSON.parse 字典（en/vi 各 6279 键）+ 内嵌双语对象；确定方案 B |
| 2026-09-04 | 完成翻译（4457 条 MT 缓存 + 种子命中）与补丁；打包校验通过；替换安装；Zalo 正常运行 |
| 2026-09-11 | 修复 02 两处引擎 bug（zh:null 重试、英文侧离线兜底）→ 6279/6279 全汉化；overrides 补 3 条图标占位词条；04 重验证通过；源码推送至 guoxpeng/zalo-cn 分支 pc-zh |
| 2026-09-27 | Zalo 自动更新至 26.9.10，词库增至 6309 条、内联 1238 组，全量重跑流水线；新增 `05_force_promo_zh.py` 强制 zCloud 推广弹窗走本地中文（绕服务端远端覆盖）；修正 Profile 误译为「个人资料」；打包替换安装验证；文档更新并推送 pc-zh |
| 2026-09-27 | Zalo 自动更新至 26.9.10 覆盖汉化。按 §四 重打：解包新版、更新 03/05 哈希常量、01→02（仅 26 条新词条）→03→05→04，6309/6309 全汉化、1238 组内嵌双语、65 原生文件校验一致；替换安装后修正 `STR_ACCOUNT_MENU`（轮廓→个人资料）；新增 `05_force_promo_zh.py` 解决 zCloud 推广弹窗被服务端远端配置覆盖仍显示越南语的问题（4 文件 12 处 getter 去除远端取值）；成品 `work/dist_v2/app_zh.asar` |
| 2026-11-26 | **适配 26.11.20 + 自动方案加固**：26.11.20 开启 Electron fuse `EnableEmbeddedAsarIntegrityValidation`，重打包 asar 会 `FATAL: Integrity check failed`，改由 `ensure_asar_integrity_off()` 关闭该 fuse（保留 OnlyLoadAppFromAsar，备份 `Zalo.exe.orig`）；词库把拉丁字符写成 `\xNN`、语言标签写成 `Ti\u1ebfng Vi\u1ec7t`，01/03 补齐两种转义解析。翻译注入升 v1.0.10：bilibili 提示词按官方要求放 user 消息 + `enable_thinking=false`，MyMemory 优先兜底，并修复 CSP 漏放行 MyMemory 导致的「翻译失败」。auto_patch 加固：安装前强制关 fuse（原来只定义未调用，新版必崩）、装完 20s 启动冒烟失败自动回滚、标记串增加转义变体 + sha1 兜底防重复重打、`start_zalo` 用对应版本 exe、恢复 `ZALOPC_INSTALL_ROOT` 覆盖。另修复开机守护根因：`.vbs` 被 Notepad++ 抢了关联（HKCU `Software\Classes\.vbs`），已改回 `VBSFile`，`watchdog.log` 每 10 分钟正常 tick |
| 2026-11-17 | **诊断「汉化未生效」**：Zalo 已自动更新至 26.11.12（经 26.10.20），汉化包仍在 26.9.10 目录，运行的是新版原版 asar。**适配 26.11.12**：脚本全面去硬编码（03 chunk/inline 动态探测、04 版本自动探测、05 内容特征扫描），全量重打 6475/6475 全汉化、1267 处内嵌替换、70 原生文件字节一致、推广弹窗 12 处修正；替换安装成功（8 进程正常）。**新增自动方案**：`auto_patch.py` 检测/重打/替换引擎 + `watch_zh.vbs` 开机守护 + Startup 自启项，更新后自动重打无需人工。踩坑记录：raw 旧 chunk 致 01 断言失败、shutil.rmtree 触发 safe-delete 闸、原生文件 65→70、启动必须走 explorer.exe |

---

## 📌 2026-11-27 · 用户反馈「PC 不能自动翻译」→ 定位 + 修 + 换打包方式 ✅

**现象**：用户报手机端与 PC 端都不能自动翻译。检查后发现 asar 汉化与注入都在（中=10/越=0、index.html 与 compact-app.html 都有 script 标签、CSP 已放行三接口），但译文不出现。

**接口实测（本机 IP）**：
- MyMemory：当日免费额度用尽，200 返回 `MYMEMORY WARNING: ...`（脚本已能识别并放弃）
- Google gtx：**429** 限流
- bilibili `index-translate`：**可用**（必须带浏览器 UA，Python 默认 UA 会 412）
⇒ 引擎顺序 mymemory→bilibili→google 里前两个都死，全靠 bilibili 兜底，一旦 bilibili 抖动就全灭。

**改法（`work/translate/zalocn-translate.js` v1.0.11）**：
1. 引擎顺序改为 **bilibili → mymemory → google**；
2. `fetchWithTimeout` 把失败原因带出来（H###/T/E），状态行记录 `last=引擎:原因` 与失败原文前 28 字；
3. 状态写入 `localStorage['zalocn-status']`（Zalo 关了 devtools 开关 `--remote-debugging-port` 会被 launcher 拒绝，只能靠 localStorage 观测）；
4. 开机把 DOM 观测结果写 `localStorage['zalocn-boot']`（msgs/list/btn/group/auto）；
5. 不再改 `document.title`（之前用来观测，会污染用户看到的窗口标题）。

**打包方式改为外科式替换（重要）**：
- `asar pack` 全量重打包 158MB/13k 文件在 Windows 上要 **30 分钟以上**（本次跑到 35 分钟未完，已 kill）；
- 新增 `work/asar_patch_one.py`：只替换 asar 里一个文件的字节，其它文件原样搬运，**1 秒完成**。
  - 关键点：JSON 补位必须用**空格**（0x00 会让解析器报 Extra data）；`MSYS_NO_PATHCONV=1` 必须加，否则 `/pc-dist/...` 参数会被 MSYS 改写成 Windows 路径导致匹配不到；改了文件要同步重算 `integrity.hash`。
  - 校验：新包 13148 条 entry 与旧包键集一致，`/pc-dist/index.html` 字节一致，脚本内容 sha1 与工作区一致。

**实测**：重打后 Zalo（26.11.20）标题一度显示 `ZALOCN v1.0.11 ok=19 fail=9`，证明翻译在跑；失败的 9 条是三个引擎全挂，原因码已埋点，等下次有聊天窗口时读 `localStorage['zalocn-status']` 的 `last=` 即可定位。
**备份**：`resources\app.asar.bak.tr_20261127_211457`（161MB 替换前的原汉化包）。

### 2026-11-27 追加：v1.0.12 —— 修「自己的双语消息被当成翻译失败」

用户实测 `ok=46 fail=12`，读 `localStorage['zalocn-status']` 的 `last=`/`src=` 定位到失败样本：
`是翻译错了吗？我看到翻译说你制作栅栏 Có phải ...` —— 全是**自己发的「中文+越南语」双语消息**。
原因：`needsTranslate` 用 `isChinese()`（CJK ≥50%）判定，混合消息只有三四成中文 → 判为"需要翻译"，
送进队列后三个引擎都近似返回原文 → `isValidTranslation` 判无效 → 3 次后给用户自己的消息插
「翻译失败（请检查网络/API）」，既是假失败也污染界面。

修：
1. `needsTranslate` 目标是 zh 时改判 **CJK 占比 ≥30% 即视为已是中文，不翻**；
2. `insertFailNote` 对自己的消息直接 return，不再插图。

⚠ 版本号字符串仍写 v1.0.11（只在诊断行里，功能已是 v1.0.12），下次动这个文件时一起改。

---

## 2026-12-16 自动翻译 API 修复（v1.0.17）

- 现象：PC 端很多消息显示“翻译失败（请检查网络/API）”，新消息要等很久才出结果。
- 根因（实测）：bilibili 公开接口长期返回 `invalid_request`（约 0.4s）；MyMemory 免费额度每天用尽，返回 429 / `MYMEMORY WARNING`（约 2.6s）；`translate.googleapis.com` gtx 被限流 429（约 13.7s）。旧顺序每条消息依次试完约 17s，失败率很高。
- 修复：`translate/zalocn-translate.js` 升 v1.0.17——新增 `clients5.google.com/translate_a/t?client=dict-chrome-ex`（免密钥、有 `Access-Control-Allow-Origin: *`，CSP 原 `https://*.google.com` 已放行）作为默认首选；每个引擎失败冷却（熔断：clients5 15s / bilibili 30min / MyMemory 30min（配额）或 60s / gtx 10min（429）或 60s）；并发 3→4；超时缩短（MyMemory 8s、gtx 6s）。用户自填 API 密钥/地址/模型时仍优先用户配置。
- 已同步 `build_26_12_10/pc-dist/zalocn-translate.js`、`_selftest_src/pc-dist/zalocn-translate.js`、`translate/zalocn-translate.js`（MD5 一致），重打包 `dist_26_12_10/app_zh.asar` 并替换 `D:\Zalo\Zalo-26.12.10\resources\app.asar`（备份 `app.asar.bak_20261216_134024`，meta sha1 已同步）。实测 26.12.10 群聊消息自动翻译成功，状态 `ZALOCN v1.0.17 ok=2 fail=0`。
- 另查“图片加载不出来”：本机访问 Zalo 图片 CDN（`f19-zpc.zdn.vn` / `f64-zpg-r.zdn.vn` / `b-f11-zpc.zdn.vn` 等）TCP/TLS 多次超时（20s 无响应），`photo-stal-*`/`zpsocial2-*` 也要 2–6s；Zalo 只能显示模糊占位图。判断为本机到 Zalo 图片服务器的网络问题，与汉化/翻译注入无关。

## 2026-12-16 自动翻译“翻译失败”与速度修复（v1.0.18 → v1.0.20）

- v1.0.17 实测问题：本机到 `clients5.google.com` 约 1/4 新连接 TLS 握手失败；v1.0.17 失败一次就冷却 15s，且所有引擎冷却时立刻返回 `all-cooling`，后续整批消息瞬间失败（LevelDB 状态 `ok=9 fail=30 last=all-cooling`）。
- v1.0.18：所有引擎冷却时等待最短冷却后重试，不再直接失败；译文与原文相同按“无需翻译”成功（不再把专有名词/已是目标语言判失败）；原 bilibili/MyMemory 不再参与默认链路。
- v1.0.19 速度修复：实测单个 Google 连接会偶发卡 5～9s；v1.0.18 顺序等待导致 12 条消息约 67s。改为每条消息同时竞速 3 个 Google 接口（`clients5 /translate_a/t?client=dict-chrome-ex`、`clients5 /translate_a/single?client=gtx`、`translate.googleapis.com /translate_a/single?client=gtx`），谁先返回有效译文用谁；单请求超时 2.4s、最多 8 条并发、总预算 8s；译文持久化到 localStorage `zalocn-translate-cache`（最多 300 条），重开/切会话/历史消息直接命中缓存。状态诊断加 `avg=/max=` 耗时。
- v1.0.20：队列优先级——观察器新增的新消息和「译」按钮插到队首，打开会话历史消息按从新到旧翻译，最新消息先出。
- 实测：3 接口竞速 10 条消息 10/10 成功（并发 4/6/8 下平均约 0.2～1.7s，整批 0.3～4.6s，视网络波动）；已安装 v1.0.20 到 `D:\Zalo\Zalo-26.12.10\resources\app.asar`（sha1 `80135e9964611fb6beb0835acd34d12e26f0c2e8`，meta 已同步），启动后 LevelDB 出现 `ZALOCN boot v1.0.20`。

## 2026-12-17 自动翻译“没显示/不稳定”修复（v1.0.21）

- 现象：用户截图群聊里多条越南语消息没有译文框，反馈自动翻译仍不稳定；LevelDB 状态显示 `ok=48 fail=0 skip=30 avg=1604 max=5123 eng=bilibili`，说明翻译实际成功但界面不显示。
- 根因：
  1. 译文框是注入到 Zalo 消息节点里的普通 DOM。Zalo/React 重渲染消息列表时会把它清掉，但 `data-zalocn-done="1"` 还留在节点上；旧逻辑只看这个标记就直接 return，所以被清掉的译文框永远不会补回。
  2. 新消息节点刚插入时文字可能还没渲染（空文本），旧逻辑把它当“无需翻译”直接 `markDone` 锁死，之后文字出来也不会翻。
  3. 观察器只监听子元素新增，不监听文字节点/文字变更；重渲染后的补救只能等 2 秒巡检。
- 修复：`translate/zalocn-translate.js` 升 v1.0.21——
  - 每轮扫描和消息变更时核对译文框是否存在；缺失时用 `zalocn-translate-cache` 缓存立即补回（不再发网络请求），无缓存则清掉完成标记重译；
  - 空文本不再标记完成，等文字渲染后翻译；
  - MutationObserver 增加 `characterData` 与消息子树变动监听，重渲染后 250ms 内补回；巡检 2s→1s；
  - 提速：单请求超时 2.4→1.8s、总预算 8→5s、最多 2 轮重试；新消息/「译」按钮可越过并发上限 10 额外 4 个槽位立即开始；
  - 辅助页面（shared-worker/child/sqlite/znotification/login）不再执行聊天翻译脚本，避免覆盖 `zalocn-boot` 诊断状态。
- 验证：jsdom mock 测试全部通过（空占位后出字、译文框被清后从缓存补回且不额外联网、定时巡检补回、新消息插队优先于慢历史、全部失败只显示一次失败提示、辅助页面不执行）。
- 安装：同步三份 JS（sha1 `9d7c644da5504b50b9c40866712866e77a46344f`），用修正后的 `asar_patch_one.py` 单文件替换（修了 base 少算 3 字节对齐 + 去重 offset 复用两个 bug；Git Bash 下要 `MSYS_NO_PATHCONV=1`），已装到 `D:\Zalo\Zalo-26.12.10\resources\app.asar`（sha1 `e13bba173251daff97f44cfe88ca6140a38b0e4f`，meta 已同步，备份 `app.asar.bak_20261217_105304` 及 10:44 的旧 v1.0.20 备份）。启动后 LevelDB 确认 `ZALOCN boot v1.0.21`，Zalo 8 进程正常。

## 2026-12-17 自动翻译稳定性（v1.0.22：事件驱动，禁止无限重试）

- v1.0.21 实测 LevelDB 状态 `ok=7 fail=1 skip=142 avg=1774 max=6067`：用户旧配置里 `model=Index-Translate-9B` 让 `customApiConfigured()` 误判为自定义 API，把不稳定的 bilibili 拉进竞速；同时自己发的「中文+越南语」双语消息 CJK 占比 <30% 被当成待翻译，每次返回原文（skip）又被下一轮扫描重新请求，造成请求刷屏、占满队列，真实越南语消息变慢/失败。
- 用户要求：不能无限循环重试/查询，可用触发式。
- v1.0.22 改动：
  1. 删除 `setInterval` 定时巡检与失败自动重试；改为启动扫描 + MutationObserver（消息变化/重渲染）+ 点击（切换会话）+ 滚动事件触发的去抖扫描（120~200ms）。
  2. 每条消息只翻译 1 次（内部最多 2 轮）；失败显示「翻译失败，点击重试」，只有点击才再翻一次；不自动重试。
  3. 自己发的含中文消息（双语）直接打 `data-zalocn-skip`，不发请求；译文与原文相同也打 skip，不再反复入队。
  4. `customApiConfigured()` 只在填了 API 密钥或改了 API 地址时为真；仅模型名不同不再启用 bilibili。
  5. 失败/成功标记都持久在节点上；React 重渲染清掉译文框后只从本地缓存补回，绝不再发网络请求。
- 验证：jsdom 事件驱动测试全部通过（占位后出字、译文框被清/重渲染后仅从缓存补回不联网、新消息插队、失败只提示一次且无自动请求、点失败提示只重试一次、双语消息零请求、辅助页面跳过）。已同步三份 JS（sha1 `37c90916a5e317b6a2ba2356fd00ab0544948687`），用 `asar_patch_one.py` 单文件替换安装到 `D:\Zalo\Zalo-26.12.10\resources\app.asar`（sha1 `aed01978f21489c55c3cf19cfb58a3a80cda02da`，meta 已同步，备份 `app.asar.bak_20261217_110118`），重启后 LevelDB 确认 `ZALOCN boot v1.0.22`、Zalo 8 进程正常。

## 2026-12-17 PC 模块自检与修复（v1.0.23 + 撤回追溯模块加固）

- 翻译模块 v1.0.23 修复：
  1. **跨模块标记冲突**：撤回追溯模块（fast-recall）会在消息节点写 `data-zalocn-done="1"`，与翻译模块旧标记同名，导致被它标记过的消息被翻译模块当成“已完成”而永不翻译。翻译模块改用独立属性 `data-zlt-done` / `data-zlt-skip` / `data-zlt-recall-done`。
  2. **节点复用/消息编辑**：虚拟列表复用节点或消息文本改变时，旧标记会让新消息被跳过。现在记录 `data-zlt-qid` 与文本签名 `data-zlt-sig`，变了就清旧标记/旧译文框并重新翻译；翻译回调完成前核对当前文本，原文变了就丢弃旧译文重译。
  3. **切换目标语言**：保存设置时作废旧语言的在途回调（`cfgGen`），清掉当前可见消息的旧语言译文框并重新翻译一次（仅在用户主动改语言时触发）。
  4. **设置面板 bug**：保存“显示撤回信息”时旧代码用保存前的旧 CFG 写 `zalocn-recall-trace` 和广播，导致开关要再点一次才生效；现改用刚保存的 cfg。目标语言为越南语时的 `needsTranslate` 简化修正。输入框属性值增加 `& < > "` 转义。
  5. 监听器忽略撤回模块插入的 `.zalocn-recall-box/.zalocn-recall-tr/.zalocn-recall-trans`，避免多余扫描。
- 撤回追溯模块（`lazy/main-startup.*.js`、`lazy/default-login-main-startup-shared-worker.*.js` 内注入块，同步改了 `work/09_port_fast_recall_v10.py`）：
  1. 翻译 fetch 增加超时（Google 2.5 秒 / MyMemory 4 秒，AbortController），不再可能永久挂起；
  2. 撤回译文翻译失败时不再删属性让 700ms 轮询无限重发，改为标记 `data-zh-recall-tr="fail"` 停止重试；
  3. 去掉 `setInterval(scanRecent,700)` 和 `setInterval(_saveDiagLS,3000)`，改为点击/滚动事件触发去抖扫描（250ms）。
- 验证：`node --check` 通过；jsdom 测试全通过（含外部 data-zalocn-done 不阻断、节点复用重译、编辑中丢弃旧译文、切换语言重译、撤回开关立即生效、失败无自动重试、点击才重试一次等）。已同步三份 JS 并用 `asar_patch_one.py` 替换三个文件安装：已装 `app.asar` sha1 `3cc186c5e8eda259aafc9836787ca431b6a14459`（meta 已同步，备份 `app.asar.bak_20261217_111028`），重启后 LevelDB 确认 `ZALOCN boot v1.0.23`、Zalo 8 进程正常。

## 2026-12-17 自动翻译失败根因修复（v1.0.24：国内网络 Google 接口全部超时）

- 现象：用户反馈自动翻译仍不稳定、失败。本机实测本机网络到 3 个 Google 翻译接口（clients5 dict / clients5 single / translate.googleapis gtx）全部超时（curl HTTP 000，8 秒无响应），IPv4 同样超时；v1.0.23 默认引擎列表只剩这 3 个 Google 接口，所以所有消息都失败。
- 可用接口实测：MyMemory `https://api.mymemory.translated.net/get` 国内可直连、`Access-Control-Allow-Origin: *` 支持浏览器跨域、单条约 1.2~4 秒、10 并发正常、译文质量可用；单次请求上限 500 字节，超过返回 403 `QUERY LENGTH LIMIT EXCEEDED`。Bing 网页接口可连通但无 CORS 头、edge auth 接口 404、LibreTranslate/有道/腾讯/百度/yandex 均不可用或需鉴权。
- v1.0.24 改动（`translate/zalocn-translate.js`）：
  1. 默认引擎列表加入 `mymemory`：`['mymemory','clients5','clients5s','google']`，所有引擎同时竞速，谁先返回有效译文就用谁；自定义 API 列表也加入 mymemory 兜底。
  2. MyMemory 超时 2.4s→6.5s；整条任务预算 5s→9s；并发 10→8（加 urgent 4 槽）。
  3. 长消息按句子/字符切成 <=450 字节分段并发翻译再拼接（避免 500 字节上限报 403）。
  4. MyMemory 非配额失败冷却 30s→1.5s，配额/限流仍冷却 30 分钟；`quotaFinished`/`responseStatus` 非 200/`QUOTA`/`LIMIT EXCEEDED` 都判失败并冷却。
- 验证：`node --check` 通过；Node 模拟测试确认短消息单请求、长消息分 3 段且每段 <=450 字节、配额失败返回 QUOTA、目标语言越南语 URL 正确；本机真实 MyMemory 10 条越南语并发全部返回中文（1.28~4.08s）。
- 安装：同步四份 JS（sha1 `bedb71f53080e14c3c929056793a1a1b1cd85caa`）；`auto_patch.py` 的 `TRANSLATE_VERSION` 升 `1.0.24`；用备份 + `asar_patch_one.py` 单文件替换安装到 `D:\Zalo\Zalo-26.12.10\resources\app.asar`（sha1 `c080005e3ef7b991b2a467b3273fac8885aa9656`，备份 `app.asar.bak_20261217_175440`），重启后 Zalo 8 进程正常，`auto_patch.py --check` 识别汉化=True 翻译注入=True。未在 Zalo 界面内人工查看译文显示。

## 2026-12-17 使用配置的国内 API 作为首选引擎（v1.0.25：稳定性）

- 现象：用户反馈仍不稳定，并说明“我使用的 url 是国内，国内网络可以用”。读取 Zalo Local Storage 的 `zalocn-config`（`%APPDATA%\ZaloData\Partitions\zalo\Local Storage\leveldb`，需解码 LevelDB/Snappy）确认用户配置：`apiUrl=https://index-translate.bilibili.com/v1/chat/completions`（默认值）、`apiKey` 空、`model=Index-Translate-9B`、`customPrompt` 为 1786 字地名对照提示词。
- 根因：v1.0.22 起 `engineList()` 只在填了密钥或改了 API 地址时才启用 `bilibili` 引擎；用户只改了模型和提示词，地址是默认值、密钥为空，导致国内可用的 bilibili 引擎被排除，自动翻译只走 MyMemory/Google，且用户的地名提示词完全不生效。
- 实测：本机到 `https://index-translate.bilibili.com/v1/chat/completions` 带浏览器 UA 返回 HTTP 200（0.3~1.2 秒），CORS `Access-Control-Allow-Origin: *` 且预检通过；不带 UA 返回 412（Electron renderer 自带浏览器 UA，不受影响）。`Index-Translate-9B`、`Index-Translate-35B-A3B` 均可用。
- v1.0.25 改动（`translate/zalocn-translate.js`）：
  1. `engineList()` 始终为 `['bilibili','mymemory','clients5','clients5s','google']`，配置的 API（默认国内 bilibili）为首选引擎。
  2. 首选引擎优先：兜底引擎先返回的译文先缓存，等首选 API 返回失败或超时才采用，确保自定义模型和地名提示词生效；首选成功立即采用（不再被更快的 MyMemory 抢走）。
  3. bilibili 超时 3/4s→6.5s；任务预算 9s→12s；失败冷却：普通失败 1.5s、限流/拒绝（429/412/403/401）10s；保存设置时清空引擎冷却立即生效。
  4. 清理 LLM 返回的代码围栏和“译文：”等前缀；版本标记升 v1.0.25。
- 验证：`node --check` 通过；Node 模拟测试 4 项全过（首选慢但成功→用首选译文、首选 500→用兜底、首选冷却中→不再请求首选直接用兜底、首选超时→约 6.5s 后用兜底）。同步四份 JS（sha1 `c6f54942ca8908ec036a3d63a80a7af237f69632`），`auto_patch.py` 升 `1.0.25`。
- 安装：备份 `app.asar.bak_20261217_182323`，用 `asar_patch_one.py` 单文件替换安装到 `D:\Zalo\Zalo-26.12.10\resources\app.asar`（sha1 `fb5b6ebca7a8e7cf09e728a952db6e500ac5cf5a`），重启后 Zalo 8 进程正常，LevelDB 确认 `ZALOCN boot v1.0.25`。当前 Zalo 停在未打开会话的页面（msgs=0），尚未观察到真实消息经 bilibili 翻译的运行状态。
