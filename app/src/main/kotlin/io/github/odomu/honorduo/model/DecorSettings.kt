package io.github.odomu.honorduo.model

/** Fixed keys keep older backups readable when new appearance controls are added. */
internal enum class Decor(val key: String, val default: Int = 0, val range: IntRange = 0..1) {
    Dock("dock"), DockHeight("dockHeight", 64, 40..100), DockWidth("dockWidth", 94, 70..100),
    DockRadius("dockRadius", 30, 0..50), DockTransparency("dockTransparency", 68, 0..100),
    DockOffset("dockOffset", 0, 0..48),
    Bar("bar"), Thickness("thickness", 3, 1..8), Opacity("opacity", 100, 10..100),
    Bottom("bottom"), Direction("direction", 0, 0..2), ChargingOnly("chargingOnly"),
    BarColor("barColor", Prefs.ICON_COLOR_SKY_BLUE, 0..Prefs.ICON_COLOR_RED),
    ChargeColors("chargeColors"),
    Normal("normal", Prefs.ICON_COLOR_GREEN, 0..Prefs.ICON_COLOR_RED),
    Fast("fast", Prefs.ICON_COLOR_SKY_BLUE, 0..Prefs.ICON_COLOR_RED),
    Super("super", Prefs.ICON_COLOR_ORANGE, 0..Prefs.ICON_COLOR_RED),
    Ultra("ultra", Prefs.ICON_COLOR_RED, 0..Prefs.ICON_COLOR_RED),
    TwoRows("twoRows"), Columns("columns", 4, 2..8), Size("size", 90, 30..100),
    GapX("gapX", 1, 0..6), GapY("gapY", 1, 0..4), VerticalFirst("verticalFirst"),
    OverflowDot("overflowDot", 1), Colored("colored"),
}

@ConsistentCopyVisibility
internal data class DecorSettings private constructor(private val values: Map<Decor, Int>) {
    operator fun get(option: Decor): Int = values[option] ?: option.default
    fun on(option: Decor) = get(option) == 1
    fun change(option: Decor, value: Int): DecorSettings {
        val next = value.coerceIn(option.range)
        return DecorSettings(if (next == option.default) values - option else values + (option to next))
    }

    fun encode() = values.entries.joinToString(";") { (key, value) -> "${key.key}=$value" }

    companion object {
        const val KEY = "appearance_decor"
        val Default = DecorSettings(emptyMap())
        private val keys = Decor.entries.associateBy { it.key }
        fun read(raw: String?): DecorSettings {
            if (raw.isNullOrEmpty() || raw.length > 2048) return Default
            val result = mutableMapOf<Decor, Int>()
            for (part in raw.split(';')) {
                val key = keys[part.substringBefore('=')] ?: continue
                val value = part.substringAfter('=').toIntOrNull() ?: continue
                if (value in key.range && value != key.default) result[key] = value
            }
            return DecorSettings(result)
        }
    }
}

internal enum class ChargeMode(val color: Decor?) {
    Off(null), Normal(Decor.Normal), Fast(Decor.Fast), Super(Decor.Super), Ultra(Decor.Ultra);

    fun forPower(watts: Float): ChargeMode = when {
        this == Off || !watts.isFinite() || watts < 0f -> this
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
