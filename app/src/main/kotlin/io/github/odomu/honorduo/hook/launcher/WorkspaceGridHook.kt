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
    private const val TAG = "HonorDuoXLauncher"
    private const val STATE = "honorduox_workspace_grid"
    private const val STOCK_GRID = "stock_grid"
    private const val STOCK_OPTIONS = "stock_options"
    private const val NATIVE_LAYOUT_INDEX = "DEFAULT_DESKTOP_LAYOUT_INDEX"
    private val nativeLayouts = setOf("4x6", "4x7", "5x6")
    private const val NORMAL_HOME = "com.hihonor.android.launcher.unihome.UniHomeLauncher"

    fun install(module: XposedModule, loader: ClassLoader, preferences: SharedPreferences) {
        val application = Refl.cls("${LauncherGridSettings.PACKAGE}.LauncherApplication", loader) ?: return
        val create = Refl.method(application, "onCreate") ?: return
        if (create.declaringClass != application) return
        // With no grid selected, only check for a pending native-grid restore
        // once at startup. Do not intercept focus, binding or icon sizing.
        module.launcherHook(create).setId("honorduox-workspace-state").intercept { chain ->
            val app = chain.thisObject as? Context
            if (app != null && preferences.launcherEnabled()) runCatching {
                LauncherRotation.initialize(app)
                val local = app.getSharedPreferences(STATE, Context.MODE_PRIVATE)
                if (LauncherGridSettings.read(preferences).workspace != null || local.contains(STOCK_GRID)) {
                    installGrid(module, loader, preferences, local)
                }
            }.onFailure { Log.w(TAG, "Keeping the native desktop", it) }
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
        val main = Handler(Looper.getMainLooper())

        if (sizeKey.returnType != String::class.java) return
        module.launcherHook(sizeKey).setId("honorduox-workspace-icon-size").intercept { chain ->
            val key = chain.proceed()
            if (key !is String || !preferences.launcherEnabled()) return@intercept key
            val stock = state.getString(STOCK_GRID, null)
            val requested = LauncherGridSettings.read(preferences).workspace
            iconSizeKey(key, stock, requested)
        }

        fun apply(activity: Activity) {
            if (activity.javaClass.name != NORMAL_HOME || !activity.hasWindowFocus()) return
            if (!preferences.launcherEnabled() || !LauncherRotation.ready(activity.window.decorView) || activity.isInMultiWindowMode) return
            if (isLoading.invoke(activity) == true) return
            val local = state
            val requested = LauncherGridSettings.read(preferences).workspace
            if (requested == null && !local.contains(STOCK_GRID)) return
            val switcher = managerInstance.invoke(null) ?: return
            if (isSwitching.invoke(switcher) == true) return
            val workspace = getWorkspace.invoke(activity) ?: return
            val metrics = calculatorInstance.invoke(null, activity) ?: return
            val current = LauncherGrid(numColumns.invoke(metrics) as Int, numRows.invoke(metrics) as Int)
            val storedStock = local.getString(STOCK_GRID, null)
            val selected = requested?.storedValue() ?: storedStock ?: return
            val nativeOptions = (getNativeLayouts.invoke(null) as? String)?.split(',')?.map(String::trim) ?: return
            if (!nativeOptions.containsAll(nativeLayouts) || current.storedValue() !in nativeOptions) return
            val stock = storedStock ?: current.storedValue()
            if (stock !in nativeLayouts) return
            if (selected == current.storedValue()) {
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
            val provider = getProvider.invoke(app) ?: return
            val helper = getDatabase.invoke(provider) as? SQLiteOpenHelper ?: return
            val (targetColumns, targetRows) = selected.split('x').map(String::toInt)
            val sourceName = nativeTableName.invoke(provider, 1, current.columns, current.rows) as String
            val targetName = nativeTableName.invoke(provider, 1, targetColumns, targetRows) as String
            val ready = prepareGridTable(
                helper.writableDatabase, sourceName, targetName, LauncherGrid(targetColumns, targetRows),
            ) { database, table -> createGridTable.invoke(helper, database, table) }
            if (!ready) {
                lastAttempt = attempt
                Log.w(TAG, "Workspace grid $selected cannot contain the existing layout")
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
                Log.w(TAG, "Leaving layout selection to launcher", failure)
                return
            }
            Log.i(TAG, "Workspace grid $current -> $selected at ${configuration.smallestScreenWidthDp} dp")
        }

        fun schedule(target: Any?) {
            val activity = target as? Activity ?: return
            if (activity.javaClass.name != NORMAL_HOME || !preferences.launcherEnabled()) return
            if (LauncherGridSettings.read(preferences).workspace == null && !state.contains(STOCK_GRID)) return
            main.post {
                if (activity.isDestroyed || activity.isFinishing) return@post
                LauncherRotation.whenSettled(activity.window.decorView) {
                    if (!activity.isDestroyed && !activity.isFinishing) {
                        runCatching { apply(activity) }.onFailure { Log.w(TAG, "Workspace grid update failed", it) }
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
            if (chain.getArg(0) == false) schedule(chain.thisObject)
            result
        }
        Log.i(TAG, "Workspace grid available")
    }

    internal fun iconSizeKey(key: String, stock: String?, requested: LauncherGrid?): String {
        if (stock == null || stock !in nativeLayouts || requested == null) return key
        val grid = requested.storedValue()
        if (grid in nativeLayouts || !key.startsWith("phone_")) return key
        val current = key.removePrefix("phone_").removeSuffix("_hidden_title")
        if (!current.equals(grid, ignoreCase = true)) return key
        return "phone_" + stock.uppercase(Locale.ROOT) + if (key.endsWith("_hidden_title")) "_hidden_title" else ""
    }

    internal fun canRestoreOptions(current: List<String>, saved: String): Boolean {
        val previous = saved.split(',').map(String::trim)
        return previous.containsAll(nativeLayouts) && current.take(previous.size) == previous &&
            current.drop(previous.size).all { it.matches(Regex("[4-6]x[6-8]")) }
    }
}

private val handsetFavorites = Regex("favorites[4-6]x[6-8]")

internal fun prepareGridTable(
    database: SQLiteDatabase,
    source: String,
    target: String,
    grid: LauncherGrid,
    create: (SQLiteDatabase, String) -> Unit,
): Boolean {
    if (!handsetFavorites.matches(source) || target != "favorites"+grid.storedValue() || !handsetFavorites.matches(target)) return false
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
