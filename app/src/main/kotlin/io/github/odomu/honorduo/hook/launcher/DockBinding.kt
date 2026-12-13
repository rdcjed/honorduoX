package io.github.odomu.honorduo.hook.launcher

import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import io.github.libxposed.api.XposedModule
import io.github.odomu.honorduo.hook.core.Refl
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.util.WeakHashMap

/** The launcher adds hotseat icons one by one before laying out the first page. */
internal class DockBinding(
    private val launcherField: Field,
    private val loadingField: Field,
    private val main: Handler,
    private val pagePopulated: ((Any) -> Boolean)? = null,
) {
    private val states = WeakHashMap<Any, State>()

    class State(ready: Boolean, private val pagePopulated: (() -> Boolean)? = null) :
        ViewTreeObserver.OnGlobalLayoutListener, View.OnAttachStateChangeListener {
        private var dock: WeakReference<View>? = null
        private var waiting = false
        var ready = ready
            private set

        fun attach(view: View) {
            dock?.get()?.let { detach(it) }
            dock = WeakReference(view)
            if (!ready) waitForPage(view)
        }

        fun detach(view: View) {
            if (dock?.get() !== view) return
            release(view)
            dock = null
        }

        private fun waitForPage(view: View) {
            if (pagePopulated == null || !view.isAttachedToWindow || view.transitionAlpha != 1f) return
            // Use the container's transition channel only. Leave unlock alpha, icon
            // animation, layout, hit targets and the rest of the drag layer alone.
            view.addOnAttachStateChangeListener(this)
            view.viewTreeObserver.addOnGlobalLayoutListener(this)
            waiting = true
            view.transitionAlpha = 0f
        }

        private fun release(view: View) {
            if (!waiting) return
            waiting = false
            view.removeOnAttachStateChangeListener(this)
            view.viewTreeObserver.takeIf { it.isAlive }?.removeOnGlobalLayoutListener(this)
            if (view.transitionAlpha == 0f) view.transitionAlpha = 1f
        }

        override fun onGlobalLayout() {
            // The last widget can bind hundreds of milliseconds after the first icons.
            if (waiting && runCatching { pagePopulated?.invoke() != false }.getOrDefault(true)) update(true)
        }

        override fun onViewAttachedToWindow(v: View) = Unit
        override fun onViewDetachedFromWindow(v: View) = update(true)

        fun update(value: Boolean) {
            if (ready == value) return
            ready = value
            dock?.get()?.let { view ->
                if (ready) release(view) else waitForPage(view)
                view.invalidate()
            }
        }
    }

    private fun state(launcher: Any, ready: Boolean) = states.getOrPut(launcher) {
        val owner = WeakReference(launcher)
        State(ready, pagePopulated?.let { check -> { owner.get()?.let(check) ?: true } })
    }

    fun forDock(phone: Any?, view: View): State? {
        val launcher = Refl.get(launcherField, phone) ?: return null
        return state(launcher, !Refl.getBool(loadingField, launcher, false)).also { it.attach(view) }
    }

    fun workspaceLoading(launcher: Any, loading: Boolean) {
        if (Looper.myLooper() != main.looper) {
            main.post { workspaceLoading(launcher, loading) }
            return
        }
        state(launcher, !loading).update(!loading)
    }

    fun homeBound(launcher: Any) {
        // LoaderTask may call bindMainScreen on a worker. Queue behind the native
        // icon binds and showDraglayer so the plate inherits the same animation.
        main.post { workspaceLoading(launcher, false) }
    }

    companion object {
        fun install(module: XposedModule, phone: Class<*>, main: Handler): DockBinding? {
            val owner = Refl.field(phone, "mLauncher") ?: return null
            val launcher = owner.type
            val loading = Refl.field(launcher, "mWorkspaceLoading") ?: return null
            val bool = Boolean::class.javaPrimitiveType!!
            val change = Refl.method(launcher, "setWorkspaceLoading", bool) ?: return null
            val home = Refl.method(launcher, "bindMainScreen") ?: return null
            if (loading.type != bool || change.returnType != Void.TYPE || home.returnType != Void.TYPE) return null
            val workspace = Refl.field(launcher, "mWorkspace") ?: return null
            val page = Refl.field(workspace.type, "mCurrentPage") ?: return null
            val cell = Refl.cls(launcher.name.substringBeforeLast('.') + ".CellLayout", launcher.classLoader) ?: return null
            val items = Refl.method(cell, "getShortcutsAndWidgets") ?: return null
            val binding = DockBinding(owner, loading, main) { activity ->
                val pages = Refl.get(workspace, activity) as? ViewGroup
                val current = pages?.getChildAt(Refl.getInt(page, pages, -1))
                val icons = current?.let { items.invoke(it) } as? ViewGroup
                icons != null && (0 until icons.childCount).any { i ->
                    val child = icons.getChildAt(i)
                    child.visibility == View.VISIBLE && child.width > 0 && child.height > 0
                }
            }
            // Full workspace completion also releases the plate on empty or restored desktops.
            module.launcherHook(change).setId("honorduox-dock-loading").intercept { chain ->
                val result = chain.proceed()
                chain.thisObject?.let { binding.workspaceLoading(it, chain.getArg(0) == true) }
                result
            }
            module.launcherHook(home).setId("honorduox-dock-home").intercept { chain ->
                val result = chain.proceed()
                chain.thisObject?.let { binding.homeBound(it) }
                result
            }
            return binding
        }
    }
}
