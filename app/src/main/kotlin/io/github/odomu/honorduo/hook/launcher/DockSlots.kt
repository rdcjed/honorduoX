package io.github.odomu.honorduo.hook.launcher

import android.content.ContentResolver
import android.view.View
import android.view.ViewGroup
import io.github.libxposed.api.XposedModule
import io.github.odomu.honorduo.hook.core.Refl
import io.github.odomu.honorduo.model.*
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import kotlin.math.roundToInt

/** The phone launcher persists Dock positions as linear ranks, including during drag. */
internal object DockSlots {
    private const val DOCK_PROBE = false
    @Volatile private var occupied = 0

    private val loading = ThreadLocal<Boolean>()
    private val validatingCount = ThreadLocal<Int>()
    private val layouts = WeakHashMap<View, Placement>()
    private var container: java.lang.reflect.Method? = null
    private var countX: java.lang.reflect.Method? = null
    private var rankField: java.lang.reflect.Field? = null
    private var tmpField: java.lang.reflect.Field? = null
    private var portraitRankField: java.lang.reflect.Field? = null
    private var usePortraitRank: java.lang.reflect.Field? = null
    private var temporary: java.lang.reflect.Field? = null
    private var iconSize: java.lang.reflect.Method? = null
    private var ready = false
    private class DockPointer(val x: Float, val y: Float)
    private val dragPointer = ThreadLocal<DockPointer>()
    private val dropPhase = ThreadLocal<Boolean>()
    private class ActivePlan(host: View, val plan: DockDropPlan) : View.OnAttachStateChangeListener {
        private val owner = WeakReference(host)
        val host: View? get() = owner.get()
        override fun onViewAttachedToWindow(v: View) = Unit
        override fun onViewDetachedFromWindow(v: View) {
            if (activePlan === this) clearGuide()
        }
    }
    private var activePlan: ActivePlan? = null

    private fun selectRank(host: View, candidate: Int, capacity: Int): Int? {
        val current = activePlan?.takeIf { it.host === host }
        if (dropPhase.get() == true && current != null) return current.plan.target(capacity)
        if (candidate !in 0 until capacity) return null
        if (current != null) {
            current.plan.hover(candidate)
            return current.plan.target(capacity)
        }
        if (activePlan != null) clearGuide()
        activePlan = ActivePlan(host, DockDropPlan(candidate)).also(host::addOnAttachStateChangeListener)
        return candidate
    }

    private class Placement(val grid: DockGrid, val left: Float, val top: Float, children: ViewGroup) {
        val containerRef = WeakReference(children)
        fun x(rank: Int) = left + grid.x(rank)
        fun y(rank: Int) = top + grid.y(rank)
        fun nearest(x: Float, y: Float, previous: Int = -1) = grid.nearest(x - left, y - top, previous)
    }

    private val guidePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private var guideHost = java.lang.ref.WeakReference<View>(null)
    private var highlighted = -1

    private fun clearGuide() {
        val old = guideHost.get()
        guideHost.clear()
        highlighted = -1
        activePlan?.let { it.host?.removeOnAttachStateChangeListener(it) }
        activePlan = null
        (old?.parent as? View)?.invalidate()
    }

    private fun highlight(host: View, rank: Int) {
        if (guideHost.get() === host && highlighted == rank) return
        guideHost = java.lang.ref.WeakReference(host)
        highlighted = rank
        (host.parent as? View)?.invalidate()
    }

    private val probe = arrayOf("", "", "", "", "")
    private val probePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private var probeUntil = 0L

    private fun recordProbe(stage: Int, value: String) {
        if (!DOCK_PROBE) return
        val host = layouts.keys.firstOrNull { layouts[it]?.grid?.lines == 2 && it.isShown } ?: return
        probe[stage] = value
        probeUntil = android.os.SystemClock.uptimeMillis() + 5500
        (host.parent as? View)?.invalidate()
    }

    private fun drawProbe(canvas: android.graphics.Canvas, dock: View) {
        if (!DOCK_PROBE || android.os.SystemClock.uptimeMillis() > probeUntil) return
        val density = dock.resources.displayMetrics.density
        probePaint.style = android.graphics.Paint.Style.FILL
        probePaint.textSize = 12f * density
        val line = 15f * density
        for (i in probe.indices) {
            val y = line * (i + 1)
            probePaint.color = 0xe0191820.toInt()
            canvas.drawRect(4f, y - line + 2f, dock.width * 0.47f, y + 3f, probePaint)
            probePaint.color = 0xffffe28a.toInt()
            canvas.drawText(probe[i], 9f, y - 2f, probePaint)
        }
    }

