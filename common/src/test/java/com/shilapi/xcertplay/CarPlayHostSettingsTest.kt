package com.shilapi.xcertplay

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Handler
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import com.shilapi.xcertplay.airplay.*
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.orchestration.*
import com.shilapi.xcertplay.transport.Iap2IdentificationConfig
import java.util.concurrent.ExecutorService
import java.util.concurrent.atomic.AtomicBoolean
import java.io.File
import java.io.FileOutputStream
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
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import org.robolectric.android.util.concurrent.PausedExecutorService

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
        for (fingers in 2..4) {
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

    @Test fun diPlaysSettingsOpenTheSafeAreaOverCarPlay() {
        attachController()
        CarPlayBackgroundSession.safeAreaRequested = true
        invoke("onResume")
        setField("pendingDisplaySize", field("activeDisplaySize"))
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(900))
        assertFalse("a size the system bars just changed settles first", field("safeAreaEditorActive") as Boolean)
        setField("pendingDisplaySize", null)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(900))
        assertFalse("CarPlay is only connecting", field("safeAreaEditorActive") as Boolean)
        CarPlayBackgroundSession.active = true
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(900))
        CarPlayBackgroundSession.active = false
        assertTrue(field("safeAreaEditorActive") as Boolean)
        assertFalse(CarPlayBackgroundSession.safeAreaRequested)
        invoke("closeSafeAreaEditor")
    }

    @Test fun savingTheSafeAreaReconnectsOnceAndCancellingChangesNothing() {
        attachController()
        val area = SafeAreaRect(20, 20, 1800, 900)
        invoke("openSafeAreaEditor")
        (field("safeAreaEditorView") as SafeAreaEditorView).setRect(area, 1920, 990)
        pressSafeArea(R.string.cancel)
        assertNull(AirPlayPersistence.loadSafeAreaRect(activity, 1920, 990))
        assertEquals(0, field("restartGeneration"))
        invoke("openSafeAreaEditor")
        (field("safeAreaEditorView") as SafeAreaEditorView).setRect(area, 1920, 990)
        pressSafeArea(R.string.save_and_reconnect)
        assertFalse(field("safeAreaEditorActive") as Boolean)
        assertEquals(area, AirPlayPersistence.loadSafeAreaRect(activity, 1920, 990))
        assertEquals(1, field("restartGeneration"))
    }

    @Test fun theWholeScreenForgetsTheSafeAreaAndAnUnchangedOneDoesNotReconnect() {
        AirPlayPersistence.saveSafeAreaRect(activity, 1920, 990, SafeAreaRect(20, 20, 1800, 900))
        attachController()
        invoke("openSafeAreaEditor")
        pressSafeArea(R.string.save_and_reconnect)
        assertEquals(0, field("restartGeneration"))
        invoke("openSafeAreaEditor")
        pressSafeArea(R.string.safe_area_full_screen)
        assertNull(AirPlayPersistence.loadSafeAreaRect(activity, 1920, 990))
        assertEquals(1, field("restartGeneration"))
    }

    @Test fun withoutASafeAreaTheLinesStartAtTheEdgesAndSavingThemKeepsTheWholeScreen() {
        attachController()
        invoke("openSafeAreaEditor")
        assertEquals(SafeAreaRect(0, 0, 1920, 990), (field("safeAreaEditorView") as SafeAreaEditorView).currentRectForSource())
        pressSafeArea(R.string.save_and_reconnect)
        assertNull(AirPlayPersistence.loadSafeAreaRect(activity, 1920, 990))
        assertEquals(0, field("restartGeneration"))
    }

    @Test fun nothingUnderTheSafeAreaEditorReachesTheIPhoneOrOpensTheQuickMenu() {
        val controller = mock(CarPlayController::class.java)
        setField("controller", controller)
        invoke("openQuickMenu")
        invoke("openSafeAreaEditor")
        assertNull("the quick menu makes room for the editor", field("quickMenu"))
        org.mockito.Mockito.clearInvocations(controller)
        gesture(3)
        touch(MotionEvent.ACTION_DOWN, 1, 300f)
        touch(MotionEvent.ACTION_UP, 1, 300f)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(500))
        assertNull(field("quickMenu"))
        assertTrue(sentTouches(controller).isEmpty())
    }

    private fun pressSafeArea(text: Int) = views(field("safeAreaEditor") as View).filterIsInstance<Button>()
        .single { it.text == activity.getString(text) }.performClick()

    /** DiPlay's settings save while this screen lives, and a reconnect does not build it anew. */
    @Test fun aNewSessionAsksForWhatTheSettingsSavedMeanwhile() {
        AirPlayPersistence.saveManufacturer(activity, "Geely")
        AirPlayPersistence.saveModel(activity, "Monjaro")
        AirPlayPersistence.saveSafeAreaDrawOutside(activity, false)
        AirPlayPersistence.saveMainDisplayDisableSafeArea(activity, true)
        AirPlayPersistence.saveHevcEnabled(activity, false)
        AirPlayPersistence.savePhysicalSizeBasis(activity, com.shilapi.xcertplay.airplay.AirPlayPhysicalSizeBasis.HEIGHT)
        val size = field("activeDisplaySize")!!
        // The mocked controller has no media to attach, long after the settings are read.
        runCatching {
            activity.javaClass.getDeclaredMethod("startCarPlay", size.javaClass).apply { isAccessible = true }.invoke(activity, size)
        }
        assertEquals("Geely", field("manufacturer"))
        assertEquals("Monjaro", field("model"))
        assertEquals(false, field("safeAreaDrawOutside"))
        assertEquals(true, field("mainDisplayDisableSafeArea"))
        assertEquals(false, field("hevcEnabled"))
        assertEquals(com.shilapi.xcertplay.airplay.AirPlayPhysicalSizeBasis.HEIGHT, field("physicalSizeBasis"))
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

    @Test @Config(qualifiers = "ru-w1760dp-h720dp-mdpi") @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun safeAreaEditorInTheCarScreenshot() = checkSafeAreaEditor("safe-area-car-ru.png", 1760, 720, 1f)

    @Test @Config(qualifiers = "ru-w400dp-h800dp-mdpi") @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun safeAreaEditorOnANarrowScreenScreenshot() = checkSafeAreaEditor("safe-area-narrow-ru.png", 400, 800, 1.5f)

    /** The buttons stand clear of every edge, where the boundaries are taken, and show their whole text. */
    private fun checkSafeAreaEditor(name: String, width: Int, height: Int, fontScale: Float) {
        org.robolectric.RuntimeEnvironment.setFontScale(fontScale)
        AirPlayPersistence.saveSafeAreaRect(activity, 1920, 990, SafeAreaRect(120, 40, 1860, 950))
        invoke("openSafeAreaEditor")
        val root = field("safeAreaEditor") as ViewGroup
        repeat(2) {
            root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, width, height)
        }
        val card = field("safeAreaCard") as View
        assertTrue(card.left >= 40 && card.top >= 40 && card.right <= width - 40 && card.bottom <= height - 40)
        assertTrue(views(card).filterIsInstance<TextView>().all { text ->
            text.layout.lineCount * text.lineHeight <= text.height && (0 until text.layout.lineCount).all { text.layout.getEllipsisCount(it) == 0 }
        })
        val destination = System.getenv("DIPLAY_SCREENSHOT_DIR") ?: return
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(0xFF35506B.toInt())
        root.draw(canvas)
        val file = File(destination, name)
        check(file.parentFile!!.isDirectory || file.parentFile!!.mkdirs())
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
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
        assertFalse(activity.getString(R.string.quick_menu_map) in shown)
        assertFalse(activity.getString(R.string.side_panel_show) in shown)
        assertTrue(activity.getString(R.string.disconnect) in shown)
    }

    private fun pressQuick(text: Int) = views(field("quickMenu") as View).filterIsInstance<Button>()
        .single { it.text == activity.getString(text) }.performClick()

    @Test fun wrongFingerCountsAndNonDownwardSwipesDoNotOpenTheMenu() {
        for (configured in 2..4) {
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

    @Test fun usbAttachmentClosesTheSafeAreaEditorAndRestartsInPlace() {
        org.robolectric.shadows.ShadowVpnService.setPrepareResult(null)
        attachController()
        AirPlayPersistence.saveWirelessEnabled(activity, true)
        invoke("loadPersistedSettings")
        invoke("openSafeAreaEditor")
        assertTrue(field("safeAreaEditorActive") as Boolean)
        val device = mock(UsbDevice::class.java)
        `when`(device.vendorId).thenReturn(0x05ac)
        val intent = Intent(UsbManager.ACTION_USB_DEVICE_ATTACHED).putExtra(UsbManager.EXTRA_DEVICE, device)
        activity.javaClass.getDeclaredMethod("onNewIntent", Intent::class.java).apply { isAccessible = true }
            .invoke(activity, intent)
        assertFalse(field("safeAreaEditorActive") as Boolean)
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

    private fun touch(action: Int, count: Int, y: Float, x: Float = 400f, view: View? = null) {
        val pointers = Array(count) { i -> MotionEvent.PointerProperties().apply { id = i; toolType = MotionEvent.TOOL_TYPE_FINGER } }
        val positions = Array(count) { i -> MotionEvent.PointerCoords().apply { this.x = x + i * 50f; this.y = y; pressure = 1f; size = 1f } }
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
