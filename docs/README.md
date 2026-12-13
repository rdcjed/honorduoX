# 文档索引

仓库根目录只有两份 README：`README.md` 面向用户，`module-README.md` 是发布到 LSPosed 模块仓的
首页。其余文档都在这里。

| 文件 | 内容 |
| --- | --- |
| [DEVELOPMENT.md](DEVELOPMENT.md) | 开发指南。环境、构建、源码结构、加 Hook 与加设置项的步骤、调试与发版。**从这里开始改代码。** |
| [ARCHITECTURE.md](ARCHITECTURE.md) | 架构说明。字形宿主、状态采样、原生图标抑制、环外读数、Hook 清单、配置通道与验证方法。**多数「为什么这样写」的答案在这里。** |
| [RELEASE-NOTES-STYLE.md](RELEASE-NOTES-STYLE.md) | 发布说明撰写规则：固定三节结构、每条怎么写、不要写什么、写完自查表。写 `release-notes/` 下任何一份之前先看这个。 |

## 发布说明

`docs/release-notes/release-notes-<version>.md` 是本分支每次发版的 changelog 源文件，由
`release.ps1 -NotesFile` 读取，内容即 GitHub Release 正文。当前版本线从 **1.0.0** 开始：

当前正式版为 [1.2.18（2026-12-13）](release-notes/release-notes-1.2.18.md)，新增自定义 Dock、双排和彩色通知图标、顶部线性电量条及充电状态配色，修复应用内更新日志显示旧版本的问题。

## 素材

| 路径 | 内容 |
| --- | --- |
| `images/statusbar.png` | 状态栏实拍，三合一字形与原生图标并排的效果 |
| [images/showcase/](images/showcase/) | 项目首页的五张真机截图，展示深色状态栏、圆环、胶囊、独立图标和设置页。 |

## scripts/

这些工具属于源码项目，不会打进 APK，也不会在手机上运行。

| 文件 | 用途 |
| --- | --- |
| `install.ps1` | 安装 debug APK、打开设置页并跟进日志。支持 `-InstallOnly` / `-LogOnly`。 |
| `release.ps1` | 通用发版入口：推送源码、发布主仓和官方模块仓，核对两边使用同一 APK。 |
| `Release.Common.ps1` | 共用的版本、签名、上传校验和断线重试逻辑。 |
| `release.config.json` | 固定的仓库、包名和签名指纹。正常发版不用修改。 |
| `release-module.ps1` | 兼容旧调用方式的官方模块仓补发入口，内部复用通用工具。 |
| `tests/Release.Tests.ps1` | 发布流程的离线测试，不访问网络。 |

### 发版

先在 main 分支提交代码、版本号和更新说明，再运行同一个入口。例如本版本：

```powershell
.\scripts\release.ps1 -Version 1.2.18
```

默认读取 `docs/release-notes/release-notes-1.2.18.md`，自动推送 main 和版本 tag，同步官方模块仓说明，并将同一安装包发布到两个仓库。应用内「关于 → 更新日志」也使用这份说明。

工具优先使用已配置的 JDK 21、Android SDK，也能识别工作区现有的 `.tools/honor-android`。换电脑时需安装相应构建环境并登录 GitHub。

详细前置条件、本地检查、只读核验和断线重试方式见 [开发说明的发版章节](DEVELOPMENT.md#发版)。
