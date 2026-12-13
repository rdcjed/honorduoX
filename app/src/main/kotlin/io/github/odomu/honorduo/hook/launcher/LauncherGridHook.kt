package io.github.odomu.honorduo.hook.launcher

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.graphics.RectF
import android.util.Log
import android.view.View
import android.widget.TextView
import io.github.libxposed.api.XposedModule
import io.github.odomu.honorduo.hook.core.Refl
import io.github.odomu.honorduo.model.LauncherGrid
import io.github.odomu.honorduo.model.FolderGridSizing
import io.github.odomu.honorduo.model.LauncherGridSettings
import io.github.odomu.honorduo.model.Prefs
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.WeakHashMap

internal object LauncherGridHook {
    private const val TAG = "HonorDuoXLauncher"

    fun install(module: XposedModule, loader: ClassLoader) {
        if (Application.getProcessName() != LauncherGridSettings.PACKAGE) return
        val preferences = module.getRemotePreferences(Prefs.NAME)
        if (!preferences.launcherEnabled()) return
        runCatching { DockHook.install(module, loader, preferences) }
            .onFailure { Log.w(TAG, "Dock styling unavailable", it) }
        runCatching { WorkspaceGridHook.install(module, loader, preferences) }
            .onFailure { Log.w(TAG, "Workspace grid unavailable", it) }
        if (LauncherGridSettings.read(preferences).folder == null) return
        runCatching { installFolders(module, loader, preferences) }
            .onFailure { Log.w(TAG, "Using native folders", it) }
    }

    private fun installFolders(module: XposedModule, loader: ClassLoader, preferences: SharedPreferences) {
        val pkg = LauncherGridSettings.PACKAGE
        val folder = Refl.cls("$pkg.Folder", loader) ?: error("Folder grid missing folder")
        val folderInfo = Refl.cls("$pkg.FolderInfo", loader) ?: error("Folder grid missing folderInfo")
        val itemInfo = Refl.cls("$pkg.ItemInfo", loader) ?: error("Folder grid missing itemInfo")
        val cell = Refl.cls("$pkg.CellLayout", loader) ?: error("Folder grid missing cell")
        val bind = Refl.method(folder, "bind", folderInfo) ?: error("Folder grid missing bind")
        val limits = FolderLimits.resolve(folder) ?: error("Folder grid missing limits")
        val geometry = FolderGeometry.resolve(folder, cell) ?: error("Folder grid missing geometry")
        val items = Refl.method(folderInfo, "getShortcutInfoList") ?: error("Folder grid missing items")
        val inDrawer = Refl.method(itemInfo, "isInAllApps") ?: error("Folder grid missing inDrawer")
        val originalLimits = WeakHashMap<Any, IntArray>()
        var report: String? = null

        module.launcherHook(bind).setId("honorduox-folder-grid").intercept { chain ->
            val target = chain.thisObject
            val info = chain.getArg(0)
            if (target != null && target.javaClass == folder && info != null) {
                runCatching {
                    originalLimits.remove(target)?.let { limits.write(target, it) }
                    val grid = LauncherGridSettings.read(preferences).folder
                    if (grid != null && preferences.launcherEnabled() && target is View &&
                        LauncherRotation.ready(target) && inDrawer.invoke(info) != true) {
                        val count = (items.invoke(info) as? List<*>)?.size
                        val old = limits.read(target)
                        val fits = geometry.fits(target, grid)
                        val maxPage = limits.maxPages.getInt(target)
                        val hasCapacity = count != null && maxPage > 0 &&
                            count.toLong() <= grid.columns.toLong() * grid.rows * maxPage
                        if (fits && hasCapacity && old.all { it > 0 }) {
                            originalLimits[target] = old
                            limits.write(target, intArrayOf(grid.columns, grid.rows, grid.columns * grid.rows))
                        }
                        val detail = "${grid.storedValue()} fits=$fits capacity=$hasCapacity"
                        if (detail != report) {
                            report = detail
                            Log.i(TAG, "Folder grid $detail")
                        }
                    }
                }.onFailure {
                    originalLimits.remove(target)?.let { original -> runCatching { limits.write(target, original) } }
                    Log.w(TAG, "Using the system folder grid", it)
                }
            }
            chain.proceed()
        }
        installFolderCellSize(module, loader, preferences)
        installFolderIcons(module, loader, preferences, folder, calculator = checkNotNull(Refl.cls("$pkg.dynamiccells.CellNumCalculator", loader)))
        Log.i(TAG, "Folder grid available")
    }

