package io.github.odomu.honorduo

import android.app.Application
import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.content.pm.SigningInfo
import io.github.odomu.honorduo.ui.manager.parseRelease
import io.github.odomu.honorduo.ui.manager.stageUpdate
import io.github.odomu.honorduo.ui.manager.verifyUpdateIdentity
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowSigningInfo
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], manifest = Config.NONE)
class AppUpdateValidationTest {
    private val release = parseRelease(JSONObject("""
        {"tag_name":"10305-1.3.5","assets":[{"name":"HonorDuoX.apk","id":1,"size":3,
        "digest":"sha256:ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"}]}
    """))

    private fun apk(code: Long, name: String, vararg certificates: Int) = PackageInfo().apply {
        packageName = "io.github.rdcjed.honorduox"
        versionName = name
        longVersionCode = code
        if (certificates.isNotEmpty()) {
            signingInfo = Shadow.newInstanceOf(SigningInfo::class.java).also {
                Shadow.extract<ShadowSigningInfo>(it).setSignatures(
                    certificates.map { id -> Signature(byteArrayOf(id.toByte())) }.toTypedArray(),
                )
            }
        }
    }

    @Test fun validatesPackageVersionAndEntireCurrentSignerSet() {
        val installed = apk(10304, "1.3.4", 1)
        val valid = apk(10305, "1.3.5", 1)
        verifyUpdateIdentity(release, installed, valid)
        verifyUpdateIdentity(release.copy(versionCode = 0), installed, valid)
        for (bad in listOf(
            apk(10305, "1.3.5", 1).apply { packageName = "other.app" },
            apk(10305, "1.3.5", 2), apk(10305, "1.3.5", 1, 2), apk(10305, "1.3.5"),
            apk(10306, "1.3.5", 1), apk(10305, "1.3.6", 1),
        )) {
            assertThrows(IllegalArgumentException::class.java) { verifyUpdateIdentity(release, installed, bad) }
        }
        assertThrows(IllegalArgumentException::class.java) { verifyUpdateIdentity(release, valid, valid) }
    }

    @Test fun rejectsCorruptOrUnparseableFilesBeforePublishingAndAllowsAnotherSource() {
        val folder = File(RuntimeEnvironment.getApplication().cacheDir, "updates").apply { mkdirs() }
        val target = File(folder, "update.apk").apply { writeText("previous") }
        val progress = mutableListOf<Float>()
        for (bad in listOf("ab", "abcd", "abd", "<html>")) {
            assertThrows(IllegalArgumentException::class.java) {
                stageUpdate(release, target, bad.byteInputStream(), progress::add) { fail("invalid bytes") }
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            stageUpdate(release.copy(apkDigest = null), target, "abc".byteInputStream(), progress::add) {
                val pm = RuntimeEnvironment.getApplication().packageManager
                requireNotNull(pm.getPackageArchiveInfo(it.absolutePath, 0))
            }
        }
        assertEquals(listOf(target), folder.listFiles()?.toList())
        assertEquals("previous", target.readText())
        assertFalse(1f in progress)
        stageUpdate(release, target, "abc".byteInputStream(), progress::add) {
            assertEquals("apk", it.extension)
            assertEquals("previous", target.readText())
        }
        assertEquals(1f, progress.last())
        assertEquals("abc", target.readText())
        assertEquals(listOf(target), folder.listFiles()?.toList())
    }
}
