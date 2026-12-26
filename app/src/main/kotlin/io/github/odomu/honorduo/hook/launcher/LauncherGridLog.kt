package io.github.odomu.honorduo.hook.launcher

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Rect
import android.net.Uri
import android.util.Log
import android.view.View
import android.view.ViewGroup
import io.github.libxposed.api.XposedModule
import io.github.odomu.honorduo.hook.core.Refl
import io.github.odomu.honorduo.log.LogManager
import io.github.odomu.honorduo.model.DesktopFolderSummary
import io.github.odomu.honorduo.model.DesktopLayoutArchive
import io.github.odomu.honorduo.model.LauncherGrid
import io.github.odomu.honorduo.model.Prefs
import java.lang.ref.WeakReference

/** Package-ready runs before the launcher Application is available. */
internal object LauncherGridLog {
    private var app = WeakReference<Context>(null)
    private var prefs: SharedPreferences? = null
    private val startup = ArrayList<String>()

    fun start(preferences: SharedPreferences) {
        prefs = preferences
    }

    fun attach(application: Context) {
        val context = application.applicationContext ?: application
        app = WeakReference(context)
        startup.forEach { LogManager.sendGridEvent(context, it) }
        startup.clear()
    }

    fun recording() = runCatching { prefs?.getBoolean(Prefs.KEY_DEBUG_LOG, false) == true }.getOrDefault(false)

    /** Query only numeric columns on the log worker. Never delay or retry a launcher bind. */
    fun layout(stage: String, grid: LauncherGrid? = null) {
        val context = app.get() ?: return
        if (!recording()) return
        LogManager.sendGridEvent(context) {
            val suffix = grid?.storedValue().orEmpty()
            val uri = Uri.parse("content://${DesktopLayoutArchive.AUTHORITY}/favorites$suffix?notify=false")
            val summary = runCatching {
                context.contentResolver.query(uri, DesktopFolderSummary.projection, null, null, null)
                    ?.use(DesktopFolderSummary::live) ?: "桌面未返回数据"
            }.getOrElse { "无法读取排版，${it.javaClass.simpleName}" }
            "桌面布局 · $stage $suffix，$summary"
        }
    }

    /** A populated favorites table does not prove that the launcher bound or drew the cards. */
    fun visiblePages(workspace: ViewGroup, grid: LauncherGrid) {
        val context = app.get() ?: return
        if (!recording()) return
        runCatching {
            val summary = runCatching { describePages(workspace) }
                .getOrElse { "读取失败，${it.javaClass.simpleName}" }
            LogManager.sendGridEvent(context, "桌面实显 ${grid.storedValue()}，$summary")
        }
    }

    internal fun describePages(workspace: ViewGroup): String = buildString {
        fun Any.read(name: String) = Refl.methodNamed(javaClass, name, 0)?.invoke(this)
        val bounds = Rect()
        fun View.visible() = isShown && alpha > 0f && getGlobalVisibleRect(bounds)
        val current = workspace.read("getCurrentPage") as? Int
        val screen = Refl.methodNamed(workspace.javaClass, "getScreenIdByIndexAdaptRtl", 1)
        append("焦点=${workspace.hasWindowFocus()}，工作区可见=${workspace.visible()}，当前页=$current，总页数=${workspace.childCount}")
        val order = (0 until workspace.childCount).sortedByDescending { it == current }
        for (index in order.take(8)) {
            val page = workspace.getChildAt(index)
            val group = page.read("getShortcutsAndWidgets") as? ViewGroup ?: continue
            val id = screen?.invoke(workspace, index)
            var cards = 0
            var shown = 0
            var zero = 0
            var unknown = 0
            var sample: String? = null
            val onScreen = workspace.visible() && page.visible() && group.visible()
            for (i in 0 until group.childCount) {
                val view = group.getChildAt(i)
                if (view.javaClass.simpleName != "CardFolder") continue
                cards++
                if (onScreen && view.visible()) shown++
                val calc = view.read("getCardFolderWorkspace")?.read("getCalculator")
                val px = calc?.read("getCardFolderIconSizeNotEdge") as? Int
                if (px == null) unknown++ else if (px <= 0) zero++
                if (sample == null) sample = "${view.width}×${view.height} 预览=${px ?: "?"}px"
            }
            append("；页$index 屏$id 可见=$onScreen 共${group.childCount}项 卡片$cards 框可见$shown 零尺寸$zero")
            if (unknown > 0) append(" 未知$unknown")
            if (sample != null) append(" $sample")
        }
    }

    fun write(module: XposedModule, level: Int, message: String, error: Throwable? = null) {
        // Diagnostics must never interrupt a grid bind or prevent the native method from running.
        runCatching {
            if (error == null) module.log(level, "HonorDuoXLauncher", message)
            else module.log(level, "HonorDuoXLauncher", message, error)
        }
        runCatching {
            if (prefs?.getBoolean(Prefs.KEY_DEBUG_LOG, false) != true) return
            val detail = if (error == null) message else "$message，${error.javaClass.simpleName}"
            val context = app.get()
            if (context != null) LogManager.sendGridEvent(context, detail.take(512))
            else if (startup.size < 12) startup.add(detail.take(512))
        }.onFailure { Log.w("HonorDuoXLauncher", "Cannot forward grid event", it) }
    }
}
