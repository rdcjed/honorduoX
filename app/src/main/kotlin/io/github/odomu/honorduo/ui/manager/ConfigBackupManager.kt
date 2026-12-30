/*
 * Copyright (C) 2026 yixing233 and HyperDuo contributors
 * Copyright (C) 2026 odomu and HonorDuo contributors
 *
 * This file is part of HonorDuo, a fork of HyperDuo, released under the GNU
 * General Public License v3.0. See the LICENSE file at the repository root, or
 * <https://www.gnu.org/licenses/gpl-3.0.html>.
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package io.github.odomu.honorduo.ui.manager

import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.util.AtomicFile
import android.util.JsonReader
import android.util.JsonToken
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import io.github.odomu.honorduo.R
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.DecorSettings
import io.github.odomu.honorduo.model.LauncherGridSettings
import io.github.odomu.honorduo.model.ModuleSettings
import io.github.odomu.honorduo.model.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.json.JSONArray
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Manages backup export and restore operations in a self-contained controller.
 *
 * Encapsulates Android storage access framework (SAF) launcher registration,
 * background JSON serialization/deserialization, and dispatching result callbacks.
 */
class BackupManager(
    private val context: Context,
    private val repository: SettingsStore,
    private val scope: CoroutineScope,
    private val onExportSuccess: (String) -> Unit,
    private val onImportSuccess: (count: Int, changes: String) -> Unit,
    private val onAuthorSuccess: () -> Unit,
    private val onError: (message: String) -> Unit,
) {
    internal lateinit var exportLauncher: ActivityResultLauncher<String>
    internal lateinit var importLauncher: ActivityResultLauncher<Array<String>>

    fun exportBackup() {
        exportLauncher.launch(ConfigBackupManager.createBackupFileName())
    }

    fun importBackup() {
        importLauncher.launch(arrayOf("application/json"))
    }

    fun useAuthorConfig() {
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    ConfigBackupManager.applyAuthorConfig(context, repository) {
                        SmallestDisplayWidth(repository).reapplySaved()
                    }
                }
            }
            result.fold(onSuccess = { onAuthorSuccess() },
                onFailure = { onError(it.message.orEmpty()) })
        }
    }

    internal fun handleExport(uri: Uri?) {
        if (uri == null) return
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val changes = linkedSetOf<String>()
                    val json = ConfigBackupManager.exportToJson(context, changes)
                    context.contentResolver.openOutputStream(uri, "wt")?.use { stream ->
                        stream.write(json.toByteArray(Charsets.UTF_8))
                    } ?: throw IllegalStateException("Cannot open output stream")
                    changes.joinToString(", ")
                }
            }
            result.fold(
                onSuccess = onExportSuccess,
                onFailure = { onError(it.message.orEmpty()) },
            )
        }
    }

    internal fun handleImport(uri: Uri?) {
        if (uri == null) return
        importSettings { ConfigBackupManager.importFromJson(context, uri, repository, it) }
    }

    suspend fun hasPreviousConfig(): Boolean = withContext(Dispatchers.IO) {
        File(context.noBackupFilesDir, ConfigBackupManager.RECOVERY_FILE).isFile
    }

    fun restorePreviousConfig() {
        importSettings { ConfigBackupManager.restorePrevious(context, repository, changes = it) }
    }

    private fun importSettings(load: (MutableSet<String>) -> Int) {
        scope.launch {
            val changes = linkedSetOf<String>()
            val result = withContext(Dispatchers.IO) {
                runCatching { load(changes) }
            }
            result.fold(
                onSuccess = { count -> onImportSuccess(count, changes.joinToString(", ")) },
                onFailure = { onError(it.message.orEmpty()) },
            )
        }
    }
}

/**
 * Remembers a [BackupManager] instance wired with ActivityResult launchers.
 */
@Composable
fun rememberBackupManager(
    context: Context,
    repository: SettingsStore,
    onExportSuccess: (String) -> Unit,
    onImportSuccess: (count: Int, changes: String) -> Unit,
    onAuthorSuccess: () -> Unit,
    onError: (message: String) -> Unit,
): BackupManager {
    val scope = rememberCoroutineScope()
    val manager = remember(context, repository, onExportSuccess, onImportSuccess, onAuthorSuccess, onError) {
        BackupManager(context, repository, scope, onExportSuccess, onImportSuccess, onAuthorSuccess, onError)
    }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri -> manager.handleExport(uri) }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri -> manager.handleImport(uri) }

    manager.exportLauncher = exportLauncher
    manager.importLauncher = importLauncher
    return manager
}

