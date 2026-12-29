package io.github.odomu.honorduo.hook.launcher

import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Method

/** Explicit launcher and toolkit boundaries only. Never hook a framework view. */
internal fun XposedModule.widgetNativeHook(method: Method): XposedInterface.HookBuilder {
    val owner = method.declaringClass.name
    if (owner.startsWith("com.hihonor.android.launcher.")) return launcherHook(method)
    require(when (owner) {
        "com.hihonor.uikit.transparency.widget.HnTransEffectDelegate" -> method.name == "dispatchDraw"
        "com.hihonor.uikit.hnmanualstackview.widget.HnManualStackView",
        "com.hihonor.uikit.hnmultistackview.widget.HnMultiStackView",
        "com.hihonor.uikit.hnmultistackview.widget.HnStackViewItemView",
        "com.hihonor.uikit.hnmultistackview.widget.HnStackItemCornerContainerView" ->
            method.name == "getCornerRadius" && method.parameterCount == 0
        else -> false
    })
    return hook(method).setPriority(XposedInterface.PRIORITY_LOWEST)
        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
}
