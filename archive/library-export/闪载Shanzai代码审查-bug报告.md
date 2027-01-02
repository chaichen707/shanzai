# 闪载 Shanzai 代码审查 · Bug 报告

- **审查对象**：`github.com/chaichen707/shanzai`（当前源码 v3.2 / versionCode 33）

- **技术栈**：纯 Java + 原生 Android SDK，minSdk 21 / targetSdk 34，无第三方依赖

- **审查范围**：`MainActivity.java`(5814 行) / `DownloadService.java` / `FloatBallService.java` / `UpdateFileProvider.java` / `AndroidManifest.xml` / `network_security_config.xml` / `build.sh`

- **审查方式**：双视角静态审查（工程实现层 + 测试边界层），并对全部关键结论逐条回读源码核实

---

## 结论摘要

| 级别 | 数量 | 说明 |
| --- | --- | --- |
| P0（崩溃/丢数据/安全漏洞） | 0 | 两轮均未发现可被外部直接触发的高危路径 |
| P1（核心功能失败/数据完整性） | 5 | 首轮 4 + 第二轮 1（镜像配置未同步） |
| P2（功能缺陷/边界问题） | 25 | 首轮 10 + 第二轮 15 |
| P3（代码质量/隐患） | 19 | 首轮 11 + 第二轮 8 |
| **合计** | **49** | 两轮去重合并、逐条回读源码核实 |

> 已确认无问题的部分：`UpdateFileProvider` 路径穿越拦截、`verifyUpdateApk` 三重校验、206/200 与 Content-Range 起点校验、`sanitizeName` 非法字符处理、MediaStore Downloads + IS\_PENDING、前台服务 dataSync 类型、悬浮窗 `canDrawOverlays` 版本分支——均已实现正确，不重复报告。

---

## P1 · 核心功能失败 / 数据完整性

### P1-1 订阅基线下载成功后从不回写 → 新版本永远下载不到（最严重）

- **位置**：`MainActivity.java:5069-5072`、`5099`、`5137-5142`

- **证据**：
  ```java
  // checkSubscription 只在首次配置时写基线
  if (!hasBaseline) { s.assetName = newName; s.assetUrl = newUrl; s.tag = newTag; ... }
  // hasBaseline 且 changed 时仅打日志，不回写新值
  ...
  // downloadSubscription 用的仍是旧 assetUrl
  String url = s.assetUrl.isEmpty() ? s.url.trim() : s.assetUrl;
  ```

- **为什么是 bug**：GitHub Release 类订阅首次跑通后（基线 v1），官方发布 v2 时 `checkSubscription` 判「发现新版」→ `downloadSubscription` 却用**旧的 **`s.assetUrl`** 重新下载 v1 → 下载后 SHA 与本地基线一致 → 走 5137 行去重分支标「已是最新」并返回。**v2 永远不会被下载**，且每 10 分钟节流周期全量白下载一遍 v1（MAA 资产动辄数百 MB）。

- **修复方向**：`downloadSubscription` 下载前/成功后，把 `checkSubscription` 已算出的 `newTag/newName/newUrl/newEtag/newLm/newLen` 回写到订阅基线再 `saveSubscriptions()`。

### P1-2 订阅下载无完整性校验 → 截断文件被当作「新版本」发布并固化为基线

- **位置**：`MainActivity.java:5116-5121`、`5134-5148`

- **证据**：
  ```java
  while ((n = in.read(buf)) > 0) out.write(buf, 0, n);   // 服务器提前断流 → 返回 -1 → 循环正常退出
  ok = true;                                             // 无条件认为成功
  String sha = sha256File(tmp);                          // 对可能已截断的文件算 SHA
  s.sha256 = sha; s.length = len;                        // 坏基线被持久化
  ```

- **为什么是 bug**：主下载引擎对每个任务都有「长度校验失败即抛异常」的出口（`finalizeTask:5587`），订阅链路完全没有：既不核对 `Content-Length`（API 路径已拿到 `a.size`/`newLen` 却未传入比对）。弱网下服务器干净地提前断开，`read` 返回 -1 循环退出、`ok=true`，截断文件照常发布、发通知、并把截断后长度/SHA 写进基线，之后永远显示「已是最新」。用户拿到损坏文件且 App 认为正常。

- **修复方向**：下载后校验 `tmp.length() == 期望长度`（`conn.getContentLength()` 或 Release 路径的 `newLen`），不符按失败处理、不更新基线、不发布。

### P1-3 API\<29 订阅 APK 安装必然失败（或安装到错误的同名文件）

- **位置**：`MainActivity.java:5193-5206`（落子目录）→ `5243-5263`（subscribeInstall）→ `UpdateFileProvider.java:24-34`

- **证据**：
  ```java
  // publishSubFile API<29：落点是 Download/ShanzaiAutoUpdate/
  File d = new File(Environment.getExternalStoragePublicDirectory(...), "ShanzaiAutoUpdate");
  File dst = new File(d, name);
  return dst.getAbsolutePath();
  ```

  ```java
  // UpdateFileProvider.uriFor 只编码文件名，fileFor 只按文件名拼 Download 根目录
  public static Uri uriFor(File file) { return Uri.parse("content://" + AUTHORITY + "/" + Uri.encode(file.getName())); }
  File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
  return new File(dir, name);
  ```

