package io.github.odomu.honorduo.ui.manager

import android.hardware.display.DisplayManager
import android.util.DisplayMetrics
import android.view.Display
import io.github.odomu.honorduo.model.DisplayWidthSettings

internal val smallestWidthRange = DisplayWidthSettings.range

/** Controls the system display size from the app's UI. Call writes on an IO thread. */
internal class SmallestDisplayWidth(private val repository: SettingsStore) {
    data class DisplaySize(val shortEdgePx: Int, val densityDpi: Int) {
        val widthDp: Int get() = shortEdgePx * DisplayMetrics.DENSITY_DEFAULT / densityDpi

        fun densityFor(widthDp: Int): Int =
            checkNotNull(DisplayWidthSettings.densityFor(shortEdgePx, widthDp))
    }

    fun savedWidth(): Int? = repository.getSmallestDisplayWidth()

    fun observeSavedWidth(onChanged: (Int?) -> Unit): () -> Unit =
        repository.observeSmallestDisplayWidth(onChanged)

    // Use the whole default display, including a resolution override if present.
    @Suppress("DEPRECATION")
    fun currentSize(): DisplaySize? {
        val display = repository.context.getSystemService(DisplayManager::class.java)
            ?.getDisplay(Display.DEFAULT_DISPLAY) ?: return null
        val metrics = DisplayMetrics()
        display.getRealMetrics(metrics)
        val shortEdge = minOf(metrics.widthPixels, metrics.heightPixels)
        if (shortEdge <= 0 || metrics.densityDpi <= 0) return null
        return DisplaySize(shortEdge, metrics.densityDpi)
    }

    fun apply(widthDp: Int) = synchronized(operationLock) {
        require(widthDp in smallestWidthRange)
        val previous = savedWidth()
        repository.saveSmallestDisplayWidth(widthDp)
        try {
            applyIfDifferent(widthDp)
        } catch (failure: Throwable) {
            repository.saveSmallestDisplayWidth(previous)
            throw failure
        }
    }

    fun restoreDefault() = synchronized(operationLock) {
        val previous = savedWidth()
        // Remove the automatic target before the platform reset to prevent a boot-time retry racing it.
        repository.saveSmallestDisplayWidth(null)
        try {
            val output = runRootCommand("wm density reset && wm density")
            val densities = readDensities(output)
            check(densities.first() == densities.last()) { output }
        } catch (failure: Throwable) {
            repository.saveSmallestDisplayWidth(previous)
            throw failure
        }
    }

    fun reapplySaved() = synchronized(operationLock) {
        savedWidth()?.let(::applyIfDifferent)
    }

    private fun applyIfDifferent(widthDp: Int) {
        val current = checkNotNull(currentSize()) { "System display size unavailable" }
        val targetDensity = current.densityFor(widthDp)
        if (current.densityDpi == targetDensity) return
        val output = runRootCommand("wm density $targetDensity && wm density")
        check(readDensities(output).last() == targetDensity) { output }
    }

    private fun readDensities(output: String): List<Int> =
        densityLine.findAll(output).map { it.groupValues[1].toInt() }.toList().also {
            check(it.isNotEmpty()) { output.ifBlank { "System display density unavailable" } }
        }

    private companion object {
        // Activity recreation after a density change may create another controller.
        val operationLock = Any()
        val densityLine = Regex("^(?:Physical|Override) density: (\\d+)$", RegexOption.MULTILINE)
    }
}
