package io.github.odomu.honorduo.hook.launcher

import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Method

/** Only the exact native Honor widget glass drawing boundary is allowed. */
internal fun XposedModule.widgetNativeHook(method: Method): XposedInterface.HookBuilder {
    require(method.declaringClass.name == "com.hihonor.uikit.transparency.widget.HnTransEffectDelegate" &&
        method.name == "dispatchDraw")
    return hook(method).setPriority(XposedInterface.PRIORITY_LOWEST)
        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
}
