# 闪载 v3.2 (versionCode 33) 深度代码审查报告

- 审查对象：`/workspace/Shanzai` 全量源码（6126 行：`MainActivity.java` 5814、`FloatBallService.java` 145、`DownloadService.java` 96、`UpdateFileProvider.java` 71）+ `AndroidManifest.xml`
- 审查日期：2027-01-01
- 审查方式：逐行通读 + 跨方法调用链追踪 + 并发/异常路径推演（按用户要求，未自行跑模拟器）
- 结论：**有 Bug，且不止一处。** 共确认 **2 个 P0、9 个 P1、10 个 P2**（不含已在 GitHub Issue #2–#8、#12 跟踪的已知项；#12 在下方标注对应关系）。

---

## 一、结论先行

| 级别 | 数量 | 一句话概括 |
|------|------|-----------|
| 🔴 P0 | 2 | 订阅新版基线不更新（会发布旧文件名 + 永久重复报新版）；自动更新把自身 URL 留在输入框，导致第二次起自动更新永久被跳过 |
| 🟡 P1 | 9 | 自动更新过期 CDN 链接恢复是死代码、订阅 APK 在 Android 9 及以下安装失败、订阅配置并发写损坏、日志文本无限增长、订阅临时文件泄漏、编辑订阅不清基线、剪贴板覆盖用户输入、分块线程共享字段竞态、续传 If-Range 校验信息缺失 |
| 🔟 P2 | 10 | 悬浮球开启瞬间可见、通知权限回调未处理、进度虚高（Issue #12）、同名撞名等 |

**最该先修的两条**：P0-1 和 P0-2，都直接打在核心功能（订阅常驻更新 / 启动自动更新）上，且都能稳定复现。

---

## 二、🔴 P0 CRITICAL（必须修，不许带病合入）

### P0-1 订阅发现新版后不更新基线，导致发布旧文件名 + 永久重复报新版

**位置**：`MainActivity.java:5059-5086`、`MainActivity.java:5143-5150`

**现象**：`checkSubscription` 里 `hasBaseline == true` 且 `changed == true` 时，只打印了「发现新版本」，**没有把新的 `assetName / assetUrl / tag / etag / lastModified / length` 写回 `s`**。`downloadSubscription` 成功后也只更新了 `s.sha256` 和 `s.length`（行 5147-5148），资产名和 URL 仍是旧值。

**后果链**：
1. 若订阅关闭了自动下载，或当时不是 WiFi 提前 return（行 5078-5085），基线永远停在旧值 → **每次检查都报「发现新版」**，永远不会变成「已是最新」。
2. 即使自动下载成功，行 5143 `publishSubFile(tmp, s.assetName)` 用的是**旧资产名**，行 5144 `s.lastDownloadName = s.assetName` 也是旧名 → **下载到的是新版内容，落盘文件名却是上一版**，用户以为没更新。
3. 行 5149 `saveSubscriptions()` 把旧 `assetUrl` 存回去，下次检查 `subDiffers(newUrl, s.assetUrl)` 仍为真，继续重复下载。

**复现**：配置任意 GitHub Release 订阅 → 首次检查建立基线 → 仓库发新版 → 点「全部检查」→ 观察状态永久停在「发现新版」/「已下载」，且落盘文件名不变。

**可执行修复**：把「新基线」作为局部快照传给下载函数，下载成功后再一次性提交，避免下载失败把基线推进而掩盖失败：

```java
// checkSubscription 中，changed 为 true 且 hasBaseline 为 true 时：
final String newNameSnap = newName, newUrlSnap = newUrl, newTagSnap = newTag;
final String newEtagSnap = newEtag, newLmSnap = newLm;
final long newLenSnap = newLen;
// downloadSubscription 改为接收这些快照，成功后统一提交：
private void downloadSubscription(Subscription s, boolean manual,
        String name, String url, String tag, String etag, String lm, long len) {
    ...
    String saved = publishSubFile(tmp, name);
    s.lastDownloadName = name;
    s.lastDownloadPath = saved;
    s.localPath = saved;
    s.assetName = name; s.assetUrl = url; s.tag = tag;
    s.etag = etag; s.lastModified = lm; s.length = len;
    s.sha256 = sha;
    saveSubscriptions();
}
```

