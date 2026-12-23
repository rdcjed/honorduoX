package io.github.odomu.honorduo

import io.github.odomu.honorduo.hook.statusbar.NativeMobileCompat
import org.junit.Assert.*
import org.junit.Test

/** Pure rules, independent of Robolectric's native bitmap runtime. */
class NativeMobileIdentityTest {
    @Test fun alternateMobileResourceNames() {
        assertTrue(NativeMobileCompat.isMobileResourceName("mobile_combo_card"))
        assertTrue(NativeMobileCompat.isMobileResourceName("hn_stacked_signal_icon"))
        assertTrue(NativeMobileCompat.isMobileResourceName("dual_mobile_signal_stack"))
        assertTrue(NativeMobileCompat.isMobileResourceName("mobile_signal_compact_view"))
        assertFalse(NativeMobileCompat.isMobileResourceName("wifi_mobile_signal_container"))
        assertFalse(NativeMobileCompat.isMobileResourceName("signal_cluster"))
        assertFalse(NativeMobileCompat.isMobileResourceName("network_area_icons"))
    }
    @Test fun nativeSignalImageEvidence() {
        assertTrue(NativeMobileCompat.isMobileSignalDrawableName("stat_sys_signal_4"))
        assertTrue(NativeMobileCompat.isMobileSignalDrawableName("stat_sys_signal_five_4_small"))
        assertTrue(NativeMobileCompat.isMobileSignalDrawableName("stat_sys_signal_dual_3_2"))
        assertTrue(NativeMobileCompat.isMobileSignalDrawableName("stat_sys_signal_stacked"))
        assertFalse(NativeMobileCompat.isMobileSignalDrawableName("stat_sys_wifi_signal_4"))
        assertFalse(NativeMobileCompat.isMobileSignalDrawableName("stat_sys_signal_in"))
        assertFalse(NativeMobileCompat.isMobileSignalDrawableName("stat_sys_signal_flightmode"))
        assertFalse(NativeMobileCompat.isMobileSignalDrawableName("stat_sys_data_connected_5g"))
    }
    @Test fun nativeClassAndSlotAreScoped() {
        assertTrue(NativeMobileCompat.isMobileClass("com.android.systemui.statusbar.SignalUnitStackView"))
        assertTrue(NativeMobileCompat.isMobileClass("com.android.systemui.statusbar.HnStackedMobileIconView"))
        assertTrue(NativeMobileCompat.isMobileClass("com.android.systemui.statusbar.pipeline.mobile.ui.view.ModernStatusBarMobileView"))
        assertFalse(NativeMobileCompat.isMobileClass("com.android.systemui.statusbar.SignalClusterView"))
        assertFalse(NativeMobileCompat.isMobileClass("com.example.SignalUnitStackView"))
        assertTrue(NativeMobileCompat.isMobileSlot("mobile_2"))
        assertFalse(NativeMobileCompat.isMobileSlot("wifi"))
        assertFalse(NativeMobileCompat.isMobileSlot("mobile_data"))
    }
}
