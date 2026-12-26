package io.github.odomu.honorduo

import android.app.Application
import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.content.SharedPreferences
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import io.github.odomu.honorduo.model.DesktopLayoutArchive
import io.github.odomu.honorduo.model.LauncherGrid
import io.github.odomu.honorduo.model.LauncherGridSettings
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.ui.manager.applyGridChange
import io.github.odomu.honorduo.ui.manager.GridRollbackFailure
import io.github.odomu.honorduo.model.DesktopFolderSummary
import io.github.odomu.honorduo.model.DesktopLayoutProgressReporter
import io.github.odomu.honorduo.tools.DesktopLayoutTool
import io.github.odomu.honorduo.ui.screen.desktopVersionMismatch
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class DesktopLayoutBackupTest {
    @Test fun onlyKnownDifferentLauncherVersionsShowMismatch() {
        assertFalse(desktopVersionMismatch("18.0.0.363"))
        assertFalse(desktopVersionMismatch(" 18.0.0.363 "))
        assertFalse(desktopVersionMismatch(null))
        assertFalse(desktopVersionMismatch(" "))
        assertTrue(desktopVersionMismatch("18.0.0.331"))
        assertTrue(desktopVersionMismatch("18.0.0.364"))
    }

    private val base = "content://${DesktopLayoutArchive.AUTHORITY}/"
    private fun payload(): JSONObject {
        val settings = JSONObject().put("uri", base + "settings?CELLS_RESTORE=true")
            .put("columns", JSONArray(listOf("filename", "name", "type", "value")))
            .put("rows", JSONArray().put(JSONArray().put(JSONObject().put("s", "launcher_preferences"))
                .put(JSONObject().put("s", "desktopLayout")).put(JSONObject().put("s", "int")).put(JSONObject().put("s", "0"))))
        val favorites = JSONObject().put("uri", base + "favorites4x6?CELLS_RESTORE=true&INIT_WORKSCREEN=true")
            .put("columns", JSONArray(listOf("_id", "title", "container", "cellX", "cellY")))
            .put("rows", JSONArray().put(JSONArray().put(JSONObject().put("i", "19")).put(JSONObject().put("s", "Example"))
                .put(JSONObject().put("i", "-100")).put(JSONObject().put("i", "0")).put(JSONObject().put("i", "0"))))
        return JSONObject().put("package", "com.hihonor.android.launcher").put("grid", "4x6")
            .put("protocol", 36).put("launcherVersion", 18000363).put("createdAt", 1796960000000L)
            .put("tables", JSONArray().put(settings).put(favorites))
    }
    private fun rejects(action: () -> Unit) {
        try { action(); fail("Unsafe backup must be rejected") } catch (_: IllegalArgumentException) { }
        catch (_: org.json.JSONException) { }
    }

    @Test fun liveAndArchivedCardDiagnosticsAgreeWithoutLeakingTitles() {
        val cursor = MatrixCursor(DesktopFolderSummary.projection + "title")
        cursor.addRow(arrayOf<Any>(30, 0, 12, 0, 0, 0, 1, 1, "private app"))
        cursor.addRow(arrayOf<Any>(11, 2, -100, 1, 1, 2, 1, 1, "private folder"))
        cursor.addRow(arrayOf<Any>(12, 10, -100, 2, 0, 1, 4, 2, "private wide folder"))
        cursor.addRow(arrayOf<Any>(31, 0, 12, 0, 1, 0, 1, 1, "private app"))
        cursor.addRow(arrayOf<Any>(13, 10, -100, 2, 2, 3, 2, 2, "private square"))
        val rows = JSONArray()
        while (cursor.moveToNext()) {
            val row = JSONArray()
            repeat(cursor.columnCount) { row.put(DesktopLayoutArchive.encodeCell(cursor, it)) }
            rows.put(row)
        }
        val data = payload()
        data.getJSONArray("tables").getJSONObject(1)
            .put("columns", JSONArray(cursor.columnNames.toList())).put("rows", rows)
        val summary = DesktopFolderSummary.archive(DesktopLayoutArchive.unwrap(DesktopLayoutArchive.wrap(data)))
        cursor.moveToPosition(-1)
        assertEquals("4x6，" + DesktopFolderSummary.live(cursor), summary)
        assertTrue(summary.contains("普通文件夹1 个，卡片文件夹2 个，其中横向长条1 个"))
        assertTrue(summary.contains("#12 屏2 (0,1) 4×2 2项"))
        assertFalse(summary.contains("private"))
        assertTrue(DesktopFolderSummary.archive(payload()).contains("缺少文件夹布局字段"))
    }

    @Test fun archivePreservesSqlValueTypes() {
        val cursor = MatrixCursor(arrayOf("id", "weight", "title", "icon", "empty"))
        cursor.addRow(arrayOf(Long.MAX_VALUE, 1.25, "测试", byteArrayOf(0, -1, 37), null))
        cursor.moveToFirst()
        val row = JSONArray()
        repeat(cursor.columnCount) { row.put(DesktopLayoutArchive.encodeCell(cursor, it)) }
        val decoded = DesktopLayoutArchive.decodeRow(cursor.columnNames.toList(), row)
        assertEquals(Long.MAX_VALUE, decoded.getAsLong("id").toLong())
        assertEquals(1.25, decoded.getAsDouble("weight"), 0.0)
        assertEquals("测试", decoded.getAsString("title"))
        assertArrayEquals(byteArrayOf(0, -1, 37), decoded.getAsByteArray("icon"))
        assertNull(decoded.get("empty"))
    }

    @Test fun integrityAndStandardLayoutAreCheckedBeforeRestore() {
        val backup = DesktopLayoutArchive.wrap(payload())
        assertEquals("4x6", DesktopLayoutArchive.unwrap(backup).getString("grid"))
        rejects { DesktopLayoutArchive.unwrap(backup.replace("Example", "Changed")) }
        rejects { DesktopLayoutArchive.unwrap("{\"version\":2,\"data\":{}}") }
        rejects { DesktopLayoutArchive.unwrap(DesktopLayoutArchive.wrap(payload().put("grid", "../5x8"))) }
    }

    @Test fun rejectsUnexpectedProvidersTablesAndSettingsPaths() {
        for (uri in listOf("content://other/settings?CELLS_RESTORE=true", base + "temp_settings?CELLS_RESTORE=true",
            base + "settings?CELLS_RESTORE=true&RECOVER=true", base + "arbitrary?CELLS_RESTORE=true")) {
            rejects { DesktopLayoutArchive.checkedUri(uri) }
        }
        val data = payload()
        data.getJSONArray("tables").getJSONObject(0).getJSONArray("rows").getJSONArray(0)
            .put(0, JSONObject().put("s", "../../other/shared_prefs"))
        rejects { DesktopLayoutArchive.validate(data) }
    }

    @Test fun duplicateTablesAndTruncatedRowsAreRejected() {
        val data = payload()
        val tables = data.getJSONArray("tables")
        tables.put(tables.getJSONObject(0))
        rejects { DesktopLayoutArchive.validate(data) }
        val truncated = payload()
        truncated.getJSONArray("tables").getJSONObject(1).getJSONArray("rows").put(0, JSONArray().put(JSONObject().put("i", "19")))
        rejects { DesktopLayoutArchive.validate(truncated) }
    }

    @Test fun backsUpExtendedGridsWithoutChangingTheirRecords() {
        val data = payload().put("grid", "5x8")
        data.getJSONArray("tables").getJSONObject(1)
            .put("uri", base + "favorites5x8?CELLS_RESTORE=true&INIT_WORKSCREEN=true")
        val restored = DesktopLayoutArchive.unwrap(DesktopLayoutArchive.wrap(data))
        assertEquals("5x8", restored.getString("grid"))
        assertEquals("Example", restored.getJSONArray("tables").getJSONObject(1).getJSONArray("rows").getJSONArray(0).getJSONObject(1).getString("s"))
    }

    @Test fun launcherAndNativeProtocolVersionsAreMetadataWithoutAnAllowlist() {
        val data = payload().put("launcherVersion", 99000123).put("protocol", 99)
        val restored = DesktopLayoutArchive.unwrap(DesktopLayoutArchive.wrap(data))
        assertEquals(99000123L, restored.getLong("launcherVersion"))
        assertEquals(99, restored.getInt("protocol"))
        rejects { DesktopLayoutArchive.validate(payload().put("protocol", 0)) }
    }

    private class NativeProvider : ContentProvider() {
        val queries = mutableListOf<String>()
        var absent: String? = null
        val events = mutableListOf<String>()
        var refuse = false
        var failInsert = false
        var failCommit = false
        var missingColumn = false
        override fun onCreate() = true
        override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
            events += method
            return when (method) {
                "backup_recover_start" -> Bundle().apply {
                    putBoolean("permit", !refuse)
                    putStringArrayList("uri_list", extras!!.getStringArrayList("uri_list"))
                    assertEquals(listOf(1, 1), extras.getIntegerArrayList("count_list"))
                }
                "backup_recover_complete" -> { check(!failCommit) { "Native commit failed" }; null }
                else -> error("Unexpected call $method")
            }
        }
        override fun insert(uri: Uri, values: ContentValues?): Uri? {
            assertEquals("true", uri.getQueryParameter("CELLS_RESTORE"))
            events += "insert:${uri.pathSegments.single()}"
            return if (failInsert) null else uri.buildUpon().appendPath("19").build()
        }
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? {
            assertEquals("true", uri.getQueryParameter("SettingsExist"))
            queries += uri.lastPathSegment!!
            if (absent == uri.lastPathSegment) return null
            val columns = if (uri.path == "/settings") arrayOf("filename", "name", "type", "value")
                else arrayOf("_id", "title", "container", "cellX", "cellY")
            return MatrixCursor(if (missingColumn) columns.dropLast(1).toTypedArray() else columns)
        }
        override fun getType(uri: Uri): String? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = error("Must not delete live tables")
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = error("Must not update live tables")
    }
    private fun nativeRestore(provider: NativeProvider, data: JSONObject = payload()) {
        ShadowContentResolver.registerProviderInternal(DesktopLayoutArchive.AUTHORITY, provider)
        val method = DesktopLayoutTool::class.java.getDeclaredMethod("restore", ContentResolver::class.java, JSONObject::class.java)
        method.isAccessible = true
        method.invoke(DesktopLayoutTool, RuntimeEnvironment.getApplication().contentResolver, data)
    }
    @Test fun compatibilityChecksActualSchemaWithoutMatchingLauncherVersion() {
        val provider = NativeProvider()
        ShadowContentResolver.registerProviderInternal(DesktopLayoutArchive.AUTHORITY, provider)
        val resolver = RuntimeEnvironment.getApplication().contentResolver
        DesktopLayoutTool.checkCompatibility(resolver, payload().put("launcherVersion", 99000123).put("protocol", 99), "4x6")
        assertTrue(provider.events.isEmpty()) // Schema check must not start backup/restore or write data.
        provider.missingColumn = true
        rejects { DesktopLayoutTool.checkCompatibility(resolver, payload(), "4x6") }
        assertTrue(provider.events.isEmpty())
    }
    private fun fiveByEight() = payload().put("grid", "5x8").also {
        it.getJSONArray("tables").getJSONObject(1).put("uri", base + "favorites5x8?CELLS_RESTORE=true&INIT_WORKSCREEN=true")
    }

    @Test fun crossGridChecksCurrentSchemaButStagesOriginalTable() {
        val provider = NativeProvider().apply { absent = "favorites5x8" }
        ShadowContentResolver.registerProviderInternal(DesktopLayoutArchive.AUTHORITY, provider)
        val archive = fiveByEight()
        DesktopLayoutTool.checkCompatibility(RuntimeEnvironment.getApplication().contentResolver, archive, "6x8")
        assertEquals(listOf("settings", "favorites6x8"), provider.queries)
        assertTrue(provider.events.isEmpty())
        nativeRestore(provider, archive)
        assertTrue("insert:favorites5x8" in provider.events)
        assertEquals("backup_recover_complete", provider.events.last())
    }

    @Test fun crossGridStillRejectsMissingOrIncompatibleTables() {
        val provider = NativeProvider()
        ShadowContentResolver.registerProviderInternal(DesktopLayoutArchive.AUTHORITY, provider)
        val resolver = RuntimeEnvironment.getApplication().contentResolver
        for (missing in listOf("settings", "favorites6x8")) {
            provider.absent = missing
            assertThrows(IllegalStateException::class.java) {
                DesktopLayoutTool.checkCompatibility(resolver, fiveByEight(), "6x8")
            }
        }
        provider.absent = null
        val archive = fiveByEight()
        archive.getJSONArray("tables").getJSONObject(1).getJSONArray("columns").put(1, "unknown")
        rejects { DesktopLayoutTool.checkCompatibility(resolver, archive, "6x8") }
        assertTrue(provider.events.isEmpty())
    }

    @Test fun restoresBothSavedGridsAndPreservesFolderForLegacyFiles() {
        val old = LauncherGridSettings(LauncherGrid(4, 6), LauncherGrid(6, 8))
        val archive = fiveByEight()
        assertEquals(old.copy(workspace = LauncherGrid(5, 8)), DesktopLayoutArchive.grids(archive, old))
        val settings = JSONObject().put("workspace", "5x8").put("folder", "5x7")
        archive.put(DesktopLayoutArchive.GRID_SETTINGS, settings)
        val decoded = DesktopLayoutArchive.unwrap(DesktopLayoutArchive.wrap(archive))
        assertEquals(LauncherGridSettings(LauncherGrid(5, 7), LauncherGrid(5, 8)), DesktopLayoutArchive.grids(decoded, old))
        settings.put("workspace", "system").put("folder", "system")
        assertEquals(LauncherGridSettings(), DesktopLayoutArchive.grids(archive, old))
        settings.put("workspace", "6x8")
        rejects { DesktopLayoutArchive.validate(archive) }
        settings.put("workspace", "5x8").put("folder", "99x7")
        rejects { DesktopLayoutArchive.validate(archive) }
    }

    private fun failCommits(store: SharedPreferences, count: Int): SharedPreferences =
        object : SharedPreferences by store {
            var remaining = count
            override fun edit(): SharedPreferences.Editor {
                val delegate = store.edit()
                return object : SharedPreferences.Editor by delegate {
                    override fun commit() = delegate.commit() && remaining-- <= 0
                }
            }
        }

    @Test fun failedGridSyncOrNativeRestoreCompensatesPreferences() {
        val app = RuntimeEnvironment.getApplication()
        val local = app.getSharedPreferences("grid-local", 0)
        val remote = app.getSharedPreferences("grid-remote", 0)
        val old = LauncherGridSettings(LauncherGrid(4, 6), LauncherGrid(6, 8))
        val target = LauncherGridSettings(LauncherGrid(5, 7), LauncherGrid(5, 8))
        local.edit().putBoolean(Prefs.KEY_ENABLED, true).also(old::writeTo).commit()
        remote.edit().clear().putString("unrelated", "kept").commit()
        val before = local.all
        val remoteBefore = remote.all
        for (failure in listOf("local", "remote", "restart")) {
            var attempted = false
            assertThrows(IllegalStateException::class.java) {
                applyGridChange(
                    if (failure == "local") failCommits(local, 1) else local,
                    if (failure == "remote") failCommits(remote, 1) else remote, target,
                ) {
                    attempted = true
                    assertEquals(target, LauncherGridSettings.read(local))
                    assertEquals(target, LauncherGridSettings.read(remote))
                    error("Restart or native restore failed")
                }
            }
            assertEquals(failure == "restart", attempted)
            assertEquals(before, local.all)
            assertEquals(remoteBefore, remote.all)
        }
        assertThrows(GridRollbackFailure::class.java) {
            applyGridChange(local, failCommits(remote, 2), target) { fail("Unexpected restart") }
        }
        assertEquals(before, local.all)
        assertEquals("requested", applyGridChange(local, remote, target) { "requested" })
        assertEquals(target, LauncherGridSettings.read(local))
        assertEquals(target, LauncherGridSettings.read(remote))
        assertTrue(remote.getBoolean(Prefs.KEY_ENABLED, false))
    }
    @Test fun gridRollbackRestoresDistinctRawValuesAndDoesNotTouchConcurrentChanges() {
        val app = RuntimeEnvironment.getApplication()
        val local = app.getSharedPreferences("legacy-local", 0)
        val remote = app.getSharedPreferences("legacy-remote", 0)
        local.edit().putString(LauncherGridSettings.KEY_WORKSPACE, "05x07").putBoolean(Prefs.KEY_ENABLED, true).commit()
        remote.edit().putString(LauncherGridSettings.KEY_FOLDER, "6x6").putBoolean(Prefs.KEY_ENABLED, false).commit()
        val target = LauncherGridSettings(LauncherGrid(4, 6), LauncherGrid(5, 8))
        repeat(50) { i ->
            assertThrows(IllegalStateException::class.java) {
                applyGridChange(local, remote, target) {
                    remote.edit().putInt("other", i).commit()
                    error("Launcher rejected the grid")
                }
            }
            assertEquals("05x07", local.getString(LauncherGridSettings.KEY_WORKSPACE, null))
            assertFalse(local.contains(LauncherGridSettings.KEY_FOLDER))
            assertEquals("6x6", remote.getString(LauncherGridSettings.KEY_FOLDER, null))
            assertFalse(remote.contains(LauncherGridSettings.KEY_WORKSPACE))
            assertFalse(remote.getBoolean(Prefs.KEY_ENABLED, true))
            assertEquals(i, remote.getInt("other", -1))
        }
    }

    @Test fun restoresThroughNativeStagingBeforeCommit() {
        val provider = NativeProvider()
        nativeRestore(provider)
        assertEquals(listOf("backup_recover_start", "insert:settings", "insert:favorites4x6", "backup_recover_complete"), provider.events)
    }
    @Test fun refusedOrFailedImportsNeverCommitPartialLayout() {
        val refused = NativeProvider().apply { refuse = true }
        assertThrows(java.lang.reflect.InvocationTargetException::class.java) { nativeRestore(refused) }
        assertEquals(listOf("backup_recover_start"), refused.events)
        val failed = NativeProvider().apply { failInsert = true }
        assertThrows(java.lang.reflect.InvocationTargetException::class.java) { nativeRestore(failed) }
        assertFalse(failed.events.contains("backup_recover_complete"))
    }

    @Test fun restoreReportsCompletionOnlyAfterNativeCommitReturns() {
        val output = java.io.ByteArrayOutputStream()
        val original = System.out
        try {
            System.setOut(java.io.PrintStream(output))
            nativeRestore(NativeProvider())
        } finally { System.setOut(original) }
        val percentages = output.toString().lineSequence().mapNotNull(DesktopLayoutProgressReporter::parse).toList()
        assertEquals(0, percentages.first())
        assertEquals(100, percentages.last())
        assertEquals(percentages.sorted().distinct(), percentages)

        output.reset()
        try {
            System.setOut(java.io.PrintStream(output))
            assertThrows(java.lang.reflect.InvocationTargetException::class.java) {
                nativeRestore(NativeProvider().apply { failInsert = true })
            }
        } finally { System.setOut(original) }
        assertFalse(output.toString().lineSequence().mapNotNull(DesktopLayoutProgressReporter::parse).contains(100))
        output.reset()
        try {
            System.setOut(java.io.PrintStream(output))
            assertThrows(java.lang.reflect.InvocationTargetException::class.java) {
                nativeRestore(NativeProvider().apply { failCommit = true })
            }
        } finally { System.setOut(original) }
        assertFalse(output.toString().lineSequence().mapNotNull(DesktopLayoutProgressReporter::parse).contains(100))
    }
}