同时把两处调用点 `checkSubscription:5086`、`rebuildSubscriptions:5349` 传参对齐。首次配置（`!hasBaseline`）分支行 5071-5072 同理统一走这套提交逻辑。

---

### P0-2 自动更新把自身下载 URL 留在输入框，第二次起自动更新永久被跳过

**位置**：`MainActivity.java:4670-4696`、`MainActivity.java:3235`、`MainActivity.java:4658-4664`

**现象**：`onUpdateFound` 自动更新时执行 `urlInput.setText(info.url)`（行 4675），并把 `autoFilledInput = null`（行 4670）；`startDownload()` 也只清 `autoFilledInput`，不清输入框（行 3235）。下载完成后输入框永久留着更新包的 GitHub URL。

**后果链**：下次启动 `autoCheckUpdate` 发现更新的版本（如 v3.3），`onUpdateFound` 行 4658-4664：

```java
String in = urlInput.getText().toString().trim();
boolean untouchedAuto = autoFilledInput != null && autoFilledInput.equals(in) && candidates.isEmpty();
if (!in.isEmpty() && !untouchedAuto) {
    updateSkip("输入框已有用户内容，跳过本次自动更新");
    return;
}
```

此时 `in` = 上次自动更新填入的 URL、`autoFilledInput` = null → `untouchedAuto = false` → **稳定跳过自动更新**。用户除非手动清空输入框，否则自动更新只成功过一次。

**复现**：让 v3.1 自动更新到 v3.2 → 不清输入框 → 发布 v3.3 → 重启 app → 日志出现「输入框已有用户内容，跳过本次自动更新」。

**可执行修复**（二选一，推荐 A）：

A. 自动更新发起下载后清空输入框，不留下任何自动填入内容：

```java
// onUpdateFound 中 startDownload() 成功之后（行 4688 的 else 分支内）
if (downloading) {
    urlInput.setText("");
    candidates.clear();
    checkBoxes.clear();
    resultList.removeAllViews();
    toast("发现新版本 " + info.tag + "，正在自动下载");
}
```

B. 若希望保留 URL 显示，则把该 URL 标记为自动填入：`autoFilledInput = info.url;`，并把 `untouchedAuto` 的判断放宽为 `autoFilledInput != null && autoFilledInput.equals(in)`（去掉 `candidates.isEmpty()` 限制）。注意 B 会让用户点击「解析链接」后仍可能被自动更新覆盖，风险更高。

---

## 三、🟡 P1 WARNING（本次修掉）

### P1-1 Issue #1 的「CDN 签名 URL 过期清缓存重试」是不可达死代码

**位置**：`MainActivity.java:4023-4026, 4080-4094, 4112-4119`；`MainActivity.java:4162-4165, 4194-4208, 4226-4234`

**现象**：`singleStream` / `downloadRange` 先调用 `checkFatalHttp(code)`（行 3784-3791），401/403/404/410 一律抛 `FatalHttpException`。随后 `catch (FatalHttpException e)`（行 4080 / 4194）只处理「镜像 403/410 切直连」，否则直接 `throw e`。因此排在后面的 `catch (Exception e)` 中按 `e.getMessage().contains("HTTP 403")` 清 `t.finalUrl` 重试（行 4112 / 4226）**永远进不来**。

**后果**：未开镜像（直连模式）时，`probe()` 缓存的 `objects.githubusercontent.com` 签名 URL 一旦过期返回 403/410，任务直接判失败，不会清缓存重走原始 URL。这与代码注释「Issue #1」的意图完全相反。

