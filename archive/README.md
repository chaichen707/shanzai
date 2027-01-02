# 历史归档（Archive）

本目录存放已过时、但仍有历史参考价值的产物，从仓库主目录 `docs/`、`verify/` 归档而来，**均保留在 Git 历史中，未删除**。

| 子目录 | 来源 | 内容 |
|---|---|---|
| `archive/docs/` | `docs/` | 2.4 第一批修改说明与源码对照、2.5 / 2.9 代码审查报告 |
| `archive/logs/` | `docs/logs/` | 13 份真机运行日志（2.1 ~ 2.4，realme RMX3800）+ 日志索引 |
| `archive/snapshots/` | `docs/snapshots/` | 4 个历史版本源码快照（2.1 ~ 2.4） |
| `archive/screenshots/` | `verify/` | 2 张历史验证截图（剪贴板多链接 / DeepSeek 多链接弹窗） |
| `archive/library-export/` | WorkBuddy 资料库（并行会话 Rem） | 23 份资料库导出：v4.1 交接包（说明 + 补丁 + 整文件）、轮转任务 A/B/C 交接与补丁、v3.1 三轮巡检报告、审查报告、历史补丁、推送配置脚本；详见该目录 README |

## 归档说明

- **归档时间**：2027-01-02
- **原因**：仓库主目录整理，将「当前仍在用」与「历史留档」分离，方便查看与维护。
- **恢复方式**：如需还原到原位置，将对应子目录内容移回 `docs/` 或 `verify/` 即可；Git 历史中也保留有完整记录。
- **备份**：本次整理前已做完整备份，见沙箱 `/workspace/.backup-20270101-1845/repo-full-backup-20270102/`。

## 当前仍活跃的文档（`docs/`）

- `docs/code-review-3.2-merged.md` — 3.2 双报告整合对照（主会话 + Rem）
- `docs/code-review-3.2-rem.md` — 并行会话 Rem 的审查报告原文
- `docs/regression-3.3-checklist.md` — v3.3 真机回归清单
- `docs/多会话提交提示词.md` — 多会话提交模板