    fun drawGuide(canvas: android.graphics.Canvas, dock: View) {
        drawProbe(canvas, dock)
        val host = guideHost.get() ?: return
        if (host.parent !== dock) return
        val p = layouts[host] ?: return
        val save = canvas.save()
        canvas.translate(host.left.toFloat(), host.top.toFloat())
        canvas.concat(host.matrix)
        val density = host.resources.displayMetrics.density
        val half = minOf(31f * density, p.grid.cell * 0.47f)
        val r = half * 0.38f
        for (i in 0 until p.grid.count) {
            val x = p.left + p.grid.x(i)
            val y = p.y(i)
            guidePaint.style = android.graphics.Paint.Style.FILL
            guidePaint.color = if (i == highlighted) 0x804f9bff.toInt() else 0x44000000
            canvas.drawRoundRect(x - half, y - half, x + half, y + half, r, r, guidePaint)
            if (i == highlighted) {
                guidePaint.style = android.graphics.Paint.Style.STROKE
                guidePaint.strokeWidth = 2f * density
                guidePaint.color = 0xff9ad8ff.toInt()
                canvas.drawRoundRect(x - half, y - half, x + half, y + half, r, r, guidePaint)
            }
        }
        canvas.restoreToCount(save)
    }

    fun install(module: XposedModule, loader: ClassLoader, settings: () -> DecorSettings) {
        val pkg = LauncherGridSettings.PACKAGE
        val app = Refl.cls(pkg + ".LauncherApplication", loader) ?: return
        val task = Refl.cls(pkg + ".LoaderTask", loader) ?: return
        val cells = Refl.cls(pkg + ".CellLayout", loader) ?: return
        val params = Refl.cls(pkg + ".CellLayout\$LayoutParams", loader) ?: return
        val group = Refl.cls(pkg + ".ShortcutAndWidgetContainer", loader) ?: return
        val int = Int::class.javaPrimitiveType!!
        val out = IntArray::class.java
        val maximum = Refl.method(app, "getDockMaxIconNum") ?: return
        val load = Refl.method(task, "calculateWorkspaceSize", ContentResolver::class.java) ?: return
        val count = Refl.method(task, "loadHotseatCellCountX", ContentResolver::class.java) ?: return
        val confirmOrder = Refl.method(task, "confirmHotseatIconOrder", List::class.java)
        val workspace = Refl.cls(pkg + ".Workspace", loader) ?: return
        val hotseat = Refl.cls(pkg + ".Hotseat", loader) ?: return
        val getCells = Refl.method(hotseat, "getLayout") ?: return
        val map = Refl.method(workspace, "mapPointFromSelfToSibling", View::class.java, FloatArray::class.java) ?: return
        val nativeCenter = Refl.method(cells, "cellToDockCenterPoint", int, int, out, cells) ?: return
        val exact = Refl.method(cells, "pointToCellExact", int, int, out) ?: return
        val center = Refl.method(cells, "regionToCenterPoint", int, int, int, int, out) ?: return
        val layout = Refl.method(group, "onLayout", Boolean::class.javaPrimitiveType!!, int, int, int, int) ?: return
        iconSize = Refl.method(Refl.cls(pkg + ".BubbleTextView", loader), "getIconSize")
        container = Refl.method(cells, "getShortcutsAndWidgets") ?: return
        countX = Refl.method(cells, "getCountX") ?: return
        rankField = Refl.field(params, "cellX") ?: return
        tmpField = Refl.field(params, "tmpCellX") ?: return
        portraitRankField = Refl.field(params, "cellXPort")
        usePortraitRank = Refl.field(params, "usePortCoords")
        temporary = Refl.field(params, "useTmpCoords") ?: return

        // ART can inline the native five-icon maximum in the cold-start loader,
        // independently of the drag methods that accept larger hotseats.
        val coldStartChecks = setOf("calculateWorkspaceSize", "confirmHotseatIconOrder",
            "confirmHotseatIconSize", "loadWorkspaceElements")
        task.declaredMethods.filter { it.name in coldStartChecks }.forEach { method ->
            runCatching { module.deoptimize(method) }
        }
        if (confirmOrder?.returnType == Void.TYPE) {
            module.launcherHook(confirmOrder).setId("honorduox-dock-validate-saved").intercept { chain ->
                val saved = (chain.getArg(0) as? List<*>)?.size ?: return@intercept chain.proceed()
                val previous = validatingCount.get()
                validatingCount.set(saved)
                try { chain.proceed() } finally {
                    if (previous == null) validatingCount.remove() else validatingCount.set(previous)
                }
            }
        }
        // The occupancy arrays are allocated before the database count is read. Reserve
        // space for the largest supported grid only on that loader thread, then protect
        // all existing ranks even when a smaller preset is selected.
        module.launcherHook(load).setId("honorduox-dock-load").intercept { chain ->
            loading.set(true)
            try { chain.proceed() } finally { loading.remove() }
        }
        module.launcherHook(count).setId("honorduox-dock-count").intercept { chain ->
            val result = chain.proceed()
            if (result is Int && result >= 0) occupied = result
            loading.remove()
            result
        }
        module.launcherHook(layout).setId("honorduox-dock-reflow").intercept { chain ->
            val children = chain.thisObject as? ViewGroup
            val host = children?.parent as? View
            val p = host?.let { layouts[it] }
            if (children != null && p != null) {
                for (i in 0 until children.childCount) restoreChild(children.getChildAt(i))
            }
            val result = chain.proceed()
            if (children != null && p != null) runCatching { position(children, p) }
            result
        }
        // The page indicator remains a drop target even when invisible. Limit
        // interception to a phone Dock that actually overlaps the indicator.
        val navigation = Refl.cls(pkg + ".QuickNavigationView", loader)
        Refl.method(navigation, "isDropEnabled")?.let {
            module.launcherHook(it).setId("honorduox-dock-divider").intercept { chain ->
                val view = chain.thisObject as? View ?: return@intercept chain.proceed()
                if (layouts.keys.any { host ->
                        val dock = host.parent as? View
                        val owner = dock?.parent as? View
                        owner != null && owner.parent === view.parent && host.isShown &&
                            owner.y + dock.y < view.bottom && owner.y + dock.y + dock.height > view.top
                    }) false else chain.proceed()
            }
        }
        // No new folders when dropping app icons onto the phone's Dock.
        // Leave existing folders and the normal workspace behaviour intact.
        workspace.declaredMethods.filter { method ->
            method.returnType == Boolean::class.javaPrimitiveType &&
                ((method.name == "willCreateUserFolder" && method.parameterTypes.getOrNull(1) == cells) ||
                    (method.name == "createUserFolderIfNecessary" && method.parameterTypes.getOrNull(2) == cells))
        }.forEach { method ->
            val layoutArg = if (method.name == "willCreateUserFolder") 1 else 2
            module.launcherHook(method).setId("honorduox-dock-no-folder-" + method.name).intercept { chain ->
                val targetLayout = chain.getArg(layoutArg) as? View
                if (settings().on(Decor.Dock) && targetLayout != null &&
                    (layouts.containsKey(targetLayout) || hotseat.isInstance(targetLayout.parent?.parent))) {
                    false
                } else chain.proceed()
            }
        }
        // ART can inline the one-line coordinate mapper and capacity getter.
        val manager = Refl.cls(pkg + ".hotseat.HotseatManager", loader)
        val controller = Refl.cls(pkg + ".DragController", loader)
        if (DOCK_PROBE) {
            Refl.method(controller, "findDropTarget", int, int, out)?.let { hit ->
                module.launcherHook(hit).setId("honorduox-dock-probe-hit").intercept { chain ->
                    val result = chain.proceed()
                    recordProbe(0, "TOUCH " + chain.getArg(0) + "," + chain.getArg(1) +
                        " " + (result?.javaClass?.simpleName ?: "-"))
                    result
                }
            }
        }
        listOf(workspace to setOf("onDragOver", "onDrop", "acceptDrop", "preprocessDragInsertToDock",
            "insertIconToDock", "getNeedMoveView", "resetDockLayoutPort", "visualizeDropIfNeeded"),
            manager to setOf("changeDockIconSize"), controller to setOf("findDropTarget", "getQuickNaviDropTarget")
        ).forEach { (type, names) ->
            type?.declaredMethods?.filter { it.name in names }?.forEach { method ->
                runCatching { module.deoptimize(method) }
            }
        }
        Refl.method(workspace, "onDragEnd")?.let {
            module.launcherHook(it).setId("honorduox-dock-end").intercept { chain ->
                clearGuide()
                val result = chain.proceed()
                layouts.keys.toList().forEach { host ->
                    host.requestLayout()
                    // The stock drop animation can reset the child scale after layout.
                    host.postDelayed({
                        if (host.isAttachedToWindow && layouts.containsKey(host) && activePlan == null)
                            host.requestLayout()
                    }, 500L)
                }
                result
            }
        }
        val dragClass = Refl.cls(pkg + ".DropTarget\$DragObject", loader)
        val itemClass = Refl.cls(pkg + ".ItemInfo", loader)
        val px = Refl.field(dragClass, "x")
        val py = Refl.field(dragClass, "y")
        val complete = Refl.field(dragClass, "dragComplete")
        if (dragClass != null && px != null && py != null) {
            for (name in listOf("onDragOver", "acceptDrop", "onDrop")) {
                val method = Refl.method(workspace, name, dragClass) ?: continue
                module.launcherHook(method).setId("honorduox-pointer-" + name).intercept { chain ->
                    val data = chain.getArg(0)
                    val previous = dragPointer.get()
                    val phase = dropPhase.get()
                    dropPhase.set(name != "onDragOver")
                    if (data != null) {
                        dragPointer.set(DockPointer(px.getInt(data).toFloat(), py.getInt(data).toFloat()))
                    }
                    try { chain.proceed() } catch (failure: Throwable) {
                        clearGuide()
                        throw failure
                    } finally {
                        if (previous == null) dragPointer.remove() else dragPointer.set(previous)
                        if (phase == null) dropPhase.remove() else dropPhase.set(phase)
                    }
                }
            }
            Refl.method(workspace, "onDragExit", dragClass)?.let { method ->
                module.launcherHook(method).setId("honorduox-dock-guide-exit").intercept { chain ->
                    val data = chain.getArg(0)
                    if (data == null || complete?.getBoolean(data) != true) clearGuide()
                    chain.proceed()
                }
            }
        }
        if (dragClass != null && itemClass != null) {
            val inserting = Refl.field(workspace, "mIsInsertIconToDock")
                ?.takeIf { it.type == Boolean::class.javaPrimitiveType }
            Refl.method(workspace, "preprocessDragInsertToDock", dragClass, itemClass)?.let {
                module.launcherHook(it).setId("honorduox-drag-check").intercept { chain ->
                    val result = chain.proceed()
                    if (result == null) clearGuide()
                    // Native insertion iterates only to childCount, missing the last
                    // icon after an interior hole. Let createArea use the gap instead.
                    val host = result as? View
                    val grid = host?.let { layouts[it]?.grid }
                    if (grid?.lines == 2 && inserting?.getBoolean(chain.thisObject) == true) {
                        val slots = countX?.invoke(host) as? Int
                        val children = container?.invoke(host) as? ViewGroup
                        if (slots != null && children != null &&
                            reuseDockVacancy(grid.lines, slots, children.childCount)) {
                            inserting.setBoolean(chain.thisObject, false)
                        }
                    }
                    val drag = chain.getArg(0)
                    if (DOCK_PROBE) recordProbe(1, "DOCK " + px?.get(drag) + "," + py?.get(drag) +
                        " hit=" + (result != null))
                    result
                }
            }
        }
        // Workspace uses hotseat-relative pixels for drag-over, acceptance and drop.
        // Map once at that boundary so even the stock X-only insertion and reorder
        // algorithms see the same linear rank. Leave the launcher's vacancy checks intact.
        module.launcherHook(map).setId("honorduox-dock-drag").intercept { chain ->
            val result = chain.proceed()
            val owner = chain.getArg(0) as? View ?: return@intercept result
            if (!hotseat.isInstance(owner)) return@intercept result
            val host = getCells.invoke(owner) as? View ?: return@intercept result
            val p = layouts[host] ?: return@intercept result
            val dock = host.parent as? View ?: return@intercept result
            val point = chain.getArg(1) as FloatArray
            if (point.size < 2) return@intercept result
            // The launcher also biases its visual centre by the original grab
            // offset. Use the same finger point for both the frame and the drop.
            val pointer = if (p.grid.lines == 2) dragPointer.get() else null
            val local = floatArrayOf(pointer?.x ?: (point[0] + owner.left),
                pointer?.y ?: (point[1] + owner.top))
            val inverse = android.graphics.Matrix()
            for (view in arrayOf(owner, dock, host)) {
                local[0] -= view.left
                local[1] -= view.top
                if (!view.matrix.invert(inverse)) return@intercept result
                inverse.mapPoints(local)
            }
            val previous = activePlan?.takeIf { it.host === host }?.plan?.requested
                ?: if (guideHost.get() === host) highlighted else -1
            val candidate = p.nearest(local[0], local[1], previous)
            val countNow = countX?.invoke(host) as? Int ?: return@intercept result
            val rank = if (p.grid.lines == 2) selectRank(host, candidate, countNow)
                else candidate.takeIf { it in 0 until countNow }
            if (rank == null) return@intercept result
            if (DOCK_PROBE) recordProbe(2, "MAP " + local[0].roundToInt() + "," +
                local[1].roundToInt() + " mid=" + p.y(0).roundToInt() + " rank=" + rank)
            highlight(host, rank)
            val centerPx = IntArray(2)
            nativeCenter.invoke(host, rank, 0, centerPx, host)
            val neighbor = IntArray(2)
            nativeCenter.invoke(host, if (rank == 0) 1 else rank - 1, 0, neighbor, host)
            val pitch = kotlin.math.abs(neighbor[0] - centerPx[0]).coerceAtLeast(1)
            p.grid.mapDrag(local[0] - p.left, local[1] - p.top, rank, centerPx, pitch, point)
            if (p.grid.lines == 2 && dropPhase.get() == true) point[0] = centerPx[0].toFloat()
            result
        }
        module.launcherHook(exact).setId("honorduox-dock-hit").intercept { chain ->
            val result = chain.proceed()
            val p = (chain.thisObject as? View)?.let { layouts[it] }
            if (p != null) {
                val xy = chain.getArg(2) as IntArray
                xy[0] = p.nearest((chain.getArg(0) as Int).toFloat(), (chain.getArg(1) as Int).toFloat())
                xy[1] = 0
            }
            result
        }
        module.launcherHook(center).setId("honorduox-dock-center").intercept { chain ->
            val result = chain.proceed()
            val p = (chain.thisObject as? View)?.let { layouts[it] }
            if (p != null && chain.getArg(2) == 1 && chain.getArg(3) == 1) {
                val rank = chain.getArg(0) as Int
                if (rank in 0 until p.grid.count) {
                    val xy = chain.getArg(4) as IntArray
                    xy[0] = (p.left + p.grid.x(rank)).roundToInt()
                    xy[1] = (p.y(rank)).roundToInt()
                }
            }
            result
        }
        module.launcherHook(maximum).setId("honorduox-dock-capacity").intercept { chain ->
            val original = chain.proceed() as Int
            if (original !in 1..8) return@intercept original

            if (loading.get() == true) maxOf(16, occupied)
            else settings().dockCapacity(original, maxOf(occupied, validatingCount.get() ?: 0))
        }
        ready = true
        runCatching { installNativePlan(module, cells, nativeCenter) }
            .onFailure { android.util.Log.w("HonorDuoXLauncher", "Dock move plan unavailable", it) }
        runCatching { installDropAlignment(module, loader, pkg, workspace, cells) }
            .onFailure { android.util.Log.w("HonorDuoXLauncher", "Dock drop alignment unavailable", it) }
    }