- **为什么是 bug**：Android 9 及以下订阅文件保存在 `Download/ShanzaiAutoUpdate/<name>`，但 Provider 把 URI 映射回 `Download/<name>`。`openFile` 时目标不存在 → `FileNotFoundException` → **订阅 APK 在 Android 9 及以下全部安装失败**。更糟的是若 Download 根目录恰好有同名文件，Provider 会把那个不相干文件交给安装器安装。

- **修复方向**：把相对路径编进 URI（如 `content://authority/shanzai/ShanzaiAutoUpdate/<name>`），Provider 侧校验后拼回完整路径；或 API\<29 时订阅文件也直接落到 Download 根目录。

### P1-4 下载中 Activity 重建 → 新旧两个实例并发写同一任务，可能损坏文件

- **位置**：`MainActivity.java:168/175-178`（字段均为实例级）→ `468`（loadSession）→ `3275-3287`（doResume）→ `5805-5813`（onDestroy）

- **证据**：
  ```java
  // 所有状态都是实例字段，无进程级单例守卫
  private final List<Task> tasks = new ArrayList<>();
  private ExecutorService pool;
  private volatile boolean downloading = false;
  ...
  // onDestroy 下载中不关线程池（有意保活），但也不阻止新实例再启动一个会话
  protected void onDestroy() {
      if (!downloading) { cancelled = true; if (pool != null) pool.shutdownNow(); }
  }
  ```

- **为什么是 bug**：`configChanges` 只覆盖了 `orientation|screenSize|keyboardHidden|screenLayout`，**深浅色切换（uiMode）、locale、字号/显示大小、分屏**等会触发 Activity 重建。旧实例线程继续写 `name.part.N` 与 session.txt；新实例 `downloading=false`，`loadSession()` 恢复出未完成任务，用户点「继续」→ 两个会话同时写同一套文件；旧会话结束时 `DownloadService.stop()` 还会把新会话的前台服务一起停掉。

- **修复方向**：把「是否有活跃下载会话」做成进程级单例（静态标志或移入 Service），Activity 重建后据此恢复 UI 而不允许再次 `runSession`。

---

## P2 · 功能缺陷 / 边界问题

### P2-1 文件字节数小于线程数时，多线程下载必然失败（空分块触发 FileNotFoundException）

- **位置**：`MainActivity.java:413-414`、`3913-3916`、`5623-5634`、`5660-5674`

- **证据**：`size=3`、8 线程时 `start(0)=0, end(0)=-1`（空块）。空块不进 `todo`、chunk 文件从不创建；`mergeChunks` 中 `expect=0`、`actual=0` 通过 `actual != expect` 校验，随后 `copyExact` 对不存在的文件 `new FileInputStream(cf)` 抛 `FileNotFoundException`。

- **触发条件**：服务器支持 Range 且文件字节数 \< 所选线程数（默认 8 线程即 \<8 字节；选 32 线程则 \<32 字节）。

- **修复方向**：`mergeChunks` 跳过 `expect <= 0` 的块，或对空块显式创建空文件。

### P2-2 暂停/取消多块任务固定卡顿约 35 秒

- **位置**：`MainActivity.java:3918`、`3959-3965`、`5527-5536`

- **证据**：`chunkDone = new CountDownLatch(todo.size())`，`countDown()` 只在 `run()` 的 finally 里（3928 行）。分块数 \> 线程池线程数时，排队中尚未启动的 future 被 `cancel(true)` 后 `run()` 不执行 → 永不 countDown → `latch.await(35, TimeUnit.SECONDS)` 每次等满 35 秒才超时返回。

- **触发条件**：暂停/取消/出错中止时 `todo.size() > sessionThreads`（如 32 块 / 8 线程）。

- **修复方向**：`awaitChunksQuietly` 改为等待「已启动 future 数」，或对未启动 future 先 `countDown()` 再 cancel。

### P2-3 暂停落在「发布阶段」→ 已完成任务复活 → 合并失败 → 整文件重下

- **位置**：`MainActivity.java:5582-5611`（finalizeTask 发布+清理无暂停断点）、`3407/3413`（runSession 循环）、`5629-5631`（mergeChunks）

- **证据**：`finalizeTask` 入口检查一次 `paused` 后，`publishToDownloads`（大文件复制数秒）与 `deleteTaskTemp` 不可中断；此时任务 `status` 仍为 0，而分块/合并临时文件已被删。恢复后 `todo` 为空 → `mergeChunks` 报「第 1 块文件不完整」→ 任务置失败 → 重试 `resetPos()` 整文件重下，Downloads 出现两份文件。

- **修复方向**：发布成功后设「已发布」标记，`runSession` 对已发布任务直接置完成；或发布后不再受 `paused` 影响、由调用方按返回值区分。

### P2-4 失败重试 / 继续时 `resetPos()` 清空全部断点进度

- **位置**：`MainActivity.java:3281-3283`（doResume）、`3292-3293`（retryFailed）、`5687-5689`（alignChunkFiles 截断）

