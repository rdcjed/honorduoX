package io.github.odomu.honorduo.hook.statusbar

import android.graphics.drawable.ColorDrawable
import android.view.View
import io.github.odomu.honorduo.model.ChargeMode
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.DecorSettings
import io.github.odomu.honorduo.model.StatusAppearance
import io.github.odomu.honorduo.model.StatusState
import io.github.odomu.honorduo.ui.render.StatusIconPalette
import kotlin.math.roundToInt

/** A single drawable owned by the phone status bar. No window, polling or animation. */
internal class BatteryBar(private val host: View) {
    private val line = ColorDrawable()
    private var level = 0
    private var options = DecorSettings.Default
    private var visible = false
    private var listening = false
    private val resize = View.OnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
        if (r - l != oldR - oldL || b - t != oldB - oldT) position()
    }

    fun remove() {
        if (listening) host.removeOnLayoutChangeListener(resize)
        listening = false
        if (visible) host.overlay.remove(line)
        visible = false
    }

    fun update(a: StatusAppearance, s: StatusState) {
        val d = a.decor
        val bypass = d.on(Decor.ChargeColors) && s.chargeMode == ChargeMode.Bypass
        if (!d.on(Decor.Bar) || s.level !in 1..100 ||
            (d.on(Decor.ChargingOnly) && !s.charging && !bypass)) return remove()
        options = d
        level = s.level
        val color = StatusIconPalette.barColor(a, s.chargeMode, s.level, s.low, s.powerSave, s.foreground())
        val tint = (color and 0xffffff) or ((d[Decor.Opacity] * 255 / 100) shl 24)
        if (line.color != tint) line.color = tint
        if (!listening) {
            host.addOnLayoutChangeListener(resize)
            listening = true
        }
        position()
    }

    // A rotation or an immersive app can resize the host without a new battery event.
    private fun position() {
        if (!listening) return
        val width = host.width
        val height = host.height
        if (width <= 0 || height <= 0) {
            if (visible) host.overlay.remove(line)
            visible = false
            return
        }
        val length = (level * width / 100f).roundToInt()
        val x = start(width, length, options[Decor.Direction])
        val thickness = minOf(options[Decor.Thickness], height)
        val y = if (options.on(Decor.Bottom)) height - thickness else 0
        line.setBounds(x, y, x + length, y + thickness)
        if (!visible) {
            host.overlay.add(line)
            visible = true
        }
    }

    companion object {
        fun start(width: Int, length: Int, direction: Int): Int = when (direction) {
            1 -> width - length
            2 -> (width - length) / 2
            else -> 0
        }

        fun from(view: View): BatteryBar? {
            var parent = view.parent as? View
            while (parent != null) {
                if (parent.javaClass.name.endsWith("PhoneStatusBarView")) return BatteryBar(parent)
                parent = parent.parent as? View
            }
            return null
        }
    }
}
