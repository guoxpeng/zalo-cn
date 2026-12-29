# Zalo中文增强模块 v3.0.45

- 版本号：`3.0.45`（`versionCode: 78`）
- 配套桥接：`com.eta.iflytekapi 1.0.15`（versionCode `16`）

## 本轮更新（v3.0.41 → v3.0.45）
- **讯飞桥接防弹窗与严格门控**：ACK 超时由 `250ms` 放宽至 `1200ms`，`IDLE_MAX_MS` 调整为 `20s`；TCP 超时绝不拉起讯飞前台；新增 `ensureHostIfSelected`，仅在明确选中 `iflytek` 且连接被拒时唤起一次宿主，切换其他 API 绝不打开讯飞翻译。
- **全面触发式省电改造**：移除 `MessageHook` `600ms` 永久轮询，改为单次防抖事件驱动扫描；`HostConfigBridge` 缓存提升至 `30s`；移除冷启动全库 `selfCheck` 线程，不再启动时扫描 65 个 SQLite 会话库。
- **主线程 0 磁盘 I/O 与内存优化**：`archiveMessage` / `resolveThreadName` 移至单线程 daemon `ARCHIVE_POOL`；`ArchiveReceiver` 回退分支补全身份共享；清理 `RecallOriginal` 87 行死缓存（`WAITING_PREV` / `*_BY_SEQ`），`ROW_SEQ` 改为 `WeakHashMap`。
