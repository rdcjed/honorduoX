package io.github.odomu.honorduo.hook.launcher

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.graphics.RectF
import android.util.DisplayMetrics
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import io.github.libxposed.api.XposedModule
import io.github.odomu.honorduo.hook.core.Refl
import io.github.odomu.honorduo.hook.core.SurfaceStyle
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.DecorSettings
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
        LauncherGridLog.start(preferences)
        if (!preferences.launcherEnabled()) {
            LauncherGridLog.write(module, Log.WARN, "桌面已加载，模块总开关关闭，跳过桌面设置")
            return
        }
        val grids = LauncherGridSettings.read(preferences)
        LauncherGridLog.write(module, Log.INFO, "桌面启动，桌面网格=${grids.workspace?.storedValue() ?: "系统"}，文件夹网格=${grids.folder?.storedValue() ?: "系统"}")
        runCatching { DockHook.install(module, loader, preferences) }
            .onFailure { Log.w(TAG, "Dock styling unavailable", it) }
        runCatching { WorkspaceGridHook.install(module, loader, preferences) }
            .onFailure { LauncherGridLog.write(module, Log.WARN, "桌面网格初始化失败", it) }
        val style = DecorSettings.read(preferences.getString(DecorSettings.KEY, null))
        if (style.on(Decor.FolderSurface)) runCatching {
            installFolderSurface(module, loader, preferences, style)
        }.onFailure { Log.w(TAG, "Folder surface unavailable", it) }
        val scale = style[Decor.FolderIcons]
        if (scale != 100) runCatching {
            CardFolderPreview.installScale(module, loader, preferences, scale)
        }.onFailure { Log.w(TAG, "Card folder icon size unavailable", it) }
        if (grids.folder == null && scale == 100) return
        if (scale != 100) runCatching { installBoundFolderIcons(module, loader, preferences, scale) }
            .onFailure { Log.w(TAG, "Folder layout sizing unavailable", it) }
        runCatching {
            val pkg = LauncherGridSettings.PACKAGE
            installFolderIcons(module, loader, preferences, checkNotNull(Refl.cls("$pkg.Folder", loader)),
                checkNotNull(Refl.cls("$pkg.dynamiccells.CellNumCalculator", loader)), scale)
        }.onFailure { Log.w(TAG, "Open folder icon size unavailable", it) }
        if (grids.folder == null) return
        runCatching { installFolders(module, loader, preferences) }
            .onFailure { LauncherGridLog.write(module, Log.WARN, "文件夹网格初始化失败", it) }
    }

    private fun installFolderSurface(module: XposedModule, loader: ClassLoader, prefs: SharedPreferences, d: DecorSettings) {
        val pkg = LauncherGridSettings.PACKAGE
        val folder = checkNotNull(Refl.cls("$pkg.FolderIcon", loader))
        val preview = checkNotNull(Refl.method(folder, "getPreviewBackground"))
        val blurRadius = Refl.field(preview.returnType, "mResRadius")?.takeIf { it.type == Float::class.javaPrimitiveType }
        for (name in listOf("onLayout", "updatePreviewBackground", "onAttachedToWindow")) {
            val method = Refl.methodNamed(folder, name, if (name == "onLayout") 5 else 0)
                ?.takeIf { it.declaringClass == folder } ?: continue
            module.launcherHook(method).setId("honorduox-folder-surface-$name").intercept { chain ->
                val result = chain.proceed()
                runCatching {
                    val owner = chain.thisObject as? View ?: return@runCatching
                    if (owner.javaClass != folder && owner.javaClass.name != "$pkg.cardstyle.cardfolder.CardFolderIcon") return@runCatching
                    val bg = preview.invoke(owner) as? android.widget.ImageView ?: return@runCatching
                    SurfaceStyle.update(bg, prefs.launcherEnabled(), d[Decor.FolderRadius], d[Decor.FolderTransparency], blurRadius)
                }
                result
            }
        }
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
        val reported = mutableSetOf<String>()
        fun report(reason: String) {
            if (!LauncherGridLog.recording()) return
            // Measurements change with density, labels and rotation. Bound the
            // distinct diagnostic messages retained by a long-lived launcher.
            if (reported.size >= 32 && reason !in reported) reported.clear()
            if (reported.add(reason)) LauncherGridLog.write(module, Log.INFO, "文件夹网格：$reason")
        }

        module.launcherHook(bind).setId("honorduox-folder-grid").intercept { chain ->
            val target = chain.thisObject
            val info = chain.getArg(0)
            if (target != null && target.javaClass == folder && info != null) {
                runCatching {
                    originalLimits.remove(target)?.let { limits.write(target, it) }
                    val grid = LauncherGridSettings.readFolder(preferences)
                    if (grid != null && preferences.launcherEnabled() && target is View && inDrawer.invoke(info) != true) {
                        if (!LauncherRotation.ready(target)) {
                            report("竖屏窗口未就绪")
                            return@runCatching
                        }
                        val count = (items.invoke(info) as? List<*>)?.size
                        val old = limits.read(target)
                        val maxPage = limits.maxPages.getInt(target)
                        val hasCapacity = count != null && maxPage > 0 &&
                            count.toLong() <= grid.columns.toLong() * grid.rows * maxPage
                        when {
                            !hasCapacity -> report("容量不足，沿用系统布局")
                            old.any { it <= 0 } -> report("原始行列数据未就绪")
                            geometry.fit(target, grid, ::report) -> {
                                originalLimits[target] = old
                                limits.write(target, intArrayOf(grid.columns, grid.rows, grid.columns * grid.rows))
                                report("已设置 ${grid.storedValue()}")
                            }
                        }
                    }
                }.onFailure {
                    originalLimits.remove(target)?.let { original -> runCatching { limits.write(target, original) } }
                    report("使用系统布局，${it.javaClass.simpleName}")
                }
            }
            chain.proceed()
        }
        installFolderCellSize(module, loader, preferences, geometry)
        LauncherGridLog.write(module, Log.INFO, "文件夹网格已加载")
    }

    private fun installFolderCellSize(
        module: XposedModule,
        loader: ClassLoader,
        preferences: SharedPreferences,
        geometry: FolderGeometry,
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
                val grid = LauncherGridSettings.readFolder(preferences)
                val context = runCatching { active.invoke(null) as? Context }.getOrNull()
                val target = chain.thisObject
                val size = if (grid != null && context != null && context.resources.isPhonePortrait() && target != null) {
                    val metrics = context.resources.displayMetrics
                    val horizontal = name == "getFolderCellWidth"
                    val available = if (horizontal) metrics.widthPixels * 0.88f / grid.columns
                        else metrics.heightPixels * 0.70f / grid.rows
                    val measured = geometry.cellLimit(metrics, grid, horizontal)
                    FolderGridSizing.cellSize(original.toFloat(), minOf(available, measured))
                } else return@intercept original
                if (method.returnType == Int::class.javaPrimitiveType) size.toInt() else size
            }
        }
    }


    // MagicOS may bind the final drawable after setFolderAppIconSize. Reconcile
    // only the expanded folder at layout/open, without changing cell coordinates.
    private fun installBoundFolderIcons(module: XposedModule, loader: ClassLoader, prefs: SharedPreferences, percent: Int) {
        val pkg = LauncherGridSettings.PACKAGE
        val folder = checkNotNull(Refl.cls("$pkg.Folder", loader))
        val bubble = checkNotNull(Refl.cls("$pkg.BubbleTextView", loader))
        val originals = WeakHashMap<TextView, FolderGridSizing.BoundIcon>()
        val current = checkNotNull(Refl.method(bubble, "getIconSize"))
        val resize = checkNotNull(Refl.method(bubble, "setIconSizeAndRefresh", Int::class.javaPrimitiveType!!))
        fun fit(node: View) {
            if (node is ViewGroup) {
                for (i in 0 until node.childCount) fit(node.getChildAt(i))
            } else if (node is TextView && bubble.isInstance(node) && node.width > 0 && node.height > 0) {
                val drawables = node.compoundDrawables
                val icon = drawables[1] ?: return
                val bound = icon.bounds.width()
                if (bound <= 0 || bound != icon.bounds.height()) return
                val lines = if (node.textSize > 0) node.lineCount.coerceIn(1, 2) else 0
                val limit = FolderGridSizing.iconSize(Int.MAX_VALUE, node.width, node.height,
                    node.paddingLeft + node.paddingRight, node.paddingTop + node.paddingBottom,
                    kotlin.math.ceil(node.paint.fontSpacing * lines).toInt(), node.compoundDrawablePadding)
                val state = originals.getOrPut(node) { FolderGridSizing.BoundIcon() }
                val size = state.resolve(bound, percent, limit)
                if (size > 1 && size != bound) {
                    if (current.invoke(node) != size) resize.invoke(node, size)
                    if (icon.bounds.width() != size) {
                        icon.setBounds(0, 0, size, size)
                        node.setCompoundDrawables(drawables[0], icon, drawables[2], drawables[3])
                    }
                }
            }
        }
        fun reconcile(owner: ViewGroup) {
            if (!LauncherRotation.ready(owner) || !prefs.launcherEnabled()) return
            runCatching { fit(owner) }.onFailure { Log.w(TAG, "Folder drawable sizing failed", it) }
        }
        for (name in listOf("onLayout", "onOpenFolderAnimationEnd")) {
            val method = Refl.methodNamed(folder, name, if (name == "onLayout") 5 else 0)
                ?.takeIf { it.declaringClass == folder } ?: continue
            module.launcherHook(method).setId("honorduox-folder-bound-$name").intercept { chain ->
                val result = chain.proceed()
                runCatching {
                    val owner = chain.thisObject as? ViewGroup ?: return@runCatching
                    if (owner.javaClass != folder) return@runCatching
                    if (name == "onLayout") reconcile(owner)
                    else owner.post { if (owner.isAttachedToWindow) reconcile(owner) }
                }.onFailure { Log.w(TAG, "Folder layout sizing failed", it) }
                result
            }
        }
    }

    private fun installFolderIcons(
        module: XposedModule,
        loader: ClassLoader,
        preferences: SharedPreferences,
        folder: Class<*>,
        calculator: Class<*>,
        scale: Int,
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
                LauncherGridSettings.readFolder(preferences) != null
            ) {
                runCatching {
                    val width = (cellWidth.invoke(metrics) as Number).toInt()
                    val regularHeight = (cellHeight.invoke(metrics) as Number).toInt()
                    val expanded = (expandedHeight.invoke(metrics) as Number).toInt()
                    val height = if (expanded > 0) minOf(regularHeight, expanded) else regularHeight
                    val titleLines = if (icon.visibility == View.GONE || icon.textSize <= 0f) 0
                        else icon.maxLines.coerceIn(1, 2)
                    val titleHeight = kotlin.math.ceil(icon.paint.fontSpacing * titleLines).toInt()
                    val native = (requestedSize.invoke(metrics, true) as Number).toInt()
                    if (width <= 0 || height <= titleHeight || native <= 0) return@runCatching
                    val requested = native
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
        installFolderAnimation(module, loader, preferences, folder, calculator, bubble, scale != 100)
    }


    private fun installFolderAnimation(
        module: XposedModule,
        loader: ClassLoader,
        preferences: SharedPreferences,
        folder: Class<*>,
        calculator: Class<*>,
        bubble: Class<*>,
        customSize: Boolean,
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
            if (result is RectF && preferences.launcherEnabled() && (customSize || LauncherGridSettings.readFolder(preferences) != null)) {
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
        private val updateCellSize: Method?,
    ) {
        // The launcher asks the same calculator for subsequent pages, icon
        // sizing and the open animation. Keep them on the measured cell budget.
        private data class Budget(
            val grid: LauncherGrid, val width: Int, val height: Int, val dpi: Int,
            val cellWidth: Int, val cellHeight: Int,
        )

        private var budget: Budget? = null

        fun cellLimit(metrics: DisplayMetrics, grid: LauncherGrid, horizontal: Boolean): Float {
            val cap = budget ?: return Float.POSITIVE_INFINITY
            if (cap.grid != grid || cap.width != metrics.widthPixels || cap.height != metrics.heightPixels ||
                cap.dpi != metrics.densityDpi
            ) return Float.POSITIVE_INFINITY
            return (if (horizontal) cap.cellWidth else cap.cellHeight).toFloat()
        }

        fun fit(folder: View, grid: LauncherGrid, report: (String) -> Unit): Boolean {
            val page = currentPage.invoke(folder) as? View
            val size = windowSize.invoke(folder) as? IntArray
            if (page == null || size == null || size.size < 2 || size[0] <= 0 || size[1] <= 0) {
                report("文件夹页面或窗口未就绪，沿用系统布局")
                return false
            }
            val widthOverhead = folderWidth.int(folder) - desiredWidth.int(page) + page.paddingLeft + page.paddingRight
            val heightOverhead = folderHeight.int(folder) - desiredHeight.int(page) + page.paddingTop + page.paddingBottom
            val width = size[0] - widthOverhead.coerceAtLeast(0)
            val height = size[1] - heightOverhead.coerceAtLeast(0)
            val gapX = widthGap.int(page).coerceAtLeast(0)
            val gapY = heightGap.int(page).coerceAtLeast(0)
            val beforeX = cellWidth.int(page)
            val beforeY = cellHeight.int(page)
            if (grid.fits(width, height, beforeX, beforeY, gapX, gapY)) return true

            val maxX = FolderGridSizing.cellLimit(width, grid.columns, gapX)
            val maxY = FolderGridSizing.cellLimit(height, grid.rows, gapY)
            val metrics = folder.resources.displayMetrics
            val detail = "可用 ${width}×$height，原格 ${beforeX}×$beforeY，间距 $gapX/$gapY，上限 ${maxX}×$maxY"
            if (maxX < 40 * metrics.density || maxY < 56 * metrics.density) {
                report("可用空间不足，$detail，沿用系统布局")
                return false
            }
            val refresh = updateCellSize ?: run {
                report("桌面不支持刷新单格尺寸，$detail")
                return false
            }
            val previous = budget
            budget = Budget(grid, metrics.widthPixels, metrics.heightPixels, metrics.densityDpi, maxX, maxY)
            var fits = false
            try {
                // Refresh the existing page AND its shortcut container before
                // bind assigns item coordinates. Never rebind a populated folder.
                refresh.invoke(page)
                val x = cellWidth.int(page)
                val y = cellHeight.int(page)
                fits = grid.fits(width, height, x, y, gapX, gapY)
                val outcome = when {
                    fits -> "已自适应"
                    x <= 0 || y <= 0 -> "单格尺寸未就绪，沿用系统布局"
                    else -> "调整后空间仍不足，沿用系统布局"
                }
                report("$outcome，$detail，实际 ${x}×$y")
                return fits
            } finally {
                if (!fits) {
                    budget = previous
                    runCatching { refresh.invoke(page) }
                }
            }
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
                    Refl.method(cell, "updateCellSize"),
                )
            }
        }
    }
}
