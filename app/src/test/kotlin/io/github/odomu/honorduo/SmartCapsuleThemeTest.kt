package io.github.odomu.honorduo

import io.github.odomu.honorduo.model.ModuleSettings
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.model.StatusAppearance
import io.github.odomu.honorduo.ui.render.SmartCapsuleThemeRenderer
import org.junit.Assert.*
import org.junit.Test

class SmartCapsuleThemeTest {
    @Test fun stableIdsDefaultsAndIncrementalChanges() {
        assertEquals(listOf(0,13,14,15,21,17,18,24,20), SmartCapsuleThemeRenderer.ids)
        assertEquals(0, ModuleSettings.defaults().smartCapsuleTheme)
        assertEquals(0, Prefs.normalizeSmartCapsuleTheme(999))
        assertEquals(21, Prefs.normalizeSmartCapsuleTheme(16))
        for (id in SmartCapsuleThemeRenderer.ids.filter { it != 0 }) {
            val s = ModuleSettings.defaults().apply { enabled = true; smartCapsuleTheme = id }
            assertEquals(id, StatusAppearance.of(s.copy()).smartCapsuleTheme)
            assertEquals(0, StatusAppearance.of(s.copy().apply { enabled=false }).smartCapsuleTheme)
            val destination = ModuleSettings.defaults()
            assertTrue(destination.applyKeyFrom(s, Prefs.KEY_SMART_CAPSULE_THEME))
            assertEquals(id, destination.smartCapsuleTheme)
            assertEquals(0, destination.smartCapsuleHeightOffset)
        }
    }
    @Test fun narrowWaistNeverExposesCutout() {
        assertEquals(14f, SmartCapsuleThemeRenderer.waistInset(15,100f,70f,1f),.001f)
        assertEquals(9.5f, SmartCapsuleThemeRenderer.waistInset(21,100f,70f,1f),.001f)
        assertEquals(0f, SmartCapsuleThemeRenderer.waistInset(15,70f,70f,2f),.001f)
        assertEquals(0f, SmartCapsuleThemeRenderer.waistInset(14,100f,70f,1f),.001f)
    }
}
