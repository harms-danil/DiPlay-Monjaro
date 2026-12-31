package com.shilapi.xcertplay

import android.content.Intent
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Handler
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ScrollView
import android.widget.TextView
import com.shilapi.xcertplay.airplay.*
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.orchestration.*
import com.shilapi.xcertplay.transport.Iap2IdentificationConfig
import java.util.concurrent.ExecutorService
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.After
import android.os.Looper
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.MockedConstruction
import org.mockito.Mockito.mockConstruction
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.android.util.concurrent.PausedExecutorService
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
@LooperMode(LooperMode.Mode.PAUSED)
class CarPlayHostSettingsTest {
    private lateinit var activity: CarPlayHostActivity
    private lateinit var controllers: MockedConstruction<CarPlayController>

    @Before fun setUp() {
        activity = Robolectric.buildActivity(CarPlayHostActivity::class.java).get()
        controllers = mockConstruction(CarPlayController::class.java)
        (field("teardownExecutor") as ExecutorService).shutdownNow()
        setField("teardownExecutor", PausedExecutorService())
        setField("airPlayIdentity", AirPlayIdentity.generate())
        val sizeClass = Class.forName("com.shilapi.xcertplay.CarPlayHostActivity\$DisplaySize")
        val size = sizeClass.getDeclaredConstructor(Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            .apply { isAccessible = true }.newInstance(1920, 990)
        setField("activeDisplaySize", size)
        CarPlayBackgroundSession::class.java.getDeclaredField("owner").apply { isAccessible = true }
            .set(CarPlayBackgroundSession, activity)
        AirPlayPersistence.saveMfiTarget(activity, MfiTarget.USB_CH341)
        AirPlayPersistence.saveWirelessHotspotMode(activity, WirelessHotspotMode.WIFI_P2P)
        invoke("loadPersistedSettings")
        invoke("buildContentView")
    }

    @After fun tearDown() {
        (field("shuttingDown") as AtomicBoolean).set(true)
        (field("mainHandler") as Handler).removeCallbacksAndMessages(null)
        (field("teardownExecutor") as ExecutorService).shutdownNow()
        (field("airPlayCommandExecutor") as ExecutorService).shutdownNow()
        CarPlayBackgroundSession.clear()
        controllers.close()
    }

    @Test fun disabledGesturePersistsAndDoesNotOpenTheMenu() {
        AirPlayPersistence.saveSettingsGestureFingers(activity, 0)
        invoke("loadPersistedSettings")
        assertEquals(0, AirPlayPersistence.loadSettingsGestureFingers(activity))
        for (fingers in 2..4) {
            gesture(fingers)
            assertNull(field("quickMenu"))
            assertFalse(field("gestureSequenceActive") as Boolean)
        }
    }

    @Test fun configuredFingerCountsOpenTheMountedMenuWithoutLeavingCarPlay() {
        assertEquals(3, AirPlayPersistence.loadSettingsGestureFingers(activity))
        for (fingers in 2..3) {
            AirPlayPersistence.saveSettingsGestureFingers(activity, fingers)
            invoke("loadPersistedSettings")
            gesture(fingers)
            assertNotNull((field("quickMenu") as View).parent)
            assertNull(shadowOf(activity).nextStartedActivity)
            invoke("closeQuickMenu")
        }
    }

    @Test fun theQuickMenuDimsAndChangesTheLook() {
        invoke("loadQuickMenuGesture")
        val dim = View(activity).apply { visibility = View.GONE }
        setField("dimOverlay", dim)
        gesture(3)
        pressQuick(R.string.quick_menu_dim)
        assertEquals(View.VISIBLE, dim.visibility)
        // Coming back to the screen reloads the gestures: the menu can still undo the dimming.
        invoke("loadQuickMenuGesture")
        assertEquals(View.VISIBLE, dim.visibility)
        gesture(3)
        pressQuick(R.string.quick_menu_dim_off)
        assertEquals(View.GONE, dim.visibility)

        gesture(3)
        val night = views(field("quickMenu") as View).filterIsInstance<Button>()
            .any { it.text == activity.getString(R.string.quick_menu_day) }
        pressQuick(if (night) R.string.quick_menu_day else R.string.quick_menu_night)
        assertEquals(true, field("sessionNightOverride"))
        gesture(3)
        pressQuick(if (night) R.string.quick_menu_night else R.string.quick_menu_day)
    }

    /** DiPlay's settings save while this screen lives, and a reconnect does not build it anew. */
    @Test fun aNewSessionAsksForWhatTheSettingsSavedMeanwhile() {
        AirPlayPersistence.saveMainDisplayDisableSafeArea(activity, true)
        AirPlayPersistence.saveHevcEnabled(activity, false)
        AirPlayPersistence.saveWidthPhysicalMm(activity, 250)
        val size = field("activeDisplaySize")!!
        // The mocked controller has no media to attach, long after the settings are read.
        runCatching {
            activity.javaClass.getDeclaredMethod("startCarPlay", size.javaClass).apply { isAccessible = true }.invoke(activity, size)
        }
        assertEquals("square corners are hidden: a saved choice is ignored", false, field("mainDisplayDisableSafeArea"))
        assertEquals(false, field("hevcEnabled"))
        assertEquals(250, field("widthPhysicalMm"))
    }

    /** With no fingers the quick menu cannot open, so nothing could undo what its buttons did. */
    @Test fun noFingersEndsTheDimmingAndTheChosenLook() {
        val dim = View(activity).apply { visibility = View.VISIBLE }
        setField("dimOverlay", dim)
        setField("sessionNightOverride", true)
        invoke("onResume")
        assertEquals(View.VISIBLE, dim.visibility)
        assertEquals(true, field("sessionNightOverride"))
        AirPlayPersistence.saveSettingsGestureFingers(activity, 0)
        invoke("onResume")
        assertEquals(View.GONE, dim.visibility)
        assertEquals(false, field("sessionNightOverride"))
    }

    /** 31.12, the car: the iPhone's own rounding of 36 dp hid DiPlay's 20. */
    @Test fun forBlackCornersTheIPhoneIsAskedForASquarePicture() {
        val size = field("activeDisplaySize")!!
        fun asked() = (activity.javaClass.getDeclaredMethod("createAirPlayConfig", size.javaClass)
            .apply { isAccessible = true }.invoke(activity, size) as com.shilapi.xcertplay.airplay.AirPlayConfig).main
        AirPlayPersistence.saveBlackCornerRadiusDp(activity, CarPlayBlackCornerOverlay.LIKE_SYSTEM_DP)
        // A new session reads the setting itself. The mocked controller has no media to attach, long after that.
        runCatching {
            activity.javaClass.getDeclaredMethod("startCarPlay", size.javaClass).apply { isAccessible = true }.invoke(activity, size)
        }
        for (radius in listOf(CarPlayBlackCornerOverlay.LIKE_SYSTEM_DP, CarPlayBlackCornerOverlay.LARGE_DP)) {
            if (radius != CarPlayBlackCornerOverlay.LIKE_SYSTEM_DP) {
                AirPlayPersistence.saveBlackCornerRadiusDp(activity, radius)
                invoke("loadCornerRadius")
            }
            val main = asked()
            assertEquals(true, main.mainDisplayCornerMasks)
            assertTrue(main.useIphoneCornerMask && main.mainDisplayDisableSafeArea)
            assertEquals(radius, (field("blackCornerOverlay") as CarPlayBlackCornerOverlay).radiusDp)
        }
        AirPlayPersistence.saveBlackCornerRadiusDp(activity, 0)
        invoke("loadCornerRadius")
        val off = asked()
        assertEquals(null, off.mainDisplayCornerMasks)
        assertFalse(off.useIphoneCornerMask || off.mainDisplayDisableSafeArea)
    }

    @Test fun aBlackCornerRadiusAppliesOnReturnFromTheSettings() {
        val mask = field("blackCornerOverlay") as CarPlayBlackCornerOverlay
        val root = mask.parent as ViewGroup
        assertTrue(root.indexOfChild(field("videoView") as View) < root.indexOfChild(mask))
        assertTrue(root.indexOfChild(mask) < root.indexOfChild(field("gestureOverlay") as View))
        assertEquals(0, mask.radiusDp)
        AirPlayPersistence.saveBlackCornerRadiusDp(activity, 36)
        invoke("onResume")
        assertEquals(36, mask.radiusDp)
        assertEquals(0, field("restartGeneration"))
    }

    @Test fun theOpenQuickMenuFollowsTheEndOfTheSession() {
        attachController()
        val dim = View(activity).apply { visibility = View.VISIBLE }
        setField("dimOverlay", dim)
        invoke("openQuickMenu")
        activity.javaClass.getDeclaredMethod("restartCarPlay", String::class.java).apply { isAccessible = true }
            .invoke(activity, "Test loss")
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(View.GONE, dim.visibility)
        val shown = views(field("quickMenu") as View).filterIsInstance<Button>().map { it.text.toString() }.toList()
        assertTrue(activity.getString(R.string.quick_menu_dim) in shown)
        assertFalse(activity.getString(R.string.quick_menu_dim_off) in shown)
    }

    @Test fun onlyTheButtonsOfTheQuickMenuTakeTheFocus() {
        invoke("openQuickMenu")
        val menu = field("quickMenu") as View
        assertFalse((field("gestureOverlay") as View).isFocusable)
        assertTrue(views(menu).filter { it.isFocusable }.all { it is Button })
        invoke("closeQuickMenu")
    }

    // The Monjaro is driven with only the top bar hidden: turning the full screen off must not show it.
    @Test fun fullScreenOffBringsBackTheBarsAsTheyWere() {
        AirPlayPersistence.saveHideTopBar(activity, true)
        AirPlayPersistence.saveHideBottomBar(activity, false)
        setField("hideTopBar", true)
        setField("hideBottomBar", false)
        invoke("openQuickMenu")
        pressQuick(R.string.quick_menu_full_screen)
        assertTrue(AirPlayPersistence.loadHideTopBar(activity) && AirPlayPersistence.loadHideBottomBar(activity))
        invoke("openQuickMenu")
        assertTrue(views(field("quickMenu") as View).filterIsInstance<Button>()
            .single { it.text == activity.getString(R.string.quick_menu_full_screen) }.isSelected)
        pressQuick(R.string.quick_menu_full_screen)
        assertTrue(AirPlayPersistence.loadHideTopBar(activity))
        assertFalse(AirPlayPersistence.loadHideBottomBar(activity))
        // Kept with the settings, so it outlives this screen; a bar changed in Settings makes it out of date.
        AirPlayPersistence.saveBarsBeforeFullScreen(activity, true to false)
        assertEquals(true to false, AirPlayPersistence.loadBarsBeforeFullScreen(activity))
        AirPlayPersistence.saveHideTopBar(activity, true)
        assertEquals(true to false, AirPlayPersistence.loadBarsBeforeFullScreen(activity))
        AirPlayPersistence.saveHideTopBar(activity, false)
        assertNull(AirPlayPersistence.loadBarsBeforeFullScreen(activity))
    }

    @Test fun theQuickMenuReconnectsAtOnce() {
        attachController()
        gesture(3)
        pressQuick(R.string.quick_menu_reconnect)
        assertNull(field("quickMenu"))
        assertEquals(1, field("restartGeneration"))
    }

    @Test fun aTouchUnderTheQuickMenuDoesNotReachTheIPhone() {
        val controller = mock(CarPlayController::class.java)
        setField("controller", controller)
        invoke("openQuickMenu")
        org.mockito.Mockito.clearInvocations(controller)
        touch(MotionEvent.ACTION_DOWN, 1, 300f)
        touch(MotionEvent.ACTION_UP, 1, 300f)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(500))
        assertTrue(sentTouches(controller).isEmpty())
        invoke("closeQuickMenu")
    }