**可执行修复**：在 `catch (FatalHttpException e)` 里补上直连模式的过期缓存恢复（加次数上限防死循环）：

```java
} catch (FatalHttpException e) {
    if (e.httpCode == 403 || e.httpCode == 410) {
        if (!switched && !url.equals(directUrl)) {
            url = directUrl; switched = true; retry = 0;
            t.finalUrl = ""; t.etag = ""; t.lastModified = "";
            appendLog("镜像拒绝访问(HTTP " + e.httpCode + ")，切换直连: " + t.name);
            continue;
        }
        if (t.finalUrl != null && !t.finalUrl.isEmpty() && retry < MAX_RETRY) {
            t.finalUrl = ""; t.etag = ""; t.lastModified = "";
            retry++;
            appendLog("缓存地址失效(HTTP " + e.httpCode + ")，清空缓存重试(" + retry + "/" + MAX_RETRY + "): " + t.name);
            if (!backoffSleep(null, retry)) return;
            continue;
        }
    }
    throw e;
}
```

`downloadRange` 同样处理，并把删掉后面 `catch (Exception e)` 中那两段不可达的 403/410 判断（避免误导后人）。

---

### P1-2 Android 9 及以下订阅 APK 安装必然失败（Provider 只认下载目录根文件）

**位置**：`UpdateFileProvider.java:24-35`、`MainActivity.java:5193-5206, 5243-5263, 4771-4779`

**现象**：`publishSubFile` 在 API<29 把订阅文件落到 `Download/ShanzaiAutoUpdate/<name>`（行 5193-5196），`subscribeInstall` 把 `installFile` 设为该路径（行 5252）。但 `launchInstaller` 调 `UpdateFileProvider.uriFor(installFile)`（行 4776），而 `uriFor` 只取 `file.getName()`（行 25），`fileFor` 拼的是 `Download/<name>`（行 33-34）→ 找不到文件，抛 `FileNotFoundException`，系统安装器打不开。

**可执行修复**：让 Provider 支持相对 `Download` 的子路径，并做规范化防穿越：

```java
// UpdateFileProvider.uriFor
public static Uri uriFor(File file) {
    File root = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
    String rel;
    try { rel = root.toPath().relativize(file.getCanonicalFile().toPath()).toString(); }
    catch (Exception e) { rel = file.getName(); }
    return Uri.parse("content://" + AUTHORITY + "/" + Uri.encode(rel.replace(File.separatorChar, '/')));
}

// fileFor：逐段 decode 后校验不含 ".."、绝对路径，并校验 canonicalPath 在 root 下
```

若不想动 Provider，最小改法是在 `subscribeInstall` 的 API<29 分支把 APK 复制到 `Download` 根目录再安装（但会多占一份空间，不推荐）。

---

### P1-3 订阅配置 JSON 多线程并发覆盖写，可导致配置损坏/丢失

**位置**：`MainActivity.java:4904-4935`（`saveSubscriptions`），调用点 `4945`（`setSubState`，后台线程）、`5149`（`downloadSubscription`，后台线程）、`5321`（Switch 监听，主线程）、`5374`、`5474`

**现象**：`subPool` 是 2 线程（行 5008），`setSubState` 与主线程编辑订阅可同时发生；`saveSubscriptions()` 没有 `synchronized`，直接 `new FileOutputStream(subFile())` 覆盖写。两个订阅同时完成检查时，一个线程写入的新状态会被另一个线程基于旧数组的全量写入覆盖，最坏在写一半时进程被杀导致 JSON 截断 → `loadSubscriptions` 行 4895 catch 后**重置为两条空订阅**。

**可执行修复**：`synchronized` + 临时文件原子替换：

