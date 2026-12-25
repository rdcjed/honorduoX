# HonorDuoX

[![版本](https://img.shields.io/github/v/release/Xposed-Modules-Repo/io.github.rdcjed.honorduox?label=version&color=blue)](https://github.com/Xposed-Modules-Repo/io.github.rdcjed.honorduox/releases/latest)
[![源码](https://img.shields.io/badge/source-GitHub-blue)](https://github.com/rdcjed/honorduoX)

荣耀 MagicOS 状态栏与桌面自定义模块。应用包名为 `io.github.rdcjed.honorduox`，应用名称为 **HonorDuoX**。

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
- **桌面布局备份恢复** 在「设置 → 桌面设置」备份图标位置、桌面网格和文件夹网格。恢复前自动保存当前布局。桌面版本不一致时以橘黄色提醒，仍可操作。需要 Root，当前支持主用户，建议先用荣耀云备份。
- **桌面诊断日志** 在「关于 → 日志查看」开启录制后，可查看和导出网格应用、文件夹显示及备份恢复记录。
- **配置导入导出**，支持完整参数备份，并可在「导入配置参数」中使用内置作者参数。

## 效果展示

### 状态栏

**深色背景** · 音乐播放时的实机效果。

<img src="https://raw.githubusercontent.com/rdcjed/honorduoX/main/docs/images/showcase/statusbar-current.png" width="100%" alt="音乐播放时的状态栏，左侧显示时间、天气和农历，中间是智慧胶囊，右侧显示蓝牙耳机、双卡信号、网速和电量">

**浅色背景** · 三合一圆环样式。

<img src="https://raw.githubusercontent.com/rdcjed/honorduoX/main/docs/images/showcase/statusbar-ring.png" width="100%" alt="圆环样式，Wi-Fi 位于电量圆环顶部">

**个性化状态栏** · 彩色智慧胶囊、波浪圆环音乐进度、蓝牙耳机、Wi-Fi、双卡堆叠信号及网速。

<img src="https://raw.githubusercontent.com/rdcjed/honorduoX/main/docs/images/showcase/statusbar-personalized.png" width="100%" alt="彩色智慧胶囊与波浪圆环音乐进度的实机状态栏">

### 个性化图标样式

**电池图标（8 款）**

<img src="https://raw.githubusercontent.com/rdcjed/honorduoX/main/docs/images/showcase/battery-icons.png" width="100%" alt="8 款电池图标样式">

**Wi-Fi 图标（12 款）**

<img src="https://raw.githubusercontent.com/rdcjed/honorduoX/main/docs/images/showcase/wifi-icons.png" width="100%" alt="12 款 Wi-Fi 图标样式">

**移动信号（10 款）**

<img src="https://raw.githubusercontent.com/rdcjed/honorduoX/main/docs/images/showcase/signal-icons.png" width="100%" alt="10 款移动信号图标样式">

**蓝牙及蓝牙设备（各 8 款）**

<img src="https://raw.githubusercontent.com/rdcjed/honorduoX/main/docs/images/showcase/bluetooth-icons.png" width="100%" alt="蓝牙图标与蓝牙设备图标各 8 款">

**智慧胶囊（9 款）**

<img src="https://raw.githubusercontent.com/rdcjed/honorduoX/main/docs/images/showcase/capsule-icons.png" width="100%" alt="9 款智慧胶囊样式">

**音乐进度（3 款）**

<img src="https://raw.githubusercontent.com/rdcjed/honorduoX/main/docs/images/showcase/music-progress-icons.png" width="100%" alt="线性进度、环形进度、波浪圆环">

### 桌面设置

左图为 5×8 桌面网格、5×7 文件夹网格和 480 dp 最小宽度。右图为新版 Dock 预览、行列、尺寸、圆角、透明度和底部距离设置。

<p>
  <img src="https://raw.githubusercontent.com/rdcjed/honorduoX/main/docs/images/showcase/desktop-grid.png" width="49%" alt="自定义桌面网格、文件夹网格和最小宽度">
  <img src="https://raw.githubusercontent.com/rdcjed/honorduoX/main/docs/images/showcase/desktop-dock.png" width="49%" alt="桌面底栏 Dock 自定义选项">
</p>

### 桌面布局备份与恢复

在「设置 → 桌面设置」底部可以一起备份图标位置、桌面网格和文件夹网格。恢复前会显示网格变化，并自动保存当前布局。旧备份未记录文件夹网格，恢复时保留当前文件夹设置。系统不支持原网格时可能重新排版。操作需要 Root，建议先用荣耀云备份桌面。

<img src="https://raw.githubusercontent.com/rdcjed/honorduoX/main/docs/images/showcase/desktop-backup.png" width="100%" alt="备份与恢复桌面布局入口，下方并排显示适配桌面版本和目前桌面版本">

当两个版本不一致时，「目前桌面版本」会显示为橘黄色，备份和恢复仍可使用。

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
