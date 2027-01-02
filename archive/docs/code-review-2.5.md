# 闪载 2.5 (vc17) 代码审查报告

- 审查范围：`app/src/com/qwen/ghdownloader/`（MainActivity 3617 行、DownloadService、UpdateFileProvider）、`app/AndroidManifest.xml`、`build.sh`
- 审查基线：`e163be5`（2.5 / versionCode 17）
- 真机环境参考：日志显示设备为 Android 17 (API 37)；此前安装链路只在 API 34 模拟器上验证过

---

## 结论

**没有会导致崩溃或丢数据的 P0**，但自动更新这条新链路有 **5 个 P1 缺陷**：两类场景下自动更新直接失效、后台完成下载时安装引导失效、API 不可用时静默跳过完整性校验、以及每次下载泄漏一个线程池。另外有 5 个 P2 问题。

---

## P1（本次应修）

### P1-1 剪贴板有链接时，自动更新永远被跳过

- 位置：`MainActivity.java:1469-1495`（`autoFillFromClipboard`）与 `MainActivity.java:3204-3207`（`onUpdateFound`），`MainActivity.java:3136`（`updateCheckStarted`）
- 现象：冷启动时 `onWindowFocusChanged` 先把剪贴板链接填入 `urlInput`，1.2 秒后更新检查命中 `!urlInput.getText().trim().isEmpty()` → 记一条“输入框或候选列表已有内容，跳过本次自动更新”就返回；`updateCheckStarted` 已置 true，本次启动不再重试。对一个下载器来说剪贴板常有链接（通常正是复制来要下载的链接），等于更新功能在常见场景下失效。
- 修复：给“自动填入”打标记，不要把它当作阻断条件。
  ```java
  // 字段
  private boolean inputAutoFilled = false;
  // autoFillFromClipboard 中两处 setText 后
  inputAutoFilled = true;
  // startParse/doResume/用户点下载 时置 false
  // onUpdateFound 中：
  String in = urlInput.getText().toString().trim();
  if (!in.isEmpty() && !(inputAutoFilled && candidates.isEmpty())) {
      appendLog("自动更新：输入框已有用户内容，跳过本次自动更新");
      return;
  }
  if (inputAutoFilled) { urlInput.setText(""); inputAutoFilled = false; }
  ```
  若更保守：剪贴板有内容时不覆盖，但允许更新先开始下载（更新只占 urlInput 一次，且下载中 `autoFillFromClipboard` 已由 `pendingUpdateInstall` 挡住）。

### P1-2 一次更新失败后，后续启动自动更新被永久卡死

- 位置：`MainActivity.java:3177-3203`，关键条件在 `MainActivity.java:3182`
- 现象：自动更新下载失败后 `t.status = 2`、会话落盘。下次启动 `hasUnfinished()` 为 true，进入分支后 `mine` 只匹配 `t.status == 0`，于是 `onlyMine=false`，每次启动都记“有未完成的其他下载任务，跳过本次自动更新”，直到用户手动点「重试」或「取消」那个失败任务。用户根本不知道要去清。
- 修复：把“失败且名字等于本次更新资产”的任务也视为可续任务。
  ```java
  if (mine == null && t.name != null && t.name.equals(info.assetName)
          && (t.status == 0 || t.status == 2)) {
      mine = t;
  }
  ```
  并在 `doResume()` 前对 `status == 2` 的任务做 `t.status = 0; t.resetPos();`（`doResume` 里已有该逻辑，确认走的是它即可）。`t.status == 2` 但名字不同才是真正“其他未完成任务”。

### P1-3 后台完成下载时，安装引导失效且状态被清空

- 位置：`MainActivity.java:2323-2333`（完成回调）、`MainActivity.java:3235-3249`、`3277-3302`（`launchInstaller`）、`MainActivity.java:1269-1283`（`onResume` 未兜底）
- 现象：下载期间按返回键 `onBackPressed` 会 `moveTaskToBack(true)`，Activity 停在前台之后（paused，未 destroy）。下载完成后回调用 `pendingUpdateInstall = false` 清掉全部标记再调 `beginUpdateInstall()`：
  - 已授权安装 → `launchInstaller()` 在后台调 `startActivity`，Android 10+ 后台启动 Activity 一般被拦（除非用户授予过悬浮窗权限），安装器不弹；
  - 未授权安装 → `showInstallPermissionDialog()` 在已 stopped 的 Activity 上弹窗，可能不显示或返回后已失效；
  - 回来时 `onResume` 只检查 `pendingInstallAfterGrant`，没有“已下载待安装”的兜底，只能等下次启动重新下一遍。