- **证据**：`if (t.status == 2) { t.status = 0; t.resetPos(); }` → `alignChunkFiles` 中 `want=0`、`actual > want` → `raf.setLength(0)`。8 线程下载 2GB 文件在第 7 块 90% 失败后点「继续」，8 个分块已下的 \~1.8GB 全部被截断重下。

- **修复方向**：`status==2` 且 `rangeOk` 时保留 pos，交给已有的 `alignChunkFiles + mergeChunks` 校验链路；仅对 `!rangeOk` 任务清零。

### P2-5 未解析直接下载多行输入 → 换行写入 session.txt → 全部断点丢失

- **位置**：`MainActivity.java:3207-3214`（兜底）、`2685-2695`（saveSession 原样写 t.url）、`2726-2748`（loadSession 逐行解析失败即清空）

- **证据**：`startDownload` 兜底把整段输入（含 `\n`）当单个 URL；`saveSession` 用 `\t`/`\n` 做分隔但不过滤控制字符；`loadSession` 某行 `Long.parseLong` 抛异常 → `catch { tasks.clear(); return false; }`。

- **触发条件**：粘贴两行链接后不点「解析」直接点 ▶，下次启动所有未完成任务与分块进度索引清空（.part 文件残留但无任务引用）。

- **修复方向**：兜底分支按行拆分取第一个合法 URL；`saveSession` 写入前过滤 `\t\r\n`；`loadSession` 改为单行容错（跳过坏行而非全清）。

### P2-6 自动更新包校验可被「文件名净化后不一致」静默跳过

- **位置**：`MainActivity.java:5591`（`pendingUpdateAssetName.equals(t.name)`）→ `3240`（`t.name = sanitizeName(c.name)`）

- **证据**：`pendingUpdateAssetName` 存 Release 资产原始名，而任务名经 `sanitizeName`（非法字符替换、超 120 字符截断）。只要资产名含 `\ / : * ? " < > |` 或超 120 被截断，两者不再相等 → **包名/包内版本/签名指纹整套校验被静默跳过**，文件直接发布并进入安装流程。

- **修复方向**：校验判定不依赖文件名——给 `Task` 加 `isUpdateAsset` 标志位，凡是更新任务无条件 `verifyUpdateApk`。

### P2-7 saveSubscriptions 非原子写 + 并发无锁 + 损坏即整体重置

- **位置**：`MainActivity.java:4904-4935`、`4895-4901`、`4942-4949`

- **证据**：`new FileOutputStream(subFile())` 先 truncate 再写，无 tmp+rename；`setSubState` 在 worker 线程调用 `saveSubscriptions`，与 UI 增删订阅并发（无同步）可致 `ConcurrentModificationException` 被 `catch (Exception ignored)` 吞掉或「已删订阅复活」；写入中断 → JSON 解析失败 → `catch` 清空并重置为默认两条订阅。

- **修复方向**：写临时文件 + `renameTo` 原子替换；解析失败时备份坏文件并提示，而非静默重置；对 `subscriptions` 读写统一加锁。

### P2-8 订阅 APK「安装」零校验，与自动更新链路安全策略不一致

- **位置**：`MainActivity.java:5243-5263`（subscribeInstall 直接 `launchInstaller`）对比 `5591-5594`（自动更新强制 `verifyUpdateApk`）

- **为什么是 bug**：自动更新链路做了包名/版本/签名三重校验，而订阅下载的 .apk（来自用户配置的任意仓库）点「安装」时零校验直接调起安装器。若订阅源被接管或匹配规则误命中恶意资产，用户会在「闪载已下载」的信任上下文里安装任意 APK。

- **修复方向**：`subscribeInstall` 安装前复用 `verifyUpdateApk` 思路（至少校验包名 + 签名指纹）。

### P2-9 直链订阅 + CDN 轮转签名 URL → 每次检查误判「发现新版」重复全量下载

- **位置**：`MainActivity.java:5049-5063`

- **证据**：`newUrl = si.finalUrl`（302 后的最终 URL，常带轮转签名 query），`subDiffers(newUrl, s.assetUrl)` 每次探测都不同 → `changed` 恒为 true → 每节流周期重复全量下载（SHA 相同后走「内容一致」分支止损，但流量已全量消耗）。

- **修复方向**：直链基线只记录原始订阅 URL，变更判据用 ETag/Last-Modified/长度，URL 不参与比较。

### P2-10 订阅下载成功后临时文件 `sub_<id>.part` 永不删除

- **位置**：`MainActivity.java:5101`、`5137-5151`、`5164-5207`

- **证据**：成功路径只有「内容相同」分支（5138 行）调 `tmp.delete()`；正常成功路径 `publishSubFile(tmp, ...)` 只复制不删源，随后无任何清理。MAA/终末地安装包动辄上百 MB，每次更新残留一份完整副本，只增不减。

- **修复方向**：发布成功后 `tmp.delete()`，失败路径 catch 中同样清理。

---

## P3 · 代码质量 / 隐患

