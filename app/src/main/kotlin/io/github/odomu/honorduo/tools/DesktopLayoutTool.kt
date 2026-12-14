package io.github.odomu.honorduo.tools

import android.content.ContentResolver
import android.content.ContentProviderClient
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.Binder
import android.os.Looper
import android.os.Process
import io.github.odomu.honorduo.model.DesktopLayoutArchive
import io.github.odomu.honorduo.model.LauncherGridSettings
import io.github.odomu.honorduo.model.DesktopLayoutProgressReporter
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile

/** Short-lived app_process entry. No service, receiver, polling, or new exported permission. */
object DesktopLayoutTool {
    private val base = Uri.parse("content://${DesktopLayoutArchive.AUTHORITY}")

    @JvmStatic fun main(args: Array<String>) {
        try {
            check(Process.myUid() == 0) { "Root is required" }
            require((args.size == 2 && args[0] in setOf("backup", "check", "restore")) ||
                (args.size == 4 && args[0] == "backup"))
            if (Looper.myLooper() == null) Looper.prepareMainLooper()
            val thread = Class.forName("android.app.ActivityThread")
            val instance = thread.getDeclaredMethod("systemMain").invoke(null)
            val context = thread.getDeclaredMethod("getSystemContext").invoke(instance) as Context
            // app_process is not an ActivityManager-registered app. Acquire the provider
            // through the same external-provider path as Android's `content` command.
            val activityManager = Class.forName("android.app.ActivityManager").getDeclaredMethod("getService").invoke(null)
            val token = Binder()
            val acquire = activityManager.javaClass.methods.first { it.name == "getContentProviderExternal" && it.parameterCount == 4 }
            val holder = acquire.invoke(activityManager, DesktopLayoutArchive.AUTHORITY, 0, token, "HonorDuoXDesktop")
                ?: error("Launcher provider is not available")
            val nativeProvider = holder.javaClass.getField("provider").get(holder)
            val constructor = ContentProviderClient::class.java.declaredConstructors.first { it.parameterCount == 3 }
                .apply { isAccessible = true }
            val client = constructor.newInstance(context.contentResolver, nativeProvider, true) as ContentProviderClient
            val resolver = ContentResolver.wrap(client)
            val file = File(args[1])
            RandomAccessFile(File(file.parentFile, "operation.lock"), "rw").channel.use { channel ->
                val lock = channel.tryLock() ?: error("A desktop layout operation is already running")
                try { when (args[0]) {
                "backup" -> {
                    val payload = snapshot(context, resolver)
                    if (args.size == 4) {
                        // Use the measured layout if a grid change is still pending in the launcher.
                        val home = if (args[2] == DesktopLayoutArchive.SYSTEM) args[2] else payload.getString("grid")
                        payload.put(DesktopLayoutArchive.GRID_SETTINGS, JSONObject()
                            .put("workspace", home).put("folder", args[3]))
                        DesktopLayoutArchive.grids(payload, LauncherGridSettings())
                    }
                    val text = DesktopLayoutArchive.wrap(payload)
                    require(text.toByteArray().size <= DesktopLayoutArchive.MAX_BYTES)
                    file.writeText(text)
                    printProgress(100)
                    println("HONORDUOX_LAYOUT_OK:" + summary(payload))
                }
                "check" -> {
                    val payload = read(file)
                    val current = currentGrid(resolver)
                    checkCompatibility(resolver, payload, current)
                    println("HONORDUOX_LAYOUT_OK:" + summary(payload).put("currentGrid", current))
                }
                "restore" -> {
                    val payload = read(file)
                    checkCompatibility(resolver, payload, currentGrid(resolver))
                    restore(resolver, payload)
                    println("HONORDUOX_LAYOUT_OK:" + summary(payload))
                }
                } } finally { lock.release() }
            }
            runCatching {
                activityManager.javaClass.methods.first { it.name == "removeContentProviderExternalAsUser" && it.parameterCount == 3 }
                    .invoke(activityManager, DesktopLayoutArchive.AUTHORITY, token, 0)
            }
        } catch (error: Throwable) {
            val reason = if (error is java.lang.reflect.InvocationTargetException) error.cause ?: error else error
            val location = reason.stackTrace.firstOrNull { it.className.startsWith("io.github.odomu.honorduo.") }
            System.err.println("HONORDUOX_LAYOUT_ERROR:" + (reason.message ?: reason.javaClass.simpleName) +
                (location?.let { " [${it.fileName}:${it.lineNumber}]" } ?: ""))
            kotlin.system.exitProcess(1)
        }
        kotlin.system.exitProcess(0)
    }

