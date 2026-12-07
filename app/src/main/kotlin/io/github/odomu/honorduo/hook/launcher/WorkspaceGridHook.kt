package io.github.odomu.honorduo.hook.launcher

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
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

        val appCreate = application.method("onCreate")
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
        var state: SharedPreferences? = null
        var lastAttempt: Pair<LauncherGrid?, Int>? = null
        val main = Handler(Looper.getMainLooper())

        module.hook(appCreate).setId("honorduox-workspace-state").intercept { chain ->
            val app = chain.thisObject as Context
            state = app.getSharedPreferences(STATE, Context.MODE_PRIVATE)
            chain.proceed()
        }

        module.hook(sizeKey).setId("honorduox-workspace-icon-size").intercept { chain ->
            val key = chain.proceed() as? String
            val stock = state?.getString(STOCK_GRID, null)
            val nativeKey = stock?.uppercase(Locale.ROOT)?.let { "phone_$it" }
            val activeKey = key?.removeSuffix("_hidden_title")
            val shouldUseStock = nativeKey != null && activeKey?.startsWith("phone_") == true &&
                activeKey.removePrefix("phone_").lowercase(Locale.ROOT) !in nativeLayouts
            if (shouldUseStock) {
                nativeKey + if (key.endsWith("_hidden_title")) "_hidden_title" else ""
            } else key
        }

        fun apply(activity: Activity) {
            if (activity.javaClass.name != NORMAL_HOME || !activity.hasWindowFocus()) return
            if (activity.resources.configuration.orientation != Configuration.ORIENTATION_PORTRAIT) return
            if (isLoading.invoke(activity) == true) return
            val local = state ?: activity.getSharedPreferences(STATE, Context.MODE_PRIVATE).also { state = it }
            val requested = LauncherGridSettings.read(preferences).workspace
            if (requested == null && !local.contains(STOCK_GRID)) return
            val switcher = managerInstance.invoke(null) ?: return
            if (isSwitching.invoke(switcher) == true) return
            val workspace = getWorkspace.invoke(activity) ?: return
            val metrics = calculatorInstance.invoke(null, activity) ?: return
            val current = LauncherGrid(numColumns.invoke(metrics) as Int, numRows.invoke(metrics) as Int)
            val storedStock = local.getString(STOCK_GRID, null)
            val selected = requested?.storedValue() ?: storedStock ?: return
            if (selected == current.storedValue()) {
                if (requested == null) {
                    local.getString(STOCK_OPTIONS, null)?.let { originalOptions ->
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
            val nativeOptions = (getNativeLayouts.invoke(null) as String).split(',').map(String::trim)
            val currentIndex = nativeOptions.indexOf(current.storedValue())
            if (currentIndex < 0) return
            val stock = storedStock ?: current.storedValue()
            if (stock !in nativeLayouts || !nativeOptions.containsAll(nativeLayouts)) return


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
            if (options != nativeOptions) {
                setNativeLayouts.invoke(null, options.joinToString(","))
                reloadChoices.invoke(metrics, true)
            }
            // The native transfer places existing items into the selected grid.
            // Skip preview-only compaction after the normal loader finishes.
            savePreviousIndex.invoke(panelInstance.invoke(null), target, false)
            setSwitching.invoke(activity, true)
            switchGrid.invoke(switcher, workspace, target, false, false, true)
            Log.i(TAG, "Workspace grid $current -> $selected at ${configuration.smallestScreenWidthDp} dp")
        }

        fun schedule(target: Any?) {
            val activity = target as? Activity ?: return
            if (activity.javaClass.name != NORMAL_HOME) return
            main.post {
                if (!activity.isDestroyed && !activity.isFinishing) {
                    runCatching { apply(activity) }.onFailure { Log.w(TAG, "Workspace grid update failed", it) }
                }
            }
        }

        module.hook(focusChanged).setId("honorduox-workspace-focus").intercept { chain ->
            val result = chain.proceed()
            if (chain.getArg(0) == true) schedule(chain.thisObject)
            result
        }
        module.hook(workspaceLoading).setId("honorduox-workspace-bound").intercept { chain ->
            val result = chain.proceed()
            if (chain.getArg(0) == false) schedule(chain.thisObject)
            result
        }
        Log.i(TAG, "Workspace grid available")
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
