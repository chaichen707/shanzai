# 闪载 Shanzai 代码审查 · Bug 报告

> **来源说明**：本报告由并行会话「Rem」产出，经 WorkBuddy 资料库（Library）共享，由主会话归档至本仓库。审查基准为 v3.2 / versionCode 33。与主会话报告 `deliverables/code-review-3.2-deep.md` 的合并对照见 `docs/code-review-3.2-merged.md`。


- **审查对象**：`github.com/chaichen707/shanzai`（当前源码 v3.2 / versionCode 33）
- **技术栈**：纯 Java + 原生 Android SDK，minSdk 21 / targetSdk 34，无第三方依赖
- **审查范围**：`MainActivity.java`(5814 行) / `DownloadService.java` / `FloatBallService.java` / `UpdateFileProvider.java` / `AndroidManifest.xml` / `network_security_config.xml` / `build.sh`
- **审查方式**：双视角静态审查（工程实现层 + 测试边界层），并对全部关键结论逐条回读源码核实

---

## 结论摘要

| 级别 | 数量 | 说明 |
| --- | --- | --- |
| P0（崩溃/丢数据/安全漏洞） | 0 | 未发现可被外部直接触发的高危路径 |
| P1（核心功能失败/数据完整性） | 4 | 订阅更新链路 3 处 + 并发会话 1 处 |
| P2（功能缺陷/边界问题） | 10 | 分块、暂停、断点、会话、安全兜底等 |
| P3（代码质量/隐患） | 11 | 资源、并发、健壮性、兼容性 |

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
- **为什么是 bug**：GitHub Release 类订阅首次跑通后（基线 v1），官方发布 v2 时 `checkSubscription` 判「发现新版」→ `downloadSubscription` 却用**旧的 **`s.assetUrl` 重新下载 v1 → 下载后 SHA 与本地基线一致 → 走 5137 行去重分支标「已是最新」并返回。**v2 永远不会被下载**，且每 10 分钟节流周期全量白下载一遍 v1（MAA 资产动辄数百 MB）。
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
| P3-9 | `MainActivity.java:4054-4057`、`4175-4177` | 分块偏移 `(int)` 截断，单块 \>2GB 时 `remain` 溢出为负（\>64GB 文件 + 32 线程，极端） | `w = (int) Math.min(remain, 8192)` 之类 |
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