    private fun read(file: File): JSONObject {
        require(file.isFile && file.length() in 1..DesktopLayoutArchive.MAX_BYTES.toLong())
        return DesktopLayoutArchive.unwrap(file.readText())
    }

    private fun version(context: Context) = context.packageManager.getPackageInfo(LauncherGridSettings.PACKAGE, 0).longVersionCode

    private fun snapshot(context: Context, resolver: ContentResolver): JSONObject {
        val progress = NativeProgress()
        progress.report(0)
        val grid = currentGrid(resolver)
        check(resolver.call(base, "checkSupportCloudbackup", null, null)?.getBoolean("supportCloudbackup") == true)
        resolver.call(base, "backup_start", null, Bundle())
        try {
            val protocol = resolver.call(base, "backup_query", null, null) ?: error("Native backup query failed")
            val uris = protocol.getStringArrayList("uri_list") ?: error("Native backup URI list missing")
            val tables = JSONArray()
            var count = 0
            for ((tableIndex, value) in uris.withIndex()) {
                // Keep every native favorite table, including the active extended grid.
                val name = Uri.parse(value).pathSegments.single()
                if (!DesktopLayoutArchive.supportsTable(name)) continue
                val uri = DesktopLayoutArchive.checkedUri(value)
                resolver.query(uri, null, null, null, null)?.use { cursor ->
                    val rows = JSONArray()
                    while (cursor.moveToNext()) {
                        require(++count <= DesktopLayoutArchive.MAX_ROWS)
                        val row = JSONArray()
                        for (column in 0 until cursor.columnCount) row.put(DesktopLayoutArchive.encodeCell(cursor, column))
                        rows.put(row)
                        progress.report((tableIndex * 95 + (cursor.position + 1) * 95 / maxOf(1, cursor.count)) / uris.size)
                    }
                    tables.put(JSONObject().put("uri", value).put("columns", JSONArray(cursor.columnNames.toList())).put("rows", rows))
                } // Optional native grid tables may not have been created yet.
                progress.report((tableIndex + 1) * 95 / uris.size)
            }
            return JSONObject().put("package", LauncherGridSettings.PACKAGE).put("launcherVersion", version(context))
                .put("protocol", protocol.getInt("version")).put("createdAt", System.currentTimeMillis())
                .put("grid", grid).put("tables", tables).also(DesktopLayoutArchive::validate)
        } finally {
            resolver.call(base, "backup_complete", null, null)
        }
    }

    private fun currentGrid(resolver: ContentResolver): String {
        val metrics = resolver.call(base, "getRecentAppsMaxDisplayItem", null, null) ?: error("Cannot read desktop grid")
        val x = metrics.getInt("cellNumX")
        val y = metrics.getInt("cellNumY")
        require(x in 1..99 && y in 1..99) { "Cannot read desktop grid" }
        return "${x}x$y"
    }

