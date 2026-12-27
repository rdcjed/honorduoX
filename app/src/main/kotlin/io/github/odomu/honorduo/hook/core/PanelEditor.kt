package io.github.odomu.honorduo.hook.core

import android.graphics.Matrix
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import io.github.libxposed.api.XposedModule
import java.util.WeakHashMap

/** Per-layout editor state. Only native cell coordinates survive a layout, never a drag View. */
internal class PanelEditor(val plan: List<PanelGrid.Position>, private val gap: Int) {
    private val offsets = WeakHashMap<View, Matrix>()

    // Keep the ROM's local divider coordinates so its drag bounds and row snap
    // calculations remain in the same space. Android inverts the matrix for touch.
    fun offset(v: View?, dy: Int) {
        if (v == null || dy == 0 || v.visibility == View.GONE) return
        val old = offsets[v]
        if (old != null && v.animationMatrix == old) return
        if (v.animationMatrix != null) return
        val matrix = Matrix().apply { setTranslate(0f, -dy.toFloat()) }
        offsets[v] = matrix
        v.animationMatrix = matrix
    }

    fun clear() {
        offsets.forEach { (v, matrix) -> if (v.animationMatrix == matrix) v.animationMatrix = null }
        offsets.clear()
    }

    // onTouchEvent calls autoScrollY after positioning the floating tile and
    // before its inline native hit test. Project just that test, then restore
    // the real drag position before the next draw, including on early returns.
    private class Hover(val panel: ViewGroup, val target: PanelGrid.Tile) {
        private var floating: View? = null
        private var tx = 0f
        private var ty = 0f

        fun project(view: View) {
            if (floating != null || view.parent !== panel) return
            tx = view.translationX
            ty = view.translationY
            floating = view
            view.x = target.left.toFloat()
            view.y = target.top.toFloat()
        }

        fun restore() {
            val view = floating ?: return
            view.translationX = tx
            view.translationY = ty
            floating = null
        }
    }

    companion object {
        fun install(module: XposedModule, cls: Class<*>, editorFor: (ViewGroup, View) -> PanelEditor?): Int {
            val touch = Refl.method(cls, "onTouchEvent", MotionEvent::class.java)
                ?.takeIf { it.declaringClass == cls } ?: return 0
            val scroll = Refl.methodNamed(cls, "autoScrollY", 0) ?: return 0
            val undo = Refl.methodNamed(cls, "matchUndoForDrag", 3) ?: return 0
            val dragged = Refl.field(cls, "draggedContainer") ?: return 0
            val floating = Refl.field(cls, "draggedView") ?: return 0
            // Touch dispatch and its nested calls run synchronously on the UI thread.
            var hover: Hover? = null
            var count = SystemUiHook.hook(module, scroll, "honorduox-editor-hit") { chain ->
                val result = chain.proceed()
                val current = hover
                if (current != null && current.panel === chain.thisObject) {
                    (Refl.get(floating, current.panel) as? View)?.let(current::project)
                }
                result
            }
            count += SystemUiHook.hook(module, undo, "honorduox-editor-drop") { chain ->
                hover?.takeIf { it.panel === chain.thisObject }?.restore()
                chain.proceed()
            }
            if (count != 2) return count
            runCatching { module.deoptimize(touch) }
            return count + SystemUiHook.hook(module, touch, "honorduox-editor-touch") { chain ->
                val event = chain.getArg(0) as? MotionEvent
                if (event?.actionMasked != MotionEvent.ACTION_MOVE) return@hook chain.proceed()
                val panel = chain.thisObject as? ViewGroup ?: return@hook chain.proceed()
                val source = Refl.get(dragged, panel) as? View ?: return@hook chain.proceed()
                val editor = editorFor(panel, source) ?: return@hook chain.proceed()
                val target = PanelGrid.target(editor.plan, event.x, event.y, editor.gap)
                    ?: return@hook chain.proceed()
                val current = Hover(panel, target)
                hover = current
                try {
                    chain.proceed()
                } finally {
                    hover = null
                    current.restore()
                }
            }
        }
    }
}
