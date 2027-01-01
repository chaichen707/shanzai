# 闪载（Shanzai）

Android 多线程下载器：解析网页或 DeepSeek 分享中的下载链接，分块多线程下载到系统「下载」目录。

- 当前版本：2.8（versionCode 20）
- 最低系统：Android 5.0（API 21）
- 技术栈：纯 Java + 原生 Android SDK，无第三方依赖

## 功能概览

- **网页/直链解析**：支持 GitHub Release 页、仓库主页、普通网页和直接文件链接
- **DeepSeek 分享解析**：从分享内容中自动提取下载直链；单链接直接解析，多链接弹窗勾选
- **剪贴板识别**：打开应用时自动识别纯链接、文本中的多个链接以及 DeepSeek 分享链接
- **多线程下载**：1/2/4/8/16/32 线程可选，分块断点续传，失败自动重试，支持镜像加速
- **自动更新**：每次启动自动检查本仓库最新 Release，发现新版本直接调用内置下载引擎下载 APK；下载完成后校验包名、版本号、签名证书与整包 SHA-256，再引导安装
- **辅助功能**：悬浮球、下载历史（最近 20 条）、运行日志导出

完整使用说明见 [使用说明.md](使用说明.md)。

## 下载安装

终版安装包：[release/Shanzai-2.8-vc20.apk](release/Shanzai-2.8-vc20.apk)（136,080 字节，SHA-256 `1d4435c0c76059dbb8df6e074518950fe01eb5c6e6b2ee3a5468d031037f5d74`）。

- 同为 GitHub Release [v2.8-vc20](../../releases/tag/v2.8-vc20) 的附件，可直接下载
- 要求 Android 5.0（API 21）及以上；首次安装需在系统设置中允许「安装未知应用」
- 首次安装 2.5 及以上版本后可自动接收后续版本更新，不必再手动下载
- 镜像加速的开关与前缀会自动记住，重启后保持；自动更新检查在直连 GitHub 时始终走官方 API，下载资产时遵循镜像开关

## 自动更新

每次冷启动（不是从后台切回）时，应用按下面的流程自检一次，可在「⑤ 快捷入口 → 每次启动自动检查并下载新版本」里关闭；也可随时点「⑤ 快捷入口 → 立即检查更新」手动触发一次（不受开关、启动次数限制）。

**2.8 起检查结果直接显示在界面上**：检查开始显示「正在检查更新…」，结束显示「已是最新版本…」或「检查更新失败：原因」，跳过下载时显示具体原因（如仅 WiFi、有下载任务），不再只写进日志。自动检查失败后，回到应用超过 60 秒会自动重试一次。

1. 请求 GitHub API `repos/chaichen707/shanzai/releases/latest`，取出 `tag_name` 与 `assets` 里的 `.apk`；API 不可用时自动回退解析 `releases/latest` 页面与 `expanded_assets`
2. 从 tag 或资产文件名解析 `vcNN` 作为远端版本码，与已安装的 `versionCode` 比较；不高于当前版本只记日志，不打扰
3. 发现新版本且当前空闲（无下载、无未完成会话、用户未自行输入内容）时，把资产直链填入并走现有内置下载引擎：多线程分块、断点续传、镜像/直连回退、发布到公共「下载」目录，全程在界面上可见。剪贴板自动填入的链接不算用户输入，不会挡住更新
4. 下载完成后先校验安装包自身：包名一致、包内 versionCode 高于当前版本、签名证书指纹与内置指纹一致；若 Release API 返回了资产 `digest`（`sha256:...`），再校验整包 SHA-256。任一项不通过则不发布、不安装
5. 校验通过后调起系统安装器；若尚未允许「安装未知应用」，先弹窗引导去设置，授权返回后自动继续安装。下载完成时若应用在后台，会保留待安装状态并发可点击通知，回到应用后自动继续安装
6. 已下载但未安装成功的更新包会记录下来，下次启动检测到后直接调起安装器，不会重复下载；只有安装包文件被清理后才会重新下载
7. 因网络等原因失败的任务会在下次启动时自动续传重试；若安装包自身校验不通过（如发错包），则放弃该版本并记录，避免每次启动反复下载同一坏包（在「快捷入口」重新开关自动更新可清除记录）

**发布新版本约定**（否则不会触发自动更新）：

