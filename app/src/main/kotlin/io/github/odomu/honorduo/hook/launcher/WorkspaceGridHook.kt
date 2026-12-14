package io.github.odomu.honorduo.hook.launcher

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Handler
import android.os.Looper
import android.util.Log
import io.github.libxposed.api.XposedModule
import io.github.odomu.honorduo.hook.core.Refl
import io.github.odomu.honorduo.model.LauncherGrid
import io.github.odomu.honorduo.model.LauncherGridSettings
import java.util.Locale

internal object WorkspaceGridHook {
    private const val STATE = "honorduox_workspace_grid"
    private const val STOCK_GRID = "stock_grid"
    private const val STOCK_OPTIONS = "stock_options"
    private const val NATIVE_LAYOUT_INDEX = "DEFAULT_DESKTOP_LAYOUT_INDEX"
    private const val NORMAL_HOME = "com.hihonor.android.launcher.unihome.UniHomeLauncher"

    fun install(module: XposedModule, loader: ClassLoader, preferences: SharedPreferences) {
        val application = checkNotNull(Refl.cls("${LauncherGridSettings.PACKAGE}.LauncherApplication", loader))
        val create = checkNotNull(Refl.method(application, "onCreate"))
        check(create.declaringClass == application)
        // On a stock layout only observe completed loads during diagnostics.
        module.launcherHook(create).setId("honorduox-workspace-state").intercept { chain ->
            val app = chain.thisObject as? Context
            if (app != null) runCatching { LauncherGridLog.attach(app) }
            if (app != null && preferences.launcherEnabled()) runCatching {
                val local = app.getSharedPreferences(STATE, Context.MODE_PRIVATE)
                if (LauncherGridSettings.readWorkspace(preferences) != null || local.contains(STOCK_GRID)) {
                    runCatching { CardFolderPreview.install(module, loader, preferences, app, local.getString(STOCK_OPTIONS, null)) }
                        .onFailure { LauncherGridLog.write(module, Log.WARN, "卡片预览接口不可用", it) }
                    installGrid(module, loader, preferences, local)
                } else if (LauncherGridLog.recording()) {
                    val launcher = checkNotNull(Refl.cls("${LauncherGridSettings.PACKAGE}.Launcher", loader))
                    val bound = checkNotNull(Refl.method(launcher, "setWorkspaceLoading", Boolean::class.javaPrimitiveType!!))
                    module.launcherHook(bound).setId("honorduox-layout-diagnostic").intercept { call ->
                        val result = call.proceed()
                        if (call.getArg(0) == false && call.thisObject?.javaClass?.name == NORMAL_HOME) {
                            runCatching { LauncherGridLog.layout("系统桌面加载后") }
                        }
                        result
                    }
                }
            }.onFailure { LauncherGridLog.write(module, Log.WARN, "桌面网格接口不可用", it) }
            chain.proceed()
        }
    }

