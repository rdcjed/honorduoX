package io.github.odomu.honorduo

import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.DecorSettings
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.ui.component.Transparency
import org.junit.Assert.assertEquals
import org.junit.Test

class TransparencyTest {
    @Test fun fullyTransparentBlackIsDistinctFromFollowingSystemClockInk() {
        val ink = Transparency.clockInk(0)
        assertEquals(false, ink == Prefs.DEF_COLOR_CLOCK)
        assertEquals(0, ink ushr 24)
        assertEquals(0, Transparency.clockPreview(ink))
        assertEquals(0xff000000.toInt(), Transparency.clockInk(0xff000000.toInt()))
    }

    @Test fun oldAppearanceIsPreservedWithoutReversingExistingTransparencyFields() {
        val saved = "dockEdgeAlpha=41;dockTransparency=85;panelOpacity=40;panelTransparency=80;shadeOpacity=30"
        val d = DecorSettings.read(saved)
        assertEquals(59, Transparency.complement(d[Decor.DockEdgeAlpha]))
        assertEquals(85, d[Decor.DockTransparency])
        assertEquals(60, Transparency.complement(d[Decor.PanelOpacity]))
        assertEquals(80, d[Decor.PanelTransparency])
        assertEquals(70, Transparency.complement(d[Decor.ShadeOpacity]))
        assertEquals(d, DecorSettings.read(d.encode()))
    }

    @Test fun sliderAndPaletteAgreeForAllPercentagesIncludingFullyTransparent() {
        for (percent in 0..100) {
            val stored = Transparency.complement(percent)
            for (key in listOf(Decor.Opacity, Decor.BarOpacity, Decor.PanelOpacity, Decor.ShadeOpacity, Decor.DockEdgeAlpha)) {
                val raw = DecorSettings.Default.change(key, stored).encode()
                assertEquals(percent, Transparency.complement(DecorSettings.read(raw)[key]))
            }
            assertEquals(percent, Transparency.fromAlpha(Transparency.toAlpha(percent)))
        }
        assertEquals(255, Transparency.toAlpha(0))
        assertEquals(0, Transparency.toAlpha(100))
        assertEquals(78, Transparency.fromAlpha(Prefs.DEF_TRACK_ALPHA))
        assertEquals(Prefs.DEF_TRACK_ALPHA, Transparency.toAlpha(78))
    }
}
