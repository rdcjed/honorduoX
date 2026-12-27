package io.github.odomu.honorduo.hook.launcher

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Point
import android.util.Log
import io.github.libxposed.api.XposedModule
import io.github.odomu.honorduo.hook.core.Refl
import io.github.odomu.honorduo.model.LauncherGrid
import io.github.odomu.honorduo.model.LauncherGridSettings
import kotlin.math.roundToInt

/** Expanded folders on the home screen have a separate calculator from open folders. */
internal object CardFolderPreview {
    /** Scale the two native icon measurements together, before the launcher calculates gaps. */
    fun installScale(module: XposedModule, loader: ClassLoader, prefs: SharedPreferences, percent: Int) {
        val cls = checkNotNull(Refl.cls("${LauncherGridSettings.PACKAGE}.cardstyle.cardfolder.CardFolderCalculator", loader))
        val fields = PreviewFields(cls)
        val method = checkNotNull(Refl.method(cls, "calculateNewIconSize", Context::class.java, Int::class.javaPrimitiveType!!))
        module.launcherHook(method).setId("honorduox-card-icon-scale").intercept { chain ->
            val result = chain.proceed()
            runCatching {
                val context = chain.getArg(0) as? Context ?: return@runCatching
                if (context.resources.isPhonePortrait() && prefs.launcherEnabled()) {
                    fields.scale(chain.thisObject ?: return@runCatching, percent)
                }
            }
            result
        }
    }

    fun install(module: XposedModule, loader: ClassLoader, prefs: SharedPreferences, app: Context, stockOptions: String?) {
        val pkg = LauncherGridSettings.PACKAGE
        val int = Int::class.javaPrimitiveType!!
        // Applying a new workspace restarts the launcher. The original presets
        // tell us which column counts already have native card sizing.
        val requested = LauncherGridSettings.readWorkspace(prefs)?.columns ?: return
        val customWidth = stockOptions?.split(',')?.none { it.substringBefore('x').toIntOrNull() == requested } ?: true
        if (customWidth) {
            LauncherGridLog.write(module, Log.INFO, "$requested 列卡片适配启动 ${io.github.odomu.honorduo.BuildConfig.VERSION_NAME}")
            runCatching { installWidth(module, loader, prefs, app, requested) }
                .onFailure { LauncherGridLog.write(module, Log.WARN, "$requested 列卡片宽度接口不可用", it) }
        }
        val cells = Refl.cls("$pkg.dynamiccells.CellNumCalculator", loader)
        val instance = checkNotNull(Refl.method(cells, "getInstance", Context::class.java))
        val columns = checkNotNull(Refl.method(cells, "getCellNumX"))
        fun activeColumns(context: Context): Int? {
            if (!context.resources.isPhonePortrait() || !prefs.launcherEnabled()) return null
            // During a switch both source and destination cards can be constructed.
            return requested.takeIf { columns.invoke(instance.invoke(null, context)) == it }
        }

        val prefix = "$pkg.cardstyle.cardfolder"
        runCatching {
            val utils = Refl.cls("$prefix.CardFolderUtils", loader)
            val rows = checkNotNull(Refl.method(utils, "getRowsAndColumns", Context::class.java, int, int, int))
            val phoneGrid = Refl.method(utils, "getRowsAndColumnsForCardFolder4Phone", Point::class.java, int, int, int)
            module.launcherHook(rows).setId("honorduox-card-wide").intercept { chain ->
                val result = chain.proceed()
                if (result is Point && (result.x <= 0 || result.y <= 0) && chain.getArg(3) == -1) {
                    runCatching preview@{
                        val count = activeColumns(chain.getArg(0) as Context) ?: return@preview
                        val spanX = chain.getArg(1) as Int
                        val spanY = chain.getArg(2) as Int
                        val fallback = wideGrid(count, spanX, spanY) ?: return@preview
                        // Ask this launcher how it would lay out the original full-width strip.
                        runCatching { phoneGrid?.invoke(null, result, spanX, spanY, spanX) }
                        if (result.x <= 0 || result.y <= 0) result.set(fallback.columns, fallback.rows)
                    }
                }
                result
            }
        }.onFailure { LauncherGridLog.write(module, Log.WARN, "长条文件夹预览接口不可用", it) }

        val calculator = checkNotNull(Refl.cls("$prefix.CardFolderCalculator", loader))
        val size = checkNotNull(Refl.method(calculator, "calculateNewIconSize", Context::class.java, int))
        val fields = PreviewFields(calculator)
        if (customWidth) {
            // Keep ART from folding the preview size and content width into initData.
            Refl.methodNamed(calculator, "initData", 6)?.let { runCatching { module.deoptimize(it) } }
        }
        var reported = false
        module.launcherHook(size).setId("honorduox-card-size").intercept { chain ->
            val result = chain.proceed()
            runCatching {
                val target = chain.thisObject ?: return@runCatching
                if (!fields.missing(target) || activeColumns(chain.getArg(0) as Context) == null) return@runCatching
                // The launcher calculates the gaps immediately after this method returns.
                val fixed = fields.fit(target, chain.getArg(1) as Int)
                if (!reported && fixed) {
                    reported = true
                    LauncherGridLog.write(module, Log.INFO, "$requested 列卡片预览：原尺寸无效，已按卡片空间补算")
                }
            }.onFailure {
                if (!reported) LauncherGridLog.write(module, Log.WARN, "卡片预览尺寸计算失败", it)
                reported = true
            }
            result
        }
    }

