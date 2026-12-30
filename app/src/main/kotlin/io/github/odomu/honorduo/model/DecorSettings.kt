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
    Bar("bar"), Thickness("thickness", 3, 1..8), Opacity("opacity", 100, 10..100),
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
    DesktopIconSize("deskIcon", 100, 60..130), DesktopIconRadius("deskRound", -1, -1..40),
    DesktopLabelSize("deskText", 100, 70..130),
    DesktopLabelWeight("deskWeight", 0, 0..900), DesktopHideLabel("deskHide"),
    DesktopLabelGap("deskGap", 0, -8..12),
    FolderSurface("folderSurface"), FolderRadius("folderRadius", 18, 0..48),
    FolderTransparency("folderTransparency", 35, 0..100), FolderIcons("folderIcons", 100, 60..130),
    WidgetRadiusEnabled("widgetRadiusEnabled"), WidgetRadius("widgetRadius", 20, 0..40),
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
    ShadeTransparency("shadeTransparency", 0, 0..100),
    ShadeTint("shadeTint"), ShadeColor("shadeColor", 0x173B77, 0..0xffffff),
    ShadeOpacity("shadeOpacity", 40, 0..100),
    ShadeCardStyle("shadeCardStyle"), ShadeCardRadius("shadeCardRadius", 20, 0..48),
    ShadeCardTransparency("shadeCardTransparency", 0, 0..100),
}

@ConsistentCopyVisibility
internal data class DecorSettings private constructor(private val values: Map<Decor, Int>) {
    operator fun get(option: Decor): Int = values[option] ?: option.default
    fun on(option: Decor) = get(option) == 1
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
        val board = key == Decor.BoardStart || key == Decor.BoardEnd
        val next = change(key, rgb)
        if (transparency == null) return next
        return next.change(if (board) Decor.BoardTransparencyEnabled else Decor.WidgetTransparencyEnabled, 1)
            .change(if (board) Decor.BoardTransparency else Decor.WidgetTransparency, transparency)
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
        val legacyKeys = setOf("speedBold", "panelTopTransparency")
        val Default = DecorSettings(emptyMap())
        private val keys = Decor.entries.associateBy { it.key }
        fun read(raw: String?): DecorSettings {
            if (raw.isNullOrEmpty() || raw.length > MAX_LENGTH) return Default
            val result = mutableMapOf<Decor, Int>()
            var legacyTop = 0
            for (part in raw.split(';')) {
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
            // Enabled shortcuts take precedence, including the omitted default (20%).
            if (legacyTop > 0 && result[Decor.PanelSurface] != 1) {
                result[Decor.PanelSurface] = 1
                result[Decor.PanelTransparency] = legacyTop
            }
            return DecorSettings(result.filter { (key, value) -> value != key.default })
        }
    }
}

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
