package io.github.odomu.honorduo.model

/** Picker order is separate from persisted IDs (including IDs in old backups). */
internal object BluetoothStyles {
    const val HEADSET = 1
    const val NEON = 8
    const val CANDY = 9

    val symbolOrder = listOf(0, 3, 4, 5, 6, 8, 10, 11)
    val deviceOrder = listOf(HEADSET, NEON, CANDY, 2, 3, 4, 5, 6)

    fun symbol(saved: Int): Int = when (saved) {
        3, 4, 5, 6, 8, 10, 11 -> saved
        else -> 0
    }

    fun device(saved: Int): Int = when (saved) {
        in 1..6, NEON, CANDY -> saved
        else -> HEADSET
    }
}
