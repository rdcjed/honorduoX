package io.github.odomu.honorduo

import android.app.Application
import io.github.odomu.honorduo.model.Speed
import io.github.odomu.honorduo.model.SpeedMode
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.ui.render.SpeedLayout
import android.app.Activity
import android.app.Notification
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.service.notification.StatusBarNotification
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.MotionEvent
import android.widget.FrameLayout
import android.widget.ImageView
import io.github.odomu.honorduo.hook.launcher.DockBinding
import io.github.odomu.honorduo.hook.launcher.DockHook
import io.github.odomu.honorduo.hook.launcher.DockUnlock
import io.github.odomu.honorduo.hook.statusbar.BatteryBar
import io.github.odomu.honorduo.hook.statusbar.NotificationDecor
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.DecorSettings
import io.github.odomu.honorduo.model.ModuleSettings
import io.github.odomu.honorduo.model.StatusAppearance
import io.github.odomu.honorduo.model.StatusState
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DecorViewTest {
    @Test fun bluetoothMarksRespectBoundsAndShowConnectionDots() {
        val mark = io.github.odomu.honorduo.ui.render.BluetoothMark()
        for (shape in 1..3) {
            fun pixels(connected: Boolean): Int {
                val bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
                mark.draw(Canvas(bitmap), 48f, 48f, 72f, shape, connected)
                var count = 0
                for (x in 0..95) for (y in 0..95) if (Color.alpha(bitmap.getPixel(x, y)) > 0) {
                    assertTrue(x in 12..83 && y in 12..83)
                    count++
                }
                return count
            }
            val idle = pixels(false)
            assertTrue(idle > 0)
            assertTrue(pixels(true) > idle)
        }
    }

    @Test fun speedRowsKeepTheirColorsAndCollapseIntoOneLine() {
        val options = DecorSettings.Default.change(Decor.SpeedMode, SpeedMode.Stack.ordinal)
            .change(Decor.UpColor, Prefs.ICON_COLOR_RED)
            .change(Decor.DownColor, Prefs.ICON_COLOR_SKY_BLUE)
            .change(Decor.Arrow, 2)
        fun label(up: Double, compact: Boolean) =
            SpeedLayout(Speed(up, 1280.0), options, 1f, 24f, Color.WHITE, compact)
        val rows = label(320.0, false)
        val inline = label(320.0, true)
        assertTrue(rows.height > inline.height)
        assertTrue(rows.width < inline.width)
        assertEquals(rows.reservedWidth, label(0.0, false).reservedWidth, 0.01f)
        val bitmap = Bitmap.createBitmap(400, 120, Bitmap.Config.ARGB_8888)
        rows.draw(Canvas(bitmap), 0f, 0f, 1f)
        fun hasInk(range: IntRange, red: Boolean) = range.any { y ->
            (0 until bitmap.width).any { x ->
                val pixel = bitmap.getPixel(x, y)
                Color.alpha(pixel) > 100 && (Color.red(pixel) > Color.blue(pixel)) == red
            }
        }
        val middle = (rows.height / 2).toInt()
        assertTrue(hasInk(0 until middle, true))
        assertTrue(hasInk(middle until bitmap.height, false))
    }

    private class Launcher(@JvmField var loading: Boolean)
    private class Phone(@JvmField val launcher: Launcher?)

    private fun dockBinding() = DockBinding(
        Phone::class.java.getDeclaredField("launcher").apply { isAccessible = true },
        Launcher::class.java.getDeclaredField("loading").apply { isAccessible = true },
        Handler(Looper.getMainLooper()),
    )

    @Test fun dockWaitsForHomeEvenWithIconsAndOnlyInvalidatesOnTransitions() {
        val app = RuntimeEnvironment.getApplication()
        val owner = FrameLayout(app).apply { layout(0, 0, 400, 100) }
        val dock = object : FrameLayout(app) {
            var invalidations = 0
            override fun invalidate() { invalidations++; super.invalidate() }
        }.apply { layout(0, 0, 400, 80) }
        val cells = FrameLayout(app).apply { addView(View(app)) }
        dock.addView(cells)
        val launcher = Launcher(true)
        val binding = dockBinding()
        val state = binding.forDock(Phone(launcher), dock)!!
        val style = DockHook.Style(owner, cells, 0, state)
        style.apply(owner, dock, cells, DecorSettings.Default.change(Decor.DockTransparency, 20))
        val bitmap = Bitmap.createBitmap(400, 80, Bitmap.Config.ARGB_8888)
        fun painted(): Boolean {
            bitmap.eraseColor(0)
            style.draw(Canvas(bitmap))
            return bitmap.getPixel(200, 40) != 0
        }
        val before = dock.invalidations
        assertFalse(painted())
        Thread { binding.homeBound(launcher) }.apply { start(); join() }
        assertFalse(painted())
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(painted())
        binding.workspaceLoading(launcher, false)
        assertEquals(before + 1, dock.invalidations)
        binding.workspaceLoading(launcher, true)
        assertFalse(painted())
        cells.removeAllViews()
        binding.workspaceLoading(launcher, false)
        assertTrue(painted())
        assertEquals(1f, dock.alpha, 0f)
        assertEquals(View.VISIBLE, cells.visibility)
    }

    @Test fun dockHandlesLateLayoutAndNewLauncherWithoutSharingReadiness() {
        val dock = View(RuntimeEnvironment.getApplication())
        val binding = dockBinding()
        val first = Launcher(true)
        binding.homeBound(first)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(binding.forDock(Phone(first), dock)!!.ready)
        assertFalse(binding.forDock(Phone(Launcher(true)), dock)!!.ready)
        assertTrue(binding.forDock(Phone(Launcher(false)), dock)!!.ready)
        assertNull(binding.forDock(Phone(null), dock))
    }

    @Test fun dockRevealsContainerAtFirstPageLayoutWithoutOverwritingUnlockAlpha() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup()
        try {
            val host = FrameLayout(activity.get())
            activity.get().setContentView(host)
            val dock = FrameLayout(activity.get()).apply { alpha = 0.7f }
            host.addView(dock)
            var populated = false
            var checks = 0
            val state = DockBinding.State(false) { checks++; populated }
            state.attach(dock)
            dock.viewTreeObserver.dispatchOnGlobalLayout()
            assertEquals(0f, dock.transitionAlpha, 0f)
            populated = true
            dock.viewTreeObserver.dispatchOnGlobalLayout()
            assertTrue(state.ready)
            assertEquals(1f, dock.transitionAlpha, 0f)
            assertEquals(0.7f, dock.alpha, 0.001f)
            dock.viewTreeObserver.dispatchOnGlobalLayout()
            assertEquals(2, checks)
            state.update(false)
            state.detach(dock)
            assertEquals(1f, dock.transitionAlpha, 0f)
            state.attach(dock)
            host.removeView(dock)
            assertEquals(1f, dock.transitionAlpha, 0f)
            assertTrue(state.ready)
        } finally {
            activity.pause().stop().destroy()
        }
    }

    @Test fun hiddenNativeDockUsesASingleUnlockTargetWithoutMovingTheIcons() {
        val app = RuntimeEnvironment.getApplication()
        val owner = FrameLayout(app)
        val dock = FrameLayout(app)
        val icons = FrameLayout(app)
        owner.addView(dock)
        dock.addView(icons)
        val shortcuts = List(5) { View(app).also { icons.addView(it) } }
        val home = View(app)
        val search = View(app)
        val entries = mutableListOf<View?>(home, *shortcuts.toTypedArray(), search)
        assertEquals(0, DockUnlock.groupTargets(entries) { false })
        assertEquals(7, entries.size)
        val enabled = DecorSettings.Default.change(Decor.Dock, 1)
        assertFalse(DockUnlock.shouldGroup(enabled.change(Decor.Dock, 0), true, true))
        assertFalse(DockUnlock.shouldGroup(enabled, false, true))
        assertFalse(DockUnlock.shouldGroup(enabled, true, false))
        for (rows in 1..2) {
            val options = enabled.change(Decor.DockRows, rows)
            val styled: (android.view.ViewGroup) -> Boolean = { view ->
                DockUnlock.shouldGroup(options, view === dock, rotationReady = true)
            }
            val targets = entries.toMutableList()
            assertEquals("Dock rows: $rows", 5, DockUnlock.groupTargets(targets, styled))
            assertEquals(listOf(home, dock, search), targets)
            assertEquals(0, DockUnlock.groupTargets(targets, styled))
            assertTrue(shortcuts.all { it.parent === icons && it.alpha == 1f && it.translationY == 0f })
        }
    }

    @Test fun alreadyGroupedHotseatIsNotAnimatedTwice() {
        val app = RuntimeEnvironment.getApplication()
        val owner = FrameLayout(app)
        val dock = FrameLayout(app)
        val icon = View(app)
        owner.addView(dock)
        dock.addView(icon)
        for (group in listOf(owner, dock)) {
            val targets = mutableListOf<View?>(null, icon, group)
            DockUnlock.groupTargets(targets) { it === dock }
            assertEquals(listOf(null, group), targets)
        }
    }

    private class TestContainer(app: Application) : FrameLayout(app) {
        @JvmField var mIsShowCapsule = false
        @JvmField var mIsInScaleAnim = false
        @JvmField var mIsInWidthAnim = false
        @JvmField var mIsInAlphaAnim = false
        @JvmField var mMaxVisualWidthInCapsule = 0
        @JvmField val mIconWidth = 44
        @JvmField val mMaxIcons = 5
    }

    @Test fun capsuleKeepsBothRowsAndOnlyReplacesTheLastIconWhenFull() {
        val app = RuntimeEnvironment.getApplication()
        val area = FrameLayout(app).apply { layout(0, 0, 300, 88) }
        val host = TestContainer(app)
        area.addView(host)
        host.layout(0, 0, 44, 88)
        repeat(5) {
            val icon = TestIcon(app)
            host.addView(icon)
            icon.setImageDrawable(ColorDrawable(Color.BLUE))
            icon.layout(0, 0, 44, 44)
            icon.drawable.setBounds(0, 0, 44, 44)
        }
        val layer = NotificationDecor.Layer(host, area)
        val d = DecorSettings.read("twoRows=1;verticalFirst=1;size=100;gapX=0;gapY=0")
        val bitmap = Bitmap.createBitmap(300, 88, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        fun draw(settings: DecorSettings = d) {
            bitmap.eraseColor(0)
            assertTrue(layer.update(host, area, settings))
            assertTrue(host.clipBounds!!.isEmpty)
            layer.draw(canvas)
        }
        host.mMaxVisualWidthInCapsule = 88
        for (flag in listOf(host::mIsInAlphaAnim, host::mIsInScaleAnim, host::mIsInWidthAnim, host::mIsShowCapsule)) {
            flag.set(true)
            draw()
            assertEquals(Color.BLUE, bitmap.getPixel(22, 22))
            assertEquals(Color.BLUE, bitmap.getPixel(22, 66))
            assertEquals(Color.BLUE, bitmap.getPixel(66, 22))
            assertEquals(0, bitmap.getPixel(110, 22))
            for (x in listOf(53, 66, 79)) assertNotEquals(0, bitmap.getPixel(x, 66))
            assertEquals(0, bitmap.getPixel(59, 66))
            draw(d.change(Decor.OverflowDot, 0))
            assertEquals(Color.BLUE, bitmap.getPixel(59, 66))
            flag.set(false)
            draw()
            assertEquals(Color.BLUE, bitmap.getPixel(110, 22))
        }
        host.mIsShowCapsule = true
        host.removeViewAt(4)
        draw()
        assertEquals(Color.BLUE, bitmap.getPixel(59, 66))
        area.scaleX = 1.2f
        draw()
        assertEquals(Color.BLUE, bitmap.getPixel(22, 22))
        assertEquals(0, bitmap.getPixel(66, 22))
        host.mMaxVisualWidthInCapsule = 20
        draw()
        assertEquals(0, bitmap.getPixel(22, 22))
        host.mIsShowCapsule = false
        draw()
        assertEquals(Color.BLUE, bitmap.getPixel(59, 66))
        layer.remove(host)
        assertNull(host.clipBounds)
    }

    @Test fun monochromeAccentsFallBackToNativeWhenTheyBlendIntoTheBackground() {
        assertEquals(0, NotificationDecor.readableAccent(Color.WHITE, Color.WHITE))
        assertEquals(0, NotificationDecor.readableAccent(Color.YELLOW, Color.WHITE))
        assertEquals(0, NotificationDecor.readableAccent(Color.BLACK, Color.BLACK))
        assertEquals(Color.YELLOW, NotificationDecor.readableAccent(Color.YELLOW, Color.BLACK))
        assertEquals(Color.BLUE, NotificationDecor.readableAccent(Color.BLUE, Color.WHITE))
        assertEquals(0, NotificationDecor.readableAccent(0, Color.WHITE))
    }

    @Test fun overflowAndNotificationRemovalReflowWithoutLeavingOldIcons() {
        val app = RuntimeEnvironment.getApplication()
        val area = FrameLayout(app).apply { layout(0, 0, 300, 88) }
        val host = TestContainer(app)
        area.addView(host)
        host.layout(0, 0, 176, 88)
        repeat(32) {
            val icon = TestIcon(app)
            icon.setImageDrawable(ColorDrawable(if (it == 0) Color.BLUE else Color.RED))
            host.addView(icon)
            icon.layout(0, -23, 44, 112)
            icon.drawable.setBounds(0, 0, 44, 44)
        }
        val layer = NotificationDecor.Layer(host, area)
        val d = DecorSettings.read("twoRows=1;columns=2;size=100;gapX=0;gapY=0")
        val bitmap = Bitmap.createBitmap(300, 88, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        fun redraw() {
            bitmap.eraseColor(0)
            assertTrue(layer.update(host, area, d))
            layer.draw(canvas)
        }
        redraw()
        assertEquals(Color.BLUE, bitmap.getPixel(22, 22))
        assertEquals(Color.RED, bitmap.getPixel(22, 66))
        assertEquals(Color.TRANSPARENT, bitmap.getPixel(48, 48))
        assertNotEquals(Color.TRANSPARENT, bitmap.getPixel(66, 66))
        host.removeViews(0, 28)
        redraw()
        assertEquals(Color.RED, bitmap.getPixel(48, 48))
        host.removeViews(0, 3)
        redraw()
        assertEquals(Color.RED, bitmap.getPixel(22, 44))
        assertEquals(Color.TRANSPARENT, bitmap.getPixel(22, 4))
        assertEquals(Color.TRANSPARENT, bitmap.getPixel(66, 66))
        host.removeAllViews()
        layer.remove(host)
        assertNull(host.clipBounds)
    }

    @Test fun batteryBarFollowsRotationAndReappearsAfterZeroHeight() {
        val host = FrameLayout(RuntimeEnvironment.getApplication())
        val bar = BatteryBar(host)
        val state = StatusState(host).apply { level = 75 }
        val settings = ModuleSettings.defaults().apply { decor = DecorSettings.read("bar=1;bottom=1") }
        val image = Bitmap.createBitmap(800, 125, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        fun draw(w: Int, h: Int) {
            host.layout(0, 0, w, h)
            image.eraseColor(0)
            host.draw(canvas)
        }
        bar.update(StatusAppearance.of(settings), state)
        draw(400, 110)
        assertNotEquals(0, image.getPixel(299, 109))
        assertEquals(0, image.getPixel(300, 109))
        draw(800, 65)
        assertNotEquals(0, image.getPixel(599, 64))
        assertEquals(0, image.getPixel(600, 64))
        assertEquals(0, image.getPixel(299, 109))
        draw(800, 0)
        assertEquals(0, image.getPixel(599, 64))
        draw(400, 110)
        assertNotEquals(0, image.getPixel(299, 109))
        state.low = true
        state.level = 15
        bar.update(StatusAppearance.of(settings), state)
        draw(400, 110)
        assertEquals(settings.lowOnDark, image.getPixel(59, 109))
        state.ink = Color.BLACK
        bar.update(StatusAppearance.of(settings), state)
        draw(400, 110)
        assertEquals(settings.lowOnLight, image.getPixel(59, 109))
        assertEquals(0, image.getPixel(60, 109))
        settings.decor = settings.decor.change(Decor.ChargingOnly, 1)
        bar.update(StatusAppearance.of(settings), state)
        draw(400, 110)
        assertEquals(0, image.getPixel(59, 109))
        state.charging = true
        bar.update(StatusAppearance.of(settings), state)
        draw(400, 110)
        assertNotEquals(0, image.getPixel(59, 109))
        bar.remove()
        draw(800, 65)
        assertEquals(0, image.getPixel(59, 64))
    }

    private class TestIcon(app: Application) : ImageView(app) {
        @JvmField val mNotification = StatusBarNotification("test", "test", 1, null, 10000, 1,
            0, Notification(), android.os.Process.myUserHandle(), 0L)
    }

    @Test fun thirtyPercentKeepsTheSystemPlateAndRestoresClippingOnDisable() {
        val app = RuntimeEnvironment.getApplication()
        val area = FrameLayout(app).apply { layout(0, 0, 339, 88) }
        val host = FrameLayout(app)
        area.addView(host)
        host.layout(0, 0, 44, 88)
        val clip = Rect(0, 1, 44, 87)
        host.clipBounds = clip
        val icon = TestIcon(app).apply {
            setImageDrawable(ColorDrawable(Color.WHITE))
            setBackgroundColor(Color.DKGRAY)
            setPadding(8, 8, 8, 8)
            clipToOutline = true
        }
        host.addView(icon)
        icon.layout(0, -23, 44, 112)
        val layer = NotificationDecor.Layer(host, area)
        val options = DecorSettings.Default.change(Decor.Size, 30).change(Decor.Colored, 1)
        assertTrue(layer.update(host, area, options))
        val bitmap = Bitmap.createBitmap(339, 88, Bitmap.Config.ARGB_8888)
        layer.draw(Canvas(bitmap))
        assertEquals(Color.DKGRAY, bitmap.getPixel(0, 43))
        assertEquals(Color.WHITE, bitmap.getPixel(6, 43))
        assertEquals(Color.TRANSPARENT, bitmap.getPixel(13, 43))
        layer.remove(host)
        assertEquals(clip, host.clipBounds)
    }

    private fun pixel(icon: Drawable): Int {
        val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        icon.setBounds(0, 0, 16, 16)
        icon.draw(Canvas(bitmap))
        return bitmap.getPixel(8, 8)
    }

    @Test fun originalArtworkIsIndependentForEachNotificationAndDoesNotMutateTheSource() {
        val colors = NotificationDecor.OriginalColors()
        val first = ColorDrawable(Color.RED).apply { setTint(Color.WHITE) }
        val second = ColorDrawable(Color.BLUE)
        val restored = colors.resolve(first, Color.GREEN)!!
        assertSame(restored, colors.resolve(first, Color.GREEN))
        assertEquals(Color.RED, pixel(restored))
        assertEquals(Color.BLUE, pixel(colors.resolve(second, Color.GREEN)!!))
        assertEquals(Color.WHITE, pixel(first))
    }

    @Test fun monochromeArtworkWithoutAnAccentUsesTheSystemDrawable() {
        val colors = NotificationDecor.OriginalColors()
        val source = ColorDrawable(Color.WHITE)
        assertNull(colors.resolve(source, 0))
        assertEquals(Color.GREEN, pixel(colors.resolve(source, Color.GREEN)!!))
        assertEquals(Color.WHITE, pixel(source))
    }

    @Test fun dockHideSearchIsIndependentAndRestoresTouchArea() {
        val app = RuntimeEnvironment.getApplication()
        val parent = FrameLayout(app)
        val owner = FrameLayout(app)
        val dock = FrameLayout(app)
        val cells = View(app)
        val button = View(app).apply { id = View.generateViewId() }
        parent.addView(owner)
        parent.addView(button)
        owner.addView(dock)
        dock.addView(cells)
        button.layout(0, 100, 400, 140)
        owner.layout(0, 130, 400, 220)
        dock.layout(0, 30, 400, 90)
        val style = DockHook.Style(owner, cells, button.id)
        val hidden = DecorSettings.Default.change(Decor.DockHideSearch, 1)
        style.apply(owner, dock, cells, hidden)
        assertEquals(View.INVISIBLE, button.visibility)
        assertEquals(1f, owner.scaleY, 0f)
        val two = DecorSettings.Default.change(Decor.DockRows, 2)
        repeat(3) { style.apply(owner, dock, cells, two) }
        val expanded = dock.height
        assertTrue(expanded > 60)
        for (visibility in listOf(View.INVISIBLE, View.VISIBLE, View.VISIBLE)) {
            button.visibility = DockHook.searchVisibility(button, visibility)
            style.apply(owner, dock, cells, two)
            assertEquals(View.INVISIBLE, button.visibility)
            assertEquals(expanded, dock.height)
        }
        assertEquals(1f, owner.scaleY, 0f)
        assertEquals(1f, dock.scaleY, 0f)
        assertEquals(90, dock.bottom)
        val visible = two.change(Decor.DockDoubleHideSearch, 0)
        style.apply(owner, dock, cells, visible)
        assertEquals(View.VISIBLE, button.visibility)
        assertEquals(View.VISIBLE, DockHook.searchVisibility(button, View.VISIBLE))
        assertTrue(expanded > dock.height)
        val reserved = dock.height
        button.visibility = View.INVISIBLE
        style.apply(owner, dock, cells, visible)
        assertEquals(reserved, dock.height)
        button.visibility = View.VISIBLE
        style.apply(owner, dock, cells, two)
        style.restore(owner, dock, cells)
        assertEquals(View.VISIBLE, button.visibility)
        assertEquals(1f, owner.scaleY, 0f)
        assertEquals(0f, owner.translationY, 0f)
    }

    @Test fun manualAndAutomaticDockStayAnchoredWhenHomePivotChanges() {
        val app = RuntimeEnvironment.getApplication()
        val owner = FrameLayout(app)
        val dock = FrameLayout(app)
        val cells = View(app)
        owner.addView(dock)
        dock.addView(cells)
        owner.layout(0, 2387, 1272, 2773)
        dock.layout(27, 187, 1245, 386)
        val style = DockHook.Style(owner, cells, 0)
        for (auto in listOf(0, 1)) for (pivot in listOf(0f, 193f, 386f)) {
            owner.pivotY = pivot
            style.apply(owner, dock, cells, DecorSettings.Default.change(Decor.DockRows, 2)
                .change(Decor.DockHeight, 40).change(Decor.DockAutoHeight, auto))
            assertEquals(1f, owner.scaleY, 0f)
            assertEquals(0f, owner.translationY, 0f)
            assertEquals(1f, dock.scaleY, 0f)
            assertTrue(dock.y + dock.pivotY * (1 - dock.scaleY) >= -0.01f)
            assertTrue(dock.y + dock.pivotY + (dock.height - dock.pivotY) * dock.scaleY <= owner.height + 0.01f)
        }
        style.restore(owner, dock, cells)
        assertEquals(1f, dock.scaleY, 0f)
        assertEquals(0f, dock.translationY, 0f)
    }

    @Test fun dockStaysBelowSearchAtBothHeightAndOffsetLimits() {
        val app = RuntimeEnvironment.getApplication()
        val parent = FrameLayout(app)
        val search = View(app).apply { id = View.generateViewId() }
        val owner = FrameLayout(app)
        val dock = FrameLayout(app)
        val cells = View(app)
        parent.addView(owner)
        parent.addView(search)
        owner.addView(dock)
        dock.addView(cells)
        owner.layout(0, 90, 400, 236)
        dock.layout(10, 70, 390, 146)
        val style = DockHook.Style(owner, cells, search.id)
        val options = DecorSettings.Default.change(Decor.DockTransparency, 0)
        val bitmap = Bitmap.createBitmap(400, 250, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        style.apply(owner, dock, cells, options)
        search.layout(0, 122, 400, 146)
        for (height in listOf(40, 64, 100)) for (offset in listOf(0, 48)) {
            val settings = options.change(Decor.DockHeight, height).change(Decor.DockOffset, offset)
            repeat(3) { style.apply(owner, dock, cells, settings) }
            bitmap.eraseColor(0)
            canvas.save()
            canvas.translate(dock.left.toFloat(), owner.y + dock.top)
            style.draw(canvas)
            canvas.restore()
            val painted = (0 until bitmap.height).filter { bitmap.getPixel(200, it) != 0 }
            assertTrue(painted.first() >= search.bottom + 4)
            assertTrue(painted.last() < owner.bottom)
            assertTrue(cells.scaleY > 0f)
        }
        search.visibility = View.GONE
        style.apply(owner, dock, cells, options.change(Decor.DockOffset, 48))
        assertTrue(owner.translationY <= -48f)
        style.restore(owner, dock, cells)
        assertEquals(0f, owner.translationY, 0.001f)
    }

    @Test fun dockHitTestingFollowsIconsDuringTapAndDragAtExtremeSizes() {
        val app = RuntimeEnvironment.getApplication()
        val parent = FrameLayout(app)
        val owner = FrameLayout(app)
        val dock = FrameLayout(app)
        val cells = FrameLayout(app)
        parent.addView(owner)
        owner.addView(dock)
        dock.addView(cells)
        parent.layout(0, 0, 400, 800)
        owner.layout(0, 600, 400, 760)
        dock.layout(0, 80, 400, 160)
        cells.layout(0, 0, 400, 80)
        val events = mutableListOf<Pair<Int, Int>>()
        repeat(5) { index ->
            val icon = View(app)
            cells.addView(icon)
            icon.layout(index * 80, 0, index * 80 + 80, 80)
            icon.setOnTouchListener { _, event ->
                events.add(index to event.actionMasked)
                true
            }
        }
        val style = DockHook.Style(owner, cells, 0)
        fun send(action: Int, x: Float, y: Float) {
            val e = MotionEvent.obtain(0, 10, action, x, y, 0)
            try { assertTrue(parent.dispatchTouchEvent(e)) } finally { e.recycle() }
        }
        for (height in listOf(40, 100)) for (width in listOf(70, 100)) for (offset in listOf(0, 48)) {
            style.apply(owner, dock, cells, DecorSettings.Default.change(Decor.DockHeight, height)
                .change(Decor.DockWidth, width).change(Decor.DockOffset, offset))
            val y = owner.y + dock.top + 40f
            for (index in 0..4) {
                val x = 200f + (index - 2) * 80f * cells.scaleX
                events.clear()
                send(MotionEvent.ACTION_DOWN, x, y)
                send(MotionEvent.ACTION_UP, x, y)
                assertEquals(listOf(index to MotionEvent.ACTION_DOWN, index to MotionEvent.ACTION_UP), events)
                events.clear()
                send(MotionEvent.ACTION_DOWN, x, y)
                send(MotionEvent.ACTION_MOVE, 200f, y - 120f)
                send(MotionEvent.ACTION_CANCEL, 200f, y - 120f)
                assertEquals(listOf(index to MotionEvent.ACTION_DOWN, index to MotionEvent.ACTION_MOVE,
                    index to MotionEvent.ACTION_CANCEL), events)
            }
        }
        style.restore(owner, dock, cells)
    }

    @Test fun dockGradientAndInsetBorderRestoreToThemeDefaults() {
        val surface = io.github.odomu.honorduo.ui.render.DockSurface()
        val bitmap = Bitmap.createBitmap(140, 90, Bitmap.Config.ARGB_8888)
        val base = DecorSettings.Default.change(Decor.DockTransparency, 0)
        fun render(d: DecorSettings, dark: Boolean = false) {
            bitmap.eraseColor(Color.TRANSPARENT)
            surface.update(d, 120f, 70f, 1f, dark)
            surface.draw(Canvas(bitmap), 10f, 10f)
        }
        val gradient = base.change(Decor.DockFill, Prefs.ICON_COLOR_RED)
            .change(Decor.DockEnd, Prefs.ICON_COLOR_SKY_BLUE)
        render(gradient.change(Decor.DockGradient, 1))
        assertTrue(Color.red(bitmap.getPixel(20, 45)) > Color.red(bitmap.getPixel(120, 45)))
        render(gradient.change(Decor.DockGradient, 2))
        assertTrue(Color.blue(bitmap.getPixel(70, 65)) > Color.blue(bitmap.getPixel(70, 25)))
        render(gradient.change(Decor.DockTransparency, 100).change(Decor.DockOutline, 4)
            .change(Decor.DockEdgeAlpha, 100).change(Decor.DockEdge, Prefs.ICON_COLOR_BLACK))
        assertEquals(Color.BLACK, bitmap.getPixel(70, 12))
        assertEquals(0, bitmap.getPixel(70, 9))
        assertEquals(0, bitmap.getPixel(70, 45))
        render(base, true)
        assertEquals(0xff26272b.toInt(), bitmap.getPixel(70, 45))
        render(base)
        assertEquals(0xfffafafa.toInt(), bitmap.getPixel(70, 45))
    }

    @Test fun switchingToSingleKeepsThePaintedPlateButRestoresNativeIconScaleAndBounds() {
        val app = RuntimeEnvironment.getApplication()
        val owner = FrameLayout(app).apply { layout(0, 0, 400, 240) }
        val dock = FrameLayout(app).apply { setBackgroundColor(Color.RED) }
        val cells = FrameLayout(app).apply { scaleX = 0.94f; scaleY = 0.96f }
        owner.addView(dock)
        dock.addView(cells)
        dock.layout(0, 140, 400, 240)
        cells.layout(0, 0, 400, 100)
        val style = DockHook.Style(owner, cells, 0)
        val one = DecorSettings.Default.change(Decor.Dock, 1).change(Decor.DockWidth, 74)
            .change(Decor.DockHeight, 60).change(Decor.DockIcons, 60)
            .change(Decor.DockTransparency, 0).change(Decor.DockFill, Prefs.ICON_COLOR_SKY_BLUE)
        val two = one.change(Decor.DockRows, 2)
        style.apply(owner, dock, cells, two)
        assertTrue(cells.scaleX < 0.94f)
        style.apply(owner, dock, cells, one)
        assertEquals(0.94f, cells.scaleX, 0.001f)
        assertEquals(0.96f, cells.scaleY, 0.001f)
        assertEquals(140, dock.top)
        assertEquals(100, cells.bottom)
        assertEquals(0, dock.background.alpha)
        val bitmap = Bitmap.createBitmap(400, 230, Bitmap.Config.ARGB_8888)
        style.draw(Canvas(bitmap))
        assertTrue(Color.alpha(bitmap.getPixel(200, 50)) > 0)
        assertEquals(0, Color.alpha(bitmap.getPixel(0, 50)))
    }

    @Test fun dockDoesNotAccumulateTransformsAndRestoresOriginalValues() {
        val app = RuntimeEnvironment.getApplication()
        val owner = FrameLayout(app).apply { layout(0, 0, 400, 100); translationY = 10f }
        val dock = FrameLayout(app).apply { layout(0, 0, 400, 80); setBackgroundColor(Color.RED) }
        val cells = View(app).apply { scaleX = 0.9f }
        val style = DockHook.Style(owner, cells)
        val options = DecorSettings.Default.change(Decor.DockOffset, 12).change(Decor.DockWidth, 70)
        repeat(3) { style.apply(owner, dock, cells, options) }
        assertEquals(0, dock.background.alpha)
        assertEquals(0.9f, cells.scaleX, 0.001f)
        repeat(3) { style.apply(owner, dock, cells, options.change(Decor.DockIcons, 80)) }
        assertEquals(0.9f, cells.scaleX, 0.001f)
        assertEquals(10f - 12f * app.resources.displayMetrics.density, owner.translationY, 0.001f)
        style.restore(owner, dock, cells)
        assertEquals(255, dock.background.alpha)
        assertTrue(owner.clipChildren)
        assertEquals(0.9f, cells.scaleX, 0.001f)
        assertEquals(10f, owner.translationY, 0.001f)
    }
}