| # | 位置 | 问题 | 修复方向 |
| --- | --- | --- | --- |
| P3-1 | `MainActivity.java:5008` | `subPool` 从不 shutdown，Activity 每次重建泄漏 2 个核心线程 | onDestroy 关闭 subPool |
| P3-2 | `MainActivity.java:3869-3878`、`3990-3993` | 服务端长度变化/NoRange 降级时 `doneBytes` 不回退，进度可短暂虚高（仅显示层，被 clamp 兜住） | 同步 `doneBytes.addAndGet(-旧值)` |
| P3-3 | `MainActivity.java:4362-4373` | `parseVc` 正则 `(?i)vc(\d+)` 无边界，资产名内嵌「vc+数字」（如 `xavc99`）可被误当 versionCode，并经 `bad_asset` 机制永久卡死该 tag 更新 | 加词边界 \`(?i)(?:^ |
| P3-4 | `MainActivity.java:4075-4077` | 0 字节文件永远下载失败（`pos<=0` 抛异常） | Content-Length==0 按「空文件成功」处理 |
| P3-5 | `MainActivity.java:3567-3569`、`4961-4964` | `URLDecoder.decode` 误用于路径段，`+` 被解码为空格（`MAA-5.1+hotfix.zip` → `MAA-5.1 hotfix.zip`） | 解码前先把 `+` 换回 `%2B`，或仅对查询串 decode |
| P3-6 | `MainActivity.java:524-525` | `SHARE_LINK_PATTERN` 字符类 `[\w\-./...]` 不含中文，含未转义中文的 URL 被截断 | 补 `\p{IsHan}` 或改用 `https?://\S+` |
| P3-7 | `MainActivity.java:5009-5011` | 订阅 10 分钟节流用 wall clock，受系统时间回拨/前拨影响 | 改用 `SystemClock.elapsedRealtime()` |
| P3-8 | `DownloadService.java:31` | `wakeLock.acquire()` 无超时，进程被强杀时锁不释放 | `acquire(4*60*60*1000L)` 兜底 |
| P3-9 | `MainActivity.java:4054-4057`、`4175-4177` | 分块偏移 `(int)` 截断，单块 &gt;2GB 时 `remain` 溢出为负（&gt;64GB 文件 + 32 线程，极端） | `w = (int) Math.min(remain, 8192)` 之类 |
| P3-10 | `MainActivity.java:2822-2832`、`3610-3621` | `fetchText`/`httpGetTextOnce` 异常路径 InputStream 未关闭 | finally 中关流 |
| P3-11 | `build.sh:39-45` | `LAST_CODE` 未校验数字，文件损坏时 `[ -le ]` 报错且信息误导 | 加数字校验与友好提示 |

---

## 修复优先级建议

1. **P1-1、P1-2（订阅链路，必改）**：订阅功能当前实际处于「下载旧版 + 无完整性保障」的失效状态，修完建议构造「发布 v2 后连续两个检查周期」用例验证基线回写与不重复下载。

2. **P1-3**：修 Provider 子目录映射，恢复 API\<29 订阅 APK 安装。

3. **P1-4 + P2-2 + P2-3**：并发会话与暂停时序，解决「双写」「35 秒卡顿」「发布期复活」三个体验/数据问题。

4. **P2-4、P2-5、P2-7**：断点续传与配置持久化的健壮性。

5. **P2-6、P2-8**：安全兜底补齐（更新包校验不依赖文件名、订阅 APK 安装前校验）。

6. 其余 P3 随迭代逐步清理。

> 附注：P2-1（空分块）此前一轮审查曾被误判为「正确」，本轮已据 `mergeChunks` + `copyExact` 实际逻辑确认是真实缺陷，请一并纳入修复。

---

# 第二轮深度审查（新增 24 条）

> 聚焦首轮覆盖较薄的自动更新/安装链路、分享与剪贴板、悬浮球、日志、UI 交互与设置持久化、构建脚本与文档；与首轮 25 条已去重，所有结论均逐条回读源码核实。编号 `R2-` 前缀以区分首轮。

## R2-P1 · 核心功能失效

### R2-P1-1 镜像加速开关未同步到 `sessionMirrorOn` → 订阅与自动更新完全不走镜像

- **位置**：`MainActivity.java:1610,1614-1616`、`170-171`、`2722-2723`、`3231-3232`、`3630-3637`、`5100`

- **证据**：设置页开关只写 `prefs().edit().putBoolean("mirror_on", ...)`，而 `sessionMirrorOn/sessionMirrorPrefix` 是实例字段，**仅在 **`startDownload()`**（3231-3232）** 才从 UI 同步；订阅下载（5100）与 HTML 回退（3631）都读 `sessionMirrorOn`。

- **触发条件与后果**：全新安装或上次手动下载未开镜像时，用户在设置页打开镜像加速并填好前缀，**不先手动跑一次下载**，直接等订阅检查或点 ↻：`fetchWithMirrorFallback` 与 `downloadSubscription` 因 `sessionMirrorOn=false` 直接走原 URL，镜像前缀完全失效；国内网络下订阅报「探测失败」、自动更新检查失败。与 `README.md:33`「镜像开关与前缀重启后保持；下载资产时遵循镜像开关」不符。