    @Test fun theQuickMenuHasNoMapOrSidePanelWithoutASession() {
        invoke("openQuickMenu")
        val shown = views(field("quickMenu") as View).filterIsInstance<TextView>().map { it.text.toString() }.toList()
        for (map in listOf(R.string.quick_menu_map, R.string.settings_hud_look, R.string.settings_cluster_place))
            assertFalse(activity.getString(map) in shown)
        assertFalse(activity.getString(R.string.side_panel_show) in shown)
        assertTrue(activity.getString(R.string.disconnect) in shown)
    }

    @Test fun theQuickMenuChangesTheMapsLookOnTheHudAndItsPlaceOnTheDashboard() {
        val map = GeelyClusterMap::class.java
        try {
            for (name in listOf("connected", "mapEnabled")) ReflectionHelpers.setStaticField(map, name, true)
            GeelyClusterMap.clusterStream = GeelyClusterMap.ClusterStream(1920, 720, dials = false)
            fun lit() = views(field("quickMenu") as View).filterIsInstance<Button>().filter { it.isSelected }.map { it.text.toString() }.toSet()
            fun reshaped() = views(field("quickMenu") as View).filterIsInstance<TextView>()
                .any { it.text == activity.getString(R.string.quick_menu_map_reshaped) }
            invoke("openQuickMenu")
            fun assertLit(vararg texts: Int) = assertTrue("${lit()}", lit().containsAll(texts.map(activity::getString)))
            assertLit(R.string.settings_hud_look_full, R.string.settings_cluster_place_whole)
            assertFalse(reshaped())
            // The menu stays open: the driver compares the looks on the windshield.
            pressQuick(R.string.settings_hud_look_route)
            assertEquals(HudLook.ROUTE, GeelyClusterMap.hudLook(activity))
            assertLit(R.string.settings_hud_look_route, R.string.settings_cluster_place_whole)
            assertFalse("a look needs no reconnect", reshaped())
            pressQuick(R.string.settings_cluster_place_dials)
            assertTrue(GeelyClusterMap.dialsOn(activity))
            assertLit(R.string.settings_hud_look_route, R.string.settings_cluster_place_dials)
            assertTrue("the picture has the old shape", reshaped())
            assertFalse("no session waits for it", PendingReconnect.isPending(field("controller")))
            // The settings offer the reconnect too, whichever button brought the map a new shape.
            val controller = mock(CarPlayController::class.java)
            setField("controller", controller)
            pressQuick(R.string.settings_cluster_place_whole)
            assertFalse(GeelyClusterMap.dialsOn(activity) || reshaped())
            assertFalse(PendingReconnect.isPending(controller))
            pressQuick(R.string.settings_cluster_place_dials)
            assertTrue(PendingReconnect.isPending(controller))
            PendingReconnect.clear()
            pressQuick(R.string.quick_menu_map_cluster)
            assertTrue(PendingReconnect.isPending(controller))
            pressQuick(R.string.settings_cluster_place_whole)
            assertFalse("the map has its shape again", PendingReconnect.isPending(controller))
            // A session that began with the HUD map, which the menu takes to the cluster and back.
            GeelyClusterMap.clusterStream = null
            GeelyClusterMap.hudStreamWindow = GeelyClusterMap.HUD_DEFAULT.run { width to height }
            for ((hud, waits) in listOf(false to true, true to false)) {
                GeelyClusterMap.saveHudMode(activity, hud)
                pressQuick(R.string.quick_menu_map_off)
                assertEquals("HUD $hud", waits, PendingReconnect.isPending(controller))
            }
        } finally {
            GeelyClusterMap.hudStreamWindow = null
            GeelyClusterMap.saveHudMode(activity, false)
            for (name in listOf("connected", "mapEnabled")) ReflectionHelpers.setStaticField(map, name, false)
            GeelyClusterMap.clusterStream = null
            PendingReconnect.clear()
            setField("controller", null)
        }
    }

