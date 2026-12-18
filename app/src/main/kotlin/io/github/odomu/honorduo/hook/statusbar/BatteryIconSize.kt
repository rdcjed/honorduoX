package io.github.odomu.honorduo.hook.statusbar

/** Fits custom ink to the native visual footprint, not the native drawable's padded slot. */
internal object BatteryIconSize {
    // MagicOS status-bar battery uses a 29.5 x 17 dp box; the stock vector inset leaves
    // about 84% of the width as ink. Our body is less vertically inset than the stock
    // vector, so a slot 80% as tall puts the painted body at the native optical height.
    private const val FALLBACK_WIDTH_DP = 29.5f
    private const val FALLBACK_HEIGHT_DP = 17f
    private const val WIDTH_FIT = 0.84f
    private const val HEIGHT_FIT = 0.80f

    fun fitHeight(desiredHeight: Float, designWidth: Float, designHeight: Float, density: Float,
                  scale: Float, nativeWidth: Int, nativeHeight: Int, ceiling: Int): Float {
        val width = if (nativeWidth > 0) nativeWidth.toFloat() else FALLBACK_WIDTH_DP * density
        val height = if (nativeHeight > 0) nativeHeight.toFloat() else FALLBACK_HEIGHT_DP * density
        val nativeScale = if (ceiling > 0) minOf(scale, ceiling / height) else scale
        return minOf(desiredHeight, height * HEIGHT_FIT * nativeScale,
            width * WIDTH_FIT * nativeScale * designHeight / designWidth)
    }
}