- 打新 Release，tag 形如 `vX.Y-vcN`（必须包含 `vcN`，且 `N` 大于已发布版本）
- 附件放一个 `.apk`，文件名建议同时带 `vcN`（如 `Shanzai-2.6-vc18.apk`）
- tag 与附件文件名中的 `vcN` 必须与实际 APK 的 `versionCode` 一致，且 APK 由同一 `shanzai.jks` 签名；包内 versionCode 必须大于已发布版本
- 附件上传后 GitHub 会自动生成 `digest`，客户端会用它做整包 SHA-256 校验

## 目录结构

```text
.
├── app/                            当前源码（2.8 / versionCode 20）
├── build.sh                        构建脚本（aapt2 + ECJ + d8 + apksigner）
├── gen_icon.py                     图标生成脚本
├── release/                        正式安装包（2.8 / vc20）
├── verify/                         模拟器验证截图
├── docs/
│   ├── 2.4-第一批修改说明.md       2.4 第一批修复（① ② ③）修改说明
│   ├── 2.4-第一批修改-千问阅读版.txt  修改前/后源码对照
│   ├── code-review-2.5.md           2.5 代码审查报告与 2.6 修复记录
│   ├── snapshots/                  历史版本源码快照（2.1 ~ 2.4）
│   └── logs/                       真机运行日志与索引
├── 使用说明.md
└── README.md
```

## 文档与资料

### 修改说明

| 文档 | 说明 |
|---|---|
| [docs/2.4-第一批修改说明.md](docs/2.4-第一批修改说明.md) | 2.4 第一批修复：单流假成功、重连死循环、`.part` 并发与合并 |
| [docs/2.4-第一批修改-千问阅读版.txt](docs/2.4-第一批修改-千问阅读版.txt) | 同一批修改的修改前/后完整源码对照 |
| [docs/code-review-2.5.md](docs/code-review-2.5.md) | 2.5 自动更新链路代码审查（5 项 P1 / 5 项 P2）与 2.6 修复记录 |

### 历史源码快照

| 文件 | 版本 | versionCode | 说明 |
|---|---|---|---|
| [docs/snapshots/Shanzai-2.1-vc3.zip](docs/snapshots/Shanzai-2.1-vc3.zip) | 2.1 | 3 | 早期源码快照 |
| [docs/snapshots/Shanzai-2.2-vc4.zip](docs/snapshots/Shanzai-2.2-vc4.zip) | 2.2 | 4 | 增加 404 失效提示 |
| [docs/snapshots/Shanzai-2.3-vc5.zip](docs/snapshots/Shanzai-2.3-vc5.zip) | 2.3 | 5 | 2.3 源码快照 |
| [docs/snapshots/Shanzai-2.4-vc7.zip](docs/snapshots/Shanzai-2.4-vc7.zip) | 2.4 | 7 | 2.4 早期完整包（压缩包内含当时的 APK） |

### 运行日志

共 13 份真机日志（设备 realme RMX3800，Android 17 / API 37），覆盖 2.1 到 2.4 的调试过程，按导出时间排序，详见 [docs/logs/README.md](docs/logs/README.md)。

## 构建

需要 JDK 17+、Android SDK（`platforms;android-34`、`build-tools;34.0.0`）。

```bash
export ANDROID_HOME=/path/to/android-sdk
bash build.sh
```

签名使用项目根目录的 `shanzai.jks` 和 `.shanzai_pass`，两者均已列入 `.gitignore`，不会入库。完整环境要求与构建流程见 [使用说明.md](使用说明.md)。

## 说明

- 仓库只保留 `release/` 下的终版 APK，其余 `*.apk` 构建产物不入库。
- 2.7 起默认禁止明文 HTTP 下载（仅保留模拟器测试地址例外）；粘贴 `http://` 直链会失败，请使用 HTTPS 链接。
- 旧版本 APK 仍留在 GitHub Releases（`v2.4-vc16` 等），仓库目录只随最新版更新。
- 签名文件（`shanzai.jks`、`.shanzai_pass`）不入库，仓库内 APK 由该证书签名，无法在本地复现同一签名。
- `docs/snapshots/Shanzai-2.4-vc7.zip` 是历史完整包，内部保留当时构建的 APK，仅作归档。
