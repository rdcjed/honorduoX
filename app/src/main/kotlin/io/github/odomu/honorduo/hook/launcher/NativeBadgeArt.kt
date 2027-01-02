package io.github.odomu.honorduo.hook.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.LruCache
import io.github.odomu.honorduo.hook.core.Refl
import io.github.odomu.honorduo.model.BadgePattern
import io.github.odomu.honorduo.ui.render.BadgeMark
import java.lang.reflect.Field

/** Replace only the artwork in the per-draw BadgeIconInfo. The launcher still owns
 * layout, density, animation and clipping. Never keep a launcher bitmap or view. */
internal class NativeBadgeArt {
    private val mark = BadgeMark()
    private val cache = object : LruCache<Int, Bitmap>(512 * 1024) {
        override fun sizeOf(key: Int, value: Bitmap) = value.allocationByteCount
    }

    fun clear() = cache.evictAll()

    private fun render(source: Bitmap, count: Int, design: BadgePattern, dark: Boolean): Bitmap? {
        if (source.isRecycled || count <= 0) return null
        val width = source.width
        val height = source.height
        if (width.toLong() * height * 4 > cache.maxSize()) return null
        val key = (design.ordinal * 2 + if (dark) 1 else 0) * 101 + count.coerceAtMost(100)
        cache.get(key)?.let {
            if (it.width == width && it.height == height && it.density == source.density) return it
        }
        val image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        image.density = source.density
        mark.draw(Canvas(image), width / 2f, height / 2f, width.toFloat(), height.toFloat(), design, count, dark)
        cache.put(key, image)
        return image
    }

    fun <T> withArtwork(holder: Any, field: Field, count: Int, design: BadgePattern, dark: Boolean,
                        draw: () -> T): T {
        val source = Refl.get(field, holder) as? Bitmap ?: return draw()
        val image = runCatching { render(source, count, design, dark) }.getOrNull() ?: return draw()
        return try {
            Refl.set(field, holder, image)
            draw()
        } finally {
            Refl.set(field, holder, source)
        }
    }
}