    internal fun checkCompatibility(resolver: ContentResolver, payload: JSONObject, current: String) {
        // Version metadata is informational. Check the actual native schemas instead of a version allowlist.
        // Ask only for live schemas here, not backup_query (which prepares temporary backup tables).
        val tables = payload.getJSONArray("tables")
        for (i in 0 until tables.length()) {
            val table = tables.getJSONObject(i)
            val uri = DesktopLayoutArchive.checkedUri(table.getString("uri"))
            // Honor creates temp_favorites<saved> at restore time. The saved table may not
            // exist on this device. Only use the active home schema for that exact family.
            val saved = payload.getString("grid")
            val schema = if (uri.path == "/favorites$saved" && current != saved &&
                (saved == "5x5" || LauncherGridSettings.parse(saved, LauncherGridSettings.workspaceColumns,
                    LauncherGridSettings.workspaceRows) != null)) {
                uri.buildUpon().path("/favorites$current").build()
            } else uri
            val schemaUri = schema.buildUpon().appendQueryParameter("SettingsExist", "true").build()
            resolver.query(schemaUri, null, "1=0", null, null)?.use { cursor ->
                val columns = table.getJSONArray("columns")
                require((0 until columns.length()).all { columns.getString(it) in cursor.columnNames }) {
                    "Desktop schema differs from backup: ${schema.pathSegments.single()}"
                }
            } ?: error("Unsupported native layout table: ${schema.pathSegments.single()}")
        }
    }

    private fun restore(resolver: ContentResolver, payload: JSONObject) {
        val progress = NativeProgress()
        progress.report(0)
        val tables = payload.getJSONArray("tables")
        val uris = ArrayList<String>()
        val counts = ArrayList<Int>()
        for (i in 0 until tables.length()) {
            uris.add(tables.getJSONObject(i).getString("uri"))
            counts.add(tables.getJSONObject(i).getJSONArray("rows").length())
        }
        val extras = Bundle().apply {
            putInt("version", payload.getInt("protocol"))
            putStringArrayList("uri_list", uris)
            putIntegerArrayList("count_list", counts)
        }
        val permit = resolver.call(base, "backup_recover_start", null, extras) ?: error("Native restore did not respond")
        check(permit.getBoolean("permit")) { "Native launcher refused this backup" }
        val accepted = permit.getStringArrayList("uri_list") ?: error("Missing accepted restore tables")
        check(accepted.toSet() == uris.indices.filter { counts[it] > 0 || Uri.parse(uris[it]).path == "/settings" }.map { uris[it] }.toSet()) {
            "Native launcher did not accept all layout tables"
        }
        val total = counts.indices.filter { uris[it] in accepted }.sumOf { counts[it] }.coerceAtLeast(1)
        var processed = 0
        // Individual insert invokes the ROM's conversion into temp_<table>. bulkInsert bypasses it.
        for (i in 0 until tables.length()) {
            val table = tables.getJSONObject(i)
            val value = table.getString("uri")
            if (value !in accepted) continue
            val columns = table.getJSONArray("columns").let { array -> (0 until array.length()).map(array::getString) }
            val rows = table.getJSONArray("rows")
            for (r in 0 until rows.length()) {
                val content = DesktopLayoutArchive.decodeRow(columns, rows.getJSONArray(r))
                // This is module-owned migration state, not a native launcher preference.
                if (Uri.parse(value).path != "/settings" || content.getAsString("filename") != "honorduox_workspace_grid") {
                    check(resolver.insert(Uri.parse(value), content) != null) {
                        "Native layout insertion failed; original layout was not committed"
                    }
                }
                progress.report(++processed * 94 / total)
            }
        }
        // This commits native temporary tables, restores settings/widget bindings and reloads the launcher.
        progress.report(95)
        resolver.call(base, "backup_recover_complete", null, null)
        progress.report(100)
    }

    private fun printProgress(percent: Int) {
        println(DesktopLayoutProgressReporter.PREFIX + percent)
        System.out.flush()
    }

    private class NativeProgress {
        private var last = -1
        fun report(percent: Int) {
            if (percent > last) { last = percent; printProgress(percent) }
        }
    }

    private fun summary(payload: JSONObject): JSONObject {
        val tables = payload.getJSONArray("tables")
        val active = (0 until tables.length()).map(tables::getJSONObject)
            .first { Uri.parse(it.getString("uri")).path == "/favorites${payload.getString("grid")}" }
        return JSONObject().put("createdAt", payload.getLong("createdAt")).put("grid", payload.getString("grid"))
            .put(DesktopLayoutArchive.GRID_SETTINGS, payload.optJSONObject(DesktopLayoutArchive.GRID_SETTINGS))
            .put("items", active.getJSONArray("rows").length()).put("launcherVersion", payload.getLong("launcherVersion"))
    }
}