    // With the large interface the menu is higher than the screen, and a choice draws it anew.
    @Test @Config(qualifiers = "w880dp-h328dp-land") fun theQuickMenuStaysWhereTheDriverScrolledIt() {
        val map = GeelyClusterMap::class.java
        try {
            for (name in listOf("connected", "mapEnabled")) ReflectionHelpers.setStaticField(map, name, true)
            invoke("openQuickMenu")
            fun panel() = (field("quickMenu") as ViewGroup).let { menu ->
                val root = menu.parent as View
                root.measure(View.MeasureSpec.makeMeasureSpec(880, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(328, View.MeasureSpec.EXACTLY))
                root.layout(0, 0, 880, 328)
                menu.getChildAt(0) as ScrollView
            }
            panel().scrollTo(0, 90)
            assertEquals(90, panel().scrollY)
            val before = field("quickMenu")
            pressQuick(R.string.settings_cluster_place_dials)
            assertNotSame(before, field("quickMenu"))
            assertEquals(90, panel().scrollY)
        } finally {
            for (name in listOf("connected", "mapEnabled")) ReflectionHelpers.setStaticField(map, name, false)
        }
    }

    private fun pressQuick(text: Int) = views(field("quickMenu") as View).filterIsInstance<Button>()
        .single { it.text == activity.getString(text) }.performClick()

    @Test fun wrongFingerCountsAndNonDownwardSwipesDoNotOpenTheMenu() {
        for (configured in 2..3) {
            AirPlayPersistence.saveSettingsGestureFingers(activity, configured)
            invoke("loadPersistedSettings")
            for (actual in 2..4) {
                if (actual == configured) continue
                gesture(actual)
                assertNull(field("quickMenu"))
            }
            gesture(configured, x = 1000f, y = 130f)
            assertNull(field("quickMenu"))
            gesture(configured, y = -500f)
            assertNull(field("quickMenu"))
        }
    }

    @Test fun fourFingersOfAnEarlierBuildBecomeTheDoubleTap() {
        fun loaded(saved: Int): Int {
            activity.getSharedPreferences("xcertplay_airplay", android.content.Context.MODE_PRIVATE).edit()
                .putInt("settings_gesture_fingers", saved).commit()
            return AirPlayPersistence.loadSettingsGestureFingers(activity)
        }
        assertEquals(AirPlayPersistence.QUICK_MENU_DOUBLE_TAP, loaded(4))
        assertEquals(listOf(0, 2, 3, AirPlayPersistence.QUICK_MENU_DOUBLE_TAP),
            listOf(0, 2, 3, AirPlayPersistence.QUICK_MENU_DOUBLE_TAP).map(::loaded))
        assertEquals("an unknown one", 3, loaded(7))
    }

    @Test fun aDoubleTapWithTwoFingersOpensTheMenuAndTheIPhoneSeesNoneOfIt() {
        val controller = doubleTapMenu()
        val view = carPlayView()
        tap(2, view)
        assertNull(field("quickMenu"))
        idle(200)
        tap(2, view, roll = 12f)
        assertNotNull(field("quickMenu"))
        idle(1_000)
        assertTrue(sentTouches(controller).all { it.isEmpty() })
        invoke("closeQuickMenu")
        org.mockito.Mockito.clearInvocations(controller)
        // The next pair counts anew.
        tap(2, view)
        assertNull(field("quickMenu"))
        idle(1_000)
        assertEquals(listOf(listOf(true, true), listOf(false, false)), sentDowns(controller))
    }

    @Test fun aSingleTwoFingerTapAndTwoSlowOnesStayCarPlays() {
        val controller = doubleTapMenu()
        val view = carPlayView()
        repeat(2) {
            tap(2, view)
            assertTrue(sentDowns(controller).isEmpty())
            idle(400)
            assertEquals(listOf(listOf(true, true), listOf(false, false)), sentDowns(controller))
        }
        assertNull(field("quickMenu"))
    }

    @Test fun aPinchReachesTheIPhoneFromWhereTheFingersLanded() {
        val controller = doubleTapMenu()
        val view = carPlayView()
        touch(MotionEvent.ACTION_DOWN, 1, 300f, view = view)
        touch(MotionEvent.ACTION_POINTER_DOWN, 2, 300f, view = view)
        touch(MotionEvent.ACTION_MOVE, 2, 310f, view = view)
        assertTrue(sentTouches(controller).isEmpty())
        touch(MotionEvent.ACTION_MOVE, 2, 360f, view = view)
        val sent = sentTouches(controller)
        assertEquals(listOf(listOf(true, true), listOf(true, true)), sent.map { touches -> touches.map { it.down } })
        assertTrue("landed at 300, not where the slop ended", sent[1][0].y - sent[0][0].y > 55.0 / 990)
        touch(MotionEvent.ACTION_POINTER_UP, 2, 360f, view = view)
        touch(MotionEvent.ACTION_UP, 1, 360f, view = view)
        idle(1_000)
        assertNull(field("quickMenu"))
        assertFalse(sentTouches(controller).last().any { it.down })
    }

    @Test fun aPinchWithOneFingerStandingStillIsNotHeldBack() {
        val controller = doubleTapMenu()
        val view = carPlayView()
        repeat(2) {
            touch(MotionEvent.ACTION_DOWN, 1, 300f, view = view)
            touch(MotionEvent.ACTION_POINTER_DOWN, 2, 300f, view = view)
            touch(MotionEvent.ACTION_MOVE, 2, 300f, view = view, gap = 90f)
            val sent = sentTouches(controller)
            assertEquals(2, sent.size)
            assertEquals("from where the fingers landed", 40.0 / 1920, sent[1][1].x - sent[0][1].x, 0.002)
            touch(MotionEvent.ACTION_POINTER_UP, 2, 300f, view = view, gap = 90f)
            touch(MotionEvent.ACTION_UP, 1, 300f, view = view)
            org.mockito.Mockito.clearInvocations(controller)
        }
        assertNull(field("quickMenu"))
    }

    @Test fun twoFingersThatStayReachTheIPhoneAndAreNoTap() {
        val controller = doubleTapMenu()
        val view = carPlayView()
        repeat(2) {
            touch(MotionEvent.ACTION_DOWN, 1, 300f, view = view)
            touch(MotionEvent.ACTION_POINTER_DOWN, 2, 300f, view = view)
            idle(300)
            assertEquals(listOf(listOf(true, true)), sentDowns(controller))
            touch(MotionEvent.ACTION_POINTER_UP, 2, 300f, view = view)
            touch(MotionEvent.ACTION_UP, 1, 300f, view = view)
            assertFalse(sentDowns(controller).last().any { it })
        }
        assertNull(field("quickMenu"))
    }

    @Test fun theSecondFingerMayLandALittleLater() {
        doubleTapMenu()
        val view = carPlayView()
        repeat(2) {
            touch(MotionEvent.ACTION_DOWN, 1, 300f, view = view)
            idle(100)
            touch(MotionEvent.ACTION_POINTER_DOWN, 2, 300f, view = view)
            touch(MotionEvent.ACTION_POINTER_UP, 2, 300f, view = view)
            touch(MotionEvent.ACTION_UP, 1, 300f, view = view)
        }
        assertNotNull(field("quickMenu"))
    }

    @Test fun aFingerThatDragsAfterTheOtherLiftedDragsAlone() {
        val controller = doubleTapMenu()
        val view = carPlayView()
        touch(MotionEvent.ACTION_DOWN, 1, 300f, view = view)
        touch(MotionEvent.ACTION_POINTER_DOWN, 2, 300f, view = view)
        touch(MotionEvent.ACTION_POINTER_UP, 2, 300f, view = view)
        touch(MotionEvent.ACTION_MOVE, 1, 360f, view = view)
        assertEquals(listOf(listOf(true, true), listOf(true, false), listOf(true)), sentDowns(controller))
    }

    @Test fun theHintNamesTheDoubleTapAndNoSwipeUpShowsTheBars() {
        doubleTapMenu()
        setField("temporarySystemBarsEnabled", true)
        invoke("applyFullscreenMode")
        assertEquals(activity.getString(R.string.open_diplay_settings_double_tap_hint), invoke("settingsGestureHintText"))
        gesture(2, y = -500f)
        gesture(3, y = -500f)
        assertFalse(field("temporarySystemBarsVisible") as Boolean)
    }

    @Test fun aFingerLiftedWhileTheOtherStaysIsLiftedForTheIPhoneToo() {
        val controller = doubleTapMenu()
        val view = carPlayView()
        touch(MotionEvent.ACTION_DOWN, 1, 300f, view = view)
        touch(MotionEvent.ACTION_POINTER_DOWN, 2, 300f, view = view)
        touch(MotionEvent.ACTION_POINTER_UP, 2, 300f, view = view)
        idle(300)
        assertEquals(listOf(listOf(true, true), listOf(true, false)), sentDowns(controller))
        touch(MotionEvent.ACTION_UP, 1, 300f, view = view)
        assertEquals(listOf(listOf(false)), sentDowns(controller))
    }

    @Test fun oneFingerIsNeverATapOfTheMenu() {
        val controller = doubleTapMenu()
        val view = carPlayView()
        repeat(3) { tap(1, view) }
        assertNull(field("quickMenu"))
        assertEquals(List(3) { listOf(listOf(true), listOf(false)) }.flatten(), sentDowns(controller))
        // The map under one finger.
        touch(MotionEvent.ACTION_DOWN, 1, 300f, view = view)
        touch(MotionEvent.ACTION_MOVE, 1, 600f, view = view)
        touch(MotionEvent.ACTION_UP, 1, 600f, view = view)
        assertEquals(listOf(listOf(true), listOf(true), listOf(false)), sentDowns(controller))
    }

    // Whatever comes instead of the second tap, the iPhone gets the first one before it.
    @Test fun afterOneTwoFingerTapAnotherTouchComesInItsOrder() {
        val controller = doubleTapMenu()
        val view = carPlayView()
        val first = listOf(listOf(true, true), listOf(false, false))
        tap(2, view)
        tap(1, view)
        assertEquals("a tap", first + listOf(listOf(true), listOf(false)), sentDowns(controller))
        tap(2, view)
        touch(MotionEvent.ACTION_DOWN, 1, 300f, view = view)
        idle(150)
        assertEquals("a press", first + listOf(listOf(true)), sentDowns(controller))
        touch(MotionEvent.ACTION_UP, 1, 300f, view = view)
        sentDowns(controller)
        tap(2, view)
        touch(MotionEvent.ACTION_DOWN, 1, 300f, view = view)
        touch(MotionEvent.ACTION_POINTER_DOWN, 2, 300f, view = view)
        touch(MotionEvent.ACTION_MOVE, 2, 400f, view = view)
        assertEquals("a pinch", first + listOf(listOf(true, true), listOf(true, true)), sentDowns(controller))
        assertNull(field("quickMenu"))
    }

    @Test fun threeFingersAndACancelledTouchAreNoTap() {
        val controller = doubleTapMenu()
        val view = carPlayView()
        repeat(2) { tap(3, view) }
        assertNull(field("quickMenu"))
        assertTrue(sentDowns(controller).any { it.size == 3 })
        tap(2, view)
        touch(MotionEvent.ACTION_DOWN, 1, 300f, view = view)
        touch(MotionEvent.ACTION_POINTER_DOWN, 2, 300f, view = view)
        touch(MotionEvent.ACTION_CANCEL, 2, 300f, view = view)
        idle(1_000)
        assertEquals("a call took the second, the first was over",
            listOf(listOf(true, true), listOf(false, false)), sentDowns(controller))
        tap(2, view)
        assertNull("counts anew", field("quickMenu"))
    }

    private fun doubleTapMenu(): CarPlayController {
        AirPlayPersistence.saveSettingsGestureFingers(activity, AirPlayPersistence.QUICK_MENU_DOUBLE_TAP)
        invoke("loadPersistedSettings")
        return mock(CarPlayController::class.java).also { setField("controller", it) }
    }

    private fun tap(fingers: Int, view: View, roll: Float = 0f) {
        touch(MotionEvent.ACTION_DOWN, 1, 300f, view = view)
        for (count in 2..fingers) touch(MotionEvent.ACTION_POINTER_DOWN, count, 300f, view = view)
        if (roll > 0f) touch(MotionEvent.ACTION_MOVE, fingers, 300f + roll, view = view)
        for (count in fingers downTo 2) touch(MotionEvent.ACTION_POINTER_UP, count, 300f + roll, view = view)
        touch(MotionEvent.ACTION_UP, 1, 300f + roll, view = view)
    }

    private fun idle(millis: Long) = shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(millis))