- **修复方向**：把「当前镜像配置（prefs）」与「活跃下载会话快照（sessionMirrorOn）」拆开：订阅、Release 解析与镜像回退读前者；正在续传的 `downloadTaskInner` 仍读后者以保证同一会话 URL 一致。

## R2-P2 · 功能缺陷 / 误导性行为

### R2-P2-1 `manualCheckActive` 在 `onUpdateFound` 之前复位 → 手动检查的跳过原因永不弹 Toast，且先误报「开始下载」

- **位置**：`MainActivity.java:4509,4520,4538-4539,4566-4569,4585,4596-4662`

- **证据**：4509 置 `manualCheckActive = true`，4520 在 UI runnable 开头即 `manualCheckActive = false`（注释「先复位」），而 `updateSkip` 在 4569 才检查该标志。4538 又先弹「发现新版本 X，开始下载」，4539 才调 `onUpdateFound`。

- **触发条件与后果**：手动点 ↻ 命中任一 `updateSkip` 分支（非 WiFi、输入框有内容、有下载进行中、`update_bad_asset`、存储权限未授予、旧更新任务卡住）时，Toast 恒不弹出（`if (manualCheckActive)` 为死代码），状态栏虽写入原因但用户看不到；且先弹「开始下载」再静默跳过，造成误导。

- **修复方向**：把 `manualCheckActive = false` 移到 runnable 的 `finally`（`onUpdateFound` 返回后）；把 4538 的「开始下载」Toast 延后到确认未 skip 之后。

### R2-P2-2 `update_bad_asset` 仅按 `tag|assetName` 记录且无过期 → 同 tag 修复版安装包被永久跳过

- **位置**：`MainActivity.java:3427-3431`、`4575-4579`、`1690-1693`

- **证据**：`badKey = tag + "|" + assetName` 写入 `update_bad_asset`，4576 命中即 `updateSkip` 并 `return`；`doCancel()`（3309）不清除此键。

- **触发条件与后果**：某次更新包因校验失败被记录后，维护者在**同一 Release tag 下重新上传修复 APK**（资产名不变），此后每次启动与手动检查 `badKey` 恒等，永远跳过该版本。唯一解是去设置页把「自动更新」开关关掉再打开（1692 才 `remove`），用户无从得知。

- **修复方向**：`badKey` 纳入失败资产摘要/长度或写入时间戳并设有效期（如 24 小时）；或提供「清除校验失败记录并重试」显式入口。

### R2-P2-3 `shareSeq` 仅由 DeepSeek 分享递增 → 在途旧结果覆盖更新的普通分享/剪贴板链接

- **位置**：`MainActivity.java:179-180`、`497-519`、`545-564`、`582-587`、`2462,2471`

- **证据**：`shareSeq.incrementAndGet()` 只在 `fetchDeepSeekShare`（546）调用；普通 `handleShareIntent`（516 `urlInput.setText`）与 `autoFillFromClipboard`（2471 `urlInput.setText`）均未递增。

- **触发条件与后果**：DeepSeek 分享请求在途（读超时各 15 秒），期间收到另一条普通文本分享或切回应用触发剪贴板自动填入，旧 DeepSeek 回调的 `seq` 仍等于当前值，`showShareLinks` 会把用户最新链接覆盖掉（单链接覆写并自动 `startParse`，多链接弹窗打断）。

- **修复方向**：在 `handleShareIntent` 与 `autoFillFromClipboard` 每次写入 `urlInput` 前统一 `shareSeq.incrementAndGet()`。

### R2-P2-4 手动「粘贴」不更新 `lastClipboardHandled` → 回前台自动填入旧剪贴板覆盖用户输入

- **位置**：`MainActivity.java:2455,2470,2482,2552-2583`

- **证据**：`autoFillFromClipboard` 用 `t.equals(lastClipboardHandled)` 去重（2455）；`pasteFromClipboard` 只在 DeepSeek 分支（2558）与 `links` 非空分支（2575）记录，**纯 URL 填入分支（2567）未记录**。

- **触发条件与后果**：点「粘贴」填入剪贴板中的单个链接，随后手动把 `urlInput` 改成别的链接；切到后台再回前台，`autoFillFromClipboard` 发现 `lastClipboardHandled` 不匹配，重新用剪贴板旧链接覆盖用户编辑。

- **修复方向**：`pasteFromClipboard` 所有成功填入分支（2567、2575 及多链接弹窗 2542）都设置 `lastClipboardHandled = text`。

### R2-P2-5 Android 13+ 拒绝通知权限后「通知栏常驻入口」仍保存为已开启且静默失败

- **位置**：`MainActivity.java:2147-2156`、`2189-2192`、`2263-2266`

- **证据**：`toggleNotifyEntry(true)` 请求权限码 3 后**不 return**，无条件 `setEntryNotification(true)` 与 `prefs().edit().putBoolean("notify", true)`；`onRequestPermissionsResult` 只处理 `requestCode == 1`，请求码 3 被忽略；`notifySubDone`/`notifyUpdateReady` 都显式检查 `POST_NOTIFICATIONS`，唯独 `setEntryNotification` 没有。

