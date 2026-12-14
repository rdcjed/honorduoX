package io.github.odomu.honorduo.model

import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/** A native provider snapshot, separate from the module's preference backup. */
internal object DesktopLayoutArchive {
    const val AUTHORITY = "com.hihonor.android.launcher.settings"
    const val MAX_BYTES = 32 * 1024 * 1024
    const val MAX_ROWS = 20_000
    const val GRID_SETTINGS = "launcherGrids"
    const val SYSTEM = "system"

    // Version 1 archives only recorded the live workspace. Never guess the folder grid.
    fun grids(data: JSONObject, current: LauncherGridSettings): LauncherGridSettings {
        val live = data.getString("grid")
        val workspace = LauncherGridSettings.parse(live, LauncherGridSettings.workspaceColumns, LauncherGridSettings.workspaceRows)
        if (!data.has(GRID_SETTINGS)) return current.copy(workspace = workspace)
        val saved = data.getJSONObject(GRID_SETTINGS)
        val home = saved.getString("workspace")
        val folder = saved.getString("folder")
        require(home == SYSTEM || (home == live && workspace?.storedValue() == home)) { "Invalid saved desktop grid" }
        val parsedFolder = LauncherGridSettings.parse(folder, LauncherGridSettings.folderColumns, LauncherGridSettings.folderRows)
        require(folder == SYSTEM || parsedFolder?.storedValue() == folder) { "Invalid saved folder grid" }
        return LauncherGridSettings(parsedFolder, workspace.takeUnless { home == SYSTEM })
    }
    private val namePattern = Regex("[A-Za-z_][A-Za-z0-9_]*")
    fun supportsTable(table: String): Boolean = table in setOf("settings", "drawer_page_all_apps", "ability_service", "ability_card", "ability_app_info") ||
        Regex("[A-Za-z_]*favorites[A-Za-z0-9_]*").matches(table)

    fun wrap(payload: JSONObject): String {
        val data = payload.toString()
        return JSONObject().put("format", "HonorDuoX.DesktopLayout").put("version", 1)
            .put("payload", data).put("sha256", digest(data)).toString()
    }

    fun unwrap(text: String): JSONObject {
        require(text.toByteArray(Charsets.UTF_8).size <= MAX_BYTES) { "Layout file is too large" }
        val envelope = JSONObject(text)
        require(envelope.getString("format") == "HonorDuoX.DesktopLayout" && envelope.getInt("version") == 1) {
            "Not a supported desktop layout backup"
        }
        val data = envelope.getString("payload")
        require(envelope.getString("sha256") == digest(data)) { "Layout checksum mismatch" }
        return JSONObject(data).also(::validate)
    }

    fun validate(payload: JSONObject) {
        require(payload.getString("package") == LauncherGridSettings.PACKAGE)
        require(Regex("[1-9][0-9]?x[1-9][0-9]?").matches(payload.getString("grid"))) { "Invalid desktop grid" }
        grids(payload, LauncherGridSettings())
        require(payload.getInt("protocol") > 0) { "Invalid launcher backup protocol" }
        require(payload.getLong("launcherVersion") > 0 && payload.getLong("createdAt") > 0)
        val tables = payload.getJSONArray("tables")
        require(tables.length() in 1..64)
        val seen = mutableSetOf<String>()
        var total = 0
        var activeRows = 0
        for (i in 0 until tables.length()) {
            val table = tables.getJSONObject(i)
            val uri = checkedUri(table.getString("uri"))
            val name = uri.pathSegments.single()
            require(seen.add(name)) { "Duplicate layout table" }
            val columns = table.getJSONArray("columns")
            val names = (0 until columns.length()).map { columns.getString(it) }
            require(names.size in 1..128 && names.distinct().size == names.size && names.all(namePattern::matches))
            val rows = table.getJSONArray("rows")
            total += rows.length()
            require(total <= MAX_ROWS)
            for (r in 0 until rows.length()) {
                val row = rows.getJSONArray(r)
                require(row.length() == columns.length())
                val values = decodeRow(names, row)
                if (name == "settings") {
                    val file = values.getAsString("filename") ?: error("Missing settings filename")
                    require(file.length <= 160 && Regex("[A-Za-z0-9_.-]+").matches(file) && !file.contains(".."))
                    require(values.getAsString("type") in setOf("string", "int", "long", "float", "boolean", "set"))
                    // The ROM emits unnamed child rows for string-set preferences.
                    require((values.getAsString("name")?.length ?: 0) <= 1024)
                }
            }
            if (name == "favorites${payload.getString("grid")}") activeRows = rows.length()
        }
        require("settings" in seen && activeRows > 0) { "Backup has no home screen layout" }
    }

    fun checkedUri(value: String): Uri {
        val uri = Uri.parse(value)
        require(uri.scheme == "content" && uri.authority == AUTHORITY && uri.fragment == null && uri.pathSegments.size == 1)
        val table = uri.pathSegments.single()
        require(namePattern.matches(table) && !table.startsWith("temp_"))
        require(supportsTable(table)) { "Unsupported layout table" }
        require(uri.getQueryParameter("CELLS_RESTORE") == "true")
        require(uri.queryParameterNames.all { it in setOf("CELLS_RESTORE", "INIT_WORKSCREEN") })
        return uri
    }

    fun encodeCell(cursor: Cursor, index: Int): Any = when (cursor.getType(index)) {
        Cursor.FIELD_TYPE_NULL -> JSONObject.NULL
        Cursor.FIELD_TYPE_INTEGER -> JSONObject().put("i", cursor.getLong(index).toString())
        Cursor.FIELD_TYPE_FLOAT -> JSONObject().put("f", cursor.getDouble(index))
        Cursor.FIELD_TYPE_BLOB -> JSONObject().put("b", Base64.encodeToString(cursor.getBlob(index), Base64.NO_WRAP))
        else -> JSONObject().put("s", cursor.getString(index))
    }

    fun decodeRow(columns: List<String>, row: JSONArray): ContentValues = ContentValues().apply {
        require(row.length() == columns.size)
        columns.forEachIndexed { index, name ->
            if (row.isNull(index)) putNull(name)
            else {
                val cell = row.getJSONObject(index)
                require(cell.length() == 1)
                when {
                    cell.has("i") -> put(name, cell.getString("i").toLong())
                    cell.has("f") -> put(name, cell.getDouble("f").also { require(it.isFinite()) })
                    cell.has("s") -> put(name, cell.getString("s"))
                    cell.has("b") -> put(name, Base64.decode(cell.getString("b"), Base64.NO_WRAP))
                    else -> error("Unknown layout value type")
                }
            }
        }
    }

    private fun digest(text: String) = MessageDigest.getInstance("SHA-256")
        .digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
}