    // MagicOS 18 uses the standard two-cell width to compute padding for every
    // span, including the frame and label. Fix it before measuring the preview.
    private fun installWidth(module: XposedModule, loader: ClassLoader, prefs: SharedPreferences, app: Context, requested: Int) {
        val manager = checkNotNull(Refl.cls("${LauncherGridSettings.PACKAGE}.layout.LauncherLayoutManager", loader))
        val padding = checkNotNull(Refl.method(manager, "getCardLikeElementHorizontalPadding"))
        require(padding.returnType == Float::class.javaPrimitiveType)
        val height = checkNotNull(Refl.method(manager, "getCardLikeElementContentHeight", Int::class.javaPrimitiveType!!))
        val layout = checkNotNull(Refl.method(manager, "getCurrentLayoutInfo"))
        val workspace = checkNotNull(Refl.method(layout.returnType, "getWorkspace"))
        val config = checkNotNull(Refl.method(manager, "getLayoutConfig"))
        val columns = checkNotNull(Refl.method(config.returnType, "getCellNumX"))
        val width = checkNotNull(Refl.methodNamed(workspace.returnType, "getCellWidth", 0))
        // Both content and label need the same insets, even on precompiled launchers.
        val cells = Refl.cls("${LauncherGridSettings.PACKAGE}.dynamiccells.CellNumCalculator", loader)
        listOfNotNull(
            Refl.methodNamed(manager, "getCardLikeElementContentWidth", 1),
            Refl.methodNamed(cells, "setFolderIcon", 1),
        ).forEach { runCatching { module.deoptimize(it) } }
        var reported = false
        module.launcherHook(padding).setId("honorduox-card-padding").intercept { chain ->
            val native = chain.proceed()
            if (native !is Float || !prefs.launcherEnabled() || !app.resources.isPhonePortrait()) {
                return@intercept native
            }
            runCatching {
                val target = chain.thisObject ?: return@runCatching native
                val info = layout.invoke(target) ?: return@runCatching native
                val grid = workspace.invoke(info) ?: return@runCatching native
                val count = columns.invoke(config.invoke(target) ?: return@runCatching native) as Int
                val cell = width.invoke(grid) as Float
                if (count != requested || cell <= 0f || native < cell) return@runCatching native
                val icon = height.invoke(target, 1) as Float
                val fixed = cardPadding(native, count, cell, icon, app.resources.displayMetrics.density)
                if (!reported && fixed < cell) {
                    reported = true
                    LauncherGridLog.write(module, Log.INFO, "$requested 列卡片：单格宽=$cell，图标高度=$icon，单侧留白=$native → $fixed")
                }
                fixed
            }.getOrElse {
                if (!reported) LauncherGridLog.write(module, Log.WARN, "$requested 列卡片宽度计算失败", it)
                reported = true
                native
            }
        }
    }

