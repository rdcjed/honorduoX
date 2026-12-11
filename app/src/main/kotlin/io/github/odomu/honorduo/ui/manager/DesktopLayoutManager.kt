package io.github.odomu.honorduo.ui.manager

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import io.github.odomu.honorduo.model.DesktopLayoutArchive
import io.github.odomu.honorduo.model.DesktopLayoutProgress
import io.github.odomu.honorduo.model.DesktopLayoutProgressReporter
import io.github.odomu.honorduo.model.DesktopLayoutStage
import org.json.JSONObject
import java.io.File
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.Semaphore

internal class DesktopLayoutManager(private val context: Context) {
    companion object { private val operation = Semaphore(1) }
    private fun <T> exclusive(block: () -> T): T {
        check(operation.tryAcquire()) { "A desktop layout operation is already running" }
        try { return block() } finally { operation.release() }
    }
    private val directory = File(context.filesDir, "desktop-layout").apply { mkdirs() }
    private val input = File(directory, "selected.json")
    private val snapshot = File(directory, "snapshot.json")
    val rescue = File(directory, "before-restore.json")

    fun fileName() = "HonorDuoX_Desktop_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(Date())}.json"

    fun export(uri: Uri, onProgress: (DesktopLayoutProgress) -> Unit = {}) = exclusive {
        val progress = DesktopLayoutProgressReporter(onProgress)
        progress.report(DesktopLayoutStage.CHECKING, 0)
        requireMainUser()
        snapshot.writeText("") // Keep ownership with the settings app when root writes the file.
        try {
            tool("backup", snapshot) { progress.range(DesktopLayoutStage.READING, 5, 75, it) }
            progress.report(DesktopLayoutStage.CHECKING, 78)
            DesktopLayoutArchive.unwrap(snapshot.readText())
            progress.report(DesktopLayoutStage.SAVING, 80)
            context.contentResolver.openOutputStream(uri, "wt")?.use { output ->
                copySnapshot(output) { progress.range(DesktopLayoutStage.SAVING, 80, 99, it) }
            }
                ?: error("Cannot save desktop layout")
        } finally { snapshot.delete() }
        progress.report(DesktopLayoutStage.COMPLETE, 100)
    }

    fun select(uri: Uri?): JSONObject = exclusive {
        requireMainUser()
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
        DesktopLayoutArchive.unwrap(input.readText())
        tool("check", input)
    }

    fun restore(onProgress: (DesktopLayoutProgress) -> Unit = {}): JSONObject = exclusive {
        val progress = DesktopLayoutProgressReporter(onProgress)
        progress.report(DesktopLayoutStage.CHECKING, 0)
        requireMainUser()
        val selected = tool("check", input)
        progress.report(DesktopLayoutStage.CHECKING, 10)
        // Never overwrite the last rescue file unless a complete new snapshot has been verified.
        snapshot.writeText("")
        tool("backup", snapshot) { progress.range(DesktopLayoutStage.ROLLBACK, 12, 32, it) }
        DesktopLayoutArchive.unwrap(snapshot.readText())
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
        tool("restore", input) {
            progress.range(if (it >= 95) DesktopLayoutStage.FINALIZING else DesktopLayoutStage.RESTORING, 40, 99, it)
        }
        // Restore native layout data only. HonorDuoX keeps its current custom grid preferences.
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

    fun discardSelection() { input.delete() }

    private fun requireMainUser() {
        check(android.os.Process.myUserHandle().hashCode() == 0) { "Only the main Android user is supported" }
    }

    private fun tool(action: String, file: File, onProgress: (Int) -> Unit = {}): JSONObject {
        val apk = context.applicationInfo.sourceDir
        fun quote(value: String) = "'" + value.replace("'", "'\\''") + "'"
        val command = "CLASSPATH=${quote(apk)} /system/bin/app_process /system/bin " +
            "io.github.odomu.honorduo.tools.DesktopLayoutTool $action ${quote(file.absolutePath)}"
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
