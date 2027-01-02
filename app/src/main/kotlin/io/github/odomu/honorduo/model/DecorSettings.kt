package io.github.odomu.honorduo.model

/** Fixed keys keep older backups readable when new appearance controls are added. */
internal enum class Decor(val key: String, val default: Int = 0, val range: IntRange = 0..1) {
    BtShape("btShape", 0, 0..11), BtSize("btSize", 100, 50..100),
    BtDeviceShape("btDeviceShape", 0, 0..BluetoothStyles.CANDY),
    BtDeviceSize("btDeviceSize", 100, 50..100), BtConnected("btConnected"),
    BtConnectedColor("btConnectedColor", Prefs.ICON_COLOR_SKY_BLUE, 0..Prefs.ICON_COLOR_MAX),
    BtAlert("btAlert"), BtThreshold("btThreshold", 20, 1..50),
    BtAlertColor("btAlertColor", Prefs.ICON_COLOR_RED, 0..Prefs.ICON_COLOR_MAX),
    WifiThemeColors("wifiThemeColors", 1),
    SpeedMode("speedMode", 0, 0..5), DownloadFirst("downloadFirst"), Arrow("arrow", 0, 0..2),
    SpeedUnit("speedUnit", 0, 0..2), ShortUnit("shortUnit", 1), Decimals("decimals", 0, 0..3),
    UnitSize("unitSize", 80, 50..120), SpeedWeight("speedWeight", 400, 100..900), LineGap("lineGap", 1, 0..6),
    UnitGap("unitGap", 0, 0..6), Align("align", 2, 0..2),
    UpColor("upColor", 0, 0..Prefs.ICON_COLOR_MAX), DownColor("downColor", 0, 0..Prefs.ICON_COLOR_MAX),
    ArrowColor("arrowColor", 0, 0..Prefs.ICON_COLOR_MAX),
    Interval("interval", 1, 1..5), HideSlow("hideSlow"), Threshold("threshold", 5, 1..100),
    Delay("delay", 3, 1..15), Network("network", 0, 0..2),
    Dock("dock"), DockHeight("dockHeight", 64, 40..100), DockWidth("dockWidth", 94, 70..100),
    DockRadius("dockRadius", 30, 0..50), DockTransparency("dockTransparency", 68, 0..100),
    DockColumns("dockColumns", 0, 0..6), DockRows("dockRows", 1, 1..2),
    DockSingleColumns("dockSingleColumns", 0, 0..3),
    DockDoubleHeight("dockDoubleHeight", 136, 112..144),
    DockHideSearch("dockHideSearch"), DockDoubleHideSearch("dockDoubleHideSearch", 1),
    DockAutoHeight("dockAutoHeight", 1), DockGapX("dockGapX", 0, 0..24), DockGapY("dockGapY", 0, 0..24),
    DockOffset("dockOffset", 0, 0..48), DockIcons("dockIcons", 100, 75..100),
    DockFill("dockFill", 0, 0..Prefs.ICON_COLOR_MAX), DockGradient("dockGradient", 0, 0..3),
    DockEnd("dockEnd", Prefs.ICON_COLOR_PURPLE, 0..Prefs.ICON_COLOR_MAX),
    DockOutline("dockOutline", 0, 0..4), DockEdge("dockEdge", 0, 0..Prefs.ICON_COLOR_MAX),
    DockEdgeAlpha("dockEdgeAlpha", 55, 0..100),
    BatteryShape("batteryShape", 0, 0..13), BatteryFollowSystem("batteryFollowSystem"),
    Bar("bar"), Thickness("thickness", 3, 1..8), Opacity("opacity", 100, 0..100),
    Bottom("bottom"), Direction("direction", 0, 0..2), ChargingOnly("chargingOnly"),
    BarColor("barColor", Prefs.ICON_COLOR_SKY_BLUE, 0..Prefs.ICON_COLOR_MAX),
    ChargeColors("chargeColors"),
    Normal("normal", Prefs.ICON_COLOR_GREEN, 0..Prefs.ICON_COLOR_MAX),
    Fast("fast", Prefs.ICON_COLOR_SKY_BLUE, 0..Prefs.ICON_COLOR_MAX),
    Super("super", Prefs.ICON_COLOR_ORANGE, 0..Prefs.ICON_COLOR_MAX),
    Ultra("ultra", Prefs.ICON_COLOR_RED, 0..Prefs.ICON_COLOR_MAX),
    Bypass("bypass", Prefs.ICON_COLOR_PURPLE, 0..Prefs.ICON_COLOR_MAX),
    TwoRows("twoRows"), Columns("columns", 4, 2..8), Size("size", 90, 30..100),
    GapX("gapX", 1, 0..6), GapY("gapY", 1, 0..4), VerticalFirst("verticalFirst"),
    OverflowDot("overflowDot", 1), Colored("colored"),
    HidePowerSaveIcon("hideSaver"),
    DesktopIconsEnabled("deskEnabled", -1, -1..1),
    DesktopIconSize("deskIcon", 100, 60..130),
    GlobalIconCorners("iconCorners"), GlobalIconRadius("iconRadiusPct", 0, 0..100),
    DesktopLabelSize("deskText", 100, 70..130),
    DesktopLabelWeight("deskWeight", 0, 0..900), DesktopHideLabel("deskHide"),
    DesktopLabelGap("deskGap", 0, -8..12),
    FolderSurface("folderSurface"), FolderRadius("folderRadius", 18, 0..48),
    FolderTransparency("folderTransparency", 35, 0..100),
    // Existing folder profiles applied both sliders whenever the surface was enabled.
    FolderRadiusEnabled("folderRoundOn", 1), FolderTransparencyEnabled("folderFadeOn", 1),
    FolderBackground("folderBg", 0, 0..4), FolderStart("folderStart", 0x173B77, 0..0xffffff),
    FolderEnd("folderEnd", 0x592A86, 0..0xffffff),
    WidgetEnabled("widgetEnabled", -1, -1..1),
    WidgetRadiusEnabled("widgetRadiusEnabled"), WidgetRadius("widgetRadius", 20, 0..40),
    BoardEnabled("boardEnabled", -1, -1..1),
    BoardRadiusEnabled("boardRadiusEnabled"), BoardRadius("boardRadius", 20, 0..40),
    BoardTransparencyEnabled("boardTransparencyEnabled"), BoardTransparency("boardTransparency", 0, 0..100),
    BoardBackground("boardBackground", 0, 0..4), BoardStart("boardStart", 0x173B77, 0..0xffffff),
    BoardEnd("boardEnd", 0x592A86, 0..0xffffff),
    WidgetTransparencyEnabled("widgetTransparencyEnabled"), WidgetTransparency("widgetTransparency", 0, 0..100),
    WidgetBackground("widgetBackground", 0, 0..4), WidgetStart("widgetStart", 0x173B77, 0..0xffffff),
    WidgetEnd("widgetEnd", 0x592A86, 0..0xffffff),
    BarInk("barInk", 0, 0..3), BarShadow("barShadow", 0, 0..8),
    BarBackdrop("barBackdrop", 0, 0..2), BarOpacity("barOpacity", 30, 0..100),
    BarFill("barFill", Prefs.ICON_COLOR_BLACK, 0..Prefs.ICON_COLOR_MAX),
    PanelBackdrop("panelBackdrop", 0, 0..3), PanelOpacity("panelOpacity", 40, 0..100),
    PanelStart("panelStart", 0x173B77, 0..0xffffff), PanelEnd("panelEnd", 0x592A86, 0..0xffffff),
    PanelColumns("panelColumns", 0, 0..3), PanelSurface("panelSurface"),
    PanelRadius("panelRadius", 20, 0..48), PanelTransparency("panelTransparency", 20, 0..100),
    TileMonochrome("tileMono"), TileMonoColor("tileMonoColor", Prefs.ICON_COLOR_SYSTEM, 0..Prefs.ICON_COLOR_MAX),
    TileHideLabel("tileHideLabel"),
    BadgeStyle("badgeStyle", 0, 0..BADGE_CUSTOM),
    BadgeDesign("badgeDesign", 0, BadgePattern.entries.indices),
    BadgeSize("badgeSize", 100, 50..120),
    AnimScale("animScale", 100, 50..150),
    ShadeTransparency("shadeTransparency", 0, 0..100),
    ShadeTint("shadeTint"), ShadeColor("shadeColor", 0x173B77, 0..0xffffff),
    ShadeOpacity("shadeOpacity", 40, 0..100),
    ShadeCardStyle("shadeCardStyle"), ShadeCardRadius("shadeCardRadius", 20, 0..48),
    ShadeCardTransparency("shadeCardTransparency", 0, 0..100),
}

