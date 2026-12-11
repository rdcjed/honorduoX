package io.github.odomu.honorduo.model

internal enum class DesktopLayoutStage { CHECKING, READING, ROLLBACK, SAVING, RESTORING, FINALIZING, COMPLETE, FAILED }

internal data class DesktopLayoutProgress(val stage: DesktopLayoutStage, val percent: Int) {
    init { require(percent in 0..100) }
}

/** One operation, bounded updates only when a stage or whole percentage changes. */
internal class DesktopLayoutProgressReporter(private val onProgress: (DesktopLayoutProgress) -> Unit) {
    private var current: DesktopLayoutProgress? = null

    @Synchronized fun report(stage: DesktopLayoutStage, percent: Int) {
        val next = DesktopLayoutProgress(stage, maxOf(current?.percent ?: 0, percent.coerceIn(0, 100)))
        if (next != current) { current = next; onProgress(next) }
    }

    fun range(stage: DesktopLayoutStage, start: Int, end: Int, nativePercent: Int) =
        report(stage, start + (end - start) * nativePercent.coerceIn(0, 100) / 100)

    companion object {
        const val PREFIX = "HONORDUOX_LAYOUT_PROGRESS:"
        fun parse(line: String): Int? = if (line.startsWith(PREFIX))
            line.removePrefix(PREFIX).toIntOrNull()?.takeIf { it in 0..100 } else null
    }
}
