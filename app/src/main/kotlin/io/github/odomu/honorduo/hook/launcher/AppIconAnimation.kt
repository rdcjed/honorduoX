package io.github.odomu.honorduo.hook.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.widget.TextView
import io.github.libxposed.api.XposedModule
import io.github.odomu.honorduo.hook.core.Refl
import io.github.odomu.honorduo.model.LauncherGridSettings
import java.util.Optional

/** App transitions read the themed bitmap directly, bypassing the shortcut's draw callback. */
internal object AppIconAnimation {
    fun install(module: XposedModule, loader: ClassLoader) {
        val pkg = LauncherGridSettings.PACKAGE
        val handler = Refl.cls("$pkg.extension.quickstep.HnLauncherSwipeHandlerV2", loader) ?: return
        val info = Refl.cls("$pkg.exitapp.ExitAppAnimationMananger\$AnimationInfo", loader) ?: return
        val getView = Refl.method(info, "getView") ?: return
        fun target(param: Any?): TextView? {
            val view = Refl.invoke(getView, param) as? TextView ?: return null
            return view.takeIf { DesktopIcons.animationState(it) != null }
        }

        // The stock placeholder otherwise reserves full-size height for the
        // entire gesture, moving the label when the real shortcut comes back.
        val utils = Refl.cls("$pkg.animutils.LauncherAnimUtils", loader)
        Refl.methodNamed(utils, "hideIcon", 2)?.takeIf { it.declaringClass == utils }?.let { hide ->
            module.launcherHook(hide).setId("honorduox-swipe-placeholder").intercept { chain ->
                val result = chain.proceed()
                val view = chain.getArg(1) as? TextView ?: return@intercept result
                val state = DesktopIcons.animationState(view) as? DesktopIcons.State ?: return@intercept result
                state.alignPlaceholder(view)
                result
            }
        }

        // The native method also installs an adaptive foreground/background
        // pair on RoundImageView. Use its flat bitmap branch for custom shapes.
        Refl.method(handler, "getIconBitmap", info)?.takeIf { it.returnType == Bitmap::class.java }?.let { method ->
            module.launcherHook(method).setId("honorduox-swipe-icon").intercept { chain ->
                val radius = DesktopIcons.currentRadius
                val view = if (radius >= 0) target(chain.getArg(0)) else null
                val source = view?.let(DesktopIcons::iconBitmap)
                if (source != null) {
                    val copy = runCatching { shaped(source, radius) }.getOrNull()
                    if (copy != null && copy !== source) return@intercept copy
                }
                chain.proceed()
            }
        }

        // At handoff the empty optional makes Honor show BubbleTextView's
        // existing drawable, instead of creating a fresh stock-size overlay.
        Refl.method(handler, "getAdaptiveIconDrawable", info)?.takeIf { it.returnType == Optional::class.java }?.let { method ->
            module.launcherHook(method).setId("honorduox-swipe-handoff").intercept { chain ->
                val native = chain.proceed()
                if (target(chain.getArg(0)) != null) Optional.empty<Any>() else native
            }
        }
        for (name in listOf("getToRectF", "getWinSnapshotToRectF")) {
            val method = Refl.method(handler, name, info)?.takeIf { it.returnType == RectF::class.java } ?: continue
            module.launcherHook(method).setId("honorduox-swipe-$name").intercept { chain ->
                val result = chain.proceed()
                val view = target(chain.getArg(0)) ?: return@intercept result
                val state = DesktopIcons.animationState(view) ?: return@intercept result
                if (result !is RectF) return@intercept result
                val rect = RectF(result)
                if (state is DesktopIcons.State) scaleBounds(rect, state.sizeRatio, anchorTop = true)
                else scaleBounds(rect, state.factor)
                rect
            }
        }

        // On devices with the separate icon surface the gesture uses a
        // cached bitmap directly. The boolean flag denotes a whole folder.
        val sink = Refl.cls("$pkg.quickstep.animsink.AnimationSinkUtil", loader)
        val hook = Refl.method(sink, "getIconBitmapForSink", info, Boolean::class.javaPrimitiveType!!) ?: return
        module.launcherHook(hook).setId("honorduox-swipe-surface").intercept { chain ->
            val original = chain.proceed()
            if (original is Bitmap && chain.getArg(1) == false && target(chain.getArg(0)) != null)
                runCatching { shaped(original, DesktopIcons.currentRadius) }.getOrDefault(original)
            else original
        }
    }

    internal fun scaleBounds(rect: RectF, scale: Float, anchorTop: Boolean = false) {
        if (scale == 1f || rect.isEmpty || !scale.isFinite() || scale <= 0f ||
            kotlin.math.abs(rect.width() - rect.height()) > 1f) return
        val dy = rect.height() * (1f - scale) / 2f
        rect.inset(rect.width() * (1f - scale) / 2f, dy)
        if (anchorTop) rect.offset(0f, -dy)
    }

    // Only called when an animation obtains an icon. Do not mutate or cache
    // the launcher's shared bitmap and never allocate from a frame callback.
    internal fun shaped(source: Bitmap, radius: Int): Bitmap {
        if (radius < 0 || source.isRecycled || source.width != source.height ||
            source.width !in 2..1024 || source.config == Bitmap.Config.HARDWARE) return source
        val side = source.width
        val icon = BitmapDrawable(null, source).apply { setBounds(0, 0, side, side) }
        val mask = DesktopIcons.IconCorners()
        mask.updateCorners(null, icon, radius, local = true)
        val target = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        target.density = source.density
        val canvas = Canvas(target)
        mask.draw(canvas) { icon.draw(canvas) }
        return target
    }
}
