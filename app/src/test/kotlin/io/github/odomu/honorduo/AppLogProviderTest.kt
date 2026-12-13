package io.github.odomu.honorduo

import android.app.Application
import android.os.Process
import io.github.odomu.honorduo.log.AppLogProvider
import io.github.odomu.honorduo.log.LogManager
import io.github.odomu.honorduo.model.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBinder

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], manifest = Config.NONE)
class AppLogProviderTest {
    @Test fun onlySystemUiMayAppendRemotelyAndOnlyTheAppMayClear() {
        val app = RuntimeEnvironment.getApplication()
        val provider = Robolectric.setupContentProvider(AppLogProvider::class.java, AppLogProvider.AUTHORITY)
        val uid = Process.myUid() + 5
        val pid = Process.myPid() + 5
        val line = "[2026-12-13 16:00:00.000] [I] [HonorDuo] scope panel=1"
        try {
            ShadowBinder.setCallingUid(uid)
            ShadowBinder.setCallingPid(pid)
            shadowOf(provider).setCallingPackage(Prefs.SYSTEMUI_PACKAGE)
            assertThrows(SecurityException::class.java) { provider.call("write", line, null) }
            // ShadowContextImpl checks the process identity even for checkCallingPermission.
            shadowOf(app).grantPermissions("android.permission.STATUS_BAR_SERVICE")
            shadowOf(provider).setCallingPackage("other.app")
            assertThrows(SecurityException::class.java) { provider.call("write", line, null) }
            shadowOf(provider).setCallingPackage(Prefs.SYSTEMUI_PACKAGE)
            provider.call("write", line, null)
            val (lines, offset) = LogManager.readSnapshot(app)
            assertEquals(listOf(line.replace("[HonorDuo]", "[HonorDuoX]")), lines)
            provider.call("write", "scope panel=0\n", null)
            assertEquals(listOf("scope panel=0"), LogManager.readIncremental(app, offset).first)
            assertEquals(emptyList<String>(), LogManager.readIncremental(app, offset + 1).first)
            assertThrows(SecurityException::class.java) { provider.call("clear", null, null) }
            assertEquals(2, LogManager.readSnapshot(app).first.size)
        } finally {
            ShadowBinder.setCallingUid(Process.myUid())
            ShadowBinder.setCallingPid(Process.myPid())
        }
        provider.call("clear", null, null)
        assertEquals(0L, LogManager.getTotalLogSize(app))
    }
}
