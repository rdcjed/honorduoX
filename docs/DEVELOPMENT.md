# 开发指南

面向要改这个模块的人。架构与「为什么这样写」在 [ARCHITECTURE.md](ARCHITECTURE.md)，这里只讲
环境、构建、源码结构、加东西的步骤和验证命令。

## 环境

| 项 | 要求 |
| --- | --- |
| JDK | 21（`sourceCompatibility`、`targetCompatibility` 与 `jvmTarget` 都是 21） |
| Gradle | 仓库自带的 wrapper，版本见 `gradle/wrapper/gradle-wrapper.properties` |
| Android SDK | `compileSdk = 37`，`targetSdk = 37`，`minSdk = 29` |
| 构建插件 | AGP 9.3.0，Kotlin / Compose / Serialization 插件 2.3.21 |
| 设备 | 已启用 USB 调试、LSPosed 已激活的荣耀机 |

`local.properties` 里的 `sdk.dir` 指向本机 SDK，它不入库。`settings.gradle.kts` 把
`.tools/maven` 放在 `google()` 之前，仓库内已带的 `io.github.libxposed:*:102.0.0` 因此不需要联网
解析。

## 构建

```powershell
.\gradlew :app:assembleDebug
.\gradlew :app:assembleRelease
```

产物在：

- `app/build/outputs/apk/debug/app-debug.apk`
- `app/build/outputs/apk/release/app-release.apk`

debug 与 release 都使用 `.tools/debug.keystore` 签名，所以一个可以覆盖安装另一个。包名是
`io.github.odomu.honorduo`，与上游 HyperDuo 是两个不同的应用。

## 源码结构

源码根是 `app/src/main/kotlin/io/github/odomu/honorduo/`，全部为 Kotlin：

