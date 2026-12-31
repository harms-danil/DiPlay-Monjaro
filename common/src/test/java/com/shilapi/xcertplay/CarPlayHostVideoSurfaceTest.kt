package com.shilapi.xcertplay

import android.view.Surface
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import com.shilapi.xcertplay.media.CarPlayVideoLayout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
@LooperMode(LooperMode.Mode.PAUSED)
class CarPlayHostVideoSurfaceTest {
    private class AttachedTexture(activity: CarPlayHostActivity, private val accelerated: Boolean) : TextureView(activity) {
        override fun isAttachedToWindow() = true
        override fun isHardwareAccelerated() = accelerated
    }

    @Test fun acceleratedWindowKeepsItsTextureAndTheOverlayOrder() {
        val activity = Robolectric.buildActivity(CarPlayHostActivity::class.java).get()
        val texture = AttachedTexture(activity, true)
        val root = FrameLayout(activity).apply { addView(texture) }
        set(activity, "videoView", texture)
        observe(activity, texture)
        val probe = field(activity, "videoSurfaceProbe") as ViewTreeObserver.OnPreDrawListener
        assertTrue(probe.onPreDraw())
        assertSame(texture, field(activity, "videoView"))
        assertSame(texture, root.getChildAt(0))
        assertNull(field(activity, "fallbackVideoView"))
        assertNull(field(activity, "videoSurfaceProbe"))
    }

    @Test fun softwareWindowReplacesTextureWithoutShrinkingTheNegotiatedViewport() {
        val activity = Robolectric.buildActivity(CarPlayHostActivity::class.java).get()
        val texture = AttachedTexture(activity, false)
        val overlay = CarPlayBlackCornerOverlay(activity).apply { radiusDp = 24 }
        val root = FrameLayout(activity).apply {
            addView(texture, FrameLayout.LayoutParams(-1, -1))
            addView(overlay, FrameLayout.LayoutParams(-1, -1))
        }
        set(activity, "videoView", texture)
        set(activity, "blackCornerOverlay", overlay)
        set(activity, "sessionDisplay", CarPlaySessionDisplay(1920, 990, Surface.ROTATION_0,
            true, true, 1920, 990))
        observe(activity, texture)
        val probe = field(activity, "videoSurfaceProbe") as ViewTreeObserver.OnPreDrawListener
        assertFalse(probe.onPreDraw())
        val viewport = field(activity, "videoView") as FrameLayout
        val fallback = field(activity, "fallbackVideoView") as SurfaceView
        assertNull(texture.parent)
        assertSame(viewport, root.getChildAt(0))
        assertSame(overlay, root.getChildAt(1))
        assertEquals(24, overlay.radiusDp)
        assertSame(fallback, viewport.getChildAt(0))
        viewport.layout(0, 0, 1920, 942)
        val content = CarPlayVideoLayout.fit(1920, 990, 1920, 942)
        val bounds = CarPlaySurfaceBounds.from(content)
        val params = fallback.layoutParams as FrameLayout.LayoutParams
        assertEquals(bounds.width, params.width)
        assertEquals(bounds.height, params.height)
        assertEquals(bounds.left, params.leftMargin)
        assertEquals(bounds.top, params.topMargin)
        assertEquals(1920, viewport.width)
        assertEquals(942, viewport.height)
        assertNull(field(activity, "pictureBinding"))
    }

    /** The iPhone's picture is square under black corners, so each corner of the window needs one. */
    @Test fun theBlackCornersFollowTheWindowInSplitScreen() {
        val activity = Robolectric.buildActivity(CarPlayHostActivity::class.java).get()
        val overlay = CarPlayBlackCornerOverlay(activity)
        val areas = CarPlayViewAreas.build(1760, 720, CarPlayDock.DRIVER_SIDE, splitWindow = 0.5f to 1f)!!
        set(activity, "videoView", TextureView(activity))
        set(activity, "blackCornerOverlay", overlay)
        set(activity, "sessionDisplay", CarPlaySessionDisplay(1760, 720, Surface.ROTATION_0, true, true, 1760, 720, areas))
        fun rounded(width: Int, height: Int): android.graphics.RectF {
            activity.javaClass.getDeclaredMethod("updateVideoLayout", Int::class.java, Int::class.java)
                .apply { isAccessible = true }.invoke(activity, width, height)
            return overlay.javaClass.getDeclaredField("content").apply { isAccessible = true }.get(overlay) as android.graphics.RectF
        }
        assertEquals(android.graphics.RectF(0f, 0f, 1760f, 720f), rounded(1760, 720))
        areas.use(areas.index(CarPlayViewAreas.Kind.SPLIT_SCREEN, areas.areas[areas.current].dockEdge)!!)
        assertEquals(android.graphics.RectF(0f, 0f, 880f, 720f), rounded(880, 720))
    }

    private fun observe(activity: CarPlayHostActivity, texture: TextureView) {
        activity.javaClass.getDeclaredMethod("observeVideoWindow", TextureView::class.java)
            .apply { isAccessible = true }.invoke(activity, texture)
    }

    private fun field(activity: CarPlayHostActivity, name: String): Any? =
        activity.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(activity)

    private fun set(activity: CarPlayHostActivity, name: String, value: Any) {
        activity.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(activity, value)
    }
}
