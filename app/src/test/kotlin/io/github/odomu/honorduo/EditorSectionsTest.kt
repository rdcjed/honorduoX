package io.github.odomu.honorduo

import io.github.odomu.honorduo.model.ModuleSettings
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.model.StatusAppearance
import io.github.odomu.honorduo.ui.control.ContentControl
import io.github.odomu.honorduo.ui.control.SettingsPart
import io.github.odomu.honorduo.ui.control.contentControlsFor
import io.github.odomu.honorduo.ui.control.slidersForEditor
import io.github.odomu.honorduo.ui.dialog.editorSections
import io.github.odomu.honorduo.ui.render.IconZones
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorSectionsTest {
    @Test fun sizeDialogsKeepAnimationAndLunarDependencies() {
        val settings = ModuleSettings.defaults().apply {
            enabled = true
            boltAnim = Prefs.BOLT_ANIM_OFF
            clockLunar = false
        }
        fun visible(part: SettingsPart): List<Int> {
            val appearance = StatusAppearance(settings)
            return slidersForEditor(part).filter { it.enabled(appearance) }.map { it.titleRes(appearance) }
        }
        val battery = visible(SettingsPart.Battery)
        val clock = visible(SettingsPart.Clock)
        assertTrue(R.string.bolt_speed_title !in battery)
        assertTrue(R.string.clock_lunar_gap_title !in clock)
        settings.boltAnim = Prefs.BOLT_ANIM_FLOW
        settings.clockLunar = true
        assertEquals(battery + R.string.bolt_speed_title, visible(SettingsPart.Battery))
        assertEquals(clock + R.string.clock_lunar_gap_title, visible(SettingsPart.Clock))
    }

    @Test fun controlCenterAndNotificationsHaveSeparateControls() {
        val controls = editorSections(SettingsPart.Shade)
        assertEquals(listOf(R.string.settings_group_panel), controls.keys.toList())
        assertEquals(listOf(ContentControl.ShadeHidePower, ContentControl.CcSliderLongPress),
            controls.getValue(R.string.settings_group_panel))
        val groups = editorSections(SettingsPart.Notifications)
        assertEquals(listOf(R.string.settings_group_calendar_weather, R.string.settings_group_notifications),
            groups.keys.toList())
        assertEquals(listOf(ContentControl.ShadeHideBell, ContentControl.ShadeHideChargeNotif,
            ContentControl.ShadeHideHotspotNotif, ContentControl.ShadeHideAdbNotif,
            ContentControl.HideHdVolte, ContentControl.HideHdVowifi),
            groups.getValue(R.string.settings_group_notifications))
        assertEquals(1, slidersForEditor(SettingsPart.Shade).size)
        assertTrue(slidersForEditor(SettingsPart.Notifications).isEmpty())
    }

    @Test fun smartCapsuleOwnsSizeAndNoScaleWithoutDuplicatingAppearanceRows() {
        assertEquals(listOf(ContentControl.CapsuleNoScale), contentControlsFor(SettingsPart.SmartCapsule))
        assertTrue(ContentControl.CapsuleNoScale !in contentControlsFor(SettingsPart.Appearance))
        val capsule = slidersForEditor(SettingsPart.SmartCapsule)
        assertEquals(2, capsule.size)
        assertTrue(slidersForEditor(SettingsPart.Appearance).none { it in capsule })
    }

    @Test fun eachSheetKeepsItsOwnControlsWithoutDuplicatingNestedRows() {
        val nested = setOf(
            ContentControl.BoltAnim, ContentControl.TempChargingOnly, ContentControl.CurrentUnit,
            ContentControl.CurrentPositive, ContentControl.BtBatteryStyle, ContentControl.ClockWeekdayFormat,
            ContentControl.ClockWeatherStyle, ContentControl.ShadeWeatherStyle, ContentControl.ShadeWeatherClick,
        )
        for (part in SettingsPart.entries.filterNot { it == SettingsPart.Appearance }) {
            val sections = editorSections(part)
            val original = contentControlsFor(part).filterNot { it in nested }
            val actual = sections.values.flatten()
            assertEquals(part.name, original.toSet(), actual.toSet())
            assertEquals(part.name, original.size, actual.size)
            if (part != SettingsPart.Shade) assertTrue(part.name, null !in sections)
        }
    }

    @Test fun bluetoothAndSpeedHaveDedicatedEditors() {
        assertEquals(SettingsPart.Bluetooth, SettingsPart.of(IconZones.Part.BT))
        assertEquals(
            setOf(ContentControl.BtBatteryMode, ContentControl.BtBatteryStyle,
                ContentControl.HideBluetoothIcon, ContentControl.BluetoothIconColor,
                ContentControl.BluetoothDeviceIconColor),
            contentControlsFor(SettingsPart.Bluetooth).toSet(),
        )
        assertEquals(listOf(ContentControl.NetworkSpeedPosition), contentControlsFor(SettingsPart.NetworkSpeed))
        assertEquals(1, slidersForEditor(SettingsPart.NetworkSpeed).size)
    }

    @Test fun relatedControlsShareTheSameHeading() {
        assertEquals(
            listOf(ContentControl.ShadeSeconds, ContentControl.ShadeLunar, ContentControl.ShadeWeather),
            editorSections(SettingsPart.Notifications).getValue(R.string.settings_group_calendar_weather),
        )
        val clock = editorSections(SettingsPart.Clock)
        val date = clock.getValue(R.string.settings_group_date)
        assertTrue(date.containsAll(listOf(ContentControl.ClockLunar, ContentControl.ClockDate, ContentControl.ClockWeekday)))
        val power = editorSections(SettingsPart.Readouts).getValue(R.string.settings_group_power)
        assertEquals(
            listOf(ContentControl.Power, ContentControl.RunningPower, ContentControl.Temperature,
                ContentControl.Current, ContentControl.Voltage),
            power,
        )
    }
}
