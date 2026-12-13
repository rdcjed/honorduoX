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
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import io.github.odomu.honorduo.R
import io.github.odomu.honorduo.model.DecorSettings
import io.github.odomu.honorduo.model.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.json.JSONArray
import java.io.BufferedReader
import java.io.InputStreamReader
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
    private val onExportSuccess: () -> Unit,
    private val onImportSuccess: (count: Int) -> Unit,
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
                    ConfigBackupManager.applyAuthorConfig(context, repository)
                    SmallestDisplayWidth(repository).reapplySaved()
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
                    context.contentResolver.openOutputStream(uri)?.use { stream ->
                        val json = ConfigBackupManager.exportToJson(context)
                        stream.write(json.toByteArray(Charsets.UTF_8))
                    } ?: throw IllegalStateException("Cannot open output stream")
                }
            }
            result.fold(
                onSuccess = { onExportSuccess() },
                onFailure = { onError(it.message.orEmpty()) },
            )
        }
    }

    internal fun handleImport(uri: Uri?) {
        if (uri == null) return
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    ConfigBackupManager.importFromJson(context, uri, repository)
                }
            }
            result.fold(
                onSuccess = { count -> onImportSuccess(count) },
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
    onExportSuccess: () -> Unit,
    onImportSuccess: (count: Int) -> Unit,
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

    fun createBackupFileName(): String {
        val date = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
        return "$FILE_PREFIX$date.json"
    }

    /**
     * Serializes all current preferences to a formatted JSON string.
     */
    fun exportToJson(context: Context): String {
        val prefs = context.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
        val all = prefs.all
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
        return root.toString(2)
    }

    /**
     * Reads a backup JSON payload from [uri] and restores preferences.
     *
     * @return Count of restored keys, or throws on read/parse error.
     */
    fun importFromJson(context: Context, uri: Uri, repository: SettingsStore): Int {
        val jsonString = context.contentResolver.openInputStream(uri)?.use { stream ->
            BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
        } ?: throw IllegalArgumentException("Cannot open backup file")

        return restore(context, JSONObject(jsonString), repository)
    }

    /** Applies the bundled appearance snapshot while preserving this installation's app state. */
    fun applyAuthorConfig(context: Context, repository: SettingsStore): Int {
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
        return restore(context, root, repository)
    }

    private fun restore(context: Context, root: JSONObject, repository: SettingsStore): Int {
        require(root.optInt("version", 1) in 1..BACKUP_VERSION) { "Unsupported backup version" }
        val data = root.optJSONObject("preferences")
            ?: throw IllegalArgumentException("Invalid backup format: missing preferences object")
        val types = root.optJSONObject("types")
        require(!data.has(DecorSettings.KEY) || data.get(DecorSettings.KEY) is String) {
            "Invalid appearance settings"
        }

        val prefs = context.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
        val editor = prefs.edit()
        // Restore means "make this the configuration", not "merge": keys absent from the
        // backup must go back to their defaults, otherwise a value written after the
        // backup was taken survives and the file is only half-applied.
        editor.clear()
        var count = 0

        val keys = data.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val value = data.get(key)
            when (value) {
                is Boolean -> editor.putBoolean(key, value)
                is Number -> when (types?.optString(key)) {
                    "float" -> editor.putFloat(key, value.toFloat())
                    "long" -> editor.putLong(key, value.toLong())
                    else -> when (value) {
                        is Int -> editor.putInt(key, value)
                        is Long -> editor.putLong(key, value)
                        else -> editor.putFloat(key, value.toFloat())
                    }
                }
                is String -> editor.putString(key, value)
                is JSONArray -> {
                    editor.putStringSet(key, (0 until value.length()).map { value.getString(it) }.toSet())
                }
                else -> continue
            }
            count++
        }
        // commit, not apply: the framework push below reads the file through a different
        // process and must see the restored values, not the ones it replaces.
        check(editor.commit()) { "Could not save restored preferences" }
        if (root.has("launcherIconHidden")) {
            setLauncherIconHidden(context, root.getBoolean("launcherIconHidden"))
        }

        // Push restored preferences to the framework service and refresh active state
        repository.syncAllToFramework()
        return count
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
