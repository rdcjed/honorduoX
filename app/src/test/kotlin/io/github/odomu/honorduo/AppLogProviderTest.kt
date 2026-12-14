package io.github.odomu.honorduo

import android.app.Application
import android.os.Process
import io.github.odomu.honorduo.log.AppLogProvider
import io.github.odomu.honorduo.log.LogManager
import io.github.odomu.honorduo.model.LauncherGridSettings
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.ui.manager.DesktopLayoutManager
import kotlinx.coroutines.runBlocking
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
    @Test fun failedLayoutVerificationIsRecordedOnlyWhenEnabled() {
        val app = RuntimeEnvironment.getApplication()
        val provider = Robolectric.setupContentProvider(AppLogProvider::class.java, AppLogProvider.AUTHORITY)
        var recording = false
        val manager = DesktopLayoutManager(app) { recording }
        try {
            manager.rescue.writeText("private invalid data")
            assertThrows(Exception::class.java) { manager.select(null) }
            runBlocking { LogManager.awaitAppEvents() }
            assertEquals(0L, LogManager.getTotalLogSize(app))
            recording = true
            assertThrows(Exception::class.java) { manager.select(null) }
            runBlocking { LogManager.awaitAppEvents() }
            val lines = LogManager.readSnapshot(app).first
            assertEquals(true, lines.any { "[E]" in it && "桌面恢复预检 · 校验布局 失败" in it })
            assertEquals(false, lines.any { "private" in it || "完成" in it })
        } finally {
            manager.rescue.delete()
            provider.call("clear", null, null)
        }
    }

    @Test fun stoppingAndReopeningImmediatelyIncludesTheLastAppEvent() {
        val app = RuntimeEnvironment.getApplication()
        val provider = Robolectric.setupContentProvider(AppLogProvider::class.java, AppLogProvider.AUTHORITY)
        try {
            LogManager.recordAppEvent(app, "录制开始")
            LogManager.recordAppEvent(app, "已请求重启桌面")
            LogManager.recordAppEvent(app, "录制结束")
            runBlocking { LogManager.awaitAppEvents() }
            val saved = LogManager.readSnapshot(app).first.map { it.substringAfter("[HonorDuoX-App] ") }
            assertEquals(listOf("录制开始", "已请求重启桌面", "录制结束"), saved)
        } finally {
            provider.call("clear", null, null)
        }
    }

    @Test fun launcherOnlyWritesSingleGridEventsDuringRecording() {
        val app = RuntimeEnvironment.getApplication()
        val provider = Robolectric.setupContentProvider(AppLogProvider::class.java, AppLogProvider.AUTHORITY)
        val settings = app.getSharedPreferences(Prefs.NAME, 0)
        val event = "桌面网格：当前已是 5x8"
        try {
            ShadowBinder.setCallingUid(Process.myUid() + 5)
            ShadowBinder.setCallingPid(Process.myPid() + 5)
            shadowOf(provider).setCallingPackage(LauncherGridSettings.PACKAGE)
            assertThrows(SecurityException::class.java) { provider.call("launcher_grid", event, null) }
            shadowOf(app).grantPermissions("android.permission.STATUS_BAR_SERVICE")
            assertThrows(SecurityException::class.java) { provider.call("clear", null, null) }
            assertThrows(SecurityException::class.java) { provider.call("write", event, null) }
            provider.call("launcher_grid", event, null)
            assertEquals(0L, LogManager.getTotalLogSize(app))
            settings.edit().putBoolean(Prefs.KEY_DEBUG_LOG, true).commit()
            shadowOf(provider).setCallingPackage("other.app")
            assertThrows(SecurityException::class.java) { provider.call("launcher_grid", event, null) }
            shadowOf(provider).setCallingPackage(LauncherGridSettings.PACKAGE)
            provider.call("launcher_grid", "$event\nsecond", null)
            provider.call("launcher_grid", "x".repeat(513), null)
            provider.call("launcher_grid", event, null)
            val line = LogManager.readSnapshot(app).first.single()
            assertEquals(event, line.substringAfter("[HonorDuoXLauncher] "))
        } finally {
            ShadowBinder.setCallingUid(Process.myUid())
            ShadowBinder.setCallingPid(Process.myPid())
            settings.edit().remove(Prefs.KEY_DEBUG_LOG).commit()
            provider.call("clear", null, null)
        }
    }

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
