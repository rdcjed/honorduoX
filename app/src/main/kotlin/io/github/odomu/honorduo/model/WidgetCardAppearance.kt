package io.github.odomu.honorduo.model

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
        fun of(settings: DecorSettings) = WidgetCardAppearance(
            settings[Decor.WidgetRadius].takeIf { settings.on(Decor.WidgetRadiusEnabled) },
            if (settings.on(Decor.WidgetTransparencyEnabled)) settings[Decor.WidgetTransparency] else 0,
            settings[Decor.WidgetBackground],
            settings[Decor.WidgetStart], settings[Decor.WidgetEnd],
        )
    }
}
