package io.github.odomu.honorduo

import io.github.odomu.honorduo.model.*
import org.junit.Assert.*
import org.junit.Test

class SpeedMeterTest {
    private val defaults = DecorSettings.Default
    private val meter = SpeedMeter()
    private fun snapshot(t: Long, up: Long, down: Long, net: Long = 1) =
        Counters(net, t, up * 1024, down * 1024)

    @Test fun unrelatedStylesAndSpeedFormattingDoNotRestartSampling() {
        val d = defaults.change(Decor.SpeedMode, 3).change(Decor.Interval, 5)
        for (option in listOf(Decor.BtShape, Decor.DockRadius, Decor.BatteryShape, Decor.SpeedMode,
                Decor.SpeedWeight, Decor.UnitGap, Decor.ArrowColor)) {
            assertTrue(option.name, d.sameSpeedSampling(d.change(option, 1)))
        }
        for (option in listOf(Decor.Interval, Decor.Network, Decor.HideSlow, Decor.Threshold, Decor.Delay)) {
            assertFalse(option.name, d.sameSpeedSampling(d.change(option, 1)))
        }
    }

    @Test fun speedWeightMigratesAndResetsWithoutChangingOtherOptions() {
        val key = Decor.SpeedWeight
        assertEquals(400, defaults[key])
        assertEquals(400, DecorSettings.read("speedBold=0")[key])
        val old = DecorSettings.read("speedMode=3;speedBold=1")
        assertEquals(700, old[key])
        assertEquals(400, DecorSettings.read("speedWeight=400;speedBold=1")[key])
        assertEquals(600, DecorSettings.read("speedBold=1;speedWeight=600")[key])
        for (weight in 100..900 step 100) {
            val saved = old.change(key, weight).encode()
            assertFalse(saved.contains("speedBold"))
            assertEquals(weight, DecorSettings.read(saved)[key])
        }
        assertEquals("speedMode=3", old.change(key, 400).encode())
    }

    @Test fun defaultIsNativeAndOptionsRoundTrip() {
        assertEquals(SpeedMode.Native, defaults.speedMode)
        val settings = defaults.change(Decor.SpeedMode, 3).change(Decor.Interval, 4)
        assertEquals(settings, DecorSettings.read(settings.encode()))
        assertEquals(SpeedMode.Stack, settings.speedMode)
    }

    @Test fun usesActualElapsedTimeAndResetsAfterNetworkChange() {
        assertNull(meter.sample(snapshot(0, 0, 0), defaults))
        assertEquals(Speed(320.0, 1280.0), meter.sample(snapshot(1500, 480, 1920), defaults))
        assertNull(meter.sample(snapshot(2000, 1000, 2000, 2), defaults))
        assertEquals(Speed(1.0, 2.0), meter.sample(snapshot(3000, 1001, 2002, 2), defaults))
    }

    @Test fun invalidCountersAndLongGapsCannotCreateSpikes() {
        meter.sample(snapshot(0, 10, 10), defaults)
        assertNull(meter.sample(snapshot(1000, 8, 10), defaults))
        assertNull(meter.sample(snapshot(5000, 90, 90), defaults))
        assertNull(meter.sample(snapshot(5000, 95, 95), defaults))
        assertNull(meter.sample(snapshot(6000, -1, 100), defaults))
        assertNull(meter.sample(snapshot(7000, 100, 110), defaults))
        assertNull(meter.sample(null, defaults))
        assertNull(meter.sample(snapshot(8000, 150, 150), defaults))
    }

    @Test fun quietRequiresBothDirectionsAndRecoversAtThreshold() {
        val config = defaults.change(Decor.HideSlow, 1)
        meter.sample(snapshot(0, 0, 0), config)
        assertNotNull(meter.sample(snapshot(1000, 4, 4), config))
        assertNotNull(meter.sample(snapshot(2000, 4, 4), config))
        assertNull(meter.sample(snapshot(3000, 4, 4), config))
        assertNotNull(meter.sample(snapshot(4000, 9, 4), config))
        assertNotNull(meter.sample(snapshot(5000, 9, 4), config))
        assertNotNull(meter.sample(snapshot(6000, 9, 14), config))
    }

    @Test fun directionIsStableAroundParity() {
        meter.sample(snapshot(0, 0, 0), defaults)
        assertTrue(meter.sample(snapshot(1000, 20, 10), defaults)!!.preferUp)
        assertTrue(meter.sample(snapshot(2000, 30, 21), defaults)!!.preferUp)
        assertFalse(meter.sample(snapshot(3000, 40, 34), defaults)!!.preferUp)
    }

    @Test fun unitsAndPrecision() {
        assertEquals("320" to "K", speedParts(320.0, defaults))
        assertEquals("1.25" to "M", speedParts(1280.0, defaults))
        assertEquals("0" to "K", speedParts(0.0, defaults))
        val full = defaults.change(Decor.ShortUnit, 0).change(Decor.Decimals, 2)
        assertEquals("1024.0" to "KB/s", speedParts(1024.0, full.change(Decor.SpeedUnit, 1)))
        assertEquals("0.5" to "MB/s", speedParts(512.0, full.change(Decor.SpeedUnit, 2)))
    }
}
