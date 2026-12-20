package io.github.odomu.honorduo.ui.view

import android.content.Context
import android.graphics.Canvas
import android.view.View
import io.github.odomu.honorduo.model.ModuleConfig
import io.github.odomu.honorduo.model.StatusState
import io.github.odomu.honorduo.ui.render.OutSignalRenderer

internal class OutSignalView(context: Context) : View(context) {
    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    var host: StatusState? = null
    var foreground: Int = -1

    var bars: Int = 0
    var dots: Int = -1
    var type: String? = null
    var type2: String? = null
    var activityRow: Int = -1
        set(value) {
            // The row manager measures before onDraw. Reserve a leading column
            // only when this device actually supplies the native arrows.
            field = if (value >= 0 && nativeActivityIcons == null) -1 else value
        }
    private val nativeActivityIcons by lazy { NativeSignalActivityIcons.load(context) }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val a = ModuleConfig.appearance()
        val dual = dots >= 0
        val density = resources.displayMetrics.density
        val lp = layoutParams
        val h = if (lp != null && lp.height > 0) {
            lp.height
        } else {
            val specH = MeasureSpec.getSize(heightMeasureSpec)
            if (specH > 0) specH else OutSignalRenderer.outSignalHeight(a, a.outSignalSize, density, dual)
        }
        val w = if (lp != null && lp.width > 0) {
            lp.width
        } else {
            OutSignalRenderer.outSignalWidth(h, a, type, type2, dual, activityRow)
        }
        setMeasuredDimension(
            resolveSize(w, widthMeasureSpec),
            resolveSize(h, heightMeasureSpec),
        )
    }

    override fun onDraw(canvas: Canvas) {
        if (host == null) return
        val appearance = ModuleConfig.appearance()
        val direction = StatusState.sDataActivity
        val showActivity = if (appearance.screenshotSignal) activityRow >= 0 else appearance.showMobileActivity
        OutSignalRenderer.drawOutSignal(
            canvas, width, height, bars, dots,
            foreground, appearance, type, type2, activityRow, direction,
            if (showActivity) nativeActivityIcons?.forDirection(direction) else null,
        )
    }
}