@ConsistentCopyVisibility
internal data class DecorSettings private constructor(private val values: Map<Decor, Int>) {
    operator fun get(option: Decor): Int = values[option] ?: option.default
    fun on(option: Decor): Boolean {
        val value = get(option)
        if (value != -1) return value == 1
        // Older profiles have no group switches. Only inherit active overrides
        // until the user explicitly enables or disables the group.
        return when (option) {
            Decor.DesktopIconsEnabled -> get(Decor.DesktopIconSize) != 100 || on(Decor.GlobalIconCorners) ||
                get(Decor.DesktopLabelSize) != 100 || get(Decor.DesktopLabelWeight) != 0 ||
                on(Decor.DesktopHideLabel) || get(Decor.DesktopLabelGap) != 0
            Decor.WidgetEnabled -> on(Decor.WidgetRadiusEnabled) || on(Decor.WidgetTransparencyEnabled) ||
                get(Decor.WidgetBackground) != 0
            Decor.BoardEnabled -> on(Decor.BoardRadiusEnabled) || on(Decor.BoardTransparencyEnabled) ||
                get(Decor.BoardBackground) != 0
            else -> false
        }
    }

    val desktopIconStyle: DecorSettings
        get() = if (on(Decor.DesktopIconsEnabled)) this else Default

