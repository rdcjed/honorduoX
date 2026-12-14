package io.github.odomu.honorduo.model

import android.content.SharedPreferences

internal data class LauncherGrid(val columns: Int, val rows: Int) {
    fun storedValue() = "${columns}x$rows"

    fun fits(
        availableWidth: Int,
        availableHeight: Int,
        cellWidth: Int,
        cellHeight: Int,
        columnGap: Int = 0,
        rowGap: Int = 0,
    ): Boolean {
        if (cellWidth <= 0 || cellHeight <= 0 || columnGap < 0 || rowGap < 0) return false
        return columns.toLong() * cellWidth + (columns - 1L) * columnGap <= availableWidth &&
            rows.toLong() * cellHeight + (rows - 1L) * rowGap <= availableHeight
    }
}

internal data class LauncherGridSettings(
    val folder: LauncherGrid? = null,
    val workspace: LauncherGrid? = null,
) {
    fun writeTo(editor: SharedPreferences.Editor) {
        if (folder == null) editor.remove(KEY_FOLDER)
        else editor.putString(KEY_FOLDER, folder.storedValue())
        if (workspace == null) editor.remove(KEY_WORKSPACE)
        else editor.putString(KEY_WORKSPACE, workspace.storedValue())
    }

    companion object {
        const val PACKAGE = "com.hihonor.android.launcher"
        private const val KEY_FOLDER = "launcher_folder_grid"
        private const val KEY_WORKSPACE = "launcher_workspace_grid"
        val folderColumns = 3..5
        val folderRows = 5..7
        val workspaceColumns = 4..6
        val workspaceRows = 6..8

        fun readWorkspace(preferences: SharedPreferences): LauncherGrid? =
            parse(runCatching { preferences.getString(KEY_WORKSPACE, null) }.getOrNull(), workspaceColumns, workspaceRows)

        fun readFolder(preferences: SharedPreferences): LauncherGrid? =
            parse(runCatching { preferences.getString(KEY_FOLDER, null) }.getOrNull(), folderColumns, folderRows)

        fun read(preferences: SharedPreferences) = LauncherGridSettings(
            folder = readFolder(preferences),
            workspace = readWorkspace(preferences),
        )

        fun parse(value: String?, columns: IntRange, rows: IntRange): LauncherGrid? {
            val columnCount = value?.substringBefore('x')?.toIntOrNull() ?: return null
            val rowCount = value.substringAfter('x', "").toIntOrNull() ?: return null
            return LauncherGrid(columnCount, rowCount).takeIf {
                columnCount in columns && rowCount in rows
            }
        }
    }
}
