package io.github.odomu.honorduo.model

import kotlin.math.cos

/** The soft ten-lobe ring, sized within the same outer radius as a standard ring. */
internal object SmartCapsuleProgressShape {
    private const val AMPLITUDE = .065f
    const val WAVE_SEGMENTS = 180
    fun waveRadius(outerRadius: Float, radians: Double): Float =
        outerRadius * (1f + AMPLITUDE * cos(10 * radians).toFloat()) / (1f + AMPLITUDE)
    fun waveInnerCenterRadius(outerRadius: Float): Float =
        outerRadius * (1f - AMPLITUDE) / (1f + AMPLITUDE)
}