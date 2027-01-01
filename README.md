# 闪载（Shanzai）

Android 多线程下载器：解析网页或 DeepSeek 分享中的下载链接，分块多线程下载到系统「下载」目录。

- 当前版本：2.4（versionCode 16）
- 最低系统：Android 5.0（API 21）
- 技术栈：纯 Java + 原生 Android SDK，无第三方依赖

## 功能概览

- **网页/直链解析**：支持 GitHub Release 页、仓库主页、普通网页和直接文件链接
- **DeepSeek 分享解析**：从分享内容中自动提取下载直链；单链接直接解析，多链接弹窗勾选
- **剪贴板识别**：打开应用时自动识别纯链接、文本中的多个链接以及 DeepSeek 分享链接
- **多线程下载**：1/2/4/8/16/32 线程可选，分块断点续传，失败自动重试，支持镜像加速
- **辅助功能**：悬浮球、下载历史（最近 20 条）、运行日志导出

完整使用说明见 [使用说明.md](使用说明.md)。

## 下载安装

终版安装包：[release/Shanzai-2.4-vc16.apk](release/Shanzai-2.4-vc16.apk)（123,711 字节，SHA-256 `b7ebb1ee27582f40f5034500df91e1ff49d302efe5ec1a4023cebda5b9af8db4`）。

- 同为 GitHub Release [v2.4-vc16](../../releases/tag/v2.4-vc16) 的附件，可直接下载
- 要求 Android 5.0（API 21）及以上；首次安装需在系统设置中允许「安装未知应用」
- 因签名证书变更，覆盖安装旧版前请先卸载一次

## 目录结构

```text
.
├── app/                            当前源码（2.4 / versionCode 16）
├── build.sh                        构建脚本（aapt2 + ECJ + d8 + apksigner）
├── gen_icon.py                     图标生成脚本
├── release/                        正式安装包（2.4 / vc16）
├── verify/                         模拟器验证截图
├── docs/
│   ├── 2.4-第一批修改说明.md       2.4 第一批修复（① ② ③）修改说明
│   ├── 2.4-第一批修改-千问阅读版.txt  修改前/后源码对照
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
- 签名文件（`shanzai.jks`、`.shanzai_pass`）不入库，仓库内 APK 由该证书签名，无法在本地复现同一签名。
- `docs/snapshots/Shanzai-2.4-vc7.zip` 是历史完整包，内部保留当时构建的 APK，仅作归档。