/**
 * Backup and restore serialization utility: exports all shared preference entries to a JSON
 * document, and restores preferences from an external backup JSON file.
 */
internal object ConfigBackupManager {

    private const val FILE_PREFIX = "${Prefs.TAG}_Backup_"
    private const val BACKUP_VERSION = 2
    private const val MAX_IMPORT_BYTES = 4 * 1024 * 1024

    fun createBackupFileName(): String {
        val date = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
        return "$FILE_PREFIX$date.json"
    }

    /**
     * Serializes all current preferences to a formatted JSON string.
     */
    fun exportToJson(context: Context, changes: MutableSet<String> = linkedSetOf()): String {
        val prefs = context.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
        val raw = snapshot(context, prefs.all)
        val checked = prepare(context, prefs, raw, changes)
        val root = snapshot(context, checked.values)
        if (checked.skipped.isNotEmpty()) root.put("skipped", JSONArray(checked.skipped))
        val json = root.toString(2)
        require(json.toByteArray(Charsets.UTF_8).size <= MAX_IMPORT_BYTES) { "Backup exceeds 4 MiB" }
        return json
    }

    private fun snapshot(context: Context, all: Map<String, *>): JSONObject {
        val root = JSONObject()
        root.put("version", BACKUP_VERSION)
        root.put("timestamp", System.currentTimeMillis())
        root.put("package", context.packageName)
        root.put("launcherIconHidden", isLauncherIconHidden(context))

        val data = JSONObject()
        val types = JSONObject()
        for ((key, value) in all) {
            when (value) {
                is Boolean -> data.put(key, value)
                is Int -> data.put(key, value)
                is Long -> {
                    data.put(key, value)
                    types.put(key, "long")
                }
                is Float -> {
                    data.put(key, value.toDouble())
                    types.put(key, "float")
                }
                is String -> data.put(key, value)
                is Set<*> -> data.put(key, JSONArray(value.filterIsInstance<String>()))
            }
        }
        root.put("preferences", data)
        if (types.length() != 0) root.put("types", types)
        return root
    }

    /**
     * Reads a backup JSON payload from [uri] and restores preferences.
     *
     * @return Count of restored keys, or throws on read/parse error.
     */
    fun importFromJson(context: Context, uri: Uri, repository: SettingsStore,
                       changes: MutableSet<String> = linkedSetOf()): Int {
        val root = context.contentResolver.openInputStream(uri)?.use(::readBackup)
            ?: throw IllegalArgumentException("Cannot open backup file")
        return restore(context, root, repository, changes = changes)
    }

    private fun readBackup(stream: InputStream): JSONObject {
        // The picker also accepts arbitrary files from providers without a known length.
        val buffer = ByteArray(8192)
        val bytes = ByteArrayOutputStream()
        while (true) {
            val count = stream.read(buffer)
            if (count < 0) break
            require(count > 0 && bytes.size() + count <= MAX_IMPORT_BYTES) { "Invalid backup size" }
            bytes.write(buffer, 0, count)
        }
        val text = bytes.toByteArray().decodeToString(throwOnInvalidSequence = true).removePrefix("\uFEFF")
        require('\u0000' !in text) { "Invalid backup text" }
        return JsonReader(text.reader()).use { reader ->
            val root = readValue(reader, 0) as? JSONObject ?: throw IllegalArgumentException("Invalid backup format")
            require(reader.peek() == JsonToken.END_DOCUMENT) { "Unexpected data after backup" }
            root
        }
    }