    internal fun cardPadding(native: Float, columns: Int, cell: Float, icon: Float, density: Float): Float {
        if (columns !in LauncherGridSettings.workspaceColumns || native < cell || density <= 0f || !density.isFinite()) return native
        val standard = standardWidth(2f * (cell - native), columns, cell, icon)
        if (standard <= 0f || !standard.isFinite()) return native
        return maxOf(5f * density, cell - standard / 2f).takeIf { it * 2f < cell } ?: native
    }

    internal fun standardWidth(native: Float, columns: Int, cell: Float, icon: Float): Float {
        if (columns !in LauncherGridSettings.workspaceColumns || native > 0f || !cell.isFinite() || cell <= 0f || !icon.isFinite() || icon <= 0f) return native
        // Align with an icon in the first/last cell. Honor still enforces the
        // minimum side padding and calculates each span's actual content width.
        return cell + minOf(cell, icon)
    }

    // Honor only assigns a seven-icon row to a strip as wide as the current grid.
    // A previously full-width strip keeps its span when moving to a wider grid.
    internal fun wideGrid(columns: Int, spanX: Int, spanY: Int) =
        if (columns in LauncherGridSettings.workspaceColumns && spanX in LauncherGridSettings.workspaceColumns.first until columns && spanY in 1..2)
            LauncherGrid(7, if (spanY == 1) 1 else 3)
        else null
}

internal class PreviewFields(type: Class<*>) {
    private fun integer(type: Class<*>, name: String) =
        checkNotNull(Refl.field(type, name)).also { require(it.type == Int::class.javaPrimitiveType) }

    private val icon = integer(type, "mIconSize")
    private val content = integer(type, "mIconSizeNotEdge")
    private val base = integer(type, "mFolderIconSizeNotEdge")
    private val width = integer(type, "mWorkSpaceWidth")
    private val height = integer(type, "mWorkSpaceHeight")
    private val horizontal = integer(type, "mOriPaddingHor")
    private val vertical = integer(type, "mOriPaddingVer")
    private val cols = integer(type, "mMaxColumns")
    private val rows = integer(type, "mMaxRows")
    private val shortcut = checkNotNull(Refl.field(type, "mIsShortCard"))

    fun missing(card: Any) = !shortcut.getBoolean(card) && (content.getInt(card) <= 0 || icon.getInt(card) <= 0)

    fun scale(card: Any, percent: Int) {
        val inner = content.getInt(card)
        val outer = icon.getInt(card)
        val nx = cols.getInt(card)
        val ny = rows.getInt(card)
        if (inner <= 0 || outer <= 0 || nx <= 0 || ny <= 0 || shortcut.getBoolean(card)) return
        val pitch = minOf((width.getInt(card) - 2 * horizontal.getInt(card)) / nx,
            (height.getInt(card) - 2 * vertical.getInt(card)) / ny)
        if (pitch <= 1) return
        val factor = minOf(percent / 100f, maxOf(1f, pitch * .94f / maxOf(inner, outer)))
        content.setInt(card, (inner * factor).roundToInt())
        icon.setInt(card, (outer * factor).roundToInt())
    }

    fun fit(card: Any, systemIcon: Int): Boolean {
        val original = base.getInt(card)
        val nx = cols.getInt(card)
        val ny = rows.getInt(card)
        if (original <= 0 || systemIcon <= 0 || nx <= 0 || ny <= 0) return false
        val pitch = minOf(
            (width.getInt(card) - 2 * horizontal.getInt(card)) / nx,
            (height.getInt(card) - 2 * vertical.getInt(card)) / ny,
        )
        if (pitch <= 1) return false
        // Start at the native five-column ratio, leaving a gap even on small displays.
        val scale = minOf(0.65f, (pitch * 0.85f) / maxOf(original, systemIcon))
        val inner = (original * scale).roundToInt()
        val outer = (systemIcon * scale).roundToInt()
        if (inner <= 0 || outer <= 0) return false
        content.setInt(card, inner)
        icon.setInt(card, outer)
        return true
    }
}