    private fun preparePlanFromWorkspace(workspace: View, host: View, p: Placement) {
        if (p.grid.lines != 2 || activePlan?.host === host) return
        val pointer = dragPointer.get() ?: return
        val workspaceXY = IntArray(2)
        val hostXY = IntArray(2)
        workspace.getLocationOnScreen(workspaceXY)
        host.getLocationOnScreen(hostXY)
        var sx = 1f
        var sy = 1f
        var view: View? = host
        while (view != null) {
            if (view.rotation != 0f) return
            sx *= view.scaleX
            sy *= view.scaleY
            view = view.parent as? View
        }
        if (sx <= 0f || sy <= 0f) return
        val x = (workspaceXY[0] + pointer.x - hostXY[0]) / sx
        val y = (workspaceXY[1] + pointer.y - hostXY[1]) / sy
        if (x !in 0f..host.width.toFloat() || y !in 0f..host.height.toFloat()) return
        val capacity = countX?.invoke(host) as? Int ?: return
        val rank = selectRank(host, p.nearest(x, y), capacity) ?: return
        highlight(host, rank)
    }

    private fun installNativePlan(
        module: XposedModule, cells: Class<*>, nativeCenter: java.lang.reflect.Method,
    ) {
        val int = Int::class.javaPrimitiveType!!
        val out = IntArray::class.java
        val create = Refl.method(cells, "createArea", int, int, int, int, int, int,
            View::class.java, out, out, int) ?: return
        val nearest = Refl.method(cells, "findNearestArea", int, int, int, int) ?: return
        // The native launcher solver still performs collision checks and moves existing items.
        // Make its initial single-cell candidate use the same rank as the visible Dock guide.
        val solving = ThreadLocal<Pair<View, Int>>()
        cells.declaredMethods.filter { it.name == "simpleSwap" || it.name == "getDirectionVectorForDrop" }
            .forEach { method -> runCatching { module.deoptimize(method) } }
        module.launcherHook(nearest).setId("honorduox-dock-solver-rank").intercept { chain ->
            val candidate = solving.get()
            if (candidate != null && chain.thisObject === candidate.first &&
                chain.getArg(2) == 1 && chain.getArg(3) == 1) {
                intArrayOf(candidate.second, 0)
            } else chain.proceed()
        }
        installRankShift(module, cells, solving)
        module.launcherHook(create).setId("honorduox-dock-native-plan").intercept { chain ->
            val host = chain.thisObject as? View ?: return@intercept chain.proceed()
            val plan = activePlan?.takeIf { it.host === host }?.plan ?: return@intercept chain.proceed()
            val p = layouts[host] ?: return@intercept chain.proceed()
            if (p.grid.lines != 2 || chain.getArg(4) != 1 || chain.getArg(5) != 1) {
                return@intercept chain.proceed()
            }
            val capacity = countX?.invoke(host) as? Int ?: return@intercept chain.proceed()
            val rank = plan.target(capacity) ?: return@intercept chain.proceed()
            val native = IntArray(2)
            nativeCenter.invoke(host, rank, 0, native, host)
            val args = chain.args.toTypedArray()
            args[0] = native[0]
            args[1] = native[1]
            val previous = solving.get()
            solving.set(host to rank)
            val result = try { chain.proceed(args) } finally {
                if (previous == null) solving.remove() else solving.set(previous)
            }
            val mode = chain.getArg(9) as? Int
            if (DOCK_PROBE) recordProbe(4, "AREA " + mode + " expected=" + rank +
                " actual=" + (result as? IntArray)?.firstOrNull())
            if (mode in 0..2 && result is IntArray && result.size >= 2 && result[1] == 0 &&
                plan.nativeResult(result[0], capacity)) {
                highlight(host, plan.rank)
            }
            result
        }
    }