    /** What the iPhone got since the last call: for each message, which of its fingers are down. */
    private fun sentDowns(controller: CarPlayController): List<List<Boolean>> =
        sentTouches(controller).map { touches -> touches.map { it.down } }
            .also { org.mockito.Mockito.clearInvocations(controller) }

    @Test fun optedInUpwardGestureRevealsBarsWithoutOpeningSettingsAndDownwardGestureKeepsWorking() {
        setField("temporarySystemBarsEnabled", true)
        invoke("applyFullscreenMode")
        gesture(3, y = -500f)
        assertNull(field("quickMenu"))
        assertTrue(field("temporarySystemBarsVisible") as Boolean)
        assertTrue(AirPlayPersistence.loadHideTopBar(activity))
        assertTrue(AirPlayPersistence.loadHideBottomBar(activity))
        gesture(3)
        assertNotNull(field("quickMenu"))
        assertFalse(field("temporarySystemBarsVisible") as Boolean)
    }

    @Test fun releasingFingersAfterBarPeekCannotGenerateStrayCarPlayTouches() {
        val controller = mock(CarPlayController::class.java)
        setField("controller", controller)
        setField("temporarySystemBarsEnabled", true)
        touch(MotionEvent.ACTION_DOWN, 1, 100f)
        touch(MotionEvent.ACTION_POINTER_DOWN, 2, 100f)
        touch(MotionEvent.ACTION_POINTER_DOWN, 3, 100f)
        touch(MotionEvent.ACTION_MOVE, 3, -300f)
        assertTrue(field("temporarySystemBarsVisible") as Boolean)
        touch(MotionEvent.ACTION_POINTER_UP, 3, -300f)
        touch(MotionEvent.ACTION_UP, 1, -300f)
        assertEquals(false, field("gestureSequenceActive"))
        // Exactly one empty-release when gesture tracking started; no mismatched CarPlay UP.
        org.mockito.Mockito.verify(controller, org.mockito.Mockito.times(1)).sendTouch(emptyList())
    }