- 修复：完成时判断前台状态，不在前台就保留标记 + 发可点击通知，回前台再续装。
  ```java
  // 字段
  private volatile boolean pendingUpdateReady = false;
  // 完成回调：先不要无条件清 pendingUpdateInstall / pendingUpdateAssetName
  if (!wasCancelled && !wasPaused && pendingUpdateInstall && ffail == 0) {
      pendingUpdateAssetName = null;       // 名字只用于下载期校验
      pendingUpdateInstall = false;
      pendingUpdateReady = true;
      if (activityResumed) {
          beginUpdateInstall();
      } else {
          appendLog("自动更新：已在后台下载完成，回前台后安装");
          // 用 NotificationManager 发一条 clickable 通知，PendingIntent 打开 MainActivity
      }
  }
  // onResume 中
  if (pendingUpdateReady && lastPublishedUri != null || lastPublishedFile != null) {
      pendingUpdateReady = false;
      beginUpdateInstall();
  }
  ```
  注意 `pendingUpdateSha256` 应在 `finalizeTask` 校验完成后才清。

### P1-4 API 失败回退 HTML 时，SHA-256 校验被静默跳过

- 位置：`MainActivity.java:2475-2498`（HTML 分支 `new ReleaseAsset(name, abs, -1)` 无 digest）、`MainActivity.java:3124-3125`、`MainActivity.java:3402-3409`（`wantSha == null` 直接放过）
- 现象：GitHub API 因限流（未认证 60 次/小时）、网络或解析异常失败时走页面解析，资产没有 `digest`，`pendingUpdateSha256` 为 null，`finalizeTask` 只校验长度就发布并安装。整个过程只写“改用页面解析”，不会提示“本次未做完整性校验”。这正是质量最不可控的路径上校验最弱。
- 修复（二选一或叠加）：
  1. 校验阶段要求有摘要，缺失就不自动安装，只提示“新版本已下载，请手动安装”；
  2. 用内置证书指纹 + APK 自身信息做二次校验，即使 HTML 回退也能验：
  ```java
  // 证书指纹写死（与 build 用 shanzai.jks 一致）
  private static final String UPDATE_CERT_SHA256 =
          "02d710eba60cc22d898c4d8e1877359eb2acde59e2f5e961e5841af49f195306";
  // 下载后、安装前：
  PackageManager pm = getPackageManager();
  PackageInfo ai = pm.getPackageArchiveInfo(tmp.getAbsolutePath(), PackageManager.GET_SIGNING_CERTIFICATES);
  // 校验 ai.packageName.equals(getPackageName())、versionCode > 当前、签名证书 SHA-256 == UPDATE_CERT_SHA256
  ```
  并在 `finalizeTask` 对 `pendingUpdateSha256 == null` 的情况明确 `appendLog("自动更新：本次无可用摘要，仅做包校验")`。

### P1-5 每次下载新建线程池且不关闭旧池，线程泄漏

- 位置：`MainActivity.java:2253`（`pool = Executors.newFixedThreadPool(sessionThreads + 1)`）、`MainActivity.java:3610-3614`（只有 `!downloading` 的 `onDestroy` 才 `shutdownNow`）
- 现象：同一 Activity 内完成一次下载后再下第二次，`pool` 被新对象覆盖，旧池的核心线程不会超时、不会退出，也没有引用可关；一次会话泄漏 `sessionThreads + 1` 个线程（默认 9 个，选 32 线程则 33 个）。下载中途暂停/取消后再次继续同样再建一池。
- 修复：在会话工作线程收尾（所有分块已结束）后关闭当前池；创建前先回收。
  ```java
  // runSession 工作线程末尾，downloading = false; 之后
  if (pool != null) { pool.shutdown(); }
  // 创建前
  if (pool != null && pool.isShutdown()) pool = null;
  ```

---

## P2（建议本轮或下轮修）

### P2-1 镜像设置不持久化，更新检查完全不尝试镜像