    private fun installGrid(
        module: XposedModule, loader: ClassLoader, preferences: SharedPreferences, state: SharedPreferences,
    ) {
        val pkg = LauncherGridSettings.PACKAGE
        fun vendor(name: String) = checkNotNull(Refl.cls("$pkg.$name", loader)) { "Missing $name" }
        val launcher = vendor("Launcher")
        val application = vendor("LauncherApplication")
        val settings = vendor("Settings")
        val calculator = vendor("dynamiccells.CellNumCalculator")
        val manager = vendor("layoutswitchpreview.SwitchLayoutManager")
        val panel = vendor("layoutswitchpreview.SwitchOverViewPanel")
        val sizeManager = vendor("iconsize.PreviewIconSizeManager")
        val bool = Boolean::class.javaPrimitiveType!!
        val int = Int::class.javaPrimitiveType!!
        fun Class<*>.method(name: String, vararg args: Class<*>) =
            checkNotNull(Refl.method(this, name, *args)) { "Missing ${simpleName}.$name" }

        val getProvider = application.method("getLauncherProvider")
        val getSettings = application.method("getSettings")
        val commitLayout = settings.method("commitCellsData", String::class.java)
        val getDatabase = getProvider.returnType.method("getDatabaseHelper")
        val createGridTable = getDatabase.returnType.method(
            "createNormalFavoriteTableDynamic", SQLiteDatabase::class.java, String::class.java,
        )
        val nativeTableName = getProvider.returnType.method("getFavoriteTableName", int, int, int)
        val focusChanged = launcher.method("onWindowFocusChanged", bool)
        val workspaceLoading = launcher.method("setWorkspaceLoading", bool)
        val isLoading = launcher.method("isWorkspaceLoading")
        val getWorkspace = launcher.method("getWorkspace")
        val setSwitching = launcher.method("setIsFromSwitchLayout", bool)
        val getNativeLayouts = settings.method("getPrefsDesktopLayoutCellsList")
        val setNativeLayouts = settings.method("setDesktopLayoutCells", String::class.java)
        val calculatorInstance = calculator.method("getInstance", Context::class.java)
        val numColumns = calculator.method("getCellNumX")
        val numRows = calculator.method("getCellNumY")
        val reloadChoices = calculator.method("reassignedCellIfNeeded", bool)
        val managerInstance = manager.method("getInstance")
        val isSwitching = manager.method("isSwitchingLayout")
        val switchGrid = manager.method("showSwitchLayoutScreen", getWorkspace.returnType, int, bool, bool, bool)
        val panelInstance = panel.method("getInstance")
        val savePreviousIndex = panel.method("preservationOrigLayoutCellIndex", int, bool)
        val sizeKey = sizeManager.method("getCurrentKey", bool)
        var lastAttempt: Pair<LauncherGrid?, Int>? = null
        var lastObservedGrid: LauncherGrid? = null
        val main = Handler(Looper.getMainLooper())
        var lastReport: String? = null
        fun report(reason: String) {
            if (LauncherGridLog.recording() && reason != lastReport) {
                lastReport = reason
                LauncherGridLog.write(module, Log.INFO, "桌面网格：$reason")
            }
        }

        check(sizeKey.returnType == String::class.java)
        module.launcherHook(sizeKey).setId("honorduox-workspace-icon-size").intercept { chain ->
            val key = chain.proceed()
            if (key !is String || !preferences.launcherEnabled()) return@intercept key
            val stock = state.getString(STOCK_GRID, null)
            if (stock == null || !key.startsWith("phone_")) return@intercept key
            val original = state.getString(STOCK_OPTIONS, null) ?: return@intercept key
            iconSizeKey(key, stock, LauncherGridSettings.readWorkspace(preferences), original.split(','))
        }

        fun apply(activity: Activity) {
            if (activity.javaClass.name != NORMAL_HOME) return
            if (!activity.hasWindowFocus()) return report("等待桌面获得焦点")
            if (!preferences.launcherEnabled()) return
            if (!LauncherRotation.ready(activity.window.decorView) || activity.isInMultiWindowMode) {
                return report("等待竖屏全屏窗口")
            }
            if (isLoading.invoke(activity) == true) return report("等待图标加载完成")
            val local = state
            val requested = LauncherGridSettings.readWorkspace(preferences)
            if (requested == null && !local.contains(STOCK_GRID)) return
            val switcher = managerInstance.invoke(null) ?: return report("布局切换器未就绪")
            if (isSwitching.invoke(switcher) == true) return report("系统正在切换布局")
            val workspace = getWorkspace.invoke(activity) ?: return report("桌面容器未就绪")
            val metrics = calculatorInstance.invoke(null, activity) ?: return report("网格尺寸未就绪")
            val current = LauncherGrid(numColumns.invoke(metrics) as Int, numRows.invoke(metrics) as Int)
            val storedStock = local.getString(STOCK_GRID, null)
            val selected = requested?.storedValue() ?: storedStock ?: return
            val nativeOptions = (getNativeLayouts.invoke(null) as? String)?.split(',')?.map(String::trim)
                ?: return report("系统未返回布局预设")
            val stock = storedStock ?: current.storedValue()
            val original = local.getString(STOCK_OPTIONS, null)?.split(',') ?: nativeOptions
            if (!supportsOptions(nativeOptions, current.storedValue(), stock, original)) {
                return report("预设不匹配，当前=${current.storedValue()} 原始=$stock 预设=$nativeOptions")
            }
            if (selected == current.storedValue()) {
                report("当前已是 $selected")
                if (lastObservedGrid != current && LauncherGridLog.recording()) {
                    lastObservedGrid = current
                    runCatching { LauncherGridLog.layout("桌面加载后", current) }
                    if (workspace is android.view.ViewGroup) {
                        workspace.postDelayed({
                            if (lastObservedGrid == current && workspace.isAttachedToWindow &&
                                !activity.isDestroyed && !activity.isFinishing
                            ) LauncherGridLog.visiblePages(workspace, current)
                        }, 1500L)
                    }
                }
                if (requested == null) {
                    local.getString(STOCK_OPTIONS, null)?.let { originalOptions ->
                        // A launcher upgrade may have added its own presets. Never
                        // replace a changed native list with an older saved copy.
                        if (!canRestoreOptions(nativeOptions, originalOptions)) return
                        setNativeLayouts.invoke(null, originalOptions)
                        reloadChoices.invoke(metrics, true)
                        commitLayout.invoke(getSettings.invoke(activity.application), NATIVE_LAYOUT_INDEX)
                    }
                    local.edit().remove(STOCK_GRID).remove(STOCK_OPTIONS).apply()
                    lastAttempt = null
                }
                return
            }
            val configuration = activity.resources.configuration
            val attempt = requested to configuration.densityDpi
            if (lastAttempt == attempt) return

            // Extend the native list without shifting existing preset indices. Its layout
            // switch persists the list and uses the matching favorites table itself.
            val options = if (selected in nativeOptions) nativeOptions else nativeOptions + selected
            val target = options.indexOf(selected)
            val app = activity.application
            val provider = getProvider.invoke(app) ?: return report("桌面数据服务未就绪")
            val helper = getDatabase.invoke(provider) as? SQLiteOpenHelper ?: return report("桌面布局存储接口不可用")
            val (targetColumns, targetRows) = selected.split('x').map(String::toInt)
            val sourceName = nativeTableName.invoke(provider, 1, current.columns, current.rows) as String
            val targetName = nativeTableName.invoke(provider, 1, targetColumns, targetRows) as String
            runCatching { LauncherGridLog.layout("切换来源表", current) }
            val ready = prepareGridTable(
                helper.writableDatabase, sourceName, targetName, LauncherGrid(targetColumns, targetRows),
            ) { database, table -> createGridTable.invoke(helper, database, table) }
            if (!ready) {
                lastAttempt = attempt
                report("无法安全迁移到 $selected，保留现有桌面")
                return
            }
            if (storedStock == null) {
                check(local.edit().putString(STOCK_GRID, stock)
                    .putString(STOCK_OPTIONS, nativeOptions.joinToString(",")).commit())
            }
            lastAttempt = attempt
            try {
                if (options != nativeOptions) {
                    setNativeLayouts.invoke(null, options.joinToString(","))
                    reloadChoices.invoke(metrics, true)
                }
                savePreviousIndex.invoke(panelInstance.invoke(null), target, false)
                setSwitching.invoke(activity, true)
                switchGrid.invoke(switcher, workspace, target, false, false, true)
            } catch (failure: Exception) {
                runCatching { setSwitching.invoke(activity, false) }
                if (options != nativeOptions) runCatching {
                    setNativeLayouts.invoke(null, nativeOptions.joinToString(","))
                    reloadChoices.invoke(metrics, true)
                }
                LauncherGridLog.write(module, Log.WARN, "切换桌面网格失败", failure)
                return
            }
            report("请求切换 ${current.storedValue()} → $selected，最小宽度 ${configuration.smallestScreenWidthDp} dp")
        }

        fun schedule(target: Any?) {
            val activity = target as? Activity ?: return
            if (activity.javaClass.name != NORMAL_HOME) return report("当前桌面模式不支持自定义网格")
            if (!preferences.launcherEnabled()) return
            if (LauncherGridSettings.readWorkspace(preferences) == null && !state.contains(STOCK_GRID)) return
            main.post {
                if (activity.isDestroyed || activity.isFinishing) return@post
                LauncherRotation.whenSettled(activity.window.decorView) {
                    if (!activity.isDestroyed && !activity.isFinishing) {
                        runCatching { apply(activity) }.onFailure { LauncherGridLog.write(module, Log.WARN, "桌面网格应用失败", it) }
                    }
                }
            }
        }

        module.launcherHook(focusChanged).setId("honorduox-workspace-focus").intercept { chain ->
            val result = chain.proceed()
            if (chain.getArg(0) == true) schedule(chain.thisObject)
            result
        }
        module.launcherHook(workspaceLoading).setId("honorduox-workspace-bound").intercept { chain ->
            val result = chain.proceed()
            if (chain.getArg(0) == false) {
                lastObservedGrid = null
                schedule(chain.thisObject)
            }
            result
        }
        LauncherGridLog.write(module, Log.INFO, "桌面网格已加载")
    }

