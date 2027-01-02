# 资料库导出归档（Library Export）

- **来源**：WorkBuddy 资料库（并行会话 Rem 的产出空间），2027-01-02 导出
- **基线提交**：`d4a3dd5`（v4.0.1 / vc42）
- **性质**：**仅归档，未应用到当前源码**。这里的文件是协作会话的交接物与历史审查资料，不代表仓库当前代码状态。

## 文件清单

### v4.1 交接包（当前最有价值）

| 文件 | 用途 |
|---|---|
| `闪载-4.1-vc43-交接说明.md` | v4.1 (vc43) 订阅修复的完整交接说明：四个问题的实现对照、验证记录、主会话待办 |
| `闪载-4.1-vc43.patch` | 相对 `d4a3dd5` 的完整 diff（仅 `app/`，含 AndroidManifest.xml + MainActivity.java） |
| `MainActivity.java` | v4.1 版整文件（对应 `app/src/com/qwen/ghdownloader/MainActivity.java`） |
| `AndroidManifest.xml` | v4.1 版整文件（对应 `app/AndroidManifest.xml`，versionCode 43 / versionName 4.1） |

v4.1 解决的四个问题：订阅下载未走镜像加速、失败后循环触发首次基线、首次预置订阅一次性自动跑 1.45GB、日志与状态区分不清。补丁已在 `d4a3dd5` 上通过 `git apply --check`，可用 `git apply archive/library-export/闪载-4.1-vc43.patch` 应用，随后按交接说明构建、发版。

### 审查报告

| 文件 | 用途 |
|---|---|
| `闪载Shanzai代码审查-bug报告.md` | v3.2 双视角静态审查（工程实现层 + 测试边界层），P1/P2/P3 分级，含第二轮 R2 复核 |
| `闪载新发现缺陷修复清单.md` | 后续一轮深挖出的新缺陷（0 字节文件、订阅并发竞争、Activity 重建等）与修复建议 |
| `闪载-4.3-vc45-修复记录.md` | v4.3 对上述清单 5 项的处理记录：逐项改动位置、缓解说明、构建与验证 |

### 历史补丁

`shanzai-fixes.patch`、`shanzai-all-fixes.patch`、`shanzai-v3.3-fixes.patch`、`shanzai-bugfixes-v3.3.patch`、`fix-issue12-doneBytes.patch` — v2.x~3.3 期间各轮修复的 diff，绝大部分已合入主线，仅作追溯。

### 协作脚本

`setup_push_access.sh` — 新会话快速获得仓库推送权限的配置脚本（写入 `~/.git-credentials`，权限 0600）。脚本内只有 `ghp_xxx` 占位符，**不含任何真实 token**。

## 安全说明

导出前已全量扫描：无 GitHub PAT、无密钥、无签名文件、无密码。签名文件 `shanzai.jks` / `.shanzai_pass` 由 `.gitignore` 排除，从未入库。资料库中与项目无关的教程文档（「和 Agent 一起用资料库」）未纳入归档。