    private fun installRankShift(
        module: XposedModule, cells: Class<*>, solving: ThreadLocal<Pair<View, Int>>,
    ) {
        val swap = cells.declaredMethods.singleOrNull { it.name == "simpleSwap" && it.parameterCount == 10 }
            ?: return
        val cfg = swap.returnType
        val bool = Boolean::class.javaPrimitiveType!!
        val int = Int::class.javaPrimitiveType!!
        val lpType = cells.declaredClasses.firstOrNull { it.simpleName == "LayoutParams" } ?: return
        val copy = Refl.method(cells, "copyCurrentStateToSolution", cfg, bool, bool) ?: return
        val port = Refl.method(cells, "isUsePortCoords") ?: return
        val countY = Refl.method(cells, "getCountY") ?: return
        val constructor = cfg.getDeclaredConstructor().apply { isAccessible = true }
        val items = Refl.field(cfg, "map") ?: return
        val solution = Refl.field(cfg, "isSolution") ?: return
        val dragX = Refl.field(cfg, "dragViewX") ?: return
        val dragY = Refl.field(cfg, "dragViewY") ?: return
        val spanX = Refl.field(cfg, "dragViewSpanX") ?: return
        val spanY = Refl.field(cfg, "dragViewSpanY") ?: return
        val canReorder = Refl.field(lpType, "canReorder") ?: return
        val cellHSpan = Refl.field(lpType, "cellHSpan") ?: return
        val cellVSpan = Refl.field(lpType, "cellVSpan") ?: return

        module.launcherHook(swap).setId("honorduox-dock-rank-shift").intercept { chain ->
            val native = chain.proceed()
            val (host, target) = solving.get() ?: return@intercept native
            if (chain.thisObject !== host || chain.getArg(4) != 1 || chain.getArg(5) != 1 ||
                countY.invoke(host) != 1) return@intercept native
            if (native != null && solution.getBoolean(native) && dragX.getInt(native) == target &&
                dragY.getInt(native) == 0) return@intercept native
            val replacement = runCatching {
                val capacity = countX?.invoke(host) as? Int ?: return@runCatching null
                val children = container?.invoke(host) as? ViewGroup ?: return@runCatching null
                val dragged = chain.getArg(7) as? View
                val occupied = linkedSetOf<Int>()
                val immovable = linkedSetOf<Int>()
                val byRank = mutableMapOf<Int, View>()
                var source: Int? = null
                for (i in 0 until children.childCount) {
                    val child = children.getChildAt(i)
                    val lp = child.layoutParams
                    if (!lpType.isInstance(lp) || cellHSpan.getInt(lp) != 1 ||
                        cellVSpan.getInt(lp) != 1) return@runCatching null
                    val rank = rankOf(lp, false) ?: return@runCatching null
                    if (!occupied.add(rank)) return@runCatching null
                    byRank[rank] = child
                    if (child === dragged) source = rank
                    else if (!canReorder.getBoolean(lp)) immovable += rank
                }
                // Validate a contiguous rank shift before touching a freshly cloned solution.
                val moves = dockRankMoves(capacity, occupied, source, target, immovable)
                    ?: return@runCatching null
                val next = constructor.newInstance()
                copy.invoke(host, next, false, port.invoke(host) == true)
                val map = items.get(next) as? Map<*, *> ?: return@runCatching null
                val gridCell = map.values.firstOrNull() ?: return@runCatching null
                val setX = gridCell.javaClass.getMethod("setCellX", int)
                val getY = gridCell.javaClass.getMethod("getCellY")
                if (map.values.any { it == null || getY.invoke(it) != 0 }) return@runCatching null
                for ((from, to) in moves) {
                    val cell = map[byRank[from]] ?: return@runCatching null
                    setX.invoke(cell, to)
                }
                if (source != null) map[dragged]?.let { setX.invoke(it, target) }
                dragX.setInt(next, target)
                dragY.setInt(next, 0)
                spanX.setInt(next, 1)
                spanY.setInt(next, 1)
                solution.setBoolean(next, true)
                if (DOCK_PROBE) recordProbe(3, "SHIFT " + (source ?: "-") + " -> " + target +
                    " moves=" + moves.size)
                next
            }.getOrNull()
            replacement ?: native
        }
    }

