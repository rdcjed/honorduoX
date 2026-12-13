package io.github.odomu.honorduo.hook.launcher

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.content.res.Resources
import android.view.Surface
import android.view.View
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.odomu.honorduo.model.LauncherGridSettings
import io.github.odomu.honorduo.model.Prefs
import java.lang.reflect.Method

// Never hook an inherited Android framework method when a launcher version
// drops its own implementation. Leave other modules ahead of this one.
internal fun XposedModule.launcherHook(method: Method): XposedInterface.HookBuilder {
    require(method.declaringClass.name.startsWith(LauncherGridSettings.PACKAGE + "."))
    return hook(method)
        .setPriority(XposedInterface.PRIORITY_LOWEST)
        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
}

internal fun SharedPreferences.launcherEnabled(): Boolean =
    runCatching { getBoolean(Prefs.KEY_ENABLED, Prefs.DEF_ENABLED) }.getOrDefault(false)

internal fun Resources.isPhonePortrait(): Boolean {
    val config = configuration
    return config.orientation == Configuration.ORIENTATION_PORTRAIT &&
        config.screenWidthDp > 0 && config.screenHeightDp > config.screenWidthDp
}

/**
 * 18.0.0.331 can request a second orientation from Launcher.onResume while the
 * old portrait resources are still visible. Do not intercept that request.
 * Wait for the window and display to agree before applying our own layout.
 */
internal object LauncherRotation {
    private const val LEGACY_VERSION = 18000331L
    private var checkWindow = true

    @Suppress("DEPRECATION")
    fun initialize(app: Context) {
        val version = runCatching {
            app.packageManager.getPackageInfo(app.packageName, 0).longVersionCode
        }.getOrNull()
        checkWindow = version == null || version == LEGACY_VERSION
    }

    fun portraitWindow(width: Int, height: Int, rotation: Int?): Boolean =
        width > 0 && height > width && (rotation == Surface.ROTATION_0 || rotation == Surface.ROTATION_180)

    fun ready(view: View): Boolean {
        if (!view.resources.isPhonePortrait()) return false
        if (!checkWindow) return true
        val root = view.rootView
        return root.isAttachedToWindow && portraitWindow(root.width, root.height, root.display?.rotation)
    }

    fun whenSettled(view: View, action: () -> Unit) {
        if (!checkWindow) return action()
        if (!view.isAttachedToWindow) return
        val rotation = view.display?.rotation
        val width = view.width
        val height = view.height
        view.postOnAnimation {
            if (ready(view) && view.width == width && view.height == height && view.display?.rotation == rotation) {
                action()
            }
        }
    }
}
