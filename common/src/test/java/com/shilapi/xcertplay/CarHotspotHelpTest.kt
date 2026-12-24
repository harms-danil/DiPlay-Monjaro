package com.shilapi.xcertplay

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.network.CarHotspotSettings
import com.shilapi.xcertplay.network.WirelessStartupFailure
import com.shilapi.xcertplay.orchestration.CarPlayStatus
import com.shilapi.xcertplay.orchestration.ConnectionFailureCause
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode
import com.shilapi.xcertplay.setup.SetupGuide
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter.from

/** Where the car hotspot is off, DiPlay leads to its settings and offers to turn it on by itself. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "en-w1000dp-h700dp-land",
    shadows = [CarHotspotOffConnectTest.HotspotState::class, CarHotspotHelpTest.WriteAccess::class])
class CarHotspotHelpTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val opened = mutableListOf<DiPlayActivity>()
    private var host: CarPlayHostActivity? = null

    @Before fun setUp() {
        clear()
        AirPlayPersistence.saveWirelessHotspotMode(context, WirelessHotspotMode.MANUAL)
        saveDetails()
    }

    @After fun tearDown() {
        opened.forEach { runCatching { it.finish() } }
        host?.let { ReflectionHelpers.getField<Handler>(it, "mainHandler").removeCallbacksAndMessages(null) }
        CarPlayBackgroundSession.clear()
        AppAppearanceRuntime.resetForTest()
        clear()
    }

    private fun clear() {
        CarHotspotOffConnectTest.HotspotState.on = false
        WriteAccess.allowed = false
        for (name in listOf("diplay", "xcertplay_airplay", "diplay_car_hotspot")) {
            context.getSharedPreferences(name, 0).edit().clear().commit()
        }
    }

    private fun saveDetails() {
        AirPlayPersistence.saveManualHotspotSsid(context, "Car 5G")
        AirPlayPersistence.saveManualHotspotPassphrase(context, "12345678")
    }

    private fun choosePhone() = DiPlayPreferences.savePhone(context, "02:00:00:00:00:01", "iPhone")

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) yieldAll(descendants(view.getChildAt(index)))
    }

    private fun texts(root: View) = descendants(root).filterIsInstance<TextView>().map { it.text.toString() }.toList()

    private fun press(root: View, text: Int) =
        descendants(root).filterIsInstance<TextView>().single { it.text.toString() == context.getString(text) }.performClick()

    private fun screen(page: String, step: Int? = null) = Robolectric.buildActivity(DiPlayActivity::class.java,
        Intent(context, DiPlayActivity::class.java).putExtra("page", page)).setup().also { controller ->
        val it = controller.get()
        opened += it
        ReflectionHelpers.setField(it, "setupError", null)
        if (step != null) {
            ReflectionHelpers.setField(it, "setupStep", step)
            ReflectionHelpers.callInstanceMethod<Unit>(it, "render")
        }
        drainStarted()
    }

    private fun drainStarted() { while (shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity != null) Unit }
    private fun started(): String? = shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity?.action

    // The "Car hotspot is off" dialog.

    private fun DiPlayActivity.connect() {
        // The read of the car's details at launch: a connection asked for meanwhile waits for it on another thread.
        val deadline = System.nanoTime() + 20_000_000_000L
        while (CarHotspotRootSync.reading && System.nanoTime() < deadline) Thread.sleep(10)
        ReflectionHelpers.callInstanceMethod<Unit>(this, "connect", from(Boolean::class.java, true))
    }
    private fun offDialog() = ShadowAlertDialog.getLatestAlertDialog()

    @Test fun theOffDialogTurnsOnTheAutomaticStartAndGoesOnOnceAccessIsAllowed() {
        val controller = screen("home")
        val home = controller.get()
        home.connect()
        val dialog = offDialog()
        val message = shadowOf(dialog).message.toString()
        assertTrue(message, home.getString(R.string.car_hotspot_not_the_iphone) in message)
        assertTrue(message, home.getString(R.string.msg_car_hotspot_already_on) in message)

        press(dialog.window!!.decorView, R.string.hotspot_auto_offer)
        idle()
        assertTrue(CarHotspotSettings.enabled(context))
        assertFalse(dialog.isShowing)
        assertEquals(Settings.ACTION_MANAGE_WRITE_SETTINGS, started())

        controller.pause()
        WriteAccess.allowed = true
        val startsBefore = CarPlayBackgroundSession.connectionStarts
        ReflectionHelpers.setField(home, "startupHotspotCancelled", false)
        choosePhone()
        controller.resume()
        idle()
        assertEquals(startsBefore + 1, CarPlayBackgroundSession.connectionStarts)
        assertFalse(ReflectionHelpers.getField(home, "connectAfterHotspotAccess"))
    }

    @Test fun withoutTheAccessNothingConnectsAndTheDialogAsksForIt() {
        val controller = screen("home")
        controller.get().connect()
        press(offDialog().window!!.decorView, R.string.hotspot_auto_offer)
        idle()
        val startsBefore = CarPlayBackgroundSession.connectionStarts
        controller.pause().resume()
        idle()
        assertEquals(startsBefore, CarPlayBackgroundSession.connectionStarts)
        controller.get().connect()
        assertTrue(context.getString(R.string.settings_write_settings_allow) in texts(offDialog().window!!.decorView))
    }

    // Android 11 and later let no app start the hotspot.
    @Test @Config(sdk = [30]) fun theOffDialogOffersNoAutomaticStartWhereAndroidForbidsIt() {
        assertNull(CarHotspotHelp.offer(context))
        assertFalse(CarHotspotHelp.ready(context))
        screen("home").get().connect()
        assertFalse(context.getString(R.string.hotspot_auto_offer) in texts(offDialog().window!!.decorView))
        assertTrue(offDialog().getButton(AlertDialog.BUTTON_POSITIVE).isShown)
    }

    // The setup guide.

    @Test fun theGuideOffersTheAutomaticStartForTheCarHotspotOnly() {
        val shown = texts(screen("setup", SetupGuide.STEP_CONNECTION).get().window.decorView)
        assertTrue(shown.toString(), context.getString(R.string.auto_car_hotspot_title) in shown)
        assertTrue(shown.toString(), context.getString(R.string.car_hotspot_not_the_iphone) in shown)
        assertFalse(shown.toString(), context.getString(R.string.settings_write_settings_allow) in shown)

        CarHotspotSettings.setEnabled(context, true)
        assertTrue(context.getString(R.string.settings_write_settings_allow) in
            texts(screen("setup", SetupGuide.STEP_CONNECTION).get().window.decorView))

        AirPlayPersistence.saveWirelessHotspotMode(context, WirelessHotspotMode.WIFI_P2P)
        assertFalse(context.getString(R.string.auto_car_hotspot_title) in
            texts(screen("setup", SetupGuide.STEP_CONNECTION).get().window.decorView))
    }

    private fun lastStep() = texts(screen("setup", SetupGuide.STEP_DONE).get().window.decorView)

    @Test fun theLastStepNamesWhatIsLeft() {
        AirPlayPersistence.saveManualHotspotSsid(context, "")
        val shown = lastStep()
        for (text in listOf(R.string.setup_left_title, R.string.setup_left_hotspot_details, R.string.open_car_hotspot_settings,
            R.string.hotspot_auto_offer, R.string.setup_iphone_none)) {
            assertTrue("${context.getString(text)} in $shown", context.getString(text) in shown)
        }
        assertFalse(shown.toString(), context.getString(R.string.setup_done_title) in shown)
    }

    @Test fun theLastStepIsReadyOnceNothingIsLeft() {
        choosePhone()
        CarHotspotOffConnectTest.HotspotState.on = true
        assertTrue(context.getString(R.string.setup_done_title) in lastStep())
        // Off, but DiPlay turns it on before the connection.
        CarHotspotOffConnectTest.HotspotState.on = false
        assertFalse(context.getString(R.string.setup_done_title) in lastStep())
        CarHotspotSettings.setEnabled(context, true)
        WriteAccess.allowed = true
        assertTrue(context.getString(R.string.setup_done_title) in lastStep())
    }

    @Test fun aUsbDriverMissesNothing() {
        AirPlayPersistence.saveWirelessEnabled(context, false)
        assertTrue(context.getString(R.string.setup_done_title) in lastStep())
    }

    // The connection screen that stopped.

    private val hotspotOff = CarPlayStatus.Failed("The car hotspot is off. Turn it on in the car settings and connect again.",
        startupFailure = WirelessStartupFailure.HOTSPOT_CONFIGURATION, knownCause = ConnectionFailureCause.CAR_HOTSPOT_OFF)

    private fun host() = Robolectric.buildActivity(CarPlayHostActivity::class.java).get().also {
        host = it
        it.setTheme(android.R.style.Theme_Material_NoActionBar)
        CarPlayBackgroundSession.clear()
        ReflectionHelpers.setField(CarPlayBackgroundSession, "owner", it)
        ReflectionHelpers.setField(it, "hotspotActions", View(it).apply { visibility = View.GONE })
        ReflectionHelpers.setField(it, "hotspotAutoButton", TextView(it))
        ReflectionHelpers.setField(it, "wirelessEnabled", true)
        ReflectionHelpers.setField(it, "wirelessHotspotMode", WirelessHotspotMode.MANUAL)
        drainStarted()
    }

    private fun CarPlayHostActivity.report(status: CarPlayStatus) = ReflectionHelpers.callInstanceMethod<(CarPlayStatus) -> Unit>(
        this, "createStatusReporter", from(Int::class.javaPrimitiveType, 0))(status)
    private fun CarPlayHostActivity.actions() = ReflectionHelpers.getField<View>(this, "hotspotActions").visibility
    private fun CarPlayHostActivity.auto() = ReflectionHelpers.getField<TextView>(this, "hotspotAutoButton")
    private fun CarPlayHostActivity.run(name: String) = ReflectionHelpers.callInstanceMethod<Unit>(this, name)
    private fun CarPlayHostActivity.stopped() = ReflectionHelpers.getField<Boolean>(this, "startupRetryStopped")

    @Test fun aHotspotThatIsOffShowsItsActionsAndALaterFailureKeepsThem() {
        val host = host()
        host.report(hotspotOff)
        assertEquals(View.VISIBLE, host.actions())
        assertEquals(context.getString(R.string.hotspot_auto_offer), host.auto().text.toString())
        host.report(CarPlayStatus.Failed("Bluetooth socket closed"))
        assertEquals(View.VISIBLE, host.actions())
    }

    @Test fun anotherFailureShowsNoHotspotActions() {
        val host = host()
        host.report(CarPlayStatus.Failed("timeout", startupFailure = WirelessStartupFailure.FIRST_TCP_TIMEOUT))
        assertEquals(View.GONE, host.actions())
        host.report(CarPlayStatus.Failed("Not paired", knownCause = ConnectionFailureCause.CHOSEN_IPHONE_NOT_PAIRED))
        assertEquals(View.GONE, host.actions())
    }

    @Test fun theMissingAccessIsOfferedWhereItStoppedTheHotspot() {
        CarHotspotSettings.setEnabled(context, true)
        val host = host()
        host.report(CarPlayStatus.Failed("Permission missing", startupFailure = WirelessStartupFailure.HOTSPOT_CONFIGURATION))
        assertEquals(View.VISIBLE, host.actions())
        assertEquals(context.getString(R.string.settings_write_settings_allow), host.auto().text.toString())
    }

    @Test fun theAutomaticStartRetriesOnlyAfterTheAccessIsAllowed() {
        val host = host()
        host.report(hotspotOff)
        host.run("acceptHotspotOffer")
        assertTrue(CarHotspotSettings.enabled(context))
        assertEquals(Settings.ACTION_MANAGE_WRITE_SETTINGS, started())
        assertTrue(host.stopped())
        assertEquals(context.getString(R.string.settings_write_settings_allow), host.auto().text.toString())

        host.run("returnedFromHotspotScreen")
        assertTrue("without the access nothing retries", host.stopped())

        host.run("acceptHotspotOffer")
        WriteAccess.allowed = true
        host.run("returnedFromHotspotScreen")
        assertFalse(host.stopped())
    }

    @Test fun comingBackWithTheHotspotOnRetriesAndAnOrdinaryReturnDoesNot() {
        val host = host()
        host.report(hotspotOff)
        CarHotspotOffConnectTest.HotspotState.on = true
        host.run("returnedFromHotspotScreen")
        assertTrue("the driver did not leave from here", host.stopped())
        ReflectionHelpers.callInstanceMethod<Unit>(host, "leaveForHotspotScreen", from(Boolean::class.javaPrimitiveType, true))
        host.run("returnedFromHotspotScreen")
        assertFalse(host.stopped())
    }

    @Test fun aHotspotStillComingUpRetriesOnceItIsOn() {
        val host = host()
        host.report(hotspotOff)
        ReflectionHelpers.callInstanceMethod<Unit>(host, "leaveForHotspotScreen", from(Boolean::class.javaPrimitiveType, true))
        host.run("returnedFromHotspotScreen")
        shadowOf(Looper.getMainLooper()).idleFor(3, TimeUnit.SECONDS)
        assertTrue(host.stopped())
        CarHotspotOffConnectTest.HotspotState.on = true
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS)
        assertFalse(host.stopped())
    }

    @Test fun theWatchEndsAndTheMenuStopsIt() {
        for (menu in listOf(false, true)) {
            CarHotspotOffConnectTest.HotspotState.on = false
            val host = host()
            host.report(hotspotOff)
            ReflectionHelpers.callInstanceMethod<Unit>(host, "leaveForHotspotScreen", from(Boolean::class.javaPrimitiveType, true))
            host.run("returnedFromHotspotScreen")
            if (menu) ReflectionHelpers.setField(host, "menuOpen", true)
            else shadowOf(Looper.getMainLooper()).idleFor(20, TimeUnit.SECONDS)
            CarHotspotOffConnectTest.HotspotState.on = true
            shadowOf(Looper.getMainLooper()).idleFor(5, TimeUnit.SECONDS)
            assertTrue("menu=$menu", host.stopped())
        }
    }

    // The automatic start is on and allowed, and the hotspot still reads off.
    @Test fun aFailedAutomaticStartKeepsTheSettingsAndOffersAlreadyOn() {
        CarHotspotSettings.setEnabled(context, true)
        WriteAccess.allowed = true
        for (failure in listOf(
            CarPlayStatus.Failed("unsupported", startupFailure = WirelessStartupFailure.HOTSPOT_CONFIGURATION),
            CarPlayStatus.Failed("timeout", startupFailure = WirelessStartupFailure.HOTSPOT_NOT_READY,
                knownCause = ConnectionFailureCause.CAR_HOTSPOT_START_TIMED_OUT),
        )) {
            CarHotspotSettings.setOffReportIgnored(context, false)
            val host = host()
            host.report(failure)
            assertEquals(View.VISIBLE, host.actions())
            assertEquals(context.getString(R.string.hotspot_already_on_offer), host.auto().text.toString())
            host.run("acceptHotspotOffer")
            assertTrue(CarHotspotSettings.offReportIgnored(context))
            assertFalse(host.stopped())
        }
    }

    @Test fun afterAFailedAutomaticStartOnlyTheHotspotItselfRetries() {
        CarHotspotSettings.setEnabled(context, true)
        WriteAccess.allowed = true
        val host = host()
        host.report(CarPlayStatus.Failed("unsupported", startupFailure = WirelessStartupFailure.HOTSPOT_CONFIGURATION))
        ReflectionHelpers.callInstanceMethod<Unit>(host, "leaveForHotspotScreen", from(Boolean::class.javaPrimitiveType, true))
        host.run("returnedFromHotspotScreen")
        shadowOf(Looper.getMainLooper()).idleFor(3, TimeUnit.SECONDS)
        assertTrue(host.stopped())
        CarHotspotOffConnectTest.HotspotState.on = true
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS)
        assertFalse(host.stopped())
    }

    // The hotspot came on after the button was drawn, without the driver leaving this screen.
    @Test @Config(sdk = [30]) fun alreadyOnNeverTurnsOnAnAutomaticStartAndroidForbids() {
        val host = host()
        host.report(hotspotOff)
        assertEquals(context.getString(R.string.hotspot_already_on_offer), host.auto().text.toString())
        CarHotspotOffConnectTest.HotspotState.on = true
        host.run("acceptHotspotOffer")
        assertFalse(host.stopped())
        assertFalse(CarHotspotSettings.enabled(context))
        assertFalse(CarHotspotSettings.offReportIgnored(context))
        assertNull(started())
    }

    @Test fun turningTheAutomaticStartOnTakesBackAlreadyOn() {
        CarHotspotSettings.setOffReportIgnored(context, true)
        CarHotspotHelp.accept(context)
        assertFalse(CarHotspotSettings.offReportIgnored(context))
    }

    // Offer taken, access refused, then "Connect" in the dialog: it goes on as before the offer.
    @Test fun connectStillWorksAfterTheAccessWasRefused() {
        val controller = screen("home")
        choosePhone()
        controller.get().connect()
        press(offDialog().window!!.decorView, R.string.hotspot_auto_offer)
        idle()
        controller.pause().resume()
        idle()
        controller.get().connect()
        val startsBefore = CarPlayBackgroundSession.connectionStarts
        offDialog().getButton(AlertDialog.BUTTON_NEUTRAL).performClick()
        idle()
        assertTrue(CarHotspotSettings.offReportIgnored(context))
        assertEquals(startsBefore + 1, CarPlayBackgroundSession.connectionStarts)
    }

    @Test fun theLastStepFollowsAHotspotThatComesUp() {
        choosePhone()
        val screen = screen("setup", SetupGuide.STEP_DONE).get()
        assertFalse(context.getString(R.string.setup_done_title) in texts(screen.window.decorView))
        CarHotspotOffConnectTest.HotspotState.on = true
        shadowOf(Looper.getMainLooper()).idleFor(2, TimeUnit.SECONDS)
        assertTrue(context.getString(R.string.setup_done_title) in texts(screen.window.decorView))
    }

    /** Android's "Modify system settings" access. */
    @Implements(Settings.System::class)
    class WriteAccess {
        companion object {
            @Volatile var allowed = false
            @JvmStatic @Implementation fun canWrite(context: Context): Boolean = allowed
        }
    }
}
