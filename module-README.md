# HonorDuoX

[![版本](https://img.shields.io/github/v/release/Xposed-Modules-Repo/io.github.rdcjed.honorduox?label=version&color=blue)](https://github.com/Xposed-Modules-Repo/io.github.rdcjed.honorduox/releases/latest)
[![源码](https://img.shields.io/badge/source-GitHub-blue)](https://github.com/rdcjed/honorduoX)

荣耀 MagicOS 状态栏与桌面自定义模块。应用包名为 `io.github.rdcjed.honorduox`，应用名称为 **HonorDuoX**。

<img src="https://raw.githubusercontent.com/rdcjed/honorduoX/main/docs/images/showcase/statusbar-dark.png" width="900" alt="HonorDuoX 深色状态栏效果">

## 主要功能

- **通知图标**，支持双排、原图配色、大小和间距调整。灵动胶囊出现时保留双排，空间不足时减少列数，超出容量可显示省略号。
- **顶部线性电量条**，支持位置、粗细、增长方向和仅充电显示，电池和电量条可按普充、快充和超级快充分别配色。
- **桌面 Dock**，在「设置 → 桌面设置」调整高度、宽度、圆角、透明度和底部距离。桌面重载时，底板和底部图标随首页首批图标一起显示。建议关闭荣耀桌面的「底部常驻栏」，避免两层背景叠加。

- **三合一图标**，支持圆环与胶囊，WiFi、移动信号、电量数字可自由排布，也可独立显示。
- **双卡信号堆叠**，支持双排柱和副卡圆点、4 格或 5 格信号，以及大小、粗细、间距和网络类型调整。
- **图标配色**，电池、WiFi、蓝牙和蓝牙设备可分别选色，使用可展开的无边框色卡。
- **时钟与硬件读数**，支持时间、日期、农历和天气，以及网速、温度、电流、电压、功率等组件。
- **最小宽度自动恢复**，在「设置 → 桌面设置」保存 320～720 dp 后，系统界面启动及重启时自动恢复。已生效时跳过修改，启动检查次数有限。
- **桌面与文件夹布局**，桌面支持 4～6 列、6～8 行，文件夹支持 3～5 列、5～7 行；沿用系统图标大小调节，文件夹图标自适应间距。
- **桌面布局备份恢复**，在「设置 → 桌面设置」备份图标、文件夹及排列位置，显示实际进度；恢复前自动保存当前布局，恢复后沿用当前自定义参数。需要 Root，当前支持主用户。不按桌面版本号限制，建议先用荣耀云备份后再尝试。
- **配置导入导出**，支持完整参数备份，并可在「导入配置参数」中使用内置作者参数。

## 安装与使用

1. 下载并覆盖安装最新的 **HonorDuoX-*.apk**。
2. 在支持 libxposed API 102 的 LSPosed 中启用 HonorDuoX，勾选 **系统界面（com.android.systemui）**。
3. 使用桌面功能时，另勾选 **荣耀桌面（com.hihonor.android.launcher）**。
4. 更新后重启系统界面。首次加载桌面功能或更新桌面修复时，重启荣耀桌面。

支持 Android 10 及以上，面向荣耀 MagicOS。最小宽度手动设置、重启按钮和桌面布局备份恢复需要 Root 授权。

## 项目与反馈

- [源码与完整功能说明](https://github.com/rdcjed/honorduoX)
- [反馈问题](https://github.com/rdcjed/honorduoX/issues)
- [更新记录](https://github.com/rdcjed/honorduoX/tree/main/docs/release-notes)

## 致谢与许可

感谢 Xposed-Modules-Repo、HonorDuo、HyperDuo、Miuix、LSPosed 与 libxposed 及其贡献者。

本项目基于 [GPL-3.0](https://github.com/rdcjed/honorduoX/blob/main/LICENSE) 开源。