    // Galaxy Note20: a three-finger swipe begun with a finger on an app icon opened that app behind
    // the menu. The first finger had reached the iPhone 42 ms before the third, and the swipe released it.
    @Test fun aSettingsSwipeSendsNoFingerToTheIPhone() {
        val controller = mock(CarPlayController::class.java)
        setField("controller", controller)
        val view = carPlayView()
        touch(MotionEvent.ACTION_DOWN, 1, 300f, view = view)
        touch(MotionEvent.ACTION_POINTER_DOWN, 2, 300f, view = view)
        touch(MotionEvent.ACTION_POINTER_DOWN, 3, 300f, view = view)
        touch(MotionEvent.ACTION_MOVE, 3, 700f, view = view)
        touch(MotionEvent.ACTION_UP, 1, 700f, view = view)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(500))
        assertNotNull(field("quickMenu"))
        assertTrue(sentTouches(controller).all { it.isEmpty() })
    }

    @Test fun aTapReachesTheIPhoneWhenTheFingerLifts() {
        val controller = mock(CarPlayController::class.java)
        setField("controller", controller)
        val view = carPlayView()
        touch(MotionEvent.ACTION_DOWN, 1, 300f, view = view)
        assertTrue(sentTouches(controller).isEmpty())
        touch(MotionEvent.ACTION_UP, 1, 300f, view = view)
        assertEquals(listOf(listOf(true), listOf(false)), sentTouches(controller).map { touches -> touches.map { it.down } })
    }

    @Test fun aHeldPressGoesOnAfterTheHoldOrOnceItMoves() {
        val controller = mock(CarPlayController::class.java)
        setField("controller", controller)
        val view = carPlayView()
        touch(MotionEvent.ACTION_DOWN, 1, 300f, view = view)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100))
        assertEquals(listOf(listOf(true)), sentTouches(controller).map { touches -> touches.map { it.down } })
        touch(MotionEvent.ACTION_UP, 1, 300f, view = view)

        val dragging = mock(CarPlayController::class.java)
        setField("controller", dragging)
        touch(MotionEvent.ACTION_DOWN, 1, 300f, view = view)
        touch(MotionEvent.ACTION_MOVE, 1, 302f, view = view)
        assertTrue(sentTouches(dragging).isEmpty())
        touch(MotionEvent.ACTION_MOVE, 1, 500f, view = view)
        assertEquals(2, sentTouches(dragging).size)
        assertTrue(sentTouches(dragging).all { touches -> touches.single().down })
    }

    @Test fun openingTheMenuDropsAPressTheIPhoneHasNotSeen() {
        val controller = mock(CarPlayController::class.java)
        setField("controller", controller)
        touch(MotionEvent.ACTION_DOWN, 1, 300f, view = carPlayView())
        invoke("openQuickMenu")
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(500))
        assertTrue(sentTouches(controller).all { it.isEmpty() })
    }

    @Test fun withTheSwipeOffAPressGoesStraightThrough() {
        val controller = mock(CarPlayController::class.java)
        setField("controller", controller)
        setField("gestureFingerCount", 0)
        touch(MotionEvent.ACTION_DOWN, 1, 300f, view = carPlayView())
        assertEquals(listOf(listOf(true)), sentTouches(controller).map { touches -> touches.map { it.down } })
    }

    private fun carPlayView() = View(activity).apply { layout(0, 0, 1920, 990) }

    @Suppress("UNCHECKED_CAST")
    private fun sentTouches(controller: CarPlayController): List<List<AirPlayContact>> =
        org.mockito.Mockito.mockingDetails(controller).invocations
            .filter { it.method.name == "sendTouch" }.map { it.arguments[0] as List<AirPlayContact> }

    @Test fun liftingAFingerCancelsTrackingUntilTheNextGesture() {
        touch(MotionEvent.ACTION_DOWN, 1, 100f)
        touch(MotionEvent.ACTION_POINTER_DOWN, 2, 100f)
        touch(MotionEvent.ACTION_POINTER_DOWN, 3, 100f)
        touch(MotionEvent.ACTION_POINTER_UP, 3, 100f)
        touch(MotionEvent.ACTION_POINTER_DOWN, 3, 100f)
        touch(MotionEvent.ACTION_MOVE, 3, 700f)
        assertNull(field("quickMenu"))
        touch(MotionEvent.ACTION_UP, 1, 700f)
        gesture(3)
        assertNotNull(field("quickMenu"))
    }

    @Test fun returningFromFullSettingsReloadsSavedConnectionPreferences() {
        attachController()
        AirPlayPersistence.saveMfiTarget(activity, MfiTarget.LOCAL)
        AirPlayPersistence.saveWirelessHotspotMode(activity, WirelessHotspotMode.MANUAL)
        AirPlayPersistence.saveManualHotspotSsid(activity, "Updated in full settings")
        invoke("onResume")
        assertEquals(MfiTarget.LOCAL, field("mfiTarget"))
        assertEquals(WirelessHotspotMode.MANUAL, field("wirelessHotspotMode"))
        assertEquals("Updated in full settings", field("manualHotspotSsid"))
    }

    @Test fun wifiResetFailureRequiresManualRecovery() {
        attachController()
        report(CarPlayStatus.Failed("Wi-Fi needs a reset", wifiResetRequired = true))
        assertEquals(View.VISIBLE, (field("wifiRecoveryButton") as View).visibility)
        assertEquals(0, field("restartGeneration"))
        assertFalse(field("reconnectScheduled") as Boolean)
    }

    // #873: a second CarPlay mode request failed while the iPhone was already switching, the switch
    // completed and the same attempt reached its control loop; the retry then tore that session down.
    @Test fun aRetryDoesNotTearDownAnAttemptThatRecoveredAfterItsFailure() {
        attachController()
        report(CarPlayStatus.Failed("CarPlay configuration request transferred -1 of 1 bytes"))
        assertTrue(field("reconnectScheduled") as Boolean)
        report(CarPlayStatus.RunningControl)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(3))
        assertEquals(0, field("restartGeneration"))
        assertFalse(field("reconnectScheduled") as Boolean)
    }

    @Test fun aRetryStillRestartsAnAttemptThatDidNotRecover() {
        attachController()
        report(CarPlayStatus.Failed("CarPlay configuration request transferred -1 of 1 bytes"))
        report(CarPlayStatus.WaitingForIphone)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(3))
        assertEquals(1, field("restartGeneration"))
    }

    // A loss after the recovery, inside the retry's delay, is dropped because a retry is pending,
    // so that retry has to restart: otherwise nothing would reconnect.
    @Test fun aRetryStillRestartsWhenTheRecoveredAttemptFailsAgain() {
        attachController()
        report(CarPlayStatus.Failed("CarPlay configuration request transferred -1 of 1 bytes"))
        report(CarPlayStatus.RunningControl)
        report(CarPlayStatus.Failed("USBMUX write transferred -1 of 218 bytes"))
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(3))
        assertEquals(1, field("restartGeneration"))
    }

    @Test fun aRetryStillRestartsWhenTheRecoveredAttemptsControlEnds() {
        attachController()
        report(CarPlayStatus.Failed("CarPlay configuration request transferred -1 of 1 bytes"))
        report(CarPlayStatus.RunningControl)
        report(CarPlayStatus.ControlEnded)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(3))
        assertEquals(1, field("restartGeneration"))
    }

    @Test fun aRetryStillRestartsWhenTheRecoveredAttemptLosesItsTransport() {
        attachController()
        report(CarPlayStatus.Failed("CarPlay configuration request transferred -1 of 1 bytes"))
        report(CarPlayStatus.RunningControl)
        val listener = activity.javaClass.getDeclaredMethod("createSessionListener", Int::class.javaPrimitiveType)
            .apply { isAccessible = true }.invoke(activity, 0) as AirPlaySessionListener
        listener.onTransportError("transport lost")
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(3))
        assertEquals(1, field("restartGeneration"))
    }

    @Test fun aStaleFailureDoesNotRestart() {
        val controller = attachController()
        report(CarPlayStatus.Failed("old failure"), generation = -1)
        assertSame(controller, field("controller"))
        assertEquals(0, field("restartGeneration"))
    }

    @Test fun switchingToUsbInTheSettingsPassesUsbToTheRuntime() {
        AirPlayPersistence.saveMfiTarget(activity, MfiTarget.LOCAL)
        attachController()
        AirPlayPersistence.saveMfiTarget(activity, MfiTarget.USB_CH341)
        invoke("onResume")
        val config = invoke("createRuntimeConfig") as CarPlayRuntimeConfig
        assertEquals(MfiTarget.USB_CH341, config.mfiTarget)
        assertEquals(listOf(com.shilapi.xcertplay.transport.UsbDeviceId(0x1a86, 0x5512)), config.ch341Devices)
    }

    @Test fun localRuntimeDoesNotRequestCh341Devices() {
        AirPlayPersistence.saveMfiTarget(activity, MfiTarget.LOCAL)
        invoke("loadPersistedSettings")
        val config = invoke("createRuntimeConfig") as CarPlayRuntimeConfig
        assertEquals(MfiTarget.LOCAL, config.mfiTarget)
        assertTrue(config.ch341Devices.isEmpty())
    }

    @Test fun ch341AttachmentKeepsTheWirelessSession() {
        val controller = attachController()
        AirPlayPersistence.saveWirelessEnabled(activity, true)
        invoke("loadPersistedSettings")
        val device = mock(UsbDevice::class.java)
        `when`(device.vendorId).thenReturn(0x1a86)
        `when`(device.productId).thenReturn(0x5512)
        val intent = Intent(UsbManager.ACTION_USB_DEVICE_ATTACHED).putExtra(UsbManager.EXTRA_DEVICE, device)
        activity.javaClass.getDeclaredMethod("onNewIntent", Intent::class.java)
            .apply { isAccessible = true }.invoke(activity, intent)
        assertTrue(AirPlayPersistence.loadWirelessEnabled(activity))
        assertTrue(field("wirelessEnabled") as Boolean)
        assertSame(controller, field("controller"))
        assertFalse((field("shuttingDown") as AtomicBoolean).get())
        assertFalse(activity.isFinishing)
        assertNull(shadowOf(activity).nextStartedActivity)
    }

    @Test fun iphoneAttachmentSwitchesToWiredTransportWithoutFinishing() {
        org.robolectric.shadows.ShadowVpnService.setPrepareResult(null)
        attachController()
        AirPlayPersistence.saveWirelessEnabled(activity, true)
        invoke("loadPersistedSettings")
        val device = mock(UsbDevice::class.java)
        `when`(device.vendorId).thenReturn(0x05ac)
        val intent = Intent(UsbManager.ACTION_USB_DEVICE_ATTACHED).putExtra(UsbManager.EXTRA_DEVICE, device)
        activity.javaClass.getDeclaredMethod("onNewIntent", Intent::class.java)
            .apply { isAccessible = true }.invoke(activity, intent)
        assertFalse(AirPlayPersistence.loadWirelessEnabled(activity))
        assertFalse(field("wirelessEnabled") as Boolean)
        assertTrue(field("vpnReady") as Boolean)
        assertFalse((field("shuttingDown") as AtomicBoolean).get())
        assertFalse(activity.isFinishing)
        assertNull(shadowOf(activity).nextStartedActivity)
    }

    @Test fun switchingToUsbRequestsVpnConsentAndDoesNotRepeatPendingConsent() {
        org.robolectric.shadows.ShadowVpnService.setPrepareResult(Intent("test.VPN_CONSENT"))
        attachController()
        AirPlayPersistence.saveWirelessEnabled(activity, true)
        invoke("loadPersistedSettings")
        setField("vpnReady", true) // Previously granted permission may have been revoked.
        val device = mock(UsbDevice::class.java)
        `when`(device.vendorId).thenReturn(0x05ac)
        val intent = Intent(UsbManager.ACTION_USB_DEVICE_ATTACHED).putExtra(UsbManager.EXTRA_DEVICE, device)
        val method = activity.javaClass.getDeclaredMethod("onNewIntent", Intent::class.java).apply { isAccessible = true }
        method.invoke(activity, intent)
        assertTrue(field("awaitingVpnConsent") as Boolean)
        assertFalse(field("vpnReady") as Boolean)
        assertNull(field("controller"))
        assertEquals("test.VPN_CONSENT", shadowOf(activity).nextStartedActivityForResult.intent.action)
        method.invoke(activity, intent)
        assertNull(shadowOf(activity).nextStartedActivityForResult)
        assertFalse(activity.isFinishing)
    }

    @Test fun usbAttachmentRestartsInPlace() {
        org.robolectric.shadows.ShadowVpnService.setPrepareResult(null)
        attachController()
        AirPlayPersistence.saveWirelessEnabled(activity, true)
        invoke("loadPersistedSettings")
        val device = mock(UsbDevice::class.java)
        `when`(device.vendorId).thenReturn(0x05ac)
        val intent = Intent(UsbManager.ACTION_USB_DEVICE_ATTACHED).putExtra(UsbManager.EXTRA_DEVICE, device)
        activity.javaClass.getDeclaredMethod("onNewIntent", Intent::class.java).apply { isAccessible = true }
            .invoke(activity, intent)
        assertFalse(field("wirelessEnabled") as Boolean)
        assertTrue(field("vpnReady") as Boolean)
        assertNull(field("controller"))
        assertEquals(1, field("restartGeneration"))
        assertFalse(activity.isFinishing)
    }

    @Test fun onlyIphoneAttachmentSelectsWiredTransport() {
        val method = activity.javaClass.getDeclaredMethod("isIphoneUsbAttachment", Intent::class.java)
            .apply { isAccessible = true }
        val device = mock(UsbDevice::class.java)
        `when`(device.vendorId).thenReturn(0x05ac)
        val attached = Intent(UsbManager.ACTION_USB_DEVICE_ATTACHED).putExtra(UsbManager.EXTRA_DEVICE, device)
        assertEquals(true, method.invoke(activity, attached))
        assertEquals(false, method.invoke(activity, Intent(UsbManager.ACTION_USB_DEVICE_ATTACHED)))
        assertEquals(false, method.invoke(activity, Intent(UsbManager.ACTION_USB_DEVICE_DETACHED).putExtra(UsbManager.EXTRA_DEVICE, device)))
    }

    private fun resizeWindow(width: Int, height: Int) {
        val sizeClass = Class.forName("com.shilapi.xcertplay.CarPlayHostActivity\$DisplaySize")
        val size = sizeClass.getDeclaredConstructor(Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            .apply { isAccessible = true }.newInstance(width, height)
        setField("activeDisplaySize", size)
    }

    private fun gesture(fingers: Int, x: Float = 400f, y: Float = 700f) {
        touch(MotionEvent.ACTION_DOWN, 1, 100f)
        for (count in 2..fingers) touch(MotionEvent.ACTION_POINTER_DOWN, count, 100f)
        touch(MotionEvent.ACTION_MOVE, fingers, y, x)
        touch(MotionEvent.ACTION_UP, 1, y, x)
    }

    private fun touch(action: Int, count: Int, y: Float, x: Float = 400f, view: View? = null, gap: Float = 50f) {
        val pointers = Array(count) { i -> MotionEvent.PointerProperties().apply { id = i; toolType = MotionEvent.TOOL_TYPE_FINGER } }
        val positions = Array(count) { i -> MotionEvent.PointerCoords().apply { this.x = x + i * gap; this.y = y; pressure = 1f; size = 1f } }
        val indexedAction = if (action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_POINTER_UP)
            action or ((count - 1) shl MotionEvent.ACTION_POINTER_INDEX_SHIFT) else action
        val event = MotionEvent.obtain(0, 10, indexedAction, count, pointers, positions, 0, 0, 1f, 1f, 0, 0, 0, 0)
        try {
            activity.javaClass.getDeclaredMethod("onHostTouch", View::class.java, MotionEvent::class.java)
                .apply { isAccessible = true }.invoke(activity, view ?: field("gestureOverlay"), event)
        } finally { event.recycle() }
    }

    private fun attachController(): CarPlayController = CarPlayController(
        activity, CarPlayRuntimeConfig(mfiTarget = MfiTarget.LOCAL,
            identification = Iap2IdentificationConfig("test", "test", "test", "test", "1", "1", 3)),
        AirPlayConfig("test", "02:00:00:00:00:02", "02:00:00:00:00:01", "1", AirPlayDisplayConfig(1920, 990)),
        AirPlayIdentity.generate(), PairingStore(), object : AirPlaySessionListener {}, object : AirPlayMediaHandler {}, {},
    ).also { setField("controller", it) }

    @Suppress("UNCHECKED_CAST")
    private fun report(status: CarPlayStatus, generation: Int = 0) {
        val reporter = activity.javaClass.getDeclaredMethod("createStatusReporter", Int::class.javaPrimitiveType)
            .apply { isAccessible = true }.invoke(activity, generation) as (CarPlayStatus) -> Unit
        reporter(status)
    }

    private fun views(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) yieldAll(views(view.getChildAt(index)))
    }
    private fun invoke(name: String): Any? = activity.javaClass.getDeclaredMethod(name)
        .apply { isAccessible = true }.invoke(activity)
    private fun field(name: String): Any? = activity.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.get(activity)
    private fun setField(name: String, value: Any?) {
        activity.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(activity, value)
    }
}
