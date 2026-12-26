package io.github.odomu.honorduo.ui.manager

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.util.UUID

/**
 * Copies a font the user picked into a place the hooked SystemUI process can
 * read, and reports what happened.
 */
internal object GlyphFontInstaller {

    /** App-specific external storage. Keep Android's own storage access policy. */
    private const val DIR_NAME = "fonts"

    internal sealed interface Result {
        /** [path] is where the font now lives; [name] is what to show for it. */
        data class Installed(val path: String, val name: String) : Result

        /** The picked file is not a font. */
        data object NotAFont : Result

        /** The copy could not be made; [detail] is for the log, not the user. */
        data class Failed(val detail: String?) : Result
    }

    internal suspend fun install(context: Context, source: Uri): Result =
        withContext(Dispatchers.IO) {
            try {
                val input = context.contentResolver.openInputStream(source)
                    ?: return@withContext Result.Failed("cannot open the picked file")
                input.use { raw ->
                    val stream = BufferedInputStream(raw, MARK_LIMIT)
                    if (!isFont(stream)) {
                        return@withContext Result.NotAFont
                    }
                    val dir = destinationDir(context)
                        ?: return@withContext Result.Failed("external storage is unavailable")
                    val name = displayName(context, source)
                    // SystemUI caches by path. Publish a new path even for a same-name replacement.
                    val revision = File(dir, UUID.randomUUID().toString())
                    check(revision.mkdir())
                    val pending = File(revision, ".pending")
                    try {
                        pending.outputStream().use { stream.copyTo(it) }
                        if (Typeface.Builder(pending).build() == null) return@withContext Result.NotAFont
                        val target = File(revision, name)
                        check(pending.renameTo(target))
                        Result.Installed(target.absolutePath, name)
                    } finally {
                        if (pending.exists()) pending.delete()
                        if (revision.list()?.isEmpty() == true) revision.delete()
                    }
                }
            } catch (t: Throwable) {
                Result.Failed(t.message ?: t.javaClass.simpleName)
            }
        }

    internal suspend fun remove(context: Context, path: String) = withContext(Dispatchers.IO) {
        if (path.isBlank()) return@withContext
        try {
            val file = File(path).canonicalFile
            val dir = file.parentFile ?: return@withContext
            // Also allow removing fonts installed by the old internal fallback.
            val root = listOfNotNull(context.getExternalFilesDir(null), context.filesDir)
                .map { File(it, DIR_NAME).canonicalFile }
                .firstOrNull { dir == it || dir.parentFile == it } ?: return@withContext
            if (file.isFile && (dir == root || dir.parentFile == root)) {
                if (file.delete() && dir != root) dir.delete()
            }
        } catch (_: Throwable) {
        }
    }

    private fun displayName(context: Context, source: Uri): String {
        val raw = queryName(context, source) ?: source.lastPathSegment ?: "font"
        val cleaned = raw.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[^A-Za-z0-9._\\u4e00-\\u9fff-]"), "_")
            .take(64)
        return when {
            cleaned.isBlank() || cleaned in setOf(".", "..", ".pending") -> "font.ttf"
            cleaned.contains('.') -> cleaned
            else -> "$cleaned.ttf"
        }
    }

    private fun queryName(context: Context, source: Uri): String? = try {
        context.contentResolver.query(source, null, null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
        }
    } catch (_: Throwable) {
        null
    }

    private fun destinationDir(context: Context): File? {
        // Internal app files cannot be accessed by the SystemUI uid.
        val root = context.getExternalFilesDir(null) ?: return null
        val dir = File(root, DIR_NAME)
        return if (dir.isDirectory || dir.mkdirs()) dir else null
    }

    /** Reject unrelated files before attempting the full typeface parse. */
    private fun isFont(input: InputStream): Boolean {
        input.mark(MARK_LIMIT)
        val head = ByteArray(4)
        var read = 0
        try {
            while (read < head.size) {
                val n = input.read(head, read, head.size - read)
                if (n < 0) break
                read += n
            }
        } finally {
            input.reset()
        }
        if (read < head.size) return false
        return when {
            head[0] == 0x00.toByte() && head[1] == 0x01.toByte() &&
                head[2] == 0x00.toByte() && head[3] == 0x00.toByte() -> true          // TrueType
            head[0] == 'O'.code.toByte() && head[1] == 'T'.code.toByte() &&
                head[2] == 'T'.code.toByte() && head[3] == 'O'.code.toByte() -> true  // OpenType/CFF
            head[0] == 't'.code.toByte() && head[1] == 't'.code.toByte() &&
                head[2] == 'c'.code.toByte() && head[3] == 'f'.code.toByte() -> true  // collection
            else -> false
        }
    }

    private const val MARK_LIMIT = 1024
}