    // JSONObject(String) silently keeps the last occurrence of a key. Check decoded
    // names before insertion, including escaped names in preferences and types.
    private fun readValue(reader: JsonReader, depth: Int): Any {
        require(depth <= 16) { "Backup nesting too deep" }
        return when (reader.peek()) {
            JsonToken.BEGIN_OBJECT -> JSONObject().apply {
                reader.beginObject()
                while (reader.hasNext()) {
                    val name = reader.nextName()
                    require(!has(name)) { "Duplicate backup key: ${name.take(64)}" }
                    put(name, readValue(reader, depth + 1))
                }
                reader.endObject()
            }
            JsonToken.BEGIN_ARRAY -> JSONArray().apply {
                reader.beginArray()
                while (reader.hasNext()) put(readValue(reader, depth + 1))
                reader.endArray()
            }
            JsonToken.STRING -> reader.nextString()
            JsonToken.BOOLEAN -> reader.nextBoolean()
            JsonToken.NUMBER -> reader.nextString().let { n ->
                n.toIntOrNull() ?: n.toLongOrNull() ?: n.toDouble().also { require(it.isFinite()) }
            }
            JsonToken.NULL -> { reader.nextNull(); JSONObject.NULL }
            else -> throw IllegalArgumentException("Invalid backup value")
        }
    }

    /** Applies the bundled appearance snapshot while preserving this installation's app state. */
    fun applyAuthorConfig(context: Context, repository: SettingsStore, afterApply: () -> Unit = {}): Int {
        val json = context.resources.openRawResource(R.raw.author_config).bufferedReader(Charsets.UTF_8).use { it.readText() }
        val root = JSONObject(json)
        val data = root.getJSONObject("preferences")
        val local = context.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
        if (local.contains(Prefs.KEY_IGNORE_UPDATE_VERSION)) {
            data.put(Prefs.KEY_IGNORE_UPDATE_VERSION, local.getString(Prefs.KEY_IGNORE_UPDATE_VERSION, ""))
        }
        if (local.contains("app_first_launch")) {
            data.put("app_first_launch", local.getBoolean("app_first_launch", false))
        }
        return restore(context, root, repository, afterApply = afterApply)
    }

    private fun decode(root: JSONObject, packageName: String): Map<String, Any> {
        val version = root.opt("version") ?: 1
        require(version is Int && version in 1..BACKUP_VERSION) { "Unsupported backup version" }
        // Early exports and the bundled author preset may omit the package.
        val owner = root.opt("package")
        require(owner == null || owner == packageName ||
            owner == "io.github.odomu.honorduo" || owner == "com.honor.duo") { "Unrelated backup" }
        require(!root.has("launcherIconHidden") || root.get("launcherIconHidden") is Boolean)
        val data = root.optJSONObject("preferences")
            ?: throw IllegalArgumentException("Invalid backup format: missing preferences object")
        // A fresh installation can export defaults with no explicit preferences.
        // A bare empty object, however, must never be interpreted as a reset.
        require(data.length() > 0 || (version == BACKUP_VERSION && root.opt("package") == packageName &&
            root.opt("timestamp") is Number && root.has("launcherIconHidden"))) { "Empty backup" }
        val types = root.optJSONObject("types")
        require(!root.has("types") || types != null)
        types?.keys()?.forEach { key ->
            require(data.opt(key) is Number && types.get(key) in listOf("float", "long")) { "Invalid type for $key" }
        }
        return data.keys().asSequence().associateWith { key ->
            val value = data.get(key)
            when {
                types?.optString(key) == "long" -> {
                    require(value is Int || value is Long) { "Invalid long for $key" }
                    (value as Number).toLong()
                }
                types?.optString(key) == "float" || value is Double -> {
                    (value as Number).toFloat().also { require(it.isFinite()) }
                }
                value is Boolean || value is Int || value is Long || value is String -> value
                value is JSONArray -> (0 until value.length()).map { index ->
                    requireNotNull(value.get(index) as? String) { "Invalid set for $key" }
                }.toSet()
                else -> throw IllegalArgumentException("Invalid setting $key")
            }
        }
    }

    private data class Prepared(
        val values: Map<String, Any>,
        val skipped: Set<String>,
        val mergeOnly: Boolean,
    )

    // Device geometry must never be guessed. Keep the receiving phone's valid
    // setting when an old export carries an unsupported grid or display width.
    private val geometry = setOf(LauncherGridSettings.KEY_FOLDER, LauncherGridSettings.KEY_WORKSPACE,
        Prefs.KEY_SMALLEST_DISPLAY_WIDTH)