```java
private synchronized void saveSubscriptions() {
    File f = subFile();
    File tmp = new File(f.getParentFile(), f.getName() + ".tmp");
    FileOutputStream out = null;
    try {
        JSONArray arr = new JSONArray();
        ... // 原逻辑
        out = new FileOutputStream(tmp);
        out.write(arr.toString(2).getBytes("UTF-8"));
        out.flush();
        out.getFD().sync();
        out.close(); out = null;
        if (!tmp.renameTo(f)) throw new IOException("订阅配置重命名失败");
    } catch (Exception ignored) {
        if (out != null) try { out.close(); } catch (Exception e) {}
        tmp.delete();
    }
}
```

---

### P1-4 `logText` 无限追加，长运行内存持续增长

**位置**：`MainActivity.java:2308-2322`

**现象**：`recentLogs` 限制 400 行（行 2312），但 UI 上的 `logText.append(line + "\n")`（行 2320）**从不清理**；磁盘 `runlog.txt` 也是只增不减（行 2314）。订阅每 10 分钟检查一次 + 自动更新 + 下载重试日志，几天后 TextView 内文本可达数 MB，造成内存占用和 UI 卡顿；导出日志时 `exportLog` 行 2363 虽截取最后 200000 字符，但内存已经先付了代价。

**可执行修复**：在 UI 线程追加后裁剪TextView 与磁盘文件：

```java
ui.post(new Runnable() {
    @Override public void run() {
        logText.append(line + "\n");
        if (logText.getLineCount() > 400) {
            int end = logText.getLayout().getLineStart(logText.getLineCount() - 400);
            logText.getText().delete(0, end);
        }
    }
});
```

并在 `appendLog` 写磁盘后，当 `logFile().length() > 512 * 1024` 时保留尾部并截断（与 `trimHistory` 同思路）。

---

### P1-5 订阅下载临时文件 `sub_<id>.part` 成功后不删除

**位置**：`MainActivity.java:5101, 5138, 5143-5155`

**现象**：`tmp = new File(getExternalFilesDir(null), "sub_" + s.id + ".part")`，只有「内容相同」分支行 5138 调了 `tmp.delete()`；正常发布成功后（行 5143-5154）没有删除。每订阅永久滞留一份完整安装包副本（可能数百 MB）在外置私有目录；若用户卸载前不清理，系统也不会自动回收。

**可执行修复**：在 `publishSubFile(tmp, ...)` 成功后、`setSubState` 前加 `tmp.delete();`（或放进 `finally` 统一删除，因为成功/失败都不再需要它）。

---

### P1-6 编辑订阅不重置基线，改 URL/匹配规则后检查失效

**位置**：`MainActivity.java:5465-5477`

**现象**：`showSubDialog` 保存编辑时只更新 `name / url / wifiOnly / autoDownload / matchRules`，保留旧 `assetName / assetUrl / tag / etag / lastModified / length / sha256`。用户把订阅从仓库 A 改成仓库 B 后，`checkSubscription` 因 `subDiffers` 可能判「已是最新」，或继续用旧资产名发布新内容。

**可执行修复**：当 `!isNew && !url.equals(s.url)` 或 `!matchRules.equals(s.matchRules)` 时重置基线字段：

```java
if (!isNew && (!url.equals(s.url) || !newRules.equals(s.matchRules))) {
    s.assetName = ""; s.assetUrl = ""; s.tag = "";
    s.etag = ""; s.lastModified = ""; s.length = -1; s.sha256 = "";
    s.state = "未配置"; s.error = "";
}
```

---

### P1-7 回前台剪贴板自动填入无条件覆盖用户正在编辑的输入框

**位置**：`MainActivity.java:2244-2254, 2447-2491, 2471, 2485, 2542`

**现象**：`autoFillFromClipboard` 只判断 `t.equals(lastClipboardHandled)`，不检查 `urlInput` 是否已有用户输入，直接 `urlInput.setText(...)`。这与 `onUpdateFound:4658-4664` 对「用户内容」的谨慎判断完全不对称。用户复制新链接 → 回到 app 填了另一个链接 → 因权限弹窗/切换应用再次回前台，输入框被剪贴板内容覆盖，甚至触发 `fetchDeepSeekShare` 弹窗打断操作。