    val iconRadiusPercent: Int
        get() = if (on(Decor.GlobalIconCorners)) get(Decor.GlobalIconRadius) else -1

    // Resetting the last customized slider in an older profile must not
    // collapse the dialog or switch off the group the user is still editing.
    fun edit(option: Decor, value: Int): DecorSettings {
        val next = change(option, value)
        for (group in desktopGroups) {
            if (next[group] == -1 && on(group) && !next.on(group)) return next.change(group, 1)
        }
        return next
    }

    fun change(option: Decor, value: Int): DecorSettings {
        val next = value.coerceIn(option.range)
        // Apply both options in one preferences update. Reading a backup or
        // editing an already active two-row layout keeps a manual override.
        if (option == Decor.DockRows && next == 2 && this[option] != 2) {
            return DecorSettings((values - Decor.DockDoubleHideSearch) + (option to next))
        }
        return DecorSettings(if (next == option.default) values - option else values + (option to next))
    }

    fun encode() = values.entries.joinToString(";") { (key, value) -> "${key.key}=$value" }

    fun boardSnapshot() = DecorSettings(values.filterKeys { it.key.startsWith("board") }).encode()

    fun cardColor(key: Decor, rgb: Int, transparency: Int?): DecorSettings {
        val group = CardGroup.entries.first { it.start == key || it.end == key }
        val next = change(key, rgb)
        if (transparency == null) return next
        return next.change(group.transparencyEnabled, 1).change(group.transparency, transparency)
    }

    // Forward-compatible fields belong to the saved backup only. Never send
    // them to hooks or reintroduce a migrated option after the user edits it.
    fun encodeForStorage(previous: String?): String {
        val known = encode()
        if (previous.isNullOrEmpty() || previous.length > MAX_LENGTH) return known
        val extra = previous.split(';').filter { entry ->
            val key = entry.substringBefore('=')
            key.isNotEmpty() && key !in keys && key !in legacyKeys &&
                entry.substringAfter('=', "").toIntOrNull() != null
        }.joinToString(";")
        return listOf(known, extra).filter(String::isNotEmpty).joinToString(";")
    }