    private fun prepare(context: Context, prefs: SharedPreferences, root: JSONObject,
                        changes: MutableSet<String>): Prepared {
        val values = decode(root, context.packageName).toMutableMap()
        val complete = root.opt("version") == BACKUP_VERSION && root.opt("package") == context.packageName &&
            root.opt("timestamp") is Number && root.has("launcherIconHidden")
        val skipped = linkedSetOf<String>()
        if (complete) {
            val omitted = root.optJSONArray("skipped")
            require(!root.has("skipped") || omitted != null)
            if (omitted != null) for (i in 0 until omitted.length()) {
                val key = omitted.getString(i)
                require(key in geometry && key !in values && skipped.add(key)) {
                    context.getString(R.string.backup_invalid_key, key)
                }
            }
            fun adjust(key: String, range: IntRange, fallback: Int? = null) {
                val stored = values[key] as? Int ?: return
                if (stored !in range) {
                    values[key] = fallback ?: stored.coerceIn(range)
                    changes.add(key)
                }
            }
            adjust(Prefs.KEY_STATUS_ICON_SCALE, Prefs.MIN_STATUS_ICON_SCALE..Prefs.MAX_STATUS_ICON_SCALE)
            adjust(Prefs.KEY_APP_LANGUAGE, Prefs.APP_LANG_SYSTEM..Prefs.APP_LANG_EN, Prefs.DEF_APP_LANGUAGE)
            adjust(Prefs.KEY_LOG_LEVEL, Prefs.LOG_LEVEL_OFF..Prefs.LOG_LEVEL_DEBUG, Prefs.DEF_LOG_LEVEL)
            for (key in geometry) {
                val v = values[key] ?: continue
                val invalid = when (key) {
                    LauncherGridSettings.KEY_FOLDER -> v is String && LauncherGridSettings.parse(v,
                        LauncherGridSettings.folderColumns, LauncherGridSettings.folderRows) == null
                    LauncherGridSettings.KEY_WORKSPACE -> v is String && LauncherGridSettings.parse(v,
                        LauncherGridSettings.workspaceColumns, LauncherGridSettings.workspaceRows) == null
                    else -> v is Int && v !in smallestWidthRange
                }
                if (invalid) {
                    values.remove(key)
                    skipped.add(key)
                }
            }
            changes.addAll(skipped)
        }
        val recognized = validate(context, prefs, values, root.has("package"), changes.takeIf { complete })
        val mergeOnly = !recognized && (values.isNotEmpty() || skipped.isNotEmpty())
        require(!mergeOnly || complete) { "No recognized HonorDuoX settings" }
        return Prepared(values, skipped, mergeOnly)
    }