    private fun installFolderCellSize(
        module: XposedModule,
        loader: ClassLoader,
        preferences: SharedPreferences,
    ) {
        val pkg = LauncherGridSettings.PACKAGE
        val calculator = checkNotNull(Refl.cls("$pkg.dynamiccells.CellNumCalculator", loader))
        val application = checkNotNull(Refl.cls("$pkg.LauncherApplication", loader))
        val active = checkNotNull(Refl.method(application, "getActiveInstance"))
        val names = listOf("getFolderCellWidth", "getFolderCellHeight", "getNewCellLayoutHeight")
        val methods = names.map { name -> checkNotNull(Refl.method(calculator, name)) }
        if (methods.any { it.returnType != Int::class.javaPrimitiveType && it.returnType != Float::class.javaPrimitiveType }) return
        for (method in methods) {
            val name = method.name
            module.launcherHook(method).setId("honorduox-folder-$name").intercept { chain ->
                val original = chain.proceed()
                if (original !is Number || !preferences.launcherEnabled()) return@intercept original
                val grid = LauncherGridSettings.read(preferences).folder
                val context = runCatching { active.invoke(null) as? Context }.getOrNull()
                val target = chain.thisObject
                val size = if (grid != null && context != null && context.resources.isPhonePortrait() && target != null) {
                    val metrics = context.resources.displayMetrics
                    val horizontal = name == "getFolderCellWidth"
                    val available = if (horizontal) metrics.widthPixels * 0.88f / grid.columns
                        else metrics.heightPixels * 0.70f / grid.rows
                    FolderGridSizing.cellSize(original.toFloat(), available)
                } else return@intercept original
                if (method.returnType == Int::class.javaPrimitiveType) size.toInt() else size
            }
        }
    }


