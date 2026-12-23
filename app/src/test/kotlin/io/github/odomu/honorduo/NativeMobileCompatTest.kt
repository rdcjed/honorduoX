package io.github.odomu.honorduo

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Resources
import android.view.View
import android.widget.LinearLayout
import io.github.odomu.honorduo.hook.statusbar.NativeMobileCompat
import io.github.odomu.honorduo.hook.statusbar.StatusBarIconManager
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class NativeMobileCompatTest {
    private val base = RuntimeEnvironment.getApplication()
    private val names = listOf("mobile_combo", "mobile_combo_card", "mobile_group", "mobile_signal",
        "mobile_signal_stack", "hn_stacked_signal_icon", "wifi_combo", "signal_cluster", "battery", "clock", "bluetooth")
    private val ids = names.associateWith { View.generateViewId() }
    private val res = object : Resources(base.resources.assets, base.resources.displayMetrics, base.resources.configuration) {
        override fun getIdentifier(name: String?, defType: String?, defPackage: String?): Int = ids[name] ?: 0
    }
    private val ctx = object : ContextWrapper(base) {
        override fun getResources(): Resources = res
    }
    private val root = LinearLayout(ctx)
    private fun view(name: String) = View(ctx).apply { id = ids.getValue(name) }
    private fun group(name: String) = LinearLayout(ctx).apply { id = ids.getValue(name) }
    private fun apply(hide: Boolean) = NativeMobileCompat.settle(root, hide, ids.getValue("mobile_combo"))

    @After fun cleanup() {
        NativeMobileCompat.release(root)
        StatusBarIconManager.handBackAll()
    }

    @Test fun alternateStackIsHiddenAndRestored() {
        val v = view("hn_stacked_signal_icon")
        root.addView(v)
        apply(true)
        assertEquals(View.GONE, v.visibility)
        apply(false)
        assertEquals(View.VISIBLE, v.visibility)
    }

    @Test fun mixedSignalClusterKeepsWifiBatteryAndOtherIcons() {
        val mixed = group("signal_cluster"); root.addView(mixed)
        val signal = group("mobile_group"); mixed.addView(signal)
        val wifi = view("wifi_combo"); mixed.addView(wifi)
        val battery = view("battery"); root.addView(battery)
        val clock = view("clock"); root.addView(clock)
        val bluetooth = view("bluetooth"); root.addView(bluetooth)
        apply(true)
        assertEquals(View.GONE, signal.visibility)
        listOf(mixed,wifi,battery,clock,bluetooth).forEach { assertEquals(View.VISIBLE, it.visibility) }
    }

    @Test fun knownPrimaryIsNotTouchedByCompatibilityPass() {
        val primary = group("mobile_combo"); root.addView(primary)
        val child = view("mobile_signal"); primary.addView(child)
        val other = view("mobile_combo_card"); root.addView(other)
        apply(true)
        assertEquals(View.VISIBLE, primary.visibility)
        assertEquals(View.VISIBLE, child.visibility)
        assertEquals(View.GONE, other.visibility)
    }

    @Test fun hostVisibilitiesAndRepeatedPassesSurviveToggle() {
        val invisible = view("mobile_group").apply { visibility = View.INVISIBLE }
        val gone = view("mobile_signal_stack").apply { visibility = View.GONE }
        root.addView(invisible); root.addView(gone)
        repeat(20) { apply(true) }
        apply(false)
        assertEquals(View.INVISIBLE, invisible.visibility)
        assertEquals(View.GONE, gone.visibility)
        repeat(5) { apply(true); apply(false) }
        assertEquals(View.INVISIBLE, invisible.visibility)
        assertEquals(View.GONE, gone.visibility)
    }

    @Test fun trackedReappearanceIsSuppressedUntilRelease() {
        val signal = view("mobile_signal_stack"); root.addView(signal)
        apply(true)
        signal.visibility = View.VISIBLE
        assertTrue(NativeMobileCompat.enforce(signal))
        assertEquals(View.GONE, signal.visibility)
        apply(false)
        assertFalse(NativeMobileCompat.enforce(signal))
        assertEquals(View.VISIBLE, signal.visibility)
    }

    @Test fun movedViewIsHandedBackRatherThanHiddenInOtherTrees() {
        val signal = view("mobile_signal_stack"); root.addView(signal)
        apply(true)
        root.removeView(signal)
        val other = LinearLayout(ctx); other.addView(signal)
        assertFalse(NativeMobileCompat.enforce(signal))
        assertEquals(View.VISIBLE, signal.visibility)
    }

    @Test fun classAndSlotFallbackAreNarrowlyScoped() {
        assertTrue(NativeMobileCompat.isMobileClass("com.android.systemui.statusbar.SignalUnitStackView"))
        assertTrue(NativeMobileCompat.isMobileClass("com.android.systemui.statusbar.pipeline.mobile.ui.view.ModernStatusBarMobileView"))
        assertFalse(NativeMobileCompat.isMobileClass("com.android.systemui.statusbar.SignalClusterView"))
        assertFalse(NativeMobileCompat.isMobileClass("com.example.SignalUnitStackView"))
        assertTrue(NativeMobileCompat.isMobileSlot("mobile"))
        assertTrue(NativeMobileCompat.isMobileSlot("mobile_2"))
        assertFalse(NativeMobileCompat.isMobileSlot("wifi"))
        assertFalse(NativeMobileCompat.isMobileSlot("mobile_data"))
        assertFalse(NativeMobileCompat.isMobileSlot("bluetooth"))
    }

    @Test fun unusualVendorMobileNamesAreRecognizedWithoutModelChecks() {
        assertTrue(NativeMobileCompat.isMobileResourceName("dual_mobile_signal_stack"))
        assertTrue(NativeMobileCompat.isMobileResourceName("mobile_signal_compact_view"))
        assertFalse(NativeMobileCompat.isMobileResourceName("wifi_mobile_signal_container"))
        assertFalse(NativeMobileCompat.isMobileResourceName("signal_cluster"))
        assertFalse(NativeMobileCompat.isMobileResourceName("mobile_network_signal_icon"))
    }

    @Test fun unexpectedMixedMobileNamedWrapperKeepsProtectedWifi() {
        val wrapper = group("mobile_group"); root.addView(wrapper)
        val native = view("mobile_signal"); wrapper.addView(native)
        val wifi = view("wifi_combo"); wrapper.addView(wifi)
        apply(true)
        assertEquals(View.VISIBLE, wrapper.visibility)
        assertEquals(View.VISIBLE, wifi.visibility)
        assertEquals(View.GONE, native.visibility)
        apply(false)
        assertEquals(View.VISIBLE, native.visibility)
    }

    @Test fun signalInSiblingBranchStillDiscoveredWithoutHidingBatteryRow() {
        val left = LinearLayout(ctx); root.addView(left)
        val alt = view("mobile_signal_stack"); left.addView(alt)
        val right = LinearLayout(ctx); root.addView(right)
        val battery = view("battery"); right.addView(battery)
        apply(true)
        assertEquals(View.GONE, alt.visibility)
        assertEquals(View.VISIBLE, left.visibility)
        assertEquals(View.VISIBLE, battery.visibility)
    }

    @Test fun mobileDrawableIdentityDistinguishesUnknownNativeImageFromWifiAndTraffic() {
        assertTrue(NativeMobileCompat.isMobileSignalDrawableName("stat_sys_signal_five_4_small"))
        assertTrue(NativeMobileCompat.isMobileSignalDrawableName("stat_sys_signal_dual_3_2"))
        assertTrue(NativeMobileCompat.isMobileSignalDrawableName("stat_sys_signal_stacked"))
        assertFalse(NativeMobileCompat.isMobileSignalDrawableName("stat_sys_wifi_signal_4"))
        assertFalse(NativeMobileCompat.isMobileSignalDrawableName("stat_sys_signal_in"))
        assertFalse(NativeMobileCompat.isMobileSignalDrawableName("stat_sys_signal_flightmode"))
        assertFalse(NativeMobileCompat.isMobileSignalDrawableName("stat_sys_data_connected_5g"))
    }

}
