package io.github.odomu.honorduo

import android.app.Application
import io.github.odomu.honorduo.ui.dialog.MdNode
import io.github.odomu.honorduo.ui.dialog.loadReleaseNotes
import io.github.odomu.honorduo.ui.manager.parseRelease
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class ReleaseNotesTest {
    private val assets get() = RuntimeEnvironment.getApplication().assets
    private val version = BuildConfig.VERSION_NAME.substringBefore('-')

    @Test fun currentBuildHasItsOwnOfflineChangelog() {
        val doc = requireNotNull(loadReleaseNotes(assets, version, null, repo = ""))
        assertEquals(version, doc.version)
        assertTrue(doc.nodes.any { it is MdNode.ListItem })
        assertTrue(doc.nodes.none { it is MdNode.Heading && it.text == "HonorDuoX $version" })
    }

    @Test fun previewRejectsLegacyNotesAndUsesTheBaseRelease() {
        val old = "# HonorDuo 1.1.0\n- Old content"
        val expected = requireNotNull(loadReleaseNotes(assets, version, null, repo = ""))
        assertEquals(expected, loadReleaseNotes(assets, "$version-desktop-preview", old, repo = ""))
    }

    @Test fun updateUsesItsOwnNotesWithoutPollutingTheInstalledVersion() {
        val newer = "# HonorDuoX 99.8.7\n- New content"
        val doc = requireNotNull(loadReleaseNotes(assets, "99.8.7", newer, repo = ""))
        assertEquals(listOf(MdNode.ListItem("", "New content")), doc.nodes)
        assertEquals(version, loadReleaseNotes(assets, version, null, repo = "")?.version)
        assertNull(loadReleaseNotes(assets, "99.8.8", newer, repo = ""))
    }

    @Test fun repeatedUpgradePromptsUseReleaseBodyWithoutAnotherRequest() {
        val json = JSONObject("""{"tag_name":"v1.2.18","assets":[{"name":"HonorDuoX-1.2.18.apk","id":1,"size":4789672}]}""")
        json.put("body", "# HonorDuoX 1.2.18\n\n## 功能添加\n- **双排通知图标** 保留双排")
        val info = parseRelease(json)
        repeat(3) {
            val doc = requireNotNull(loadReleaseNotes(assets, info.version, info.notes, repo = ""))
            assertEquals("1.2.18", doc.version)
            assertEquals(MdNode.ListItem("双排通知图标", "保留双排"), doc.nodes.last())
        }
        json.put("body", JSONObject.NULL)
        assertEquals("", parseRelease(json).notes)
    }
}