- 位置：`MainActivity.java:1256-1266`（`restoreEntries` 不恢复镜像勾选/前缀）、`MainActivity.java:2072-2084`（`applyMirror` 只改写 github.com 系域名）、`MainActivity.java:2453-2498`
- 现象：镜像只在 `startDownload` 时写入 `sessionMirrorOn/sessionMirrorPrefix`，并且仅随会话文件保存。冷启动、更新检查时 `sessionMirrorOn` 恒为 false；即使上次下载时勾过镜像，重启后 GitHub 直连失败就整条更新链路失败。`api.github.com` 也不在 `applyMirror` 白名单里。
- 修复：把 `mirror_enabled`、`mirror_prefix` 存进 `prefs()`，`restoreEntries` 恢复并同步 UI；`fetchReleaseAssets` 的 API/HTML 请求依次尝试直连、镜像（把 `https://github.com/...` 包进镜像前缀），都失败再报错。

### P2-2 不校验下载到的 APK 本身的 versionCode / 包名 / 签名

- 位置：`MainActivity.java:3106-3125`（版本只取自 tag/文件名的 `vcNN`）、`MainActivity.java:3147`、`MainActivity.java:3235-3249`
- 现象：如果发版时包传错或 tag 写错（如 tag 写 `vc18`、包实际是 `vc17`），客户端判定有新版 → 下载 → 调安装器 → 系统拒绝安装 → 下次启动仍判定有新版，形成“每次启动重复下载 + 安装失败”的循环。
- 修复：结合 P1-4 的 `getPackageArchiveInfo` 校验，并要求 `包内 versionCode > 当前 versionCode`，不满足则记日志、不弹安装、本次视为“无可用更新”，避免死循环。

### P2-3 Android 6–9 首次启动无存储权限时，自动更新只弹权限框就放弃

- 位置：`MainActivity.java:2113-2118`、`MainActivity.java:3224-3228`；当前没有重写 `onRequestPermissionsResult`
- 现象：系统对话框异步授权，`startDownload` 已返回；授权回来后没有任何逻辑重跑更新；`pending*` 已清。
- 修复：重写 `onRequestPermissionsResult`，在 `requestCode == 1` 且已授权时调用 `autoCheckUpdate()`（重置 `updateCheckStarted = false`），或直接 `onUpdateFound(lastUpdateInfo)`。

### P2-4 每次启动重复下载同一新版，下载目录堆积时间戳副本

- 位置：`MainActivity.java:3208-3231`、`MainActivity.java:3044-3049`（`uniqueName` 用 `System.currentTimeMillis() % 100000`）
- 现象：下载完成但用户没点系统安装（或安装失败），会话已清空；下次启动重新下载，`publishToDownloads` 又会生成 `Shanzai-2.6-vc18_12345.apk` 新文件。多次后下载目录出现多份同名不同后缀安装包。
- 修复：把“已下载待安装的 versionCode/路径”存入 `prefs()`；下次启动若版本一致则跳过下载直接引导安装（文件不存在再重下）。

### P2-5 允许明文 HTTP

- 位置：`app/AndroidManifest.xml:25`（`android:usesCleartextTraffic="true"`）
- 现象：任何 `http://` 链接都能下载，且没有摘要校验的更新回退路径若走镜像明文代理，安装包可被中间人替换。
- 修复：如果业务需要保留 HTTP 下载，至少对自动更新链路与 GitHub 域名强制 HTTPS；更彻底是 `usesCleartextTraffic="false"` 并配 `network_security_config` 仅对必要域名放行。

---

## 已确认没问题的点（本次复查）

- `cleanUrl` 已覆盖 `**url**`、`[文字](url)`、尾部中文标点（v2.4 vc11 日志里的 `...apk**` 在 2.5 源码已修复）。
- DeepSeek 解析：`data.biz_data.messages` 优先、fragments 仅 REQUEST/RESPONSE、完整响应体兜底、`shareSeq` 防旧结果覆盖，逻辑自洽。
- 断点续传：分块文件长度对齐、合并前后长度校验、分块失败降级单流前先 `awaitChunksQuietly`、`generation` 代次失效，路径正确。
- 更新包 SHA-256 校验通过后才 `publishToDownloads`，不通过不写历史、不标记成功，顺序正确。
- `DownloadService` 前台服务类型与权限、`UpdateFileProvider` 仅本应用可用（`exported=false` + 临时授权）配置正确。


