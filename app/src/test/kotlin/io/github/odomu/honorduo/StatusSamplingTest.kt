package io.github.odomu.honorduo

import android.app.Application
import android.content.Context
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.telephony.SubscriptionManager
import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager
import io.github.odomu.honorduo.hook.statusbar.StatusBarRowManager
import io.github.odomu.honorduo.hook.tracker.FpsTicker
import io.github.odomu.honorduo.hook.tracker.ScopeTracker
import io.github.odomu.honorduo.hook.tracker.BarVisibility
import io.github.odomu.honorduo.hook.tracker.BatteryPresence
import io.github.odomu.honorduo.model.ModuleConfig
import io.github.odomu.honorduo.model.ChargeMode
import io.github.odomu.honorduo.model.ModuleSettings
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.model.StatusState
import io.github.odomu.honorduo.model.StatusAppearance
import io.github.odomu.honorduo.ui.render.OutSignalRenderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.CellSignalStrengthLteBuilder
import org.robolectric.shadows.CellSignalStrengthNrBuilder
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowSubscriptionManager
import org.robolectric.shadows.SignalStrengthBuilder
import java.lang.ref.WeakReference
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], manifest = Config.NONE)
@LooperMode(LooperMode.Mode.PAUSED)
class StatusSamplingTest {
    @Test fun honorMilliampCounterKeepsSameUnitUntilFullAndAcrossDischarge() {
        val bm = RuntimeEnvironment.getApplication().getSystemService(BatteryManager::class.java)!!
        val battery = shadowOf(bm)
        battery.setIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY, 96)
        battery.setIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER, 9227)
        val units = BatteryPresence.CurrentUnits(true)
        assertEquals(14.33f, BatteryPresence.wattsOf(units.microamps(3183, bm), 4503), 0.01f)
        assertEquals(3183, BatteryPresence.CurrentUnits(false).microamps(3183, bm))
        battery.setIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER, Int.MIN_VALUE)
        for (raw in listOf(5, 1, 0, -1, -653)) assertEquals(raw * 1000, units.microamps(raw, bm))
        assertEquals(Int.MIN_VALUE, units.microamps(Int.MIN_VALUE, bm))
    }

    @Test fun standardAndMixedUnitCountersDoNotMagnifyMicroampReadings() {
        val bm = RuntimeEnvironment.getApplication().getSystemService(BatteryManager::class.java)!!
        val battery = shadowOf(bm)
        battery.setIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY, 96)
        battery.setIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER, 9_227_000)
        assertEquals(5000, BatteryPresence.CurrentUnits(true).microamps(5000, bm))
        battery.setIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER, 9227)
        val units = BatteryPresence.CurrentUnits(true)
        assertEquals(3_183_000, units.microamps(3_183_000, bm))
        assertEquals(5000, units.microamps(5000, bm))
    }

    @Test fun fullBatteryZeroAndTrickleCurrentCannotInheritFastChargeAverage() {
        val app = RuntimeEnvironment.getApplication()
        val battery = shadowOf(app.getSystemService(BatteryManager::class.java)!!)
        battery.setIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE, 5_000_000)
        for (ua in listOf(5_000, 8_000, 10_000, 1, 0, -1, -5_000)) {
            battery.setIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW, ua)
            val sampled = BatteryPresence.currentNow(app)
            assertEquals(ua, sampled)
            val watts = BatteryPresence.wattsOf(sampled, 4000)
            assertEquals(kotlin.math.abs(ua) * 0.000004f, watts, 0.000001f)
            assertEquals(ChargeMode.Normal, ChargeMode.Ultra.forPower(watts))
        }
        battery.setIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW, Int.MIN_VALUE)
        assertEquals(5_000_000, BatteryPresence.currentNow(app))
        battery.setIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE, Int.MIN_VALUE)
        assertTrue(BatteryPresence.wattsOf(BatteryPresence.currentNow(app), 4000).isNaN())
    }

    @Test
    fun currentAndPowerUseMicroampsEvenAtTheOldThreshold() {
        val previous = StatusState.sCurrentUa
        try {
            for (ua in listOf(0, 5_000, -8_000, 9_999, 10_000, 10_001, 11_000, 4_500_000)) {
                assertEquals(kotlin.math.abs(ua) * 4f / 1_000_000f, BatteryPresence.wattsOf(ua, 4000), 0.000001f)
            }
            StatusState.sCurrentUa = -8_000
            assertEquals("-8mA", StatusState.currentText(Prefs.CURRENT_UNIT_MA, false))
            assertEquals("8mA", StatusState.currentText(Prefs.CURRENT_UNIT_MA, true))
            StatusState.sCurrentUa = 10_000
            assertEquals("0.01A", StatusState.currentText(Prefs.CURRENT_UNIT_A, false))
            StatusState.sCurrentUa = StatusState.CURRENT_UNKNOWN
            assertEquals(null, StatusState.currentText(Prefs.CURRENT_UNIT_MA, false))
            assertTrue(BatteryPresence.wattsOf(StatusState.CURRENT_UNKNOWN, 4000).isNaN())
            assertTrue(BatteryPresence.wattsOf(8000, 0).isNaN())
        } finally {
            StatusState.sCurrentUa = previous
        }
    }

    @Before
    fun resetSettings() {
        // Robolectric clears the looper between tests, but these Kotlin objects
        // can outlive it. Cancel pending polls before publishing fresh settings.
        BarVisibility.update(false)
        ModuleConfig::class.java.getDeclaredMethod("publish", ModuleSettings::class.java)
            .apply { isAccessible = true }
            .invoke(ModuleConfig, ModuleSettings())
    }

    @Test
    fun airplaneModeHandsAllTenStackedStylesBackToSystemAndRemountsThem() {
        val app = RuntimeEnvironment.getApplication()
        val mode = android.provider.Settings.Global.AIRPLANE_MODE_ON
        val resolver = app.contentResolver
        val original = android.provider.Settings.Global.getInt(resolver, mode, 0)
        val styles = (Prefs.STACK_STYLE_DOTS..Prefs.STACK_STYLE_DIAMOND).map { style ->
            StatusAppearance(ModuleSettings.defaults().apply {
                enabled = true
                showMobileIndicator = true
                signalMode = Prefs.SIGNAL_OUT_RING
                stackedSignal = true
                screenshotSignal = style != Prefs.STACK_STYLE_DOTS
                stackStyle = style
            })
        }
        StatusState.observeAirplaneMode(app)
        try {
            for (flag in listOf(0, 1, 0)) {
                android.provider.Settings.Global.putInt(resolver, mode, flag)
                shadowOf(Looper.getMainLooper()).idle()
                for (style in styles) assertEquals(flag == 0, style.drawsStackedSignal())
            }
        } finally {
            android.provider.Settings.Global.putInt(resolver, mode, original)
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun missingReadingsNeverMoveAcrossRowsOrBorrowAnotherCardsLevel() {
        val reading = IntArray(2)
        fun rows(only: Boolean, slot: Int, first: Int, second: Int, sims: Int = 2): List<Int> {
            OutSignalRenderer.outSignalLevels(only, 4, intArrayOf(first, second), slot, sims, reading)
            return reading.toList()
        }
        assertEquals(listOf(-1, -1), rows(true, 1, 3, -1))
        assertEquals(listOf(-1, -1), rows(true, 0, -1, 2))
        assertEquals(listOf(0, -1), rows(true, 1, 3, 0))
        assertEquals(listOf(2, -1), rows(true, 1, 4, 2))
        assertEquals(listOf(0, 3), rows(false, 1, -1, 3))
        assertEquals(listOf(2, 0), rows(false, 0, 2, -1))
        assertEquals(listOf(3, -1), rows(false, 1, -1, 3, sims = 1))
        assertTrue(StatusState.placedSignalLevel(1, intArrayOf(3, -1), 3) < 0)
    }

    @Test
    fun simFailuresDoNotPublishPartialStateOrReuseAReplacedCard() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(android.Manifest.permission.READ_PHONE_STATE)
        val tm = app.getSystemService(TelephonyManager::class.java)!!
        val subs = app.getSystemService(SubscriptionManager::class.java)!!
        val manager = TelephonyManager::class.java.getDeclaredConstructor(Context::class.java, Int::class.javaPrimitiveType)
            .apply { isAccessible = true }
        fun card(id: Int, slot: Int) = ShadowSubscriptionManager.SubscriptionInfoBuilder.newBuilder()
            .setId(id).setSimSlotIndex(slot).buildSubscriptionInfo()
        fun signal(id: Int, dbm: Int?) {
            val sub = manager.newInstance(app, id)
            shadowOf(tm).setTelephonyManagerForSubscriptionId(id, sub)
            if (dbm != null) {
                val lte = CellSignalStrengthLteBuilder.newBuilder().setRsrp(dbm).build()
                shadowOf(sub).setSignalStrength(SignalStrengthBuilder.newBuilder().setCellSignalStrengths(listOf(lte)).build())
            }
        }
        val sample = StatusState.Companion.javaClass.getDeclaredMethod("sampleSims", Context::class.java)
            .apply { isAccessible = true }
        fun poll(context: Context = app) { sample.invoke(StatusState.Companion, context) }
        val first = card(18, 0)
        val second = card(23, 1)
        shadowOf(subs).setActiveSubscriptionInfos(first, second)
        ShadowSubscriptionManager.setDefaultDataSubscriptionId(23)
        signal(18, -81)
        signal(23, -102)
        poll()
        assertEquals("-102dBm", StatusState.signalText())
        val before = StatusState.sSlotLevels.toList()
        val outage = object : android.content.ContextWrapper(app) {
            override fun getSystemService(name: String): Any? {
                if (name == Context.TELEPHONY_SERVICE) error("Radio unavailable")
                return super.getSystemService(name)
            }
        }
        poll(outage)
        assertEquals(1, StatusState.sDataSlot)
        assertEquals(before, StatusState.sSlotLevels.toList())
        assertEquals("-102dBm", StatusState.signalText())
        shadowOf(Looper.getMainLooper()).idleFor(5, TimeUnit.SECONDS)
        poll(outage)
        assertEquals(-1, StatusState.sDataSlot)
        assertEquals(null, StatusState.signalText())
        assertTrue(StatusState.slotHasRow(1, -1))
        poll()
        assertEquals("-102dBm", StatusState.signalText())
        shadowOf(app).denyPermissions(android.Manifest.permission.READ_PHONE_STATE)
        poll()
        assertEquals(null, StatusState.signalText())
        shadowOf(app).grantPermissions(android.Manifest.permission.READ_PHONE_STATE)
        poll()
        assertEquals("-102dBm", StatusState.signalText())
        signal(23, null)
        poll()
        assertEquals("-102dBm", StatusState.signalText())
        ShadowSubscriptionManager.setDefaultDataSubscriptionId(18)
        poll()
        assertEquals("-81dBm", StatusState.signalText())
        ShadowSubscriptionManager.setDefaultDataSubscriptionId(23)
        poll()
        assertEquals("-102dBm", StatusState.signalText())
        shadowOf(Looper.getMainLooper()).idleFor(5, TimeUnit.SECONDS)
        poll()
        assertEquals(null, StatusState.signalText())
        signal(23, -95)
        poll()
        assertEquals("-95dBm", StatusState.signalText())
        signal(24, null)
        shadowOf(subs).setActiveSubscriptionInfos(first, card(24, 1))
        ShadowSubscriptionManager.setDefaultDataSubscriptionId(24)
        poll()
        StatusState.sMobileLevel = 4
        assertEquals(-1, StatusState.dataSimSignalLevel())
        assertEquals(null, StatusState.signalText())
        assertTrue(StatusState.slotHasRow(1, -1))
        shadowOf(subs).setActiveSubscriptionInfos(first)
        ShadowSubscriptionManager.setDefaultDataSubscriptionId(18)
        poll()
        assertFalse(StatusState.slotHasRow(1, -1))
        assertEquals("-81dBm", StatusState.signalText())
        val mode = android.provider.Settings.Global.AIRPLANE_MODE_ON
        val resolver = app.contentResolver
        val original = android.provider.Settings.Global.getInt(resolver, mode, 0)
        try {
            android.provider.Settings.Global.putInt(resolver, mode, 1)
            poll()
            assertEquals(null, StatusState.signalText())
            assertEquals(-1, StatusState.sDataSlot)
            assertFalse(StatusState.slotHasRow(0, -1))
        } finally {
            android.provider.Settings.Global.putInt(resolver, mode, original)
            poll()
        }
        assertEquals("-81dBm", StatusState.signalText())
    }

    @Test
    fun mixedNetworksFollowSlotsEvenWhenTheDefaultManagerReportsTheOtherCard() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(android.Manifest.permission.READ_PHONE_STATE)
        val tm = app.getSystemService(TelephonyManager::class.java)!!
        val subs = app.getSystemService(SubscriptionManager::class.java)!!
        val manager = TelephonyManager::class.java.getDeclaredConstructor(Context::class.java, Int::class.javaPrimitiveType)
            .apply { isAccessible = true }
        val first = manager.newInstance(app, 8)
        val second = manager.newInstance(app, 3)
        fun card(id: Int, slot: Int) = ShadowSubscriptionManager.SubscriptionInfoBuilder.newBuilder()
            .setId(id).setSimSlotIndex(slot).buildSubscriptionInfo()
        shadowOf(subs).setActiveSubscriptionInfos(card(3, 1), card(8, 0))
        shadowOf(tm).setTelephonyManagerForSubscriptionId(8, first)
        shadowOf(tm).setTelephonyManagerForSubscriptionId(3, second)
        shadowOf(tm).setDataNetworkType(TelephonyManager.NETWORK_TYPE_LTE)
        val state = StatusState(android.view.View(app))
        val sample = StatusState.Companion.javaClass.getDeclaredMethod("sampleSims", Context::class.java)
            .apply { isAccessible = true }
        fun check(dataId: Int, slot0: Int, slot1: Int, top: String, bottom: String) {
            ShadowSubscriptionManager.setDefaultDataSubscriptionId(dataId)
            shadowOf(first).setDataNetworkType(slot0)
            shadowOf(second).setDataNetworkType(slot1)
            sample.invoke(StatusState.Companion, app)
            state.refresh()
            assertEquals(listOf(top, bottom), state.slotTypes.toList())
            assertEquals(if (dataId == 8) top else bottom, state.mobileType)
        }
        val nr = TelephonyManager.NETWORK_TYPE_NR
        val lte = TelephonyManager.NETWORK_TYPE_LTE
        check(8, nr, lte, "5G", "4G")
        check(3, nr, lte, "5G", "4G")
        check(3, lte, nr, "4G", "5G")
        check(8, nr, nr, "5G", "5G")
        check(8, lte, lte, "4G", "4G")
        StatusState.noteDisplayInfo(1, 3, lte, TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA)
        shadowOf(Looper.getMainLooper()).idle()
        check(8, lte, lte, "4G", "5G")
        StatusState.setSlotType(1, "5GA")
        check(8, lte, lte, "4G", "5GA")
        StatusState.noteDisplayInfo(1, 3, lte, TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NONE)
        shadowOf(Looper.getMainLooper()).idle()
        check(8, lte, lte, "4G", "4G")
        // Modern SystemUI receives NR for slot 0 even if the manager still returns LTE.
        StatusState.noteDisplayInfo(-1, 8, nr, 0, modern = true)
        StatusState.noteDisplayInfo(0, 8, lte, 0)
        // A late update for the old SIM must not evict the active card's NR override.
        StatusState.noteDisplayInfo(0, 999, lte, 0, modern = true)
        shadowOf(Looper.getMainLooper()).idle()
        check(3, lte, lte, "5G", "4G")
        StatusState.noteDisplayInfo(-1, 8, TelephonyManager.NETWORK_TYPE_UNKNOWN, 0, modern = true)
        shadowOf(Looper.getMainLooper()).idle()
        check(8, TelephonyManager.NETWORK_TYPE_UNKNOWN, lte, "", "4G")
        StatusState.noteDisplayInfo(-1, 8, lte, 0, modern = true)
        shadowOf(Looper.getMainLooper()).idle()
        check(3, lte, lte, "4G", "4G")
        StatusState.noteDisplayInfo(-1, 8, nr, 0, modern = true)
        shadowOf(Looper.getMainLooper()).idle()
        shadowOf(subs).setActiveSubscriptionInfos(card(8, 0))
        check(8, nr, lte, "5G", "")
        shadowOf(subs).setActiveSubscriptionInfos(card(8, 0), card(3, 1))
        check(8, nr, TelephonyManager.NETWORK_TYPE_UNKNOWN, "5G", "")
    }

    @Test
    fun signalStrengthAndIconRefinementsMatchTheNetworkFamily() {
        val lte = CellSignalStrengthLteBuilder.newBuilder().setRsrp(-84).build()
        val nr = CellSignalStrengthNrBuilder.newBuilder().setSsRsrp(-94).build()
        assertEquals(-94, StatusState.signalDbm(listOf(lte, nr), "5G"))
        assertEquals(-84, StatusState.signalDbm(listOf(nr, lte), "4G+"))
        assertEquals(-84, StatusState.signalDbm(listOf(lte), "5G"))
        assertEquals(null, StatusState.signalDbm(emptyList(), "5G"))
        assertEquals("5G+", StatusState.typeOfName("stat_sys_data_connected_5g_plus_cust"))
        assertEquals("5GA", StatusState.typeOfName("stat_sys_data_connected_5ga"))
        assertEquals("4G+", StatusState.typeOfName("stat_sys_data_fully_connected_4glte_plus"))
    }

    @Test
    fun signalChangesAfterCollapseWithoutFpsOrBatteryOrBarChanges() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(android.Manifest.permission.READ_PHONE_STATE)
        val tm = app.getSystemService(TelephonyManager::class.java)!!
        val subs = app.getSystemService(SubscriptionManager::class.java)!!
        ShadowSubscriptionManager.setDefaultDataSubscriptionId(5)
        shadowOf(subs).setActiveSubscriptionInfos(
            ShadowSubscriptionManager.SubscriptionInfoBuilder.newBuilder().setId(5).setSimSlotIndex(0)
                .buildSubscriptionInfo(),
        )
        shadowOf(tm).setTelephonyManagerForSubscriptionId(5, tm)
        fun signal(dbm: Int) {
            val lte = CellSignalStrengthLteBuilder.newBuilder().setRsrp(dbm).build()
            shadowOf(tm).setSignalStrength(
                SignalStrengthBuilder.newBuilder().setCellSignalStrengths(listOf(lte)).build(),
            )
        }
        setConfig {
            enabled = true
            effectiveScope = Prefs.SCOPE_BIT_CC or Prefs.SCOPE_BIT_SHADE
            perfSignal = true
            perfFps = false
            screenshotSignal = false
            stackedSignal = false
        }
        val field = StatusState::class.java.getDeclaredField("sContextRef").apply { isAccessible = true }
        val previous = field.get(null)
        field.set(null, WeakReference(app))
        StatusState::class.java.getDeclaredField("sSimsDueAt").apply { isAccessible = true }.setLong(null, 0L)
        val main = shadowOf(Looper.getMainLooper())
        try {
            signal(-89)
            BarVisibility.update(true)
            val state = StatusState.Companion
            state.javaClass.getDeclaredMethod("startDataActivityTracking", Context::class.java)
                .apply { isAccessible = true }.invoke(state, app)
            val handler = privateField(StatusState::class.java, "sMainHandler") as Handler
            assertTrue(handler.hasCallbacks(privateField(StatusState::class.java, "dataActivityTick") as Runnable))
            main.idle()
            assertEquals("-89dBm", StatusState.signalText())
            ScopeTracker.onPanelType(1)
            signal(-90)
            main.idleFor(2100, TimeUnit.MILLISECONDS)
            assertEquals("-89dBm", StatusState.signalText())
            ScopeTracker.onPanelType(0)
            main.idle()
            assertEquals("-90dBm", StatusState.signalText())
            signal(-91)
            main.idleFor(2100, TimeUnit.MILLISECONDS)
            assertEquals("-91dBm", StatusState.signalText())
        } finally {
            setConfig { enabled = false }
            ScopeTracker.onPanelType(0)
            StatusState.onDataActivityDemandChanged()
            field.set(null, previous)
        }
    }

    @Test
    fun excludedPanelsResumeLeftReadoutsEvenIfTheNativeRowNeverHid() {
        val context = RuntimeEnvironment.getApplication()
        val state = StatusState.Companion
        val main = shadowOf(Looper.getMainLooper())
        setConfig {
            enabled = true
            effectiveScope = Prefs.SCOPE_BIT_CC or Prefs.SCOPE_BIT_SHADE
            leftReadouts = 36864
            perfSignal = true
            perfFps = true
            showMobileIndicator = false
            screenshotSignal = false
            stackedSignal = false
            perfRunning = true
            perfTemp = true
        }
        assertTrue(ModuleConfig.appearance().readoutOnLeft(Prefs.PART_FPS))
        assertTrue(ModuleConfig.appearance().readoutOnLeft(Prefs.PART_SIGNAL))
        BarVisibility.update(true)
        ShadowChoreographer.setPaused(true)
        FpsTicker.start(context)
        state.javaClass.getDeclaredMethod("startDataActivityTracking", Context::class.java)
            .apply { isAccessible = true }.invoke(state, context)
        fun checkPolling(fps: Boolean, signal: Boolean) {
            main.idle()
            val fpsHandler = privateField(FpsTicker::class.java, "main") as Handler
            val radioHandler = privateField(StatusState::class.java, "sMainHandler") as Handler
            assertEquals(fps, fpsHandler.hasCallbacks(privateField(FpsTicker::class.java, "pollRunnable") as Runnable))
            assertEquals(fps, privateField(FpsTicker::class.java, "callbackRunning"))
            assertEquals(signal, radioHandler.hasCallbacks(privateField(StatusState::class.java, "dataActivityTick") as Runnable))
            assertFalse(privateField(StatusState::class.java, "dataActivityListenerAttempted") as Boolean)
        }
        try {
            checkPolling(true, true)
            ScopeTracker.onPanelType(3) // A banner leaves the underlying status bar visible.
            assertFalse(StatusBarRowManager.suppressed)
            checkPolling(true, true)
            for (panel in listOf(1, 2, 4, 1)) {
                ScopeTracker.onPanelType(panel)
                assertTrue(StatusBarRowManager.suppressed)
                checkPolling(false, false)
                ScopeTracker.onPanelType(0)
                assertFalse(StatusBarRowManager.suppressed)
                checkPolling(true, true)
            }
            ScopeTracker.onPanelType(1)
            BarVisibility.update(false)
            ScopeTracker.onPanelType(0)
            checkPolling(false, false)
            BarVisibility.update(true)
            checkPolling(true, true)
            setConfig { perfFps = false }
            FpsTicker.onDemandChanged()
            checkPolling(false, true)
        } finally {
            setConfig { enabled = false }
            ScopeTracker.onPanelType(0)
            BarVisibility.update(true)
            FpsTicker.onDemandChanged()
            StatusState.onDataActivityDemandChanged()
            ShadowChoreographer.setPaused(false)
        }
    }

    @Test
    fun trafficPollIsCancelledWhenHiddenAndOnlyRestartsForVisibleArrows() {
        BarVisibility.update(true)
        val state = StatusState.Companion
        val context = RuntimeEnvironment.getApplication()
        val handler = privateField(StatusState::class.java, "sMainHandler") as Handler
        val tick = privateField(StatusState::class.java, "dataActivityTick") as Runnable
        setConfig {
            enabled = true
            screenshotSignal = false
            signalMode = Prefs.SIGNAL_OUT_RING
            stackedSignal = true
            showMobileActivity = false
        }
        state.javaClass.getDeclaredMethod("startDataActivityTracking", Context::class.java)
            .apply { isAccessible = true }
            .invoke(state, context)
        try {
            assertFalse(handler.hasCallbacks(tick))
            setConfig { showMobileActivity = true }
            StatusState.onDataActivityDemandChanged()
            assertTrue(handler.hasCallbacks(tick))

            BarVisibility.update(false)
            assertFalse(handler.hasCallbacks(tick))
            BarVisibility.update(true)
            assertTrue(handler.hasCallbacks(tick))

            setConfig { showMobileActivity = false }
            StatusState.onDataActivityDemandChanged()
            assertFalse(handler.hasCallbacks(tick))
            setConfig { screenshotSignal = true }
            StatusState.onDataActivityDemandChanged()
            assertTrue(handler.hasCallbacks(tick))
        } finally {
            setConfig { enabled = false }
            StatusState.onDataActivityDemandChanged()
            BarVisibility.update(true)
        }
    }

    @Test
    fun bluetoothAndSignalReadoutsDoNotScheduleBatterySampling() {
        BarVisibility.update(true)
        val handler = privateField(BatteryPresence::class.java, "main") as Handler
        val tick = privateField(BatteryPresence::class.java, "watchdogTick") as Runnable
        setConfig {
            enabled = true
            btBatteryMode = Prefs.BT_BATTERY_DIGIT
            perfSignal = true
        }
        BatteryPresence.start(RuntimeEnvironment.getApplication())
        try {
            assertFalse(handler.hasCallbacks(tick))
            setConfig { perfVoltage = true }
            BatteryPresence.onVisibilityChanged()
            assertTrue(handler.hasCallbacks(tick))

            BarVisibility.update(false)
            assertFalse(handler.hasCallbacks(tick))
            BarVisibility.update(true)
            assertTrue(handler.hasCallbacks(tick))

            setConfig { perfVoltage = false }
            BatteryPresence.onVisibilityChanged()
            assertFalse(handler.hasCallbacks(tick))
        } finally {
            setConfig { enabled = false }
            BatteryPresence.onVisibilityChanged()
            BarVisibility.update(true)
        }
    }

    @Test
    fun capsuleLayoutsPreserveSharedGroupOffsetUntilProtectionIsDisabled() {
        setConfig { enabled = true; antiBurnIn = true; screenshotSignal = true }
        val host = object : android.widget.LinearLayout(RuntimeEnvironment.getApplication()) {
            override fun isShown() = true
        }
        val row = StatusBarRowManager.Row(host, host, host, StatusState(host))
        val signal = io.github.odomu.honorduo.ui.view.OutSignalView(host.context)
        host.addView(signal)
        row.signal = signal
        @Suppress("UNCHECKED_CAST")
        val rows = privateField(StatusBarRowManager::class.java, "ROWS") as MutableList<StatusBarRowManager.Row>
        rows.add(row)
        try {
            BarVisibility.update(true)
            row.updateBurnIn(ModuleConfig.appearance())
            shadowOf(Looper.getMainLooper()).idleFor(Prefs.BURN_IN_INTERVAL_MS, TimeUnit.MILLISECONDS)
            val step = host.resources.displayMetrics.density
            assertEquals(step, host.translationX, 0f)
            assertEquals(0f, signal.translationX, 0f)
            repeat(20) { StatusBarRowManager.applyCapsuleVisibility(row, 0) }
            assertEquals(step, host.translationX, 0f)
            assertEquals(0f, signal.translationX, 0f)
            StatusBarRowManager.applyCapsuleVisibility(row, 100)
            assertEquals(0f, signal.alpha, 0f)
            StatusBarRowManager.applyCapsuleVisibility(row, 0)
            assertEquals(1f, signal.alpha, 0f)
            assertEquals(step, host.translationX, 0f)
            assertEquals(0f, signal.translationX, 0f)
            assertEquals(0f, signal.translationY, 0f)
            setConfig { antiBurnIn = false }
            row.updateBurnIn(ModuleConfig.appearance())
            assertEquals(0f, signal.translationX, 0f)
            assertEquals(0f, host.translationX, 0f)
        } finally {
            rows.remove(row)
            row.cancelBurnIn()
        }
    }

    @Test
    fun repeatedLayoutsKeepOneBurnInDeadlineAndPauseWhenHidden() {
        setConfig { enabled = true; antiBurnIn = true }
        val host = object : android.widget.LinearLayout(RuntimeEnvironment.getApplication()) {
            override fun isShown() = true
        }
        val row = StatusBarRowManager.Row(host, host, host, StatusState(host))
        val main = shadowOf(Looper.getMainLooper())
        val period = Prefs.BURN_IN_INTERVAL_MS
        try {
            BarVisibility.update(true)
            repeat(30) {
                row.updateBurnIn(ModuleConfig.appearance())
                main.idleFor(period / 30, TimeUnit.MILLISECONDS)
            }
            assertEquals(1, row.burnInIndex)
            main.idleFor(period, TimeUnit.MILLISECONDS)
            assertEquals(2, row.burnInIndex)
            BarVisibility.update(false)
            row.updateBurnIn(ModuleConfig.appearance())
            main.idleFor(period, TimeUnit.MILLISECONDS)
            assertEquals(2, row.burnInIndex)
            BarVisibility.update(true)
            row.updateBurnIn(ModuleConfig.appearance())
            main.idleFor(period, TimeUnit.MILLISECONDS)
            assertEquals(3, row.burnInIndex)
            setConfig { antiBurnIn = false }
            row.updateBurnIn(ModuleConfig.appearance())
            assertEquals(0, row.burnInIndex)
        } finally {
            row.cancelBurnIn()
            BarVisibility.update(true)
        }
    }

    private fun setConfig(change: ModuleSettings.() -> Unit) {
        val settings = ModuleConfig.get().copy().apply(change)
        ModuleConfig::class.java.getDeclaredMethod("publish", ModuleSettings::class.java)
            .apply { isAccessible = true }
            .invoke(ModuleConfig, settings)
    }

    private fun privateField(owner: Class<*>, name: String): Any? =
        owner.getDeclaredField(name).apply { isAccessible = true }.get(null)
}
