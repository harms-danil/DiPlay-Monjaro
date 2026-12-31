package com.shilapi.xcertplay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import com.shilapi.xcertplay.host.R
import java.io.ByteArrayOutputStream
import java.time.Duration
import java.util.concurrent.ExecutorService
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.util.concurrent.InlineExecutorService
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import org.robolectric.util.ReflectionHelpers

/** The pictures of the windshield for the HUD window in Settings (2026-12-31 request). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GeelyHudCameraTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val logged = mutableListOf<String>()
    private val shown = mutableListOf<HudShot?>()
    private var scene = HudShot.Scene(GeelyClusterMap.HUD_DEFAULT, HudLook.FULL, 100, 50, null, null)

    /** Hands out [next], and counts. */
    private class Fake(var next: () -> ByteArray?) : GeelyHudCamera.Source {
        var taken = 0
        var closed = 0
        override val problem = "ADB NOT_APPROVED"
        override var refused = false
        override fun take(): ByteArray? = next().also { taken++ }
        override fun close() { closed++ }
    }

    companion object {
        /**
         * On a Mac, reading a region of a PNG leaves the whole JVM deaf to SIGQUIT (libpng's longjmp sets every thread's
         * signal mask), and that is how Mockito's agent gets in: a class that mocks after this one would fail.
         */
        @JvmStatic @BeforeClass fun letMockitoIn() { Mockito.mock(Runnable::class.java) }
    }

    @Before fun log() { SessionLogLines.sink = { logged += it } }
    @After fun tearDown() { SessionLogLines.sink = null }

    private fun camera(source: Fake, worker: ExecutorService = InlineExecutorService()) =
        GeelyHudCamera(context, source, { scene }, worker) { shown += it }
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
    private fun rest() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(GeelyHudCamera.REST_MILLIS))

    /** Display 2 with a red corner pixel of the glass on either side of its edge. */
    private fun png(width: Int = 1920, height: Int = 1080): ByteArray = ByteArrayOutputStream().also { out ->
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.BLUE)
            if (height > 906) for ((x, y) in listOf(0 to 720, 727 to 905)) setPixel(x, y, Color.RED)
        }.compress(Bitmap.CompressFormat.PNG, 100, out)
    }.toByteArray()

    @Test fun theGlassIsCutOutOfThePictureOfTheDisplay() {
        val glass = hudGlassOf(png())!!
        assertEquals(728 to 186, glass.width to glass.height)
        assertEquals(listOf(Color.RED, Color.RED, Color.BLUE), listOf(glass.getPixel(0, 0), glass.getPixel(727, 185), glass.getPixel(1, 1)))
        assertNull("the cluster alone", hudGlassOf(png(height = 720)))
        assertNull(hudGlassOf("Unable to get handle for display 2".toByteArray()))
        assertNull(hudGlassOf(ByteArray(0)))
        assertNull("broken off", hudGlassOf(png().copyOf(40)))
    }

    @Test fun picturesFollowOneAnotherUntilTheWindowCloses() {
        val source = Fake { png() }
        val worker = InlineExecutorService()
        val camera = camera(source, worker)
        camera.start()
        idle()
        assertEquals(scene, shown.single()!!.scene)
        rest()
        assertEquals(2, shown.size)
        assertTrue("logged once: $logged", logged.single().startsWith("HUD window picture: read, "))
        camera.stop()
        camera.stop()
        rest()
        camera.start()
        assertEquals(2 to 1, source.taken to source.closed)
        assertEquals(2, shown.size)
        assertTrue("its thread has gone too", worker.isShutdown)
    }

    // Its own button closes the window, and so does leaving DiPlay: nobody looks at pictures in the background.
    @Test @Config(qualifiers = "ru-w1760dp-h656dp-land") fun theSettingsWindowTakesNoPicturesOnceItIsClosed() {
        AirPlayPersistence.saveClusterMapEnabled(context, true)
        GeelyClusterMap.saveHudMode(context, true)
        val png = png()
        for (leaves in listOf(false, true)) {
            val settings = Robolectric.buildActivity(DiPlayActivity::class.java).setup()
            val source = Fake { png }
            settings.get().hudCamera = { app, show -> GeelyHudCamera(app, source, worker = InlineExecutorService(), show = show) }
            ReflectionHelpers.callInstanceMethod<Unit>(settings.get(), "openHudWindowEditor")
            val window = ShadowDialog.getLatestDialog()
            idle()
            rest()
            assertEquals("they come while it is open", 2 to 0, source.taken to source.closed)
            fun leave() = settings.pause().stop()
            if (leaves) leave()
            else buttons(window.window!!.decorView).single { it.text == context.getString(R.string.done) }.performClick()
            idle()
            assertFalse(window.isShowing)
            repeat(3) { rest() }
            assertEquals("DiPlay left: $leaves", 2 to 1, source.taken to source.closed)
            if (!leaves) leave()
            settings.destroy()
        }
    }

    private fun buttons(view: View): List<Button> = when (view) {
        is Button -> listOf(view)
        is ViewGroup -> (0 until view.childCount).flatMap { buttons(view.getChildAt(it)) }
        else -> emptyList()
    }

    // The window has closed while `screencap` was still at work: its view is gone.
    @Test fun aPictureThatComesAfterTheWindowClosedIsNotShown() {
        // Made beforehand: the closing interrupts the worker's thread, and an interrupted one cannot load the graphics.
        val late = png()
        lateinit var camera: GeelyHudCamera
        camera = camera(Fake { camera.stop(); late })
        camera.start()
        idle()
        assertTrue(shown.isEmpty() && logged.isEmpty())
    }

    // Only the driver's own button may bring up the car's question, never a window that is open while driving.
    @Test fun theGlassIsReadWithoutAskingTheCar() {
        val source = java.io.File("src/main/java/com/shilapi/xcertplay/GeelyHudCamera.kt").readText()
        assertEquals(listOf("mayAsk = false"), Regex("mayAsk = \\w+").findAll(source).map { it.value }.toList())
        assertTrue("screencap -d \${GeelyClusterMap.DISPLAY_ID} -p" in source)
        assertEquals(2, GeelyClusterMap.DISPLAY_ID)
    }

    // Only what is open on the glass is DiPlay's there: a readout that is not would hide another app's words.
    @Test fun aReadoutThatIsNotOpenIsNotTakenOutOfThePicture() {
        val lines = listOf(HudInfoLine("5°", HudInfoSeverity.NORMAL))
        fun info(): HudRect? {
            shown.clear()
            val camera = GeelyHudCamera(context, Fake { png() }, worker = InlineExecutorService()) { shown += it }
            camera.start()
            idle()
            camera.stop()
            return shown.single()!!.scene.also { assertNull(it.map); assertEquals(it.info != null, it.lines == lines) }.info
        }
        assertNull(info())
        val view = ReflectionHelpers.callConstructor(Class.forName("${GeelyHudInfo::class.java.name}\$HudInfoView"),
            ReflectionHelpers.ClassParameter(Context::class.java, context), ReflectionHelpers.ClassParameter(List::class.java, lines))
        ReflectionHelpers.setField(GeelyHudInfo, "view", view)
        try { assertEquals(GeelyHudInfo.DEFAULT, info()) } finally { ReflectionHelpers.setField(GeelyHudInfo, "view", null) }
    }

    @Test fun aPictureThatWasTakenWhileSomethingMovedIsNotShown() {
        val source = Fake {
            scene = scene.copy(map = HudRect(100 + shown.size, 762, 192, 96))
            png()
        }
        val camera = camera(source)
        camera.start()
        idle()
        assertTrue(shown.isEmpty())
        assertFalse("the next one is still to come", camera.tried)
        source.next = { png() }
        rest()
        assertEquals(scene, shown.single()!!.scene)
        assertTrue(camera.tried)
        assertEquals("$logged", 1, logged.size)
        camera.stop()
    }

    @Test fun withoutAFirstPictureItGivesUpAndSaysWhy() {
        for ((answer, reason) in listOf<Pair<ByteArray?, String>>(null to "ADB NOT_APPROVED",
            "Unable to get handle for display 2\n".toByteArray() to "not one of the glass: Unable to get handle for display 2",
            ByteArray(3) to "not one of the glass: 3 bytes", png(height = 720) to "not one of the glass: 1920x720")) {
            shown.clear()
            logged.clear()
            val source = Fake { answer }
            camera(source).start()
            idle()
            rest()
            assertEquals(listOf(null), shown)
            assertEquals(listOf("HUD window picture: $reason"), logged)
            assertEquals(1 to 1, source.taken to source.closed)
        }
        val source = Fake { error("no key") }
        camera(source).start()
        idle()
        assertEquals(1, source.closed)
    }

    @Test fun aRefusalIsToldFromAPictureThatFailed() {
        for (refuses in listOf(true, false)) {
            val camera = camera(Fake { null }.apply { refused = refuses })
            assertFalse("not asked yet", camera.tried || camera.refused)
            camera.start()
            idle()
            assertTrue(camera.tried)
            assertEquals(refuses, camera.refused)
        }
        // The head unit's own ADB, which tests do not reach.
        val camera = GeelyHudCamera(context, scene = { scene }, worker = InlineExecutorService()) { shown += it }
        camera.start()
        idle()
        assertTrue(camera.refused)
        assertEquals("HUD window picture: ADB UNREACHABLE", logged.last())
    }

    // Left open for a drive, the window would take a picture every two seconds for hours.
    @Test fun picturesComeSeldomOnceNothingMoves() {
        val png = png()
        val source = Fake { png }
        val camera = camera(source)
        camera.start()
        idle()
        repeat(GeelyHudCamera.BUSY_RESTS) { rest() }
        val busy = source.taken
        assertEquals(GeelyHudCamera.BUSY_RESTS + 1, busy)
        repeat(3 * GeelyHudCamera.IDLE_RESTS) { rest() }
        assertEquals(busy + 3, source.taken)
        rest() // ends with a picture anyway, the next nine do not
        for (kilometre in 1..2) {
            scene = scene.copy(lines = listOf(HudInfoLine("${85 - kilometre} км", HudInfoSeverity.WARNING)))
            rest()
            assertEquals("the range that falls on the way is on a picture at once", scene, shown.last()!!.scene)
            repeat(GeelyHudCamera.IDLE_RESTS - 1) { rest() }
            assertEquals("and brings only that one", busy + 4 + 2 * kilometre, source.taken)
        }
        for (move in listOf<() -> HudShot.Scene>({ scene.copy(info = HudRect(352, 780, 260, 78)) }, { scene.copy(zoom = 150) })) {
            repeat(GeelyHudCamera.BUSY_RESTS + GeelyHudCamera.IDLE_RESTS) { rest() }
            val seldom = source.taken
            scene = move()
            repeat(5) { rest() }
            assertTrue("the finger brings them back: ${source.taken - seldom}", source.taken - seldom >= 5)
        }
        camera.stop()
    }

    // Whether the old words or the new ones are on it, nobody knows: it is not shown, and the next one does not wait its turn.
    @Test fun newWordsDuringAPictureBringAnotherOneAtOnce() {
        val png = png()
        val source = Fake { png }
        val camera = camera(source)
        fun range(kilometres: Int) { scene = scene.copy(lines = listOf(HudInfoLine("$kilometres км", HudInfoSeverity.WARNING))) }
        range(86)
        camera.start()
        idle()
        repeat(GeelyHudCamera.BUSY_RESTS + 1) { rest() }
        val before = shown.last()
        range(85)
        source.next = { range(84); png }
        rest()
        assertTrue(shown.last() === before)
        source.next = { png }
        rest()
        assertEquals(scene, shown.last()!!.scene)
        camera.stop()
    }

    @Test fun aLostPictureDoesNotWaitItsTurnButALinkThatIsGoneDoes() {
        val png = png()
        val source = Fake { png }
        val camera = camera(source)
        camera.start()
        idle()
        repeat(GeelyHudCamera.BUSY_RESTS + 1) { rest() }
        fun lose() {
            source.next = { null }
            repeat(GeelyHudCamera.IDLE_RESTS) { if (shown.last() != null) rest() }
            assertNull(shown.last())
        }
        lose()
        source.next = { png }
        rest()
        assertEquals(scene, shown.last()?.scene)
        lose()
        val gone = source.taken
        rest()
        assertEquals("once more at once", gone + 1, source.taken)
        repeat(3 * GeelyHudCamera.IDLE_RESTS) { rest() }
        assertEquals("then seldom, as before", gone + 4, source.taken)
        camera.stop()
    }

    @Test fun aLinkThatBreaksLaterComesBack() {
        val source = Fake { png() }
        val camera = camera(source)
        camera.start()
        idle()
        source.next = { null }
        rest()
        assertNull("an old picture does not stand for the glass", shown.last())
        source.next = { png() }
        rest()
        assertEquals(listOf(true, false, true), shown.map { it != null })
        camera.stop()
    }
}
