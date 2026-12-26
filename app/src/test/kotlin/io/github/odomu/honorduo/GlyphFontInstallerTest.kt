package io.github.odomu.honorduo

import android.app.Application
import android.net.Uri
import io.github.odomu.honorduo.ui.manager.GlyphFontInstaller
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GlyphFontInstallerTest {
    @Test fun unavailableExternalStorageDoesNotPublishAPrivatePath() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val context = object : android.content.ContextWrapper(app) {
            override fun getExternalFilesDir(type: String?): File? = null
        }
        val file = File(app.cacheDir, "unavailable.ttf")
        requireNotNull(javaClass.getResourceAsStream("/fonts/Arvo-Regular.ttf")).use {
            file.writeBytes(it.readBytes())
        }
        assertTrue(GlyphFontInstaller.install(context, Uri.fromFile(file)) is GlyphFontInstaller.Result.Failed)
        assertTrue(file.exists())
    }

    @Test fun replacingSameNameChangesPathAndRejectsBrokenCopies() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val fonts = listOf("Arvo-Regular", "Arvo-Bold").map {
            requireNotNull(javaClass.getResourceAsStream("/fonts/$it.ttf")).use { stream -> stream.readBytes() }
        }
        assertFalse(fonts[0].contentEquals(fonts[1]))
        val input = File(app.cacheDir, "same.ttf")
        suspend fun install() = GlyphFontInstaller.install(app, Uri.fromFile(input))
        input.writeBytes(fonts[0])
        val first = install() as GlyphFontInstaller.Result.Installed
        val stored = File(first.path)
        assertEquals("same.ttf", stored.name)
        input.writeBytes(byteArrayOf(0, 1, 0, 0))
        assertFalse(install() is GlyphFontInstaller.Result.Installed)
        assertArrayEquals(fonts[0], stored.readBytes())
        input.writeBytes(fonts[1])
        val second = install() as GlyphFontInstaller.Result.Installed
        assertNotEquals(first.path, second.path)
        assertArrayEquals(fonts[1], File(second.path).readBytes())
        GlyphFontInstaller.remove(app, first.path)
        assertFalse(stored.exists())
        assertTrue(File(second.path).exists())
        GlyphFontInstaller.remove(app, input.path)
        assertTrue(input.exists())
    }
}