    private fun installFolderIcons(
        module: XposedModule,
        loader: ClassLoader,
        preferences: SharedPreferences,
        folder: Class<*>,
        calculator: Class<*>,
    ) {
        val pkg = LauncherGridSettings.PACKAGE
        val bubble = checkNotNull(Refl.cls("$pkg.BubbleTextView", loader))
        val apply = checkNotNull(Refl.method(calculator, "setFolderAppIconSize", View::class.java, bubble))
        val requestedSize = checkNotNull(Refl.method(calculator, "getIconSize", Boolean::class.javaPrimitiveType!!))
        val cellWidth = checkNotNull(Refl.method(calculator, "getFolderCellWidth"))
        val cellHeight = checkNotNull(Refl.method(calculator, "getFolderCellHeight"))
        val expandedHeight = checkNotNull(Refl.method(calculator, "getNewCellLayoutHeight"))
        val resize = checkNotNull(Refl.method(bubble, "requestIconSizeChange", Int::class.javaPrimitiveType!!))

        module.launcherHook(apply).setId("honorduox-folder-icon-fit").intercept { chain ->
            val result = chain.proceed()
            val owner = chain.getArg(0) as? View
            val icon = chain.getArg(1) as? TextView
            val metrics = chain.thisObject
            if (owner?.javaClass == folder && icon != null && metrics != null &&
                preferences.launcherEnabled() && LauncherRotation.ready(icon) &&
                LauncherGridSettings.read(preferences).folder != null
            ) {
                runCatching {
                    val width = (cellWidth.invoke(metrics) as Number).toInt()
                    val regularHeight = (cellHeight.invoke(metrics) as Number).toInt()
                    val expanded = (expandedHeight.invoke(metrics) as Number).toInt()
                    val height = if (expanded > 0) minOf(regularHeight, expanded) else regularHeight
                    val titleLines = if (icon.visibility == View.GONE || icon.textSize <= 0f) 0
                        else icon.maxLines.coerceIn(1, 2)
                    val titleHeight = kotlin.math.ceil(icon.paint.fontSpacing * titleLines).toInt()
                    val requested = (requestedSize.invoke(metrics, true) as Number).toInt()
                    val horizontal = FolderGridSizing.spacing(
                        requested, width, icon.paddingLeft + icon.paddingRight,
                    )
                    val gap = FolderGridSizing.spacing(
                        requested, height - titleHeight, icon.compoundDrawablePadding,
                    )
                    val vertical = FolderGridSizing.spacing(
                        requested, height - titleHeight - gap, icon.paddingTop + icon.paddingBottom,
                    )
                    val left = minOf(icon.paddingLeft.coerceAtLeast(0), horizontal / 2)
                    val bottom = minOf(icon.paddingBottom.coerceAtLeast(0), vertical)
                    icon.setPadding(left, vertical - bottom, horizontal - left, bottom)
                    icon.compoundDrawablePadding = gap
                    val size = FolderGridSizing.iconSize(
                        requested = requested,
                        cellWidth = width,
                        cellHeight = height,
                        horizontalPadding = icon.paddingLeft + icon.paddingRight,
                        verticalPadding = icon.paddingTop + icon.paddingBottom,
                        titleHeight = titleHeight,
                        titleGap = icon.compoundDrawablePadding,
                    )
                    resize.invoke(icon, size)
                }.onFailure { Log.w(TAG, "Folder icon sizing failed", it) }
            }
            result
        }
        installFolderAnimation(module, loader, preferences, folder, calculator, bubble)
    }


    private fun installFolderAnimation(
        module: XposedModule,
        loader: ClassLoader,
        preferences: SharedPreferences,
        folder: Class<*>,
        calculator: Class<*>,
        bubble: Class<*>,
    ) {
        val pkg = LauncherGridSettings.PACKAGE
        val animation = checkNotNull(Refl.cls("$pkg.cardstyle.cardfolder.anim.CellAnimItem", loader))
        val parameter = checkNotNull(Refl.field(animation, "mItemAnimParam"))
        val target = checkNotNull(Refl.method(parameter.type, "getTargetView"))
        val folderIcon = checkNotNull(Refl.method(parameter.type, "getFolderIcon"))
        val expandedFolder = checkNotNull(Refl.method(folderIcon.returnType, "getFolder"))
        val rectangle = checkNotNull(Refl.method(animation, "calculatorIconRectInOpenFolder", Boolean::class.javaPrimitiveType!!))
        val getCalculator = checkNotNull(Refl.method(calculator, "getInstance", Context::class.java))
        val nativeTop = checkNotNull(Refl.method(calculator, "getFolderAppIconPaddingTop", View::class.java))
        val actualSize = checkNotNull(Refl.method(bubble, "getIconSize"))

        if (rectangle.returnType != RectF::class.java) return
        module.launcherHook(rectangle).setId("honorduox-folder-animation-fit").intercept { chain ->
            val result = chain.proceed()
            if (result is RectF && preferences.launcherEnabled() && LauncherGridSettings.read(preferences).folder != null) {
                runCatching {
                    val params = parameter.get(chain.thisObject) ?: return@runCatching
                    val icon = target.invoke(params) as? View ?: return@runCatching
                    if (!bubble.isInstance(icon) || !LauncherRotation.ready(icon)) return@runCatching
                    val iconOwner = folderIcon.invoke(params) ?: return@runCatching
                    val owner = expandedFolder.invoke(iconOwner) as? View ?: return@runCatching
                    if (owner.javaClass != folder) return@runCatching
                    val metrics = getCalculator.invoke(null, owner.context) ?: return@runCatching
                    val scale = if (chain.getArg(0) == true) 1f else owner.scaleX
                    val size = (actualSize.invoke(icon) as Number).toFloat() * scale
                    if (size <= 0f || result.isEmpty) return@runCatching
                    val center = result.centerX()
                    val top = result.top + (icon.paddingTop - (nativeTop.invoke(metrics, owner) as Int)) * scale
                    result.set(center - size / 2f, top, center + size / 2f, top + size)
                }.onFailure { Log.w(TAG, "Folder animation alignment failed", it) }
            }
            result
        }
    }