**可执行修复**：在 `autoFillFromClipboard` 开头加保护（与 P0-2 的标记配合）：

```java
String in = urlInput.getText().toString().trim();
if (!in.isEmpty() && (autoFilledInput == null || !autoFilledInput.equals(in))) {
    return;   // 用户自己输入的内容，不覆盖
}
```

---

### P1-8 分块下载线程共享字段存在数据竞争（finalUrl / etag / connFailCount / pos）

**位置**：`MainActivity.java:4167, 4201-4203, 4212, 4220-4222, 4230, 2680-2695`

**现象**：多线程分块时，每一块都可能写 `t.finalUrl = ""`、`t.etag = ""`、`t.lastModified = ""`、`t.connFailCount++`（非原子），`noteValidators` 也在并发写 `t.etag / t.lastModified`；同时 `saveSessionThrottled` 在另一个线程读取这些字段拼 `session.txt`。后果：一块切直连清缓存时另一块仍用旧 `finalUrl`/`If-Range`；`connFailCount` 丢计数导致镜像提示不触发；`session.txt` 可能保存半新半旧状态。

**可执行修复**：
- 将 `t.etag / t.lastModified / t.finalUrl / t.connFailCount / t.generation` 声明为 `volatile`，`connFailCount++` 换成 `AtomicInteger` 或 `synchronized` 方法；
- 切源/清缓存的写操作统一放在 `synchronized (t)` 内，并在 `saveSession()` 读任务字段时也 `synchronized (t)`；
- 注意保持 `singleStream` / `downloadRange` 的权威版行为不变（用户明确要求不改动这两段的逻辑语义），只做可见性与原子性加固。

---

### P1-9 `probe()` 得到的 ETag/Last-Modified 未写入 Task，续传 If-Range 缺失

**位置**：`MainActivity.java:3884-3886, 4014, 4158, 5539-5550`

**现象**：`downloadTaskInner` 只把 `infoM.finalUrl` 赋给 `t.finalUrl`（行 3885），`infoM.etag` / `infoM.lastModified` 全丢。首次下载过程中 `noteValidators` 才会填 `t.etag`。若首次下载中途暂停/进程被杀并恢复会话，`t.etag` 为空 → `singleStream:4014` / `downloadRange:4158` 的 `If-Range` 为空 → 服务端无法校验续传一致性，可能在文件已变更时仍返回 206 拼接出损坏文件。

**可执行修复**：`downloadTaskInner` 中在 `probe` 成功后、开流前补：

```java
if (infoM != null) {
    if (!t.etag.isEmpty() && !infoM.etag.isEmpty() && !t.etag.equals(infoM.etag)) {
        t.etag = ""; t.lastModified = ""; t.resetPos(); deleteTaskTemp(t); // 源已变，重下
    } else {
        if (t.etag.isEmpty()) t.etag = infoM.etag;
        if (t.lastModified.isEmpty()) t.lastModified = infoM.lastModified;
    }
}
```

---

## 四、🔟 P2 INFO（顺手改）

