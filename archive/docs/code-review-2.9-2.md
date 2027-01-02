# 闪载 2.9 第三批审查报告（vc21，main@5f6721d）

审查人：老雷（资深软件开发专家）
范围：本轮未覆盖区域——自动更新恢复/安装链路、DeepSeek 分享解析（只审不改）、剪贴板链路、下载历史、
FloatBallService / DownloadService、onResume/onPause/onWindowFocusChanged 生命周期、notifyUpdateReady。
已在前两批覆盖的下载引擎主路径（open/probe/singleStream/downloadRange/downloadTaskInner/merge/finalize）不再重复。

## 结论

**P0：0 条。** 没有会崩、丢数据、越权的问题。2.9 之前修过的链路（更新校验、多源一致性、sanitizeName）实现是扎实的。

**新发现：P1 2 条、P2 2 条、P3 2 条**。全部只涉及 `MainActivity.java`，逐条给可执行修复。

---

## 🟡 P1-1 restoreReadyInstall 泄漏文件描述符

**位置**：`MainActivity.java:3679`（restoreReadyInstall）

```java
if (getContentResolver().openFileDescriptor(u, "r") != null) {
    lastPublishedUri = u;
    return true;
}
```

`openFileDescriptor` 返回的 `ParcelFileDescriptor` 打开后从不关闭。每次启动命中"已下载未安装，直接安装"分支（onUpdateFound → restoreReadyInstall）泄漏 1 个 fd，进程不重启就一直累积。

**修复**（校验完立即关闭，不需要持有）：

```java
ParcelFileDescriptor pfd = null;
try {
    pfd = getContentResolver().openFileDescriptor(u, "r");
    if (pfd != null) { lastPublishedUri = u; return true; }
} finally {
    try { if (pfd != null) pfd.close(); } catch (Exception ignored) {}
}
```

## 🟡 P1-2 checkUpdateNow 成功路径提前 return 不复位 manualCheckActive

**位置**：`MainActivity.java:3507-3527`（checkUpdateNow 的 ui.post 成功回调）

```java
ui.post(new Runnable() { public void run() {
    if (isFinishing() || isDestroyed()) return;   // ← 这里直接 return
    updateCheckFailed = false;
    ...
    manualCheckActive = false;
}});
```

手动点"立即检查更新"后立刻退出界面：回调在 isFinishing 处提前 return，`manualCheckActive` 卡死为 true。
影响：后续所有 `updateSkip` 全走 toast、界面状态文案错乱；直到下一次成功的手动检查才被覆盖。状态机脏。

**修复**：回调第一行无条件复位，再做生命周期判断：

```java
ui.post(new Runnable() { public void run() {
    manualCheckActive = false;          // 先复位，防止提前 return 漏掉
    if (isFinishing() || isDestroyed()) { updateCheckFailed = false; lastCheckFailTime = 0L; return; }
    ...
}});
```

失败路径（3529-3541）已经在 ui.post 里复位，无此问题；仅成功路径漏。

---

## 🔟 P2-3 下载历史文件无上限，且启动时全量读入内存

**位置**：`MainActivity.java:1716-1724`（loadHistory）、`1763-1769`（addHistory）

- `addHistory` 只追加，从不清理 → history.txt 随使用无限增长
- `loadHistory` 是 `while (readLine) lines.add(...)` **全量读**——只显示最近 20 条却把整个文件读进内存，文件几 MB 时启动变慢

**修复**（最小改动）：addHistory 追加后做一次裁剪：

```java
private void trimHistory() {
    try {
        File f = historyFile();
        if (f.length() < 256 * 1024) return;   // 256KB 内不裁
        BufferedReader r = new BufferedReader(new FileReader(f));
        List<String> lines = new ArrayList<>();
        String line;
        while ((line = r.readLine()) != null) if (!line.isEmpty()) lines.add(line);
        r.close();
        int from = Math.max(0, lines.size() - 200);
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < lines.size(); i++) sb.append(lines.get(i)).append('\n');
        FileOutputStream out = new FileOutputStream(f);
        out.write(sb.toString().getBytes("UTF-8"));
        out.close();
    } catch (Exception ignored) {}
}
```

addHistory 末尾调用一次即可（写入线程执行，无并发问题——runSession 中任务串行完成）。

## 🔟 P2-4 下载中退出界面：旧 Activity 被引擎与 ticker 持有直至下载结束

**位置**：`MainActivity.java:4123-4131`（onDestroy）、`2412-2443`（runSession 的 ticker）、`2435`（ticker 里 DownloadService.update 持有 this）

- `downloading=true` 时 onDestroy 有意不 shutdown（前台服务保活，任务继续，设计正确）
- 但 ticker 每 500ms 更新旧 Activity 的 `statusText`、`progressBar`，引擎回调也持有旧引用 → 旋转/重开界面后旧 Activity 整棵 View 树滞留内存到下载结束

**处理**：不单独立卡，作为 #4（UI 状态机重构）的具体证据之一。重构方向：进度事件走 `DownloadService`/回调接口，Activity 重建后重新订阅，而不是引擎直接摸 View。

---

## P3（顺手级，不立卡，改 UI/重构时捎带）

1. **uniqueName 后缀语义差**（3313-3318）：`currentTimeMillis() % 100000` 只有 5 位，100 秒窗口内同名文件可能取到同后缀，靠 MediaStore 自动加 " (1)" 兜底。建议改为 `SimpleDateFormat("yyyyMMdd-HHmmss")` 完整时间戳。
2. **FloatBallService.applyVisibility 状态漂移**（119-130）：removeView/addView 抛异常时 catch 吞掉，`attached` 不修正，下次调用可能重复操作。catch 里按异常把 attached 置反即可。无实际故障后果。

---

## 验证口径

- P1-1/P1-2/P2-3 均为逻辑修复，编译验证 + 真机回归（见 Issue #2 的验证清单）确认
- P2-4 与 #4 重构绑定，单独不修
- 建议下一批修复稿（DeepSeek 思考）按 Issue #13 / #14 / #15 出，可与其他 P2 批次合并成一次 2.10 构建