    private fun rankOf(lp: ViewGroup.LayoutParams, temporaryAllowed: Boolean): Int? {
        val field = when {
            temporaryAllowed && temporary?.getBoolean(lp) == true -> tmpField
            usePortraitRank?.getBoolean(lp) == true -> portraitRankField ?: rankField
            else -> rankField
        }
        return field?.getInt(lp)
    }


    private fun installDropAlignment(
        module: XposedModule, loader: ClassLoader, pkg: String,
        workspace: Class<*>, cells: Class<*>,
    ) {
        val int = Int::class.javaPrimitiveType!!
        val nearest = Refl.method(workspace, "findNearestArea", int, int, int, int, cells)
        if (nearest != null) {
            module.launcherHook(nearest).setId("honorduox-dock-nearest").intercept { chain ->
                val result = chain.proceed()
                val host = chain.getArg(4) as? View
                val p = host?.let { layouts[it] }
                val owner = chain.thisObject as? View
                if (owner != null && host != null && p != null && chain.getArg(2) == 1 && chain.getArg(3) == 1) {
                    preparePlanFromWorkspace(owner, host, p)
                }
                val rank = activePlan?.takeIf { it.host === host }?.plan?.rank ?: highlighted
                if (DOCK_PROBE && p?.grid?.lines == 2) recordProbe(3, "CELL native=" +
                    (result as? IntArray)?.firstOrNull() + " plan=" + rank)
                if (result is IntArray && result.size >= 2 && p != null && p.grid.lines == 2 &&
                    host === guideHost.get() && rank in 0 until (countX?.invoke(host) as? Int ?: 0)) {
                    result[0] = rank
                    result[1] = 0
                }
                result
            }
        }

        // Honor uses Launcher3's DragView on some releases. Read the actual type
        // from DragLayer rather than assuming it lives in the launcher package.
        val layer = Refl.cls("$pkg.DragLayer", loader) ?: return
        val rect = android.graphics.Rect::class.java
        val animate = layer.declaredMethods.singleOrNull { method ->
            method.name == "animateView" && method.parameterCount == 12 &&
                method.parameterTypes[1] == rect && method.parameterTypes[2] == rect &&
                method.parameterTypes[4] == Float::class.javaPrimitiveType
        } ?: return
        val animatedView = Refl.field(animate.parameterTypes[0], "mDropView") ?: return
        val signature = arrayOf(animatedView.type, View::class.java, int, Runnable::class.java,
            android.view.ViewParent::class.java, rect, Boolean::class.javaPrimitiveType!!)
        val into = Refl.method(layer, "animateViewIntoPosition", *signature, int)
            ?: Refl.method(layer, "animateViewIntoPosition", *signature) ?: return
        val base = Refl.cls("$pkg.views.BaseDragLayer", loader) ?: return
        val toLayer = Refl.method(base, "getDescendantCoordRelativeToSelf", View::class.java,
            IntArray::class.java, int) ?: return

        // Keep the stock measurement, ripple and completion callback. Only the
        // matching animation gets a different endpoint, before its first frame.
        class Drop(val drag: View, val child: View, val host: View, val direction: Int)
        val current = ThreadLocal<Drop>()
        layer.declaredMethods.filter { it.name == "animateViewIntoPosition" }.forEach {
            runCatching { module.deoptimize(it) }
        }
        module.launcherHook(into).setId("honorduox-dock-drop-anim").intercept { chain ->
            val child = chain.getArg(1) as? View ?: return@intercept chain.proceed()
            val children = (child.parent ?: chain.getArg(4)) as? ViewGroup ?: return@intercept chain.proceed()
            val host = children.parent as? View ?: return@intercept chain.proceed()
            if (layouts[host]?.grid?.lines != 2) return@intercept chain.proceed()
            val drag = chain.getArg(0) as? View ?: return@intercept chain.proceed()
            val previous = current.get()
            val direction = if (into.parameterCount == 8) chain.getArg(7) as Int else -1
            current.set(Drop(drag, child, host, direction))
            try { chain.proceed() } finally {
                if (previous == null) current.remove() else current.set(previous)
            }
        }
        module.launcherHook(animate).setId("honorduox-dock-final-frame").intercept { chain ->
            val drop = current.get() ?: return@intercept chain.proceed()
            if (animatedView.get(chain.getArg(0)) !== drop.drag) return@intercept chain.proceed()
            val host = drop.host
            val p = layouts[host] ?: return@intercept chain.proceed()
            val child = drop.child
            val rank = rankOf(child.layoutParams, false) ?: return@intercept chain.proceed()
            val count = countX?.invoke(host) as? Int ?: return@intercept chain.proceed()
            if (count !in 2..16 || rank !in 0 until count) return@intercept chain.proceed()
            val grid = p.grid.withCount(count)
            val end = chain.getArg(2) as? android.graphics.Rect ?: return@intercept chain.proceed()
            if (end.isEmpty) return@intercept chain.proceed()
            val icon = iconPixels(child, grid)
            val scale = fitScale(child, grid, icon, child.measuredWidth, child.measuredHeight)
            val y = grid.iconCenterY(rank, child.measuredHeight, child.paddingTop, icon, scale)
            val xy = intArrayOf((p.left + grid.x(rank)).roundToInt(), (p.top + y).roundToInt())
            toLayer.invoke(chain.thisObject, host, xy, drop.direction)
            val dx = xy[0] - end.centerX()
            val dy = xy[1] - end.centerY()
            val args = chain.args.toTypedArray()
            args[2] = android.graphics.Rect(end).apply { offset(dx, dy) }
            args[4] = (chain.getArg(4) as Float) * scale
            android.util.Log.d("DuoDrag", "dock drop rank=$rank/$count correction=$dx,$dy scale=$scale")
            chain.proceed(args)
        }
    }