```
app/src/main/kotlin/io/github/odomu/honorduo/
├── HonorDuoModule.kt         框架入口；onPackageReady 只对 com.android.systemui 安装钩子
├── HonorDuoApp.kt            设置进程；连接 XposedService，断线重连后重放设置
├── hook/
│   ├── core/                 核心 Hook 与底层注入入口
│   │   ├── SystemUiHook.kt        注入总入口、配置更新与重绘分发
│   │   ├── SystemBarHook.kt        状态栏生命周期、时钟、瞬态显示与隐私指示器控制
│   │   ├── StatusBarIconHook.kt   原生状态栏图标查找与替换
│   │   ├── SignalIconHook.kt      移动数据活动监听与原生网络类型替换
│   │   ├── NotifCenterHook.kt     通知中心日期、农历、天气及通知过滤
│   │   ├── ControlCenterHook.kt   控制中心交互与下拉设置
│   │   └── Refl.kt               反射查找与读写封装
│   ├── statusbar/            状态栏图标行容器管理与时钟组件
│   │   ├── StatusBarRowManager.kt 图标行的注册 / 注销与环外视图排布
│   │   ├── StatusBarIconManager.kt 状态栏图标资源缓存与位图复用
│   │   ├── BarClockManager.kt     状态栏双行时钟的挂载与刷新
│   │   └── ClockTicker.kt         时间文本对齐跳动的全局广播与刷新分发
│   └── tracker/              硬件读数采集与系统状态追踪
│       ├── BatteryPresence.kt     原生电池与电量文本的原生可见性追踪
│       ├── FpsTicker.kt           帧率回调、sysfs 采样与节流
│       ├── WeatherManager.kt      天气数据抓取与缓存
│       ├── WifiPresence.kt        Wi-Fi 状态、图标与连接状态追踪
│       ├── BarVisibility.kt       状态栏可见性判定（全屏 / 锁屏时暂停刷新）
│       └── ScreenStateTracker.kt  屏幕亮灭监听
├── model/                    数据与设置快照模型
│   ├── Prefs.kt              键名、默认值、取值范围、ring_layout 编解码
│   ├── ModuleSettings.kt     不可变设置快照；从 prefs / Bundle 读取，序列化回 Bundle
│   ├── StatusAppearance.kt   纯逻辑渲染快照，裁决「这一帧画什么、谁该被藏」
│   ├── ModuleConfig.kt       钩子侧设置快照；remote preferences 监听与重载广播
│   └── StatusState.kt        电量 / 墨色 / Wi-Fi / 移动信号 / 制式 / 数据活动的采样与缓存
└── ui/                       设置界面与图形渲染（Compose + Miuix）
    ├── MainActivity.kt       Activity 入口
    ├── component/            可复用基础 UI 组件
    │   ├── AmbientMeshBackground.kt AGSL 动态渐变背景
    │   ├── GlassDropdown.kt         磨砂玻璃下拉选择器
    │   ├── NavigationDrag.kt        底部导航拖拽手势
    │   └── PreferenceControls.kt    偏好设置基础控件与列表项
    ├── control/              功能与组件控制面板
    │   ├── ContentControls.kt       组件开关与位置选择
    │   └── PartControls.kt          单个组件的尺寸 / 字重 / 颜色滑杆
    ├── dialog/               交互弹窗与抽屉
    │   ├── ColorDialog.kt           颜色选择弹窗
    │   ├── PartSettingsSheet.kt     组件独立参数配置抽屉
    │   ├── ReleaseNotesDialog.kt    更新日志弹窗
    │   ├── RestartDialog.kt         SystemUI 重启确认弹窗
    │   └── ZonePickerDialog.kt      分区组件选择弹窗
    ├── drawing/              字形排布与分区列表
    │   ├── DrawingOutsideSection.kt 环外读数排布设置
    │   ├── DrawingSceneSelector.kt  预览场景切换器
    │   └── PriorityListSection.kt   优先级顺序列表排布
    ├── manager/              业务控制器与服务
    │   ├── AppUpdater.kt            应用内检查更新、GitHub Release 解析与下载
    │   ├── ConfigBackupManager.kt   配置导出与恢复（BackupManager 独立生命周期管理）
    │   ├── GlyphFontInstaller.kt    自定义字体文件安装与管理
    │   ├── SettingsStore.kt         读写本地 prefs、推送框架、发送重载广播
    │   └── SystemUiRestarter.kt     通过 root shell 重启 com.android.systemui
    ├── render/               矢量几何与图形渲染引擎
    │   ├── geometry/         120×120 设计空间的常量与派生几何
    │   │   ├── IconGeometry.kt      设计空间、墨迹盒、Wi-Fi 弧与制式文字
    │   │   ├── RingGeometry.kt      圆环开口、三区、翼侧与缺口几何
    │   │   ├── RectGeometry.kt      矩形排布与环外柱高数组
    │   │   └── CapsuleGeometry.kt   胶囊主体、开口与内部尺寸
    │   ├── GlyphInk.kt              共享画笔、路径、字体拟合与读数文本
    │   ├── IconRenderer.kt          入口分发、尺寸贴合与动画时钟
    │   ├── RingRenderer.kt          圆环排布绘制与环内 Wi-Fi 弧
    │   ├── CapsuleRenderer.kt       胶囊排布绘制
    │   ├── RectRenderer.kt          矩形排布绘制
    │   ├── OutSignalRenderer.kt     环外读数、标签与预览时钟
    │   ├── IconZones.kt             三个可点区域与组件仲裁
    │   └── WeatherIconDrawer.kt     天气图标矢量绘制
    ├── screen/               顶层独立页面
    │   ├── AboutPage.kt             独立关于页（全屏动态背景 + 品牌字形）
    │   ├── DrawingScreen.kt         字形放大预览、点位编辑、组件库
    │   ├── LogViewerPage.kt         日志页（筛选、清空、文件分享）
    │   ├── SettingsNavigation.kt    底部玻璃拟态导航栏
    │   ├── SettingsScreen.kt        主设置页面、顶栏与整体容器
    │   └── SettingsTabs.kt          各 Tab 页面内容集合
    └── view/                 原生自定义 View 容器
        ├── BarClockView.kt          状态栏双行时钟自定义 View
        ├── GlyphView.kt             状态栏图标行里的字形宿主视图
        ├── OutSignalView.kt         环外移动信号双排柱 / 圆点 View
        ├── OutTypeLabel.kt          环外独立网络制式文本 View
        ├── PerfLabel.kt             环外性能读数（功率、温度、电流、帧率）自适应 View
        └── StatusPreviewView.kt     设置界面的实时预览，复用 IconRenderer
```

