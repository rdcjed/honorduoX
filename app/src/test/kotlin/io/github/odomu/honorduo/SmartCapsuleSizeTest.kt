package io.github.odomu.honorduo

import io.github.odomu.honorduo.hook.core.SmartCapsuleSizeHook
import io.github.odomu.honorduo.model.ModuleSettings
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.model.StatusAppearance
import org.junit.Assert.*
import org.junit.Test

class SmartCapsuleSizeTest {
    @Test fun nativeDefaultsAndDisabledModuleStayUnchanged() {
        assertEquals(-20, Prefs.MIN_SMART_CAPSULE_WIDTH_OFFSET)
        assertEquals(20, Prefs.MAX_SMART_CAPSULE_WIDTH_OFFSET)
        assertEquals(-10, Prefs.MIN_SMART_CAPSULE_HEIGHT_OFFSET)
        assertEquals(10, Prefs.MAX_SMART_CAPSULE_HEIGHT_OFFSET)
        val settings = ModuleSettings.defaults()
        assertEquals(0, settings.smartCapsuleHeightOffset)
        assertEquals(0, settings.smartCapsuleWidthOffset)
        settings.smartCapsuleWidthOffset = 8
        settings.smartCapsuleHeightOffset = 2
        val disabled = settings.copy().apply { enabled = false }
        assertEquals(0, StatusAppearance.of(disabled).smartCapsuleWidthOffset)
        assertEquals(0, StatusAppearance.of(disabled).smartCapsuleHeightOffset)
        val enabled = settings.copy().apply { this.enabled = true }
        assertEquals(8, StatusAppearance.of(enabled).smartCapsuleWidthOffset)
        assertEquals(2, StatusAppearance.of(enabled).smartCapsuleHeightOffset)
        val target = ModuleSettings.defaults()
        assertTrue(target.applyKeyFrom(enabled, Prefs.KEY_SMART_CAPSULE_WIDTH_OFFSET))
        assertEquals(8, target.smartCapsuleWidthOffset)
        assertEquals(0, target.smartCapsuleHeightOffset)
    }

    @Test fun supportsNormalAndLargeNativeCapsules() {
        assertTrue(SmartCapsuleSizeHook.supportsCategory("NORMAL_CAPSULE"))
        assertTrue(SmartCapsuleSizeHook.supportsCategory("BIG_CAPSULE"))
        assertFalse(SmartCapsuleSizeHook.supportsCategory("WATERDROP_CAPSULE"))
    }

    @Test fun windowReserveOnlyCompensatesActualParentGrowth() {
        assertEquals(-13, SmartCapsuleSizeHook.centeredBottomMargin(0,0,114,140))
        assertEquals(0, SmartCapsuleSizeHook.centeredBottomMargin(0,13,114,140))
        assertEquals(3, SmartCapsuleSizeHook.centeredBottomMargin(0,0,114,108))
    }

    @Test fun contentAndNotchPaddingStayBounded() {
        assertEquals(100, SmartCapsuleSizeHook.adjustWidth(100, 0, 2.5f))
        assertEquals(120, SmartCapsuleSizeHook.adjustWidth(100, 8, 2.5f))
        assertEquals(85, SmartCapsuleSizeHook.adjustWidth(100, -6, 2.5f))
        assertEquals(75, SmartCapsuleSizeHook.adjustWidth(100, -20, 2.5f))
        assertEquals(150, SmartCapsuleSizeHook.adjustWidth(100, 20, 2.5f))
        assertEquals(11, SmartCapsuleSizeHook.adjustSymmetricPadding(8, 5, 2.5f, true, 3))
        assertEquals(0, SmartCapsuleSizeHook.adjustWidth(0, 10, 2.5f))
        assertEquals(19, SmartCapsuleSizeHook.adjustSymmetricPadding(8, 2, 2.5f, true) +
            SmartCapsuleSizeHook.adjustSymmetricPadding(6, 2, 2.5f, false))
        assertEquals(10, SmartCapsuleSizeHook.adjustSymmetricPadding(8, 2, 2.5f, true))
        assertEquals(9, SmartCapsuleSizeHook.adjustSymmetricPadding(6, 2, 2.5f, false))
        assertEquals(3, SmartCapsuleSizeHook.adjustSymmetricPadding(4, -2, 2.5f, true))
        assertEquals(0, SmartCapsuleSizeHook.adjustSymmetricPadding(0, 2, 2.5f, true))
    }
}