- **触发条件与后果**：Android 13 首次勾选开关 → 点「不允许」→ 开关保持勾选且持久化 `notify=true`，但无通知权限导致通知从未出现；此后每次启动 `restoreEntries()` 都恢复为开启并重复静默失败，且因开关已开不会再触发权限请求，形成无法自愈的假开启状态。

- **修复方向**：`onRequestPermissionsResult` 增加 `requestCode == 3` 分支：未授权时回滚 Switch 与 `notify` 偏好并 `nm.cancel(2)`；`setEntryNotification`/`restoreEntries` 在 API≥33 先校验权限。

### R2-P2-6 `runlog.txt` 无上限增长 + `exportLog` 在 UI 线程全量读入内存后才截断

- **位置**：`MainActivity.java:2308-2322`、`2340-2368`、`680-687`、`1675-1679`

- **证据**：`appendLog` 仅对内存 `recentLogs` 限 400 行，磁盘 `runlog.txt` 只追加无轮转（2314）；`exportLog` 在 UI 线程 `while ((line = r.readLine()) != null) all.append(...)` 全量装入 `StringBuilder`，**读完后**才 `substring` 取末尾 200000 字符（2360-2363）；日志还夹带 DeepSeek 响应体前 500 字预览（687）与当前输入框链接（2352）。

- **触发条件与后果**：订阅每 10 分钟检查、DeepSeek 分享、下载重试持续写日志，文件单调增长；日志达数十 MB 时点「导出日志」内存峰值翻倍并触发 ANR/OOM；导出的全文经 `ACTION_SEND` 分享，夹带用户 URL 与聊天响应预览，存在隐私外泄风险。

- **修复方向**：`appendLog` 增加文件大小轮转（如超 512KB 保留尾部重写）；`exportLog` 改后台线程仅读末尾 200000 字符；导出前对 URL 与响应预览脱敏或提供不含正文选项。

### R2-P2-7 搜索过滤下「全选/全不选」与「已选计数」包含隐藏候选，与下载口径矛盾

- **位置**：`MainActivity.java:1245-1252`、`1889-1898`、`2075-2080`、`3194-3199`

- **证据**：`selectAllBtn` 与 `updateSelectedCount()` 遍历全部 `checkBoxes`，而 `startDownload()` 有 `if (cb.getVisibility() != View.VISIBLE) continue;`。

- **触发条件与后果**：10 个候选 → 搜索 `apk` 仅剩 2 个可见 → 取消全部勾选后点「全选」→ 计数显示 `10/10 已选`，点 ▶ 实际只下载 2 个；反向操作会无声改写用户已勾选的隐藏候选。

- **修复方向**：`selectAllBtn` 与 `updateSelectedCount()` 均按 `getVisibility() == View.VISIBLE` 过滤，与 `startDownload()` 口径统一。

### R2-P2-8 线程数 / 限速 / 仅 WiFi 未持久化，重启后 UI 复位但续传仍按旧会话参数

- **位置**：`MainActivity.java:1554-1591`、`2720-2724`、`3222-3233`、`3278`、`3334`、`3399`

- **证据**：`threadSpinner.setSelection(3)`（固定 8）、`limitSpinner.setSelection(0)`（固定不限）、`wifiCheck` 无持久化读取；`loadSession()` 只把 `session.txt` 首行读入字段，不回写控件；`runSession()` 用 `sessionThreads/sessionLimit` 建线程池与限速器。

- **触发条件与后果**：设置 32 线程、2MB/s、仅 WiFi → 启动下载 → 杀进程重启：UI 显示 8 线程/不限/仅 WiFi 关闭，点「继续」却按 32 线程 + 2MB/s 执行；`doResume()` 的 `wifiCheck.isChecked()` 读到 false，在流量下直接续传，绕过仅 WiFi 策略。

- **修复方向**：把 `threads/limit/wifi_only` 写入 `prefs()`，`buildUi()`/`loadSession()` 后同步控件，续传时以控件值为准。

### R2-P2-9 `retryFailed()` 绕过「仅 WiFi 下载」校验

- **位置**：`MainActivity.java:3290-3297`（对照 `3222-3224`、`3278-3280`）

- **证据**：`startDownload()` 与 `doResume()` 都有 `wifiCheck.isChecked() && !isWifi()` 守卫，唯独 `retryFailed()` 没有，直接 `runSession()`。

- **触发条件与后果**：勾选仅 WiFi → WiFi 下下载失败 → 切移动数据 → 点「重试失败项」→ 在流量下重下整文件（叠加首轮 P2-4 的 `resetPos()` 丢断点，流量浪费更大）。

- **修复方向**：`retryFailed()` 入口补同样的 WiFi 守卫与 toast 提示。

### R2-P2-10 订阅「发现新版（等待WiFi）」仍显示「下载」按钮，且下载链路不校验 `wifiOnly`

- **位置**：`MainActivity.java:5078-5081`、`5096-5103`、`5339-5355`

- **证据**：`setSubState(s, "发现新版（等待WiFi）", "")` 仍 `startsWith("发现新版")`，因此 5339 显示「下载」按钮；`downloadSubscription()` 全文无 `isWifi()` 调用。