`StatusHooks.kt` 里的 `Row` 表示一条状态栏图标行，保存行本身、真正装图标的容器、电池、该行的
`StatusState`，以及模块挂上去的字形、环外信号、性能读数、帧率与制式视图。

## 加一个 Hook

1. 在 `StatusHooks.install()` 里加一行 `hooked += hookXxx(module, cl)`，让它和其他注入点一起安装。
2. 用 `Refl.cls(...)` / `Refl.method(...)` / `Refl.resId(...)` 解析目标；底层基于 `HiddenApiBypass`
   与并发字典缓存，避免异常构造与反射拦截损耗。用 `hook(module, method, "honorduo-<名字>", hooker)`
   安装。`hook()` 在方法为 `null` 或框架拒绝时打印 `skip honorduo-<名字>: ...` 并返回 0，不会影响其他钩子。
3. `id` 一律以 `honorduo-` 开头，方便在框架日志里筛。
4. 钩子回调可能在任意线程触发。要改视图树时回到主线程：`row.row.post { ... }`，或先判断
   `Looper.myLooper() == Looper.getMainLooper()`。布局回调里不要直接增删视图。
5. 新行第一次出现时走 `register(row)`；行销毁时走 `drop(row)`。只在已经注册的行里操作，避免
   误改呼叫提示、投屏提示等复用同样 id 的布局。

## 加一个设置项

一条设置要走完下面五处，缺一处就会出现「能存不生效」或「能读没有 UI」：

1. **`Prefs.kt`**：加 `KEY_*` 与 `DEF_*`；有范围就再加 `MIN_*` / `MAX_*`。如果要按圆环 / 胶囊
   分别保存，把键加进 `STYLED_KEYS`，其余读取统一走 `styledKey(base, style)`。
2. **`ModuleSettings.kt`**：加字段，并接到 `defaults()`、`from(SharedPreferences)`、
   `fromBundle(Bundle)`、`toBundle()`、`copy()`、`applyKeyFrom(src, key)` 与 `equals()`。
   `equals()` 漏字段会让 Compose 认为快照没变、界面和预览都不刷新。
3. **`StatusAppearance.kt`**：把设置解析成绘制与抑制都能读的字段。渲染器和 `SystemUiHook` 只读这个
   快照，不直接读 `ModuleSettings`。时钟新内容必须补进 `drawsBarClock()`；例如只开启农历也需要自绘。
4. **`ui/control/ContentControls.kt`** 或 **`ui/control/PartControls.kt`**：加开关、位置选择或滑杆；标签写进
   `res/values/strings.xml` 与 `res/values-en/strings.xml`。
5. **`ui/manager/SettingsStore.kt`**：加 `setXxx`，先写应用自己的 `SharedPreferences`，再通过
   `io.github.odomu.honorduo.action.RELOAD` 广播。新键还必须补进 `syncAllToFramework()`：恢复备份及服务
   晚绑定都经过这里，单独切换开关能生效不代表整包恢复完整。时钟同步要覆盖农历开关、日期/星期格式、
   上下行偏移、行距、农历间距、字号/字重与各深浅色，不能只同步开关。

恢复配置时，`ConfigBackupManager.importFromJson()` 写入偏好后调用 `syncAllToFramework()`；成功回调在
`SettingsScreen` 重新 `read()`，随后 `StatusPreviewView.setSettings()` 更新包含农历的预览文本。
`ModuleConfig` 通过单键监听或整包广播更新钩子侧快照，再由 `SystemUiHook` 刷新自绘时钟与字形。

## 改绘制

- 一切以 `ui/render/geometry/` 里的 120×120 设计空间为单位，各 `*Renderer` 只在该空间里画。
- 几何按职责分文件：`IconGeometry` 放共享的设计空间与墨迹盒，`RingGeometry` / `RectGeometry` /
  `CapsuleGeometry` 各放一种排布的常量与派生函数。一种排布的新常量写进它自己的文件。