    companion object {
        const val KEY = "appearance_decor"
        // Leave room for a full local edit alongside a future version's options.
        const val MAX_EXTRA_LENGTH = 2048
        const val MAX_LENGTH = 2048 + 1 + MAX_EXTRA_LENGTH
        val legacyKeys = setOf("speedBold", "panelTopTransparency", "deskRound", "folderIconRound", "folderIcons")
        val Default = DecorSettings(emptyMap())
        private val desktopGroups = listOf(Decor.DesktopIconsEnabled, Decor.WidgetEnabled, Decor.BoardEnabled)
        private val keys = Decor.entries.associateBy { it.key }
        fun read(raw: String?): DecorSettings {
            if (raw.isNullOrEmpty() || raw.length > MAX_LENGTH) return Default
            val result = mutableMapOf<Decor, Int>()
            var legacyTop = 0
            var desktopDp: Int? = null
            var folderDp: Int? = null
            var folderSize: Int? = null
            for (part in raw.split(';')) {
                if (part.startsWith("folderIcons=")) {
                    folderSize = part.substringAfter('=').toIntOrNull()?.takeIf { it in Decor.DesktopIconSize.range }
                    continue
                }
                if (part.startsWith("deskRound=") || part.startsWith("folderIconRound=")) {
                    val dp = part.substringAfter('=').toIntOrNull()?.takeIf { it in 0..40 } ?: continue
                    if (part.startsWith("deskRound=")) desktopDp = dp else folderDp = dp
                    continue
                }
                if (part.startsWith("panelTopTransparency=")) {
                    legacyTop = part.substringAfter('=').toIntOrNull()?.takeIf { it in 1..100 } ?: 0
                    continue
                }
                // Older backups used a boolean to enable synthetic bold.
                if (part == "speedBold=1") {
                    result.putIfAbsent(Decor.SpeedWeight, 700)
                    continue
                }
                val key = keys[part.substringBefore('=')] ?: continue
                val value = part.substringAfter('=').toIntOrNull() ?: continue
                if (value in key.range) result[key] = value
            }
            folderSize?.let { result.putIfAbsent(Decor.DesktopIconSize, it) }
            // Old backups do not include the original display density or icon
            // dimensions. Preserve the slider position, preferring the desktop.
            val previousDp = desktopDp ?: folderDp
            if (previousDp != null && Decor.GlobalIconCorners !in result && Decor.GlobalIconRadius !in result) {
                result[Decor.GlobalIconCorners] = 1
                result[Decor.GlobalIconRadius] = (previousDp * 100 + 20) / 40
            }
            // Enabled shortcuts take precedence, including the omitted default (20%).
            if (legacyTop > 0 && result[Decor.PanelSurface] != 1) {
                result[Decor.PanelSurface] = 1
                result[Decor.PanelTransparency] = legacyTop
            }
            return DecorSettings(result.filter { (key, value) -> value != key.default })
        }
    }
}

internal const val BADGE_CUSTOM = 3

// Ordinals are stored in exported settings. Append new designs at the end.
internal enum class BadgePattern { Rounded, Glass, Gradient, Crystal, Candy, Pixel }

internal enum class ChargeMode(val color: Decor?) {
    Off(null), Normal(Decor.Normal), Fast(Decor.Fast), Super(Decor.Super), Ultra(Decor.Ultra), Bypass(Decor.Bypass);

    fun forPower(watts: Float): ChargeMode = when {
        this == Off || this == Bypass || !watts.isFinite() || watts < 0f -> this
        watts > 60f -> Ultra
        watts > 40f -> Super
        watts > 18f -> Fast
        else -> Normal
    }

    companion object {
        fun of(charging: Boolean, fast: Boolean, superFast: Boolean) = when {
            !charging -> Off
            superFast -> Super
            fast -> Fast
            else -> Normal
        }
    }
}
