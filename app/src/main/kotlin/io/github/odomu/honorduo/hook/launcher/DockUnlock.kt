package io.github.odomu.honorduo.hook.launcher

import android.animation.AnimatorSet
import android.util.Log
import android.view.View
import android.view.ViewGroup
import io.github.libxposed.api.XposedModule
import io.github.odomu.honorduo.hook.core.Refl
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.DecorSettings
import io.github.odomu.honorduo.model.LauncherGridSettings

/** Let the launcher drive the plate and its icons with one native unlock animation. */
internal object DockUnlock {
    private const val TAG = "HonorDuoXDock"
    private var reported = false

    // A custom plate also exists over the native single-row icon layout.
    internal fun shouldGroup(options: DecorSettings, styled: Boolean, rotationReady: Boolean): Boolean =
        options.on(Decor.Dock) && styled && rotationReady

    fun install(module: XposedModule, loader: ClassLoader, styled: (ViewGroup) -> Boolean) {
        val pkg = LauncherGridSettings.PACKAGE + ".unlock."
        runCatching {
            val manager = Refl.cls(pkg + "CircularUnlockAnimationManager", loader) ?: return@runCatching
            val collect = Refl.method(manager, "getContainerAllChildView", AnimatorSet::class.java) ?: return@runCatching
            val views = Refl.field(manager, "views") ?: return@runCatching
            module.launcherHook(collect).setId("honorduox-dock-unlock-circular").intercept { chain ->
                val result = chain.proceed()
                // Change only the per-unlock animation list before the launcher hides its targets.
                // The actual hierarchy, app shortcuts and their touch targets remain unchanged.
                val list = Refl.get(views, chain.thisObject) as? ArrayList<*> ?: return@intercept result
                if (list.any { it != null && it !is View }) return@intercept result
                @Suppress("UNCHECKED_CAST")
                val targets = list as ArrayList<View?>
                val count = groupTargets(targets, styled)
                if (count > 0) report("circular", count)
                result
            }
        }.onFailure { Log.w(TAG, "Circular unlock unavailable", it) }

        runCatching {
            val manager = Refl.cls(pkg + "NormalUnlockAnimationManager", loader) ?: return@runCatching
            val add = Refl.methodNamed(manager, "addContainerAnimation", 2) ?: return@runCatching
            val set = Refl.field(manager, "mAnimSet") ?: return@runCatching
            val item = Refl.cls(manager.name + "\$AnimationItem", loader) ?: return@runCatching
            val constructor = item.getDeclaredConstructor(manager, View::class.java).apply { isAccessible = true }
            val play = Refl.method(item, "addAnim", AnimatorSet::class.java) ?: return@runCatching
            if (add.returnType != Void.TYPE || !ViewGroup::class.java.isAssignableFrom(add.parameterTypes[0])) return@runCatching
            module.launcherHook(add).setId("honorduox-dock-unlock-normal").intercept { chain ->
                val children = chain.getArg(0) as? ViewGroup ?: return@intercept chain.proceed()
                val dock = styledAncestor(children, styled) ?: return@intercept chain.proceed()
                val animation = Refl.get(set, chain.thisObject) as? AnimatorSet ?: return@intercept chain.proceed()
                val scheduled = runCatching {
                    play.invoke(constructor.newInstance(chain.thisObject, dock), animation)
                }
                if (scheduled.isFailure) return@intercept chain.proceed()
                // The preparation pass hid each icon. Now only the container should fade in.
                dock.alpha = 0f
                for (index in 0 until children.childCount) children.getChildAt(index).alpha = 1f
                report("normal", children.childCount)
                null
            }
        }.onFailure { Log.w(TAG, "Normal unlock unavailable", it) }
    }

    private fun report(mode: String, count: Int) {
        if (reported) return
        reported = true
        Log.i(TAG, "Grouped $count Dock targets for $mode unlock")
    }

    private fun styledAncestor(view: View?, styled: (ViewGroup) -> Boolean): ViewGroup? {
        var parent = view?.parent as? ViewGroup
        while (parent != null) {
            if (styled(parent)) return parent
            parent = parent.parent as? ViewGroup
        }
        return null
    }

    internal fun groupTargets(targets: MutableList<View?>, styled: (ViewGroup) -> Boolean): Int {
        var grouped = 0
        var i = 0
        while (i < targets.size) {
            val dock = styledAncestor(targets[i], styled)
            if (dock == null) {
                i++
                continue
            }
            if (targets.any { it === dock || it === dock.parent }) targets.removeAt(i)
            else targets[i++] = dock
            grouped++
        }
        return grouped
    }
}