    // Exercise the same typed reads as the app, including inactive styles, before
    // notifying any listeners or replacing the active SharedPreferences file.
    private fun validate(
        context: Context, prefs: SharedPreferences, values: MutableMap<String, Any>,
        hasPackage: Boolean, adjustments: MutableSet<String>?,
    ): Boolean {
        // Count actual reads by the settings parsers, including style-specific keys.
        // Default values alone must never validate an unrelated preferences object.
        var recognized = false
        var lastKey: String? = null
        fun invalid(key: String?) = context.getString(R.string.backup_invalid_key, key.orEmpty().take(64))
        val staged = object : SharedPreferences by prefs {
            private fun value(key: String?): Any? {
                val item = values[key] ?: return null
                lastKey = key
                if (hasPackage || key !in genericKeys) recognized = true
                return item
            }
            override fun contains(key: String?) = key in values
            override fun getInt(key: String?, defValue: Int) = (value(key) ?: defValue) as Int
            override fun getBoolean(key: String?, defValue: Boolean) = (value(key) ?: defValue) as Boolean
            override fun getString(key: String?, defValue: String?) = (value(key) ?: defValue) as String?
        }
        try {
            val density = context.resources.displayMetrics.density
            ModuleSettings.from(staged, density)
            for (style in listOf(Prefs.STYLE_RING, Prefs.STYLE_RECT, Prefs.STYLE_CAPSULE)) {
                ModuleSettings.from(staged, density, style)
            }
            require(staged.getInt(Prefs.KEY_APP_LANGUAGE, Prefs.DEF_APP_LANGUAGE) in
                Prefs.APP_LANG_SYSTEM..Prefs.APP_LANG_EN) { "Invalid app language" }
            require(staged.getInt(Prefs.KEY_LOG_LEVEL, Prefs.DEF_LOG_LEVEL) in
                Prefs.LOG_LEVEL_OFF..Prefs.LOG_LEVEL_DEBUG) { "Invalid log level" }
            require(staged.getInt(Prefs.KEY_STATUS_ICON_SCALE, Prefs.DEF_STATUS_ICON_SCALE) in
                Prefs.MIN_STATUS_ICON_SCALE..Prefs.MAX_STATUS_ICON_SCALE) { "Invalid status icon scale" }
            staged.getString(Prefs.KEY_IGNORE_UPDATE_VERSION, "")
            staged.getBoolean("app_first_launch", false)
            if (staged.contains(LauncherGridSettings.KEY_FOLDER)) {
                requireNotNull(LauncherGridSettings.readFolder(staged)) { invalid(LauncherGridSettings.KEY_FOLDER) }
            }
            if (staged.contains(LauncherGridSettings.KEY_WORKSPACE)) {
                requireNotNull(LauncherGridSettings.readWorkspace(staged)) { invalid(LauncherGridSettings.KEY_WORKSPACE) }
            }
            if (staged.contains(Prefs.KEY_SMALLEST_DISPLAY_WIDTH)) {
                require(staged.getInt(Prefs.KEY_SMALLEST_DISPLAY_WIDTH, 0) in smallestWidthRange) {
                    "Invalid display width"
                }
            }
            staged.getString(DecorSettings.KEY, null)?.let { raw ->
                require(raw.length <= DecorSettings.MAX_LENGTH) { "Invalid appearance settings" }
                val seen = HashSet<String>()
                val obsolete = HashSet<String>()
                var extraLength = 0
                if (raw.isNotEmpty()) for (entry in raw.split(';')) {
                    val key = entry.substringBefore('=')
                    val value = entry.substringAfter('=', "").toIntOrNull()
                    require(key.isNotBlank() && value != null && seen.add(key)) { invalid(key) }
                    // Keep unknown keys for compatibility with other app versions.
                    val option = Decor.entries.firstOrNull { it.key == key }
                    if (option == null) {
                        if (key !in DecorSettings.legacyKeys) {
                            extraLength += entry.length + if (extraLength == 0) 0 else 1
                            require(extraLength <= DecorSettings.MAX_EXTRA_LENGTH) { "Too many unknown appearance settings" }
                        }
                        continue
                    }
                    // Match DecorSettings.read: an unsupported numeric option
                    // falls back to its default, without changing sibling keys.
                    if (value !in option.range) {
                        requireNotNull(adjustments) { invalid(key) }.add(key)
                        obsolete.add(key)
                    }
                }
                if (obsolete.isNotEmpty()) {
                    values[DecorSettings.KEY] = raw.split(';')
                        .filterNot { it.substringBefore('=') in obsolete }.joinToString(";")
                }
            }
            return recognized
        } catch (error: ClassCastException) {
            throw IllegalArgumentException(invalid(lastKey), error)
        }
    }

    private fun replace(prefs: SharedPreferences, values: Map<String, *>, mergeOnly: Boolean = false) {
        val editor = prefs.edit()
        if (!mergeOnly) editor.clear()
        for ((key, value) in values) {
            when (value) {
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Float -> editor.putFloat(key, value)
                is String -> editor.putString(key, value)
                is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
                else -> error("Invalid setting $key")
            }
        }
        check(editor.commit()) { "Could not save restored preferences" }
    }

    internal const val RECOVERY_FILE = "HonorDuoX_before_import.json"

    private val genericKeys = setOf(Prefs.KEY_ENABLED, Prefs.KEY_APP_LANGUAGE, Prefs.KEY_DEBUG_LOG,
        Prefs.KEY_LOG_LEVEL, Prefs.KEY_IGNORE_UPDATE_VERSION, "app_first_launch")

    @Synchronized
    internal fun restorePrevious(context: Context, repository: SettingsStore,
                                 changes: MutableSet<String> = linkedSetOf(), afterApply: () -> Unit = {}): Int {
        val backup = AtomicFile(File(context.noBackupFilesDir, RECOVERY_FILE))
        val root = backup.openRead().use(::readBackup)
        return restore(context, root, repository, recovering = true, changes = changes, afterApply = afterApply)
    }