- 改动墨迹盒相关的常量后，`IconGeometry.checkInkBox()` 会在类加载时校验；它抛异常说明字面量漂移了。
- 圆环、矩形、胶囊共用 `GlyphInk` 的 `drawType` / `fitSize` 等底层绘制，改这些会同时影响三种布局，
  先确认是有意的。
- 每帧都在绘制路径上，避免分配：`Paint`、`RectF`、`Path` 都是静态复用对象。
- 设置界面的预览必须继续调用 `IconRenderer`，不要复制一份几何；预览与状态栏画出不同结果就是
  从这里开始的。预览的 Wi-Fi 等级由调用方显式传入（`designTransform` / `hostAspect`），
  不要让它退回读运行时状态。

### 布局同步与功耗

- `HwSystemIcons.onLayout` 通过 `requestSync()` 合并待执行的行同步；不要添加每帧轮询修复挂载。
- `inRow()` 只检查父容器引用，不遍历视图树、无定时器；保留它以恢复被宿主移除的子 View。
- `syncOutViews()` 为信号、读数、制式共用一次 `StatusState.refresh()`；`invalidateAll()` 也在直接同步
  读数前刷新一次。子同步函数不再各自重复刷新，不改变采样节流规则。
- `size()` 仅在宽高、重力或 margin 变化时写回 `LayoutParams`，禁止无变化时反复触发布局。
- 时钟保留原生 View、id、父级与系统动画目标，仅在原生 measure/onDraw 边界替换尺寸及像素；
  `BarClockView` 是离树渲染缓存，不插入状态栏。不再迁移时钟宿主、替换 pivot 或补发瞬态恢复任务。
- `BarClockView.apply()` 比较内容并递增 `geometryVersion`；只有渲染模式切换或几何变化才请求原生布局。
  原生 draw 消费缓存，不格式化时间、不重新 measure。保留原生 tint 驱动角色颜色与逐位颜色选择。
- `HwStatusbarContents.refreshTint()` 是状态栏染色事件入口。字形及各环外组件按自身屏幕位置调用
  `DarkIconDispatcher.getTint(Rect, View, int)`，不能读取已退出布局的电池颜色替代可见组件颜色。
- 全局 `View.setFlags` 仅处理可见性掩码；不接管原生时钟可见性。隐藏时间配置通过测量/绘制投影实现。
- 隐藏记录在归还时消费一次；系统后续自行隐藏的视图不能被旧记录反复恢复。


## 回归测试

执行 `./gradlew :app:testDebugUnitTest`。测试位于 `app/src/test/kotlin/io/github/odomu/honorduo/`：
- `StatusBarRegressionTest`：真实 Android View 测量、原生像素绘制、颜色切换与矮父容器高度刷新。
- `NativeIconRestorationTest`：总开关关闭恢复系统时钟/电池、宿主原有隐藏状态、多次启停时记录更新。

Robolectric 不能替代 LSPosed 真机 hook 与系统动画验收；更新 APK 后需重新加载 SystemUI 才能验证新 hook。

## 调试

模块日志走框架，启动时会打印 `HonorDuo installed, hooks=N`：

```powershell
adb logcat -v time -s LSPosedFramework:* | Select-String HonorDuo
```

也可以直接读 LSPosed 的日志目录：

```powershell
adb shell su 0 ls -t /data/adb/lspd/log/
adb shell su 0 grep -h "HonorDuo" /data/adb/lspd/log/modules_*.log
```

打开「调试日志」后还会看到：

- `ink: <source> -> <hex>`：这一帧的墨色取自哪里（`mTintColor` / `border` / `fallback`）；
- `config changed, rows=N enabled=… style=…`：设置变更被接收；
- `remote pref changed: <key> -> …`：框架推送了单个键；
- `reload broadcast: enabled=…`：设置页的整包广播到达。

某个功能没生效时先搜 `skip <id>: method not found`，它表示当前固件没有这个方法，对应功能被
主动跳过，而不是崩溃。

重启系统界面：