- **触发条件与后果**：订阅开启「仅 WiFi 时下载」→ 移动数据下点「全部检查」→ 状态显示「等待WiFi」但「下载」按钮可点 → 点下去直接在蜂窝网络全量下载数百 MB 资产，与文案直接冲突。

- **修复方向**：`downloadSubscription()` 入口补 `if (s.wifiOnly && !isWifi())` 拦截；或等待 WiFi 状态禁用手动下载按钮。

### R2-P2-11 混合「已知大小 + 未知大小」批量下载时百分比与状态文案可超过 100%

- **位置**：`MainActivity.java:3336-3342`、`3359-3368`、`3380`、`4062`、`4181`

- **证据**：`totalBytes` 只累加 `t.size > 0` 的任务（3338），但 `doneBytes` 随所有任务所有分块的写入累加（4062/4181）。

- **触发条件与后果**：批量粘贴 21 个直链（第 21 个因 `probed >= 20` 未探测，`size=-1`），或任一服务器不返回 `Content-Length`：分母只含已知任务，分子含未知任务，大号百分比显示 `200.0%`，进度条 clamp 满格，ETA 消失。

- **修复方向**：`doneBytes` 只对 `t.size > 0` 的任务累加；或未知大小任务单独统计并在百分比/ETA 中排除。

### R2-P2-12 `lastSubCheckTime` 为实例字段，Activity 重建后 10 分钟订阅节流失效

- **位置**：`MainActivity.java:137`、`2206`、`474-481`、`5007-5011`

- **证据**：`private long lastSubCheckTime = 0L;` 与 `if (!manual && now - lastSubCheckTime < 10 * 60 * 1000L) return;`。

- **触发条件与后果**：`uiMode`/locale/字体/分屏等未列入 `configChanges` 的变更触发重建 → 新实例 `lastSubCheckTime=0` → `onResume()` 立即提交全部订阅检查，绕过 10 分钟节流；叠加首轮 P1-1 会再次触发全量文件下载。附带现象：冷启动时 `onResume()` 先置位该时间戳，使 `onCreate` 中 `postDelayed(2500L)` 的订阅检查恒被节流掉。

- **修复方向**：节流时间戳改为进程级静态字段或写入 `prefs()`，并统一冷启动检查入口。

### R2-P2-13 编辑订阅不重置基线也不触发检查，修改链接/匹配规则后界面停留在旧状态

- **位置**：`MainActivity.java:5414-5491`（关键 `5465-5486`）

- **证据**：保存时只更新 `name/url/wifiOnly/autoDownload/matchRules` 并 `saveSubscriptions()`；仅 `if (isNew && !s.url.isEmpty())` 才提交 `checkSubscription(s, true)`，编辑路径不清空 `assetName/assetUrl/tag/etag/length/sha256/state`。

- **触发条件与后果**：已有订阅显示「已是最新」→ 编辑把链接改成另一仓库或把匹配规则从 `win-x64,zip` 改为 `linux-x64,tar.gz` → 保存后界面仍显示旧资产名与「已是最新」，「下载」按钮不出现，用户以为编辑没生效，必须再手动点「全部检查」或等下一个节流周期。

- **修复方向**：编辑保存时若 `url` 或 `matchRules` 变化，清空该订阅基线并将 `state` 置「未配置」，然后同样提交 `checkSubscription(s, true)`。

### R2-P2-14 安装相关状态全为 Activity 实例字段 → 授权返回途中重建即丢失安装目标

- **位置**：`MainActivity.java:218-233`、`2215-2236`、`3493-3517`、`4750-4762`、`4771-4783`；`AndroidManifest.xml:32`

- **证据**：`pendingUpdateReady / pendingUpdateReadyName / installUri / installFile / pendingInstallAfterGrant / lastPublished*` 均为实例字段；`onResume` 依赖这些字段继续安装，`launchInstaller` 在 `installUri/installFile` 均 null 时直接放弃（4780）。

- **触发条件与后果**：`showInstallPermissionDialog` 置 `pendingInstallAfterGrant=true` 后用户前往系统设置开启权限，期间若发生 `uiMode`/locale/字体变化导致 Activity 重建，新实例字段全为初始值；返回应用时虽检测到权限已授予却无 `installUri/installFile`，提示「安装包不可用」。同样，`pendingUpdateReady` 在重建后为 false，后台下载完成的自动安装不会续接（若已关闭自动更新或由分享拉起，无 `restoreReadyInstall()` 兜底，已下载更新包必须手动安装）。与首轮 P1-4 同因（实例字段 + Activity 重建），但症状为安装链路断裂。

- **修复方向**：把 `installUri/installFile/pendingInstallAfterGrant/pendingUpdateReady` 及包名一并写入 `SharedPreferences`，`onCreate`/`onResume` 先恢复持久化状态再判权限并调起安装。

### R2-P2-15 运行时开启悬浮球后小球立即盖在设置页上，未遵守「应用在前台收起」

- **位置**：`FloatBallService.java:27-34,96-97,111-130`；`MainActivity.java:2126-2145,2204`

- **证据**：`FloatBallService.onCreate()` 直接 `addBall()` 不判断前台；`toggleFloatBall(true)` 只 `startService()` 未补调 `setAppForeground(true)`；MainActivity 只在 `onResume()`（2204）收起。