    internal fun iconSizeKey(key: String, stock: String?, requested: LauncherGrid?, original: List<String>): String {
        if (stock == null || stock !in handsetGrids || stock !in original || requested == null) return key
        val grid = requested.storedValue()
        if (grid in original || !key.startsWith("phone_")) return key
        val current = key.removePrefix("phone_").removeSuffix("_hidden_title")
        if (!current.equals(grid, ignoreCase = true)) return key
        return "phone_" + stock.uppercase(Locale.ROOT) + if (key.endsWith("_hidden_title")) "_hidden_title" else ""
    }

    // The actual list saved before appending our first custom choice determines
    // which grids have native icon settings. Never treat an appended grid as stock.
    private fun phoneOptions(options: List<String>): Boolean =
        options.isNotEmpty() && options.distinct().size == options.size && options.all { it in handsetGrids }

    internal fun supportsOptions(options: List<String>, current: String, stock: String, original: List<String>): Boolean =
        stock in original && stock in options && current in options && phoneOptions(options)

    internal fun canRestoreOptions(current: List<String>, saved: String): Boolean {
        val previous = saved.split(',').map(String::trim)
        return phoneOptions(previous) && current.take(previous.size) == previous &&
            phoneOptions(current) && current.drop(previous.size).all { it in customGrids }
    }
}