---

## 2.6 (vc18) 修复记录

以上 P1-1 ~ P1-5 与 P2-2、P2-3 已在 2.6（versionCode 18）中修复，改动集中在 `MainActivity.java`。以下为逐项实现与验证。

| 项 | 修复实现 | 模拟器验证（Android 14 / API 34，Mock 指向本仓库 Release 结构） |
|---|---|---|
| P1-1 | 新增 `autoFilledInput` 记录剪贴板自动填入内容；`onUpdateFound` 中仅当输入框仍等于该内容且候选列表为空时，才视为“未被用户修改”，允许更新覆盖；其他填入入口清空该标记 | 剪贴板写入普通链接后启动：日志 `自动更新：输入框为剪贴板自动填入，改为下载新版本`，随后正常下载并安装 |
| P1-2 | `onUpdateFound` 将同名且 `status == 2`（失败）的更新任务视为可续任务，走 `doResume()` 重置进度重下；作废任务（`status == 3`）在 `hasUnfinished()` 中忽略 | Mock 返回错误 `digest`：下载失败 `status=2` 并保留会话；切换为正确 `digest` 后重启：日志 `继续上次未完成的新版本下载` → 下载、校验通过并调起安装器 |
| P1-3 | 新增 `pendingUpdateReady / pendingUpdateReadyName`：完成回调区分前台/后台；后台保留待安装状态并调用 `notifyUpdateReady()` 发通知（渠道 `shanzai_update`，点击打开应用）；`onResume` 兜底继续 `beginUpdateInstall()`；`beginUpdateInstall` 与 `doCancel` 取消通知 | Mock 限速下载中按 Home 切后台：下载完成日志 `当前不在前台，回到应用后继续安装`，通知栏出现“新版本已下载完成”，未直接弹安装器；重新打开应用后日志 `回到应用，继续安装新版本` 并调起系统安装器 |
| P1-4 | `finalizeTask` 对更新包无条件执行 `verifyUpdateApk()`（包名、包内 versionCode、签名证书指纹）；API 有 digest 时再校验整包 SHA-256；无 digest 时写日志说明 | 让 API 返回 404 触发页面回退：日志 `GitHub API 解析失败(HTTP 404)，改用页面解析` → `安装包校验通过（包名一致、包内 vc19、签名指纹匹配）` → `本次无可用 SHA-256 摘要（页面回退），已按包签名与版本信息校验` → 调起安装器 |
| P1-5 | `runSession` 使用局部变量 `sessionPool`，在任务 Runnable 的 `try/finally` 中 `pool.shutdown()`，并仅当字段 `pool` 仍指向本次池时关闭，避免误关新会话池 | 自动更新下载完成后检查应用进程线程：无 `pool-*` 线程残留；`cache/` 下校验副本已删除 |
| P2-2 | `verifyUpdateApk()` 要求包名等于 `com.qwen.ghdownloader`、包内 `versionCode >` 当前版本、签名证书 SHA-256 等于 `UPDATE_CERT_SHA256`（`02d710eb...5306`，与 `shanzai.jks` 一致）；确定性不符抛 `UpdateVerifyException`，任务置 `status=3` 作废并写入 `update_bad_asset`，后续启动遇到同一 `tag|资产名` 直接跳过；重新开关「自动更新」时清除该记录 | 用包内 vc17 的 APK 冒充 tag/文件名 `v2.7-vc19`：日志 `校验未通过，已放弃该版本：安装包 versionCode 未高于当前版本（包内 vc17，当前 vc18）`，不发布、不弹安装；再次启动日志 `该版本安装包上次校验未通过，已跳过（v2.7-vc19）`，Mock 仅收到一次 API 请求、无下载请求 |
| P2-3 | `onUpdateFound` 在 Android 6–9 缺存储权限时保存 `pendingUpdateInfo` 并请求权限；新增 `onRequestPermissionsResult`，授权后继续 `onUpdateFound(info)`，拒绝则记日志放弃 | 沙箱仅有 API 34 模拟器，未在 API 23–28 上实测；代码路径编译通过，逻辑为授权成功后异步续跑 |