- **触发条件与后果**：在设置页首次打开「悬浮球入口」开关 → `startService` 触发 `onCreate/addBall` 立即 attach `TYPE_APPLICATION_OVERLAY`，此时 Activity 已 resumed、不会再走 `onResume()` → 悬浮球压在设置页上，直到切后台再回应用才收起。

- **修复方向**：`toggleFloatBall(true)` 启动服务后补调 `FloatBallService.setAppForeground(true)`，或 `addBall()` 读取应用前台状态决定是否 attach。

## R2-P3 · 代码质量 / 隐患

| # | 位置 | 问题 | 修复方向 |
| --- | --- | --- | --- |
| R2-P3-1 | `FloatBallService.java:119-130` | `removeView` 抛异常时 `attached = false` 不执行且异常被吞；撤销悬浮窗权限后回前台再回后台，球永久不再显示 | 先判断 `ball.isAttachedToWindow()`，`attached=false` 放 `finally`；`addView` 前检查 `canDrawOverlays` |
| R2-P3-2 | `FloatBallService.java:53-62,79-87` | 拖拽无屏幕边界 clamp，可把球拖出屏幕且离开/返回应用都不会复位 | `ACTION_MOVE` 按窗口尺寸限制 `lp.x/lp.y` 在 `[0, width-height-dp(52)]` |
| R2-P3-3 | `MainActivity.java:2388-2416` | `saveTextToDownloads` 写入异常时残留 `IS_PENDING=1` 的 MediaStore 条目，文件不可见不可删却占空间（`publishToDownloads` 在 finally 中 delete，两处策略不一致） | 用 `boolean ok` + `try/finally`，失败时 `getContentResolver().delete(uri, null, null)` |
| R2-P3-4 | `MainActivity.java:4324-4329`、`4293,4307`、`使用说明.md:23` | `uniqueName()` 时间戳 `System.currentTimeMillis() % 100000` 仅 100 秒周期；同周期两次同名下载在 API&lt;29 直接 `dst.delete()` 覆盖前一份 | 用毫秒全量时间戳 + 随机后缀或递增序号；`lastPublishedName` 记实际落盘名 |
| R2-P3-5 | `gen_icon.py:7-8,25-36` | `bg/fg` 均为 4 元组 RGBA，但箭头绘制条件 `if isinstance(c, tuple) and len(c) == 3` 恒为 False，白色下载箭头三段代码全部不可达，输出仅纯蓝圆角方块 | 改为 `if c == bg:` 或在透明角判断的 `else` 分支绘制箭头 |
| R2-P3-6 | `build.sh:100-104` | 签名验证前已写 `.last_version_code`，且 `apksigner verify \| grep ... \|\| true` 吞掉验证失败仍输出 `BUILD_DONE`；下次同 versionCode 构建会被递增检查拦住 | 先检查 `apksigner verify` 退出码，成功后再写 `LAST_FILE`，去掉 `\|\| true` |
| R2-P3-7 | `使用说明.md:7,18,31`、`README.md:16,19` | 文档与 v3.2 实现矛盾：产物名 `GitHub多线程下载.apk` 非「闪载.apk」；`MAX_RETRY=6` 非 4 次；「退出应用中止任务、未实现后台服务与断点续传」与实际 `DownloadService` 前台保活 + `session.txt` 相反；页面结构与「显示哪些设置项」入口描述过时 | 按 v3.2 实际实现同步更新两份文档 |
| R2-P3-8 | `AndroidManifest.xml:27,32`、`MainActivity.java:257,273-293` | 注释称「深浅双主题，深浅切换走 Activity 重建」，但 `resolveThemeColors()` 无条件硬编码深色板，Manifest 也无 `uiMode`；同时 `Theme.Material.Light.DarkActionBar` 未隐藏系统 ActionBar，与自定义标题栏叠加 | 实现真正日夜色板分支并加 `uiMode`、改用 `NoActionBar`；或修正注释并统一深色主题 |

## 第二轮修复优先级建议

1. **R2-P1-1（镜像配置未同步）**：直接影响订阅与自动更新在国内网络下的可用性，与首轮 P1-1/P1-2 同属订阅链路，建议同批修复。

2. **仅 WiFi 策略三处（R2-P2-8/9/10）**：涉及用户设置信任与流量消耗，确定性缺陷，改动小、收益高。

3. **R2-P2-1/2/3/4/5**：手动更新反馈、校验失败恢复、分享/剪贴板竞态、通知权限假开启。

4. **R2-P2-14 + 首轮 P1-4**：安装态与下载会话实例字段问题，可一并改为进程级/持久化状态。

5. **R2-P2-6/7/11/12/13/15 与 R2-P3 组**：随迭代清理，其中 R2-P3-5（`gen_icon.py`）与 R2-P3-6（`build.sh`）改动成本极低。

> 复核确认无新问题：`verifyUpdateApk` 三重校验、`restoreReadyInstall` 的 `ParcelFileDescriptor` 关闭、`checkFatalHttp`、`checkRangeStart`、`UpdateFileProvider` 路径穿越拦截，本轮再次核对均实现正确。