    @Synchronized
    private fun restore(
        context: Context, root: JSONObject, repository: SettingsStore,
        recovering: Boolean = false, changes: MutableSet<String> = linkedSetOf(), afterApply: () -> Unit = {},
    ): Int {
        val prefs = context.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
        // Only the private, app-written undo snapshot represents an exact state.
        // External imports still go through migration and all validation below.
        val checked = if (recovering) {
            require(root.opt("package") == context.packageName && root.opt("version") == BACKUP_VERSION &&
                root.opt("timestamp") is Number && root.has("launcherIconHidden")) { "Invalid recovery snapshot" }
            Prepared(decode(root, context.packageName), emptySet(), mergeOnly = false)
        } else prepare(context, prefs, root, changes)
        val values = checked.values.toMutableMap()
        val imported = values.size
        if (!checked.mergeOnly) for (key in checked.skipped) {
            val local = when (key) {
                LauncherGridSettings.KEY_FOLDER -> LauncherGridSettings.readFolder(prefs)?.storedValue()
                LauncherGridSettings.KEY_WORKSPACE -> LauncherGridSettings.readWorkspace(prefs)?.storedValue()
                else -> repository.getSmallestDisplayWidth()
            }
            if (local != null) values[key] = local
        }
        val previous = prefs.all
        val hidden = isLauncherIconHidden(context)
        val destination = File(context.noBackupFilesDir, RECOVERY_FILE)
        val pending = File(context.noBackupFilesDir, "$RECOVERY_FILE.pending")
        val backup = AtomicFile(pending)
        // Recovery must record the original snapshot, not a migrated export.
        val bytes = snapshot(context, previous).toString(2).toByteArray(Charsets.UTF_8)
        require(bytes.size <= MAX_IMPORT_BYTES) { "Recovery backup is too large" }
        fun writeRecovery() {
            val output = backup.startWrite()
            try {
                output.write(bytes)
                backup.finishWrite(output)
            } catch (failure: Throwable) {
                backup.failWrite(output)
                throw failure
            }
            check(backup.readFully().contentEquals(bytes)) { "Could not verify recovery backup" }
        }
        // Verify the new snapshot before applying anything. Publish it atomically
        // only after success, keeping any previous undo point on failure.
        fun publishRecovery() {
            Files.move(pending.toPath(), destination.toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        }
        val first = !destination.exists()
        val target = if (checked.mergeOnly) hidden else root.opt("launcherIconHidden") as? Boolean ?: hidden
        try {
            writeRecovery()
            if (first) publishRecovery()
        } catch (failure: Throwable) {
            backup.delete()
            throw failure
        }
        try {
            replace(prefs, values, checked.mergeOnly)
            if (target != hidden) {
                setLauncherIconHidden(context, target)
                check(isLauncherIconHidden(context) == target) { "Could not update launcher icon" }
            }
            try {
                repository.syncAllToFramework(requireCommit = true)
            } catch (failure: Exception) {
                throw IllegalStateException(context.getString(R.string.backup_framework_failed), failure)
            }
            afterApply()
            if (!first) publishRecovery()
        } catch (failure: Throwable) {
            val rollback = runCatching { replace(prefs, previous) }
            if (target != hidden) setLauncherIconHidden(context, hidden)
            val sync = runCatching { repository.syncAllToFramework(requireCommit = true) }
            if (rollback.isFailure || sync.isFailure || isLauncherIconHidden(context) != hidden) {
                throw IllegalStateException(context.getString(R.string.config_rollback_failed), failure)
            }
            throw failure
        } finally {
            backup.delete()
        }
        return imported
    }
}

private fun launcherAlias(context: Context): ComponentName =
    ComponentName(context.packageName, Prefs.LAUNCHER_ALIAS)

internal fun isLauncherIconHidden(context: Context): Boolean = try {
    context.packageManager.getComponentEnabledSetting(launcherAlias(context)) ==
        PackageManager.COMPONENT_ENABLED_STATE_DISABLED
} catch (_: Throwable) {
    false
}

internal fun setLauncherIconHidden(context: Context, hidden: Boolean) {
    try {
        context.packageManager.setComponentEnabledSetting(
            launcherAlias(context),
            if (hidden) {
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            } else {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            },
            PackageManager.DONT_KILL_APP,
        )
    } catch (_: Throwable) {
    }
}
