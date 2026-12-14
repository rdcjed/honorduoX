package io.github.odomu.honorduo.ui.manager

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import io.github.odomu.honorduo.log.LogManager
import io.github.odomu.honorduo.model.DesktopFolderSummary
import io.github.odomu.honorduo.model.DesktopLayoutArchive
import io.github.odomu.honorduo.model.DesktopLayoutProgress
import io.github.odomu.honorduo.model.DesktopLayoutProgressReporter
import io.github.odomu.honorduo.model.DesktopLayoutStage
import io.github.odomu.honorduo.model.LauncherGridSettings
import org.json.JSONObject
import java.io.File
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.Semaphore

internal fun <T> withRestoreGrid(
    original: LauncherGridSettings,
    target: LauncherGridSettings,
    save: (LauncherGridSettings) -> Unit,
    commit: () -> T,
): T {
    if (target == original) return commit()
    try {
        save(target)
        return commit()
    } catch (failure: Throwable) {
        // saveLauncherGrid writes both local and remote preferences. Compensate even
        // if the second write failed before the native restore was started.
        try { save(original) } catch (rollback: Throwable) {
            throw IllegalStateException("Grid rollback failed", failure).also { it.addSuppressed(rollback) }
        }
        throw failure
    }
}

internal class DesktopLayoutManager(
    private val context: Context,
    private val repository: SettingsStore = SettingsStore(context),
    private val recording: () -> Boolean,
) {
    companion object { private val operation = Semaphore(1) }
    private inner class Trace(val name: String) {
        private var stage = "准备"
        fun event(message: String, failed: Boolean = false) {
            runCatching {
                if (recording()) LogManager.recordAppEvent(context, "$name · $message", failed)
            }
        }
        fun step(message: String) {
            stage = message
            event(message)
        }
        fun describe(payload: JSONObject) {
            runCatching {
                if (recording()) event("桌面版本 ${payload.getLong("launcherVersion")}，" +
                    "协议 ${payload.getInt("protocol")}，${DesktopFolderSummary.archive(payload)}")
            }.onFailure { event("无法统计文件夹，${it.javaClass.simpleName}") }
        }
        fun failure(error: Throwable) {
            // Never print provider error text, which can contain paths or app data.
            val detail = error.message.orEmpty().substringBefore(" [")
            val reason = when (detail.substringBefore(": ")) {
                "Layout checksum mismatch" -> "文件校验失败"
                "Desktop schema differs from backup", "Unsupported native layout table" -> {
                    val table = detail.substringAfter(": ", "").takeIf { it.matches(Regex("[A-Za-z0-9_]{1,64}")) }
                    "桌面数据结构不匹配，表=${table ?: "未知"}"
                }
                "Grid rollback failed" -> "网格设置回退失败，请使用恢复前备份"
                "Native launcher refused this backup" -> "桌面拒绝恢复"
                "Native launcher did not accept all layout tables" -> "桌面未接收所有布局表"
                "Native layout insertion failed; original layout was not committed" -> "临时表写入失败"
                "Desktop operation timed out; use the saved pre-restore backup if needed" -> "操作超时"
                else -> error.javaClass.simpleName
            }
            event("$stage 失败，$reason", failed = true)
        }
    }

    private fun <T> exclusive(name: String, block: Trace.() -> T): T {
        check(operation.tryAcquire()) { "A desktop layout operation is already running" }
        val trace = Trace(name)
        try {
            trace.event("开始")
            return trace.block()
        } catch (failure: Throwable) {
            trace.failure(failure)
            throw failure
        } finally { operation.release() }
    }
    private val directory = File(context.filesDir, "desktop-layout").apply { mkdirs() }
    private val input = File(directory, "selected.json")
    private val snapshot = File(directory, "snapshot.json")
    val rescue = File(directory, "before-restore.json")

    fun fileName() = "HonorDuoX_Desktop_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(Date())}.json"

    fun export(uri: Uri, onProgress: (DesktopLayoutProgress) -> Unit = {}) = exclusive("桌面备份") {
        val progress = DesktopLayoutProgressReporter(onProgress)
        progress.report(DesktopLayoutStage.CHECKING, 0)
        requireMainUser()
        snapshot.writeText("") // Keep ownership with the settings app when root writes the file.
        try {
            step("读取荣耀桌面")
            tool("backup", snapshot) { progress.range(DesktopLayoutStage.READING, 5, 75, it) }
            progress.report(DesktopLayoutStage.CHECKING, 78)
            step("校验布局")
            describe(DesktopLayoutArchive.unwrap(snapshot.readText()))
            progress.report(DesktopLayoutStage.SAVING, 80)
            step("保存文件")
            context.contentResolver.openOutputStream(uri, "wt")?.use { output ->
                copySnapshot(output) { progress.range(DesktopLayoutStage.SAVING, 80, 99, it) }
            }
                ?: error("Cannot save desktop layout")
            event("完成，${snapshot.length()} 字节")
        } finally { snapshot.delete() }
        progress.report(DesktopLayoutStage.COMPLETE, 100)
    }

    fun select(uri: Uri?): JSONObject = exclusive("桌面恢复预检") {
        requireMainUser()
        step(if (uri == null) "读取上次恢复前的布局" else "读取所选文件")
        context.contentResolver.takeIf { uri != null }?.openInputStream(uri!!)?.use { source ->
            input.outputStream().use { output ->
                val buffer = ByteArray(8192)
                var size = 0
                while (true) {
                    val read = source.read(buffer)
                    if (read < 0) break
                    size += read
                    require(size <= DesktopLayoutArchive.MAX_BYTES) { "Layout file is too large" }
                    output.write(buffer, 0, read)
                }
            }
        } ?: if (uri == null) rescue.copyTo(input, overwrite = true) else error("Cannot open layout file")
        step("校验布局")
        describe(DesktopLayoutArchive.unwrap(input.readText()))
        step("检查桌面兼容性")
        tool("check", input).also { event("通过，等待确认") }
    }

    fun restore(onProgress: (DesktopLayoutProgress) -> Unit = {}): JSONObject = exclusive("桌面恢复") {
        val progress = DesktopLayoutProgressReporter(onProgress)
        progress.report(DesktopLayoutStage.CHECKING, 0)
        requireMainUser()
        step("复核待恢复文件")
        val selected = tool("check", input)
        val original = repository.readLauncherGrid()
        val target = DesktopLayoutArchive.grids(selected, original)
        if (target != original) repository.requireLauncherGridAccess(target)
        event("目标 ${selected.getString("grid")}，共${selected.getInt("items")}条")
        progress.report(DesktopLayoutStage.CHECKING, 10)
        // Never overwrite the last rescue file unless a complete new snapshot has been verified.
        step("自动备份恢复前的桌面")
        snapshot.writeText("")
        tool("backup", snapshot) { progress.range(DesktopLayoutStage.ROLLBACK, 12, 32, it) }
        describe(DesktopLayoutArchive.unwrap(snapshot.readText()))
        progress.report(DesktopLayoutStage.ROLLBACK, 35)
        val previous = File(directory, "before-restore-previous.json")
        if (rescue.exists()) rescue.copyTo(previous, overwrite = true)
        val atomic = AtomicFile(rescue)
        val stream = atomic.startWrite()
        try {
            copySnapshot(stream) { progress.range(DesktopLayoutStage.ROLLBACK, 35, 39, it) }
            atomic.finishWrite(stream)
        } catch (error: Throwable) {
            atomic.failWrite(stream)
            throw error
        }
        snapshot.delete()
        step("同步备份网格")
        event("桌面=${target.workspace?.storedValue() ?: "系统"}，文件夹=${target.folder?.storedValue() ?: "系统"}")
        withRestoreGrid(original, target, repository::saveLauncherGrid) {
            step("写入桌面临时表")
            tool("restore", input) {
                if (it == 95) step("提交给荣耀桌面")
                progress.range(if (it >= 95) DesktopLayoutStage.FINALIZING else DesktopLayoutStage.RESTORING, 40, 99, it)
            }
        }
        event("系统提交完成，实际排版请对照桌面加载日志")
        input.delete()
        progress.report(DesktopLayoutStage.COMPLETE, 100)
        selected
    }

    private fun copySnapshot(output: OutputStream, onPercent: (Int) -> Unit) {
        val total = snapshot.length().coerceAtLeast(1)
        snapshot.inputStream().use { source ->
            val buffer = ByteArray(32 * 1024)
            var copied = 0L
            while (true) {
                val read = source.read(buffer)
                if (read < 0) break
                output.write(buffer, 0, read)
                copied += read
                onPercent((copied * 100 / total).toInt())
            }
        }
    }

    fun discardSelection() {
        Trace("桌面恢复").event("用户取消，未提交")
        input.delete()
    }

    private fun requireMainUser() {
        check(android.os.Process.myUserHandle().hashCode() == 0) { "Only the main Android user is supported" }
    }

    private fun tool(action: String, file: File, onProgress: (Int) -> Unit = {}): JSONObject {
        val apk = context.applicationInfo.sourceDir
        fun quote(value: String) = "'" + value.replace("'", "'\\''") + "'"
        val gridArgs = if (action == "backup") {
            val grids = repository.readLauncherGrid()
            " " + quote(grids.workspace?.storedValue() ?: DesktopLayoutArchive.SYSTEM) +
                " " + quote(grids.folder?.storedValue() ?: DesktopLayoutArchive.SYSTEM)
        } else ""
        val command = "CLASSPATH=${quote(apk)} /system/bin/app_process /system/bin " +
            "io.github.odomu.honorduo.tools.DesktopLayoutTool $action ${quote(file.absolutePath)}$gridArgs"
        val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
        // Drain concurrently and bound the operation so a failed provider cannot leave the UI busy forever.
        val output = StringBuilder()
        val reader = Thread {
            process.inputStream.bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    val percent = DesktopLayoutProgressReporter.parse(line)
                    if (percent != null) onProgress(percent)
                    else synchronized(output) { if (output.length < 32_768) output.appendLine(line) }
                }
            }
        }.apply { isDaemon = true; start() }
        if (!process.waitFor(120, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            reader.join(2000)
            error("Desktop operation timed out; use the saved pre-restore backup if needed")
        }
        reader.join(5000)
        val lines = synchronized(output) { output.toString().lines() }
        check(process.exitValue() == 0) {
            lines.lastOrNull { it.startsWith("HONORDUOX_LAYOUT_ERROR:") }?.substringAfter(':')
                ?: lines.takeLast(3).joinToString("\n").take(700)
        }
        val result = lines.lastOrNull { it.startsWith("HONORDUOX_LAYOUT_OK:") } ?: error("Native backup did not return a result")
        return JSONObject(result.substringAfter(':'))
    }
}