```powershell
adb shell "su -c 'killall com.android.systemui'"
```

或者用 `scripts/install.ps1`：它会装 debug APK、打开设置页，并在确认后清日志、重启系统界面、
跟进日志。只要其中一步时用 `-InstallOnly` 或 `-LogOnly`。设置页顶栏右侧也有重启按钮。

## 发版

统一使用 `scripts/release.ps1`。它负责推送源码、发布主仓及官方模块仓，不需要每个版本重写脚本。发布工具保存在源码的 scripts 目录，不会打进 APK。

### 准备

- 使用 PowerShell 7、JDK 21 和 Android SDK build-tools，并通过 Git Credential Manager 登录有两个仓库发布权限的 GitHub 账号。
- 在 main 分支完成提交，工作区保持干净。
- `app/build.gradle.kts` 中的默认 versionName / versionCode 必须与本次版本一致。版本编码规则为 `major*10000 + minor*100 + patch`，minor 和 patch 均为 0～99。
- 将正式说明保存为 `docs/release-notes/release-notes-<版本>.md` 并提交。也可用 `-NotesFile` 指定说明文件。
- 固定仓库、包名和签名指纹保存在 `scripts/release.config.json`，正常迭代不用修改。

构建环境优先使用 JAVA_HOME 和 ANDROID_HOME（也支持 ANDROID_SDK_ROOT 或 local.properties 的 sdk.dir）。没有设置时，会尝试使用源码目录上一级的 `.tools/honor-android`。只调整当前脚本进程的环境，结束后恢复。工具和缓存不随 Git 下载，换电脑需要先准备环境。

### 一次发布两个仓库

例如下一补丁版本：

```powershell
.\scripts\release.ps1 -Version 1.2.17
```

脚本依次执行：

1. 检查分支、提交状态、源码版本及 tag，构建 release APK 并运行单元测试。
2. 核对 APK 包名、版本号、签名证书，保存为 `dist/HonorDuoX-<版本>.apk`。
3. 将 main 与 `v<版本>` tag 一起推送到主仓，创建主仓 Release。
4. 将该源码 tag 中的 module-README.md、docs/module-SUMMARY.txt 同步到官方模块仓。
5. 以 `<versionCode>-<versionName>` 为官方模块仓 tag、版本号为标题，发布同一 APK 和说明。
6. 核对两边上传状态、文件大小及 SHA-256。全部成功后在控制台显示本次发布的完整更新日志，并按原有 JSON 格式输出发布结果。

每次发布完成后，在给用户的回复中直接列出本次发布的完整更新日志，保留各节标题、变更条目和安装说明，并附上 APK 直链、主仓和官方模块仓的发布页链接。以本次实际发布的正文为准。

APK 先上传到草稿，校验通过才公开。已完成版本的安装包和说明会被核对，不会静默替换。历史版本始终保留，也不会移动已有 tag。

GitHub Actions 只构建并保留可下载产物，不再另行创建 Release，以免两条发布流程上传不同的 APK。正式双仓发布由这个入口完成。

### 检查与重试

本地检查现有 APK，不读取账号、不推送、不发布：

```powershell
.\scripts\release.ps1 -Version 1.2.16 -Apk .\dist\HonorDuoX-1.2.16.apk -DryRun
```

去掉 -Apk 时，-DryRun 会先本地构建和运行测试。

只读核验已有版本是否在两个仓库发布了相同 APK（会访问 GitHub，但不修改线上内容）：

```powershell
.\scripts\release.ps1 -Version 1.2.16 -Apk .\dist\HonorDuoX-1.2.16.apk -VerifyOnly
```

网络中断后，在同一源码提交上重复运行原命令即可。工具会复用 dist 中记录过的原始 APK，检查已完成的发布步骤后继续。也可显式指定原包，避免重新构建导致文件内容不同：

```powershell
.\scripts\release.ps1 -Version 1.2.17 -Apk .\dist\HonorDuoX-1.2.17.apk
```

主仓已完成、只需补发官方模块仓时，使用相同版本、原包和原说明，加 `-OnlyModule`。该模式先核验主仓，不再推送主仓源码。原 `release-module.ps1` 保留作为此模式的兼容入口。