    private class FolderLimits(
        private val columns: Field,
        private val rows: Field,
        private val pageCapacity: Field,
        val maxPages: Field,
    ) {
        fun read(folder: Any) = intArrayOf(columns.getInt(folder), rows.getInt(folder), pageCapacity.getInt(folder))

        fun write(folder: Any, values: IntArray) {
            columns.setInt(folder, values[0])
            rows.setInt(folder, values[1])
            pageCapacity.setInt(folder, values[2])
        }

        companion object {
            fun resolve(folder: Class<*>): FolderLimits? {
                fun field(name: String) = Refl.field(folder, name)?.takeIf { it.type == Int::class.javaPrimitiveType }
                return FolderLimits(
                    field("mMaxCountX") ?: return null,
                    field("mMaxCountY") ?: return null,
                    field("mPerPageMaxNum") ?: return null,
                    field("mMaxPage") ?: return null,
                )
            }
        }
    }

    private class FolderGeometry(
        private val windowSize: Method,
        private val currentPage: Method,
        private val folderWidth: Method,
        private val folderHeight: Method,
        private val cellWidth: Method,
        private val cellHeight: Method,
        private val desiredWidth: Method,
        private val desiredHeight: Method,
        private val widthGap: Method,
        private val heightGap: Method,
    ) {
        fun fits(folder: Any, grid: LauncherGrid): Boolean {
            val page = currentPage.invoke(folder) as? View ?: return false
            val size = windowSize.invoke(folder) as? IntArray ?: return false
            val widthOverhead = folderWidth.int(folder) - desiredWidth.int(page) + page.paddingLeft + page.paddingRight
            val heightOverhead = folderHeight.int(folder) - desiredHeight.int(page) + page.paddingTop + page.paddingBottom
            return grid.fits(
                availableWidth = size[0] - widthOverhead.coerceAtLeast(0),
                availableHeight = size[1] - heightOverhead.coerceAtLeast(0),
                cellWidth = cellWidth.int(page),
                cellHeight = cellHeight.int(page),
                columnGap = widthGap.int(page).coerceAtLeast(0),
                rowGap = heightGap.int(page).coerceAtLeast(0),
            )
        }

        private fun Method.int(target: Any) = invoke(target) as Int

        companion object {
            fun resolve(folder: Class<*>, cell: Class<*>): FolderGeometry? {
                return FolderGeometry(
                    Refl.method(folder, "getWindowWidthHeight") ?: return null,
                    Refl.method(folder, "getCurrentEditContent") ?: return null,
                    Refl.method(folder, "getFolderWidth") ?: return null,
                    Refl.method(folder, "getFolderHeight") ?: return null,
                    Refl.method(cell, "getCellWidth") ?: return null,
                    Refl.method(cell, "getCellHeight") ?: return null,
                    Refl.method(cell, "getDesiredWidth") ?: return null,
                    Refl.method(cell, "getDesiredHeight") ?: return null,
                    Refl.method(cell, "getWidthGap") ?: return null,
                    Refl.method(cell, "getHeightGap") ?: return null,
                )
            }
        }
    }
}