| # | 位置 | 问题 | 修复 |
|---|------|------|------|
| 1 | `FloatBallService.java:29-34, 119-130` | 开启悬浮球时 `onCreate` 直接 `addBall()`，即使应用正在前台，球也会立刻盖在当前页面上，与注释「应用自己在最前面时把球收起来」不符，要等下一次 onPause/onResume 才消失 | `toggleFloatBall(true)` 启动服务后调用 `FloatBallService.setAppForeground(true)`；或 `addBall()` 里结合 `MainActivity` 前台状态判断 |
| 2 | `MainActivity.java:2264-2284` | `onRequestPermissionsResult` 只处理 `requestCode == 1`；通知权限（code 2）授权后不补建常驻通知，拒绝后开关仍显示开启 | 增加 `requestCode == 2` 分支： granted 时 `setEntryNotification(true)`，否则 `notifyEntryCheck.setChecked(false)` + `prefs().edit().putBoolean("notify", false).apply()` |
| 3 | `MainActivity.java:5677-5696, 5745-5749` | `alignChunkFiles` / `migrateLegacyPart` 回退 `t.pos` 后未同步扣减 `doneBytes`，进度虚高（**与已开 Issue #12 相同，未修**） | 每次回退 `long delta = oldPos - newPos; if (delta > 0) doneBytes.addAndGet(-delta);` |
| 4 | `MainActivity.java:4324-4329` | `uniqueName` 用 `System.currentTimeMillis() % 100000`，100 秒内同名下载会撞名，API<29 直接覆盖旧文件 | 加随机后缀或用 `System.currentTimeMillis()` 全值（并允许同名累加序号） |
| 5 | `MainActivity.java:5238` | 所有订阅完成通知共用 `NOTIFY_SUB_DONE = 5`，多个订阅同时下载完会互相覆盖 | 用 `s.id` 作为通知 ID：`nm.notify(NOTIFY_SUB_DONE + (int) s.id, ...)` |
| 6 | `MainActivity.java:3737-3743` | `matchReleaseAsset` 的 `isLatest` 分支依赖 `a.size` 选最大；HTML 回退时 `size = -1`（行 3686），多个候选时 `best == null`，必然抛「未找到唯一资产」 | 当所有候选 `size <= 0` 时退化为「按文件名排序取第一个」或提示用户手动选 |
| 7 | `MainActivity.java:5041, 5168, 5195` | `matchSubAsset` 返回的 GitHub 资产名未过 `sanitizeName`，`publishSubFile` 直接拼路径；资产名若为 `..` 或含非法字符会异常 | 在行 5041 前 `newName = sanitizeName(a.name)`，并在 `publishSubFile` 入口再防一次 |
| 8 | `MainActivity.java:497-499` | `handleShareIntent` 要求 `"text/plain".equals(intent.getType())`，部分分享方只给 `EXTRA_TEXT` 不设 MIME，导致分享被忽略 | 改为 `intent.getType() == null || "text/plain".equals(intent.getType())` |
| 9 | `FloatBallService.java:84-85` | 悬浮球拖动无屏幕边界约束，可被拖到屏幕外无法找回 | `lp.x = Math.max(0, Math.min(screenW - dp(52), lp.x))`，y 同理 |
| 10 | `MainActivity.java:1982-2073` | `SpeedChartView` / `RingProgressView` 每次 `onDraw` 都 new 多个 Paint/Gradient | 字段级缓存 Paint，仅在尺寸变化时重建 Shader（性能，非功能缺陷） |

---

## 五、与已跟踪 Issue 的关系

- **Issue #12**（`alignChunkFiles/migrateLegacyPart` 回退 pos 后 doneBytes 未同步）：确认代码里**仍未修**，见 P2-3。
- **Issue #2–#8**：本次未重复计入；其中 #8（session.txt 健壮性）在 P1-8 的并发写场景下会更容易触发。
- **本次新发现 19 项**（2 P0 + 9 P1 + 8 个新 P2，另 2 个 P2 与已知问题重叠），建议 P0 两条先修并补真机回归，再批量修 P1。

---

## 六、审查边界说明

- 按用户明确要求，**未自行启动模拟器测试**；所有结论来自静态逐行审查与调用链推演，复现步骤可直接照做验证。
- 未改动 `DownloadEngine` 搬迁（Issue #3）、UI 状态机大改（Issue #4）、DeepSeek 分享解析逻辑；P1-8 仅建议可见性/原子性加固，不改 `singleStream` / `downloadRange` 的权威版行为。
