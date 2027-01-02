# 资料库导出归档（Library Export）

- **来源**：WorkBuddy 资料库（并行会话 Rem 的产出空间），2027-01-02 导出；19:22 增补 10 个节点（轮转任务 A/B/C 与巡检资料）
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
| `闪载-4.4-vc46-P0-1修复记录.md` | v4.4 修复 `deepcheck` P0-1（自动更新续传/重启恢复绕过 APK 验签与 SHA-256）的记录：根因、三层改动、覆盖入口、反汇编级验证与真机用例 |

### 轮转任务与巡检资料（2027-01-02 19:1x 增补）

并行会话 Rem 的自动轮转任务 A / B / C 产出，**仅留档，未应用到当前源码**。

| 文件 | 用途 |
|---|---|
| `handoff-A-20270102-1912.md` | 任务 A 交接：消解 v4.2 合并的 17 处冲突并补回并发/关流/校验等修复；本地提交 `415cfc6`，因本会话无推送凭据未 push |
| `fix-A-20270102-1912.patch` | 任务 A 补丁（`git diff 74935b0 415cfc6`，可在 origin/main 上 apply / am） |
| `handoff-C-20270102-1912.md` | 任务 C 交接：并发安全、资源泄漏与边界条件修复；本地提交 `869c819`，push 因本地与远端分叉被拒，未做 merge/rebase/强推 |
| `fix-C-20270102-1912.patch` | 任务 C 补丁，交接建议先在最新 origin/main 的独立副本上 `git am` |
| `scan-20270102-1912.md` | 任务 B 只读 Bug 巡检报告（基线 `c32b957`），本轮未改任何源码 |
| `deepcheck-20270102-1911.md` | 深度审查：Activity 重建、ticker 泄漏、旧实例 Toast 等边界条件 |
| `闪载-v3.1-vc32-Bug审查报告-第一轮.md` | v3.1 审查 BUG-1 ~ BUG-10（订阅安装 Provider、双会话并发、handler 泄漏等） |
| `闪载-v3.1-vc32-Bug审查报告-第二轮.md` | v3.1 审查第二轮（BUG-11 ~ BUG-26） |
| `闪载-v3.1-vc32-Bug审查报告-第三轮.md` | 构建链路 / Manifest / 资源专项（BUG-27 起，含主题与 dex 对齐问题） |
| `shanzai-v3.3-all-fixes.patch` | v3.3 期间三个提交合并补丁（镜像并发 probe、自动更新、订阅下载等） |

> `fix-A` / `fix-C` 的基线是 v4.2 前后的分叉历史，当前主线已到 4.4 (vc46) 并包含部分同类修复（含 `deepcheck` P0-1）；若要应用，需先在新副本上核对上下文与配色改动是否冲突。

### 历史补丁

`shanzai-fixes.patch`、`shanzai-all-fixes.patch`、`shanzai-v3.3-fixes.patch`、`shanzai-bugfixes-v3.3.patch`、`fix-issue12-doneBytes.patch` — v2.x~3.3 期间各轮修复的 diff，绝大部分已合入主线，仅作追溯。

### 协作脚本

`setup_push_access.sh` — 新会话快速获得仓库推送权限的配置脚本（写入 `~/.git-credentials`，权限 0600）。脚本内只有 `ghp_xxx` 占位符，**不含任何真实 token**。

## 安全说明

导出前已全量扫描：无 GitHub PAT、无密钥、无签名文件、无密码。19:22 增补的 10 个文件同样已扫描，仅出现「本会话未注入推送凭据」「签名文件被 .gitignore 排除」等说明文字，不含任何真实凭证。签名文件 `shanzai.jks` / `.shanzai_pass` 由 `.gitignore` 排除，从未入库。资料库中与项目无关的教程文档（「和 Agent 一起用资料库」）未纳入归档。