    private fun iconPixels(child: View, grid: DockGrid): Int? {
        val method = iconSize ?: return null
        if (grid.lines != 2 || !method.declaringClass.isInstance(child)) return null
        return (method.invoke(child) as? Int)?.takeIf { it > 0 }
    }

    private fun fitScale(child: View, grid: DockGrid, icon: Int?, width: Int, height: Int): Float {
        val side = if (icon != null) icon + 10f * child.resources.displayMetrics.density
            else maxOf(width, height).toFloat()
        return grid.iconScale(side)
    }

    private class Transform(child: View) {
        val x = child.scaleX
        val y = child.scaleY
        val explicitPivot = child.isPivotSet
        val pivotX = child.pivotX
        val pivotY = child.pivotY
        var dx = 0
        var dy = 0
    }
    private val edges = WeakHashMap<View, DockEdge>()
    private val clipState = WeakHashMap<ViewGroup, Pair<Boolean, Boolean>>()

    private fun allowOverflow(view: ViewGroup) {
        clipState.getOrPut(view) { view.clipChildren to view.clipToPadding }
        view.clipChildren = false
        view.clipToPadding = false
    }

    private fun restoreClip(view: ViewGroup) {
        val (children, padding) = clipState.remove(view) ?: return
        view.clipChildren = children
        view.clipToPadding = padding
    }
    private val saved = WeakHashMap<View, Transform>()
    private val detach = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = Unit
        override fun onViewDetachedFromWindow(v: View) = restoreChild(v)
    }

    private fun restoreChild(child: View) {
        val state = saved.remove(child) ?: return
        if (state.explicitPivot) {
            child.pivotX = state.pivotX
            child.pivotY = state.pivotY
        } else child.resetPivot()
        child.scaleX = state.x
        child.scaleY = state.y
        child.offsetLeftAndRight(-state.dx)
        child.offsetTopAndBottom(-state.dy)
        child.removeOnAttachStateChangeListener(detach)
    }

    private val hostDetach = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = Unit
        override fun onViewDetachedFromWindow(v: View) { runCatching { restore(v) } }
    }

    fun restore(host: View) {
        if (activePlan?.host === host || guideHost.get() === host) clearGuide()
        val previous = layouts.remove(host) ?: return
        host.removeOnAttachStateChangeListener(hostDetach)
        if (host is ViewGroup) restoreClip(host)
        val children = previous.containerRef.get() ?: return
        restoreClip(children)
        edges.remove(children)?.restore(children, false)
        for (i in 0 until children.childCount) restoreChild(children.getChildAt(i))
    }

    fun observeNativeCount(host: View) {
        // Native single-row drawing must never depend on optional launcher hooks.
        val method = container?.takeIf { it.declaringClass.isInstance(host) } ?: return
        val children = runCatching { method.invoke(host) as? ViewGroup }.getOrNull() ?: return
        if (children.childCount > 0) occupied = children.childCount
    }

    fun apply(host: View, d: DecorSettings, width: Float, height: Float) {
        if (!d.usesExperimentalDockGrid()) return restore(host)
        if (!ready || host.width <= 0 || host.height <= 0) return
        val children = container?.invoke(host) as? ViewGroup ?: return restore(host)
        val previous = layouts[host]
        if (previous != null && previous.containerRef.get() !== children) restore(host)
        val count = maxOf(children.childCount, countX?.invoke(host) as? Int ?: 0)
        if (children.childCount > 0) occupied = children.childCount
        if (count <= 0 || children.width <= 0 || children.height <= 0) return restore(host)
        if (host is ViewGroup) allowOverflow(host)
        allowOverflow(children)
        edges.getOrPut(children) { DockEdge() }.set(children, false, host.height - host.paddingBottom)
        val density = host.resources.displayMetrics.density
        val w = minOf(width, children.width.toFloat(), host.width.toFloat())
        val h = minOf(height, children.height.toFloat(), host.height.toFloat())
        val grid = DockGrid(count, d[Decor.DockRows], w, h, d[Decor.DockGapX] * density,
            d[Decor.DockGapY] * density, host.layoutDirection == View.LAYOUT_DIRECTION_RTL)
        val p = Placement(grid, (host.width - w) / 2f, (host.height - h) / 2f, children)
        if (layouts.put(host, p) == null) host.addOnAttachStateChangeListener(hostDetach)
        position(children, p)
    }

    private fun position(children: ViewGroup, p: Placement) {
        for (index in 0 until children.childCount) {
            val child = children.getChildAt(index)
            if (child.width <= 0 || child.height <= 0) continue
            val lp = child.layoutParams
            val rank = rankOf(lp, true) ?: continue
            if (rank !in 0 until p.grid.count) continue
            val base = saved.getOrPut(child) {
                child.addOnAttachStateChangeListener(detach)
                Transform(child)
            }
            // A BubbleTextView includes a wide transparent touch target. Fit the
            // actual icon plus badge clearance, preserving its native size when possible.
            val scale = fitScale(child, p.grid, iconPixels(child, p.grid), child.width, child.height)
            // The launcher may retain a workspace pivot and a transient drag
            // scale. Neither belongs to the new Dock cell.
            if (child.isPivotSet) child.resetPivot()
            child.scaleX = scale
            child.scaleY = scale
            val x = (p.left + p.grid.x(rank) - children.left - child.width / 2f).roundToInt()
            val y = (p.y(rank) - children.top - child.height / 2f).roundToInt()
            val dx = x - child.left
            val dy = y - child.top
            child.offsetLeftAndRight(dx)
            child.offsetTopAndBottom(dy)
            base.dx += dx
            base.dy += dy
        }
    }
}
