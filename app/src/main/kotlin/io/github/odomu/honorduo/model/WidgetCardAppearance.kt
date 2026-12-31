package io.github.odomu.honorduo.model

internal enum class CardGroup(
    val enabled: Decor, val radiusEnabled: Decor, val radius: Decor,
    val transparencyEnabled: Decor, val transparency: Decor,
    val background: Decor, val start: Decor, val end: Decor,
) {
    Folder(Decor.FolderSurface, Decor.FolderRadiusEnabled, Decor.FolderRadius,
        Decor.FolderTransparencyEnabled, Decor.FolderTransparency, Decor.FolderBackground, Decor.FolderStart, Decor.FolderEnd),
    Widget(Decor.WidgetEnabled, Decor.WidgetRadiusEnabled, Decor.WidgetRadius,
        Decor.WidgetTransparencyEnabled, Decor.WidgetTransparency, Decor.WidgetBackground, Decor.WidgetStart, Decor.WidgetEnd),
    Board(Decor.BoardEnabled, Decor.BoardRadiusEnabled, Decor.BoardRadius,
        Decor.BoardTransparencyEnabled, Decor.BoardTransparency, Decor.BoardBackground, Decor.BoardStart, Decor.BoardEnd);

    fun transparency(d: DecorSettings) = if (d.on(transparencyEnabled)) d[transparency] else 0

    fun appearance(d: DecorSettings): WidgetCardAppearance {
        if (!d.on(enabled)) return WidgetCardAppearance()
        return WidgetCardAppearance(d[radius].takeIf { d.on(radiusEnabled) }, transparency(d),
            d[background], d[start], d[end])
    }
}

/** Independent controls; an unset option never overrides the ROM. */
internal data class WidgetCardAppearance(
    val radiusDp: Int? = null,
    val transparency: Int = 0,
    val backgroundMode: Int = 0,
    val start: Int = 0x173B77,
    val end: Int = 0x592A86,
) {
    val active get() = radiusDp != null || transparency != 0 || backgroundMode != 0
    val opacity get() = (100 - transparency) / 100f

    fun radiusPx(density: Float, width: Int, height: Int): Float? {
        val px = radiusDp?.times(density) ?: return null
        return if (width > 0 && height > 0) px.coerceAtMost(minOf(width, height) / 2f) else px
    }

    companion object {
        fun of(settings: DecorSettings) = CardGroup.Widget.appearance(settings)
    }
}