private val customGrids = buildSet {
    for (columns in LauncherGridSettings.workspaceColumns) for (rows in LauncherGridSettings.workspaceRows)
        add(LauncherGrid(columns, rows).storedValue())
}
// Honor also ships a square phone preset outside the user-selectable range.
private val handsetGrids = customGrids + "5x5"
private val handsetFavorites = handsetGrids.mapTo(mutableSetOf()) { "favorites" + it }

internal fun prepareGridTable(
    database: SQLiteDatabase,
    source: String,
    target: String,
    grid: LauncherGrid,
    create: (SQLiteDatabase, String) -> Unit,
): Boolean {
    if (source !in handsetFavorites || target != "favorites"+grid.storedValue() || target !in handsetFavorites) return false
    fun exists(name: String): Boolean = database.rawQuery(
        "SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = ?", arrayOf(name),
    ).use { it.moveToFirst() }

    database.beginTransaction()
    try {
        val targetExists = exists(target)
        val layout = if (targetExists) target else source
        if (!exists(layout)) return false
        val outOfBounds = database.rawQuery(
            "SELECT 1 FROM $layout WHERE container = -100 AND " +
                "(spanX <= 0 OR spanY <= 0) LIMIT 1",
            null,
        ).use { it.moveToFirst() }
        if (outOfBounds) return false
        if (!targetExists) {
            create(database, target)
            // Native table creation supplies its primary key and other constraints.
            val fields = database.rawQuery("SELECT * FROM $target LIMIT 0", null).use { it.columnNames }
            val projection = fields.joinToString(",") { "\"${it.replace("\"", "\"\"")}\"" }
            database.execSQL("INSERT INTO $target ($projection) SELECT $projection FROM $source")
        }
        database.setTransactionSuccessful()
        return true
    } finally {
        database.endTransaction()
    }
}