```powershell
.\scripts\release.ps1 -Version 1.2.17 -Apk .\dist\HonorDuoX-1.2.17.apk -OnlyModule
```

可选 `-SkipModuleDocs` 只跳过官方模块仓首页同步。没有跳过官方模块发布的常规选项，避免漏掉第二个仓库。官方模块仓工作副本位于被忽略的 `.local/release-module-repo`；如果它存在未提交修改，工具会停下，不覆盖这些修改。

离线测试：

```powershell
.\scripts\tests\Release.Tests.ps1
```

## 几个容易踩的点

- **电池被置为 GONE 后墨色会停住**：`TintUtil.updateTintWithArea` 不再遍历被隐藏电池的子视图，
  所以墨色优先读 `HwStatusBarBatteryView.mTintColor`（`refreshTint()` 会无条件写入），再回落到
  边框的 `mDefaultColor`。
- **每帧 CLEAR 要关在自己的图层里**：`GlyphView` 用 `LAYER_TYPE_HARDWARE` 把清除限制在自身，
  否则会擦掉下拉通知栏的模糊背景。
- **`const val` 会被内联**：字节码里查不到引用，判断某个常量「还有没有用到」只能看源码。
- **改包名就是换应用**：`applicationId` 一改，旧版无法覆盖升级，LSPosed 的作用域与设置也不会
  自动迁移。
- **不要手改设备上的 prefs 文件**：缺键或编码错误会让模块读到半套状态。改设置只走应用界面或
  重载广播。
## 桌面布局备份恢复（1.2.17）

入口为「桌面设置 → 备份桌面布局 / 恢复桌面布局」，与模块配置参数备份分开。桌面网格、文件夹网格的行列选项，以及备份恢复组内的两个入口，统一复用 `DependentSettings` 的缩进与左侧竖线样式。备份恢复保留原有背景色，说明位于同组底部，不带竖线。

- 通过短时 Root app_process 工具调用荣耀桌面的原生 Provider 协议，不增加常驻服务或轮询。
- 备份按当前桌面原样读取，不以 5×8、5×7 等网格为由拒绝。使用系统文件选择器保存 JSON；文件包含版本、网格、原生表数据及 SHA-256 校验。
- 恢复先校验文件与实际表结构，显示时间、原网格、记录数和版本信息，确认后自动保存恢复前快照。通过原生临时表插入和恢复完成接口提交，不直接覆盖运行中的数据库文件。
- 仅支持主用户；不按桌面版本号或原生协议版本白名单拦截，仍检查文件完整性、实际数据结构和原生接口响应。两个入口及说明收在同一张「桌面布局备份恢复」分组卡片中，显示当前桌面版本，建议先用荣耀云备份后再尝试。其他版本存在备份失败、恢复不完整或排版异常风险。不要求修改当前网格或关闭自定义布局。仅恢复荣耀桌面原生数据，不修改 HonorDuoX 自定义参数；桌面重新加载后继续按当前模块设置排版。
- 恢复前快照保存在应用私有目录；「恢复桌面布局」内可选择恢复上次操作前的布局。卸载应用会删除这份私有快照，需长期保存的备份请导出文件。
- 备份与恢复均显示实际阶段和百分比。原生工具按读取表/写入记录报告进度，文件保存按已写入字节推进；最后校验、保存或原生提交成功后才显示 100% 和完成结果。失败保留未完成进度并显示原因，无定时器或后台轮询。
- 当前在荣耀桌面 18.0.0.363 实测完成 5×8 / 212 条布局记录的备份、读回校验，以及应用内文件保存和恢复确认页。按用户要求未在真机提交实际恢复；原生恢复调用顺序、拒绝与写入失败不提交由自动测试验证。
- 真机已完成约 6.68 MB 文件导出，显示「备份完成 / 100%」，导出文件 SHA-256 校验通过，仍为 5×8 / 212 条记录。1.2.17 正式包构建与全量单元测试 105 项通过，覆盖进度单调、跨版本实际结构检查、原生提交失败不报完成等情况；真机未执行恢复。
