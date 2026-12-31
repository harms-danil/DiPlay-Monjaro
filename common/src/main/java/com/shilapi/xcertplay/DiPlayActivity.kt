// SPDX-License-Identifier: AGPL-3.0-only
// UI copy and visual language adapted from DiAuto. See docs/THIRD_PARTY_NOTICES.md.
package com.shilapi.xcertplay

import android.net.ConnectivityManager
import java.net.URL
import java.net.URLConnection
import android.Manifest
import android.app.AlertDialog
import android.app.Dialog
import android.app.TimePickerDialog
import android.view.Window
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.ComponentName
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.media.AudioFormat
import android.media.AudioTrack
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.core.widget.doAfterTextChanged
import androidx.core.view.doOnLayout
import androidx.core.view.doOnNextLayout
import androidx.core.view.WindowCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.shilapi.xcertplay.adb.AdbKeys
import com.shilapi.xcertplay.adb.LocalAdb
import com.shilapi.xcertplay.airplay.AirPlayDisplaySettings
import com.shilapi.xcertplay.airplay.CarPlayClusterDisplay
import com.shilapi.xcertplay.airplay.CarPlayDisplayScale
import com.shilapi.xcertplay.airplay.ClusterTurnCardOverlay
import com.shilapi.xcertplay.backup.SettingsBackupCodec
import com.shilapi.xcertplay.backup.SettingsBackupEndpoint
import com.shilapi.xcertplay.backup.SettingsBackupServer
import com.shilapi.xcertplay.backup.SettingsQrCode
import com.shilapi.xcertplay.compat.closeCompat
import com.shilapi.xcertplay.hud.NavigationOutputs
import com.shilapi.xcertplay.hud.CarOutputSettings
import com.shilapi.xcertplay.telecom.PhoneAudioRoute
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.network.CarHotspotConfigRead
import com.shilapi.xcertplay.network.CarHotspotConfigWrite
import com.shilapi.xcertplay.network.CarHotspotRootRead
import com.shilapi.xcertplay.network.CarHotspotSavedCredentials
import com.shilapi.xcertplay.network.CarHotspotSettings
import com.shilapi.xcertplay.network.CarHotspotTethering
import com.shilapi.xcertplay.network.CarPlayBonjour
import com.shilapi.xcertplay.network.HotspotCredentials
import com.shilapi.xcertplay.network.WifiP2pChannels
import com.shilapi.xcertplay.orchestration.ManualHotspotProvisioning
import com.shilapi.xcertplay.orchestration.ManualHotspotSecurity
import com.shilapi.xcertplay.orchestration.ManualHotspotValidation
import com.shilapi.xcertplay.orchestration.MfiTarget
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode
import com.shilapi.xcertplay.settings.SettingsTheme
import com.shilapi.xcertplay.settings.SettingsWidgets
import com.shilapi.xcertplay.network.WifiSingleChannel.State as WifiSingleChannelState
import com.shilapi.xcertplay.setup.CarMake
import com.shilapi.xcertplay.setup.SetupGuide
import com.shilapi.xcertplay.update.BackgroundUpdateScheduler
import com.shilapi.xcertplay.update.Changelog
import com.shilapi.xcertplay.update.UpdateApkExport
import com.shilapi.xcertplay.update.UpdateAvailability
import com.shilapi.xcertplay.update.UpdateChecksums
import com.shilapi.xcertplay.update.UpdateDownloader
import com.shilapi.xcertplay.update.UpdateHttpException
import com.shilapi.xcertplay.update.UpdateProblem
import com.shilapi.xcertplay.update.PreviousApk
import com.shilapi.xcertplay.update.UpdateRelease
import com.shilapi.xcertplay.update.GeelyUpdates
import com.shilapi.xcertplay.update.InternetNetworkSelector
import com.shilapi.xcertplay.update.UpdateReleaseLookup
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

internal enum class SettingsCategory {
    OVERVIEW, CONNECTION, DISPLAY, AUDIO, NAVIGATION, VEHICLE, LANGUAGE, DIAGNOSTICS, EXPERIMENTS, ABOUT,
}

/** A settings card. Every entry needs one category in [SettingsInformationArchitecture]; see AGENTS.md. */
internal enum class SettingsSection {
    CARPLAY_CONTROLS,
    WHEEL_KEYS,
    CONNECTION_SETUP,
    DIAGNOSTICS,
    AUTOMATIC_CONNECTION,
    WIRELESS_CONNECTION,
    USB_CONNECTION,
    SYSTEM_HOTSPOT,
    HEAD_UNIT_ADB,
    DISPLAY_AND_PERFORMANCE,
    MFI_CERTIFICATE,
    CAR_BUTTON,
    CAR_BLUETOOTH,
    AUDIO_ROUTING,
    LOCATION,
    DASHBOARD_MAP,
    HUD_INFO,
    LAUNCHER_BUBBLE,
    DISPLAY_CHECK,
    PERMISSIONS_AND_HELP,
    CONNECTION_REPAIR,
    LANGUAGE,
    EXPERIMENTS_CONNECTION,
    EXPERIMENTS_AUDIO,
    EXPERIMENTS_WHEEL,
}

internal object SettingsInformationArchitecture {
    val sectionsByCategory: Map<SettingsCategory, Set<SettingsSection>> = mapOf(
        SettingsCategory.OVERVIEW to emptySet(),
        SettingsCategory.LANGUAGE to setOf(SettingsSection.LANGUAGE),
        SettingsCategory.ABOUT to emptySet(),
        SettingsCategory.CONNECTION to setOf(
            SettingsSection.CONNECTION_SETUP,
            SettingsSection.AUTOMATIC_CONNECTION,
            SettingsSection.WIRELESS_CONNECTION,
            SettingsSection.CAR_BLUETOOTH,
            SettingsSection.USB_CONNECTION,
            SettingsSection.MFI_CERTIFICATE,
            SettingsSection.SYSTEM_HOTSPOT,
            SettingsSection.HEAD_UNIT_ADB,
            SettingsSection.CONNECTION_REPAIR,
            SettingsSection.PERMISSIONS_AND_HELP,
        ),
        SettingsCategory.DISPLAY to setOf(
            SettingsSection.DISPLAY_AND_PERFORMANCE,
            SettingsSection.LAUNCHER_BUBBLE,
            SettingsSection.DISPLAY_CHECK,
        ),
        SettingsCategory.AUDIO to setOf(SettingsSection.AUDIO_ROUTING),
        SettingsCategory.NAVIGATION to setOf(SettingsSection.LOCATION, SettingsSection.DASHBOARD_MAP,
            SettingsSection.HUD_INFO),
        SettingsCategory.VEHICLE to setOf(
            SettingsSection.CARPLAY_CONTROLS,
            SettingsSection.WHEEL_KEYS,
            SettingsSection.CAR_BUTTON,
        ),
        SettingsCategory.DIAGNOSTICS to setOf(SettingsSection.DIAGNOSTICS),
        SettingsCategory.EXPERIMENTS to setOf(
            SettingsSection.EXPERIMENTS_CONNECTION,
            SettingsSection.EXPERIMENTS_AUDIO,
            SettingsSection.EXPERIMENTS_WHEEL,
        ),
    )

    /** The Experiments page's card for each group. */
    val experimentSections: Map<ExperimentGroup, SettingsSection> = mapOf(
        ExperimentGroup.CONNECTION to SettingsSection.EXPERIMENTS_CONNECTION,
        ExperimentGroup.AUDIO to SettingsSection.EXPERIMENTS_AUDIO,
        ExperimentGroup.WHEEL to SettingsSection.EXPERIMENTS_WHEEL,
    )

    /** Cards that only work in another make's car. [CarMake.OTHER] keeps every card. */
    fun hiddenFor(make: CarMake): Set<SettingsSection> = when (make) {
        CarMake.GEELY -> emptySet()
        CarMake.OTHER -> emptySet()
    }

    /** Experiments that only work in another make's car, by [ExperimentKeys] name. [CarMake.OTHER] keeps every one. */
    fun hiddenExperiments(make: CarMake): Set<String> = when (make) {
        CarMake.GEELY -> emptySet()
        CarMake.OTHER -> emptySet()
    }
}

/** DiAuto's visual language, with a connection flow for an independent CarPlay receiver. */
class DiPlayActivity : ComponentActivity(), AppAppearanceOwner, SystemBarsOwner {
    private val handler = Handler(Looper.getMainLooper())
    private var appNight = true
    override val currentAppNight: Boolean get() = appNight
    private var palette = DiPlayPalette.DARK
    private var appearanceObserverRemoval: (() -> Unit)? = null
    private var appearanceUpdatesResumed = false
    private var appearanceRenderPending = false
    private var appearanceButtonFocusPending = false
    private var windowLearning: WindowKeyLearning? = null
    private val windowLearningPresses = WheelKeyPresses()
    private val endWindowLearning = Runnable { cancelKeyLearning() }
    private var page = "home"
    private var settingsCategory = SettingsCategory.OVERVIEW
    private var connectionSettingsReturnCategory: SettingsCategory? = null
    private var setupStep = SetupGuide.STEP_CONNECTION
    private var setupFromSettings = false
    private var settingsSectionFilter: Set<SettingsSection>? = null
    private var clusterSafeAreaDialog: Dialog? = null
    private var hudWindowDialog: Dialog? = null
    private var clusterContentRequestVersion = 0L
    private var pendingCarHotspotSetup = false
    private var setupError: String? = null
    private var status: TextView? = null
    private var homeCardTitle: TextView? = null
    private var homeConnectionHint: TextView? = null
    private var homeLastProblem: TextView? = null
    private var connectButton: Button? = null
    private var disconnectButton: Button? = null
    private var lastRunning: Boolean? = null
    private var pendingWireless = false
    private var bluetoothSettingsVisited = false
    private var initialLaunch = true
    private var notificationTransport = true
    private var exportInProgress = false
    private var usbPermissionOperation: UsbPermissionSetup.Operation? = null
    private var usbPermissionDialog: AlertDialog? = null
    internal var usbPermissionOperationFactory: (Context) -> UsbPermissionSetup.Operation = {
        UsbPermissionSetup.Operation(it.applicationContext)
    }
    private var navigationStreamType = 14
    private var testToneTrack: AudioTrack? = null
    private var toneStop: Runnable? = null
    private var exportButton: Button? = null
    private var wholeLogButton: Button? = null
    private var detailedLogSummary: TextView? = null
    /** Android 9 asks for storage first; then the export that asked goes on. */
    private var pendingWholeLogExport = false
    /** What the document picker opened by [chooseReportDestination] saves: the report, or the whole log. */
    private var pickedWholeLogExport = false
    private var rootScroll: ScrollView? = null
    private var settingsRailScroll: ScrollView? = null
    private var reconnectBar: View? = null
    private var readinessCard: LinearLayout? = null
    private var searchIndexSink: MutableList<String>? = null
    private var settingsSearchBox: EditText? = null
    private var settingsSearchPopup: PopupWindow? = null
    private var settingsSearchIndex: List<SettingsSearchResult>? = null
    private var settingsSearchQuery = ""
    private var settingsSearchExpanded = false
    private var settingsSearchIndexing = false
    private var settingsSearchRestoreFocus = false
    private var renderedReadiness: SettingsReadiness? = null
    private var renderedPage: String? = null
    private var renderedSettingsCategory: SettingsCategory? = null
    private var pendingScrollY: Int? = null
    private var pendingRailScrollY: Int? = null
    private var pendingRailFocus = false
    private var availableUpdate: UpdateRelease? = null
    private var updateSavedPath: String? = null
    private var updateSavedUri: Uri? = null
    /** Runs the check of the public update copy; tests run it inline. */
    internal var updateInstallWorker: (Runnable) -> Unit = { Thread(it, "diplay-update-install").start() }
    /** The APK check and the start through adbd of the car build; tests record them. */
    internal var apkCheck: (Context, File, Boolean) -> GeelyUpdates.ApkProblem? = GeelyUpdates::apkProblem
    internal var quietInstall: (Context, File, Boolean) -> Boolean = GeelyUpdates::installQuietly
    /** Where a session starts [GeelyHudInfo]; elsewhere its switches would do nothing. Tests replace it. */
    internal var hudInfoAvailable: () -> Boolean = { GeelyClusterMap.available(this) }
    @Volatile private var updateStage = UpdateStage.IDLE
    @Volatile private var backupServer: SettingsBackupServer? = null
    @Volatile private var backupEndpoint: SettingsBackupEndpoint? = null
    /** The Settings category that opened the phone page, and the one to go back to. */
    private var backupOpenedFrom = SettingsCategory.ABOUT
    @Volatile private var backupSummary: String? = null
    @Volatile private var updateGeneration = 0
    @Volatile private var updateProgress: Int? = null
    private var updateRelease: UpdateRelease? = null
    /** The older release the driver chose from Previous versions; null in the update flow. */
    private var rollbackRelease: UpdateRelease? = null
    private var rollbackLoading = false
    /** The update row as it was before Previous versions opened; the list does not cost the driver a ready update. */
    private var rollbackListRestore: UpdateRowState? = null
    /** A quiet install started; a working one ends this process. */
    private var quietInstallRunning = false
    private var updateFile: File? = null
    private var updateMessage: String? = null
    /** The driver pressed "Download and install": the window and the bar show the progress, and the install follows. */
    private var updateFromWindow = false
    private var updateWindow: UpdateWindow? = null
    /** Tests replace it: whether CarPlay runs, so that a finished download does not restart it unasked. */
    internal var carPlayRunning: () -> Boolean = { CarPlayBackgroundSession.hasSession() }
    /** The downloaded file did not install: the window offers another try, About keeps its Install button. */
    private var updateInstallFailed = false
    /** The newest release and its verified APK; tests replace the internet. */
    internal var findUpdate: () -> UpdateRelease? = { latestRelease() }
    internal var fetchUpdate: (UpdateRelease, UpdateDownloader.Listener) -> File = { release, listener ->
        // The network is chosen again for each request: the car's Wi-Fi can come back as another network.
        UpdateDownloader(File(cacheDir, "update"), { url -> internetConnection()(url) }).fetch(release, listener)
    }
    private var carButtonCard: LinearLayout? = null
    private var headUnitAdbAccess: LocalAdb.Access? = null
    private var wifiSingleChannelCheck: com.shilapi.xcertplay.network.WifiSingleChannel.Check? = null
    /** The open "One Wi-Fi channel" dialog's content, rebuilt as a check or change finishes. */
    private var wifiSingleChannelDialogBody: LinearLayout? = null
    /** Shared by every DiPlay window: see [WifiSingleChannelDefault.busy]. */
    private val wifiSingleChannelBusy: Boolean get() = WifiSingleChannelDefault.busy.get()
    private var headUnitAdbChecking = false
    private var headUnitAdbAsking = false
    private var displayCheckRunning = false
    private var displayCheckResult: DisplayCheck.Result? = null
    private var displayNumbers: DisplayNumbers? = null
    private var displayNumbersShown: List<Int> = emptyList()
    /** Puts each extra display's number on it for a few seconds; returns the displays that got one. */
    internal var showDisplayNumbers: (DisplayCheck.Result) -> List<Int> = { result ->
        (displayNumbers ?: DisplayNumbers(this) {
            // The numbers are gone: the card stops saying they are up.
            displayNumbersShown = emptyList()
            if (!isFinishing && !isDestroyed && page == "settings") render()
        }.also { displayNumbers = it }).show(result)
    }
    /** `dumpsys display` over head-unit ADB, which is on. Never asks for approval. */
    internal var displayCheckDump: (Context) -> DisplayCheck.Dump = { context ->
        LocalAdb(AdbKeys.load(context)).use { adb ->
            when (adb.connect(mayAsk = false)) {
                LocalAdb.Access.READY -> adb.shell("dumpsys display")
                    ?.let { DisplayCheck.Dump(DisplayCheck.Adb.READ, it) }
                    ?: DisplayCheck.Dump(DisplayCheck.Adb.NO_OUTPUT)
                LocalAdb.Access.NOT_APPROVED -> DisplayCheck.Dump(DisplayCheck.Adb.NOT_APPROVED)
                LocalAdb.Access.UNREACHABLE -> DisplayCheck.Dump(DisplayCheck.Adb.UNREACHABLE)
                LocalAdb.Access.UNSUPPORTED -> DisplayCheck.Dump(DisplayCheck.Adb.UNSUPPORTED)
            }
        }
    }
    internal var hudCamera: (Context, (HudShot?) -> Unit) -> GeelyHudCamera = { context, show -> GeelyHudCamera(context, show = show) }
    internal var headUnitAdbProbe: (Context, Boolean) -> LocalAdb.Access = { context, mayAsk ->
        LocalAdb(AdbKeys.load(context)).use { it.connect(mayAsk) }
    }
    private var adbSwitchChangePending = false
    private var pausedForAdbSwitchChange = false
    private var updatingAdbSwitches = false
    private val adbSwitches = mutableMapOf<Int, Pair<Switch, () -> Boolean>>()
    private var hotspotStartupResult: CarHotspotTethering.Result? = null
    @Volatile private var startupHotspotCancelled = false
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        connect(notificationTransport)
    }
    private val tick = object : Runnable {
        override fun run() { refreshStatus(); refreshSetupLeft(); handler.postDelayed(this, 1000) }
    }
    private val appearancePoll = object : Runnable {
        override fun run() {
            checkForAppearanceChange()
            if (appearanceUpdatesResumed) handler.postDelayed(this, APPEARANCE_POLL_MILLIS)
        }
    }
    private val bluetoothPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) choosePhone() else permissionHelp(getString(R.string.nearby_devices), getString(R.string.allow_nearby_devices_so_diplay_can_connect_to_your_paired))
    }
    private val bluetoothAutoConnectPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            if (DiPlayPreferences.phoneAddress(this) == null) choosePhone()
        } else {
            DiPlayPreferences.saveConnectOnPhoneBluetooth(this, false)
            render()
            permissionHelp(getString(R.string.nearby_devices), getString(R.string.allow_nearby_devices_so_diplay_can_connect_to_your_paired))
        }
    }
    private val locationPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (hasPreciseLocation()) {
            applyLocationReporting(true)
        } else {
            render()
            permissionHelp(getString(R.string.location), getString(R.string.allow_precise_location_for_diplay_in_the_head_unit_s_app_p))
        }
    }
    // Where the head unit has no app-info screen DiPlay asks itself; what is still refused is then named.
    private val appPermissionsRequest = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        render()
        showAppPermissionsState()
    }
    private val iconPicker = registerForActivityResult(ActivityResultContracts.GetContent(), ::cropIcon)
    private val iconDocumentPicker = registerForActivityResult(ActivityResultContracts.OpenDocument(), ::cropIcon)
    private fun cropIcon(uri: Uri?) {
        if (uri != null) iconCrop.launch(Intent(this, ImageCropActivity::class.java).setData(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }
    private val iconCrop = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode != RESULT_OK) return@registerForActivityResult
        refreshCarButton()
        carButtonSaved()
    }
    private val export = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) exportDiagnostics(uri, wholeLog = pickedWholeLogExport)
    }
    // Android 9: storage access puts the report in the visible Downloads/DiPlay folder.
    // A denial still saves the report, only in DiPlay's own storage.
    private val reportStoragePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        exportDiagnostics(wholeLog = pendingWholeLogExport)
    }

    private var languagePreferenceAtCreate = AppLocale.SYSTEM

    private var interfaceOverride: Configuration? = null
    private var interfaceSystemDensityDpi = 0
    private var interfaceRecreateRequested = false

    private fun enforceInterfaceSize(): Boolean {
        val language = AppLocale.enforce(this)
        if (language) android.util.Log.i("DiPlayUi", "app language re-applied")
        val override = interfaceOverride ?: return language
        val found = resources.displayMetrics.densityDpi
        if (!InterfaceSize.enforce(resources, override)) return language
        android.util.Log.i("DiPlayUi", "interface size re-applied: $found -> ${override.densityDpi} dpi")
        return true
    }

    override fun attachBaseContext(newBase: Context) {
        val base = AppLocale.wrap(newBase)
        super.attachBaseContext(base)
        interfaceSystemDensityDpi = base.resources.configuration.densityDpi
        interfaceOverride = InterfaceSize.attach(this, base)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DetailedLog.init(this)
        // Back on the home page finishes this activity while the session runs on, so the icon lands here.
        if (savedInstanceState == null && isLauncherIntent(intent) && CarPlayBackgroundSession.hasSession()) {
            openProjection(); finish(); return
        }
        GeelyUpdates.attach(applicationContext)
        scheduleBackgroundUpdateChecks()
        applyWifiSingleChannelDefault()
        availableUpdate = UpdateAvailability.available(this, version())
        enforceInterfaceSize()
        refreshAppearance()
        rememberLaunchAppearance()
        languagePreferenceAtCreate = AppLocale.preference(this)
        com.shilapi.xcertplay.hud.NavigationOutputs.onAppOpened(applicationContext)
        // A previous run may have been killed while it held the cluster projection; hand it back
        // before showing anything, so the cluster is not left on DiPlay's last frame.
        GeelyClusterProjection.releaseStale(applicationContext)
        PhoneAudioRoute.attach(applicationContext)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        applyWindowAppearance()
        setupError = runCatching { DiPlayBootstrap.ensure(this, AirPlayPersistence.loadMfiTarget(this)) }.exceptionOrNull()?.let {
            android.util.Log.e("DiPlaySetup", "CarPlay authentication could not be loaded", it)
            getString(R.string.setup_error_auth)
        }
        RetiredSettings.apply(this)
        pendingCarHotspotSetup = savedInstanceState?.getBoolean("pending_car_hotspot") ?: false
        settingsCategory = savedInstanceState?.getString("settings_category")
            ?.let { runCatching { SettingsCategory.valueOf(it) }.getOrNull() }
            ?: SettingsCategory.OVERVIEW
        connectionSettingsReturnCategory = savedInstanceState?.getString("connection_settings_return_category")
            ?.let { runCatching { SettingsCategory.valueOf(it) }.getOrNull() }
        setupStep = savedInstanceState?.getInt("setup_step") ?: SetupGuide.STEP_CONNECTION
        setupFromSettings = savedInstanceState?.getBoolean("setup_from_settings") ?: false
        pickedWholeLogExport = savedInstanceState?.getBoolean("picked_whole_log_export") ?: false
        page = savedInstanceState?.getString("page") ?: requestedPage(intent)
            ?: if (setupError == null && SetupGuide.shouldOpenOnLaunch(SetupGuide.seen(this),
                    DiPlayPreferences.phoneAddress(this) != null)) "setup" else "home"
        render()
        handleWirelessRecovery()
        if (consumeBluetoothAutoConnectIntent(intent)) {
            if (initialLaunch) {
                initialLaunch = false
                startCarHotspotOnLaunch()
            }
            handler.post { connect(true) }
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (page != "home") navigateBack()
                else {
                    isEnabled = false
                    try { onBackPressedDispatcher.onBackPressed() } catch (error: IllegalArgumentException) { leaveUnfinished(error) }
                    finally { isEnabled = true }
                }
            }
        })
    }

    /**
     * Android 9 on the Geely KX11 can refuse to finish the screen while it moves DiPlay's task to another stack
     * ("removeChild: container=Task is not a child of container=Stack"), and Back ended the app. The driver still
     * leaves: the task goes to the background, with the screen kept.
     */
    private fun leaveUnfinished(error: IllegalArgumentException, from: String = "Back") {
        Log.w("DiPlay", "$from: Android refused to finish the screen", error)
        SessionLogLines.append(applicationContext, "$from: Android refused to finish the screen (${error.javaClass.simpleName}); moved to the background")
        runCatching { moveTaskToBack(true) }
    }

    /**
     * The icon tapped after Home, with CarPlay running. Since CarPlay shares DiPlay's task (2026-12-12), Back from CarPlay
     * leaves this activity on top of it; the launcher then only brings the task forward, with neither onCreate nor
     * onNewIntent, so their launcher checks never see the tap (Monjaro, 2026-12-13: the menu came up instead of
     * CarPlay, and a driver who took it for a stuck CarPlay pressed Disconnect). [onUserLeaveHint] marks a leave the
     * driver chose; one of DiPlay's own screens and an intent with a page of its own clear it.
     */
    private var leftByDriver = false
    private var ownScreenOpened = false
    /**
     * DiPlay stopped after [leftByDriver]: Home or another app took the screen. A permission prompt also gives a leave
     * hint, through a startActivityForResult the override below never sees, but only pauses DiPlay.
     */
    private var stoppedAfterLeave = false

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        leftByDriver = true
    }

    @Deprecated("Deprecated in ComponentActivity")
    override fun startActivityForResult(intent: Intent, requestCode: Int, options: Bundle?) {
        ownScreenOpened = true
        @Suppress("DEPRECATION")
        super.startActivityForResult(intent, requestCode, options)
    }

    /** Whether this resume is the driver coming back from Home or another app while CarPlay runs on. */
    private fun consumeReturnToRunningCarPlay(): Boolean {
        val back = leftByDriver && stoppedAfterLeave && !ownScreenOpened && !initialLaunch
        leftByDriver = false
        stoppedAfterLeave = false
        ownScreenOpened = false
        return back && CarPlayBackgroundSession.hasSession()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent); setIntent(intent)
        leftByDriver = false
        stoppedAfterLeave = false
        ownScreenOpened = false
        connectionSettingsReturnCategory = null
        // The launcher icon resumes DiPlay's task; with a session running it brings CarPlay forward. Settings opened from
        // CarPlay carry a "page" extra, which isLauncherIntent rejects.
        if (isLauncherIntent(intent) && CarPlayBackgroundSession.hasSession()) {
            page = "home"; render(); openProjection(); return
        }
        page = requestedPage(intent) ?: "home"; render()
        handleWirelessRecovery()
        if (consumeBluetoothAutoConnectIntent(intent)) {
            if (initialLaunch) {
                initialLaunch = false
                startCarHotspotOnLaunch()
            }
            handler.post { connect(true) }
        }
    }
    private fun consumeBluetoothAutoConnectIntent(intent: Intent): Boolean {
        val requested = intent.getStringExtra(PhoneBluetoothReceiver.EXTRA_AUTO_CONNECT) == PhoneBluetoothReceiver.launchToken
        intent.removeExtra(PhoneBluetoothReceiver.EXTRA_AUTO_CONNECT)
        return requested && DiPlayPreferences.connectOnPhoneBluetooth(this) &&
            DiPlayPreferences.phoneAddress(this) != null && setupError == null &&
            !CarPlayBackgroundSession.hasSession()
    }
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("page", page)
        outState.putString("settings_category", settingsCategory.name)
        connectionSettingsReturnCategory?.let { outState.putString("connection_settings_return_category", it.name) }
        outState.putBoolean("pending_car_hotspot", pendingCarHotspotSetup)
        outState.putInt("setup_step", setupStep)
        outState.putBoolean("setup_from_settings", setupFromSettings)
        outState.putBoolean("picked_whole_log_export", pickedWholeLogExport)
        super.onSaveInstanceState(outState)
    }
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (updateInterfaceSize(newConfig)) return
        refreshAppearance()
        render()
        refitHudWindowEditor()
    }

    /** True while a density change is recreating this activity. */
    private fun updateInterfaceSize(configuration: Configuration): Boolean {
        if (interfaceRecreateRequested) return true
        // The activity handles real system density changes too. Its callback contains our installed
        // density, while application resources retain the current unscaled system density.
        applicationContext.resources.configuration.densityDpi.takeIf { it > 0 }?.let {
            interfaceSystemDensityDpi = it
        }
        val next = InterfaceSize.configurationChange(configuration, interfaceSystemDensityDpi,
            InterfaceSize.preference(this))
        if (InterfaceSize.needsRecreate(interfaceOverride, next)) {
            interfaceRecreateRequested = true
            recreate()
            return true
        }
        interfaceOverride = next
        return false
    }
    private fun openOverlayPermission() {
        val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
        if (runCatching { startActivity(intent) }.isFailure) {
            android.widget.Toast.makeText(this, R.string.center_map_no_permission_screen, android.widget.Toast.LENGTH_LONG).show()
        }
    }

    override fun onStart() {
        super.onStart()
        // Results from the image picker and crop screens arrive before onResume.
        enforceInterfaceSize()
        CenterMapOverlay.onDiPlayScreenShown()
        LauncherBubble.attach(this)
        LauncherBubble.onAppScreenShown()
    }

    override fun onStop() {
        if (leftByDriver) stoppedAfterLeave = true
        cancelUsbPermissionSetup()
        hudWindowDialog?.dismiss()
        clusterSafeAreaDialog?.dismiss()
        startupHotspotCancelled = true
        super.onStop()
        if (!isFinishing && !isChangingConfigurations) {
            CenterMapOverlay.scheduleShow()
            LauncherBubble.scheduleShow()
        }
    }

    override fun onResume() {
        super.onResume()
        WheelKeyService.restoreIfNeeded(this)
        applyFullscreenMode()
        // Returning from another activity can bring the head unit's own density back.
        if (enforceInterfaceSize()) render()
        if (Build.VERSION.SDK_INT < 33 && AppLocale.preference(this) != languagePreferenceAtCreate) {
            recreate()
            return
        }
        if (consumeReturnToRunningCarPlay()) {
            SessionLogLines.append(applicationContext, "DiPlay opened: CarPlay runs, its screen comes forward")
            openProjection()
            return
        }
        handler.removeCallbacks(tick); handler.post(tick)
        // Back from developer options: check network ADB again instead of showing the old result.
        if (headUnitAdbAccess != null && headUnitAdbAccess != LocalAdb.Access.READY && !headUnitAdbChecking) {
            headUnitAdbAccess = null
            if (page == "settings" && settingsCategory == SettingsCategory.CONNECTION) render()
        }
        // Back with the hotspot access now allowed: the start-up attempt that lacked it runs again.
        if (hotspotStartupResult == CarHotspotTethering.Result.PERMISSION_REQUIRED && CarHotspotTethering.permitted(this)) {
            hotspotStartupResult = null
            startupHotspotCancelled = false
            startCarHotspotOnLaunch()
        }
        // Back from the access screen that "Car hotspot is off" opened: go on with the connection the driver asked for.
        if (connectAfterHotspotAccess) {
            connectAfterHotspotAccess = false
            if (CarHotspotTethering.permitted(this)) handler.post { if (!isFinishing && !isDestroyed) connect(true) }
        }
        // The background check runs two minutes after opening, usually while CarPlay is in front: what it
        // found shows when DiPlay comes back, not only after the activity is created again.
        availableUpdate = UpdateAvailability.available(this, version())
        // Back from the car settings: refresh the car hotspot reminder on the home page.
        if (!initialLaunch && !adbSwitchChangePending && !pausedForAdbSwitchChange &&
            (page == "home" || page == "settings" || page == "connection" || page == "setup")) render()
        startAppearanceUpdates()
        announceUpdate()
        pausedForAdbSwitchChange = false
        if (initialLaunch) {
            initialLaunch = false
            checkForUpdateOnLaunch()
            startCarHotspotOnLaunch()
            if (setupError == null && !CarPlayBackgroundSession.hasSession() &&
                DiPlayPreferences.autoConnect(this) && requestedPage(intent) == null && page != "setup") {
                handler.post { connect(DiPlayPreferences.autoConnectWireless(this)) }
            }
        }
    }
    override fun onPause() {
        appearanceUpdatesResumed = false
        appearanceObserverRemoval?.invoke()
        appearanceObserverRemoval = null
        handler.removeCallbacks(appearancePoll)
        cancelKeyLearning()
        pausedForAdbSwitchChange = adbSwitchChangePending
        handler.removeCallbacks(tick)
        super.onPause()
    }

    override fun onDestroy() {
        // Not "Later": a screen made anew shows the window again.
        closeUpdateWindow()
        settingsSearchPopup?.dismiss()
        displayNumbers?.dismiss()
        appearanceObserverRemoval?.invoke()
        appearanceObserverRemoval = null
        handler.removeCallbacks(appearancePoll)
        cancelUsbPermissionSetup()
        cancelKeyLearning()
        stopBackupServer()
        super.onDestroy()
    }

    override fun onMultiWindowModeChanged(isInMultiWindowMode: Boolean, newConfig: Configuration) {
        super.onMultiWindowModeChanged(isInMultiWindowMode, newConfig)
        applyFullscreenMode()
        if (updateInterfaceSize(newConfig)) return
        render()
        refitHudWindowEditor()
    }

    private val isCompactLayout: Boolean
        // Window size only: a multi-window task can fill the whole screen, and in multi-window the
        // configuration already reports the window's own size.
        get() = resources.configuration.screenWidthDp < 550 ||
            resources.configuration.screenHeightDp < 450

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyFullscreenMode()
        // Some head units put their own density back without any other callback.
        if (hasFocus && enforceInterfaceSize()) render()
    }

    override val hiddenSystemBars: Int
        get() = if (Build.VERSION.SDK_INT >= 24 && isInMultiWindowMode) 0 else
            (if (AirPlayPersistence.loadHideTopBar(this)) WindowInsetsCompat.Type.statusBars() else 0) or
                (if (AirPlayPersistence.loadHideBottomBar(this)) WindowInsetsCompat.Type.navigationBars() else 0)

    override fun applyFullscreenMode() {
        val hidden = hiddenSystemBars
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = palette.systemBarIconsAreDark
            isAppearanceLightNavigationBars = palette.systemBarIconsAreDark
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (hidden and WindowInsetsCompat.Type.statusBars() != 0) {
                hide(WindowInsetsCompat.Type.statusBars())
            } else {
                show(WindowInsetsCompat.Type.statusBars())
            }
            if (hidden and WindowInsetsCompat.Type.navigationBars() != 0) {
                hide(WindowInsetsCompat.Type.navigationBars())
            } else {
                show(WindowInsetsCompat.Type.navigationBars())
            }
        }
        ViewCompat.requestApplyInsets(window.decorView)
    }

    private val isNaturallyExpandedSettingsLayout: Boolean
        get() = resources.configuration.let {
            SettingsLayoutPolicy.isExpanded(it.screenWidthDp, it.screenHeightDp, it.fontScale)
        }

    private val isExpandedSettingsLayout: Boolean
        get() = SettingsLayoutPreferences.isActive(this) || isNaturallyExpandedSettingsLayout

    private data class FocusSnapshot(
        val tag: Any?,
        val contentDescription: String?,
        val label: String?,
    )

    private fun focusLabel(view: View): String? = when (view) {
        is TextView -> view.text?.toString()
        is ViewGroup -> descendants(view).filterIsInstance<TextView>()
            .firstOrNull { it.text.isNotEmpty() }?.text?.toString()
        else -> null
    }

    private fun render() = render(appearanceOnly = false)

    private fun render(appearanceOnly: Boolean, preferredFocusTag: Any? = null) {
        enforceInterfaceSize()
        refreshAppearance()
        applyWindowAppearance()
        // A pending assignment belongs to the widgets being replaced, never to another page.
        if (!appearanceOnly) cancelKeyLearning()
        // The backup server lives only while its page is shown, however the driver left it.
        if (page != "backup" && backupServer != null) stopBackupServer()
        val focusSnapshot = if (appearanceOnly) {
            currentFocus?.let { focused ->
                FocusSnapshot(
                    tag = preferredFocusTag ?: focused.tag,
                    contentDescription = focused.contentDescription?.toString(),
                    label = focusLabel(focused),
                )
            } ?: preferredFocusTag?.let { FocusSnapshot(it, null, null) }
        } else null
        // A restore still waiting for layout keeps its target: the old page was never laid out.
        val sameDestination = renderedPage == page &&
            (page != "settings" || renderedSettingsCategory == settingsCategory)
        val previousScrollY = (pendingScrollY ?: rootScroll?.scrollY)?.takeIf { sameDestination }
        // The rail is one destination even when its selected category changes.
        val keepRailPosition = renderedPage == "settings" && page == "settings"
        val previousRailScrollY = (pendingRailScrollY ?: settingsRailScroll?.scrollY)
            ?.takeIf { keepRailPosition }
        val restoreRailFocus = keepRailPosition &&
            (pendingRailFocus || settingsRailScroll?.hasFocus() == true)
        settingsRailScroll = null
        // The results hang off the old header; the new header reopens them if the search continues.
        settingsSearchPopup?.dismiss()
        settingsSearchPopup = null
        settingsSearchRestoreFocus = settingsSearchRestoreFocus ||
            (settingsSearchExpanded && settingsSearchBox?.hasFocus() == true)
        settingsSearchBox = null
        if (page != "settings") clearSettingsSearchState()
        status = null; homeLastProblem = null; connectButton = null; disconnectButton = null; lastRunning = null; carButtonCard = null
        reconnectBar = null
        readinessCard = null
        sessionSummaryView = null
        phoneLinksCard = null
        attentionCard = null
        exportButton = null
        wholeLogButton = null
        detailedLogSummary = null
        adbSwitches.clear()
        val compact = isCompactLayout && when (page) {
            "settings" -> !SettingsLayoutPreferences.isActive(this)
            else -> true
        }
        val scroll = ScrollView(this).apply { setBackgroundColor(BG); isFillViewport = true; clipToPadding = false }
        rootScroll = scroll
        val content = column()
        scroll.addView(content)
        val header = if (page == "settings") settingsHeader(compact) else standardHeader(compact)
        val root: View = if (page == "settings" && isExpandedSettingsLayout) {
            content.setPadding(0, 0, 0, dp(32))
            settingsCategoryContent(content)
            expandedSettingsShell(header, scroll)
        } else {
            if (compact) content.setPadding(dp(12), dp(10), dp(12), dp(12))
            else content.setPadding(dp(32), dp(24), dp(32), dp(32))
            content.addView(header)
            content.addView(space(when {
                compact && (page == "settings" || page == "home") -> SETTINGS_BLOCK_GAP_DP
                compact -> 8
                else -> 24
            }))
            if (page == "settings" || page == "home") {
                updateBar()?.let {
                    content.addView(it, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(SETTINGS_BLOCK_GAP_DP) })
                }
                content.addView(hotspotBandSlot(), LinearLayout.LayoutParams(-1, -2))
            }
            if (page == "settings") content.addView(reconnectBar(), LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = dp(SETTINGS_BLOCK_GAP_DP)
            })
            when (page) {
                "connection" -> connectionSetup(content)
                "setup" -> setupGuide(content)
                "settings" -> settingsCategoryContent(content)
                "backup" -> backup(content)
                else -> home(content)
            }
            scroll
        }
        // Keep the background full screen, but all controls inside the camera and
        // visible system/keyboard bounds. Insets are physical pixels, not scaled dp.
        val baseLeft = root.paddingLeft
        val baseTop = root.paddingTop
        val baseRight = root.paddingRight
        val baseBottom = root.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val safe = insets.getInsets(
                WindowInsetsCompat.Type.displayCutout() or
                    WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()
            )
            view.setPadding(baseLeft + safe.left, baseTop + safe.top,
                baseRight + safe.right, baseBottom + safe.bottom)
            insets
        }
        setContentView(root)
        ViewCompat.requestApplyInsets(root)
        refreshUpdateWindow()
        renderedPage = page
        renderedSettingsCategory = settingsCategory.takeIf { page == "settings" }
        refreshStatus()
        focusSnapshot?.let { snapshot ->
            root.doOnLayout {
                descendants(root).firstOrNull { candidate ->
                    candidate.isFocusable && when {
                        snapshot.tag != null -> candidate.tag == snapshot.tag
                        snapshot.contentDescription != null ->
                            candidate.contentDescription?.toString() == snapshot.contentDescription
                        snapshot.label != null -> focusLabel(candidate) == snapshot.label
                        else -> false
                    }
                }?.requestFocus()
            }
        }
        pendingScrollY = previousScrollY
        // A stopped window still dispatches pre-draw but skips layout, so wait for a real layout;
        // the listener stays on this view and goes away with it.
        previousScrollY?.let { y ->
            scroll.doOnLayout {
                if (rootScroll === scroll) {
                    scroll.scrollTo(0, y)
                    pendingScrollY = null
                }
            }
        }
        val rail = settingsRailScroll
        pendingRailScrollY = previousRailScrollY.takeIf { rail != null }
        pendingRailFocus = restoreRailFocus && rail != null
        rail?.doOnLayout {
            if (settingsRailScroll !== rail) return@doOnLayout
            previousRailScrollY?.let { rail.scrollTo(0, it) }
            val destinations = (rail.getChildAt(0) as ViewGroup).getChildAt(0) as ViewGroup
            val selected = (0 until destinations.childCount)
                .map(destinations::getChildAt).firstOrNull { it.isSelected }
            if (selected != null) {
                if (restoreRailFocus) selected.requestFocus()
                selected.requestRectangleOnScreen(android.graphics.Rect(0, 0, selected.width, selected.height), true)
            }
            pendingRailScrollY = null
            pendingRailFocus = false
        }
    }

    private fun standardHeader(compact: Boolean): LinearLayout =
        if (page == "home") homeHeader(compact) else innerPageHeader(compact)

    /** The title an inner page shows in its header instead of a heading of its own. */
    private fun innerPageTitle(): String = getString(when (page) {
        "setup" -> R.string.setup_guide
        "connection" -> R.string.connection_setup
        "backup" -> if (backupOpenedFrom == SettingsCategory.DIAGNOSTICS) R.string.settings_report_on_phone else R.string.backup_title
        else -> R.string.diplay
    })

    /** Back first, where the eye starts, as on the Settings page; the logo closes the row on the right. */
    private fun innerPageHeader(compact: Boolean): LinearLayout = row().apply {
        gravity = Gravity.CENTER_VERTICAL
        val controlHeight = dp(if (compact) 44 else 52)
        addView(headerButton(getString(R.string.back), R.drawable.ic_dp_back, compact, ::navigateBack),
            LinearLayout.LayoutParams(-2, controlHeight))
        addView(label(innerPageTitle(), if (compact) 20 else 26, TEXT, true, centreGlyphs = true).apply {
            setPadding(dp(SETTINGS_NOTE_GAP_DP), 0, dp(SETTINGS_NOTE_GAP_DP), 0)
            setSingleLine(true)
            ellipsize = android.text.TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, controlHeight, 1f))
        addView(appearanceButton(), LinearLayout.LayoutParams(controlHeight, controlHeight))
        val logoSize = dp(if (compact) 30 else 36)
        addView(ImageView(this@DiPlayActivity).apply {
            setImageResource(R.drawable.ic_carplay)
            contentDescription = getString(R.string.diplay)
        }, LinearLayout.LayoutParams(logoSize, logoSize).apply {
            marginStart = dp(if (compact) SETTINGS_NOTE_GAP_DP else SETTINGS_BLOCK_GAP_DP)
        })
        // A compact header keeps the logo alone; the name would squeeze the title.
        if (!compact) addView(label(getString(R.string.diplay), 26, TEXT, true,
            centreGlyphs = resources.configuration.locales[0].language != "zh").apply {
            setPadding(dp(SETTINGS_NOTE_GAP_DP), 0, 0, 0)
        }, LinearLayout.LayoutParams(-2, controlHeight))
    }

    private fun homeHeader(compact: Boolean): LinearLayout = row().apply {
        gravity = Gravity.CENTER_VERTICAL
        val logoSize = dp(if (compact) 30 else 36)
        addView(ImageView(this@DiPlayActivity).apply {
            setImageResource(R.drawable.ic_carplay)
            contentDescription = getString(R.string.carplay)
        }, LinearLayout.LayoutParams(logoSize, logoSize))
        addView(label(getString(R.string.diplay), if (compact) 20 else 26, TEXT, true,
            centreGlyphs = resources.configuration.locales[0].language != "zh").apply {
            setPadding(if (compact) dp(8) else dp(12), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, if (compact) dp(44) else dp(52), 1f))
        addView(appearanceButton(), LinearLayout.LayoutParams(dp(if (compact) 44 else 52), dp(if (compact) 44 else 52)).apply {
            marginEnd = dp(if (compact) 8 else 12)
        })
        addView(headerButton(getString(R.string.car_home), R.drawable.ic_dp_car, compact) {
            startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))
        }, LinearLayout.LayoutParams(-2, if (compact) dp(44) else dp(52)))
        // Exit sits apart from the connection controls, always in sight on the home page, pale red like
        // Disconnect; a compact window keeps only its icon, square like the appearance button.
        if (page == "home") {
            lateinit var exit: View
            exit = if (compact) {
                iconButton(R.drawable.ic_dp_exit, getString(R.string.home_exit)) { exitDiPlay(exit) }
                    .apply { imageTintList = ColorStateList.valueOf(TEXT) }
            } else {
                headerButton(getString(R.string.home_exit), R.drawable.ic_dp_exit, false) { exitDiPlay(exit) }
                    .apply { contentDescription = getString(R.string.home_exit) }
            }
            exit.paleDanger()
            addView(exit, LinearLayout.LayoutParams(if (compact) dp(44) else -2, if (compact) dp(44) else dp(52)).apply {
                marginStart = dp(if (compact) 8 else 12)
            })
        }
    }

    private fun navigateBack() {
        // Back closes an open search first, like a system search bar.
        if (page == "settings" && settingsSearchExpanded) {
            closeSettingsSearch()
            return
        }
        val returnCategory = connectionSettingsReturnCategory
        when {
            page == "backup" -> {
                stopBackupServer()
                page = "settings"
                settingsCategory = backupOpenedFrom
            }
            page == "setup" && setupStep > SetupGuide.STEP_CONNECTION -> setupStep--
            page == "setup" -> {
                closeSetupGuide()
                return
            }
            page == "connection" && returnCategory != null -> {
                page = "settings"
                settingsCategory = returnCategory
                connectionSettingsReturnCategory = null
            }
            page == "settings" && !isExpandedSettingsLayout && settingsCategory != SettingsCategory.OVERVIEW -> {
                settingsCategory = SettingsCategory.OVERVIEW
            }
            else -> {
                page = "home"
                connectionSettingsReturnCategory = null
            }
        }
        render()
    }

    private fun openConnectionSetupFromSettings() {
        connectionSettingsReturnCategory = settingsCategory
        page = "connection"
        render()
    }

    private fun settingsHeader(compact: Boolean): LinearLayout = row().apply {
        val controlHeight = dp(if (compact) 44 else 52)
        val iconOnlySearch = compact || resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
        gravity = Gravity.CENTER_VERTICAL
        addView(headerButton(getString(R.string.back), R.drawable.ic_dp_back, compact, ::navigateBack),
            LinearLayout.LayoutParams(-2, if (compact) dp(44) else dp(52)))
        val settingsTitle = label(getString(R.string.settings), if (compact) 20 else 26, TEXT, true,
            centreGlyphs = true).apply {
            setPadding(dp(12), 0, dp(12), 0)
            setSingleLine(true)
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        // Reserve the action buttons first; only the title may shrink in a narrow header.
        addView(settingsTitle, LinearLayout.LayoutParams(
            if (settingsSearchExpanded) -2 else 0, controlHeight,
            if (settingsSearchExpanded) 0f else 1f,
        ))
        val searchGap = dp(if (compact) SETTINGS_HEADER_COMPACT_GAP_DP else SETTINGS_HEADER_GAP_DP)
        if (settingsSearchExpanded) {
            val searchField = settingsSearchField(compact)
            addView(searchField, LinearLayout.LayoutParams(0, controlHeight, 1f).apply {
                marginEnd = searchGap
            })
            searchField.doOnLayout {
                // Give a squeezed editor the title's space, using the current locale and font scale.
                val hintWidth = searchField.paint.measureText(searchField.hint.toString())
                val requiredWidth = hintWidth + searchField.compoundPaddingLeft + searchField.compoundPaddingRight
                if (searchField.width < requiredWidth) {
                    settingsTitle.visibility = View.GONE
                    searchField.layoutParams = (searchField.layoutParams as LinearLayout.LayoutParams).apply {
                        marginStart = searchGap
                    }
                }
            }
        } else {
            val openSearch = {
                // Indexing rebuilds the settings widgets. Do it before focusing an editor,
                // so the first keystroke never replaces the IME's input connection.
                settingsSearchIndex = buildSettingsSearchIndex()
                settingsSearchExpanded = true
                settingsSearchRestoreFocus = true
                render()
            }
            val searchButton = if (iconOnlySearch) {
                iconButton(R.drawable.ic_dp_search, getString(R.string.settings_search), openSearch).apply {
                    imageTintList = ColorStateList.valueOf(TEXT)
                }
            } else {
                headerButton(getString(R.string.settings_search_hint), R.drawable.ic_dp_search, compact, openSearch)
            }.apply {
                tag = SETTINGS_SEARCH_BUTTON_TAG
                contentDescription = getString(R.string.settings_search)
            }
            addView(searchButton, LinearLayout.LayoutParams(if (iconOnlySearch) controlHeight else -2, controlHeight).apply {
                marginEnd = searchGap
            })
        }
        addView(languageButton(), LinearLayout.LayoutParams(controlHeight, controlHeight).apply { marginEnd = searchGap })
        addView(appearanceButton(), LinearLayout.LayoutParams(controlHeight, controlHeight))
    }

    /** The app language, beside the day and night button: one tap from any settings page (2026-12-15 request). */
    private fun languageButton(): ImageButton = iconButton(
        icon = R.drawable.ic_dp_language,
        description = "${getString(R.string.language_app_language)} · ${AppLocale.displayName(this, AppLocale.preference(this))}",
    ) { AppLocale.showPicker(this) }.apply {
        tag = LANGUAGE_BUTTON_TAG
    }

    private fun appearanceButton(): ImageButton = iconButton(
        icon = if (appNight) R.drawable.ic_dp_night else R.drawable.ic_dp_day,
        description = getString(if (appNight) R.string.settings_switch_to_light_appearance
            else R.string.settings_switch_to_dark_appearance),
    ) {
        AirPlayPersistence.saveAppAppearance(
            this,
            if (appNight) AppAppearance.LIGHT else AppAppearance.DARK,
        )
        rememberLaunchAppearance()
        requestAppearanceRender(focusAppearanceButton = true)
    }.apply {
        tag = APPEARANCE_BUTTON_TAG
    }

    /**
     * Leaves DiPlay completely: ends CarPlay, turns the car hotspot off when the driver keeps that switch on
     * ([DiPlayExit]), clears the cache and ends the process. Accessibility services the driver enabled (wheel keys, USB auto-confirm) are bound by
     * Android, which starts a bare process for them again; no screen or CarPlay comes back with it.
     */
    private fun exitDiPlay(exit: View) {
        exit.isEnabled = false
        disconnectButton?.isEnabled = false
        connectButton?.isEnabled = false
        LauncherBubble.hide()
        val app = applicationContext
        CarPlayBackgroundSession.stop("exit DiPlay") {
            Thread({
                runCatching { DiPlayExit.release(app) }.onFailure { Log.w("DiPlay-Exit", "exit cleanup failed", it) }
                CarPlayBonjour.awaitPreviousClose()
                runOnUiThread {
                    try { finishAndRemoveTask() } catch (error: IllegalArgumentException) { leaveUnfinished(error, "Exit") }
                    Handler(Looper.getMainLooper()).postDelayed({ android.os.Process.killProcess(android.os.Process.myPid()) }, 300)
                }
            }, "diplay-exit").start()
        }
    }

    private fun home(content: LinearLayout) {
        val compact = isCompactLayout
        fun homeButton(title: String, primary: Boolean, click: () -> Unit) = button(title, primary, click)
        val wide = resources.configuration.screenWidthDp >= 850
        val body = column()
        val left = column()
        if (!compact) {
            left.addView(label(getString(R.string.your_phone_your_drive), 12, ACCENT, true).apply { letterSpacing = .16f })
            left.addView(label(getString(R.string.a_familiar_drive), if (wide) 42 else 36, TEXT, true).apply { setPadding(0, dp(12), 0, dp(10)) })
            left.addView(label(getString(R.string.your_maps_music_and_conversations_carplay_right_here_on_yo), 19, MUTED))
        }
        val card = card()
        homeCardTitle = label(getString(R.string.wireless_carplay), 12, ACCENT, true).apply { letterSpacing = .12f }
        card.addView(homeCardTitle)
        status = label(getString(R.string.ready_when_you_are), 24, TEXT, true).apply { setPadding(0, dp(10), 0, dp(16)) }
        card.addView(status)
        connectButton = homeButton(getString(R.string.connect_phone), true) {
            if (CarPlayBackgroundSession.hasSession()) openProjection()
            else connect(true)
        }
        card.addView(connectButton, matchButton(height = if (compact) 54 else 68))
        val connectionHint = when (AirPlayPersistence.loadWirelessHotspotMode(this)) {
            WirelessHotspotMode.EXISTING_WIFI -> getString(R.string.existing_wifi_hint)
            WirelessHotspotMode.MANUAL -> getString(R.string.hotspot_hint_manual)
            WirelessHotspotMode.LOCAL_ONLY_HOTSPOT -> getString(R.string.hotspot_hint_local)
            else -> getString(R.string.hotspot_hint_p2p)
        }
        homeConnectionHint = if (compact) null else label(connectionHint, 15, MUTED).apply { setPadding(0, dp(14), 0, 0) }
        homeConnectionHint?.let(card::addView)
        val startupProblem = hotspotStartupResult?.takeIf {
            it != CarHotspotTethering.Result.READY && it != CarHotspotTethering.Result.CANCELLED &&
                CarHotspotSettings.shouldEnable(this, true, AirPlayPersistence.loadWirelessHotspotMode(this)) &&
                !CarHotspotSettings.onByDriver(this) &&
                com.shilapi.xcertplay.network.CarHotspotStatus.isEnabled(this) != true
        }
        if (startupProblem != null) {
            // The access is allowed on Android's "Modify system settings" screen; ADB plays no part.
            val allowOnSystemScreen = startupProblem == CarHotspotTethering.Result.PERMISSION_REQUIRED &&
                CarHotspotTethering.appStartSupported()
            card.addView(label(if (allowOnSystemScreen) getString(R.string.settings_write_settings_missing)
                else hotspotResultText(startupProblem), 15, WARNING))
            if (!compact) card.addView(
                if (allowOnSystemScreen) homeButton(getString(R.string.settings_write_settings_allow), false) { openWriteSettingsAccess() }
                else homeButton(getString(R.string.open_car_hotspot_settings), false) { openCarWifiSettings() },
                matchButton(CONTROL_GAP_DP, 56))
        } else if (carHotspotOff()) {
            // No name is saved before Connection setup, and the sentence that quotes it would show “”.
            val name = AirPlayPersistence.loadManualHotspotSsid(this)
            val off = if (name.isBlank()) getString(R.string.hotspot_details_off) else getString(R.string.msg_car_hotspot_off, name)
            card.addView(label(off, 15, WARNING).apply { setPadding(0, dp(14), 0, 0) })
            if (!compact) card.addView(homeButton(getString(R.string.open_car_hotspot_settings), false) { openCarWifiSettings() }, matchButton(CONTROL_GAP_DP, 56))
        } else {
            homeLastProblem = label("", 15, MUTED).apply { setPadding(0, dp(14), 0, 0) }.also(card::addView)
        }
        card.addView(homeButton(getString(R.string.choose_iphone), false) { choosePhone() }, matchButton(if (compact) CONTROL_GAP_DP else 16, if (compact) 46 else 56))
        disconnectButton = homeButton(getString(R.string.disconnect), false) {
            disconnectButton?.isEnabled = false
            CarPlayBackgroundSession.stop("disconnect button") { runOnUiThread { refreshStatus() } }
        }.apply {
            visibility = View.GONE
            paleDanger()
        }
        card.addView(disconnectButton, matchButton(if (compact) CONTROL_GAP_DP else 16, if (compact) 46 else 56))
        val right = column().apply { gravity = Gravity.CENTER_HORIZONTAL }
        val logo = ImageView(this).apply {
            setImageResource(R.drawable.ic_carplay)
            contentDescription = getString(R.string.carplay_icon)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        val branding = column().apply {
            gravity = Gravity.CENTER
            addView(logo, LinearLayout.LayoutParams(dp(96), dp(96)))
        }
        right.addView(homeButton(getString(R.string.connect_with_usb), false) { connect(false) }, matchButton(height = if (compact) 54 else 68))
        if (!compact) right.addView(label(getString(R.string.plug_your_iphone_into_a_usb_data_port_allow_carplay_when_y), 14, MUTED).apply { gravity = Gravity.CENTER; setPadding(dp(8), dp(10), dp(8), dp(24)) })
        else right.addView(space(16))
        right.addView(homeButton(getString(R.string.settings), false) { page = "settings"; render() }, matchButton(height = if (compact) 54 else 68))
        if (!compact) right.addView(label(getString(R.string.make_diplay_feel_right_for_your_car), 14, MUTED).apply { gravity = Gravity.CENTER; setPadding(0, dp(10), 0, dp(24)) })
        else right.addView(space(12))
        right.addView(label(getString(R.string.home_version, GeelyUpdates.shownVersion(version())), 12, MUTED).apply { letterSpacing = .08f })
        // Stays until the update is installed, also when the bar is hidden (2026-12-23 request).
        if (availableUpdate != null) {
            val message = getString(R.string.update_available_home)
            val tint = { alpha: Int -> (WARNING and 0x00FFFFFF) or (alpha shl 24) }
            val chip = GradientDrawable().apply {
                setColor(tint(0x26))
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), tint(0x80))
            }
            right.addView(label(message, 14, WARNING, true).apply {
                gravity = Gravity.CENTER
                minHeight = dp(60)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                isClickable = true
                isFocusable = true
                contentDescription = message
                background = RippleDrawable(
                    ColorStateList.valueOf(RIPPLE),
                    chip,
                    GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = dp(16).toFloat() },
                )
                foreground = focusRing(radiusDp = 16)
                setOnClickListener { openAvailableUpdate() }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        }
        if (compact && resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            val compactRight = column().apply {
                addView(space(8))
                addView(branding)
                addView(space(24))
                addView(right)
            }
            body.addView(row().apply {
                gravity = Gravity.TOP
                addView(card, LinearLayout.LayoutParams(0, -2, 1.6f))
                addView(space(16), LinearLayout.LayoutParams(dp(16), 1))
                addView(compactRight, LinearLayout.LayoutParams(0, -2, 1f))
            })
        } else if (!compact && wide) {
            // Both rows share column widths. The USB button starts at the wireless
            // card's top edge, independently of hero wrapping or font scaling.
            fun columns(first: View, second: View, stretchSecond: Boolean = false) = row().apply {
                gravity = Gravity.TOP
                addView(first, LinearLayout.LayoutParams(0, -2, 1.6f))
                addView(space(40), LinearLayout.LayoutParams(dp(40), 1))
                addView(second, LinearLayout.LayoutParams(0, if (stretchSecond) -1 else -2, 1f))
            }
            body.addView(columns(left, branding, true))
            body.addView(space(26))
            body.addView(columns(card, right))
        } else {
            if (!compact) {
                body.addView(left)
                body.addView(space(26))
            }
            body.addView(card)
            body.addView(space(26))
            body.addView(branding)
            body.addView(space(24))
            body.addView(right)
        }
        setupError?.let { body.addView(label(it, 16, WARNING).apply { setPadding(0, dp(16), 0, 0) }) }
        content.addView(body)
    }

    // Only the category scrolls, so the rail keeps showing where the driver is.
    private fun expandedSettingsShell(header: View, categoryScroll: ScrollView): LinearLayout = column().apply {
        setBackgroundColor(BG)
        setPadding(dp(32), dp(24), dp(32), 0)
        addView(header)
        addView(space(24))
        updateBar()?.let { addView(it, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(SETTINGS_BLOCK_GAP_DP) }) }
        addView(hotspotBandSlot(), LinearLayout.LayoutParams(-1, -2))
        addView(reconnectBar(), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(SETTINGS_BLOCK_GAP_DP) })
        val split = row().apply { gravity = Gravity.TOP }
        // The rail scrolls on its own only when the window is too short for every destination.
        split.addView(ScrollView(this@DiPlayActivity).apply {
            addView(column().apply {
                setPadding(0, 0, 0, dp(12))
                addView(settingsRail())
            })
            settingsRailScroll = this
        },
            LinearLayout.LayoutParams(dp(SettingsLayoutPolicy.railWidthDp(resources.configuration.fontScale)), -2))
        split.addView(space(24), LinearLayout.LayoutParams(dp(24), 1))
        split.addView(categoryScroll, LinearLayout.LayoutParams(0, -1, 1f))
        addView(split, LinearLayout.LayoutParams(-1, 0, 1f))
    }

    // Language is the header's button: one more row would not fit the height of a Monjaro window.
    private fun settingsRail(): LinearLayout = column().apply {
        background = rounded(SURFACE, BORDER)
        setPadding(dp(12), dp(12), dp(12), dp(12))
        val destinations = SettingsCategory.entries - SettingsCategory.LANGUAGE
        destinations.forEach { category ->
            addView(settingsRailDestination(category), matchButton(0, 52).apply {
                bottomMargin = if (category == destinations.last()) 0 else dp(8)
            })
        }
    }

    private fun settingsRailDestination(category: SettingsCategory): View {
        val selected = settingsCategory == category
        val title = settingsCategoryTitle(category)
        val enabledExperiments = if (category == SettingsCategory.EXPERIMENTS) Experiments.enabled(this, carMake()).size else 0
        return row().apply {
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            isSelected = selected
            foreground = focusRing(12)
            contentDescription = getString(R.string.settings_open_category, title)
            if (enabledExperiments > 0) androidx.core.view.ViewCompat.setStateDescription(this,
                getString(R.string.settings_experiments_enabled, enabledExperiments))
            background = android.graphics.drawable.RippleDrawable(
                ColorStateList.valueOf(RIPPLE),
                GradientDrawable().apply {
                    setColor(if (selected) RAIL_SELECTED else Color.TRANSPARENT)
                    cornerRadius = dp(12).toFloat()
                    if (selected) setStroke(dp(1), RAIL_SELECTED_BORDER)
                },
                null,
            )
            setPadding(dp(8), 0, dp(12), 0)
            addView(View(this@DiPlayActivity).apply {
                background = GradientDrawable().apply {
                    setColor(if (selected) ACCENT else Color.TRANSPARENT)
                    cornerRadius = dp(2).toFloat()
                }
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(4), dp(34)).apply { marginEnd = dp(10) })
            val icon = ImageView(this@DiPlayActivity).apply {
                setImageResource(settingsCategoryIcon(category))
                imageTintList = ColorStateList.valueOf(if (selected) ACCENT else TEXT)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            // The count sits on the icon's corner, so the title keeps the whole width in every language.
            addView(if (enabledExperiments == 0) icon else FrameLayout(this@DiPlayActivity).apply {
                clipChildren = false
                addView(icon, FrameLayout.LayoutParams(-1, -1))
                addView(experimentCountBadge(enabledExperiments), FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply {
                    topMargin = -dp(SETTINGS_BADGE_OFFSET_DP)
                    marginEnd = -dp(SETTINGS_BADGE_OFFSET_DP)
                })
            }, LinearLayout.LayoutParams(dp(26), dp(26)).apply { marginEnd = dp(12) })
            if (enabledExperiments > 0) clipChildren = false
            addView(label(title, 16, if (selected) ACCENT else TEXT, true,
                centreGlyphs = usesChineseGlyphAlignment(resources.configuration.locales[0].language, title)),
                LinearLayout.LayoutParams(0, -1, 1f))
            setOnClickListener {
                openSettingsCategory(category)
            }
        }
    }

    /** How many experiments are on, on the corner of their rail icon. */
    private fun experimentCountBadge(count: Int): TextView = label(count.toString(), 12, BG, true).apply {
        gravity = Gravity.CENTER
        includeFontPadding = false
        minWidth = dp(SETTINGS_BADGE_HEIGHT_DP)
        minHeight = dp(SETTINGS_BADGE_HEIGHT_DP)
        setPadding(dp(SETTINGS_BADGE_PADDING_DP), 0, dp(SETTINGS_BADGE_PADDING_DP), 0)
        background = GradientDrawable().apply {
            setColor(WARNING)
            cornerRadius = dp(SETTINGS_BADGE_HEIGHT_DP).toFloat() / 2
        }
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        tag = EXPERIMENT_COUNT_BADGE_TAG
    }

    private fun settingsCategoryIcon(category: SettingsCategory): Int = when (category) {
        SettingsCategory.OVERVIEW -> R.drawable.ic_dp_overview
        SettingsCategory.CONNECTION -> R.drawable.ic_dp_connection
        SettingsCategory.DISPLAY -> R.drawable.ic_dp_display
        SettingsCategory.AUDIO -> R.drawable.ic_dp_audio
        SettingsCategory.NAVIGATION -> R.drawable.ic_dp_navigation
        SettingsCategory.VEHICLE -> R.drawable.ic_dp_car
        SettingsCategory.DIAGNOSTICS -> R.drawable.ic_dp_diagnostics
        SettingsCategory.EXPERIMENTS -> R.drawable.ic_dp_experiments
        SettingsCategory.LANGUAGE -> R.drawable.ic_dp_language
        SettingsCategory.ABOUT -> R.drawable.ic_dp_about
    }

    private fun settingsCategoryTitle(category: SettingsCategory): String = getString(when (category) {
        SettingsCategory.OVERVIEW -> R.string.settings_overview
        SettingsCategory.CONNECTION -> R.string.connection
        SettingsCategory.DISPLAY -> R.string.settings_display
        SettingsCategory.AUDIO -> R.string.audio
        SettingsCategory.NAVIGATION -> R.string.settings_navigation
        SettingsCategory.VEHICLE -> R.string.settings_vehicle
        SettingsCategory.DIAGNOSTICS -> R.string.diagnostics
        SettingsCategory.EXPERIMENTS -> R.string.settings_experiments
        SettingsCategory.LANGUAGE -> R.string.language_section_title
        SettingsCategory.ABOUT -> R.string.about
    })

    private fun settingsCategoryContent(content: LinearLayout) {
        when (settingsCategory) {
            SettingsCategory.OVERVIEW -> settingsOverview(content)
            SettingsCategory.CONNECTION -> connectionSettings(content)
            SettingsCategory.DISPLAY -> displaySettings(content)
            SettingsCategory.AUDIO -> audioSettings(content)
            SettingsCategory.NAVIGATION -> navigationSettings(content)
            SettingsCategory.VEHICLE -> vehicleSettings(content)
            SettingsCategory.DIAGNOSTICS -> diagnosticsSettings(content)
            SettingsCategory.EXPERIMENTS -> experimentsSettings(content)
            SettingsCategory.LANGUAGE -> {
                settingsPageTitle(content, getString(R.string.language_section_title), getString(R.string.settings_language_summary))
                renderSections(content, SettingsInformationArchitecture.sectionsByCategory.getValue(SettingsCategory.LANGUAGE))
            }
            SettingsCategory.ABOUT -> about(content)
        }
    }

    /** Overview as a strip of state and tiles when the side menu is shown: one screen, no scrolling (2026-12-15). */
    private var overviewTiles = false

    private fun settingsOverview(content: LinearLayout) {
        overviewTiles = isExpandedSettingsLayout
        if (overviewTiles) {
            settingsOverviewTiles(content)
            return
        }
        settingsPageTitle(content, getString(R.string.settings_overview), getString(R.string.settings_overview_subtitle))
        val readiness = card().apply {
            setPadding(dp(20), dp(16), dp(20), dp(16))
        }
        readinessCard = readiness
        renderedReadiness = null
        refreshReadiness()
        content.addView(readiness, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(SETTINGS_BLOCK_GAP_DP) })
        val attention = card().apply { setPadding(dp(20), dp(SETTINGS_BLOCK_GAP_DP), dp(20), dp(SETTINGS_BLOCK_GAP_DP)) }
        attentionCard = attention
        renderedAttention = null
        refreshAttention()
        content.addView(attention, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(SETTINGS_BLOCK_GAP_DP) })
        val links = card().apply { setPadding(dp(20), dp(12), dp(20), dp(12)) }
        phoneLinksCard = links
        renderedPhoneLinks = null
        refreshPhoneLinks()
        content.addView(links, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(SETTINGS_BLOCK_GAP_DP) })
        // Only while some are on: with none, the row would be one more thing to read.
        Experiments.enabled(this, carMake()).size.takeIf { it > 0 }?.let { count ->
            content.addView(experimentsOnCard(count), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(SETTINGS_BLOCK_GAP_DP) })
        }
        content.addView(button(getString(R.string.setup_guide), false) { openSetupGuide(fromSettings = true) },
            LinearLayout.LayoutParams(-1, dp(56)).apply { bottomMargin = dp(6) })
        content.addView(label(getString(if (carMake() == CarMake.GEELY) R.string.setup_guide_description_geely
            else R.string.setup_guide_description), 14, MUTED).apply {
            setPadding(0, 0, 0, dp(20))
        })

        val destinations = listOf(
            SettingsCategory.CONNECTION to R.string.settings_connection_summary,
            SettingsCategory.DISPLAY to R.string.settings_display_summary,
            SettingsCategory.AUDIO to R.string.settings_audio_summary,
            SettingsCategory.NAVIGATION to R.string.settings_navigation_summary,
            SettingsCategory.VEHICLE to R.string.settings_vehicle_summary,
            SettingsCategory.LANGUAGE to R.string.settings_language_summary,
            SettingsCategory.ABOUT to R.string.about_diplay,
            SettingsCategory.DIAGNOSTICS to R.string.settings_diagnostics_summary,
            SettingsCategory.EXPERIMENTS to R.string.settings_experiments_summary,
        )
        val categoryGap = dp(SETTINGS_BLOCK_GAP_DP)
        if (isExpandedSettingsLayout) {
            // The side menu lists every category; links here would only repeat it.
            content.addView(settingsSectionHeading(R.string.settings_quick_settings).apply { setPadding(0, dp(10), 0, dp(8)) })
            content.addView(quickSettingsCard(), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(SETTINGS_BLOCK_GAP_DP) })
        } else {
            content.addView(settingsSectionHeading(R.string.settings_your_setup))
            destinations.forEach { item ->
                content.addView(settingsSummaryCard(item.first, getString(item.second)),
                    LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = categoryGap })
            }
            content.addView(settingsSectionHeading(R.string.settings_quick_settings).apply { setPadding(0, dp(10), 0, dp(8)) })
            content.addView(quickSettingsCard(), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(SETTINGS_BLOCK_GAP_DP) })
        }

        renderSections(content, SettingsInformationArchitecture.sectionsByCategory.getValue(SettingsCategory.OVERVIEW))
    }

    private fun currentReadiness() = SettingsReadiness.of(
        setupError = setupError != null,
        active = CarPlayBackgroundSession.active,
        running = CarPlayBackgroundSession.hasSession(),
        // What "Connect phone" and connecting on open use: the default connection mode, not only the last one.
        wireless = DiPlayPreferences.autoConnectWireless(this),
        phoneChosen = DiPlayPreferences.phoneAddress(this) != null,
        hotspotSetupNeeded = AirPlayPersistence.loadWirelessHotspotMode(this) == WirelessHotspotMode.MANUAL &&
            carHotspotDetailsMissing(),
    )

    /** The chosen iPhone over Bluetooth (null: none chosen, or Android cannot tell) and an iPhone on a USB cable. */
    private data class PhoneLinks(val bluetooth: Boolean?, val usb: Boolean)

    private var phoneLinksCard: LinearLayout? = null
    private var renderedPhoneLinks: PhoneLinks? = null

    private fun currentPhoneLinks(): PhoneLinks {
        val usb = runCatching {
            getSystemService(android.hardware.usb.UsbManager::class.java)?.deviceList?.values
                ?.any { it.vendorId == com.shilapi.xcertplay.transport.IphoneUsbMatcher.APPLE_VENDOR_ID } == true
        }.getOrDefault(false)
        return PhoneLinks(DiPlayPreferences.phoneAddress(this)?.let(::phoneBluetoothConnected), usb)
    }

    /** Whether the iPhone at [address] has a Bluetooth link to the car now; null when Android does not say. */
    @android.annotation.SuppressLint("DiscouragedPrivateApi", "MissingPermission")
    private fun phoneBluetoothConnected(address: String): Boolean? {
        if (Build.VERSION.SDK_INT >= 31 &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) return null
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter ?: return null
        if (!adapter.isEnabled) return false
        // BluetoothDevice.isConnected() is hidden, but open to apps on Android 9 to 14.
        return runCatching {
            android.bluetooth.BluetoothDevice::class.java.getMethod("isConnected")
                .invoke(adapter.getRemoteDevice(address)) as Boolean
        }.getOrNull()
    }

    /** One thing on Overview that stops a feature the driver turned on, and the action that fixes it. */
    private enum class Attention(val text: Int, val action: Int) {
        CH341_MISSING(R.string.settings_attention_ch341, R.string.settings_attention_use_built_in),
        CAR_GPS_NO_LOCATION(R.string.settings_attention_car_gps, R.string.settings_attention_allow),
        EARLY_START_NO_ACCESS(R.string.settings_attention_early_start, R.string.settings_early_start_open_access),
        MEDIA_PAUSE_NO_ACCESS(R.string.settings_attention_media_pause, R.string.settings_early_start_open_access),
        BOOT_START_NO_PERMISSION(R.string.settings_attention_boot_start, R.string.settings_attention_allow),
        MAP_NO_OVERLAY(R.string.settings_attention_map_overlay, R.string.settings_attention_allow);

        /** Fixed by Android's notification access screen, or by the ADB command where it has none. */
        val needsNotificationAccess get() = this == EARLY_START_NO_ACCESS || this == MEDIA_PAUSE_NO_ACCESS
    }

    /** Whether a map window DiPlay opens over other apps (cluster, HUD, centre card) is on. */
    private fun mapWindowsUsed(): Boolean = AirPlayPersistence.loadClusterMapEnabled(this) &&
        (GeelyClusterMap.available(this) || AirPlayPersistence.loadCenterMapOverlay(this))

    /** What needs the driver now, and the last connection problem while no session runs. */
    private data class AttentionState(val items: List<Attention>, val lastProblem: String?)

    private var attentionCard: LinearLayout? = null
    private var renderedAttention: AttentionState? = null

    private fun currentAttention(): AttentionState {
        val notificationAccess = EarlyStart.hasAccess(this)
        val items = buildList {
            if (AirPlayPersistence.loadMfiTarget(this@DiPlayActivity) == MfiTarget.USB_CH341 && !ch341Attached())
                add(Attention.CH341_MISSING)
            if (AirPlayPersistence.loadLocationReportingEnabled(this@DiPlayActivity) && !hasPreciseLocation())
                add(Attention.CAR_GPS_NO_LOCATION)
            val earlyStartWarned = !notificationAccess && AirPlayPersistence.loadAutoStartOnBoot(this@DiPlayActivity) &&
                EarlyStart.enabled(this@DiPlayActivity)
            if (earlyStartWarned) add(Attention.EARLY_START_NO_ACCESS)
            // With audio focus on, CarPlay pauses when the head unit's music starts, which needs the same access
            // (the other players' sessions). The early start line already says so when it is shown.
            if (!notificationAccess && !earlyStartWarned && AirPlayPersistence.loadAudioFocusEnabled(this@DiPlayActivity))
                add(Attention.MEDIA_PAUSE_NO_ACCESS)
            // The same condition under which the switch itself asks for this permission.
            if (AirPlayPersistence.loadAutoStartOnBoot(this@DiPlayActivity) && CarHotspotSettings.enabled(this@DiPlayActivity) &&
                AirPlayPersistence.loadWirelessHotspotMode(this@DiPlayActivity) == WirelessHotspotMode.MANUAL &&
                !CarHotspotSetup.Permission.BOOT_LAUNCH.granted(this@DiPlayActivity)) add(Attention.BOOT_START_NO_PERMISSION)
            // Without it the map window does not open at all, and only the log says why.
            if (!Settings.canDrawOverlays(this@DiPlayActivity) && mapWindowsUsed()) add(Attention.MAP_NO_OVERLAY)
        }
        val lastProblem = if (CarPlayBackgroundSession.hasSession()) null else LastConnectionProblem.homeLine(this)
        return AttentionState(items, lastProblem)
    }

    /** Without a notification-access screen the notification access fixes open Connection, and say so. */
    private fun actionText(item: Attention) =
        if (item.needsNotificationAccess && notificationAccessIntent().resolveActivity(packageManager) == null)
            R.string.settings_attention_open_connection else item.action

    private fun fix(item: Attention) = when (item) {
        Attention.CH341_MISSING -> saveMfiTarget(MfiTarget.LOCAL)
        Attention.CAR_GPS_NO_LOCATION -> locationPermission.launch(arrayOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        ))
        // Without that screen the Connection page shows the ADB command instead: under the early start switch,
        // or in "Permissions and help", which is folded by default and so is opened here.
        Attention.EARLY_START_NO_ACCESS ->
            if (notificationAccessIntent().resolveActivity(packageManager) != null) openNotificationAccess()
            else openSettingsCategory(SettingsCategory.CONNECTION)
        Attention.MEDIA_PAUSE_NO_ACCESS ->
            if (notificationAccessIntent().resolveActivity(packageManager) != null) openNotificationAccess()
            else {
                expandedConnectionGroups += ConnectionGroup.HELP
                openSettingsCategory(SettingsCategory.CONNECTION)
                scrollToText(getString(R.string.settings_early_start_adb, EarlyStart.listener(this).flattenToString()))
            }
        Attention.BOOT_START_NO_PERMISSION, Attention.MAP_NO_OVERLAY -> grantOverlayPermission()
    }

    @Volatile private var overlayGrantRunning = false

    /**
     * Allows DiPlay to draw over other apps through the head unit's ADB (which may ask to approve DiPlay's key once),
     * as the permission buttons do; without ADB, or if that did not work, opens Android's own screen for it.
     */
    private fun grantOverlayPermission() {
        if (overlayGrantRunning) return
        if (Settings.canDrawOverlays(this)) { render(); return }
        overlayGrantRunning = true
        val app = applicationContext
        Thread({
            val access = runCatching { CarHotspotSetup.grant(app, listOf(CarHotspotSetup.Permission.BOOT_LAUNCH)) }
                .getOrNull()
            handler.post {
                overlayGrantRunning = false
                if (isFinishing || isDestroyed) return@post
                val granted = Settings.canDrawOverlays(this)
                Log.i("DiPlay-ADB", "overlay permission through ADB: access=$access granted=$granted")
                if (!granted) openOverlayPermission()
                render()
            }
        }, "diplay-overlay-grant").start()
    }

    /** Hidden while nothing needs the driver; rebuilt only when that changes (the status ticker calls it). */
    private fun refreshAttention() {
        val card = attentionCard ?: return
        val state = currentAttention()
        if (state == renderedAttention) return
        renderedAttention = state
        card.removeAllViews()
        if (state.items.isNotEmpty() || state.lastProblem != null) {
            // One line: what is wrong on the start side, every fix and the report on the end side.
            val texts = column()
            val actions = row().apply { gravity = Gravity.CENTER_VERTICAL }
            fun action(text: String, onClick: () -> Unit) = actions.addView(button(text, false) { onClick() }.apply {
                setPadding(dp(SETTINGS_BLOCK_GAP_DP), 0, dp(SETTINGS_BLOCK_GAP_DP), 0)
            }, LinearLayout.LayoutParams(-2, dp(SETTINGS_ACTION_ROW_HEIGHT_DP)).apply {
                if (actions.childCount > 0) marginStart = dp(SETTINGS_NOTE_GAP_DP)
            })
            if (state.items.isNotEmpty()) {
                texts.addView(label(getString(R.string.settings_attention_title), 16, WARNING, true))
                state.items.forEach { item ->
                    texts.addView(label(getString(item.text), 14, TEXT))
                    action(getString(actionText(item))) { fix(item) }
                }
            } else {
                texts.addView(label(state.lastProblem.orEmpty(), 14, TEXT))
            }
            state.lastProblem?.let { action(getString(R.string.settings_attention_report)) { saveReportToDownloads() } }
            // Beside the texts only with room for them; otherwise the buttons would squeeze the text to nothing.
            if (isExpandedSettingsLayout && actions.childCount == 1) {
                card.addView(row().apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(texts, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(SETTINGS_BLOCK_GAP_DP) })
                    addView(actions, LinearLayout.LayoutParams(-2, -2))
                }, LinearLayout.LayoutParams(-1, -2))
            } else {
                card.addView(texts, LinearLayout.LayoutParams(-1, -2))
                // Several buttons go one under another: a row of them may not fit a narrow window.
                actions.orientation = if (actions.childCount > 1 && !isExpandedSettingsLayout) LinearLayout.VERTICAL
                    else LinearLayout.HORIZONTAL
                if (actions.orientation == LinearLayout.VERTICAL) {
                    for (i in 0 until actions.childCount) (actions.getChildAt(i).layoutParams as LinearLayout.LayoutParams)
                        .apply { marginStart = 0; topMargin = if (i > 0) dp(SETTINGS_NOTE_GAP_DP) else 0 }
                }
                card.addView(actions, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(SETTINGS_NOTE_GAP_DP) })
            }
            // With a problem above it, the last attempt is a small line of its own.
            if (state.items.isNotEmpty()) state.lastProblem?.let { line ->
                card.addView(label(line, 13, MUTED).apply { setPadding(0, dp(SETTINGS_NOTE_GAP_DP), 0, 0) })
            }
        }
        card.visibility = if (card.childCount == 0) View.GONE else View.VISIBLE
    }

    /**
     * One line: a short state on the start side, the action for it as a compact button on the end side.
     * [title]: a bold name above [text], as a switch row has, for a row that is a setting of its own.
     */
    private fun inlineActionRow(card: LinearLayout, text: String, color: Int, action: String,
                                searchTitle: String? = null, title: String? = null, onClick: () -> Unit) {
        searchTitle?.let { searchIndexSink?.add(it) }
        title?.let { searchIndexSink?.add(it) }
        card.addView(row().apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(SETTINGS_NOTE_GAP_DP), 0, dp(SETTINGS_NOTE_GAP_DP))
            val textView = if (title == null) label(text, 15, color) else column().apply {
                addView(label(title, 16, TEXT, true))
                addView(label(text, 13, color).apply { setPadding(0, dp(4), 0, 0) })
            }
            addView(textView, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(SETTINGS_BLOCK_GAP_DP) })
            addView(button(action, false) { onClick() }.apply {
                setPadding(dp(SETTINGS_BLOCK_GAP_DP), 0, dp(SETTINGS_BLOCK_GAP_DP), 0)
                searchTitle?.let { contentDescription = it }
            }, LinearLayout.LayoutParams(-2, dp(SETTINGS_ACTION_ROW_HEIGHT_DP)))
        }, LinearLayout.LayoutParams(-1, -2))
    }

    /** Rebuilt only when a link changes: the status ticker calls it every second. */
    private fun refreshPhoneLinks() {
        val card = phoneLinksCard ?: return
        val links = currentPhoneLinks()
        if (links == renderedPhoneLinks) return
        renderedPhoneLinks = links
        card.removeAllViews()
        fun line(text: String, icon: Int, on: Boolean) = card.addView(label(text, if (overviewTiles) 14 else 16,
            if (on) READY else MUTED).apply {
            val size = dp(20)
            compoundDrawablePadding = dp(SETTINGS_NOTE_GAP_DP)
            setCompoundDrawablesRelative(getDrawable(icon)?.mutate()?.apply {
                setTint(if (on) READY else MUTED)
                setBounds(0, 0, size, size)
            }, null, null, null)
            setPadding(0, dp(4), 0, dp(4))
        })
        val name = DiPlayPreferences.phoneName(this)
        links.bluetooth?.let { connected ->
            line(getString(if (connected) R.string.settings_phone_bluetooth_connected else R.string.settings_phone_bluetooth_disconnected, name),
                R.drawable.ic_dp_connection, connected)
        }
        // A cable only when one is in: its absence says nothing about wireless.
        if (links.usb) line(getString(R.string.settings_phone_usb_connected), R.drawable.ic_dp_usb, true)
        card.visibility = if (card.childCount == 0) View.GONE else View.VISIBLE
    }

    /** The session line under "CarPlay connected": its minutes change while the state does not. */
    private var sessionSummaryView: TextView? = null

    private fun currentSessionSummary(): String? {
        if (!CarPlayBackgroundSession.active) return null
        val since = CarPlayBackgroundSession.activeSinceMillis.takeIf { it > 0 } ?: return null
        val snapshot = CarPlayBackgroundSession.snapshot()
        val words = SessionSummary.Words(
            wireless = getString(R.string.settings_session_wireless),
            usb = getString(R.string.settings_session_usb),
            fps = { resources.getQuantityString(R.plurals.settings_session_fps, it, it) },
            underMinute = getString(R.string.settings_session_under_minute),
            minutes = getString(R.string.settings_session_minutes),
            hoursMinutes = getString(R.string.settings_session_hours_minutes),
        )
        return SessionSummary.line(words, CarPlayBackgroundSession.kind, snapshot?.width ?: 0, snapshot?.height ?: 0,
            android.os.SystemClock.elapsedRealtime() - since)
    }

    private fun refreshSessionSummary() {
        val view = sessionSummaryView ?: return
        val line = currentSessionSummary()
        view.visibility = if (line == null) View.GONE else View.VISIBLE
        if (line != null && view.text.toString() != line) view.text = line
    }

    private fun refreshReadiness() {
        val card = readinessCard ?: return
        val state = currentReadiness()
        if (state == renderedReadiness) { refreshSessionSummary(); return }
        renderedReadiness = state
        card.removeAllViews()
        sessionSummaryView = null
        val title = getString(when (state) {
            SettingsReadiness.SETUP_ERROR, SettingsReadiness.HOTSPOT_SETUP -> R.string.setup_needs_attention
            SettingsReadiness.CONNECTED -> R.string.carplay_connected
            SettingsReadiness.CONNECTING -> R.string.connecting_to_your_iphone
            SettingsReadiness.CHOOSE_IPHONE -> R.string.settings_choose_iphone_title
            SettingsReadiness.READY_WIRELESS, SettingsReadiness.READY_USB -> R.string.settings_ready_to_connect
        })
        val detail = when (state) {
            SettingsReadiness.SETUP_ERROR -> setupError.orEmpty()
            SettingsReadiness.HOTSPOT_SETUP -> getString(R.string.save_the_name_and_password_from_the_car_s_hotspot_settings)
            SettingsReadiness.CONNECTED -> getString(R.string.settings_ready_connected)
            SettingsReadiness.CONNECTING -> getString(R.string.settings_connecting_description)
            SettingsReadiness.CHOOSE_IPHONE -> getString(R.string.settings_choose_iphone_description)
            SettingsReadiness.READY_WIRELESS -> getString(R.string.settings_ready_wireless, DiPlayPreferences.phoneName(this))
            SettingsReadiness.READY_USB -> getString(R.string.settings_ready_usb)
        }
        val tint = when {
            state.needsAction -> WARNING
            state == SettingsReadiness.CONNECTED -> READY
            else -> TEXT
        }
        if (overviewTiles) {
            readinessStrip(card, state, title, detail, tint)
            return
        }
        card.addView(label(title, 22, tint, true))
        if (state == SettingsReadiness.CONNECTED) {
            sessionSummaryView = label("", 16, TEXT).apply {
                tag = OVERVIEW_SESSION_SUMMARY_TAG
                setPadding(0, dp(6), 0, 0)
            }.also(card::addView)
            refreshSessionSummary()
        }
        card.addView(label(detail, 15, MUTED).apply { setPadding(0, dp(6), 0, 0) })
        when (state) {
            SettingsReadiness.CHOOSE_IPHONE -> card.addView(button(getString(R.string.settings_choose_iphone_action), true) {
                choosePhone()
            }, matchButton(12, 56))
            SettingsReadiness.SETUP_ERROR, SettingsReadiness.HOTSPOT_SETUP -> card.addView(button(getString(R.string.open_connection_setup), true) {
                openConnectionSetupFromSettings()
            }, matchButton(12, 56))
            // The same action as the home page's main button.
            SettingsReadiness.READY_WIRELESS -> card.addView(button(getString(R.string.connect_phone), true) {
                connect(true, reason = "settings status")
            }, matchButton(12, 56))
            SettingsReadiness.CONNECTED, SettingsReadiness.CONNECTING -> card.addView(button(getString(R.string.open_carplay), true) {
                openProjection()
            }, matchButton(12, 56))
            // USB starts when the cable goes in: no button to press.
            SettingsReadiness.READY_USB -> Unit
        }
    }

    /** The readiness card as one line: state and detail on the start side, its action on the end side. */
    private fun readinessStrip(card: LinearLayout, state: SettingsReadiness, title: String, detail: String, tint: Int) {
        val texts = column()
        texts.addView(label(title, 16, tint, true))
        if (state == SettingsReadiness.CONNECTED) {
            sessionSummaryView = label("", 13, TEXT).apply { tag = OVERVIEW_SESSION_SUMMARY_TAG }.also(texts::addView)
            refreshSessionSummary()
        }
        texts.addView(label(detail, 13, MUTED).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        val action: Pair<Int, () -> Unit>? = when (state) {
            SettingsReadiness.CHOOSE_IPHONE -> R.string.settings_choose_iphone_action to { choosePhone() }
            SettingsReadiness.SETUP_ERROR, SettingsReadiness.HOTSPOT_SETUP ->
                R.string.open_connection_setup to { openConnectionSetupFromSettings() }
            SettingsReadiness.READY_WIRELESS -> R.string.connect_phone to { connect(true, reason = "settings status") }
            SettingsReadiness.CONNECTED, SettingsReadiness.CONNECTING -> R.string.open_carplay to { openProjection() }
            SettingsReadiness.READY_USB -> null
        }
        card.addView(row().apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
            action?.let { (text, run) ->
                addView(button(getString(text), true) { run() }.apply {
                    setPadding(dp(SETTINGS_BLOCK_GAP_DP * 2), 0, dp(SETTINGS_BLOCK_GAP_DP * 2), 0)
                }, LinearLayout.LayoutParams(-2, dp(SETTINGS_ACTION_ROW_HEIGHT_DP)).apply { marginStart = dp(16) })
            }
        }, LinearLayout.LayoutParams(-1, -2))
    }

    /**
     * Overview with the side menu: the state in one strip, five tiles for what a driver changes between trips,
     * the setup guide as a wide tile and the experiments as a strip. It fits the Monjaro window without scrolling.
     */
    private fun settingsOverviewTiles(content: LinearLayout) {
        val gap = dp(12)
        val status = row().apply { gravity = Gravity.CENTER_VERTICAL }
        val readiness = card().apply { setPadding(dp(20), dp(10), dp(16), dp(10)) }
        readinessCard = readiness
        renderedReadiness = null
        val links = card().apply { setPadding(dp(20), dp(8), dp(20), dp(8)); gravity = Gravity.CENTER_VERTICAL }
        phoneLinksCard = links
        renderedPhoneLinks = null
        status.addView(readiness, LinearLayout.LayoutParams(0, -1, 2f))
        status.addView(links, LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = gap })
        refreshReadiness()
        refreshPhoneLinks()
        content.addView(status, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = gap })
        val attention = card().apply { setPadding(dp(20), dp(10), dp(20), dp(10)) }
        attentionCard = attention
        renderedAttention = null
        refreshAttention()
        content.addView(attention, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = gap })

        val tiles = row()
        fun add(tile: View) = tiles.addView(tile, LinearLayout.LayoutParams(0, -1, 1f).apply {
            if (tiles.childCount > 0) marginStart = gap
        })
        val on = getString(R.string.overview_tile_on)
        val off = getString(R.string.overview_tile_off)
        add(overviewSwitchTile(R.drawable.ic_dp_automation, getString(R.string.connect_when_diplay_opens),
            DiPlayPreferences.autoConnect(this), on, off) { DiPlayPreferences.saveAutoConnect(this, it) })
        // The same switch, persistence and ADB request as on the Connection page; refreshed with the other ADB switches.
        add(overviewSwitchTile(R.drawable.ic_dp_car, getString(R.string.open_after_the_car_starts),
            AirPlayPersistence.loadAutoStartOnBoot(this), on, off, created = { switch ->
                switch.isEnabled = !adbSwitchChangePending
                adbSwitches[R.string.open_after_the_car_starts] = switch to { AirPlayPersistence.loadAutoStartOnBoot(this) }
            }) { enabled ->
            if (updatingAdbSwitches || adbSwitchChangePending) return@overviewSwitchTile
            val needsAdb = CarHotspotSettings.enabled(this) &&
                AirPlayPersistence.loadWirelessHotspotMode(this) == WirelessHotspotMode.MANUAL
            if (enabled && needsAdb) requestAdbSwitchChange(listOf(CarHotspotSetup.Permission.BOOT_LAUNCH)) {
                AirPlayPersistence.saveAutoStartOnBoot(this, true)
            } else AirPlayPersistence.saveAutoStartOnBoot(this, enabled)
        })
        add(overviewSwitchTile(R.drawable.ic_dp_display, getString(R.string.full_screen),
            AirPlayPersistence.loadHideTopBar(this) && AirPlayPersistence.loadHideBottomBar(this), on, off) { enabled ->
            AirPlayPersistence.saveHideTopBar(this, enabled)
            AirPlayPersistence.saveHideBottomBar(this, enabled)
            applyFullscreenMode()
        })
        val modes = DefaultConnectionMode.entries
        val modeNames = listOf(getString(R.string.default_connection_last_used),
            getString(R.string.default_connection_wireless), getString(R.string.default_connection_usb))
        add(overviewTile(R.drawable.ic_dp_connection, getString(R.string.default_connection_mode),
            modeNames[modes.indexOf(DiPlayPreferences.defaultConnectionMode(this))]) { value ->
            var pending = modes.indexOf(DiPlayPreferences.defaultConnectionMode(this))
            appDialogBuilder().setTitle(getString(R.string.default_connection_mode))
                .setSingleChoiceItems(modeNames.toTypedArray(), pending) { _, index -> pending = index }
                .setPositiveButton(getString(R.string.save)) { _, _ ->
                    DiPlayPreferences.saveDefaultConnectionMode(this, modes[pending])
                    value(modeNames[pending])
                }.setNegativeButton(getString(R.string.cancel), null).show()
                .also { styleDetailsDialog(it, appNight) }
        })
        fun attenuation() = getString(R.string.settings_navigation_attenuation_value,
            AirPlayPersistence.loadNavigationAudioAttenuationDb(this))
        add(overviewTile(R.drawable.ic_dp_audio, getString(R.string.settings_navigation_attenuation), attenuation()) { value ->
            val panel = column().apply { setPadding(dp(24), dp(8), dp(24), 0) }
            navigationAttenuationSlider(panel)
            appDialogBuilder().setView(panel).setPositiveButton(getString(R.string.close), null)
                .setOnDismissListener { value(attenuation()) }.show()
                .also { styleDetailsDialog(it, appNight) }
        })
        // The HUD shows the dashboard map's window: on means both, and turning it on turns that map on too.
        add(overviewSwitchTile(R.drawable.ic_dp_dashboard, getString(R.string.overview_tile_hud),
            AirPlayPersistence.loadClusterMapEnabled(this) && GeelyClusterMap.hudMode(this), on, off) { enabled ->
            logSettingChange(ExperimentKeys.HUD_MAP, enabled)
            GeelyClusterMap.saveHudMode(this, enabled)
            // Without a map stream in this session (the map was off) the HUD waits for the next connection.
            if (enabled && !AirPlayPersistence.loadClusterMapEnabled(this)) saveClusterMap(true, reason = "HUD tile")
            else if (GeelyClusterMap.switchHudLive(enabled)) markMapReshaped() else markReconnectNeeded()
        })
        content.addView(tiles, LinearLayout.LayoutParams(-1, dp(OVERVIEW_TILE_HEIGHT_DP)).apply { bottomMargin = gap })

        content.addView(setupGuideTile(), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = gap })
        content.addView(experimentsOnCard(Experiments.enabled(this, carMake()).size),
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = gap })
        // After a trip: is there a newer DiPlay, and the report for the developer.
        content.addView(row().apply {
            addView(updateStrip(), LinearLayout.LayoutParams(0, -2, 1f))
            addView(actionStrip(R.drawable.ic_dp_diagnostics, getString(R.string.overview_report_title),
                getString(R.string.save)) { saveReportToDownloads() },
                LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = gap })
        }, LinearLayout.LayoutParams(-1, -2))
    }

    /** A strip like the state's: an icon and a line on the start side, one button on the end side. */
    private fun actionStrip(icon: Int, text: String, action: String?, onClick: () -> Unit): LinearLayout = card().apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(20), dp(8), dp(12), dp(8))
        minimumHeight = dp(SETTINGS_ACTION_ROW_HEIGHT_DP + 16)
        addView(ImageView(this@DiPlayActivity).apply {
            setImageResource(icon)
            imageTintList = ColorStateList.valueOf(ACCENT)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(16) })
        addView(label(text, 14, TEXT, true).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, -2, 1f))
        action?.let {
            addView(button(it, false) { onClick() }.apply { setPadding(dp(20), 0, dp(20), 0) },
                LinearLayout.LayoutParams(-2, dp(SETTINGS_ACTION_ROW_HEIGHT_DP)).apply { marginStart = dp(12) })
        }
    }

    /** The installed version and what the last check found; the button checks, or opens the newer release. */
    private fun updateStrip(): LinearLayout {
        val current = GeelyUpdates.shownVersion(version())
        val release = availableUpdate
        return when {
            release != null -> actionStrip(R.drawable.ic_dp_about,
                getString(R.string.overview_update_available, current, release.tagName.removePrefix("v")),
                getString(R.string.update_bar_now)) { showUpdateWindow() }
            updateStage == UpdateStage.CHECKING -> actionStrip(R.drawable.ic_dp_about,
                getString(R.string.overview_update_current, current) + " · " + getString(R.string.update_checking), null) {}
            else -> actionStrip(R.drawable.ic_dp_about,
                getString(R.string.overview_update_current, current) + (updateMessage?.let { " · $it" } ?: ""),
                getString(R.string.update_check)) { checkForUpdates() }
        }
    }

    /** A tile: icon, a title of up to two lines and, at the bottom, its value and an optional [end] control. */
    private fun overviewTileFrame(icon: Int, title: String, value: String, end: View?): Pair<LinearLayout, TextView> {
        searchIndexSink?.add(title)
        val valueView = label(value, 12, MUTED).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val tile = card().apply {
            setPadding(dp(16), dp(14), dp(14), dp(12))
            isClickable = true
            isFocusable = true
            foreground = android.graphics.drawable.LayerDrawable(arrayOf(
                android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(RIPPLE), null, null),
                focusRing((layoutCornerRadius() * 1.35f / resources.displayMetrics.density).roundToInt())))
            addView(ImageView(this@DiPlayActivity).apply {
                setImageResource(icon)
                imageTintList = ColorStateList.valueOf(ACCENT)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(24), dp(24)))
            addView(View(this@DiPlayActivity), LinearLayout.LayoutParams(1, 0, 1f))
            addView(label(title, 14, TEXT, true).apply {
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            addView(row().apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(32)
                addView(valueView, LinearLayout.LayoutParams(0, -2, 1f))
                end?.let { addView(it, LinearLayout.LayoutParams(-2, -2)) }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        }
        return tile to valueView
    }

    /** A tile that opens a choice; [click] gets a setter for the value it shows, chevron kept. */
    private fun overviewTile(icon: Int, title: String, value: String, click: ((String) -> Unit) -> Unit): LinearLayout {
        val (tile, valueView) = overviewTileFrame(icon, title, "$value ›", null)
        tile.contentDescription = title
        tile.setOnClickListener { click { valueView.text = "$it ›" } }
        return tile
    }

    /** A tile with a switch: a tap anywhere on it flips the switch, which saves as the full control does. */
    private fun overviewSwitchTile(icon: Int, title: String, checked: Boolean, on: String, off: String,
                                   created: (Switch) -> Unit = {}, save: (Boolean) -> Unit): LinearLayout {
        val theme = SettingsTheme.card(palette)
        val switch = Switch(this).apply {
            isChecked = checked
            contentDescription = title
            SettingsWidgets.applyLargeSwitchStyle(this, theme.accent, theme.textSecondary, theme.accentTrack, theme.trackOff)
        }
        val (tile, valueView) = overviewTileFrame(icon, title, if (checked) on else off, switch)
        switch.setOnCheckedChangeListener { _, value ->
            valueView.text = if (value) on else off
            save(value)
        }
        tile.setOnClickListener { if (switch.isEnabled) switch.toggle() }
        created(switch)
        return tile
    }

    /** The setup guide as a wide tile, larger than the others: the way back when something no longer works. */
    private fun setupGuideTile(): LinearLayout = row().apply {
        searchIndexSink?.add(getString(R.string.setup_guide))
        background = rounded(RAIL_SELECTED, RAIL_SELECTED_BORDER)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(20), dp(14), dp(16), dp(14))
        contentDescription = getString(R.string.setup_guide)
        isClickable = true
        setOnClickListener { openSetupGuide(fromSettings = true) }
        addView(ImageView(this@DiPlayActivity).apply {
            setImageResource(R.drawable.ic_dp_controls)
            imageTintList = ColorStateList.valueOf(ACCENT)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(32), dp(32)).apply { marginEnd = dp(16) })
        addView(column().apply {
            addView(label(getString(R.string.setup_guide), 16, TEXT, true))
            addView(label(getString(if (carMake() == CarMake.GEELY) R.string.setup_guide_description_geely
                else R.string.setup_guide_description), 12, MUTED).apply { setPadding(0, dp(2), 0, 0) })
        }, LinearLayout.LayoutParams(0, -2, 1f))
        addView(button(getString(R.string.open), true) { openSetupGuide(fromSettings = true) }.apply {
            setPadding(dp(SETTINGS_BLOCK_GAP_DP * 2), 0, dp(SETTINGS_BLOCK_GAP_DP * 2), 0)
        }, LinearLayout.LayoutParams(-2, dp(SETTINGS_ACTION_ROW_HEIGHT_DP)).apply { marginStart = dp(16) })
    }

    private fun quickSettingsCard(): LinearLayout = card().also(::buildQuickSettings).also(::normalizeSpacing)

    /**
     * Settings a driver changes between trips, each with the same persistence as its full control. Five, one over
     * the usual four: the driver kept opening after the car starts here. CarPlay's day/night look is set once.
     */
    private fun buildQuickSettings(card: LinearLayout): Unit = card.run {
        toggle(this, getString(R.string.connect_when_diplay_opens),
            getString(R.string.settings_auto_connect_short),
            DiPlayPreferences.autoConnect(this@DiPlayActivity),
            details = getString(R.string.default_connection_description)) { DiPlayPreferences.saveAutoConnect(this@DiPlayActivity, it) }
        defaultConnectionModeChoice(this)
        toggle(this, getString(R.string.full_screen), getString(R.string.settings_full_screen_description),
            AirPlayPersistence.loadHideTopBar(this@DiPlayActivity) && AirPlayPersistence.loadHideBottomBar(this@DiPlayActivity)) { enabled ->
            AirPlayPersistence.saveHideTopBar(this@DiPlayActivity, enabled)
            AirPlayPersistence.saveHideBottomBar(this@DiPlayActivity, enabled)
            applyFullscreenMode()
        }
        // The same switch, persistence and ADB setup as on the Connection page.
        openAfterCarStartsToggle(this)
        navigationAttenuationSlider(this)
        Unit
    }

    /** Wireless, USB or the last used, on the Connection page and in quick settings. */
    private fun defaultConnectionModeChoice(card: LinearLayout) {
        val connectionModes = DefaultConnectionMode.entries
        choice(card, getString(R.string.default_connection_mode), listOf(
            getString(R.string.default_connection_last_used),
            getString(R.string.default_connection_wireless),
            getString(R.string.default_connection_usb)
        ), connectionModes.indexOf(DiPlayPreferences.defaultConnectionMode(this)), nextConnection = false) {
            DiPlayPreferences.saveDefaultConnectionMode(this, connectionModes[it])
        }
    }

    /** The hints' volume as a row button: its slider opens in a dialog, as from the Overview tile. */
    private fun navigationAttenuationButton(parent: LinearLayout) {
        val title = getString(R.string.settings_navigation_attenuation)
        fun summary() = getString(R.string.contrib_audio_home_choice_summary, title,
            getString(R.string.settings_navigation_attenuation_value, AirPlayPersistence.loadNavigationAudioAttenuationDb(this)))
        val control = button(summary(), false) {}
        control.setOnClickListener {
            val panel = column().apply { setPadding(dp(24), dp(8), dp(24), 0) }
            navigationAttenuationSlider(panel)
            appDialogBuilder().setView(panel).setPositiveButton(getString(R.string.close), null)
                .setOnDismissListener { control.text = summary() }.show()
                .also { styleDetailsDialog(it, appNight) }
        }
        parent.addView(control, matchButton(0, 60))
    }

    /** How far music drops under guidance; applies to a running session at once. Audio page and quick settings. */
    private fun navigationAttenuationSlider(card: LinearLayout) {
        val gainTitle = getString(R.string.settings_navigation_attenuation)
        val gainSlider = overlaySliderRow(
            gainTitle,
            (com.shilapi.xcertplay.media.NavigationAudioGain.MIN_DB..
                com.shilapi.xcertplay.media.NavigationAudioGain.MAX_DB).toList(),
            AirPlayPersistence.loadNavigationAudioAttenuationDb(this),
        ) { db -> getString(R.string.settings_navigation_attenuation_value, db) }
        gainSlider.slider.contentDescription = gainTitle + ": " +
            getString(R.string.settings_navigation_attenuation_value,
                AirPlayPersistence.loadNavigationAudioAttenuationDb(this))
        gainSlider.onSave = { db ->
            AirPlayPersistence.saveNavigationAudioAttenuationDb(this, db)
            CarPlayBackgroundSession.snapshot()?.sink?.setNavigationAttenuationDb(db)
            gainSlider.slider.contentDescription = gainTitle + ": " +
                getString(R.string.settings_navigation_attenuation_value, db)
        }
        card.addView(gainSlider)
    }

    private fun openSettingsCategory(category: SettingsCategory) {
        setSearchKeyboard(settingsSearchBox, false)
        clearSettingsSearchState()
        settingsCategory = category
        render()
    }

    private fun settingsSectionHeading(title: Int) = label(getString(title), 22, TEXT, true).apply {
        setPadding(0, 0, 0, dp(10))
    }

    private fun settingsSummaryCard(category: SettingsCategory, summary: String): LinearLayout = card().apply {
        val warning = category == SettingsCategory.EXPERIMENTS
        setPadding(dp(24), dp(10), dp(24), dp(10))
        isClickable = true
        isFocusable = true
        foreground = android.graphics.drawable.LayerDrawable(arrayOf(
            android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(RIPPLE), null, null),
            focusRing((layoutCornerRadius() * 1.35f / resources.displayMetrics.density).roundToInt())))
        contentDescription = getString(R.string.settings_open_category, settingsCategoryTitle(category))
        addView(row().apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(ImageView(this@DiPlayActivity).apply {
                setImageResource(settingsCategoryIcon(category))
                imageTintList = ColorStateList.valueOf(if (warning) WARNING else ACCENT)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(20) })
            addView(column().apply {
                addView(label(settingsCategoryTitle(category), 17, if (warning) WARNING else TEXT, true))
                addView(label(summary, 13, MUTED).apply { setPadding(0, dp(3), 0, 0) })
            }, LinearLayout.LayoutParams(0, -2, 1f))
        })
        setOnClickListener { openSettingsCategory(category) }
    }

    /** Overview's note that [count] experiments are on; a tap opens their page. */
    private fun experimentsOnCard(count: Int): LinearLayout = card().apply {
        val text = if (count > 0) getString(R.string.settings_overview_experiments_on, count)
            else getString(R.string.settings_experiments)
        setPadding(dp(24), dp(10), dp(24), dp(10))
        isClickable = true
        isFocusable = true
        foreground = android.graphics.drawable.LayerDrawable(arrayOf(
            android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(RIPPLE), null, null),
            focusRing((layoutCornerRadius() * 1.35f / resources.displayMetrics.density).roundToInt())))
        contentDescription = text
        tag = OVERVIEW_EXPERIMENTS_ON_TAG
        addView(row().apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(ImageView(this@DiPlayActivity).apply {
                setImageResource(R.drawable.ic_dp_experiments)
                imageTintList = ColorStateList.valueOf(WARNING)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(20) })
            addView(label(text, 17, WARNING, true), LinearLayout.LayoutParams(0, -2, 1f))
            addView(ImageView(this@DiPlayActivity).apply {
                setImageResource(R.drawable.ic_dp_chevron)
                imageTintList = ColorStateList.valueOf(WARNING)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(24), dp(24)))
        })
        setOnClickListener { openSettingsCategory(SettingsCategory.EXPERIMENTS) }
    }

    private fun settingsPageTitle(content: LinearLayout, title: String, subtitle: String) {
        content.addView(label(title, if (isExpandedSettingsLayout) 34 else 26, TEXT, true))
        content.addView(label(subtitle, 16, MUTED).apply { setPadding(0, dp(6), 0, dp(20)) })
    }

    private fun connectionSettings(content: LinearLayout) {
        settingsPageTitle(content, getString(R.string.connection), getString(R.string.settings_connection_summary))
        renderSections(content, SettingsInformationArchitecture.sectionsByCategory.getValue(SettingsCategory.CONNECTION))
    }

    private fun displaySettings(content: LinearLayout) {
        settingsPageTitle(content, getString(R.string.settings_display), getString(R.string.settings_display_summary))
        renderSections(content, SettingsInformationArchitecture.sectionsByCategory.getValue(SettingsCategory.DISPLAY))
    }

    private fun nightModeLabels() = CarPlayNightMode.entries.map { mode ->
        getString(when (mode) {
            CarPlayNightMode.SYSTEM -> R.string.carplay_night_system
            CarPlayNightMode.AMBIENT -> R.string.carplay_night_ambient
            CarPlayNightMode.DAY -> R.string.carplay_night_day
            CarPlayNightMode.NIGHT -> R.string.carplay_night_night
            CarPlayNightMode.SCHEDULE -> R.string.carplay_night_schedule
        })
    }

    private fun audioSettings(content: LinearLayout) {
        settingsPageTitle(content, getString(R.string.audio), getString(R.string.settings_audio_summary))
        renderSections(content, SettingsInformationArchitecture.sectionsByCategory.getValue(SettingsCategory.AUDIO))
    }

    private fun navigationSettings(content: LinearLayout) {
        settingsPageTitle(content, getString(R.string.settings_navigation), getString(R.string.settings_navigation_summary))
        renderSections(content, SettingsInformationArchitecture.sectionsByCategory.getValue(SettingsCategory.NAVIGATION))
    }

    private fun vehicleSettings(content: LinearLayout) {
        settingsPageTitle(content, getString(R.string.settings_vehicle), getString(R.string.settings_vehicle_summary))
        renderSections(content, SettingsInformationArchitecture.sectionsByCategory.getValue(SettingsCategory.VEHICLE))
        // The dashboard map and the other car-specific features under test live in Experiments.
        section(content, getString(R.string.settings_experiments), R.drawable.ic_dp_experiments) { card ->
            card.addView(label(getString(R.string.settings_vehicle_description), 16, MUTED))
            card.addView(button(getString(R.string.settings_open_experiments), false) {
                openSettingsCategory(SettingsCategory.EXPERIMENTS)
            }, matchButton(14, 56))
        }
    }

    private fun diagnosticsSettings(content: LinearLayout) {
        settingsPageTitle(content, getString(R.string.diagnostics), getString(R.string.settings_diagnostics_summary))
        renderSections(content, SettingsInformationArchitecture.sectionsByCategory.getValue(SettingsCategory.DIAGNOSTICS))
    }

    internal data class SettingsSearchResult(val title: String, val category: SettingsCategory)

    // Renders every category into a detached view and records what the builders label.
    // render() afterwards replaces every widget reference those detached builds assigned.
    // ponytail: indexes the default state only; controls behind an expander (vehicle data) are not found.
    private fun buildSettingsSearchIndex(): List<SettingsSearchResult> {
        val selected = settingsCategory
        // Category names first, so a card that only links to a category cannot claim its name.
        val index = SettingsCategory.entries.associateByTo(linkedMapOf(), ::settingsCategoryTitle)
        try {
            for (category in SettingsCategory.entries.filter { it != SettingsCategory.OVERVIEW } + SettingsCategory.OVERVIEW) {
                settingsCategory = category
                val titles = mutableListOf(settingsCategoryTitle(category))
                searchIndexSink = titles
                settingsCategoryContent(column())
                titles.forEach { index.putIfAbsent(it, category) }
            }
        } finally {
            searchIndexSink = null
            settingsCategory = selected
        }
        render()
        return index.map { SettingsSearchResult(it.key, it.value) }
    }

    private fun searchSettings(index: List<SettingsSearchResult>, query: String): List<SettingsSearchResult> {
        val words = query.trim().lowercase(Locale.getDefault()).split(Regex("\\s+")).filter(String::isNotEmpty)
        if (words.isEmpty()) return emptyList()
        return index.filter { result ->
            val haystack = "${result.title} ${settingsCategoryTitle(result.category)}".lowercase(Locale.getDefault())
            words.all(haystack::contains)
        }
    }

    private fun openSearchResult(result: SettingsSearchResult) {
        setSearchKeyboard(settingsSearchBox, false)
        clearSettingsSearchState()
        openSettingsCategory(result.category)
        fun find(title: String) = rootScroll?.let { scroll ->
            descendants(scroll).filterIsInstance<TextView>().firstOrNull {
                it.text.toString() == title || it.text.startsWith(title + VALUE_SEPARATOR) ||
                    it.contentDescription?.toString() == title
            }
        }
        fun find() = find(result.title) ?: getString(R.string.settings_hud_window)
            .takeIf { HUD_WINDOW_SETTINGS.any { inside -> getString(inside) == result.title } }?.let(::find)
        var match = find() ?: return
        val folded = generateSequence<View>(match) { it.parent as? View }
            .firstOrNull { it.tag is ConnectionGroup && it.visibility == View.GONE }
        if (folded != null) {
            expandedConnectionGroups += folded.tag as ConnectionGroup
            // render() builds a new page: look the setting up again in it.
            render()
            match = find() ?: return
        }
        val scroll = rootScroll ?: return
        val target = generateSequence<View>(match) { it.parent as? View }.firstOrNull { it.isClickable } ?: match
        scroll.doOnLayout {
            var top = 0
            var view: View? = target
            while (view != null && view !== scroll) { top += view.top; view = view.parent as? View }
            scroll.smoothScrollTo(0, (top - dp(24)).coerceAtLeast(0))
            target.requestFocus()
            target.isPressed = true
            handler.postDelayed({ target.isPressed = false }, SEARCH_HIGHLIGHT_MILLIS)
        }
    }

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (i in 0 until view.childCount) yieldAll(descendants(view.getChildAt(i)))
    }

    /**
     * The settings header search box; matches drop down under it as the driver types.
     * The index is built before expanding the field, so typing keeps the same editor
     * and keyboard input connection.
     */
    private fun settingsSearchField(compact: Boolean): EditText = SettingsSearchEditText(this).apply {
        settingsSearchBox = this
        setSingleLine()
        hint = getString(R.string.settings_search_hint)
        contentDescription = getString(R.string.settings_search)
        textSize = if (compact) 16f else 18f
        setTextColor(TEXT)
        setHintTextColor(MUTED)
        // The editor scrolls long text sideways and its drawing canvas scrolls with it, but Android
        // draws the background unscrolled. The icon and focus ring live there, so they stay put
        // without compensating for scroll or for the text's vertical centring.
        val iconSize = headerIconSize(compact)
        val icon = getDrawable(R.drawable.ic_dp_search)?.mutate()?.apply { setTint(MUTED) }
        background = android.graphics.drawable.LayerDrawable(
            listOfNotNull(buttonShape(BUTTON, BORDER), icon, buttonFocusRing()).toTypedArray(),
        ).apply {
            if (icon != null) {
                setLayerGravity(1, Gravity.START or Gravity.CENTER_VERTICAL)
                setLayerSize(1, iconSize, iconSize)
                setLayerInsetRelative(1, dp(16), 0, 0, 0)
            }
        }
        gravity = Gravity.CENTER_VERTICAL or Gravity.START
        includeFontPadding = false
        setPaddingRelative(dp(16) + if (icon != null) iconSize + dp(10) else 0, 0, dp(16), 0)
        inputType = android.text.InputType.TYPE_CLASS_TEXT
        // Landscape head units would otherwise cover the results with a full-screen editor.
        imeOptions = android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI or
            android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
        // Touch focus waits for a tap, so opening settings never focuses the box or raises the keyboard.
        isFocusableInTouchMode = settingsSearchRestoreFocus
        setText(settingsSearchQuery)
        setSelection(text.length)
        setOnClickListener {
            if (!isFocusableInTouchMode) {
                isFocusableInTouchMode = true
                requestFocus()
                setSearchKeyboard(this, true)
            }
            showSettingsSearchResults()
        }
        setOnFocusChangeListener { _, focused -> if (focused) showSettingsSearchResults() }
        setOnEditorActionListener { _, actionId, event ->
            val search = actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH ||
                event?.keyCode == KeyEvent.KEYCODE_ENTER
            if (!search) return@setOnEditorActionListener false
            if (event == null || event.action == KeyEvent.ACTION_DOWN) settingsSearchResults().firstOrNull()?.let(::openSearchResult)
            true
        }
        doAfterTextChanged { onSettingsSearchChanged(this) }
        // The keyboard resizes the window, not this field, so follow window layouts. A listener added
        // here would join the window's observer and outlive every rebuilt field; register it only
        // while this field is attached.
        val followWindow = android.view.ViewTreeObserver.OnGlobalLayoutListener {
            if (settingsSearchBox === this && settingsSearchPopup?.isShowing == true) {
                positionSettingsSearchResults(this, settingsSearchPopup!!)
            }
        }
        addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = view.viewTreeObserver.addOnGlobalLayoutListener(followWindow)
            override fun onViewDetachedFromWindow(view: View) = view.viewTreeObserver.removeOnGlobalLayoutListener(followWindow)
        })
        if (settingsSearchRestoreFocus) {
            settingsSearchRestoreFocus = false
            post {
                if (settingsSearchBox !== this) return@post
                requestFocus()
                setSearchKeyboard(this, true)
                showSettingsSearchResults()
            }
        }
    }

    private fun onSettingsSearchChanged(box: EditText) {
        if (box !== settingsSearchBox) return
        settingsSearchQuery = box.text.toString()
        if (settingsSearchQuery.isEmpty()) {
            // Keep this search's index when the query is cleared. Closing search invalidates it.
            settingsSearchPopup?.dismiss()
            return
        }
        if (settingsSearchIndex != null) {
            showSettingsSearchResults()
            return
        }
        if (settingsSearchIndexing) return
        settingsSearchIndexing = true
        // Not from inside the text watcher: indexing replaces this box.
        handler.post {
            settingsSearchIndexing = false
            if (page != "settings" || settingsSearchQuery.isEmpty() || settingsSearchIndex != null) return@post
            settingsSearchRestoreFocus = true
            settingsSearchIndex = buildSettingsSearchIndex()
        }
    }

    private fun settingsSearchResults(): List<SettingsSearchResult> =
        settingsSearchIndex?.let { searchSettings(it, settingsSearchQuery) }.orEmpty()

    private fun showSettingsSearchResults() {
        val box = settingsSearchBox ?: return
        if (settingsSearchIndex == null || settingsSearchQuery.isBlank() || !box.isAttachedToWindow) {
            settingsSearchPopup?.dismiss()
            return
        }
        val results = settingsSearchResults()
        val list = column().apply { setPadding(dp(8), dp(8), dp(8), dp(8)) }
        if (results.isEmpty()) {
            list.addView(label(getString(R.string.settings_search_empty), 15, MUTED).apply {
                setPadding(dp(12), dp(12), dp(12), dp(12))
            })
        }
        results.forEach { list.addView(settingsSearchRow(it)) }
        val existing = settingsSearchPopup?.takeIf { it.isShowing }
        val scroll = (existing?.contentView as? ScrollView) ?: ScrollView(this)
        scroll.removeAllViews()
        scroll.addView(list)
        if (existing != null) {
            positionSettingsSearchResults(box, existing)
            return
        }
        settingsSearchPopup = PopupWindow(scroll, box.width, 0, false).apply {
            setBackgroundDrawable(rounded(SURFACE, BORDER))
            elevation = dp(8).toFloat()
            // Tapping elsewhere closes the list and keeps the query; tapping the box reopens it.
            isOutsideTouchable = true
            inputMethodMode = PopupWindow.INPUT_METHOD_NEEDED
            // The list is placed in screen coordinates. Android 10 made this call public; before it the
            // same switch is setLayoutInScreenEnabled, and calling the new name stops the app.
            if (Build.VERSION.SDK_INT >= 29) setIsLaidOutInScreen(true)
            else runCatching {
                PopupWindow::class.java.getMethod("setLayoutInScreenEnabled", Boolean::class.javaPrimitiveType)
                    .invoke(this, true)
            }
            positionSettingsSearchResults(box, this)
        }
    }

    private fun positionSettingsSearchResults(box: EditText, popup: PopupWindow) {
        val visible = android.graphics.Rect()
        box.getWindowVisibleDisplayFrame(visible)
        val location = IntArray(2)
        box.getLocationOnScreen(location)
        val top = location[1] + box.height + dp(SETTINGS_SEARCH_RESULTS_GAP_DP)
        val width = minOf(box.width, visible.width())
        val maxHeight = minOf(
            visible.bottom - top,
            dp(if (resources.configuration.screenHeightDp < 600)
                SETTINGS_SEARCH_RESULTS_SHORT_HEIGHT_DP else SETTINGS_SEARCH_RESULTS_HEIGHT_DP),
        )
        // Never let Android flip the list above its anchor and cover the field.
        if (width <= 0 || maxHeight <= 0) {
            popup.dismiss()
            return
        }
        val left = location[0].coerceIn(visible.left, visible.right - width)
        val content = popup.contentView
        content.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(maxHeight, View.MeasureSpec.AT_MOST))
        val height = content.measuredHeight.coerceIn(1, maxHeight)
        if (popup.isShowing) {
            popup.update(left, top, width, height)
        } else {
            popup.width = width
            popup.height = height
            popup.showAtLocation(box.rootView, Gravity.TOP or Gravity.LEFT, left, top)
        }
    }

    private fun settingsSearchRow(result: SettingsSearchResult): View = column().apply {
        val category = settingsCategoryTitle(result.category)
        isClickable = true
        isFocusable = true
        contentDescription = "${result.title}, $category"
        foreground = android.graphics.drawable.LayerDrawable(arrayOf(
            android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(RIPPLE), null, null), focusRing(12)))
        minimumHeight = dp(56)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(12), dp(8), dp(12), dp(8))
        addView(label(result.title, 17, TEXT, true))
        addView(label(category, 13, MUTED))
        setOnClickListener { openSearchResult(result) }
    }

    private fun closeSettingsSearch() {
        val box = settingsSearchBox
        setSearchKeyboard(box, false)
        clearSettingsSearchState()
        box?.clearFocus()
        render()
        descendants(window.decorView).firstOrNull { it.tag == SETTINGS_SEARCH_BUTTON_TAG }?.requestFocus()
    }

    private fun clearSettingsSearchState() {
        settingsSearchQuery = ""
        settingsSearchExpanded = false
        settingsSearchIndex = null
        settingsSearchRestoreFocus = false
        settingsSearchPopup?.dismiss()
    }

    private fun setSearchKeyboard(view: View?, show: Boolean) {
        view ?: return
        val keyboard = getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
        if (show) keyboard.showSoftInput(view, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
        else keyboard.hideSoftInputFromWindow(view.windowToken, 0)
    }

    private fun renderSections(
        content: LinearLayout,
        sections: Set<SettingsSection>,
    ) {
        val previous = settingsSectionFilter
        settingsSectionFilter = sections
        try {
            allSettingsSections(content)
        } finally {
            settingsSectionFilter = previous
        }
    }

    private fun allSettingsSections(content: LinearLayout) {
        filteredSection(content, SettingsSection.CARPLAY_CONTROLS,
            getString(R.string.carplay_controls), R.drawable.ic_dp_controls) { card ->
            val gestureFingers = listOf(0, AirPlayPersistence.QUICK_MENU_DOUBLE_TAP, 2, 3)
            choice(card, getString(R.string.settings_gesture_fingers_label),
                gestureFingers.map {
                    when (it) {
                        0 -> getString(R.string.settings_gesture_disabled)
                        AirPlayPersistence.QUICK_MENU_DOUBLE_TAP -> getString(R.string.settings_gesture_double_tap_option)
                        else -> getString(R.string.settings_gesture_fingers_option, it)
                    }
                },
                gestureFingers.indexOf(AirPlayPersistence.loadSettingsGestureFingers(this)).coerceAtLeast(0),
                nextConnection = false) {
                AirPlayPersistence.saveSettingsGestureFingers(this, gestureFingers[it])
            }
            card.addView(label(getString(R.string.settings_gesture_fingers_hint), 14, MUTED).apply {
                setPadding(0, dp(10), 0, 0)
            })
        }
        filteredSection(content, SettingsSection.WHEEL_KEYS,
            getString(R.string.settings_wheel_keys), R.drawable.ic_dp_controls, ::wheelKeysSettings)
        filteredSection(content, SettingsSection.CONNECTION_SETUP,
            getString(R.string.connection_setup), R.drawable.ic_dp_connection) { card ->
            card.addView(label(getString(R.string.choose_how_to_connect_follow_the_setup_steps_and_save_your), 16, MUTED))
            card.addView(button(getString(R.string.open_connection_setup), false, ::openConnectionSetupFromSettings), matchButton(12, 60))
            // CH341 chosen but not plugged in: CarPlay cannot connect, and its own menu cannot be reached (#696).
            if (AirPlayPersistence.loadMfiTarget(this) == MfiTarget.USB_CH341 && !ch341Attached()) {
                card.addView(label(getString(R.string.settings_mfi_ch341_missing), 14, WARNING).apply {
                    setPadding(0, dp(SETTINGS_NOTE_GAP_DP), 0, 0)
                })
                card.addView(button(getString(R.string.settings_mfi_use_built_in), false) { saveMfiTarget(MfiTarget.LOCAL) },
                    matchButton(8, 56))
            }
        }
        filteredSection(content, SettingsSection.DIAGNOSTICS,
            getString(R.string.diagnostics), R.drawable.ic_dp_diagnostics) { card ->
            exportButton = button(if (exportInProgress) getString(R.string.saving_report) else getString(R.string.save_diagnostic_report), false) {
                saveReportToDownloads()
            }.apply { isEnabled = !exportInProgress }
            val reportButtons = listOf(exportButton!!,
                button(getString(R.string.choose_save_location), false) { chooseReportDestination() },
                button(getString(R.string.settings_report_on_phone), false) { openBackup(SettingsCategory.DIAGNOSTICS) })
            // One row on a wide screen, so the page fits the head unit without scrolling (2026-12-15).
            if (isExpandedSettingsLayout) card.addView(row().apply {
                reportButtons.forEachIndexed { index, it ->
                    addView(it, LinearLayout.LayoutParams(0, dp(60), 1f).apply { if (index > 0) marginStart = dp(CONTROL_GAP_DP) })
                }
            }, matchButton(10, 60))
            else reportButtons.forEach { card.addView(it, matchButton(10, 60)) }
            val destination = getString(R.string.reports_save_to_downloads_diplay)
            card.addView(label(destination + getString(R.string.nothing_is_sent_automatically_protocol_payloads_and_creden), 14, MUTED).apply { setPadding(0, dp(12), 0, 0) })
            toggle(card, getString(R.string.settings_fps_counter), getString(R.string.settings_fps_counter_short),
                AirPlayPersistence.loadFpsCounter(this),
                details = getString(R.string.settings_fps_counter_description)) { AirPlayPersistence.saveFpsCounter(this, it) }
            detailedLogControls(card)
        }
        // Folded groups like wireless and USB (2026-12-15); the group header carries each card's title.
        connectionGroup(content, ConnectionGroup.AUTOMATIC) { group ->
        filteredSection(group, SettingsSection.AUTOMATIC_CONNECTION, "", null) { card ->
            // How to connect first, then the two switches for when.
            defaultConnectionModeChoice(card)
            toggle(card, getString(R.string.connect_when_diplay_opens), getString(R.string.settings_auto_connect_short),
                DiPlayPreferences.autoConnect(this), details = getString(R.string.default_connection_description)) {
                DiPlayPreferences.saveAutoConnect(this, it)
            }
            openAfterCarStartsToggle(card, withEarlyStart = true)
            earlyStartControls(card)
        }
        }
        connectionGroup(content, ConnectionGroup.REPAIR) { group ->
            filteredSection(group, SettingsSection.CONNECTION_REPAIR, "", null, ::connectionRepairControls)
        }
        // Under the setup card and automatic connection: wireless first and open, USB folded.
        connectionGroup(content, ConnectionGroup.WIRELESS) { group ->
            // One card: the iPhone over Bluetooth, then the car hotspot when that is the mode.
            val withHotspot = systemHotspotShown()
            filteredSection(group, SettingsSection.WIRELESS_CONNECTION,
                getString(if (withHotspot) R.string.settings_wireless_iphone_and_hotspot else R.string.settings_wireless_iphone),
                R.drawable.ic_dp_connection) { card ->
                toggle(card, getString(R.string.connect_when_iphone_bluetooth_connects),
                    getString(R.string.settings_bluetooth_autostart_short),
                    DiPlayPreferences.connectOnPhoneBluetooth(this),
                    details = getString(R.string.connect_when_iphone_bluetooth_connects_description)) { enabled ->
                    DiPlayPreferences.saveConnectOnPhoneBluetooth(this, enabled)
                    if (enabled && Build.VERSION.SDK_INT >= 31 &&
                        checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                        bluetoothAutoConnectPermission.launch(Manifest.permission.BLUETOOTH_CONNECT)
                    } else if (enabled && DiPlayPreferences.phoneAddress(this) == null) choosePhone()
                }
                val phone = DiPlayPreferences.phoneAddress(this)?.let { DiPlayPreferences.phoneName(this) }
                inlineActionRow(card, phone?.let { getString(R.string.settings_phone_chosen, it) }
                    ?: getString(R.string.settings_phone_none), if (phone == null) WARNING else TEXT,
                    getString(if (phone == null) R.string.settings_phone_choose else R.string.settings_phone_change),
                    searchTitle = getString(R.string.choose_iphone)) { choosePhone() }
                if (withHotspot) systemHotspotSection(card)
            }
            // In Connection since 1.5.0: it decides which link the iPhone's calls take while CarPlay runs.
            filteredSection(group, SettingsSection.CAR_BLUETOOTH,
                getString(R.string.settings_car_bluetooth), R.drawable.ic_dp_car, ::carBluetoothControls)
        }
        connectionGroup(content, ConnectionGroup.USB) { group ->
            filteredSection(group, SettingsSection.USB_CONNECTION,
                getString(R.string.settings_usb_access_charging), R.drawable.ic_dp_usb) { card ->
                val autoConfirmActive = UsbPermissionSetup.Permission.ACCESSIBILITY.granted(this)
                toggle(
                    card,
                    getString(R.string.usb_auto_confirm_title),
                    getString(R.string.settings_usb_auto_confirm_short),
                    autoConfirmActive, details = getString(R.string.usb_auto_confirm_subtitle),
                ) { enabled ->
                    if (enabled) promptEnableUsbAutoConfirm()
                    else {
                        if (!UsbAutoConfirmService.openSettings(this)) toast(getString(R.string.wheel_keys_no_settings))
                        render()
                    }
                }
                if (!autoConfirmActive) {
                    card.addView(
                        button(
                            getString(R.string.btn_auto_apply_permissions),
                            true,
                        ) {
                            autoApplyPermissions()
                        },
                        matchButton(8, 54),
                    )
                } else {
                    card.addView(label(getString(R.string.usb_auto_confirm_active_hint), 14, READY).apply {
                        setPadding(0, dp(4), 0, dp(8))
                    })
                }
                val currents = UsbChargingCurrent.entries
                choice(card, getString(R.string.settings_usb_charging), listOf(
                    getString(R.string.settings_usb_charging_normal),
                    getString(R.string.settings_usb_charging_reduced),
                    getString(R.string.settings_usb_charging_low),
                ), currents.indexOf(AirPlayPersistence.loadUsbChargingCurrent(this)), nextConnection = false) {
                    AirPlayPersistence.saveUsbChargingCurrent(this, currents[it])
                    if (!AirPlayPersistence.loadWirelessEnabled(this)) markReconnectNeeded()
                }
                card.addView(detailedNote(getString(R.string.settings_usb_charging_short),
                    getString(R.string.settings_usb_charging_description), 14))
            }
            // Only for drivers with a CH341 adapter: plugged in now, or chosen before. The adapter is USB.
            if (mfiChoiceNeeded()) filteredSection(group, SettingsSection.MFI_CERTIFICATE,
                getString(R.string.mfi_certificate_signing_target), R.drawable.ic_dp_usb) { card ->
                val mfiTargets = listOf(MfiTarget.LOCAL, MfiTarget.USB_CH341)
                choice(card, getString(R.string.mfi_certificate_signing_target), listOf(
                    getString(R.string.local_offline),
                    getString(R.string.usb_ch341),
                ), mfiTargets.indexOf(AirPlayPersistence.loadMfiTarget(this))) { index -> saveMfiTarget(mfiTargets[index]) }
                card.addView(detailedNote(getString(R.string.settings_mfi_target_short),
                    getString(R.string.settings_mfi_target_description), 14))
            }
        }
        filteredSection(content, SettingsSection.DISPLAY_AND_PERFORMANCE,
            getString(R.string.display_and_performance), R.drawable.ic_dp_display) { card ->
            val appearances = AppAppearance.entries
            val nightModes = CarPlayNightMode.entries
            val nightMode = AirPlayPersistence.loadCarPlayNightMode(this)
            val ambientControls = column().apply {
                visibility = if (nightMode == CarPlayNightMode.AMBIENT) View.VISIBLE else View.GONE
            }
            val scheduleControls = column().apply {
                visibility = if (nightMode == CarPlayNightMode.SCHEDULE) View.VISIBLE else View.GONE
            }
            // DiPlay's look and CarPlay's day/night: one row on a wide screen (2026-12-15), their notes under it.
            sideBySide(card, { column ->
            choice(
                column,
                getString(R.string.settings_app_appearance),
                listOf(
                    getString(R.string.settings_app_appearance_dark),
                    getString(R.string.settings_app_appearance_light),
                    getString(R.string.settings_app_appearance_auto),
                ),
                appearances.indexOf(AirPlayPersistence.loadAppAppearance(this)),
                nextConnection = false,
            ) { index ->
                AirPlayPersistence.saveAppAppearance(this, appearances[index])
                rememberLaunchAppearance()
                handler.post { checkForAppearanceChange() }
            }
            column.addView(detailedNote(getString(R.string.settings_app_appearance_short),
                getString(R.string.settings_app_appearance_description), 14))
            }, { column ->
            choice(
                column,
                getString(R.string.carplay_night_mode),
                nightModeLabels(),
                nightModes.indexOf(nightMode),
                nextConnection = false,
            ) { index ->
                AirPlayPersistence.saveCarPlayNightMode(this, nightModes[index])
                ambientControls.visibility = if (nightModes[index] == CarPlayNightMode.AMBIENT) View.VISIBLE else View.GONE
                scheduleControls.visibility = if (nightModes[index] == CarPlayNightMode.SCHEDULE) View.VISIBLE else View.GONE
                handler.post(::checkForAppearanceChange)
            }
            val sentenceSeparator = if (resources.configuration.locales[0].language == "zh") "" else " "
            // One line under the row, the rest behind "i" (2026-12-15): it was three lines under a half-width button.
            column.addView(detailedNote(getString(R.string.carplay_night_short), getString(R.string.carplay_night_hint) +
                sentenceSeparator + getString(R.string.carplay_night_time_note), 14).apply {
                setPadding(0, 0, 0, dp(18))
            })
            })
            ambientControls.addView(label(getString(R.string.carplay_night_ambient_hint), 14, MUTED).apply {
                setPadding(0, 0, 0, dp(18))
            })
            ambientLightThresholdControl(ambientControls)
            nightDelaySettingControl(ambientControls, R.string.ambient_delay_title, R.string.ambient_delay_hint,
                0..60, 2, R.string.ambient_delay_summary, { AirPlayPersistence.loadAmbientDelaySeconds(this) },
                save = { AirPlayPersistence.saveAmbientDelaySeconds(this, it) })
            card.addView(ambientControls)
            scheduleControls.addView(label(getString(R.string.carplay_night_schedule_hint), 14, MUTED).apply {
                setPadding(0, 0, 0, dp(18))
            })
            scheduleTimeControl(scheduleControls, start = true)
            scheduleTimeControl(scheduleControls, start = false)
            card.addView(scheduleControls)
            card.addView(button(getString(R.string.picture_adjustments), false) {
                OwnScreenStart.start(this, CarPlayScreen.intent(this)
                    .putExtra("picture_controls", true).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
            }, matchButton(0, 56).apply { bottomMargin = dp(24) })
            // Size, resolution and frame rate: one row on a wide screen (2026-12-15), one note under all three. The
            // iPhone takes all three only when a session starts; the reconnect bar offers to apply them at once.
            sideBySide(card, ::carPlaySizeControl, { column ->
                resolutionSettingControl(
                    column, R.string.resolution, R.string.custom_resolution_hint,
                    CarPlayDisplayScale.MIN_PERCENT..CarPlayDisplayScale.MAX_PERCENT, 100,
                    R.string.custom_resolution_summary,
                    { AirPlayPersistence.loadDisplayScalePercent(this) }, nextConnection = true,
                    save = { AirPlayPersistence.saveDisplayScalePercent(this, it) },
                )
            }, { column ->
                frameRateControl(column)
                column.addView(detailedNote(getString(R.string.settings_picture_note),
                    getString(R.string.settings_picture_note_details), 14))
            }, joined = 3)
            // DiPlay's own text size, beside CarPlay's size and resolution so the two are not mistaken for each
            // other (2026-12-15: it sat at the end of the card, its note far below the row).
            // Laid out as the row above, so its note sits as near its button.
            sideBySide(card, { column ->
                column.addView(button("${getString(R.string.settings_interface_size)} · ${InterfaceSize.displayName(this, InterfaceSize.preference(this))}", false) {
                    InterfaceSize.showPicker(this)
                }, matchButton(0, 60))
                column.addView(detailedNote(getString(R.string.settings_interface_size_short),
                    getString(R.string.settings_interface_size_hint), 14))
            })
            // Safe at its default: on for ECARX head units, where the Monjaro decoded HEVC faster, off elsewhere.
            toggle(card, getString(R.string.efficient_video), getString(R.string.settings_hevc_short), AirPlayPersistence.loadHevcEnabled(this),
                details = getString(R.string.settings_hevc_details)) {
                AirPlayPersistence.saveHevcEnabled(this, it)
                markReconnectNeeded()
                render()
            }
            // The host reads this one from Android 10 on; the row is here while HEVC itself is on.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && AirPlayPersistence.loadHevcEnabled(this)) {
                toggle(card, getString(R.string.hevc_software_decoder), getString(R.string.settings_hevc_software_short),
                    AirPlayPersistence.loadHevcSoftwareDecoderEnabled(this)) {
                    AirPlayPersistence.saveHevcSoftwareDecoderEnabled(this, it)
                    markReconnectNeeded()
                }
            }
            // Both on by default on a Geely head unit, off elsewhere (AirPlayPersistence); out of Experiments in 1.4.0.
            // The video view is chosen when the host starts a session, so it waits for the next connection.
            toggle(card, getString(R.string.settings_direct_video_output), getString(R.string.settings_direct_video_output_short),
                AirPlayPersistence.loadDirectVideoOutput(this),
                details = getString(R.string.settings_direct_video_output_description)) {
                logSettingChange(ExperimentKeys.DIRECT_VIDEO_OUTPUT, it)
                AirPlayPersistence.saveDirectVideoOutput(this, it)
                markReconnectNeeded()
            }
            toggle(card, getString(R.string.settings_low_latency_decoder), getString(R.string.settings_low_latency_decoder_short),
                AirPlayPersistence.loadLowLatencyDecoder(this),
                details = getString(R.string.settings_low_latency_decoder_description)) {
                logSettingChange(ExperimentKeys.LOW_LATENCY_DECODER, it)
                AirPlayPersistence.saveLowLatencyDecoder(this, it)
                markReconnectNeeded()
            }
            carPlayDockControl(card)
            if (AirPlayPersistence.SQUARE_CORNERS_OFFERED) squareCornersControl(card)
            blackCornerControl(card)
            addSystemBarControls(
                hideTopBar = AirPlayPersistence.loadHideTopBar(this),
                hideBottomBar = AirPlayPersistence.loadHideBottomBar(this),
                onHideTopBarChanged = { AirPlayPersistence.saveHideTopBar(this, it); applyFullscreenMode() },
                onHideBottomBarChanged = { AirPlayPersistence.saveHideBottomBar(this, it); applyFullscreenMode() },
            ) { label, checked, onChanged ->
                toggle(card, getString(label), getString(R.string.hide_the_car_s_system_bars_while_carplay_is_open), checked, save = onChanged)
            }
            toggle(card, getString(R.string.temporary_system_bars), getString(R.string.settings_temporary_system_bars_short),
                AirPlayPersistence.loadTemporarySystemBars(this),
                details = getString(R.string.temporary_system_bars_description)) {
                AirPlayPersistence.saveTemporarySystemBars(this, it)
            }
            toggle(card, getString(R.string.adapt_pip_resolution), getString(R.string.settings_adapt_pip_resolution_short),
                AirPlayPersistence.loadAdaptPipResolution(this),
                details = getString(R.string.adapt_pip_resolution_description)) {
                AirPlayPersistence.saveAdaptPipResolution(this, it)
            }
            toggle(card, getString(R.string.split_screen_areas), getString(R.string.settings_split_screen_areas_short),
                SplitScreenSettings.enabled(this), details = getString(R.string.split_screen_areas_description)) {
                SplitScreenSettings.setEnabled(this, it)
                markReconnectNeeded()
            }
            if (EcarxWheelSpeed.present()) {
                // ECARX reads the gear without ADB, so video in car needs no setup here.
                toggle(card, getString(R.string.video_while_parked),
                    getString(R.string.settings_ecarx_video_while_parked_short),
                    CarOutputSettings.videoWhileParked(this),
                    details = getString(R.string.settings_ecarx_video_while_parked_description)) {
                    CarOutputSettings.setVideoWhileParked(this, it)
                    markReconnectNeeded()
                }
            }
            if (!isNaturallyExpandedSettingsLayout) toggle(card, getString(R.string.settings_force_full_settings),
                getString(R.string.settings_force_full_settings_short), SettingsLayoutPreferences.forceFull(this),
                details = getString(R.string.settings_force_full_settings_hint)) {
                SettingsLayoutPreferences.saveForceFull(this, it)
                render()
            }
        }
        filteredSection(content, SettingsSection.CAR_BUTTON,
            getString(R.string.car_button_in_carplay), R.drawable.ic_dp_car) { card -> carButtonCard = card; carButtonControls(card) }
        filteredSection(content, SettingsSection.AUDIO_ROUTING,
            getString(R.string.audio_routing), R.drawable.ic_dp_audio) { card ->
            // The two streams and the hints' volume: one row on a wide screen (2026-12-15), notes under it.
            sideBySide(card, ::mediaChannelControl, ::navigationChannelControl, { column: LinearLayout ->
                if (isExpandedSettingsLayout) navigationAttenuationButton(column) else navigationAttenuationSlider(column)
                column.addView(detailedNote(getString(R.string.settings_navigation_attenuation_short),
                    getString(R.string.settings_navigation_attenuation_description), 14).apply {
                    setPadding(0, if (isExpandedSettingsLayout) 0 else dp(SETTINGS_BLOCK_GAP_DP), 0, 0)
                })
            }, joined = 2) // The streams' note is about both streams: under both buttons.
            // One row on a wide screen (2026-12-15).
            sideBySide(card, { column -> musicBufferChoice(column, wireless = true) },
                { column -> musicBufferChoice(column, wireless = false) })
            // On by default on a Geely head unit, off elsewhere (AirPlayPersistence); out of Experiments in 1.4.0.
            toggle(card, getString(R.string.main_buffered_audio), getString(R.string.settings_buffered_music_short),
                AirPlayPersistence.loadMainBufferedAudio(this),
                details = getString(R.string.main_buffered_audio_description)) {
                logSettingChange(ExperimentKeys.BUFFERED_MUSIC, it)
                AirPlayPersistence.saveMainBufferedAudio(this, it)
                markReconnectNeeded()
            }
            toggle(card, getString(R.string.settings_call_speakerphone), getString(R.string.settings_call_speakerphone_short),
                AirPlayPersistence.loadCallSpeakerphone(this),
                details = getString(R.string.settings_call_speakerphone_description)) { AirPlayPersistence.saveCallSpeakerphone(this, it) }
            // Read when each call starts, so it needs no reconnect.
            toggle(card, getString(R.string.settings_call_music_pause), getString(R.string.settings_call_music_pause_short),
                com.shilapi.xcertplay.media.CallMusicPause.enabled(this),
                details = getString(R.string.settings_call_music_pause_description)) {
                com.shilapi.xcertplay.media.CallMusicPause.setEnabled(this, it)
            }
            // Read at each Bluetooth event of the car's phone, so it needs no reconnect.
            toggle(card, getString(R.string.settings_car_phone_calls_only), getString(R.string.settings_car_phone_calls_only_short),
                AirPlayPersistence.loadCarPhoneCallsOnly(this),
                details = getString(R.string.settings_car_phone_calls_only_details)) {
                AirPlayPersistence.saveCarPhoneCallsOnly(this, it)
                CarPhoneAudioWatch.settingChanged(it)
            }
            audioFocusControls(card)
            if (resources.getBoolean(R.bool.config_advanced_audio_channel_mapping)) {
                // Stored under its old name: only CarPlay's "compatibility" stream moves from guidance to music.
                // The running session's sink routes the next stream the iPhone starts with it.
                toggle(card, getString(R.string.settings_other_sound_as_music),
                    getString(R.string.settings_other_sound_as_music_short),
                    AirPlayPersistence.loadAdvancedAudioChannelMapping(this),
                    details = getString(R.string.settings_other_sound_as_music_description)) {
                    logSettingChange("other_sound_as_music", it)
                    AirPlayPersistence.saveAdvancedAudioChannelMapping(this, it)
                    CarPlayBackgroundSession.snapshot()?.sink?.setAdvancedAudioChannelMapping(it)
                }
            }
        }
        filteredSection(content, SettingsSection.LOCATION,
            getString(R.string.location), R.drawable.ic_dp_navigation) { card ->
            toggle(card, getString(R.string.report_location_to_iphone),
                getString(R.string.sends_precise_android_location_as_carplay_gps_data_when_th),
                AirPlayPersistence.loadLocationReportingEnabled(this),
                details = getString(R.string.settings_car_gps_details), save = ::onLocationReportingChanged)
            card.addView(label(getString(R.string.location_reporting_reconnects), 14, MUTED))
            if (GeelyHudBroadcasts.anyTarget(this)) {
                card.addView(space(SETTINGS_NOTE_GAP_DP))
                val modes = TurnHintMode.entries
                // One line under the row, the rest behind "i" (2026-12-15): it was five lines on the car's screen.
                sideBySide(card, { column ->
                    choice(column, getString(R.string.settings_turn_hints), modes.map { getString(turnHintLabel(it)) },
                        modes.indexOf(TurnHints.mode(this)), nextConnection = false) { TurnHints.saveMode(this, modes[it]) }
                    column.addView(detailedNote(getString(R.string.settings_turn_hints_short),
                        getString(R.string.settings_turn_hints_description), 14))
                })
            }
        }
        filteredSection(content, SettingsSection.DASHBOARD_MAP,
            getString(R.string.settings_dashboard_map_card), R.drawable.ic_dp_dashboard) { card -> dashboardMapSettings(card) }
        if (hudInfoAvailable()) filteredSection(content, SettingsSection.HUD_INFO,
            getString(R.string.settings_hud_info), R.drawable.ic_dp_dashboard) { card ->
            toggle(card, getString(R.string.settings_hud_info_temperature),
                getString(R.string.settings_hud_info_temperature_short), GeelyHudInfo.showsTemperature(this)) {
                logSettingChange("hud_info_temperature", it)
                GeelyHudInfo.setShowsTemperature(this, it)
                render()
            }
            toggle(card, getString(R.string.settings_hud_info_range),
                getString(R.string.settings_hud_info_range_short), GeelyHudInfo.showsRange(this)) {
                logSettingChange("hud_info_range", it)
                GeelyHudInfo.setShowsRange(this, it)
                render()
            }
            // The readout stands on the glass without the HUD map too, which is off by default.
            if (GeelyHudInfo.showsTemperature(this) || GeelyHudInfo.showsRange(this)) sideBySide(card, { column ->
                column.addView(button(getString(R.string.settings_hud_info_place), false) { openHudWindowEditor() },
                    matchButton(0, CONTROL_HEIGHT_DP))
                column.addView(space(CONTROL_GAP_DP))
                column.addView(detailedNote(getString(R.string.settings_hud_info_place_short), hudInfoDetails(), 14))
            })
        }
        // A launcher shortcut. Some head units' launchers list only their own cards, so a normally
        // installed app never appears on the home screen; this app draws its own way back instead (#650).
        filteredSection(content, SettingsSection.LAUNCHER_BUBBLE,
            getString(R.string.settings_launcher_bubble), R.drawable.ic_dp_bubble) { card ->
            toggle(card, getString(R.string.settings_launcher_bubble),
                getString(R.string.settings_launcher_bubble_short),
                AirPlayPersistence.loadLauncherBubble(this),
                details = getString(R.string.settings_launcher_bubble_description)) { enabled ->
                AirPlayPersistence.saveLauncherBubble(this, enabled)
                if (enabled && !LauncherBubble.permitted(this)) openOverlayPermission()
                if (!enabled) LauncherBubble.hide()
            }
            if (AirPlayPersistence.loadLauncherBubble(this)) {
                val sizes = LauncherBubbleLayout.sizePercents
                choice(card, getString(R.string.settings_launcher_bubble_size),
                    sizes.map { getString(R.string.percent_value, it) },
                    sizes.indexOf(AirPlayPersistence.loadLauncherBubbleSize(this)), nextConnection = false) {
                    AirPlayPersistence.saveLauncherBubbleSize(this, sizes[it])
                }
                val overlay = LauncherBubble.permitted(this)
                card.addView(label(if (overlay) getString(R.string.center_map_overlay_allowed)
                    else getString(R.string.center_map_overlay_missing, packageName), 14, if (overlay) MUTED else WARNING))
            }
        }
        filteredSection(content, SettingsSection.DISPLAY_CHECK,
            getString(R.string.settings_display_check), R.drawable.ic_dp_display) { card -> displayCheckControls(card) }
        experimentGroupSections(content)
        // Folded like the wireless and USB groups (2026-12-15): the group header carries the title.
        connectionGroup(content, ConnectionGroup.HELP) { group ->
        filteredSection(group, SettingsSection.PERMISSIONS_AND_HELP,
            "", null) { card ->
            // One card with ADB: both are about what DiPlay may do on the head unit. One (i) explains all four buttons.
            val withAdb = settingsSectionFilter?.contains(SettingsSection.HEAD_UNIT_ADB) != false &&
                SettingsSection.HEAD_UNIT_ADB !in SettingsInformationArchitecture.hiddenFor(carMake())
            val details = getString(R.string.nearby_devices_connects_your_iphone_microphone_enables_sir) +
                if (withAdb) "\n\n" + getString(R.string.settings_head_unit_adb_description) + "\n\n" +
                    getString(R.string.settings_head_unit_adb_howto) else ""
            card.addView(detailedNote(getString(if (withAdb) R.string.settings_permissions_adb_short
                else R.string.settings_permissions_short), details, 16))
            if (withAdb) headUnitAdbStatus(card)
            notificationAccessStatus(card)
            val actions = buildList<Pair<String, () -> Unit>> {
                add(getString(R.string.app_permissions) to {
                    openAppPermissions()
                })
                add(getString(R.string.bluetooth_settings) to { openBluetoothSettings() })
                add(getString(R.string.wireless_connection_help) to { wirelessHelp() })
                if (withAdb) add(getString(R.string.check_adb_access) to { checkHeadUnitAdb(mayAsk = true) })
            }
            buttonGrid(card, actions, columns = if (isExpandedSettingsLayout) 2 else 1)
            if (withAdb) headUnitAdbFollowUp(card)
        }
        }
        languageSettings(content)
    }

    private fun experimentsSettings(content: LinearLayout) {
        settingsPageTitle(content, getString(R.string.settings_experiments), getString(R.string.settings_experiments_summary))
        content.addView(experimentsSummaryCard(), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(SETTINGS_BLOCK_GAP_DP) })
        renderSections(content, SettingsInformationArchitecture.sectionsByCategory.getValue(SettingsCategory.EXPERIMENTS))
    }

    /** How many experiments are on, what the page records, and one way to turn them all off. */
    private fun experimentsSummaryCard(): LinearLayout = card().apply {
        val enabled = Experiments.enabled(this@DiPlayActivity, carMake())
        addView(row().apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(ImageView(this@DiPlayActivity).apply {
                setImageResource(R.drawable.ic_dp_experiments)
                imageTintList = ColorStateList.valueOf(WARNING)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginEnd = dp(12) })
            addView(label(getString(R.string.settings_experiments_enabled, enabled.size), 22, WARNING, true).apply {
                tag = EXPERIMENTS_ENABLED_TAG
            }, LinearLayout.LayoutParams(0, -2, 1f))
        })
        addView(label(getString(R.string.settings_experiments_caution), 15, MUTED).apply {
            setPadding(0, dp(SETTINGS_NOTE_GAP_DP), 0, 0)
        })
        addView(detailedNote(getString(R.string.settings_experiments_actions_short),
            getString(R.string.settings_experiments_actions_note), 14).apply {
            setPadding(0, dp(SETTINGS_NOTE_GAP_DP), 0, 0)
        })
        addView(button(getString(R.string.settings_experiments_turn_off_all), false) { confirmTurnOffAllExperiments() }.apply {
            isEnabled = enabled.any { it.turnOff != null }
            tag = EXPERIMENTS_TURN_OFF_ALL_TAG
        }, matchButton(SETTINGS_BLOCK_GAP_DP, 56))
    }

    /** After a switch on the page: the count, "Turn off all" and the rail badge follow it without a new page. */
    private fun refreshExperimentCount() {
        val root = window?.decorView ?: return
        val enabled = Experiments.enabled(this, carMake())
        root.findViewWithTag<TextView>(EXPERIMENTS_ENABLED_TAG)?.text =
            getString(R.string.settings_experiments_enabled, enabled.size)
        root.findViewWithTag<View>(EXPERIMENTS_TURN_OFF_ALL_TAG)?.isEnabled = enabled.any { it.turnOff != null }
        val railTitle = getString(R.string.settings_open_category, settingsCategoryTitle(SettingsCategory.EXPERIMENTS))
        val old = settingsRailScroll?.findViewWithContentDescription(railTitle) ?: return
        val rail = old.parent as? ViewGroup ?: return
        val index = rail.indexOfChild(old)
        rail.removeViewAt(index)
        rail.addView(settingsRailDestination(SettingsCategory.EXPERIMENTS), index, old.layoutParams)
    }

    private fun View.findViewWithContentDescription(description: String): View? {
        if (contentDescription?.toString() == description) return this
        if (this !is ViewGroup) return null
        for (index in 0 until childCount) getChildAt(index).findViewWithContentDescription(description)?.let { return it }
        return null
    }

    private fun confirmTurnOffAllExperiments() {
        val enabled = Experiments.enabled(this, carMake()).filter { it.turnOff != null }
        if (enabled.isEmpty()) return
        val names = enabled.joinToString("\n") { "• " + getString(it.title) }
        appDialogBuilder().setTitle(getString(R.string.settings_experiments_turn_off_all_title))
            .setMessage(getString(R.string.settings_experiments_turn_off_all_message, names))
            .setPositiveButton(getString(R.string.settings_experiments_turn_off_all)) { _, _ -> turnOffExperiments(enabled) }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    /** Saves "off" for each one and applies what their switches apply, without dropping a running CarPlay. */
    internal fun turnOffExperiments(experiments: List<Experiment>) {
        val keys = experiments.map { it.key }.toSet()
        for (experiment in experiments) {
            val turnOff = experiment.turnOff ?: continue
            if (runCatching { turnOff(this) }.isSuccess) {
                ExperimentLog.toggled(this, experiment.key, false, reason = "turn off all")
            } else ExperimentLog.event(this, experiment.key, "error turning off")
        }
        if (ExperimentKeys.PHONE_AUDIO_ROUTE in keys || ExperimentKeys.PHONE_AUDIO_ROUTE_APPS in keys) {
            PhoneAudioRoute.settingsChanged(this)
        }
        if (ExperimentKeys.HOTSPOT_IMPORT in keys) carHotspotConfigStatus = null
        markReconnectNeeded()
        render()
    }

    /** The Experiments page's group cards; a group with nothing to show on this head unit has no card. */
    private fun experimentGroupSections(content: LinearLayout) {
        // Every other page renders through here too; only the Experiments page needs the registry.
        if (settingsSectionFilter?.none { it in SettingsInformationArchitecture.experimentSections.values } == true) return
        val shown = Experiments.shown(this, carMake()).map { it.group }.toSet()
        for (group in ExperimentGroup.entries) {
            if (group !in shown) continue
            val (title, icon) = when (group) {
                ExperimentGroup.CONNECTION -> R.string.connection to R.drawable.ic_dp_connection
                ExperimentGroup.AUDIO -> R.string.audio to R.drawable.ic_dp_audio
                ExperimentGroup.WHEEL -> R.string.settings_experiments_group_wheel to R.drawable.ic_dp_controls
            }
            filteredSection(content, SettingsInformationArchitecture.experimentSections.getValue(group), getString(title), icon) { card ->
                when (group) {
                    ExperimentGroup.CONNECTION -> connectionExperiments(card)
                    ExperimentGroup.AUDIO -> audioExperiments(card)
                    ExperimentGroup.WHEEL -> wheelExperiments(card)
                }
            }
        }
    }

    private fun hudOpenChoice(card: LinearLayout, reason: String? = null) {
        val opens = GeelyClusterMap.HudOpen.entries
        sideBySide(card, { column ->
            choice(column, getString(R.string.settings_hud_map_open), opens.map { getString(hudOpenLabel(it)) },
                opens.indexOf(GeelyClusterMap.hudOpen(this)), nextConnection = false) { saveHudOpen(opens[it], reason) }
            column.addView(detailedNote(getString(R.string.settings_hud_map_open_short),
                getString(R.string.settings_hud_map_open_description), 14))
        })
    }

    /** What the map key does with an open HUD map: closes it, or takes it to the cluster and back. */
    private fun hudKeyChoice(card: LinearLayout) {
        sideBySide(card, { column ->
            choice(column, getString(R.string.settings_hud_map_key),
                listOf(getString(R.string.settings_hud_map_key_closes), getString(R.string.settings_hud_map_key_moves)),
                if (GeelyClusterMap.hudKeyMoves(this)) 1 else 0, nextConnection = false) {
                logSettingChange("hud_key_moves", it == 1)
                GeelyClusterMap.saveHudKeyMoves(this, it == 1)
            }
            column.addView(detailedNote(getString(R.string.settings_hud_map_key_short),
                getString(R.string.settings_hud_map_key_description), 14))
        })
    }

    /** The HUD map's look, place and size: one row, and behind it all of them on a picture of the windshield. */
    private fun hudWindowRow(card: LinearLayout) {
        // They are inside the window, where the search does not look; [openSearchResult] leads to this row.
        HUD_WINDOW_SETTINGS.forEach { searchIndexSink?.add(getString(it)) }
        val window = GeelyClusterMap.hudRect(this)
        val value = "${getString(GeelyClusterMap.hudLook(this).label)}, ${window.width}×${window.height}"
        sideBySide(card, { column ->
            column.addView(button("${getString(R.string.settings_hud_window)}$VALUE_SEPARATOR$value", false) {
                openHudWindowEditor()
            }, matchButton(0, CONTROL_HEIGHT_DP))
            column.addView(space(CONTROL_GAP_DP))
            column.addView(detailedNote(getString(R.string.settings_hud_window_short), hudWindowDetails(), 14))
        })
    }

    private fun hudWindowDetails(): String = getString(R.string.settings_hud_look_description) + "\n\n" +
        getString(if (GeelyClusterMap.hudLook(this) == HudLook.FULL) R.string.settings_hud_window_description
            else R.string.settings_hud_window_look_description) + "\n\n" + hudInfoDetails()

    private fun hudInfoDetails(): String =
        getString(R.string.settings_hud_window_info_description) + "\n\n" + getString(R.string.settings_hud_window_shot_description)

    /** The cluster map over the whole cluster, or between the round dials of a dashboard app such as mSpeed. */
    private fun clusterPlaceControls(card: LinearLayout) {
        val dials = GeelyClusterMap.dialsOn(this)
        sideBySide(card, { column ->
            choice(column, getString(R.string.settings_cluster_place),
                listOf(getString(R.string.settings_cluster_place_whole), getString(R.string.settings_cluster_place_dials)),
                if (dials) 1 else 0, nextConnection = false, pictures = ::clusterPlacePictures) {
                logSettingChange("cluster_dials", it == 1)
                GeelyClusterMap.saveDialsOn(this, it == 1)
                markMapReshaped()
                render()
            }
            column.addView(detailedNote(getString(R.string.settings_cluster_place_short),
                getString(R.string.settings_cluster_place_description), 14))
        })
        if (!dials) return
        // The top edge changes the height too, and the height stops at the bottom of the cluster: all show what was saved.
        val follow = mutableListOf<(DialsWindow) -> Unit>()
        fun slider(title: Int, values: List<Int>, read: (DialsWindow) -> Int, update: (DialsWindow, Int) -> DialsWindow) =
            card.addView(overlaySliderRow(getString(title), values,
                nearestStep(values, read(GeelyClusterMap.dialsWindow(this)))) {
                getString(R.string.settings_hud_window_pixels, it)
            }.also { row ->
                row.onSave = { value ->
                    GeelyClusterMap.saveDialsWindow(this, update(GeelyClusterMap.dialsWindow(this), value))
                    GeelyClusterMap.dialsWindow(this).let { saved -> follow.forEach { it(saved) } }
                }
                row.onCommit = ::markMapReshaped
                follow += { row.show(read(it)) }
            })
        slider(R.string.settings_cluster_place_width, DIALS_WIDTH_STEPS, { it.width }) { w, v -> w.copy(width = v) }
        slider(R.string.settings_cluster_place_top, DIALS_Y_STEPS, { it.y }) { w, v -> w.withTop(v) }
        slider(R.string.settings_cluster_place_height, DIALS_HEIGHT_STEPS, { it.height }) { w, v -> w.withHeight(v) }
        card.addView(button(getString(R.string.settings_cluster_place_reset), false) {
            GeelyClusterMap.resetDialsWindow(this)
            markMapReshaped()
            render()
        }, matchButton(SETTINGS_NOTE_GAP_DP, 54))
    }

    /** The whole cluster and the gap between the dials, as the driver has set them. */
    private fun clusterPlacePictures(): List<Drawable> {
        val width = minOf(dp(CHOICE_PICTURE_DP),
            (resources.displayMetrics.widthPixels * if (choicePictureBeside) 0.3f else 0.6f).toInt())
        val dials = GeelyClusterMap.dialsWindow(this)
        return listOf(ClusterPicture(GeelyClusterMap.savedLayout(this), dials, between = false, width),
            ClusterPicture(dials.layout, dials, between = true, width))
    }

    private fun hudOpenLabel(open: GeelyClusterMap.HudOpen): Int = when (open) {
        GeelyClusterMap.HudOpen.OFF -> R.string.settings_hud_map_open_off
        GeelyClusterMap.HudOpen.BUTTON -> R.string.settings_hud_map_open_button
        GeelyClusterMap.HudOpen.ROUTE -> R.string.settings_hud_map_open_route
        GeelyClusterMap.HudOpen.ALWAYS -> R.string.settings_hud_map_open_always
    }

    /** Off and the HUD differ in the stream, which a session may switch live; when it opens applies at once. */
    private fun saveHudOpen(open: GeelyClusterMap.HudOpen, reason: String? = null) {
        val old = GeelyClusterMap.hudOpen(this)
        if (open == old) return
        SessionLogLines.append(applicationContext, "Setting hud_open: ${old.name.lowercase()} → ${open.name.lowercase()}" +
            (reason?.let { " ($it)" } ?: ""))
        val hud = open != GeelyClusterMap.HudOpen.OFF
        GeelyClusterMap.saveHudOpen(this, open)
        if (hud != (old != GeelyClusterMap.HudOpen.OFF)) {
            logSettingChange(ExperimentKeys.HUD_MAP, hud, reason)
            if (GeelyClusterMap.switchHudLive(hud)) markMapReshaped() else markReconnectNeeded()
        }
        render()
    }

    /**
     * A change of a setting promoted out of Experiments, as a plain session-log line: no `exp` prefix and no
     * change time, since it is no experiment any more, but a report still shows when the driver switched it.
     * [name] is its old experiment key, the name its run-time `exp` lines keep.
     */
    private fun logSettingChange(name: String, on: Boolean, reason: String? = null) {
        val change = if (on) "off → on" else "on → off"
        SessionLogLines.append(applicationContext, "Setting $name: $change" + (reason?.let { " ($it)" } ?: ""))
    }

    private fun experimentHidden(key: String) = key in SettingsInformationArchitecture.hiddenExperiments(carMake())

    /** A switch of [Experiments]: its title from the registry, and every change in the session log. */
    private fun experimentToggle(parent: LinearLayout, key: String, description: String, value: Boolean? = null,
        details: String? = null, save: (Boolean) -> Unit): Switch? {
        if (experimentHidden(key)) return null
        val experiment = Experiments.byKey(key)
        return toggle(parent, getString(experiment.title), description, value ?: Experiments.isOn(this, experiment),
            details = details) { on ->
            ExperimentLog.toggled(this, key, on)
            save(on)
            refreshExperimentCount()
        }
    }

    /** The title of an experiment that is a set of actions rather than one switch. */
    private fun experimentHeading(parent: LinearLayout, key: String) {
        val title = getString(Experiments.byKey(key).title)
        searchIndexSink?.add(title)
        parent.addView(label(title, 18, TEXT, true).apply {
            setPadding(0, dp(SETTINGS_BLOCK_GAP_DP), 0, dp(NOTE_LINE_GAP_DP))
        })
    }

    private fun connectionExperiments(card: LinearLayout) {
        // Both belong to the car's own hotspot, the only mode that uses its saved details.
        if (AirPlayPersistence.loadWirelessHotspotMode(this) == WirelessHotspotMode.MANUAL) {
            if (CarHotspotConfigWrite.supported()) {
                experimentToggle(card, ExperimentKeys.HOTSPOT_IMPORT, getString(R.string.settings_car_hotspot_config_short),
                    details = getString(R.string.settings_car_hotspot_config_description)) { enabled ->
                    CarHotspotSettings.setConfigWrite(this, enabled)
                    if (enabled) importCarHotspotConfig() else {
                        carHotspotConfigStatus = null
                        render()
                    }
                }
                carHotspotConfigStatus?.let { status ->
                    card.addView(label(getString(status), 15, MUTED).apply { setPadding(0, dp(10), 0, 0) })
                }
            }
        }
    }

    /**
     * Out of Experiments in 1.5.0: one Wi-Fi channel and the boot auto-start repair, two buttons in one row
     * (the owner's choice, 2026-12-15). Each opens its own dialog; both are rare fixes, not everyday settings.
     */
    private fun connectionRepairControls(card: LinearLayout) {
        val buttons = row().apply { layoutParams = matchButton(SETTINGS_NOTE_GAP_DP, SETTINGS_ACTION_ROW_HEIGHT_DP) }
        buttons.addView(button(getString(R.string.settings_wifi_single_channel_button), false) { showWifiSingleChannelDialog() },
            LinearLayout.LayoutParams(0, -1, 1f))
        buttons.addView(button(getString(R.string.settings_boot_start_repair_button), false) { showBootStartRepairDialog() },
            LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(CONTROL_GAP_DP) })
        card.addView(buttons)
    }

    private fun showBootStartRepairDialog() {
        appDialogBuilder().setTitle(getString(R.string.boot_start_repair))
            .setMessage(getString(R.string.settings_boot_start_repair_short) + "\n\n" + getString(R.string.boot_start_repair_desc))
            .setPositiveButton(getString(R.string.settings_boot_start_repair_run)) { _, _ -> repairBootStart() }
            .setNegativeButton(getString(R.string.cancel), null)
            .show().also { styleDetailsDialog(it, palette == DiPlayPalette.DARK) }
    }

    private fun showWifiSingleChannelDialog() {
        val body = column().apply { setPadding(dp(24), dp(8), dp(24), 0) }
        wifiSingleChannelDialogBody = body
        refreshWifiSingleChannelDialog()
        appDialogBuilder().setTitle(getString(R.string.settings_wifi_single_channel_title))
            .setView(ScrollView(this).apply { addView(body) })
            .setPositiveButton(getString(R.string.close), null)
            .setOnDismissListener { if (wifiSingleChannelDialogBody === body) wifiSingleChannelDialogBody = null }
            .show().also { styleDetailsDialog(it, palette == DiPlayPalette.DARK) }
    }

    private fun refreshWifiSingleChannelDialog() {
        val body = wifiSingleChannelDialogBody ?: return
        body.removeAllViews()
        wifiSingleChannelControls(body)
    }

    /**
     * Early start, under "Open after the car starts" and only while that is on: the switch and, while it is on
     * without notification access, how to give that access.
     */
    private fun earlyStartControls(card: LinearLayout) {
        if (!AirPlayPersistence.loadAutoStartOnBoot(this)) return
        toggle(card, getString(R.string.settings_early_start_title), getString(R.string.settings_early_start_short),
            EarlyStart.enabled(this), details = EarlyStart.description(this)) { on ->
            EarlyStart.setEnabled(this, on)
            EarlyStart.log(this, "switch ${if (on) "on" else "off"}")
            if (on && !EarlyStart.hasAccess(this)) openNotificationAccess()
            render()
        }
        if (!EarlyStart.enabled(this) || EarlyStart.hasAccess(this)) return
        if (notificationAccessIntent().resolveActivity(packageManager) != null) {
            card.addView(button(getString(R.string.settings_early_start_open_access), false) { openNotificationAccess() },
                matchButton(6, 56))
        } else {
            card.addView(label(getString(R.string.settings_early_start_adb, EarlyStart.listener(this).flattenToString()),
                14, MUTED).apply {
                setPadding(0, dp(SETTINGS_NOTE_GAP_DP), 0, 0)
                setTextIsSelectable(true)
            })
        }
    }

    private fun notificationAccessIntent() = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)

    /**
     * Whether DiPlay has notification access, and what it is for: early start, and seeing which player plays so
     * CarPlay pauses when the head unit's music starts. Shown to everyone, early start on or off. Without it, the
     * way to give it: Android's screen, or the ADB command where the head unit has none.
     */
    private fun notificationAccessStatus(card: LinearLayout) {
        val granted = EarlyStart.hasAccess(this)
        val audioFocus = getString(R.string.contrib_audio_home_toggle_audio_focus)
        card.addView(label(getString(if (granted) R.string.settings_notification_access_on
            else R.string.settings_notification_access_off, audioFocus), 14, if (granted) MUTED else WARNING).apply {
            setPadding(0, dp(SETTINGS_NOTE_GAP_DP), 0, 0)
        })
        if (granted) return
        if (notificationAccessIntent().resolveActivity(packageManager) != null) {
            card.addView(button(getString(R.string.settings_early_start_open_access), false) { openNotificationAccess() },
                matchButton(6, 56))
        } else {
            card.addView(label(getString(R.string.settings_early_start_adb, EarlyStart.listener(this).flattenToString()),
                14, MUTED).apply {
                setPadding(0, dp(SETTINGS_NOTE_GAP_DP), 0, 0)
                setTextIsSelectable(true)
            })
        }
    }

    private fun openNotificationAccess() {
        runCatching { startActivity(notificationAccessIntent()) }
            .onFailure { SessionLogLines.append(this, "Notification access: refused, no access screen") }
    }

    /** Scrolls the settings page to the line that shows [text], once it is laid out. */
    private fun scrollToText(text: String) {
        val scroll = rootScroll ?: return
        val target = descendants(scroll).filterIsInstance<TextView>().firstOrNull { it.text.toString() == text } ?: return
        scroll.doOnLayout {
            var top = 0
            var view: View? = target
            while (view != null && view !== scroll) { top += view.top; view = view.parent as? View }
            scroll.smoothScrollTo(0, (top - dp(24)).coerceAtLeast(0))
        }
    }

    // A wireless connection waits for the car hotspot root read; a second press meanwhile must not connect twice.
    private var hotspotRootConnectPending = false

    /** Once per launch without a session, the car's hotspot details replace DiPlay's when they differ (CarHotspotRootSync). */
    private fun syncCarHotspotWithRootOnLaunch() {
        val app = applicationContext
        CarHotspotRootSync.dropOldSettings(app)
        if (CarPlayBackgroundSession.hasSession()) return
        // Reserved here, so a Bluetooth auto-connect posted right after waits for this read.
        val claim = CarHotspotRootSync.claimLaunchRead(app) ?: return
        try {
            Thread({
                val result = CarHotspotRootSync.syncAtLaunch(app, claim)
                // Only new details change what the screen shows; a render would also drop a search being typed.
                if (result == CarHotspotRootSync.Result.UPDATED) runOnUiThread {
                    if (!isFinishing && !isDestroyed && (page == "settings" || page == "connection" || page == "setup")) render()
                }
            }, "diplay-hotspot-root-sync").start()
        } catch (failure: Throwable) {
            // No thread, no read: without this every wireless connection would wait for it until the process ends.
            CarHotspotRootSync.release(claim)
            CarHotspotRootSync.log(app, "read at launch → error: ${ExperimentLog.errorName(failure)}")
        }
    }

    private fun audioExperiments(card: LinearLayout) {
        experimentToggle(card, ExperimentKeys.SPEECH_WITHOUT_LOW_RATES, getString(R.string.settings_speech_without_low_rates_short),
            details = getString(R.string.settings_speech_without_low_rates_description)) {
            AirPlayPersistence.saveSpeechWithout8And16Khz(this, it)
            markReconnectNeeded()
        }
        experimentToggle(card, ExperimentKeys.CALL_AT_CALL_RATE, getString(R.string.settings_call_at_call_rate_short),
            details = getString(R.string.settings_call_at_call_rate_description)) {
            AirPlayPersistence.saveCallAtCallRate(this, it)
            markReconnectNeeded()
        }
        experimentToggle(card, ExperimentKeys.ECHO_CANCELLATION, getString(R.string.settings_call_echo_cancellation_short),
            details = getString(R.string.call_echo_cancellation_description)) {
            AirPlayPersistence.saveCallEchoCancellation(this, it)
            markReconnectNeeded()
        }
        experimentToggle(card, ExperimentKeys.VOICE_FILTER, getString(R.string.settings_call_voice_filter_short),
            details = getString(R.string.call_voice_filter_description)) {
            AirPlayPersistence.saveCallVoiceFilter(this, it)
            markReconnectNeeded()
        }
        experimentToggle(card, ExperimentKeys.VOICE_LOSS_CONCEALMENT, getString(R.string.settings_voice_loss_concealment_short),
            details = getString(R.string.settings_voice_loss_concealment_description)) {
            AirPlayPersistence.saveVoiceLossConcealment(this, it)
            markReconnectNeeded()
        }
        experimentToggle(card, ExperimentKeys.PHONE_AUDIO_ROUTE, getString(R.string.settings_phone_audio_route_short),
            details = getString(R.string.phone_audio_route_description)) {
            CarOutputSettings.setPhoneAudioRoute(this, it)
            PhoneAudioRoute.settingsChanged(this)
        }
        experimentToggle(card, ExperimentKeys.PHONE_AUDIO_ROUTE_APPS, getString(R.string.settings_phone_audio_route_apps_short),
            details = getString(R.string.phone_audio_route_apps_description)) {
            CarOutputSettings.setPhoneAudioRouteApps(this, it)
            PhoneAudioRoute.settingsChanged(this)
            // The watcher for other apps' calls needs DiPlay running outside a CarPlay session too, which
            // the accessibility service provides.
            if (it && !WheelKeyService.connected()) {
                Thread({ WheelKeyService.enableOverAdb(this) }, "diplay-phone-audio-enable").start()
            }
        }
        experimentToggle(card, ExperimentKeys.MEDIA_KEY_FOCUS_OFF, getString(R.string.settings_disable_media_key_audio_focus_short),
            details = getString(R.string.settings_disable_media_key_audio_focus_description)) {
            AirPlayPersistence.saveDisableMediaKeyAudioFocus(this, it)
            markReconnectNeeded()
        }
    }

    private fun wheelExperiments(card: LinearLayout) {
        mconfigCommandControls(card)
        navigationWheelControls(card)
        // Any head unit: a paired keyboard, remote or rotary controller works alongside touch.
        experimentToggle(card, ExperimentKeys.EXTERNAL_CONTROLLER, getString(R.string.settings_external_controller_short),
            details = getString(R.string.settings_external_controller_description)) {
            AirPlayPersistence.saveExternalController(this, it)
        }
        experimentToggle(card, ExperimentKeys.CALL_KEYS, getString(R.string.settings_carplay_call_keys_short),
            details = getString(R.string.carplay_call_controls_experimental_description)) {
            applyCallKeys(it)
        }
    }

    /** exp mconfig_commands: the switch; the commands to enter in MConfig+ are behind its "i", also while it is off. */
    private fun mconfigCommandControls(card: LinearLayout) {
        val commands = listOf(
            MConfigCommands.SIRI to R.string.settings_mconfig_command_siri,
            MConfigCommands.PLAY_PAUSE to R.string.settings_mconfig_command_play_pause,
            MConfigCommands.MUTE to R.string.settings_mconfig_command_mute,
            MConfigCommands.MAP to R.string.settings_mconfig_command_map,
            MConfigCommands.HOME to R.string.settings_mconfig_command_home,
            MConfigCommands.MAPS to R.string.settings_mconfig_command_maps,
            MConfigCommands.PHONE to R.string.settings_mconfig_command_phone,
            MConfigCommands.MUSIC to R.string.settings_mconfig_command_music,
            MConfigCommands.APP to R.string.settings_mconfig_command_app,
        ).joinToString("\n") { (action, title) -> "$action — ${getString(title)}" }
        experimentToggle(card, ExperimentKeys.MCONFIG_COMMANDS, getString(R.string.settings_mconfig_commands_short),
            details = listOf(getString(R.string.settings_mconfig_commands_description),
                getString(R.string.settings_mconfig_commands_hint), commands,
                getString(R.string.settings_mconfig_commands_mplay)).joinToString("\n\n")) {
            MConfigCommands.setEnabled(this, it)
        }
    }

    /**
     * Navigation → the CarPlay map on the dashboard (a second map for a centre-screen card where there is no
     * cluster display) and on the Geely HUD, with their own settings. Out of Experiments in 1.4.0; the two
     * music and call cards that built on it left in 1.5.0: the car shows both itself.
     */
    private fun dashboardMapSettings(card: LinearLayout) {
        // Only the Geely cluster, whose stream is the whole panel.
        val clusterDisplay = ClusterMapPresentation.findDisplay(this)
        val clusterMapEnabled = AirPlayPersistence.loadClusterMapEnabled(this)
        // Without a cluster display the map goes to a card on the centre screen instead.
        val onCluster = clusterDisplay != null
        toggle(card, getString(R.string.carplay_map_on_instrument_cluster),
            getString(if (onCluster) R.string.settings_cluster_map_short else R.string.settings_cluster_map_virtual_short),
            clusterMapEnabled,
            details = getString(if (onCluster) R.string.shows_the_iphone_s_cluster_map_on_the_instrument_cluster_c
                else R.string.shows_the_iphone_s_cluster_map_virtual_stream_description)) { saveClusterMap(it) }
        // The map opens from MConfig+, whose menus a driver could not guess (2026-12-13): where, what and which command.
        if (clusterMapEnabled && GeelyClusterMap.available(this)) {
            card.addView(button(getString(R.string.settings_cluster_map_howto), false) { showClusterMapHowTo() },
                matchButton(0, 60))
            card.addView(space(12))
            // Where and when the map opens, one choice (2026-12-15): it was two switches that read as one setting.
            hudOpenChoice(card)
            if (GeelyClusterMap.hudMode(this)) {
                hudKeyChoice(card)
                hudWindowRow(card)
            }
            // Also with the HUD map on: the key and the quick menu take it to the cluster.
            clusterPlaceControls(card)
        }
        // Without it the map window does not open at all, and only the log says why.
        // Below the HUD rows, which belong right under the map.
        if (mapWindowsUsed() && !Settings.canDrawOverlays(this)) {
            inlineActionRow(card, getString(R.string.settings_attention_map_overlay), WARNING,
                getString(R.string.settings_attention_allow)) { grantOverlayPermission() }
        }
        if (clusterMapEnabled) {
            toggle(card, getString(R.string.center_map_card),
                getString(if (onCluster) R.string.settings_center_map_card_short else R.string.settings_center_map_card_virtual_short),
                AirPlayPersistence.loadCenterMapOverlay(this),
                details = getString(if (onCluster) R.string.center_map_card_description else R.string.center_map_card_virtual_description)) {
                AirPlayPersistence.saveCenterMapOverlay(this, it)
                if (it && !CenterMapOverlay.permitted(this)) openOverlayPermission()
                render()
            }
            if (AirPlayPersistence.loadCenterMapOverlay(this)) {
                toggle(card, getString(R.string.center_map_auto_hide), getString(R.string.settings_center_map_auto_hide_short),
                    AirPlayPersistence.loadCenterMapAutoHide(this),
                    details = getString(R.string.center_map_auto_hide_description)) {
                    AirPlayPersistence.saveCenterMapAutoHide(this, it)
                }
            }
            toggle(card, getString(R.string.launcher_map_sharing), getString(R.string.settings_launcher_map_sharing_short),
                AirPlayPersistence.loadLauncherMapSharing(this),
                details = getString(R.string.launcher_map_sharing_description)) {
                AirPlayPersistence.saveLauncherMapSharing(this, it)
            }
            if (AirPlayPersistence.loadCenterMapOverlay(this)) {
                val overlay = CenterMapOverlay.permitted(this)
                card.addView(label(if (overlay) getString(R.string.center_map_overlay_allowed)
                    else getString(R.string.center_map_overlay_missing, packageName), 14, if (overlay) MUTED else WARNING))
                val usage = HomeScreenMonitor.hasAccess(this)
                card.addView(label(if (usage) getString(R.string.center_map_auto_hide_active)
                    else getString(R.string.center_map_auto_hide_needed), 14, if (usage) MUTED else WARNING))
                if (!usage) {
                    card.addView(button(getString(R.string.btn_auto_apply_permissions), false) { autoApplyPermissions() }, matchButton(8, 54))
                }
            }
            if (clusterDisplay != null) {
                // The safe area describes what the cluster keeps visible.
                clusterSafeAreaControls(card)
                val contents = CarPlayClusterDisplay.Content.entries
                val content = AirPlayPersistence.loadClusterContent(this)
                val customCard = CarPlayClusterDisplay.usesCustomTurnCard(content)
                val officialCardOnly = content == CarPlayClusterDisplay.Content.TURN_CARD
                choice(card, getString(R.string.dashboard_shows), listOf(
                    getString(R.string.dashboard_content_map),
                    getString(R.string.dashboard_content_turn_card),
                    getString(R.string.dashboard_content_map_with_turn_card),
                    getString(R.string.dashboard_content_map_with_custom_turn_card),
                ), contents.indexOf(content).coerceAtLeast(0), nextConnection = false) {
                    val next = contents[it]
                    val request = ++clusterContentRequestVersion
                    AirPlayPersistence.saveClusterContent(this, next)
                    render()
                    if (content.url != next.url) {
                        // The iPhone's own contents switch live. DiPlay's card over the map is set up
                        // at connection, so it waits for the next one.
                        val controller = CarPlayBackgroundSession.snapshot()?.controller
                        if (customCard || CarPlayClusterDisplay.usesCustomTurnCard(next) || controller == null) {
                            markReconnectNeeded()
                        } else controller.showDashboardContent(next.url) { applied ->
                            runOnUiThread {
                                if (!applied && request == clusterContentRequestVersion &&
                                    !isFinishing && !isDestroyed &&
                                    AirPlayPersistence.loadClusterContent(this) == next &&
                                    CarPlayBackgroundSession.snapshot()?.controller === controller) {
                                    markReconnectNeeded()
                                }
                            }
                        }
                    }
                }
                if (customCard) {
                    card.addView(overlaySliderRow(
                        getString(R.string.turn_card_overlay_size),
                        ClusterTurnCardOverlay.sizePercents,
                        AirPlayPersistence.loadClusterTurnCardOverlaySizePercent(this),
                    ) { it -> getString(R.string.turn_card_overlay_size_option, it) }
                        .also { it.onSave = { v -> AirPlayPersistence.saveClusterTurnCardOverlaySizePercent(this, v) } })
                    card.addView(overlaySliderRow(
                        getString(R.string.turn_card_overlay_opacity),
                        ClusterTurnCardOverlay.opacityPercents,
                        AirPlayPersistence.loadClusterTurnCardOpacityPercent(this),
                    ) { it -> getString(R.string.turn_card_overlay_opacity_option, it) }
                        .also { it.onSave = { v -> AirPlayPersistence.saveClusterTurnCardOpacityPercent(this, v) } })
                    card.addView(overlaySliderRow(
                        getString(R.string.turn_card_overlay_horizontal),
                        ClusterTurnCardOverlay.xPercents,
                        AirPlayPersistence.loadClusterTurnCardOverlayXPercent(this),
                    ) { it -> overlayOffsetLabel(it, getString(R.string.marker_left), getString(R.string.marker_right), 50) }
                        .also { it.onSave = { v -> AirPlayPersistence.saveClusterTurnCardOverlayXPercent(this, v) } })
                    card.addView(overlaySliderRow(
                        getString(R.string.turn_card_overlay_vertical),
                        ClusterTurnCardOverlay.yPercents,
                        AirPlayPersistence.loadClusterTurnCardOverlayYPercent(this),
                    ) { it -> overlayOffsetLabel(it, getString(R.string.marker_up), getString(R.string.marker_down), 40) }
                        .also { it.onSave = { v -> AirPlayPersistence.saveClusterTurnCardOverlayYPercent(this, v) } })
                    card.addView(button(getString(R.string.reset_turn_card_overlay), false) {
                        AirPlayPersistence.saveClusterTurnCardOverlayXPercent(this, ClusterTurnCardOverlay.DEFAULT_X_PERCENT)
                        AirPlayPersistence.saveClusterTurnCardOverlayYPercent(this, ClusterTurnCardOverlay.DEFAULT_Y_PERCENT)
                        render()
                    }, matchButton(10, 56))
                    card.addView(detailedNote(getString(R.string.settings_turn_card_overlay_short),
                        getString(R.string.turn_card_overlay_note), 14))
                }
                val turnCard = officialCardOnly
                if (AirPlayPersistence.loadClusterSafeAreaRect(this) == null) {
                    card.addView(overlaySliderRow(
                        getString(if (turnCard) R.string.turn_card_horizontal else R.string.car_marker_horizontal),
                        CarPlayClusterDisplay.markerXPercents,
                        AirPlayPersistence.loadClusterMarkerXPercent(this),
                    ) { it -> overlayOffsetLabel(it, getString(R.string.marker_left), getString(R.string.marker_right), 50) }
                        .also { it.onSave = { v -> AirPlayPersistence.saveClusterMarkerXPercent(this, v) } }
                        .also { it.onCommit = { markReconnectNeeded() } })
                    card.addView(overlaySliderRow(
                        getString(if (turnCard) R.string.turn_card_vertical else R.string.car_marker_vertical),
                        CarPlayClusterDisplay.markerYPercents,
                        AirPlayPersistence.loadClusterMarkerYPercent(this),
                    ) { it -> overlayOffsetLabel(it, getString(R.string.marker_up), getString(R.string.marker_down), 45) }
                        .also { it.onSave = { v -> AirPlayPersistence.saveClusterMarkerYPercent(this, v) } }
                        .also { it.onCommit = { markReconnectNeeded() } })
                    card.addView(button(getString(if (turnCard) R.string.reset_turn_card_to_centre else R.string.reset_car_marker_to_centre), false) {
                        AirPlayPersistence.saveClusterMarkerXPercent(this, 50)
                        AirPlayPersistence.saveClusterMarkerYPercent(this, 45)
                        render()
                        markReconnectNeeded()
                    }, matchButton(10, 56))
                }
            }
        }
    }

    private fun about(content: LinearLayout) {
        settingsPageTitle(content, getString(R.string.about_diplay), getString(R.string.carplay_at_home_in_your_car))
        // Wide screen: two columns, version and updates beside backup and open source, so the page fits the head
        // unit without scrolling (2026-12-15). A narrow screen keeps one column.
        val wide = isExpandedSettingsLayout
        val left: LinearLayout
        val right: LinearLayout
        if (wide) {
            left = column()
            right = column()
            content.addView(row().apply {
                gravity = Gravity.TOP
                addView(left, LinearLayout.LayoutParams(0, -1, 1f))
                addView(right, LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(SETTINGS_BLOCK_GAP_DP) })
            })
        } else {
            left = content
            right = content
        }
        section(left, getString(R.string.about_version, GeelyUpdates.shownVersion(version()))) { card ->
            card.addView(detailedNote(getString(R.string.settings_about_short),
                getString(R.string.an_independent_carplay_receiver_for_android_head_units_wir), 14))
            GeelyUpdates.upstreamBase?.let { base ->
                card.addView(label(getString(R.string.about_based_on, base), 14, MUTED).apply { setPadding(0, dp(NOTE_ATTACH_GAP_DP), 0, 0) })
            }
            card.addView(updateRow())
            // Only while nothing runs in the update row: a download or list in flight would keep writing it.
            if (GeelyUpdates.active && !quietInstallRunning &&
                updateStage in setOf(UpdateStage.IDLE, UpdateStage.FAILED, UpdateStage.AVAILABLE, UpdateStage.READY)) {
                card.addView(space(CONTROL_GAP_DP))
                aboutPair(card, button(getString(R.string.settings_changes_open), false) { showChanges() },
                    button(getString(R.string.settings_rollback_open), false) { openPreviousVersions() })
            } else {
                card.addView(button(getString(R.string.settings_changes_open), false) { showChanges() },
                    matchButton(CONTROL_GAP_DP, 60))
            }
            toggle(card, getString(R.string.settings_background_update_checks),
                getString(R.string.settings_background_update_checks_short),
                UpdateAvailability.backgroundChecksEnabled(this),
                details = getString(R.string.settings_background_update_checks_description)) { UpdateAvailability.saveBackgroundChecksEnabled(this, it) }
        }
        section(right, getString(R.string.backup_title)) { card ->
            card.addView(button(getString(R.string.backup_open), false) { openBackup() }, matchButton(0, 60))
            card.addView(detailedNote(getString(R.string.settings_backup_open_short),
                getString(R.string.backup_open_description), 14))
        }
        val repository = GeelyUpdates.repository
        section(right, getString(if (repository != null) R.string.settings_author else R.string.made_possible_by_open_source)) { card ->
            if (repository != null) authorControls(card, repository)
            else card.addView(label(getString(R.string.receiver_based_on_xcertplay_licensed_under_gpl_3_0_diplay),
                if (wide) 14 else 16, MUTED))
        }
        // Both columns end on one line: the version card and the last right card take the height left over.
        if (wide) listOf(left.getChildAt(0), right.getChildAt(right.childCount - 1)).forEach { card ->
            (card.layoutParams as LinearLayout.LayoutParams).apply { height = 0; weight = 1f; bottomMargin = 0 }
        }
        // Below the columns: they fill the car's window, and this card is found only by scrolling.
        if (repository != null) {
            if (wide) content.addView(space(SETTINGS_BLOCK_GAP_DP))
            section(content, getString(R.string.settings_support_title), build = ::supportControls)
        }
    }

    /**
     * Tips for the author of this build, not of DiPlay as a whole. Voluntary: it unlocks nothing. DiPlay never opens
     * the address itself, the phone does.
     */
    private fun supportControls(card: LinearLayout) {
        val texts = column().apply {
            addView(label(getString(R.string.settings_support_text), 15, MUTED))
            addView(label(SUPPORT_URL.removePrefix("https://"), 15, TEXT).apply { setPadding(0, dp(CONTROL_GAP_DP), 0, 0) })
            addView(button(getString(R.string.settings_support_copy), false) {
                getSystemService(android.content.ClipboardManager::class.java)
                    .setPrimaryClip(android.content.ClipData.newPlainText("DiPlay", SUPPORT_URL))
                toast(getString(R.string.settings_author_copied))
            }, matchButton(CONTROL_GAP_DP, CONTROL_HEIGHT_DP))
        }
        val side = dp(SUPPORT_QR_DP)
        val code = ImageView(this).apply {
            setImageBitmap(SettingsQrCode.encode(SUPPORT_URL, side))
            contentDescription = getString(R.string.settings_support_qr)
        }
        // The full layout can be forced on a small window: there the code would leave the texts no width.
        if (isExpandedSettingsLayout && resources.configuration.screenWidthDp >= SUPPORT_ROW_MIN_WIDTH_DP) {
            card.addView(row().apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(texts, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(GROUP_GAP_DP) })
                addView(code, LinearLayout.LayoutParams(side, side))
            })
        } else {
            card.addView(texts)
            card.addView(code, LinearLayout.LayoutParams(side, side).apply {
                topMargin = dp(CONTROL_GAP_DP); gravity = Gravity.CENTER_HORIZONTAL
            })
        }
    }

    /** Two buttons in one row where both labels fit on one line, else one under the other. */
    private fun aboutPair(card: LinearLayout, first: Button, second: Button) {
        val configuration = resources.configuration
        val paired = isExpandedSettingsLayout &&
            configuration.screenWidthDp >= ABOUT_PAIR_MIN_WIDTH_DP * configuration.fontScale.coerceAtLeast(1f)
        if (paired) {
            sideBySide(card, { it.addView(first, matchButton(0, 60)) }, { it.addView(second, matchButton(0, 60)) })
        } else {
            card.addView(first, matchButton(0, 60))
            card.addView(second, matchButton(CONTROL_GAP_DP, 60))
        }
    }

    /** Who makes this build and where, and the open source it stands on behind a button. */
    private fun authorControls(card: LinearLayout, repository: String) {
        val link = "github.com/$repository"
        card.addView(label(getString(R.string.settings_author_build), 15, TEXT))
        for (line in listOf("Telegram: $AUTHOR_TELEGRAM", "GitHub: $link")) {
            card.addView(label(line, 15, MUTED).apply { setPadding(0, dp(NOTE_ATTACH_GAP_DP), 0, 0) })
        }
        card.addView(space(CONTROL_GAP_DP))
        aboutPair(card, button(getString(R.string.settings_author_copy), false) {
            getSystemService(android.content.ClipboardManager::class.java)
                .setPrimaryClip(android.content.ClipData.newPlainText("DiPlay", "https://$link"))
            toast(getString(R.string.settings_author_copied))
        }, button(getString(R.string.settings_licenses), false) {
            showDetails(getString(R.string.made_possible_by_open_source),
                getString(R.string.receiver_based_on_xcertplay_licensed_under_gpl_3_0_diplay))
        })
    }

    private enum class UpdateStage { IDLE, CHECKING, AVAILABLE, DOWNLOADING, VERIFYING, READY, FAILED }

    private data class UpdateRowState(
        val stage: UpdateStage, val message: String?, val release: UpdateRelease?, val rollback: UpdateRelease?,
        val file: File?, val savedPath: String?, val savedUri: Uri?,
    )

    private fun openBackup(from: SettingsCategory = SettingsCategory.ABOUT) {
        backupOpenedFrom = from
        page = "backup"
        render()
    }

    private fun backup(content: LinearLayout) {
        val preferredPrefix = when (AirPlayPersistence.loadWirelessHotspotMode(this)) {
            WirelessHotspotMode.WIFI_P2P -> "p2p"
            WirelessHotspotMode.LOCAL_ONLY_HOTSPOT -> "ap"
            WirelessHotspotMode.MANUAL, WirelessHotspotMode.EXISTING_WIFI -> "wlan"
        }
        val addresses = SettingsBackupServer.addressCandidates(preferredPrefix)
        // The same page serves both; opened from Diagnostics, it says what the driver came for.
        val forReport = backupOpenedFrom == SettingsCategory.DIAGNOSTICS
        // The title is in the header.
        var endpoint = backupEndpoint
        if ((backupServer == null || endpoint == null) && addresses.isEmpty()) {
            content.addView(space(SETTINGS_BLOCK_GAP_DP))
            content.addView(label(getString(R.string.backup_no_network), 16, MUTED))
            return
        }
        if (backupServer == null || endpoint == null) {
            val created = SettingsBackupServer(
                page = backupPageHtml(),
                export = { SettingsBackupCodec.export(this, version()) },
                import = { document ->
                    // Interface size and language take effect when the screen is made: remake it once the page closes.
                    fun screenLook() = InterfaceSize.preference(this) to AppLocale.preference(this)
                    val before = screenLook()
                    SettingsBackupCodec.import(this, document).also {
                        if (screenLook() != before) recreateAfterBackup = true
                        // The wheel keys' service keeps its timers and modes until told: the joystick and zoom follow now.
                        WheelKeyService.settingsChanged()
                        // A running CarPlay session turns the car's music profile off or back as restored.
                        GeelyBluetoothMusic.settingChanged()
                    }
                },
                report = { diagnosticReportText(applicationContext).toByteArray(Charsets.UTF_8) },
                codePage = assets.open("settings-code.html").use { it.readBytes() },
                headUnitCode = if (HeadUnitServiceProbe.codeAvailable(applicationContext)) {
                    { HeadUnitServiceProbe.codeArchive(applicationContext) }
                } else null,
                fullLog = { DetailedLog.download(applicationContext) { diagnosticReportText(applicationContext) } },
            )
            created.onCodeEntryClosed = {
                runOnUiThread {
                    if (!isFinishing && !isDestroyed && backupServer === created) render()
                }
            }
            created.onIdle = {
                runOnUiThread {
                    if (isFinishing || isDestroyed || backupServer !== created) return@runOnUiThread
                    stopBackupServer()
                    page = "settings"
                    settingsCategory = backupOpenedFrom
                    render()
                }
            }
            created.onImported = { outcome ->
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    backupSummary = if (outcome.invalid) getString(R.string.backup_import_invalid)
                    else getString(R.string.backup_summary, outcome.applied, outcome.skipped)
                    if (!outcome.invalid && outcome.applied > 0) markReconnectNeeded()
                    render()
                }
            }
            endpoint = created.start()
            if (endpoint == null) {
                created.stop()
                content.addView(space(SETTINGS_BLOCK_GAP_DP))
                content.addView(label(getString(R.string.backup_no_network), 16, MUTED))
                return
            }
            backupServer = created
            backupEndpoint = endpoint
            backupSummary = null
        }
        val active = endpoint
        backupServer?.landing = if (forReport) "#report" else ""
        val qr = ImageView(this).apply {
            val side = dp(240)
            setImageBitmap(SettingsQrCode.encode(active.url(addresses.first()) + if (forReport) "#report" else "", side))
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        content.addView(space(SETTINGS_BLOCK_GAP_DP))
        content.addView(card().apply {
            val hint = label(getString(if (forReport) R.string.settings_report_on_phone_hint else R.string.backup_page_hint), 16, MUTED)
            addView(hint)
            if (forReport) {
                // Whether there is a Full log reads and tidies the disk: off the main thread, then the hint says so.
                val appContext = applicationContext
                Thread({
                    if (runCatching { DetailedLog.hasDownload(appContext) }.getOrDefault(false)) runOnUiThread {
                        if (!isFinishing && !isDestroyed && hint.isAttachedToWindow) {
                            hint.text = getString(R.string.settings_report_on_phone_hint_full_log)
                        }
                    }
                }, "diplay-full-log-hint").start()
            }
            addView(qr, LinearLayout.LayoutParams(dp(240) + dp(24), dp(240) + dp(24)).apply {
                topMargin = dp(SETTINGS_BLOCK_GAP_DP); gravity = Gravity.CENTER_HORIZONTAL
            })
            backupSummary?.let {
                addView(label(it, 15, TEXT).apply { setPadding(0, dp(16), 0, 0) })
            }
            // For a computer, or a phone whose camera will not read the code.
            addView(label(
                if (backupServer?.codeEntryOpen == true) {
                    getString(R.string.backup_type_address, active.typedAddress(addresses.first()),
                        active.code.chunked(3).joinToString(" "))
                } else getString(R.string.backup_code_entry_closed),
                16,
                TEXT,
            ).apply { setPadding(0, dp(16), 0, 0) })
            if (addresses.size > 1) {
                addView(label(
                    addresses.drop(1).joinToString("\n") { getString(R.string.backup_other_addresses, it) },
                    14,
                    MUTED,
                ).apply { setPadding(0, dp(16), 0, 0) })
            }
        })
    }

    private fun stopBackupServer() {
        backupServer?.stop()
        backupServer = null
        backupEndpoint = null
        backupSummary = null
        if (recreateAfterBackup) {
            recreateAfterBackup = false
            window.decorView.post { if (!isFinishing && !isDestroyed) recreate() }
        }
    }

    /** A restored backup changed the interface size or language (set on the server's thread). */
    @Volatile private var recreateAfterBackup = false

    private fun backupPageHtml(): ByteArray = assets.open("settings-backup.html").use { it.readBytes() }

    private fun updateRow(): View {
        val container = column().apply { setPadding(0, dp(12), 0, 0) }
        updateMessage?.let { container.addView(label(it, 14, MUTED)) }
        when (updateStage) {
            UpdateStage.IDLE, UpdateStage.FAILED ->
                container.addView(button(getString(R.string.update_check), false) { checkForUpdates() },
                    matchButton(if (updateMessage == null) 0 else 10, 60))
            UpdateStage.CHECKING -> container.addView(label(getString(
                if (rollbackLoading) R.string.settings_rollback_loading else R.string.update_checking), 14, MUTED))
            UpdateStage.AVAILABLE -> {
                updateNotes(container)
                rollbackNote(container)
                val download = rollbackRelease?.let { getString(R.string.settings_rollback_download, it.tagName) }
                    ?: getString(R.string.update_download)
                container.addView(button(download, true) { downloadUpdate() }, matchButton(10, 60))
            }
            UpdateStage.DOWNLOADING -> container.addView(label(getString(R.string.update_downloading, updateProgress ?: 0), 14, MUTED))
            UpdateStage.VERIFYING -> container.addView(label(getString(R.string.update_verifying), 14, MUTED))
            UpdateStage.READY -> {
                updateNotes(container)
                rollbackNote(container)
                // Not while an install is prepared or runs: the guard in GeelyUpdates would only repeat its message.
                if (!quietInstallRunning) container.addView(
                    button(getString(R.string.update_install, updateRelease?.tagName.orEmpty()), true) { installUpdate() },
                    matchButton(10, 60))
                updateSavedPath?.let { container.addView(label(getString(R.string.update_saved_to, it), 13, MUTED).apply { setPadding(0, dp(10), 0, 0) }) }
            }
        }
        if (rollbackRelease != null && !quietInstallRunning &&
            updateStage in setOf(UpdateStage.AVAILABLE, UpdateStage.READY, UpdateStage.FAILED)) {
            container.addView(button(getString(R.string.settings_rollback_cancel), false) { cancelRollback() },
                matchButton(CONTROL_GAP_DP, 60))
        }
        return container
    }

    /** Previous versions: up to five older releases of the fork, newest first. */
    private fun openPreviousVersions() {
        val generation = beginPreviousVersions()
        Thread({
            val installed = version()
            // The copy kept on the head unit joins the list, and is the list without the internet.
            val outcome = PreviousApk.offer(PreviousApk.saved(applicationContext, installed),
                runCatching { UpdateReleaseLookup.previous(installed, userAgent(), internetConnection()) })
            runOnUiThread {
                if (generation != updateGeneration || isFinishing || isDestroyed) return@runOnUiThread
                outcome.fold(::previousVersionsFound, ::previousVersionsFailed)
            }
        }, "diplay-rollback-list").start()
    }

    private fun beginPreviousVersions(): Int {
        updateFromWindow = false
        rollbackListRestore = UpdateRowState(updateStage, updateMessage, updateRelease, rollbackRelease, updateFile,
            updateSavedPath, updateSavedUri)
        rollbackLoading = true
        updateMessage = null
        updateStage = UpdateStage.CHECKING
        val generation = ++updateGeneration
        render()
        return generation
    }

    private fun previousVersionsFound(releases: List<UpdateRelease>) {
        restoreUpdateRow(if (releases.isEmpty()) getString(R.string.settings_rollback_none) else null)
        if (releases.isNotEmpty()) chooseRollback(releases)
    }

    private fun previousVersionsFailed(failure: Throwable) {
        Log.w("DiPlay-Update", "previous versions failed", failure)
        restoreUpdateRow(updateFailureText(failure))
    }

    /** The row as it was before the list opened, with [message] in place of its own when there is one. */
    private fun restoreUpdateRow(message: String?) {
        val before = rollbackListRestore
        rollbackListRestore = null
        rollbackLoading = false
        updateStage = before?.stage ?: UpdateStage.IDLE
        updateMessage = message ?: before?.message
        updateRelease = before?.release
        rollbackRelease = before?.rollback
        updateFile = before?.file
        updateSavedPath = before?.savedPath
        updateSavedUri = before?.savedUri
        render()
    }

    private fun chooseRollback(releases: List<UpdateRelease>) {
        appDialogBuilder().setTitle(getString(R.string.settings_rollback_choose))
            .setItems(releases.map(::rollbackLabel).toTypedArray()) { _, index ->
                pickRollback(releases[index])
            }
            .setNegativeButton(getString(R.string.cancel), null).show()
    }

    /** The saved copy is private to DiPlay, so there is no APK to take to a computer. */
    private fun rollbackNeedsAdbText(release: UpdateRelease): String =
        getString(if (release.saved != null) R.string.settings_rollback_needs_adb_saved else R.string.settings_rollback_needs_adb)

    private fun rollbackLabel(release: UpdateRelease): String {
        val version = GeelyUpdates.shownVersion(release.tagName.removePrefix("v"))
        return if (release.saved != null) getString(R.string.settings_rollback_saved, version) else version
    }

    /** The chosen older release goes through the update row: notes, download, install. The saved copy needs no download. */
    private fun pickRollback(release: UpdateRelease) {
        updateFromWindow = false
        ++updateGeneration
        rollbackListRestore = null
        rollbackRelease = release
        updateRelease = release
        updateFile = release.saved
        updateSavedPath = null
        updateSavedUri = null
        updateMessage = null
        updateStage = if (release.saved != null) UpdateStage.READY else UpdateStage.AVAILABLE
        render()
    }

    private fun cancelRollback() {
        ++updateGeneration
        rollbackRelease = null
        updateRelease = null
        updateFile = null
        updateSavedPath = null
        updateSavedUri = null
        updateMessage = null
        updateStage = UpdateStage.IDLE
        render()
    }

    /** What is new in the release, from its GitHub description, as plain lines with bullets. */
    private fun updateNotes(container: LinearLayout) {
        val release = updateRelease ?: return
        if (release.notes.isBlank()) return
        container.addView(label(getString(R.string.update_whats_new, release.tagName), 15, TEXT).apply { setPadding(0, dp(SETTINGS_NOTE_GAP_DP), 0, 0) })
        // They scroll on their own: long ones would push the buttons under them off the screen.
        container.addView(LimitedScrollView(this, dp(ABOUT_NOTES_MAX_DP)).apply { addView(label(releaseNotes(release.notes), 14, MUTED)) },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(NOTE_ATTACH_GAP_DP) })
    }

    private fun releaseNotes(notes: String): String = notes.trim().lines().joinToString("\n") { line ->
        val trimmed = line.trimStart()
        when {
            trimmed.startsWith("- ") || trimmed.startsWith("* ") ->
                (if (trimmed.length < line.length) "    ◦ " else "• ") + trimmed.drop(2)
            trimmed.startsWith("#") -> trimmed.trimStart('#').trim()
            else -> line
        }.replace("**", "").replace("`", "")
    }

    /** "What's new": the installed version's changes and those before it, without the internet and without an update. */
    private fun showChanges() {
        val versions = Changelog.load(this)
        val body = column().apply {
            tag = CHANGES_WINDOW_TAG
            setPadding(dp(24), dp(8), dp(24), 0)
            val room = (resources.configuration.screenHeightDp - CHANGES_WINDOW_REST_DP).coerceAtLeast(UPDATE_WINDOW_NOTES_MIN_DP)
            addView(LimitedScrollView(this@DiPlayActivity, dp(room)).apply {
                addView(column().apply {
                    versions.forEachIndexed { index, version ->
                        addView(label(listOf(version.number, changesDate(version.date)).filter(String::isNotEmpty).joinToString(" · "),
                            18, TEXT, true).apply { setPadding(0, dp(if (index == 0) 0 else SETTINGS_BLOCK_GAP_DP), 0, 0) })
                        addView(label(releaseNotes(version.notes), 16, if (index == 0) TEXT else MUTED)
                            .apply { setPadding(0, dp(NOTE_ATTACH_GAP_DP), 0, 0) })
                    }
                    if (versions.isEmpty()) addView(label(getString(R.string.settings_changes_none), 16, MUTED))
                })
            })
        }
        val dialog = appDialogBuilder().setTitle(getString(R.string.settings_changes_open)).setView(body)
            .setPositiveButton(getString(R.string.close), null).show()
        styleDetailsDialog(dialog, appDialogTheme() == R.style.Theme_Xcertplay_Dialog_Dark)
        // As the update window: long lines would stretch it over the whole wide screen.
        dialog.window?.setLayout(dp(minOf(UPDATE_WINDOW_WIDTH_DP, resources.configuration.screenWidthDp)),
            ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    /** In the language of the texts around it: any system language but Russian reads the English ones. */
    private fun changesDate(date: String): String = runCatching {
        val locale = resources.configuration.locales[0].takeIf { it.language == "ru" } ?: java.util.Locale.ENGLISH
        java.text.DateFormat.getDateInstance(java.text.DateFormat.LONG, locale)
            .format(java.sql.Date.valueOf(date))
    }.getOrDefault(date)

    private fun rollbackNote(container: LinearLayout) {
        if (rollbackRelease == null) return
        container.addView(label(getString(R.string.settings_rollback_note), 14, MUTED).apply { setPadding(0, dp(SETTINGS_NOTE_GAP_DP), 0, 0) })
    }

    /** The driver's words for a failed check or download. */
    private fun updateFailureText(failure: Throwable): String {
        val internet = runCatching {
            getSystemService(ConnectivityManager::class.java)?.let(InternetNetworkSelector::select) != null
        }.getOrDefault(true)
        return when (UpdateProblem.of(failure, internet)) {
            UpdateProblem.NO_INTERNET -> getString(R.string.update_error_no_internet)
            UpdateProblem.GITHUB_UNREACHABLE -> getString(R.string.update_error_github)
            UpdateProblem.RATE_LIMIT -> getString(R.string.update_error_rate_limit)
            UpdateProblem.CORRUPT -> getString(R.string.update_error_corrupt)
            UpdateProblem.LOW_SPACE -> getString(R.string.update_error_space)
            UpdateProblem.OTHER -> getString(R.string.update_error_other,
                (failure as? UpdateHttpException)?.let { "GitHub ${it.status}" } ?: failure.message ?: failure.javaClass.simpleName)
        }
    }

    private fun checkForUpdates() {
        updateFromWindow = false
        rollbackRelease = null
        rollbackLoading = false
        rollbackListRestore = null
        updateStage = UpdateStage.CHECKING
        updateMessage = null
        val generation = ++updateGeneration
        render()
        Thread({
            val outcome = runCatching { latestRelease() }
            runOnUiThread {
                if (generation != updateGeneration || isFinishing || isDestroyed) return@runOnUiThread
                outcome.fold(
                    { release ->
                        UpdateAvailability.recordAttempt(this, System.currentTimeMillis())
                        if (release == null) {
                            availableUpdate = null
                            UpdateAvailability.clear(this)
                            updateMessage = getString(R.string.update_up_to_date)
                            updateStage = UpdateStage.IDLE
                        } else {
                            // As saved: a release found during a rate limit keeps the notes of an earlier check.
                            val kept = UpdateAvailability.save(this, release)
                            availableUpdate = kept
                            updateRelease = kept
                            updateStage = UpdateStage.AVAILABLE
                        }
                        render()
                        // The driver asked: the window opens also after "Later".
                        if (release != null && appearanceUpdatesResumed) showUpdateWindow()
                    },
                    { failure ->
                        Log.w("DiPlay-Update", "update check failed", failure)
                        updateMessage = updateFailureText(failure)
                        updateStage = UpdateStage.FAILED
                        render()
                    },
                )
            }
        }, "diplay-update-check").start()
    }

    private fun latestRelease(): UpdateRelease? {
        return UpdateReleaseLookup.latest(version(), userAgent(), internetConnection())
    }

    // While CarPlay runs, the default network is DiPlay's own VPN for the USB link, which has no internet.
    private fun internetConnection(): (URL) -> URLConnection {
        val network = runCatching {
            getSystemService(ConnectivityManager::class.java)?.let(InternetNetworkSelector::select)
        }.getOrNull() ?: return { it.openConnection() }
        return network::openConnection
    }

    /** The home page's "Update available". */
    private fun openAvailableUpdate() {
        if (!quietInstallRunning || rollbackRelease == null) return showUpdateWindow()
        // An older version is being installed: About shows that one.
        page = "settings"
        settingsCategory = SettingsCategory.ABOUT
        render()
    }

    /**
     * Each time DiPlay opens, as the background checks allow: a newer release opens the update window once and
     * then stays on the bar (2026-12-15 and 2026-12-23 requests). Nothing downloads by itself.
     */
    private fun checkForUpdateOnLaunch() {
        if (!GeelyUpdates.active || !UpdateAvailability.backgroundChecksEnabled(this)) return
        Thread({
            val outcome = runCatching { latestRelease() }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                val release = outcome.getOrElse {
                    Log.i("DiPlay-Update", "update check on opening failed", it)
                    return@runOnUiThread
                }
                UpdateAvailability.recordAttempt(this, System.currentTimeMillis())
                availableUpdate = release?.let { UpdateAvailability.save(this, it) }
                if (release == null) UpdateAvailability.clear(this)
                if (page == "home" || page == "settings") render()
                announceUpdate()
            }
        }, "diplay-update-on-open").start()
    }

    /** The open update window; its views change in place, so the notes keep their scroll. */
    private class UpdateWindow(val tagName: String, val dialog: AlertDialog, val status: TextView,
        val progress: ProgressBar, val start: TextView)

    /**
     * Opens the update window by itself, once for each release (2026-12-23 request, as in MCleaner). Only over
     * DiPlay's own home page or Settings: CarPlay is another screen, and nothing opens while it is in front.
     */
    private fun announceUpdate() {
        val release = availableUpdate ?: return
        if (!appearanceUpdatesResumed || (page != "home" && page != "settings")) return
        if (!UpdateAvailability.announced(this, release.tagName)) showUpdateWindow()
    }

    /** "Update available": the installed version, the changes, and the download and install with their progress. */
    private fun showUpdateWindow() {
        val release = availableUpdate ?: return
        // An older version is being installed: About shows that one.
        if (quietInstallRunning && rollbackRelease != null) return
        if (updateWindow != null) return refreshUpdateWindow()
        val status = label("", 14, MUTED).apply { tag = UPDATE_WINDOW_STATUS_TAG; setPadding(0, dp(12), 0, 0) }
        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = ColorStateList.valueOf(ACCENT)
            indeterminateTintList = ColorStateList.valueOf(ACCENT)
        }
        val start = button(getString(R.string.update_window_start), true) { availableUpdate?.let(::updateNow) }
        val body = column().apply {
            tag = UPDATE_WINDOW_TAG
            setPadding(dp(24), dp(8), dp(24), dp(20))
            addView(label(getString(R.string.update_window_installed, GeelyUpdates.shownVersion(version())), 14, MUTED))
            if (release.notes.isNotBlank()) {
                val room = (resources.configuration.screenHeightDp - UPDATE_WINDOW_REST_DP)
                    .coerceIn(UPDATE_WINDOW_NOTES_MIN_DP, UPDATE_WINDOW_NOTES_MAX_DP)
                addView(LimitedScrollView(this@DiPlayActivity, dp(room)).apply {
                    addView(label(releaseNotes(release.notes), 16, TEXT))
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
            }
            addView(status)
            addView(progress, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            addView(row().apply {
                gravity = Gravity.CENTER_VERTICAL or Gravity.END
                listOf(button(getString(R.string.update_window_later), false) { updateLater() }, start).forEach {
                    it.setPadding(dp(20), 0, dp(20), 0)
                    addView(it, LinearLayout.LayoutParams(-2, dp(56)).apply { marginStart = dp(12) })
                }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(SETTINGS_BLOCK_GAP_DP) })
        }
        val dialog = appDialogBuilder()
            .setTitle(getString(R.string.update_window_title, release.tagName.removePrefix("v")))
            .setView(body)
            .setOnCancelListener { updateLater() }
            .show()
        styleDetailsDialog(dialog, appDialogTheme() == R.style.Theme_Xcertplay_Dialog_Dark)
        // Long lines would stretch the window over the whole wide screen.
        dialog.window?.setLayout(dp(minOf(UPDATE_WINDOW_WIDTH_DP, resources.configuration.screenWidthDp)),
            ViewGroup.LayoutParams.WRAP_CONTENT)
        updateWindow = UpdateWindow(release.tagName, dialog, status, progress, start)
        refreshUpdateWindow()
    }

    private fun refreshUpdateWindow() {
        val shown = updateWindow ?: return
        val release = availableUpdate
        if (release?.tagName != shown.tagName) {
            closeUpdateWindow()
            // A still newer release turned up: its own changes; none at all: there is nothing to update to.
            return if (release != null) showUpdateWindow() else Unit
        }
        val text = updateStatus()
        shown.status.text = text.orEmpty()
        shown.status.visibility = if (text == null) View.GONE else View.VISIBLE
        val busy = updateBusy()
        val percent = updateProgress.takeIf { updateStage == UpdateStage.DOWNLOADING && !quietInstallRunning }
        shown.progress.visibility = if (busy) View.VISIBLE else View.GONE
        shown.progress.isIndeterminate = percent == null
        shown.progress.progress = percent ?: 0
        shown.start.text = getString(updateAction(release))
        // Nothing to press twice while it downloads or installs.
        shown.start.isEnabled = !busy
        shown.start.alpha = if (busy) .4f else 1f
    }

    /** "Later" only hides the window: a download goes on, and the bar shows it. */
    private fun updateLater() {
        updateWindow?.let { UpdateAvailability.announce(this, it.tagName) }
        closeUpdateWindow()
        refreshUpdateBar()
    }

    private fun closeUpdateWindow() {
        val shown = updateWindow ?: return
        updateWindow = null
        shown.dialog.dismiss()
    }

    private fun updateBusy() = quietInstallRunning || updateFromWindow && updateLoading()

    private fun updateReady(release: UpdateRelease) = updateStage == UpdateStage.READY && rollbackRelease == null &&
        updateRelease?.tagName == release.tagName && updateFile?.isFile == true

    private fun updateAction(release: UpdateRelease): Int = when {
        updateFromWindow && (updateStage == UpdateStage.FAILED || updateInstallFailed) -> R.string.update_bar_retry
        updateReady(release) -> R.string.update_window_install
        else -> R.string.update_window_start
    }

    /**
     * "A new version is out", on the home page and in Settings: the way back to the window after "Later", with the
     * progress of a hidden download. "Hide" removes the bar until a newer release; the home page's "Update
     * available" and About still offer it. Null without one.
     */
    private fun updateBar(): View? {
        val release = availableUpdate ?: return null
        if (!updateFromWindow && UpdateAvailability.postponed(this, release.tagName)) return null
        return noticeBar(UPDATE_BAR_TAG, label(getString(R.string.update_bar_title, release.tagName.removePrefix("v")), 16, TEXT, true),
            updateStatus()?.let { label(it, 14, MUTED).apply { tag = UPDATE_BAR_STATUS_TAG } }) { action ->
            if (updateBusy()) {
                if (rollbackRelease == null) action(R.string.update_bar_open, false) { showUpdateWindow() }
            } else {
                action(R.string.update_bar_hide, false) {
                    updateFromWindow = false
                    UpdateAvailability.postpone(this, release.tagName)
                    render()
                }
                when (val next = updateAction(release)) {
                    R.string.update_window_start -> action(R.string.update_bar_now, true) { showUpdateWindow() }
                    else -> action(next, true) { updateNow(release) }
                }
            }
        }
    }

    /** One bar above the page: its texts, and the buttons [actions] adds (text, whether it is the main one, click). */
    private fun noticeBar(barTag: String, title: View, status: View?,
        actions: ((Int, Boolean, () -> Unit) -> Unit) -> Unit): View = column().apply {
        background = rounded(RAIL_SELECTED, RAIL_SELECTED_BORDER)
        setPadding(dp(20), dp(10), dp(12), dp(10))
        tag = barTag
        val texts = column().apply {
            addView(title)
            status?.let(::addView)
        }
        // On a narrow screen the buttons take their own row under the text.
        val narrow = resources.configuration.screenWidthDp < UPDATE_BAR_ONE_ROW_DP
        if (narrow) addView(texts)
        addView(row().apply {
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
            if (!narrow) addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
            actions { text, primary, click ->
                addView(button(getString(text), primary, click).apply { setPadding(dp(20), 0, dp(20), 0) },
                    LinearLayout.LayoutParams(-2, dp(52)).apply { marginStart = dp(12) })
            }
        })
    }

    private fun hotspotBandWarned() = AirPlayPersistence.loadWirelessEnabled(this) &&
        AirPlayPersistence.loadWirelessHotspotMode(this) == WirelessHotspotMode.MANUAL &&
        com.shilapi.xcertplay.network.CarHotspotBand.warn(this)

    /** The car's hotspot was on 2.4 GHz in the last session, on the home page and in Settings; see CarHotspotBand. */
    private fun hotspotBandBar(): View =
        noticeBar(HOTSPOT_BAND_BAR_TAG, label(getString(R.string.hotspot_band_title), 16, WARNING, true),
            label(getString(R.string.hotspot_band_text), 14, MUTED)) { action ->
            action(R.string.update_bar_hide, false) {
                com.shilapi.xcertplay.network.CarHotspotBand.hide(this)
                refreshHotspotBandBar()
            }
            action(R.string.hotspot_band_open, true) { openCarWifiSettings() }
        }

    /** The bar's place on the page, empty without a warning. */
    private fun hotspotBandSlot(): LinearLayout = column().apply {
        tag = HOTSPOT_BAND_SLOT_TAG
        fillHotspotBandSlot(this)
    }

    private fun fillHotspotBandSlot(slot: LinearLayout) {
        slot.removeAllViews()
        if (hotspotBandWarned()) slot.addView(hotspotBandBar(),
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(SETTINGS_BLOCK_GAP_DP) })
    }

    /**
     * The session tells the band seconds after it starts, while this page may be on screen. Only the bar changes: a
     * render would end a wheel key's learning and lose the focus.
     */
    private fun refreshHotspotBandBar() {
        val slot = window?.decorView?.findViewWithTag<LinearLayout>(HOTSPOT_BAND_SLOT_TAG) ?: return
        if ((slot.childCount > 0) != hotspotBandWarned()) fillHotspotBandSlot(slot)
    }

    private fun updateStatus(): String? = when {
        // The older version's install runs: its progress is not this release's, and About shows it.
        quietInstallRunning && rollbackRelease != null -> null
        (updateFromWindow || quietInstallRunning) && updateMessage != null -> updateMessage
        updateFromWindow && updateStage == UpdateStage.DOWNLOADING -> getString(R.string.update_downloading, updateProgress ?: 0)
        updateFromWindow && updateStage == UpdateStage.VERIFYING -> getString(R.string.update_verifying)
        availableUpdate?.let(::updateReady) == true -> getString(R.string.update_ready)
        else -> getString(R.string.update_bar_hint).takeIf { GeelyUpdates.active }
    }

    /** The download moved on: only the texts change, so the notes keep their scroll and the buttons their focus. */
    private fun refreshUpdateBarStatus() {
        // A download started in About shows there; the bar does not change with it.
        if (!updateFromWindow) return
        refreshUpdateWindow()
        val shown = window?.decorView?.findViewWithTag<TextView>(UPDATE_BAR_STATUS_TAG)
        val text = updateStatus()
        if (shown != null && text != null) shown.text = text else refreshUpdateBar()
    }

    /** Redraws only the window and the bar: a render on every percent would throw the page's scroll and focus away. */
    private fun refreshUpdateBar() {
        refreshUpdateWindow()
        val shown = window?.decorView?.findViewWithTag<View>(UPDATE_BAR_TAG) ?: return
        val parent = shown.parent as? ViewGroup ?: return
        val next = updateBar() ?: return render()
        val index = parent.indexOfChild(shown)
        val params = shown.layoutParams
        parent.removeViewAt(index)
        parent.addView(next, index, params)
    }

    /** Downloads [release] and installs it when it is ready, from the window or the bar. */
    private fun updateNow(release: UpdateRelease) {
        // One install or download at a time. A rollback's download gives way.
        if (quietInstallRunning) return
        UpdateAvailability.announce(this, release.tagName)
        if (updateLoading()) {
            // About started this download: the window shows it from now on, and the install follows.
            updateFromWindow = true
            return render()
        }
        leaveRollback()
        updateFromWindow = true
        val ready = updateReady(release)
        updateRelease = release
        if (ready) installUpdate() else downloadUpdate()
    }

    /** The update itself downloads, not an older version. */
    private fun updateLoading() = rollbackRelease == null &&
        (updateStage == UpdateStage.DOWNLOADING || updateStage == UpdateStage.VERIFYING)

    private fun leaveRollback() {
        if (rollbackRelease != null || rollbackLoading) {
            // A rollback download or list still running must not come back into the update flow.
            ++updateGeneration
            rollbackLoading = false
            rollbackListRestore = null
            updateFile = null
            updateSavedPath = null
            updateSavedUri = null
            updateStage = UpdateStage.AVAILABLE
        }
        rollbackRelease = null
    }

    private fun scheduleBackgroundUpdateChecks() {
        runCatching { BackgroundUpdateScheduler.schedule(applicationContext) }
            .onFailure { Log.i("DiPlay-Update", "background update scheduling unavailable", it) }
    }

    private fun downloadUpdate() {
        if (updateRelease == null) return
        updateInstallFailed = false
        updateStage = UpdateStage.DOWNLOADING
        updateSavedPath = null
        updateSavedUri = null
        updateProgress = null
        updateMessage = null
        val generation = ++updateGeneration
        val rollback = rollbackRelease
        render()
        val listener = object : UpdateDownloader.Listener {
            override fun progress(percent: Int) {
                if (generation != updateGeneration) return
                updateStage = UpdateStage.DOWNLOADING
                updateProgress = percent
                updateMessage = null
                refreshUpdateUi(generation)
            }

            override fun retrying(next: Int, attempts: Int, waitSeconds: Int) {
                if (generation != updateGeneration) return
                updateMessage = getString(R.string.update_retrying, waitSeconds, next, attempts)
                refreshUpdateUi(generation)
            }

            override fun verifying() {
                if (generation != updateGeneration) return
                updateStage = UpdateStage.VERIFYING
                refreshUpdateUi(generation)
            }
        }
        Thread({
            var release: UpdateRelease? = null
            val outcome = runCatching {
                // The cached release can be an hour old. Download the newest one, or the older one chosen to roll back to.
                val latest = rollback ?: findUpdate() ?: return@runCatching null
                release = latest
                fetchUpdate(latest, listener)
            }
            val saved = outcome.getOrNull()?.let { UpdateApkExport.copy(applicationContext, it) }
            runOnUiThread {
                if (generation != updateGeneration || isFinishing || isDestroyed) return@runOnUiThread
                outcome.fold(
                    { file ->
                        if (file == null) {
                            // The window closes with its release; say why.
                            if (updateWindow != null) toast(getString(R.string.update_up_to_date))
                            UpdateAvailability.clear(this)
                            availableUpdate = null
                            updateFromWindow = false
                            updateRelease = null
                            updateMessage = getString(R.string.update_up_to_date)
                            updateStage = UpdateStage.IDLE
                        } else {
                            updateRelease = release
                            updateFile = file
                            updateSavedPath = saved?.path
                            updateSavedUri = saved?.uri
                            updateMessage = null
                            updateStage = UpdateStage.READY
                            // The bar names what is installed: a release newer than the one found an hour ago too.
                            // One found without GitHub's API has no notes: those of the same release stay.
                            val found = release
                            if (rollback == null && found != null &&
                                (found.tagName != availableUpdate?.tagName || found.notes.isNotBlank())) {
                                // Saved too: the screen reads it again each time it comes back.
                                availableUpdate = UpdateAvailability.save(this, found)
                            }
                        }
                        // An install restarts CarPlay: with the window out of sight it waits for the driver.
                        val watched = updateWindow != null && appearanceUpdatesResumed
                        if (file != null && updateFromWindow && rollback == null && (watched || !carPlayRunning())) installUpdate()
                        else render()
                    },
                    { failure ->
                        Log.w("DiPlay-Update", "update download failed", failure)
                        updateMessage = updateFailureText(failure)
                        updateStage = UpdateStage.FAILED
                        render()
                    },
                )
            }
        }, "diplay-update-download").start()
    }

    private fun installUpdate() {
        // No unknown-sources pre-check: some head units answer its settings page with "Not supported yet".
        // The chosen installer asks for that permission itself.
        val file = updateFile ?: return
        updateInstallFailed = false
        if (!GeelyUpdates.active) return installApk(file)
        // The private car build installs through adbd without a dialog; the installer is the fallback.
        val generation = updateGeneration
        val rollback = rollbackRelease
        // The check and the copy take seconds on a slow head unit. Until the install starts or fails, the row
        // says so and offers no button: a second tap or the list of previous versions would start another flow.
        quietInstallRunning = true
        updateMessage = getString(R.string.settings_update_preparing)
        render()
        updateInstallWorker(Runnable {
            val problem = apkCheck(applicationContext, file, rollback != null)
            // The installed version is copied aside first; DiPlay keeps the copy when it starts on another version.
            val copy = if (problem == null) PreviousApk.prepare(applicationContext) else null
            val started = problem == null && quietInstall(applicationContext, file, rollback != null)
            // A rollback that adbd did not start ends here; an update goes on in the system installer.
            if (copy != null && !started && rollback != null) PreviousApk.discard(copy)
            runOnUiThread {
                quietInstallRunning = false
                if (generation != updateGeneration || isFinishing || isDestroyed) return@runOnUiThread
                if (problem != null) {
                    updateInstallFailed = true
                    UpdateAvailability.recordInstall(applicationContext, System.currentTimeMillis(), "refused=${problem.diagnostic}")
                    updateMessage = getString(when (problem) {
                        GeelyUpdates.ApkProblem.NOT_NEWER -> R.string.update_apk_not_newer
                        GeelyUpdates.ApkProblem.NOT_OLDER -> R.string.settings_rollback_not_older
                        GeelyUpdates.ApkProblem.OTHER_SIGNER -> R.string.update_apk_other_signer
                        GeelyUpdates.ApkProblem.NOT_APK, GeelyUpdates.ApkProblem.OTHER_PACKAGE -> R.string.update_apk_not_diplay
                    })
                    render()
                    return@runOnUiThread
                }
                if (!started && rollback != null) {
                    // The system installer cannot put an older build over a newer one.
                    UpdateAvailability.recordInstall(applicationContext, System.currentTimeMillis(), "rollback ${rollback.tagName} needs adb")
                    updateMessage = rollbackNeedsAdbText(rollback)
                    render()
                    return@runOnUiThread
                }
                if (!started) {
                    updateMessage = null
                    render()
                    return@runOnUiThread installApk(file)
                }
                quietInstallRunning = true
                UpdateAvailability.recordInstall(applicationContext, System.currentTimeMillis(),
                    rollback?.let { "adb rollback ${it.tagName}" + if (it.saved != null) " from the saved copy" else "" } ?: "adb")
                updateMessage = getString(R.string.update_installing_quietly)
                render()
                watchQuietInstall(generation)
            }
        })
    }

    // A working install ends this process. One that fails leaves it running, so tell the driver why.
    private fun watchQuietInstall(generation: Int) {
        updateInstallWorker(Runnable {
            repeat(QUIET_INSTALL_WATCH_SECONDS) {
                Thread.sleep(1_000)
                val failure = GeelyUpdates.installFailure(applicationContext) ?: return@repeat
                runOnUiThread {
                    quietInstallRunning = false
                    if (generation != updateGeneration || isFinishing || isDestroyed) return@runOnUiThread
                    UpdateAvailability.recordInstall(applicationContext, System.currentTimeMillis(), "adb failed=$failure")
                    updateInstallFailed = true
                    updateMessage = "${getString(R.string.update_failed)}: $failure"
                    render()
                }
                return@Runnable
            }
            // Still running after the watch: offer the row's controls again.
            runOnUiThread {
                quietInstallRunning = false
                if (!isFinishing && !isDestroyed) refreshUpdateBar()
            }
        })
    }

    private fun installApk(file: File) {
        // The public copy lets file managers such as MT Manager open the APK. The private provider URI is the fallback,
        // including when the driver deleted the public copy.
        // The public copy is outside the app's control, so it must still match the verified file. Hashing two
        // APKs takes seconds on a slow head unit, so it runs off the main thread.
        val savedUri = updateSavedUri
        val generation = updateGeneration
        updateInstallWorker(Runnable {
            val publicUri = savedUri?.takeIf { sameContent(it, file) }
            runOnUiThread {
                if (generation == updateGeneration && !isFinishing && !isDestroyed) startInstaller(file, publicUri)
            }
        })
    }

    private fun startInstaller(file: File, publicUri: Uri?) {
        val uri = publicUri ?: FileProvider.getUriForFile(this, "$packageName.update-apks", file)
        val view = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        // Ask only when several installers exist. A lone system installer opens directly, as before.
        val installers = packageManager.queryIntentActivities(view, PackageManager.MATCH_DEFAULT_ONLY).size
        val launch = if (installers > 1) Intent.createChooser(view, null) else view
        val outcome = "${if (installers > 1) "chooser" else "direct"} uri=${if (publicUri != null) "public" else "provider"} installers=$installers"
        try {
            startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            Log.i("DiPlay-Update", "install started: $outcome")
            UpdateAvailability.recordInstall(applicationContext, System.currentTimeMillis(), outcome)
        } catch (failure: RuntimeException) {
            Log.w("DiPlay-Update", "install failed to start: $outcome", failure)
            UpdateAvailability.recordInstall(applicationContext, System.currentTimeMillis(), "$outcome failed=${failure.javaClass.simpleName}")
            updateInstallFailed = true
            updateMessage = getString(R.string.update_failed)
            render()
        }
    }

    private fun sameContent(uri: Uri, verified: File): Boolean = runCatching {
        val copy = contentResolver.openInputStream(uri)?.use { UpdateChecksums.sha256Hex(it) }
        copy != null && copy == UpdateChecksums.sha256Hex(verified)
    }.getOrDefault(false)

    private fun refreshUpdateUi(generation: Int) {
        runOnUiThread {
            if (generation != updateGeneration || isFinishing || isDestroyed) return@runOnUiThread
            if (page == "settings" && settingsCategory == SettingsCategory.ABOUT) render() else refreshUpdateBarStatus()
        }
    }

    private fun userAgent() = "DiPlay/${version()}"

    // An opted-in connection prepares the hotspot in the controller instead of stopping at this reminder.
    private fun carHotspotOff(): Boolean =
        AirPlayPersistence.loadWirelessHotspotMode(this) == WirelessHotspotMode.MANUAL &&
            CarHotspotSettings.reportedOff(this, com.shilapi.xcertplay.network.CarHotspotStatus.isEnabled(this)) &&
            !(CarHotspotSettings.enabled(this) && CarHotspotTethering.permitted(this))

    /**
     * Other head units: starting the hotspot needs only Android's "Modify system settings" access
     * (WRITE_SETTINGS), which the driver allows on the system screen. No ADB is involved.
     */
    /** The car hotspot's controls: the second half of the wireless card, under their own subheading. */
    private fun systemHotspotSettings(card: LinearLayout) {
        run {
            val heading = getString(R.string.settings_car_hotspot_control)
            searchIndexSink?.add(heading)
            card.addView(label(heading, 18, TEXT, true).apply { setPadding(0, dp(SETTINGS_BLOCK_GAP_DP), 0, 0) })
            autoCarHotspotToggle(card)
            // Read by the home screen's Exit button only, so it needs no reconnect.
            toggle(card, getString(R.string.settings_hotspot_off_on_exit),
                getString(R.string.settings_hotspot_off_on_exit_description), CarHotspotSettings.disableOnExit(this),
                details = getString(R.string.settings_hotspot_off_on_exit_details)) { enabled ->
                CarHotspotSettings.setDisableOnExit(this, enabled)
                if (enabled && !CarHotspotTethering.permitted(this)) openWriteSettingsAccess()
            }
            if (CarHotspotTethering.permitted(this)) {
                card.addView(label(getString(R.string.settings_write_settings_granted), 14, READY).apply {
                    setPadding(0, dp(SETTINGS_NOTE_GAP_DP), 0, 0)
                })
            } else {
                writeSettingsMissingRow(card)
            }
            // For a car that also joins the iPhone's hotspot for its own internet; both need the next connection.
            // On by default on a Geely/ECARX head unit, as CarPlayController.startHotspotCompanions reads them.
            val companionsDefault = EcarxWheelSpeed.present()
            toggle(card, getString(R.string.settings_hotspot_block_forwarding),
                getString(R.string.settings_hotspot_block_forwarding_description),
                com.shilapi.xcertplay.network.CarHotspotCompanion.blockForwarding(this, companionsDefault),
                details = getString(R.string.settings_hotspot_block_forwarding_details)) {
                com.shilapi.xcertplay.network.CarHotspotCompanion.setBlockForwarding(this, it)
                markReconnectNeeded()
            }
            toggle(card, getString(R.string.settings_hotspot_rejoin_wifi),
                getString(R.string.settings_hotspot_rejoin_wifi_description),
                com.shilapi.xcertplay.network.CarHotspotCompanion.rejoinWifi(this, companionsDefault),
                details = getString(R.string.settings_hotspot_rejoin_wifi_details)) {
                com.shilapi.xcertplay.network.CarHotspotCompanion.setRejoinWifi(this, it)
                markReconnectNeeded()
            }
        }
    }

    private fun openWriteSettingsAccess() {
        if (!CarHotspotHelp.openWriteAccess(this)) toast(getString(R.string.open_this_setting_from_your_car_s_settings_app))
    }

    /** The same switch in Settings and in the setup guide. */
    private fun autoCarHotspotToggle(card: LinearLayout, changed: () -> Unit = {}) {
        toggle(card, getString(R.string.auto_car_hotspot_title),
            getString(R.string.settings_auto_car_hotspot_system_description), CarHotspotSettings.enabled(this),
            details = getString(R.string.settings_auto_car_hotspot_system_details)) { enabled ->
            CarHotspotHelp.setAutomatic(this, enabled)
            if (!enabled) startupHotspotCancelled = true
            else if (!CarHotspotTethering.permitted(this)) openWriteSettingsAccess()
            changed()
        }
    }

    private fun writeSettingsMissingRow(card: LinearLayout) =
        inlineActionRow(card, getString(R.string.settings_write_settings_missing_short), MUTED,
            getString(R.string.settings_write_settings_allow),
            title = getString(R.string.settings_write_settings_title)) { openWriteSettingsAccess() }

    /** Without this card a Geely/ECARX driver never learns that network ADB lets DiPlay grant its own permissions. */
    /** ADB access, the last block of the permissions card: what it gives, its state and the check. */
    /** ADB's state, one line above the card's buttons; the check itself is one of those buttons. */
    private fun headUnitAdbStatus(card: LinearLayout) {
        searchIndexSink?.add(getString(R.string.check_adb_access))
        if (searchIndexSink != null) return
        val adbEnabled = Settings.Global.getInt(contentResolver, Settings.Global.ADB_ENABLED, 0) == 1
        // A silent check never shows the approval prompt; with debugging off there is nothing to ask.
        if (headUnitAdbAccess == null && !headUnitAdbChecking) {
            if (adbEnabled) checkHeadUnitAdb(mayAsk = false) else headUnitAdbAccess = LocalAdb.Access.UNREACHABLE
        }
        val access = headUnitAdbAccess
        val status = when {
            headUnitAdbChecking -> getString(if (headUnitAdbAsking) R.string.adb_checking_may_ask else R.string.adb_checking)
            access == null -> getString(R.string.adb_not_checked)
            // The card's own short form: how to turn it on is behind (i) right above.
            access == LocalAdb.Access.UNREACHABLE -> getString(
                if (adbOffText() == R.string.adb_off) R.string.settings_adb_card_off else R.string.settings_adb_card_not_answering)
            else -> headUnitAdbStatusText(access)
        }
        val color = when {
            headUnitAdbChecking || access == null -> MUTED
            access == LocalAdb.Access.READY -> READY
            else -> WARNING
        }
        card.addView(label(status, 14, color).apply { setPadding(0, dp(SETTINGS_NOTE_GAP_DP), 0, 0) })
    }

    /** With ADB ready: the permissions it can grant, or that they are all granted. */
    private fun headUnitAdbFollowUp(card: LinearLayout) {
        if (searchIndexSink != null || headUnitAdbAccess != LocalAdb.Access.READY) return
        if (UsbPermissionSetup.snapshot(this).values.all { it }) {
            card.addView(label(getString(R.string.btn_permissions_ready), 14, READY)
                .apply { setPadding(0, dp(SETTINGS_NOTE_GAP_DP), 0, 0) })
        } else {
            card.addView(button(getString(R.string.btn_auto_apply_permissions), false) { autoApplyPermissions() },
                matchButton(SETTINGS_NOTE_GAP_DP, 54))
        }
    }

    /** Buttons of one kind in [columns] per row; every button in a row has the same height. */
    private fun buttonGrid(card: LinearLayout, actions: List<Pair<String, () -> Unit>>, columns: Int) {
        actions.chunked(columns).forEach { chunk ->
            card.addView(row().apply {
                chunk.forEachIndexed { index, (text, onClick) ->
                    addView(button(text, false) { onClick() }.apply {
                        if (text == getString(R.string.check_adb_access)) isEnabled = !headUnitAdbChecking
                    }, LinearLayout.LayoutParams(0, dp(CONTROL_HEIGHT_DP), 1f).apply {
                        if (index > 0) marginStart = dp(SETTINGS_NOTE_GAP_DP)
                    })
                }
                // A short last row keeps its buttons the width of the others.
                repeat(columns - chunk.size) { addView(space(0), LinearLayout.LayoutParams(0, 1, 1f).apply {
                    marginStart = dp(SETTINGS_NOTE_GAP_DP)
                }) }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(SETTINGS_NOTE_GAP_DP) })
        }
    }

    /** Check first; the change and the restore are offered only where the check allows them. */
    private fun wifiSingleChannelControls(card: LinearLayout) {
        val single = com.shilapi.xcertplay.network.WifiSingleChannel
        card.addView(detailedNote(getString(R.string.settings_wifi_single_channel_short),
            getString(R.string.settings_wifi_single_channel_description), 16))
        if (searchIndexSink != null) return
        val check = wifiSingleChannelCheck
        val status = when {
            wifiSingleChannelBusy -> getString(R.string.settings_wifi_single_channel_working)
            check == null -> getString(R.string.settings_wifi_single_channel_unchecked)
            else -> when (check.state) {
                WifiSingleChannelState.UNAVAILABLE -> getString(R.string.settings_wifi_single_channel_unavailable)
                WifiSingleChannelState.NO_FILES -> getString(R.string.settings_wifi_single_channel_no_files)
                WifiSingleChannelState.PROTECTED -> getString(R.string.settings_wifi_single_channel_protected)
                WifiSingleChannelState.OFF -> getString(R.string.settings_wifi_single_channel_off)
                WifiSingleChannelState.ON -> getString(R.string.settings_wifi_single_channel_on)
                WifiSingleChannelState.OTHER -> getString(R.string.settings_wifi_single_channel_other, check.values)
            }
        }
        val color = when {
            wifiSingleChannelBusy || check == null -> MUTED
            check.state == WifiSingleChannelState.ON -> READY
            check.state == WifiSingleChannelState.OFF -> TEXT
            else -> WARNING
        }
        card.addView(label(status, 14, color).apply { setPadding(0, dp(12), 0, 0) })
        // One row of short buttons: the actions are rare, and full-width rows pushed the next setting off screen.
        val actions = row().apply { layoutParams = matchButton(SETTINGS_NOTE_GAP_DP, SETTINGS_ACTION_ROW_HEIGHT_DP) }
        fun action(title: Int, enabled: Boolean = true, click: () -> Unit) {
            actions.addView(button(getString(title), false, click).apply { isEnabled = enabled },
                LinearLayout.LayoutParams(0, -1, 1f).apply { if (actions.childCount > 0) marginStart = dp(CONTROL_GAP_DP) })
        }
        action(R.string.settings_wifi_single_channel_check, enabled = !wifiSingleChannelBusy) {
            runWifiSingleChannel("check") { app, log -> single.check(app, log) }
        }
        if (!wifiSingleChannelBusy && check?.state == WifiSingleChannelState.OFF) {
            action(R.string.settings_wifi_single_channel_enable) {
                confirmWifiSingleChannel("enable", R.string.settings_wifi_single_channel_enable,
                    R.string.settings_wifi_single_channel_enable_confirm) { app, log -> single.enable(app, log) }
            }
        }
        if (!wifiSingleChannelBusy && check != null && check.backup && check.state != WifiSingleChannelState.UNAVAILABLE) {
            action(R.string.settings_wifi_single_channel_restore) {
                confirmWifiSingleChannel("restore", R.string.settings_wifi_single_channel_restore,
                    R.string.settings_wifi_single_channel_restore_confirm) { app, log ->
                    // The driver's no to the default: DiPlay does not make the change by itself again.
                    WifiSingleChannelDefault.driverRestored(app)
                    single.restore(app, log)
                }
            }
        }
        card.addView(actions)
    }

    /** exp wifi_single_channel is on by default: one attempt per install ([WifiSingleChannelDefault]). */
    private fun applyWifiSingleChannelDefault() {
        // Only validated on the Monjaro: another make with the same Wi-Fi chip keeps its driver configuration.
        if (carMake() != CarMake.GEELY || !WifiSingleChannelDefault.pending(this) ||
            !WifiSingleChannelDefault.applies()) return
        if (!WifiSingleChannelDefault.busy.compareAndSet(false, true)) return
        val app = applicationContext
        Thread({
            val before = try {
                runCatching { WifiSingleChannelDefault.applyOnce(app) }
            } finally {
                WifiSingleChannelDefault.busy.set(false)
            }
            runOnUiThread {
                val outcome = before.getOrNull() ?: return@runOnUiThread
                wifiSingleChannelCheck = outcome.check
                if (isFinishing || isDestroyed) return@runOnUiThread
                refreshWifiSingleChannelDialog() // An open dialog leaves "working" for the result.
                // No render here: it would drop the focus of a search the driver is typing. The next render shows it.
                if (outcome.enabled) toast(getString(R.string.settings_wifi_single_channel_default_applied))
            }
        }, "diplay-wifi-scc-default").start()
    }

    private fun confirmWifiSingleChannel(step: String, title: Int, message: Int,
        action: (Context, (String) -> Unit) -> com.shilapi.xcertplay.network.WifiSingleChannel.Check) {
        appDialogBuilder().setTitle(getString(title)).setMessage(getString(message))
            .setPositiveButton(getString(title)) { _, _ -> runWifiSingleChannel(step, action) }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    /** [step] names the action in the `exp wifi_single_channel:` log lines: check, enable or restore. */
    private fun runWifiSingleChannel(
        step: String,
        action: (Context, (String) -> Unit) -> com.shilapi.xcertplay.network.WifiSingleChannel.Check,
    ) {
        if (!WifiSingleChannelDefault.busy.compareAndSet(false, true)) return
        render()
        refreshWifiSingleChannelDialog()
        val app = applicationContext
        Thread({
            val key = ExperimentKeys.WIFI_SINGLE_CHANNEL
            val result = try {
                action(app) {
                    Log.i("DiPlay-WifiScc", it)
                    ExperimentLog.event(app, key, "$step: $it")
                }
            } catch (failure: RuntimeException) {
                ExperimentLog.event(app, key, "$step → error: ${ExperimentLog.errorName(failure)}")
                null
            } finally {
                WifiSingleChannelDefault.busy.set(false)
            }
            if (result != null) {
                ExperimentLog.action(app, key, "$step → ${result.state}" + (if (result.backup) " backup" else ""))
            }
            runOnUiThread {
                if (result != null) wifiSingleChannelCheck = result
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (page == "settings") render()
                refreshWifiSingleChannelDialog()
            }
        }, "diplay-wifi-single-channel").start()
    }

    private fun headUnitAdbStatusText(access: LocalAdb.Access): String = getString(when (access) {
        LocalAdb.Access.READY -> R.string.adb_access_ready
        LocalAdb.Access.NOT_APPROVED -> R.string.adb_not_approved
        LocalAdb.Access.UNREACHABLE -> adbOffText()
        LocalAdb.Access.UNSUPPORTED -> R.string.adb_pairing_only
    })

    private fun checkHeadUnitAdb(mayAsk: Boolean) {
        if (headUnitAdbChecking) return
        headUnitAdbChecking = true
        headUnitAdbAsking = mayAsk
        // The silent check starts while the card is being built, which renders it as "checking" already.
        if (mayAsk) render()
        val app = applicationContext
        val probe = headUnitAdbProbe
        Thread({
            val access = runCatching { probe(app, mayAsk) }
                .onFailure { Log.w("DiPlay-Adb", "head unit ADB check failed", it) }
                .getOrDefault(LocalAdb.Access.UNREACHABLE)
            Log.i("DiPlay-Adb", "head unit ADB check mayAsk=$mayAsk access=$access")
            runOnUiThread {
                headUnitAdbChecking = false
                headUnitAdbAsking = false
                headUnitAdbAccess = access
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (page == "settings") render()
                if (mayAsk) toast(headUnitAdbStatusText(access))
            }
        }, "diplay-head-unit-adb").start()
    }

    /** The display check's card: what it does, the button, and the last result. */
    private fun displayCheckControls(card: LinearLayout) {
        card.addView(detailedNote(getString(R.string.settings_display_check_short),
            getString(R.string.settings_display_check_description), 16))
        card.addView(button(getString(if (displayCheckRunning) R.string.settings_display_check_running
            else R.string.settings_display_check_run), false) { runDisplayCheck() }
            .apply { isEnabled = !displayCheckRunning }, matchButton(10, 60))
        val result = displayCheckResult ?: return
        card.addView(label(displayCheckSummary(result), 16, TEXT).apply {
            setTextIsSelectable(true)
            setPadding(0, dp(SETTINGS_NOTE_GAP_DP), 0, 0)
        })
        card.addView(label(displayCheckList(result), 14, MUTED).apply {
            setTextIsSelectable(true)
            setPadding(0, dp(SETTINGS_NOTE_GAP_DP), 0, 0)
        })
    }

    /** The displays Android gives apps at once, then dumpsys over ADB on a worker thread. */
    private fun runDisplayCheck() {
        if (displayCheckRunning) return
        displayCheckRunning = true
        val visible = runCatching { DisplayCheck.visibleScreens(this) }
            .onFailure { Log.w("DiPlay-Display", "display list failed", it) }
            .getOrDefault(emptyList())
        val adbEnabled = Settings.Global.getInt(contentResolver, Settings.Global.ADB_ENABLED, 0) == 1
        // The cluster's number is a Geely fact; the emulator's Monjaro mode counts as one.
        val geely = carMake() == CarMake.GEELY || runCatching { GeelyClusterMap.available(this) }.getOrDefault(false)
        // Displays 1 and 3 are Monjaro facts; the emulator's Monjaro mode counts as one here too.
        val monjaro = geely && (DisplayCheck.monjaro(listOf(Build.PRODUCT, Build.DEVICE, Build.MODEL, Build.BOARD)) ||
            runCatching { EmulatorCluster.active() }.getOrDefault(false))
        val app = applicationContext
        val dump = displayCheckDump
        render()
        Thread({
            var result: DisplayCheck.Result? = null
            try {
                val text = if (!adbEnabled) DisplayCheck.Dump(DisplayCheck.Adb.OFF) else runCatching { dump(app) }
                    .onFailure { Log.w("DiPlay-Display", "dumpsys display over ADB failed", it) }
                    // No answer can be told from a broken one here: the key or the connection failed.
                    .getOrDefault(DisplayCheck.Dump(DisplayCheck.Adb.UNREACHABLE))
                val done = runCatching { DisplayCheck.result(visible, text, geely, monjaro) }
                    .onFailure { Log.w("DiPlay-Display", "dumpsys display could not be read", it) }
                    .getOrElse { DisplayCheck.result(visible, DisplayCheck.Dump(DisplayCheck.Adb.UNREAD), geely, monjaro) }
                result = done
                for (line in DisplayCheck.logLines(done)) {
                    Log.i("DiPlay-Display", line)
                    SessionLogLines.append(app, line)
                }
            } catch (failure: RuntimeException) {
                Log.w("DiPlay-Display", "display check failed", failure)
            } finally {
                runOnUiThread {
                    displayCheckRunning = false
                    if (result != null) displayCheckResult = result
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    displayNumbersShown = result?.let { done ->
                        runCatching { showDisplayNumbers(done) }
                            .onFailure { Log.w("DiPlay-Display", "display numbers failed", it) }
                            .getOrDefault(emptyList())
                    }.orEmpty()
                    if (result != null) {
                        val line = "Display check numbers: shown on " +
                            displayNumbersShown.joinToString(",").ifEmpty { "none" }
                        Log.i("DiPlay-Display", line)
                        SessionLogLines.append(app, line)
                    }
                    if (page == "settings") render()
                }
            }
        }, "diplay-display-check").start()
    }

    /** One line per Monjaro screen: the display that is it, or that none is; then a display shown on the centre screen. */
    private fun displayCheckSummary(result: DisplayCheck.Result): String {
        fun line(role: DisplayCheck.Role, title: Int): String {
            val found = result.withRole(role)
            val cluster = result.withRole(DisplayCheck.Role.CLUSTER).firstOrNull()?.id
            val value = when {
                found.isNotEmpty() -> found.joinToString("; ", transform = ::displayCheckScreen)
                role == DisplayCheck.Role.HUD && result.geely && cluster != null ->
                    getString(R.string.settings_display_check_hud_on_cluster, cluster, DisplayCheck.HUD_TOP_ON_CLUSTER)
                else -> getString(R.string.settings_display_check_not_found)
            }
            return getString(R.string.settings_display_check_role, getString(title), value)
        }
        return listOf(
            line(DisplayCheck.Role.CENTER, R.string.settings_display_check_center),
            line(DisplayCheck.Role.CLUSTER, R.string.settings_display_check_cluster),
            line(DisplayCheck.Role.PASSENGER, R.string.settings_display_check_passenger),
            line(DisplayCheck.Role.HUD, R.string.settings_display_check_hud),
        ).plus(result.withRole(DisplayCheck.Role.ON_CENTER).map { screen ->
            getString(R.string.settings_display_check_role, getString(R.string.settings_display_check_on_center),
                displayCheckScreen(screen))
        }).joinToString("\n")
    }

    /** Every display, with what Android and dumpsys say of it, after where the list came from. */
    private fun displayCheckList(result: DisplayCheck.Result): String {
        val source = getString(when (result.adb) {
            DisplayCheck.Adb.READ -> R.string.settings_display_check_with_adb
            DisplayCheck.Adb.OFF -> R.string.settings_display_check_apps_only
            DisplayCheck.Adb.NOT_APPROVED -> R.string.settings_display_check_adb_not_approved
            DisplayCheck.Adb.UNREACHABLE -> R.string.settings_display_check_adb_unreachable
            DisplayCheck.Adb.UNSUPPORTED -> R.string.settings_display_check_adb_pairing_only
            DisplayCheck.Adb.NO_OUTPUT, DisplayCheck.Adb.UNREAD -> R.string.settings_display_check_adb_unread
        })
        if (result.screens.isEmpty()) return source + "\n" + getString(R.string.settings_display_check_none)
        val numbers = if (displayNumbersShown.isEmpty()) "" else "\n" + getString(
            R.string.settings_display_check_numbers_shown, displayNumbersShown.joinToString(", "),
            (DisplayNumbers.SHOW_MILLIS / 1000).toInt()) +
            result.screens.filter { it.id in displayNumbersShown }.mapNotNull { DisplayNumbers.target(it, result.geely) }
                .firstOrNull { it.hudTop != null }
                ?.let { "\n" + getString(R.string.settings_display_check_numbers_hud, it.id, it.hudTop!!) }.orEmpty()
        val rows = result.screens.joinToString("\n") { screen ->
            listOfNotNull(
                displayCheckScreen(screen),
                screen.refreshHz?.let { String.format(Locale.US, "%.0f Hz", it) },
                screen.state.ifEmpty { null },
                screen.type.ifEmpty { null },
                screen.owner,
                if (screen.visibleToApps) null else getString(R.string.settings_display_check_hidden),
                screen.flags.takeIf { it.isNotEmpty() }?.joinToString(" ") { it.removePrefix("FLAG_") },
            ).joinToString(", ")
        }
        return source + numbers + "\n\n" + getString(R.string.settings_display_check_all) + ":\n" + rows
    }

    private fun displayCheckScreen(screen: DisplayCheck.Screen): String = getString(R.string.settings_display_check_screen,
        screen.id?.toString() ?: getString(R.string.settings_display_check_no_number),
        screen.name, screen.width, screen.height, screen.densityDpi)

    /** Whether the wireless card carries the car hotspot's controls too. */
    private fun systemHotspotShown(): Boolean = settingsSectionFilter?.contains(SettingsSection.SYSTEM_HOTSPOT) != false &&
        AirPlayPersistence.loadWirelessHotspotMode(this) == WirelessHotspotMode.MANUAL &&
        CarHotspotTethering.appStartSupported()

    private fun systemHotspotSection(card: LinearLayout) {
        if (AirPlayPersistence.loadWirelessHotspotMode(this) != WirelessHotspotMode.MANUAL) return
        if (CarHotspotTethering.appStartSupported()) {
            systemHotspotSettings(card)
        } else {
            Log.i("DiPlay-Hotspot", "settings hidden: Android ${Build.VERSION.SDK_INT} does not let an app start tethering")
        }
    }

    /** [withEarlyStart]: early start's switch follows this one on the page, so a change redraws it. */
    private fun openAfterCarStartsToggle(parent: LinearLayout, withEarlyStart: Boolean = false) {
        adbToggle(parent, R.string.open_after_the_car_starts,
            R.string.availability_depends_on_your_head_unit_s_startup_settings,
            read = { AirPlayPersistence.loadAutoStartOnBoot(this) },
            needsAdb = { CarHotspotSettings.enabled(this) &&
                AirPlayPersistence.loadWirelessHotspotMode(this) == WirelessHotspotMode.MANUAL },
            permissions = { listOf(CarHotspotSetup.Permission.BOOT_LAUNCH) }) {
            AirPlayPersistence.saveAutoStartOnBoot(this, it)
            if (withEarlyStart) render()
        }
    }

    private fun adbToggle(parent: LinearLayout, title: Int, description: Int, read: () -> Boolean,
        needsAdb: () -> Boolean = { true },
        permissions: () -> List<CarHotspotSetup.Permission> = { emptyList() }, save: (Boolean) -> Unit) {
        val control = toggle(parent, getString(title), getString(description), read(),
            enabled = !adbSwitchChangePending) { enabled ->
            if (updatingAdbSwitches || adbSwitchChangePending) return@toggle
            if (enabled && needsAdb()) requestAdbSwitchChange(permissions()) { save(true) }
            else save(enabled)
        }
        adbSwitches[title] = control to read
    }

    /** [refused]: DiPlay got no ADB access (or permission) this time; [save] did not run. */
    /** Tests answer the ADB request themselves instead of reaching a real ADB, such as a running emulator's. */
    @androidx.annotation.VisibleForTesting
    internal var adbSwitchGrant: ((android.content.Context, List<CarHotspotSetup.Permission>) -> LocalAdb.Access)? = null

    private fun requestAdbSwitchChange(permissions: List<CarHotspotSetup.Permission>, refused: () -> Unit = {},
        save: () -> Unit) {
        if (adbSwitchChangePending) {
            updateAdbSwitches()
            return
        }
        val app = applicationContext
        adbSwitchChangePending = true
        updateAdbSwitches()
        if (page == "settings" && settingsCategory == SettingsCategory.CONNECTION) render()
        Thread({
            var access = LocalAdb.Access.UNREACHABLE
            val ready = runCatching {
                access = (adbSwitchGrant ?: { context, wanted -> CarHotspotSetup.grant(context, wanted) })(app, permissions)
                access == LocalAdb.Access.READY && permissions.all { it.granted(app) }
            }.getOrDefault(false)
            runOnUiThread {
                adbSwitchChangePending = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                val message = if (ready) {
                    if (permissions.isEmpty()) R.string.adb_access_ready else R.string.hotspot_permission_granted
                } else when (access) {
                    LocalAdb.Access.NOT_APPROVED -> R.string.adb_not_approved
                    LocalAdb.Access.UNREACHABLE -> adbOffText()
                    LocalAdb.Access.UNSUPPORTED -> R.string.adb_pairing_only
                    else -> R.string.hotspot_permission_failed
                }
                if (ready) save() else refused()
                updateAdbSwitches()
                toast(getString(message))
                // Re-enable the vehicle controls disabled while this authorization was outstanding.
                if (page == "settings" && settingsCategory == SettingsCategory.CONNECTION) render()
            }
        }, "diplay-adb-switch").start()
    }

    private fun updateAdbSwitches() {
        updatingAdbSwitches = true
        for ((control, read) in adbSwitches.values) {
            control.isChecked = read()
            control.isEnabled = !adbSwitchChangePending
        }
        updatingAdbSwitches = false
    }

    private fun startCarHotspotOnLaunch() {
        syncCarHotspotWithRootOnLaunch()
        if (!startupHotspotEligible()) return
        val app = applicationContext
        Thread({
            val result = CarHotspotTethering.enable(app,
                isCancelled = { startupHotspotCancelled || !startupHotspotEligible() },
                // The report has no logcat; the session log shows the hotspot was started as DiPlay opened.
                log = {
                    Log.i("DiPlay-Hotspot", it)
                    SessionLogLines.append(app, "DiPlay opened: $it")
                },
            )
            runOnUiThread {
                if (isFinishing || isDestroyed || result == CarHotspotTethering.Result.CANCELLED) return@runOnUiThread
                hotspotStartupResult = result
                if (page == "home") render()
            }
        }, "diplay-hotspot-startup").start()
    }

    private var carHotspotConfigStatus: Int? = null
    // What the import last read from the car. Saving exactly these writes nothing new to the car, so
    // it gets no overwrite warning.
    private var importedCarHotspot: CarHotspotSavedCredentials? = null

    // Copies the car's saved hotspot details into our settings without touching the car. When the
    // car's configuration cannot be read the write path runs instead, after a warning: it keeps the
    // car's name and password, or creates new details when nothing is saved on either side.
    private fun importCarHotspotConfig() {
        // The driver just turned the switch on, so the read may ask the car to approve DiPlay's ADB key,
        // as the other ADB switches do. Without asking it could only fail on a car that never saw the key.
        if (Build.VERSION.SDK_INT > Build.VERSION_CODES.N_MR1) {
            carHotspotConfigStatus = R.string.adb_checking_may_ask
            render()
        }
        Thread({
            val read = CarHotspotConfigRead.read(applicationContext, mayAsk = true, log = ::hotspotImportStep)
            Log.i("DiPlay-Hotspot", "car hotspot config read: credentials=${read.credentials != null} reason=${read.reason}")
            ExperimentLog.action(applicationContext, ExperimentKeys.HOTSPOT_IMPORT, when {
                read.credentials != null -> "read → imported"
                read.reason == CarHotspotConfigRead.Reason.ADB_UNAVAILABLE -> "read → refused: ADB ${read.access ?: "unavailable"}"
                else -> "read → nothing to import (${read.reason ?: "none"}), offering a write"
            })
            val saved = read.credentials
            if (saved != null) {
                AirPlayPersistence.saveManualHotspotSsid(applicationContext, saved.ssid)
                AirPlayPersistence.saveManualHotspotPassphrase(applicationContext, saved.passphrase)
                AirPlayPersistence.saveManualHotspotSecurity(applicationContext, saved.security)
                runOnUiThread {
                    carHotspotConfigStatus = null
                    importedCarHotspot = saved
                    toast(getString(R.string.settings_car_hotspot_config_imported))
                    render()
                }
                return@Thread
            }
            runOnUiThread {
                when {
                    read.reason == CarHotspotConfigRead.Reason.ADB_UNAVAILABLE -> {
                        carHotspotConfigStatus = when (read.access) {
                            LocalAdb.Access.NOT_APPROVED -> R.string.adb_not_approved
                            LocalAdb.Access.UNSUPPORTED -> R.string.adb_pairing_only
                            else -> adbOffText()
                        }
                        render()
                    }
                    else -> {
                        carHotspotConfigStatus = null
                        render()
                        appDialogBuilder()
                            .setTitle(getString(R.string.settings_car_hotspot_config_dialog_title))
                            .setMessage(getString(
                                // With nothing saved yet the write creates the details, so the warning
                                // must say that instead of only announcing an overwrite.
                                if (hasSavedHotspotDetails()) R.string.settings_car_hotspot_config_dialog_message
                                else R.string.settings_car_hotspot_config_dialog_generate_message,
                            ))
                            .setPositiveButton(getString(R.string.settings_car_hotspot_config_dialog_confirm)) { _, _ -> writeCarHotspotConfigNow() }
                            .setNegativeButton(getString(R.string.cancel)) { _, _ ->
                                ExperimentLog.toggled(this, ExperimentKeys.HOTSPOT_IMPORT, false, reason = "write cancelled")
                                CarHotspotSettings.setConfigWrite(this, false)
                                render()
                            }
                            .setOnCancelListener {
                                ExperimentLog.toggled(this, ExperimentKeys.HOTSPOT_IMPORT, false, reason = "write cancelled")
                                CarHotspotSettings.setConfigWrite(this, false)
                                render()
                            }
                            .show()
                    }
                }
            }
        }, "diplay-hotspot-config-read").start()
    }

    /** True when valid manual hotspot details are already saved, without generating any. */
    private fun hasSavedHotspotDetails(): Boolean {
        val ssid = AirPlayPersistence.loadManualHotspotSsid(this)
        val passphrase = AirPlayPersistence.loadManualHotspotPassphrase(this)
        return ssid.isNotBlank() && ManualHotspotValidation.error(ssid, passphrase) == null
    }

    // One-shot write of the saved manual hotspot details; the toggle only stores the opt-in.
    private fun writeCarHotspotConfigNow() {
        val credentials = launchHotspotCredentials()
        if (credentials == null) {
            carHotspotConfigStatus = R.string.finish_setup_save_your_hotspot_details_to_use_this_mode
            render()
            return
        }
        Thread({
            var access = LocalAdb.Access.READY
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                access = runCatching { CarHotspotSetup.grant(applicationContext, emptyList()) }
                    .getOrDefault(LocalAdb.Access.UNREACHABLE)
            }
            val outcome = if (access != LocalAdb.Access.READY) CarHotspotConfigWrite.WriteOutcome(CarHotspotConfigWrite.Result.ADB_UNAVAILABLE)
            else CarHotspotConfigWrite.write(applicationContext, credentials, log = ::hotspotImportStep)
            Log.i("DiPlay-Hotspot", "car hotspot config write: ${outcome.result}")
            ExperimentLog.action(applicationContext, ExperimentKeys.HOTSPOT_IMPORT, "write → ${outcome.result}" +
                if (outcome.result == CarHotspotConfigWrite.Result.ADB_UNAVAILABLE) " ($access)" else "")
            runOnUiThread {
                carHotspotConfigStatus = when (outcome.result) {
                    CarHotspotConfigWrite.Result.WRITTEN -> {
                        // The car may have kept its own SSID; DiPlay must offer the iPhone the name
                        // that is actually broadcast.
                        outcome.ssid?.let { AirPlayPersistence.saveManualHotspotSsid(applicationContext, it) }
                        toast(getString(R.string.settings_car_hotspot_config_effect))
                        R.string.settings_car_hotspot_config_written
                    }
                    CarHotspotConfigWrite.Result.SKIPPED -> R.string.settings_car_hotspot_config_wpa3
                    CarHotspotConfigWrite.Result.OPEN_REJECTED -> R.string.settings_car_hotspot_config_open
                    CarHotspotConfigWrite.Result.ADB_UNAVAILABLE -> when (access) {
                        LocalAdb.Access.NOT_APPROVED -> R.string.adb_not_approved
                        LocalAdb.Access.UNSUPPORTED -> R.string.adb_pairing_only
                        else -> adbOffText()
                    }
                    else -> R.string.settings_car_hotspot_config_failed
                }
                render()
            }
        }, "diplay-hotspot-config-write").start()
    }

    private fun launchHotspotCredentials(): HotspotCredentials? {
        if (!CarHotspotSettings.configWrite(this)) return null
        val ssid = AirPlayPersistence.loadManualHotspotSsid(this)
        val passphrase = AirPlayPersistence.loadManualHotspotPassphrase(this)
        if (ssid.isBlank()) {
            val generated = ManualHotspotProvisioning.generate()
            AirPlayPersistence.saveManualHotspotSsid(this, generated.ssid)
            AirPlayPersistence.saveManualHotspotPassphrase(this, generated.passphrase)
            AirPlayPersistence.saveManualHotspotSecurity(this, ManualHotspotSecurity.WPA2)
            Log.i("DiPlay-Hotspot", "provisioned a generated hotspot")
            return HotspotCredentials(generated.ssid, generated.passphrase,
                ManualHotspotSecurity.WPA2)
        }
        if (ManualHotspotValidation.error(ssid, passphrase) != null) return null
        return HotspotCredentials(ssid, passphrase,
            AirPlayPersistence.loadManualHotspotSecurity(this))
    }

    private fun startupHotspotEligible(): Boolean =
        CarHotspotSetup.shouldStartOnLaunch(applicationContext, CarPlayBackgroundSession.hasSession())

    private fun hotspotResultText(result: CarHotspotTethering.Result): String = getString(when (result) {
        CarHotspotTethering.Result.READY -> R.string.hotspot_control_on
        CarHotspotTethering.Result.PERMISSION_REQUIRED -> R.string.hotspot_control_missing
        CarHotspotTethering.Result.UNSUPPORTED -> R.string.hotspot_control_unsupported
        CarHotspotTethering.Result.TIMED_OUT -> R.string.hotspot_control_timeout
        else -> R.string.hotspot_control_failed
    })

    /** Android's access screen was opened from "Car hotspot is off": with the access allowed, connecting goes on. */
    private var connectAfterHotspotAccess = false

    private fun carHotspotOffDialog() {
        var dialog: AlertDialog? = null
        val auto = CarHotspotHelp.offer(this)?.let { offer ->
            column().apply {
                setPadding(dp(24), dp(12), dp(24), 0)
                addView(button(getString(offer.label), true) {
                    dialog?.dismiss()
                    if (CarHotspotHelp.accept(this@DiPlayActivity)) connect(true)
                    else {
                        connectAfterHotspotAccess = true
                        openWriteSettingsAccess()
                    }
                }, matchButton(0, 56))
            }
        }
        dialog = appDialogBuilder().setTitle(getString(R.string.car_hotspot_is_off))
            .setMessage(listOf(getString(R.string.msg_car_hotspot_connect, AirPlayPersistence.loadManualHotspotSsid(this)),
                getString(R.string.car_hotspot_not_the_iphone), getString(R.string.msg_car_hotspot_already_on)).joinToString("\n\n"))
            .setView(auto)
            .setPositiveButton(getString(R.string.open_car_settings)) { _, _ -> openCarWifiSettings() }
            .setNeutralButton(getString(R.string.connect)) { _, _ ->
                // The driver sees the hotspot on: trust that over Android's report, or this dialog would
                // come back on every tap (#604).
                CarHotspotSettings.setOffReportIgnored(this, true)
                connect(true)
            }
            .setNegativeButton(getString(R.string.cancel), null).show()
    }

    /**
     * A step of the car hotspot import, in logcat and, with the detailed log on, as an `exp` line. A shell's
     * reply stays out of the line: it may quote what the car saved.
     */
    private fun hotspotImportStep(line: String) {
        Log.i("DiPlay-Hotspot", line)
        ExperimentLog.detail(applicationContext, ExperimentKeys.HOTSPOT_IMPORT) { "step ${ExperimentLog.hotspotImportStep(line)}" }
    }

    private fun repairBootStart() {
        val dialog = appDialogBuilder()
            .setTitle(getString(R.string.boot_start_repair))
            .setMessage(getString(R.string.boot_start_repair_running))
            .setNegativeButton(getString(R.string.common_cancel), null)
            .show()
        Thread({
            val attempt = runCatching {
                com.shilapi.xcertplay.hud.BootStartRepair.apply(applicationContext, packageName)
            }
            val result = attempt.getOrNull()
            ExperimentLog.action(applicationContext, ExperimentKeys.BOOT_REPAIR, when {
                result == null -> "error ${ExperimentLog.errorName(attempt.exceptionOrNull())}"
                result.applied -> "applied steps=${result.lines.size}"
                else -> "refused steps=${result.lines.size}"
            })
            result?.lines?.forEach { ExperimentLog.detail(applicationContext, ExperimentKeys.BOOT_REPAIR, "step $it") }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                dialog.dismiss()
                val text = result?.lines?.joinToString("\n")?.let { getString(R.string.boot_start_repair_result, it) }
                    ?: getString(R.string.adb_check_failed)
                appDialogBuilder()
                    .setTitle(getString(R.string.boot_start_repair))
                    .setMessage(text)
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
            }
        }, "diplay-boot-repair").start()
    }

    /** Opens the head unit's Bluetooth screen. */
    private fun openBluetoothSettings() {
        openSystem(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
    }

    private fun openCarWifiSettings() {
        if (!CarHotspotHelp.openHotspotSettings(this)) toast(getString(R.string.open_this_setting_from_your_car_s_settings_app))
    }

    private fun openCarClientWifiSettings() {
        openSystem(Intent(Settings.ACTION_WIFI_SETTINGS))
    }

    private fun openSetupGuide(fromSettings: Boolean) {
        setupFromSettings = fromSettings
        setupStep = SetupGuide.STEP_CONNECTION
        page = "setup"
        render()
    }

    private fun closeSetupGuide(connectNow: Boolean = false) {
        SetupGuide.markSeen(this)
        page = if (setupFromSettings) "settings" else "home"
        setupFromSettings = false
        setupStep = SetupGuide.STEP_CONNECTION
        render()
        if (connectNow) connect(AirPlayPersistence.loadWirelessEnabled(this), "setup guide")
    }

    private fun setupGuide(content: LinearLayout) {
        val step = setupStep.coerceIn(SetupGuide.STEP_CONNECTION, SetupGuide.STEP_DONE)
        content.addView(label(getString(R.string.setup_step_of, step + 1, SetupGuide.STEP_COUNT), 13, ACCENT, true)
            .apply { letterSpacing = .12f })
        val progress = row().apply { setPadding(0, dp(10), 0, dp(20)) }
        repeat(SetupGuide.STEP_COUNT) { index ->
            progress.addView(View(this).apply {
                background = GradientDrawable().apply {
                    setColor(if (index <= step) ACCENT else BUTTON); cornerRadius = dp(3).toFloat()
                }
            }, LinearLayout.LayoutParams(0, dp(6), 1f).apply { if (index > 0) marginStart = dp(8) })
        }
        content.addView(progress)
        when (step) {
            SetupGuide.STEP_CONNECTION -> setupConnectionStep(content)
            SetupGuide.STEP_IPHONE -> setupIphoneStep(content)
            SetupGuide.STEP_FEATURES -> setupFeaturesStep(content)
            else -> setupDoneStep(content)
        }
        if (step == SetupGuide.STEP_DONE) return
        val footer = row().apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(6), 0, 0) }
        footer.addView(button(getString(R.string.setup_skip), false) { closeSetupGuide() },
            LinearLayout.LayoutParams(0, dp(60), 1f))
        footer.addView(space(16), LinearLayout.LayoutParams(dp(16), 1))
        footer.addView(button(getString(R.string.setup_next), true) {
            setupStep = step + 1; render()
        },
            LinearLayout.LayoutParams(0, dp(60), 1f))
        content.addView(footer)
    }

    private fun setupTitle(content: LinearLayout, title: Int, description: String) {
        content.addView(label(getString(title), 34, TEXT, true))
        content.addView(label(description, 17, MUTED).apply { setPadding(0, dp(8), 0, dp(24)) })
    }

    private fun setupConnectionStep(content: LinearLayout) {
        setupTitle(content, R.string.setup_connection_title, getString(R.string.setup_connection_description))
        val card = card()
        wirelessLinkControls(card)
        val carHotspot = pendingCarHotspotSetup || AirPlayPersistence.loadWirelessHotspotMode(this) == WirelessHotspotMode.MANUAL
        if (carHotspot && CarHotspotTethering.appStartSupported()) {
            autoCarHotspotToggle(card) { render() }
            if (CarHotspotHelp.offer(this) == CarHotspotHelp.Offer.ALLOW_ACCESS) writeSettingsMissingRow(card)
        }
        content.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(SETTINGS_BLOCK_GAP_DP) })
    }

    /** "Choose iPhone · <name>" once an iPhone is chosen. Before that there is no name to show, only "Choose iPhone". */
    private fun chooseIphoneTitle(): String =
        if (DiPlayPreferences.phoneAddress(this) == null) getString(R.string.choose_iphone)
        else "${getString(R.string.choose_iphone_prefix)}${DiPlayPreferences.phoneName(this)}"

    private fun setupIphoneStep(content: LinearLayout) {
        setupTitle(content, R.string.setup_iphone_title, getString(R.string.keep_bluetooth_and_wi_fi_on_your_iphone_pair_with_the_car))
        val card = card()
        val chosen = DiPlayPreferences.phoneAddress(this) != null
        card.addView(label(if (chosen) DiPlayPreferences.phoneName(this) else getString(R.string.setup_iphone_none), 22,
            if (chosen) READY else TEXT, true))
        card.addView(button(chooseIphoneTitle(), !chosen) {
            choosePhone()
        }, matchButton(16, 60))
        card.addView(button(getString(R.string.review_app_permissions), false) {
            openAppPermissions()
        }, matchButton(12, 60))
        content.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(SETTINGS_BLOCK_GAP_DP) })
    }

    private fun setupFeaturesStep(content: LinearLayout) {
        val geely = carMake() == CarMake.GEELY
        // Another car is not named.
        setupTitle(content, R.string.setup_features_title,
            if (geely) getString(R.string.setup_features_description, getString(R.string.setup_car_geely_name))
            else getString(R.string.setup_features_description_unknown))
        val card = card()
        val entries = if (geely) SetupGuide.geelyFeatures(GeelyClusterMap.available(this))
            else SetupGuide.features()
        entries.forEach { entry ->
            val before = card.childCount
            when (entry.feature) {
                SetupGuide.Feature.AUTO_CONNECT -> toggle(card, getString(R.string.connect_when_diplay_opens),
                    getString(R.string.settings_auto_connect_short), DiPlayPreferences.autoConnect(this),
                    details = getString(R.string.default_connection_description)) {
                    DiPlayPreferences.saveAutoConnect(this, it)
                }
                SetupGuide.Feature.LOCATION -> toggle(card, getString(R.string.report_location_to_iphone),
                    getString(R.string.sends_precise_android_location_as_carplay_gps_data_when_th),
                    AirPlayPersistence.loadLocationReportingEnabled(this),
                    details = getString(R.string.settings_car_gps_details), save = ::onLocationReportingChanged)
                SetupGuide.Feature.CLUSTER_MAP -> toggle(card,
                    getString(R.string.carplay_map_on_instrument_cluster),
                    getString(R.string.settings_cluster_map_short),
                    AirPlayPersistence.loadClusterMapEnabled(this),
                    details = getString(R.string.shows_the_iphone_s_cluster_map_on_the_instrument_cluster_c)) {
                    saveClusterMap(it, reason = "setup guide")
                }
                // The HUD takes the dashboard map's window: without that map on it would do nothing.
                // The same choice as in Navigation, so the guide and Settings name it alike.
                SetupGuide.Feature.GEELY_HUD_MAP -> if (AirPlayPersistence.loadClusterMapEnabled(this)) {
                    hudOpenChoice(card, reason = "setup guide")
                }
            }
            if (card.childCount > before) card.addView(setupBadges(entry))
        }
        content.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(SETTINGS_BLOCK_GAP_DP) })
        if (geely) {
            val adb = card()
            adb.addView(label(getString(R.string.settings_head_unit_adb_title), 22, TEXT, true))
            adb.addView(label(getString(R.string.setup_geely_adb_hint), 16, MUTED).apply { setPadding(0, dp(8), 0, 0) })
            content.addView(adb, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(SETTINGS_BLOCK_GAP_DP) })
        }
    }

    private fun setupBadges(entry: SetupGuide.Entry): LinearLayout = row().apply {
        setPadding(0, dp(2), 0, dp(14))
        fun badge(text: String, color: Int) = label(text, 12, color, true).apply {
            background = GradientDrawable().apply {
                setColor(Color.TRANSPARENT); cornerRadius = dp(10).toFloat(); setStroke(dp(1), color)
            }
            setPadding(dp(10), dp(3), dp(10), dp(3))
        }
        // A plain setting (no status) has no badge; the row still keeps the gap below the switch.
        if (entry.status == SetupGuide.Status.TESTED) {
            addView(badge(getString(R.string.setup_badge_tested), READY), LinearLayout.LayoutParams(-2, -2))
        }
        if (entry.needsAdb) addView(badge(getString(R.string.setup_badge_adb), ACCENT),
            LinearLayout.LayoutParams(-2, -2).apply { if (childCount > 0) marginStart = dp(8) })
    }

    private var setupHotspotOff = false

    /** The car's hotspot takes seconds to come up, so the driver may be back before it is on. */
    private fun refreshSetupLeft() {
        if (page == "setup" && setupStep == SetupGuide.STEP_DONE && carHotspotOff() != setupHotspotOff) render()
    }

    /** What wireless CarPlay still lacks at the end of the guide, each with the button that settles it. */
    private fun setupLeftCard(): LinearLayout? {
        if (!AirPlayPersistence.loadWirelessEnabled(this)) return null
        val card = card()
        fun item(text: String, vararg actions: Pair<String, () -> Unit>) {
            card.addView(label(text, 18, WARNING, true).apply {
                setPadding(0, if (card.childCount > 0) dp(SETTINGS_BLOCK_GAP_DP) else 0, 0, 0)
            })
            val wide = resources.configuration.screenWidthDp >= 850
            val buttons = if (wide) row() else column()
            actions.forEachIndexed { index, (title, click) ->
                buttons.addView(button(title, false, click), if (wide) LinearLayout.LayoutParams(0, dp(60), 1f).apply {
                    topMargin = dp(12); if (index > 0) marginStart = dp(12)
                } else matchButton(12, 60))
            }
            card.addView(buttons)
        }
        if (AirPlayPersistence.loadWirelessHotspotMode(this) == WirelessHotspotMode.MANUAL || pendingCarHotspotSetup) {
            if (carHotspotDetailsMissing()) item(getString(R.string.setup_left_hotspot_details),
                getString(R.string.setup_left_hotspot_details_action) to { setupStep = SetupGuide.STEP_CONNECTION; render() })
            if (carHotspotOff()) item("${getString(R.string.car_hotspot_is_off)}. ${getString(R.string.car_hotspot_not_the_iphone)}",
                *listOfNotNull<Pair<String, () -> Unit>>(
                    getString(R.string.open_car_hotspot_settings) to { openCarWifiSettings() },
                    CarHotspotHelp.offer(this)?.let { offer ->
                        getString(offer.label) to { if (CarHotspotHelp.accept(this)) render() else openWriteSettingsAccess() }
                    },
                ).toTypedArray())
        }
        if (DiPlayPreferences.phoneAddress(this) == null) item(getString(R.string.setup_iphone_none),
            getString(R.string.choose_iphone) to { choosePhone() })
        return card.takeIf { it.childCount > 0 }
    }

    private fun setupDoneStep(content: LinearLayout) {
        setupHotspotOff = carHotspotOff()
        val left = setupLeftCard()
        if (left == null) setupTitle(content, R.string.setup_done_title, getString(R.string.setup_done_description))
        else {
            setupTitle(content, R.string.setup_left_title, getString(R.string.setup_left_description))
            content.addView(left, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(SETTINGS_BLOCK_GAP_DP) })
        }
        val card = card()
        card.addView(button(getString(R.string.connect_phone), left == null) { closeSetupGuide(connectNow = true) }, matchButton(0, 60))
        card.addView(button(getString(R.string.settings), false) {
            SetupGuide.markSeen(this)
            setupFromSettings = false
            setupStep = SetupGuide.STEP_CONNECTION
            page = "settings"
            render()
        }, matchButton(12, 60))
        card.addView(button(getString(R.string.done), false) { closeSetupGuide() }, matchButton(12, 60))
        content.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(SETTINGS_BLOCK_GAP_DP) })
    }

    private fun connectionSetup(content: LinearLayout) {
        // The title is in the header.
        content.addView(label(getString(R.string.set_up_once_your_details_stay_saved_for_the_next_drive_cha), 17, MUTED).apply { setPadding(0, 0, 0, dp(24)) })
        section(content, getString(R.string.s_1_choose_your_connection)) { card -> wirelessLinkControls(card) }
        section(content, getString(R.string.s_2_pair_your_iphone)) { card ->
            card.addView(label(getString(R.string.keep_bluetooth_and_wi_fi_on_your_iphone_pair_with_the_car), 16, MUTED))
            card.addView(button(chooseIphoneTitle(), false) { choosePhone() }, matchButton(12, 60))
            card.addView(button(getString(R.string.review_app_permissions), false) {
                openAppPermissions()
            }, matchButton(12, 60))
        }
        section(content, getString(R.string.s_3_connect)) { card ->
            card.addView(label(getString(R.string.return_from_car_settings_to_diplay_then_connect_accept_the), 16, MUTED))
            card.addView(button(getString(R.string.connect_phone), true) { connect(true) }, matchButton(12, 60))
        }
        section(content, getString(R.string.prefer_a_cable)) { card ->
            card.addView(label(getString(R.string.use_a_usb_data_cable_and_the_car_s_usb_data_port_unlock_yo), 16, MUTED))
            card.addView(button(getString(R.string.connect_with_usb), false) { connect(false) }, matchButton(12, 60))
        }
    }

    private fun wirelessLinkControls(parent: LinearLayout) {
        val mode = if (pendingCarHotspotSetup) WirelessHotspotMode.MANUAL else AirPlayPersistence.loadWirelessHotspotMode(this)
        val modes = listOf(WirelessHotspotMode.MANUAL, WirelessHotspotMode.WIFI_P2P, WirelessHotspotMode.EXISTING_WIFI)
        val titles = listOf(getString(R.string.settings_built_in_car_hotspot_recommended), getString(R.string.settings_wifi_direct_choice), getString(R.string.existing_wifi_title))
        val descriptions = listOf(
            getString(R.string.hotspot_mode_manual_desc),
            getString(R.string.hotspot_mode_p2p_desc),
            getString(R.string.existing_wifi_description)
        )
        val wide = resources.configuration.screenWidthDp >= 850
        val choices = if (wide) row().apply { gravity = Gravity.TOP } else column()
        parent.addView(choices)
        modes.forEachIndexed { index, candidate ->
            val option = column()
            choices.addView(option, if (wide) LinearLayout.LayoutParams(0, -2, 1f).apply {
                if (index > 0) marginStart = dp(16)
            } else LinearLayout.LayoutParams(-1, -2))
            option.addView(button("${if (mode == candidate) "✓  " else ""}${titles[index]}", mode == candidate) {
                if (candidate == WirelessHotspotMode.MANUAL) {
                    // Saved details (typed or read with root) need no second entry: use them at once.
                    if (hotspotError(storedSsid(), storedPassword()) == null) {
                        pendingCarHotspotSetup = false
                        applyWirelessLink(candidate)
                    } else {
                        pendingCarHotspotSetup = true
                        render()
                    }
                } else if (candidate == WirelessHotspotMode.EXISTING_WIFI) {
                    askHotspotCredentials(existingWifi = true) { ssid, password, _, interfaceName ->
                        AirPlayPersistence.saveExistingWifiCredentials(this, ssid, password)
                        AirPlayPersistence.saveExistingWifiInterface(this, interfaceName)
                        pendingCarHotspotSetup = false
                        applyWirelessLink(candidate)
                    }
                } else {
                    pendingCarHotspotSetup = false
                    applyWirelessLink(candidate)
                }
            }, matchButton(12, 60))
            option.addView(label(descriptions[index], 15, MUTED).apply { setPadding(0, dp(6), 0, dp(12)) })
        }
        if (mode == WirelessHotspotMode.MANUAL) {
            parent.addView(label(getString(R.string.hotspot_setup), 22, TEXT, true))
            // Before anything is saved there is no hotspot to edit and no name to show after the dot.
            val detailsMissing = carHotspotDetailsMissing()
            val canRead = com.shilapi.xcertplay.network.CarHotspotRootRead.supported()
            // Details read from the car need no copying: one line instead of the steps.
            val readFromCar = canRead && !detailsMissing && CarHotspotRootSync.readFromCar
            if (!readFromCar) parent.addView(label(getString(R.string.car_hotspot_not_the_iphone), 16, TEXT).apply {
                setPadding(0, dp(8), 0, 0)
            })
            parent.addView(label(
                if (readFromCar) getString(R.string.settings_hotspot_read_from_car, storedSsid())
                else getString(if (canRead) R.string.settings_hotspot_steps_root else R.string.s_1_open_car_hotspot_settings_turn_the_hotspot_on_and_sele),
                16, if (readFromCar) READY else MUTED,
            ).apply { setPadding(0, dp(8), 0, dp(12)) })
            parent.addView(button(getString(R.string.open_car_hotspot_settings), false) { openCarWifiSettings() }, matchButton(0, 60))
            if (canRead) {
                parent.addView(button(getString(if (hotspotCarReading) R.string.settings_hotspot_reading
                    else R.string.settings_hotspot_read_from_car_button), detailsMissing && !hotspotCarReading) {
                    if (!hotspotCarReading) readHotspotFromCar()
                }.apply { isEnabled = !hotspotCarReading }, matchButton(12, 60))
            }
            parent.addView(button(when {
                !detailsMissing -> "${getString(R.string.edit_saved_hotspot_prefix)}${storedSsid()}"
                canRead -> getString(R.string.settings_hotspot_enter_manually)
                else -> getString(R.string.save_hotspot_details_and_use_this_mode)
            }, false) {
                askHotspotCredentials { ssid, password, security, interfaceName ->
                    saveHotspotCredentials(ssid, password, security, interfaceName)
                    pendingCarHotspotSetup = false
                    applyWirelessLink(WirelessHotspotMode.MANUAL)
                }
            }, matchButton(12, 60))
            parent.addView(label(if (detailsMissing) getString(R.string.finish_setup_save_your_hotspot_details_to_use_this_mode) else if (carHotspotOff()) getString(R.string.hotspot_details_off) else getString(R.string.hotspot_details_saved), 15, if (carHotspotOff()) WARNING else MUTED).apply { setPadding(0, dp(12), 0, 0) })
            hotspotCarReadFailure?.let { failure ->
                parent.addView(label(getString(when (failure) {
                    CarHotspotRootSync.Failure.NO_ADB -> R.string.settings_hotspot_read_no_adb
                    CarHotspotRootSync.Failure.NO_ROOT -> R.string.settings_hotspot_read_no_root
                    CarHotspotRootSync.Failure.NO_HOTSPOT -> R.string.settings_hotspot_read_no_hotspot
                    CarHotspotRootSync.Failure.OTHER -> R.string.settings_hotspot_read_failed
                }), 15, WARNING).apply { setPadding(0, dp(SETTINGS_NOTE_GAP_DP), 0, 0) })
            }
            // ECARX keeps the car's Wi-Fi client on beside its hotspot, so the same pause applies there (#755).
            if (EcarxWheelSpeed.present()) {
                toggle(parent, getString(R.string.settings_wifi_direct_scan_pause),
                    getString(R.string.settings_car_hotspot_scan_pause_short),
                    AirPlayPersistence.loadWifiDirectScanPause(this),
                    details = getString(R.string.settings_car_hotspot_scan_pause_description)) {
                    AirPlayPersistence.saveWifiDirectScanPause(this, it)
                    markReconnectNeeded()
                }
            }
        } else if (mode == WirelessHotspotMode.EXISTING_WIFI) {
            parent.addView(label(getString(R.string.existing_wifi_instructions), 16, MUTED))
            parent.addView(button(getString(R.string.open_car_wi_fi_settings), false) { openCarClientWifiSettings() }, matchButton(12, 60))
            parent.addView(button(getString(R.string.existing_wifi_details), false) {
                askHotspotCredentials(existingWifi = true) { ssid, password, _, interfaceName ->
                    AirPlayPersistence.saveExistingWifiCredentials(this, ssid, password)
                    AirPlayPersistence.saveExistingWifiInterface(this, interfaceName)
                    toast(getString(R.string.saved_for_your_next_connection))
                }
            }, matchButton(12, 60))
        } else {
            parent.addView(label(getString(R.string.turn_the_car_s_wi_fi_switch_on_allow_location_nearby_devic), 16, MUTED))
            wifiDirectChannelControl(parent)
            // #755: the pause also stops the car joining a known network, such as the phone's hotspot, by itself.
            toggle(parent, getString(R.string.settings_wifi_direct_scan_pause),
                getString(R.string.settings_wifi_direct_scan_pause_short),
                AirPlayPersistence.loadWifiDirectScanPause(this),
                details = getString(R.string.settings_wifi_direct_scan_pause_description)) {
                AirPlayPersistence.saveWifiDirectScanPause(this, it)
                markReconnectNeeded()
            }
            parent.addView(button(getString(R.string.open_car_wi_fi_settings), false) { openCarClientWifiSettings() }, matchButton(12, 60))
        }
    }

    private fun wifiDirectChannelLabel(channel: Int): String = if (channel == WifiP2pChannels.AUTO) {
        getString(R.string.auto)
    } else if (channel == WifiP2pChannels.AUTO_5_GHZ || channel == WifiP2pChannels.AUTO_2_4_GHZ) {
        getString(R.string.settings_wifi_direct_auto_band,
            getString(if (channel == WifiP2pChannels.AUTO_5_GHZ) R.string.s_5_ghz else R.string.s_2_4_ghz))
    } else {
        getString(R.string.wifi_direct_channel_choice, channel,
            getString(if (channel < 36) R.string.s_2_4_ghz else R.string.s_5_ghz))
    }

    private fun wifiDirectChannelControl(parent: LinearLayout) {
        val summary: (Int) -> String = {
            getString(R.string.wifi_direct_channel_summary, wifiDirectChannelLabel(it))
        }
        val control = button(summary(AirPlayPersistence.loadWifiP2pPreferredChannel(this)), false) {}
        control.setOnClickListener {
            val choices = listOf(WifiP2pChannels.AUTO) + WifiP2pChannels.bandChoices + WifiP2pChannels.channels
            val current = AirPlayPersistence.loadWifiP2pPreferredChannel(this)
            var selection = current
            appDialogBuilder().setTitle(R.string.wifi_direct_channel_title)
                .setSingleChoiceItems(choices.map(::wifiDirectChannelLabel).toTypedArray(),
                    choices.indexOf(current)) { _, which -> selection = choices[which] }
                .setPositiveButton(R.string.save) { _, _ ->
                    if (selection != current) {
                        AirPlayPersistence.saveWifiP2pPreferredChannel(this, selection)
                        control.text = summary(selection)
                        toast(getString(R.string.saved_for_your_next_connection))
                    }
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }
        parent.addView(control, matchButton(12, 60))
        parent.addView(detailedNote(getString(R.string.settings_wifi_direct_channel_short),
            getString(R.string.wifi_direct_channel_description), 15).apply {
            setPadding(0, dp(6), 0, dp(6))
        })
        parent.addView(detailedNote(getString(R.string.settings_wifi_direct_band_short),
            getString(R.string.settings_wifi_direct_band_note), 15).apply {
            setPadding(0, 0, 0, dp(12))
        })
    }

    private fun mediaChannelControl(parent: LinearLayout) {
        val summary: (Int) -> String = {
            getString(R.string.contrib_audio_home_choice_summary, getString(R.string.contrib_audio_home_media_channel_label), channelLabel(it))
        }
        val control = button(summary(AirPlayPersistence.loadMediaAudioChannel(this)), false) {}
        control.setOnClickListener {
            val current = AirPlayPersistence.loadMediaAudioChannel(this)
            showChannelDialog(
                title = getString(R.string.contrib_audio_home_media_channel_label),
                current = current,
                navigation = false,
                onApply = { value -> applyMediaChannel(value, current, control, summary) },
            )
        }
        parent.addView(control, matchButton(12, 60))
    }

    private fun navigationChannelControl(parent: LinearLayout) {
        val summary: (Int) -> String = {
            getString(R.string.contrib_audio_home_choice_summary, getString(R.string.contrib_audio_home_nav_channel_label), channelLabel(it))
        }
        val control = button(summary(AirPlayPersistence.loadNavigationAudioChannel(this)), false) {}
        control.setOnClickListener {
            val current = AirPlayPersistence.loadNavigationAudioChannel(this)
            showChannelDialog(
                title = getString(R.string.contrib_audio_home_nav_channel_label),
                current = current,
                navigation = true,
                onApply = { value -> applyNavigationChannel(value, current, control, summary) },
            )
        }
        parent.addView(control, matchButton(10, 60))
        parent.addView(detailedNote(getString(R.string.settings_nav_channel_short),
            getString(R.string.contrib_audio_home_nav_channel_note), 14).apply {
            setPadding(0, dp(8), 0, dp(18))
        })
    }

    private fun showChannelDialog(title: String, current: Int, navigation: Boolean, onApply: (Int) -> Unit) {
        val preview = AudioChannelPreview { channel ->
            toast(getString(R.string.contrib_audio_home_channel_preview_unavailable, channel))
        }
        val channels = AirPlayPersistence.AUDIO_CHANNELS
        val labels = channels.map(Int::toString).toTypedArray()
        var selection = current.coerceIn(channels.first, channels.last)
        appDialogBuilder().setTitle(title)
            .setSingleChoiceItems(labels, selection) { _, which ->
                selection = which
                preview.play(which, navigation)
            }
            .setPositiveButton(getString(R.string.save)) { _, _ ->
                onApply(selection)
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .setOnDismissListener { preview.close() }
            .show()
    }

    private fun applyMediaChannel(value: Int, previous: Int, control: Button, summary: (Int) -> String) {
        if (value == previous) return
        AirPlayPersistence.saveMediaAudioChannel(this, value)
        control.text = summary(value)
        markReconnectNeeded()
    }

    private fun applyNavigationChannel(value: Int, previous: Int, control: Button, summary: (Int) -> String) {
        if (value == previous) return
        AirPlayPersistence.saveNavigationAudioChannel(this, value)
        control.text = summary(value)
        markReconnectNeeded()
    }

    private fun channelLabel(value: Int): String = value.toString()

    private fun storedSsid() = AirPlayPersistence.loadManualHotspotSsid(this)
    private fun storedInterface() = AirPlayPersistence.loadManualHotspotInterface(this)
    private fun storedPassword() = AirPlayPersistence.loadManualHotspotPassphrase(this)
    private fun hotspotError(ssid: String, password: String) =
        com.shilapi.xcertplay.orchestration.ManualHotspotValidation.error(ssid, password)?.let { getString(it.messageResource()) }

    /** True until a usable car hotspot name and password are saved, as on a first run. */
    /** A "Read from the car" is running; its button waits. */
    private var hotspotCarReading = false

    /** Why the last "Read from the car" gave nothing; cleared by a read that worked. */
    private var hotspotCarReadFailure: CarHotspotRootSync.Failure? = null

    /** The driver's read of the car hotspot through root: may show the car's ADB prompt, so only on a tap. */
    private fun readHotspotFromCar() {
        hotspotCarReading = true
        render()
        val app = applicationContext
        Thread({
            val read = CarHotspotRootSync.readByDriver(app)
            runOnUiThread {
                hotspotCarReading = false
                hotspotCarReadFailure = read.failure
                // New details apply at the next connection, like details typed by hand.
                if (read.result == CarHotspotRootSync.Result.UPDATED) markReconnectNeeded()
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (read.failure == null) {
                    pendingCarHotspotSetup = false
                    applyWirelessLink(WirelessHotspotMode.MANUAL)
                } else render()
            }
        }, "diplay-hotspot-driver-read").start()
    }

    private fun carHotspotDetailsMissing() = pendingCarHotspotSetup || hotspotError(storedSsid(), storedPassword()) != null

    private fun saveHotspotCredentials(
        ssid: String,
        password: String,
        security: ManualHotspotSecurity,
        interfaceName: String,
    ) {
        // Typed details that differ are no longer the ones read from the car.
        if (ssid != storedSsid() || password != storedPassword()) CarHotspotRootSync.forgetRead()
        AirPlayPersistence.saveManualHotspotSsid(this, ssid)
        AirPlayPersistence.saveManualHotspotPassphrase(this, password)
        AirPlayPersistence.saveManualHotspotSecurity(this, security)
        AirPlayPersistence.saveManualHotspotInterface(this, interfaceName)
        markReconnectNeeded()
        val fromCar = importedCarHotspot == CarHotspotSavedCredentials(ssid, password, security)
        if (CarHotspotConfigWrite.supported() && CarHotspotSettings.configWrite(this) && !fromCar) {
            appDialogBuilder()
                .setTitle(getString(R.string.settings_car_hotspot_config_dialog_title))
                .setMessage(getString(R.string.settings_car_hotspot_config_dialog_save_message))
                .setPositiveButton(getString(R.string.settings_car_hotspot_config_dialog_confirm)) { _, _ -> writeCarHotspotConfigNow() }
                .setNegativeButton(getString(R.string.cancel), null)
                .setOnCancelListener { render() }
                .show()
        }
    }

    private fun askHotspotCredentials(
        existingWifi: Boolean = false,
        done: (String, String, ManualHotspotSecurity, String) -> Unit,
    ) {
        val dialogContext = appDialogContext()
        val fields = column().apply { setPadding(dp(24), dp(12), dp(24), dp(12)) }
        fields.addView(label(getString(if (existingWifi) R.string.existing_wifi_instructions else R.string.copy_these_from_the_car_s_hotspot_settings_use_5_ghz_if_av), 16, MUTED))
        val ssid = EditText(dialogContext).apply {
            hint = getString(if (existingWifi) R.string.existing_wifi_ssid else R.string.hotspot_name)
            setText(if (existingWifi) AirPlayPersistence.loadExistingWifiSsid(this@DiPlayActivity) else storedSsid())
            setSingleLine()
        }
        val password = EditText(dialogContext).apply {
            hint = getString(if (existingWifi) R.string.existing_wifi_password else R.string.hotspot_password)
            setText(if (existingWifi) AirPlayPersistence.loadExistingWifiPassphrase(this@DiPlayActivity) else storedPassword())
            setSingleLine()
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        ssid.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_NEXT or android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
        password.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE or android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
        fun hideKeyboard() {
            val token = password.windowToken ?: ssid.windowToken
            (this.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
                .hideSoftInputFromWindow(token, 0)
            ssid.clearFocus(); password.clearFocus()
        }
        ssid.setOnEditorActionListener { _, action, _ ->
            if (action == android.view.inputmethod.EditorInfo.IME_ACTION_NEXT) { password.requestFocus(); true } else false
        }
        password.setOnEditorActionListener { _, action, _ ->
            if (action == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) { hideKeyboard(); true } else false
        }
        val nameWarning = label(getString(R.string.settings_hotspot_name_non_english), 14, WARNING)
        fun updateNameWarning() {
            nameWarning.visibility = if (!existingWifi &&
                com.shilapi.xcertplay.orchestration.ManualHotspotValidation.nameMayNotReachIphone(ssid.text.toString())
            ) View.VISIBLE else View.GONE
        }
        updateNameWarning()
        ssid.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) = updateNameWarning()
        })
        fields.addView(ssid); fields.addView(nameWarning); fields.addView(password)
        // Some head units keep the station LAN or their hotspot on an interface Android never
        // reports as Wi-Fi, for example the eth0.3 VLAN on a QUALCOMM CS11 unit or a USB NIC on
        // eth1 (#573 family). The override is optional: an empty value keeps the automatic choice.
        val interfaceHint = if (existingWifi) R.string.settings_existing_wifi_interface else R.string.settings_hotspot_interface
        val interfaceDescription = if (existingWifi) {
            R.string.settings_existing_wifi_interface_description
        } else {
            R.string.settings_hotspot_interface_description
        }
        val hotspotInterface = EditText(dialogContext).apply {
            hint = getString(interfaceHint)
            setText(if (existingWifi) {
                AirPlayPersistence.loadExistingWifiInterface(this@DiPlayActivity)
            } else {
                storedInterface()
            })
            setSingleLine()
            inputType = android.text.InputType.TYPE_CLASS_TEXT
        }
        fields.addView(hotspotInterface)
        fields.addView(label(getString(interfaceDescription), 14, MUTED))
        fields.addView(CheckBox(dialogContext).apply {
            text = getString(R.string.show_password)
            setOnCheckedChangeListener { _, checked ->
                password.transformationMethod = if (checked) null else android.text.method.PasswordTransformationMethod.getInstance()
                password.setSelection(password.text.length)
            }
        })
        val securityModes = listOf(ManualHotspotSecurity.WPA2, ManualHotspotSecurity.WPA3_TRANSITION, ManualHotspotSecurity.WPA3)
        val securityTitles = listOf(getString(R.string.wpa2), getString(R.string.wpa3_transition), getString(R.string.wpa3))
        var protectedSecurity = AirPlayPersistence.loadManualHotspotSecurity(this)
            .takeIf { it in securityModes } ?: ManualHotspotSecurity.WPA2
        if (!existingWifi) {
            lateinit var securityControl: Button
            fun updateSecurityControl() {
                val hasPassword = password.text.isNotEmpty()
                val title = if (hasPassword) securityTitles[securityModes.indexOf(protectedSecurity)] else getString(R.string.open)
                securityControl.text = "${getString(R.string.security)} · $title"
                securityControl.isEnabled = hasPassword
            }
            securityControl = button("", false) {
                var pendingSecurity = protectedSecurity
                appDialogBuilder().setTitle(getString(R.string.security))
                    .setSingleChoiceItems(securityTitles.toTypedArray(), securityModes.indexOf(protectedSecurity)) { _, index ->
                        pendingSecurity = securityModes[index]
                    }
                    .setPositiveButton(getString(R.string.save)) { _, _ ->
                        protectedSecurity = pendingSecurity
                        updateSecurityControl()
                    }.setNegativeButton(getString(R.string.cancel), null).show()
            }
            updateSecurityControl()
            password.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: android.text.Editable?) = updateSecurityControl()
            })
            fields.addView(securityControl, matchButton(12, 60))
            fields.addView(label(getString(R.string.saved_for_your_next_connection), 15, MUTED))
        }
        val error = label("", 14, WARNING)
        error.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        fields.addView(error)
        val dialog = appDialogBuilder().setTitle(getString(if (existingWifi) R.string.existing_wifi_details else R.string.car_hotspot_details))
            .setView(ScrollView(dialogContext).apply { addView(fields) })
            .setPositiveButton(getString(R.string.save_details), null).setNegativeButton(getString(R.string.cancel)) { _, _ -> hideKeyboard() }
            .setNeutralButton(getString(R.string.hide_keyboard), null).create()
        dialog.setOnShowListener {
            dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener { hideKeyboard() }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = if (existingWifi) ssid.text.toString() else ssid.text.toString().trim()
                val secret = password.text.toString()
                val problem = hotspotError(name, secret)
                if (problem != null) error.text = problem
                else {
                    val security = if (secret.isEmpty()) ManualHotspotSecurity.OPEN else protectedSecurity
                    val interfaceName = hotspotInterface?.text?.toString()?.trim().orEmpty()
                    hideKeyboard(); dialog.dismiss(); done(name, secret, security, interfaceName)
                }
            }
        }
        dialog.show()
    }

    // "Left 20 %", "Centre · default", "Down 10 %": a signed step reads as a direction and a distance.
    private fun markerStepLabel(step: Int, negative: String, positive: String): String = when {
        step == 0 -> getString(R.string.marker_centre_default)
        step < 0 -> "$negative ${-step * CarPlayClusterDisplay.MARKER_STEP_PERCENT} %"
        else -> "$positive ${step * CarPlayClusterDisplay.MARKER_STEP_PERCENT} %"
    }

    /** A 1%-step slider row for overlay placement; every step saves, so the card moves live. */
    private fun overlaySliderRow(title: String, values: List<Int>, current: Int, describe: (Int) -> String): OverlaySliderRow =
        OverlaySliderRow(this, title, values, current, describe)

    private inner class OverlaySliderRow(
        context: android.content.Context,
        title: String,
        private val steps: List<Int>,
        current: Int,
        private val describe: (Int) -> String,
    ) : LinearLayout(context) {
        var onSave: (Int) -> Unit = {}
        /** Fired once when the finger leaves the slider, and after every step of a key, for saves that need a reconnect. */
        var onCommit: () -> Unit = {}
        private var touched = false
        val slider: SeekBar
        private val valueView: TextView

        /** [value] as it is, the thumb at the nearest step. */
        fun show(value: Int) {
            slider.progress = steps.indexOf(nearestStep(steps, value))
            valueView.text = describe(value)
        }

        init {
            searchIndexSink?.add(title)
            orientation = VERTICAL
            valueView = label(describe(current), 16, ACCENT, true)
            val head = row().apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(12), 0, 0) }
            head.addView(label(title, 16, TEXT, true), LinearLayout.LayoutParams(0, -2, 1f))
            head.addView(valueView)
            addView(head)
            slider = SeekBar(context).apply {
                max = steps.lastIndex
                progress = steps.indexOf(current).coerceIn(steps.indices)
                // ProgressBar.setMinHeight needs API 29; the view minimum keeps the touch target before that.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) minHeight = dp(44) else minimumHeight = dp(44)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                        val value = steps[progress.coerceIn(steps.indices)]
                        valueView.text = describe(value)
                        if (!fromUser) return
                        onSave(value)
                        if (!touched) onCommit()
                    }
                    override fun onStartTrackingTouch(seekBar: SeekBar?) { touched = true }
                    override fun onStopTrackingTouch(seekBar: SeekBar?) {
                        touched = false
                        onCommit()
                    }
                })
            }
            addView(slider, LinearLayout.LayoutParams(-1, dp(44)))
        }
    }

    private fun overlayOffsetLabel(percent: Int, negative: String, positive: String, centre: Int): String {
        val delta = percent - centre
        return when {
            delta == 0 -> getString(R.string.marker_centre_default)
            delta < 0 -> "$negative ${-delta} %"
            else -> "$positive $delta %"
        }
    }

    private fun promptEnableUsbAutoConfirm() {
        if (UsbPermissionSetup.Permission.ACCESSIBILITY.granted(this)) {
            toast(getString(R.string.usb_auto_confirm_status_on))
            return
        }
        appDialogBuilder()
            .setTitle(getString(R.string.usb_auto_confirm_title))
            .setMessage(getString(R.string.usb_auto_confirm_dialog_msg))
            .setPositiveButton(getString(R.string.btn_auto_apply_permissions)) { _, _ ->
                autoApplyPermissions()
            }
            .setNeutralButton(getString(R.string.btn_open_accessibility_setting)) { _, _ ->
                if (!UsbAutoConfirmService.openSettings(this)) {
                    toast(getString(R.string.wheel_keys_no_settings))
                }
            }
            .setNegativeButton(getString(R.string.cancel)) { _, _ ->
                render()
            }
            .setOnCancelListener {
                render()
            }
            .show()
    }

    private fun cancelUsbPermissionSetup() {
        val operation = usbPermissionOperation
        usbPermissionOperation = null
        operation?.cancel()
        val dialog = usbPermissionDialog
        usbPermissionDialog = null
        dialog?.dismiss()
    }

    private fun autoApplyPermissions() {
        if (usbPermissionOperation != null || isFinishing || isDestroyed) return
        val operation = usbPermissionOperationFactory(applicationContext)
        usbPermissionOperation = operation
        val progress = appDialogBuilder()
            .setTitle(R.string.auto_grant_title)
            .setMessage(R.string.auto_grant_msg)
            .setNegativeButton(R.string.cancel) { _, _ -> cancelUsbPermissionSetup() }
            .create()
        usbPermissionDialog = progress
        progress.setOnCancelListener { cancelUsbPermissionSetup() }
        progress.setOnDismissListener {
            if (usbPermissionDialog === progress) cancelUsbPermissionSetup()
        }
        progress.show()
        Thread({
            val result = operation.run()
            handler.post {
                if (usbPermissionOperation !== operation || operation.isCancelled || isFinishing || isDestroyed) {
                    return@post
                }
                usbPermissionOperation = null
                usbPermissionDialog = null
                progress.dismiss()
                render()
                if (result.complete) {
                    appDialogBuilder()
                        .setTitle(R.string.auto_grant_success_title)
                        .setMessage(R.string.auto_grant_success_msg)
                        .setPositiveButton(R.string.close, null)
                        .show()
                } else {
                    val reason = when (result.access) {
                        LocalAdb.Access.NOT_APPROVED -> getString(R.string.auto_grant_confirm_msg)
                        LocalAdb.Access.UNSUPPORTED -> getString(R.string.adb_pairing_only)
                        else -> getString(R.string.auto_grant_incomplete)
                    }
                    showManualPermissionDialog(reason)
                }
            }
        }, "diplay-auto-permission").start()
    }

    private fun showManualPermissionDialog(reason: String) {
        val body = column().apply { setPadding(dp(20), dp(10), dp(20), dp(10)) }
        body.addView(label(reason, 15, MUTED).apply { setPadding(0, 0, 0, dp(12)) })

        val autoConfirmOn = UsbPermissionSetup.Permission.ACCESSIBILITY.granted(this)
        body.addView(button(if (autoConfirmOn) getString(R.string.usb_auto_confirm_status_on) else getString(R.string.btn_open_accessibility_setting), false) {
            if (!UsbAutoConfirmService.openSettings(this)) toast(getString(R.string.wheel_keys_no_settings))
        }, matchButton(0, 56))

        val overlayOn = CenterMapOverlay.permitted(this)
        body.addView(button(if (overlayOn) getString(R.string.center_map_overlay_allowed) else getString(R.string.btn_open_overlay_setting), false) {
            openOverlayPermission()
        }, matchButton(10, 56))

        UsbPermissionSetup.snapshot(this).forEach { (permission, granted) ->
            val title = getString(when (permission) {
                UsbPermissionSetup.Permission.ACCESSIBILITY -> R.string.usb_auto_confirm_title
                UsbPermissionSetup.Permission.USAGE -> R.string.center_map_auto_hide
                UsbPermissionSetup.Permission.OVERLAY -> R.string.btn_open_overlay_setting
            })
            body.addView(label("$title: ${getString(if (granted) R.string.permission_enabled_ready else R.string.permission_not_enabled)}", 14, if (granted) MUTED else WARNING))
        }
        val adbCmd = UsbPermissionSetup.manualCommand(packageName)
        body.addView(label(getString(R.string.manual_grant_cmd_hint), 14, MUTED).apply { setPadding(0, dp(12), 0, dp(6)) })
        body.addView(label(adbCmd, 13, TEXT).apply {
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setBackgroundColor(BUTTON)
        })
        body.addView(button(getString(R.string.copy_command), false) {
            getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(
                android.content.ClipData.newPlainText("DiPlay ADB Command", adbCmd)
            )
            toast(getString(R.string.copied_to_the_car_clipboard_run_the_command_on_your_comput))
        }, matchButton(8, 50))

        appDialogBuilder()
            .setTitle(getString(R.string.permissions_and_connection_help))
            .setView(ScrollView(appDialogContext()).apply { addView(body) })
            .setPositiveButton(getString(R.string.close)) { _, _ -> render() }
            .show()
    }

    /** Optional guidance-volume routing through the existing wheel service. */
    private fun navigationWheelControls(card: LinearLayout) {
        experimentToggle(card, ExperimentKeys.NAVIGATION_WHEEL_VOLUME, getString(R.string.settings_navigation_wheel_volume_short),
            NavigationWheelSettings.enabled(this),
            details = getString(R.string.settings_navigation_wheel_volume_description)) {
            NavigationWheelSettings.setEnabled(this, it)
            render()
        }
        if (!NavigationWheelSettings.enabled(this) || WheelKeyService.connected()) return
        card.addView(label(getString(R.string.settings_navigation_wheel_service_required), 14, WARNING))
        card.addView(button(getString(R.string.wheel_keys_open_settings), false) {
            if (!UsbAutoConfirmService.openSettings(this)) toast(getString(R.string.wheel_keys_no_settings))
        }, matchButton(10, 56))
        card.addView(button(getString(R.string.wheel_keys_enable_adb), false) {
            Thread({
                val access = WheelKeyService.enableOverAdb(this)
                runOnUiThread {
                    if (access != com.shilapi.xcertplay.adb.LocalAdb.Access.READY) {
                        toast(getString(R.string.wheel_keys_adb_failed, access.name))
                    }
                    render()
                }
            }, "diplay-navigation-wheel-enable").start()
        }, matchButton(10, 56))
    }

    /** Steering-wheel keys for the dashboard map zoom and the CarPlay joystick: the switches, the key service and the keys. */
    // One place for the key service setup, above every feature that needs it.
    private fun wheelKeysSettings(card: LinearLayout) {
        val zoomAvailable = wheelMapZoomAvailable()
        val vehicleKeysOn = WheelZoomSettings.joystick(this) ||
            (zoomAvailable && WheelZoomSettings.enabled(this))
        if (WheelZoomSettings.siriKey(this) || WheelZoomSettings.mediaPlayPause(this) || vehicleKeysOn) {
            wheelKeyServiceControls(card)
        }
        siriKeyControls(card)
        toggle(card, getString(R.string.wheel_media_play_pause),
            getString(R.string.settings_wheel_media_play_pause_short),
            WheelZoomSettings.mediaPlayPause(this), details = getString(R.string.wheel_media_play_pause_description)) {
            WheelZoomSettings.setMediaPlayPause(this, it)
            render()
        }
        if (WheelZoomSettings.mediaPlayPause(this)) {
            wheelKeyAssignButton(card, WheelZoomSettings.Role.MEDIA_PLAY_PAUSE,
                getString(R.string.wheel_key_role_media_play_pause))
        }
        // The map zoom and the joystick were made for BYD's wheel keys: they show where the zoom works,
        // and a joystick switched on earlier stays reachable.
        if (zoomAvailable || WheelZoomSettings.joystick(this)) wheelKeyControls(card)
    }

    // Map zoom only works where the dashboard map card used to show these controls.
    private fun wheelMapZoomAvailable(): Boolean {
        if (!AirPlayPersistence.loadClusterMapEnabled(this)) return false
        // The wheel map zoom is driven by BYD media/custom keys; the Geely cluster has no such source yet.
        if (GeelyClusterDisplay.supported()) return false
        return ClusterMapPresentation.findDisplay(this) != null
    }

    private fun wheelKeyControls(card: LinearLayout) {
        val zoomAvailable = wheelMapZoomAvailable()
        if (zoomAvailable) {
            toggle(card, getString(R.string.wheel_map_zoom), getString(R.string.settings_wheel_map_zoom_short),
                WheelZoomSettings.enabled(this), details = getString(R.string.wheel_map_zoom_description)) {
                WheelZoomSettings.setEnabled(this, it)
                render()
            }
        }
        toggle(card, getString(R.string.wheel_joystick), getString(R.string.settings_wheel_joystick_short),
            WheelZoomSettings.joystick(this), details = getString(R.string.wheel_joystick_description)) {
            WheelZoomSettings.setJoystick(this, it)
            render()
        }
        val zoom = zoomAvailable && WheelZoomSettings.enabled(this)
        val joystick = WheelZoomSettings.joystick(this)
        if (!zoom && !joystick) return
        if (zoom) {
            val behaviours = WheelZoomSettings.Behaviour.entries
            choice(card, getString(R.string.wheel_zoom_behaviour),
                listOf(getString(R.string.wheel_zoom_behaviour_toggle), getString(R.string.wheel_zoom_behaviour_timed)),
                behaviours.indexOf(WheelZoomSettings.behaviour(this)), nextConnection = false) {
                WheelZoomSettings.setBehaviour(this, behaviours[it])
            }
        }
        if (joystick) {
            toggle(card, getString(R.string.wheel_joystick_auto_off), getString(R.string.wheel_joystick_auto_off_description),
                WheelZoomSettings.joystickAutoOff(this)) { WheelZoomSettings.setJoystickAutoOff(this, it) }
        }
        for (role in WheelZoomSettings.Role.entries) {
            // A key can serve both: the mode key goes back in the joystick, the zoom keys move it.
            val zoomName = when (role) {
                WheelZoomSettings.Role.MODE -> R.string.wheel_key_role_mode
                WheelZoomSettings.Role.ZOOM_IN -> R.string.wheel_key_role_zoom_in
                WheelZoomSettings.Role.ZOOM_OUT -> R.string.wheel_key_role_zoom_out
                else -> null
            }.takeIf { zoom }
            val joystickName = when (role) {
                WheelZoomSettings.Role.MODE -> R.string.wheel_key_role_back
                WheelZoomSettings.Role.ZOOM_IN, WheelZoomSettings.Role.PREVIOUS -> R.string.wheel_key_role_previous
                WheelZoomSettings.Role.ZOOM_OUT, WheelZoomSettings.Role.NEXT -> R.string.wheel_key_role_next
                WheelZoomSettings.Role.JOYSTICK -> R.string.wheel_key_role_joystick
                WheelZoomSettings.Role.SELECT -> R.string.wheel_key_role_select
                WheelZoomSettings.Role.SIRI -> null
                WheelZoomSettings.Role.MEDIA_PLAY_PAUSE -> null
            }.takeIf { joystick }
            val names = listOfNotNull(zoomName, joystickName)
            if (names.isEmpty()) continue
            wheelKeyAssignButton(card, role, names.joinToString(" · ") { getString(it) })
        }
    }

    /** A wheel key that opens Siri on any car whose key reaches the key service. */
    private fun siriKeyControls(card: LinearLayout) {
        toggle(card, getString(R.string.wheel_siri_key), getString(R.string.settings_wheel_siri_key_short),
            WheelZoomSettings.siriKey(this), details = getString(R.string.wheel_siri_key_description)) {
            WheelZoomSettings.setSiriKey(this, it)
            render()
        }
        if (!WheelZoomSettings.siriKey(this)) return
        toggle(card, getString(R.string.wheel_siri_double_press),
            getString(R.string.settings_wheel_siri_double_press_short),
            WheelZoomSettings.siriDoublePress(this), details = getString(R.string.wheel_siri_double_press_description)) {
            WheelZoomSettings.setSiriDoublePress(this, it)
            render()
        }
        if (WheelZoomSettings.siriDoublePress(this)) {
            val intervals = WheelZoomSettings.SIRI_DOUBLE_PRESS_INTERVALS
            choice(card, getString(R.string.wheel_siri_double_press_interval),
                intervals.map { getString(R.string.fps_counter_millis, it) },
                intervals.indexOf(WheelZoomSettings.siriDoublePressIntervalMillis(this)), nextConnection = false) {
                WheelZoomSettings.setSiriDoublePressIntervalMillis(this, intervals[it])
            }
            val delays = WheelZoomSettings.SIRI_TRIGGER_DELAYS
            choice(card, getString(R.string.wheel_siri_trigger_delay),
                delays.map { getString(R.string.fps_counter_millis, it) },
                delays.indexOf(WheelZoomSettings.siriTriggerDelayMillis(this)), nextConnection = false) {
                WheelZoomSettings.setSiriTriggerDelayMillis(this, delays[it])
            }
        }
        wheelKeyAssignButton(card, WheelZoomSettings.Role.SIRI, getString(R.string.wheel_key_role_siri))
    }

    private fun wheelKeyServiceControls(card: LinearLayout) {
        val connected = WheelKeyService.connected()
        card.addView(label(getString(when {
            connected -> R.string.wheel_keys_service_on
            WheelKeyService.enabledInSettings(this) -> R.string.wheel_keys_service_starting
            else -> R.string.wheel_keys_service_off
        }), 14, if (connected) MUTED else WARNING))
        if (!connected) {
            card.addView(actionButton(getString(R.string.wheel_keys_enable_adb), false) {
                Thread({
                    val access = WheelKeyService.enableOverAdb(this)
                    runOnUiThread {
                        if (access != com.shilapi.xcertplay.adb.LocalAdb.Access.READY) {
                            toast(getString(R.string.wheel_keys_adb_failed, access.name))
                        }
                        render()
                    }
                }, "diplay-wheel-keys-enable").start()
            }, matchButton(10, 56))
            card.addView(button(getString(R.string.wheel_keys_open_settings), false) {
                if (!UsbAutoConfirmService.openSettings(this)) toast(getString(R.string.wheel_keys_no_settings))
            }, matchButton(10, 56))
        }
    }

    private fun wheelKeyAssignButton(card: LinearLayout, role: WheelZoomSettings.Role, name: String) {
        fun current(key: WheelKey? = WheelZoomSettings.key(this, role)) =
            getString(R.string.wheel_key_assign, name, key?.toString() ?: getString(R.string.wheel_key_none))
        lateinit var assign: android.widget.Button
        assign = button(current(), false) {
            // The first answer ends both listeners, so a later key cannot assign again or toast twice.
            var listening = true
            fun answer(show: () -> Unit) = runOnUiThread {
                if (!listening) return@runOnUiThread
                listening = false
                cancelKeyLearning()
                show()
                applyPendingAppearanceRender()
            }
            val cancelled = { answer { assign.text = current() } }
            val refused = { taken: WheelZoomSettings.Role ->
                answer {
                    assign.text = current()
                    toast(getString(R.string.wheel_key_in_use, getString(wheelKeyRoleName(taken))))
                }
            }
            val done = { key: WheelKey -> answer { assign.text = current(key) } }
            // Some cars send a key to this window but never to the service, so both listen. The window
            // goes first because arming it ends any earlier learning, the service's included.
            val inWindow = (role == WheelZoomSettings.Role.SIRI ||
                role == WheelZoomSettings.Role.MEDIA_PLAY_PAUSE) && learnInWindow(role, cancelled, refused, done)
            val started = WheelKeyService.learn(role, cancelled, refused) { _, key -> done(key) } || inWindow
            if (started) assign.text = getString(R.string.wheel_key_press, name)
            else toast(getString(R.string.wheel_keys_service_off))
        }
        card.addView(assign, matchButton(10, 56))
    }

    private fun wheelKeyRoleName(role: WheelZoomSettings.Role): Int = when (role) {
        WheelZoomSettings.Role.MODE -> R.string.wheel_key_role_mode
        WheelZoomSettings.Role.ZOOM_IN -> R.string.wheel_key_role_zoom_in
        WheelZoomSettings.Role.ZOOM_OUT -> R.string.wheel_key_role_zoom_out
        WheelZoomSettings.Role.JOYSTICK -> R.string.wheel_key_role_joystick
        WheelZoomSettings.Role.PREVIOUS -> R.string.wheel_key_role_previous
        WheelZoomSettings.Role.NEXT -> R.string.wheel_key_role_next
        WheelZoomSettings.Role.SELECT -> R.string.wheel_key_role_select
        WheelZoomSettings.Role.SIRI -> R.string.wheel_key_role_siri
        WheelZoomSettings.Role.MEDIA_PLAY_PAUSE -> R.string.wheel_key_role_media_play_pause
    }

    private class WindowKeyLearning(
        val role: WheelZoomSettings.Role,
        val cancelled: () -> Unit,
        val refused: (WheelZoomSettings.Role) -> Unit,
        val done: (WheelKey) -> Unit,
    )

    private fun learnInWindow(role: WheelZoomSettings.Role, cancelled: () -> Unit,
        refused: (WheelZoomSettings.Role) -> Unit, done: (WheelKey) -> Unit): Boolean {
        cancelKeyLearning()
        windowLearning = WindowKeyLearning(role, cancelled, refused, done)
        handler.postDelayed(endWindowLearning, WheelKeyService.LEARNING_TIMEOUT_MILLIS)
        return true
    }

    private fun cancelKeyLearning() {
        WheelKeyService.cancelLearning()
        handler.removeCallbacks(endWindowLearning)
        val cancelled = windowLearning?.cancelled
        windowLearning = null
        cancelled?.invoke()
        applyPendingAppearanceRender()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN && event.action != KeyEvent.ACTION_UP) return super.dispatchKeyEvent(event)
        val action = windowLearningPresses.filter(
            Triple(event.deviceId, event.keyCode, event.scanCode),
            event.action == KeyEvent.ACTION_DOWN, event.repeatCount == 0,
        ) {
            val learning = windowLearning
            if (learning == null || event.keyCode == KeyEvent.KEYCODE_BACK) return@filter WheelZoomKeys.Action.PASS
            if (learning.role == WheelZoomSettings.Role.MEDIA_PLAY_PAUSE &&
                CarPlayRemoteKeys.isProtectedNavigationKey(event.keyCode)) {
                toast(getString(R.string.wheel_media_navigation_reserved))
                return@filter WheelZoomKeys.Action.CONSUME
            }
            val enabled = when (learning.role) {
                WheelZoomSettings.Role.SIRI -> WheelZoomSettings.siriKey(this)
                WheelZoomSettings.Role.MEDIA_PLAY_PAUSE -> WheelZoomSettings.mediaPlayPause(this)
                else -> false
            }
            if (inCall(this) || !enabled) {
                cancelKeyLearning()
                return@filter WheelZoomKeys.Action.PASS
            }
            handler.removeCallbacks(endWindowLearning)
            windowLearning = null
            val key = WheelKey.of(event)
            val taken = WheelZoomSettings.conflict(this, learning.role, key)
            if (taken != null) {
                Log.i(WheelKeyService.TAG, "${learning.role} key $key refused: it is the $taken key (learnt in the settings window)")
                learning.refused(taken)
            } else {
                WheelZoomSettings.assign(this, learning.role, key)
                Log.i(WheelKeyService.TAG, "${learning.role} key is now $key (learnt in the settings window)")
                learning.done(key)
            }
            WheelZoomKeys.Action.CONSUME
        }
        return action != WheelZoomKeys.Action.PASS || super.dispatchKeyEvent(event)
    }

    private fun applyCallKeys(enabled: Boolean) {
        CarOutputSettings.setCarPlayCallControls(this, enabled)
        if (enabled && !WheelKeyService.connected()) {
            Thread({
                val access = WheelKeyService.enableOverAdb(this)
                if (access != com.shilapi.xcertplay.adb.LocalAdb.Access.READY) {
                    runOnUiThread { toast(getString(R.string.wheel_keys_adb_failed, access.name)) }
                }
            }, "diplay-call-keys-enable").start()
        }
    }

    /**
     * One choice since 1.6.4, so the ways can be tried one after the other: the music profile only (Geely, no
     * ADB, calls stay on the car), the whole Bluetooth over generic local ADB (svc bluetooth; calls in CarPlay
     * only), nothing touched and the car's pause undone, or the music profile off with a call's sound left to
     * CarPlay. Pairing never changes. A running session follows at once.
     */
    private fun carBluetoothControls(card: LinearLayout) {
        val modes = CarBluetoothMode.values().toList()
        val current = AirPlayPersistence.loadCarBluetoothMode(this)
        val title = getString(R.string.car_bluetooth_mode)
        // "Mode" alone finds nothing: the options are what a search names (pause, music).
        searchIndexSink?.add(title)
        modes.forEach { searchIndexSink?.add(getString(carBluetoothModeLabel(it))) }
        choice(card, title, modes.map { getString(carBluetoothModeLabel(it)) }, modes.indexOf(current),
            nextConnection = false, enabled = !adbSwitchChangePending) { index ->
            val was = AirPlayPersistence.loadCarBluetoothMode(this)
            val next = modes[index]
            SessionLogLines.append(applicationContext,
                "Setting car_bluetooth_mode: ${was.name.lowercase()} → ${next.name.lowercase()}")
            AirPlayPersistence.saveCarBluetoothMode(this, next)
            GeelyBluetoothMusic.settingChanged()
            // The pause asks for the ADB approval now, while the driver is in Settings, and pauses once DiPlay has
            // it. Without it the setting stays and the next connection tries again, as the bar says.
            if (next == CarBluetoothMode.SUSPEND) {
                requestAdbSwitchChange(emptyList(), refused = ::markReconnectNeeded) { bluetoothSuspendSettingChanged() }
            } else if (was == CarBluetoothMode.SUSPEND) {
                bluetoothSuspendSettingChanged()
            }
            render()
        }
        val (short, details) = when (current) {
            CarBluetoothMode.UNTOUCHED ->
                R.string.car_bluetooth_mode_untouched_short to R.string.car_bluetooth_mode_untouched_description
            CarBluetoothMode.MUSIC_OFF ->
                R.string.car_bluetooth_mode_music_off_short to R.string.car_bluetooth_mode_music_off_description
            CarBluetoothMode.SUSPEND ->
                R.string.settings_bt_suspend_during_carplay_short to R.string.bt_suspend_during_carplay_description
            CarBluetoothMode.UNDO_PAUSE ->
                R.string.car_bluetooth_mode_undo_pause_short to R.string.car_bluetooth_mode_undo_pause_description
            CarBluetoothMode.CALLS_IN_CARPLAY ->
                R.string.car_bluetooth_mode_calls_in_carplay_short to R.string.car_bluetooth_mode_calls_in_carplay_description
        }
        card.addView(detailedNote(getString(short), getString(details), 14))
        card.addView(space(12))
        if (current == CarBluetoothMode.SUSPEND) {
            val delays = listOf(5, 10, 15, 30)
            // Waited once, when the session starts or the pause is turned on; nothing to redo in a running one.
            choice(card, getString(R.string.bt_suspend_delay), delays.map { getString(R.string.bt_suspend_delay_option, it) },
                delays.indexOf(AirPlayPersistence.loadBtSuspendDelaySeconds(this)).coerceAtLeast(0), nextConnection = false) {
                AirPlayPersistence.saveBtSuspendDelaySeconds(this, delays[it])
            }
        }
    }

    private fun carBluetoothModeLabel(mode: CarBluetoothMode) = when (mode) {
        CarBluetoothMode.UNTOUCHED -> R.string.car_bluetooth_mode_untouched
        CarBluetoothMode.MUSIC_OFF -> R.string.car_bluetooth_mode_music_off
        CarBluetoothMode.SUSPEND -> R.string.car_bluetooth_mode_suspend
        CarBluetoothMode.UNDO_PAUSE -> R.string.car_bluetooth_mode_undo_pause
        CarBluetoothMode.CALLS_IN_CARPLAY -> R.string.car_bluetooth_mode_calls_in_carplay
    }

    private fun bluetoothSuspendSettingChanged() {
        CarPlayBackgroundSession.snapshot()?.controller?.bluetoothSuspendSettingChanged()
    }

    private fun adbOffText(): Int {
        // #1002: on DiLink UI7.0 the developer-options switch can stay on while nothing listens on 5555.
        val adbEnabled = Settings.Global.getInt(contentResolver, Settings.Global.ADB_ENABLED, 0) == 1
        return if (adbEnabled) R.string.adb_network_not_answering else R.string.adb_off
    }

    private fun hasPreciseLocation() =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /**
     * The HUD map on display 2 (1920×1080): its look, where it is and how large, on a picture of the windshield and with
     * sliders; and the place of the temperature and the range, which is all of it while the map does not go to the HUD.
     * Open windows there follow at once. The stream is sized from the full map's window at the connection, so a new size
     * of that one stretches the old picture until then and asks for a reconnect, only while it differs.
     */
    private fun openHudWindowEditor() {
        hudWindowDialog?.dismiss()
        val hasMap = AirPlayPersistence.loadClusterMapEnabled(this) && GeelyClusterMap.hudMode(this)
        val dialog = appDialog().apply { requestWindowFeature(Window.FEATURE_NO_TITLE) }
        val width = (resources.displayMetrics.widthPixels * 0.9f).toInt()
        val height = (resources.displayMetrics.heightPixels * 0.95f).toInt()
        lateinit var preview: HudPreview
        lateinit var hint: TextView
        var shot: HudShot? = null
        var scroll: ScrollView? = null
        lateinit var camera: GeelyHudCamera
        fun tell() {
            // The readout's words change with the picture: its map may have the old ones on it, and both would show.
            (shot?.scene?.lines ?: GeelyHudInfo.shownLines)?.let { if (it != preview.info) preview.info = it }
            val text = hudWindowHint(hasMap, when {
                !camera.tried -> R.string.settings_hud_window_taking
                shot != null -> R.string.settings_hud_window_shot
                camera.refused -> R.string.settings_hud_window_no_adb
                else -> R.string.settings_hud_window_drawing
            }, hudWindowLive(hasMap, info = preview.info.isNotEmpty()))
            if (hint.text.toString() != text) hint.text = text
        }
        camera = hudCamera(this) { taken ->
            shot = taken
            preview.shot = taken
            tell()
        }
        // Another look has its own window and sliders: the content is built again for it.
        fun fill() {
            val focused = (dialog.currentFocus as? Button)?.text?.toString()
            val scrolled = scroll?.scrollY ?: 0
            val content = hudWindowEditor(width, height, hasMap, refill = ::fill, moved = ::tell, done = dialog::dismiss)
            preview = descendants(content).filterIsInstance<HudPreview>().single().also { it.shot = shot }
            hint = content.findViewWithTag(HUD_EDITOR_HINT)
            tell()
            dialog.setContentView(content, ViewGroup.LayoutParams(-1, -1))
            // The button that was pressed stays under the finger, and a driver with a remote stays on it.
            scroll = descendants(content).filterIsInstance<ScrollView>().single()
                .also { it.doOnNextLayout { view -> view.scrollTo(0, scrolled) } }
            if (focused != null) descendants(content).firstOrNull { it is Button && it.text.toString() == focused }?.requestFocus()
        }
        fill()
        hudWindowDialog = dialog
        // The wheel's key or a route opens and closes the map meanwhile, and without pictures nothing else would tell.
        val watch = object : Runnable {
            override fun run() {
                tell()
                handler.postDelayed(this, GeelyHudCamera.REST_MILLIS)
            }
        }
        dialog.setOnDismissListener {
            handler.removeCallbacks(watch)
            camera.stop()
            if (hudWindowDialog === dialog) hudWindowDialog = null
            // The page shows the look and the size.
            if (!isFinishing && !isDestroyed) render()
        }
        dialog.show()
        // Without the map there are no sliders, and the window is as high as the glass and the buttons.
        dialog.window?.setLayout(width, if (hasMap) height else ViewGroup.LayoutParams.WRAP_CONTENT)
        camera.start()
        handler.postDelayed(watch, GeelyHudCamera.REST_MILLIS)
    }

    /** The words under the glass in the HUD window: what the finger does, what the [picture] is, whether the glass is [live]. */
    private fun hudWindowHint(map: Boolean, picture: Int, live: Int): String = listOfNotNull(
        if (map) R.string.settings_hud_window_drag else R.string.settings_hud_window_drag_info,
        R.string.settings_hud_window_light.takeIf { map && GeelyClusterMap.hudLook(this) != HudLook.FULL },
        picture, live).joinToString(" ", transform = ::getString)

    /** Whether the windshield shows what is moved in the HUD window: what is not there is drawn as an example. */
    private fun hudWindowLive(map: Boolean, info: Boolean): Int {
        val noMap = map && GeelyClusterMap.openHudRect() == null
        val noInfo = info && GeelyHudInfo.shownLines == null
        return when {
            noMap && noInfo -> R.string.settings_hud_window_nothing_there
            noMap -> R.string.settings_hud_window_no_map
            noInfo -> R.string.settings_hud_window_no_info
            else -> R.string.settings_hud_window_live
        }
    }

    /** The open window for another screen size or theme. */
    private fun refitHudWindowEditor() {
        if (hudWindowDialog?.isShowing == true) openHudWindowEditor()
    }

    /** [moved]: after every step of the map or the readout; [refill]: the content has to be built again. */
    private fun hudWindowEditor(width: Int, height: Int, hasMap: Boolean, refill: () -> Unit, moved: () -> Unit, done: () -> Unit): View {
        val look = GeelyClusterMap.hudLook(this)
        val rect = GeelyClusterMap.hudRect(this)
        val preview = HudPreview(this, look, GeelyHudInfo.rect(this), GeelyHudInfo.shownLines ?: hudInfoSample(),
            mconfig = GeelyHudBroadcasts.installed(this), hasMap = hasMap).apply {
                map = rect
                zoom = GeelyClusterMap.hudZoom(context)
                cut = GeelyClusterMap.hudCut(context)
                full = GeelyClusterMap.hudFullRect(context)
                car = GeelyClusterMap.hudStream(context).run { markerX to markerY }
                grid = GeelyClusterMap.hudGrid(context)
            }
        // The finger on the preview, a slider, and what the clamp made of either: all show the saved window.
        val follow = mutableListOf<(HudRect) -> Unit>({ preview.map = it })
        fun save(next: HudRect) {
            val saved = GeelyClusterMap.saveHudRect(this, next)
            GeelyClusterMap.applyHudRect()
            follow.forEach { it(saved) }
            moved()
        }
        preview.onDrag = ::save
        preview.onDrop = ::markMapReshaped
        preview.onInfoDrag = {
            GeelyHudInfo.saveRect(this, it)
            moved()
        }
        fun slider(column: LinearLayout, title: Int, values: List<Int>, resizes: Boolean, read: (HudRect) -> Int,
            update: (HudRect, Int) -> HudRect) =
            column.addView(overlaySliderRow(getString(title), values, nearestStep(values, read(rect))) {
                getString(R.string.settings_hud_window_pixels, it)
            }.also { row ->
                row.onSave = { value -> save(update(GeelyClusterMap.hudRect(this), value)) }
                if (resizes) row.onCommit = ::markMapReshaped
                // The upper edge of the glass and a place from before 1.15 can lie between the slider's steps.
                row.show(read(rect))
                follow += { row.show(read(it)) }
            })
        fun percent(column: LinearLayout, title: Int, values: List<Int>, current: Int, save: (Int) -> Unit) =
            column.addView(overlaySliderRow(getString(title), values, nearestStep(values, current)) {
                getString(R.string.settings_hud_look_percent, it)
            }.also { it.onSave = save })
        val place = column()
        val size = column()
        val picture = column()
        if (hasMap) {
            slider(place, R.string.settings_hud_window_x, HUD_POSITION_STEPS_X, resizes = false, { it.x }) { r, v -> r.copy(x = v) }
            slider(place, R.string.settings_hud_window_y, HUD_POSITION_STEPS_Y, resizes = false, { it.y }) { r, v -> r.copy(y = v) }
            slider(size, R.string.settings_hud_window_width, HUD_SIZE_STEPS, resizes = true, { it.width }) { r, v -> r.copy(width = v) }
            slider(size, R.string.settings_hud_window_height, HUD_HEIGHT_STEPS, resizes = true, { it.height }) { r, v -> r.copy(height = v) }
            if (look != HudLook.FULL) percent(picture, R.string.settings_hud_look_zoom, HUD_ZOOMS, GeelyClusterMap.hudZoom(this)) {
                GeelyClusterMap.saveHudZoom(this, it)
                preview.zoom = it
            }
            if (look == HudLook.ROUTE) percent(picture, R.string.settings_hud_look_cut, HUD_CUT_STEPS, GeelyClusterMap.hudCut(this)) {
                GeelyClusterMap.saveHudCut(this, it)
                preview.cut = it
            }
        }

        val wide = isExpandedSettingsLayout
        fun pick(title: Int, on: Boolean, click: () -> Unit) = button(getString(title), false, click).apply {
            isSelected = on
            if (on) fillShape(RAIL_SELECTED, RAIL_SELECTED_BORDER)
        }
        val looks = if (!hasMap) emptyList() else HudLook.entries.map { option ->
            pick(option.label, option == look) {
                if (option == look) return@pick
                SessionLogLines.append(applicationContext,
                    "Setting hud_look: ${look.name.lowercase()} → ${option.name.lowercase()}")
                GeelyClusterMap.saveHudLook(this, option)
                refill()
            }
        }
        val tools = listOf(
            pick(R.string.settings_hud_window_grid, preview.grid) {
                GeelyClusterMap.saveHudGrid(this, !preview.grid)
                refill()
            },
            button(getString(if (hasMap) R.string.settings_hud_window_reset else R.string.settings_hud_info_place_reset), false) {
                if (hasMap) {
                    GeelyClusterMap.resetHudRect(this)
                    GeelyClusterMap.applyHudRect()
                    markMapReshaped()
                }
                GeelyHudInfo.resetRect(this)
                refill()
            })
        val finish = button(getString(R.string.done), true, done)

        // How much fits side by side depends on the font and the language as well: the buttons are measured.
        val room = width - 2 * dp(HUD_EDITOR_PADDING_DP)
        fun wanted(view: View): Int {
            view.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
            return minOf(view.measuredWidth, room)
        }
        fun beside(view: View) = LinearLayout.LayoutParams(wanted(view), -2).apply { marginEnd = dp(HUD_EDITOR_GAP_DP) }
        fun rows(buttons: List<View>) = buildList {
            var left = 0
            for (button in buttons) {
                if (isEmpty() || wanted(button) > left) {
                    add(row())
                    left = room
                }
                last().addView(button, beside(button))
                left -= wanted(button) + dp(HUD_EDITOR_GAP_DP)
            }
        }
        val head = row().apply { gravity = Gravity.CENTER_VERTICAL }
        val body = column()
        val title = label(getString(if (hasMap) R.string.settings_hud_window else R.string.settings_hud_info), 18, TEXT, true)
        val oneRow = (looks.ifEmpty { listOf(title) } + tools + finish).sumOf { wanted(it) + dp(HUD_EDITOR_GAP_DP) } <= room
        val under = if (oneRow) emptyList() else rows(looks) + rows(tools)
        if (!oneRow || !hasMap) head.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        if (oneRow) {
            looks.forEach { head.addView(it, beside(it)) }
            if (hasMap) head.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
            tools.forEach { head.addView(it, beside(it)) }
        } else {
            under.forEach { body.addView(it, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(HUD_EDITOR_GAP_DP) }) }
        }
        head.addView(finish, LinearLayout.LayoutParams(wanted(finish), -2))

        // As large as leaves the sliders in sight; the rest scrolls on a small screen.
        val rest = dp((if (hasMap) HUD_EDITOR_REST_DP else HUD_EDITOR_INFO_REST_DP) +
            (HUD_EDITOR_BUTTON_DP + HUD_EDITOR_GAP_DP) * under.size)
        val glass = ((height - rest) * HUD_GLASS.width / HUD_GLASS.height).coerceIn(minOf(room, dp(HUD_EDITOR_GLASS_MIN_DP)), room)
        body.addView(preview, LinearLayout.LayoutParams(glass, -2).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(HUD_EDITOR_GAP_DP)
        })
        // As high as its longest words: a line more would push the sliders from under the finger, or the words up.
        val longest = hudWindowHint(hasMap, R.string.settings_hud_window_no_adb, R.string.settings_hud_window_nothing_there)
        body.addView(detailedNote(longest, if (hasMap) hudWindowDetails() else hudInfoDetails(), 14).apply {
            measure(View.MeasureSpec.makeMeasureSpec(room, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
            (getChildAt(0) as TextView).run {
                tag = HUD_EDITOR_HINT
                gravity = Gravity.TOP
                minHeight = measuredHeight
            }
        })
        val sliders = listOf(place, size, picture).filter { it.childCount > 0 }
        if (wide && sliders.isNotEmpty()) body.addView(row().apply {
            sliders.forEachIndexed { index, it ->
                addView(it, LinearLayout.LayoutParams(0, -2, 1f).apply { if (index > 0) marginStart = dp(HUD_EDITOR_COLUMN_GAP_DP) })
            }
        }) else sliders.forEach(body::addView)
        return column().apply {
            setPadding(dp(HUD_EDITOR_PADDING_DP), dp(HUD_EDITOR_GAP_DP), dp(HUD_EDITOR_PADDING_DP), dp(HUD_EDITOR_GAP_DP))
            setBackgroundColor(SURFACE)
            addView(head)
            addView(ScrollView(context).apply { addView(body) }, LinearLayout.LayoutParams(-1, 0, 1f))
        }
    }

    /** What DiPlay's readout on the HUD looks like, as far as it is switched on. */
    private fun hudInfoSample(): List<HudInfoLine> = hudInfoLines(
        HudInfo(5f.takeIf { GeelyHudInfo.showsTemperature(this) }, 85.takeIf { GeelyHudInfo.showsRange(this) }),
        icy = false, rangeAlert = false, getString(R.string.hud_info_ice), getString(R.string.hud_info_km))

    private fun clusterSafeAreaControls(card: LinearLayout) {
        val rect = AirPlayPersistence.loadClusterSafeAreaRect(this)
            ?: GeelyClusterDisplay.defaultSafeAreaRect(
                markerXPercent = AirPlayPersistence.loadClusterMarkerXPercent(this),
                markerYPercent = AirPlayPersistence.loadClusterMarkerYPercent(this))
        card.addView(label(getString(R.string.safe_area_mapping_summary,
            rect.width, rect.height, rect.left, rect.top, 1920, 720), 14, MUTED))
        card.addView(actionButton(getString(R.string.cluster_safe_area_edit), false) {
            openClusterSafeAreaEditor()
        }, matchButton(10, 56))
        card.addView(button(getString(R.string.cluster_safe_area_reset), false) {
            AirPlayPersistence.clearClusterSafeAreaRect(this)
            render()
            markReconnectNeeded()
        }, matchButton(10, 56))
        card.addView(label(getString(R.string.cluster_safe_area_hint), 14, MUTED))
    }

    /** Asks the iPhone for a picture without a safe area. */
    private fun squareCornersControl(card: LinearLayout) {
        toggle(card, getString(R.string.rect_fill_disable_safe_area), getString(R.string.settings_square_corners_short),
            AirPlayPersistence.loadMainDisplayDisableSafeArea(this),
            details = getString(R.string.rect_fill_disable_safe_area_description)) {
            AirPlayPersistence.saveMainDisplayDisableSafeArea(this, it)
            markReconnectNeeded()
        }
    }

    /** DiPlay draws the corners; the iPhone sends the square picture for them from the next connection. */
    private fun blackCornerControl(card: LinearLayout) {
        val radii = CarPlayBlackCornerOverlay.RADII_DP
        choice(card, getString(R.string.black_corner_overlay), radii.map {
            when (it) {
                CarPlayBlackCornerOverlay.LIKE_SYSTEM_DP -> getString(R.string.black_corner_overlay_like_system)
                CarPlayBlackCornerOverlay.LARGE_DP -> getString(R.string.black_corner_overlay_large)
                else -> getString(R.string.black_corner_overlay_off)
            }
        }, radii.indexOf(AirPlayPersistence.loadBlackCornerRadiusDp(this))) { index ->
            AirPlayPersistence.saveBlackCornerRadiusDp(this, radii[index])
        }
        card.addView(detailedNote(getString(R.string.settings_black_corners_short),
            getString(R.string.black_corner_overlay_description), 14).apply { setPadding(0, 0, 0, dp(18)) })
    }

    private fun openClusterSafeAreaEditor() {
        clusterSafeAreaDialog?.dismiss()
        val initial = AirPlayPersistence.loadClusterSafeAreaRect(this)
            ?: GeelyClusterDisplay.defaultSafeAreaRect(
                markerXPercent = AirPlayPersistence.loadClusterMarkerXPercent(this),
                markerYPercent = AirPlayPersistence.loadClusterMarkerYPercent(this))
        val editor = SafeAreaEditorView(this).apply {
            setBackgroundColor(SURFACE)
            setRect(initial, 1920, 720)
        }
        // A standalone dialog gives the weighted preview an exact available height.
        // AlertDialog's wrap-content custom panel can collapse it to zero.
        val dialog = appDialog().apply { requestWindowFeature(Window.FEATURE_NO_TITLE) }
        val panel = column().apply {
            setPadding(dp(16), dp(8), dp(16), dp(8))
            setBackgroundColor(SURFACE)
        }
        panel.addView(label(getString(R.string.cluster_safe_area_edit), 18, TEXT, true))
        panel.addView(label(getString(R.string.cluster_safe_area_live_hint), 14, MUTED))
        panel.addView(ClusterSafeAreaPreviewFrame(this, editor), LinearLayout.LayoutParams(-1, 0, 1f))
        val actions = row()
        actions.addView(button(getString(R.string.cancel), false) { dialog.dismiss() },
            LinearLayout.LayoutParams(0, dp(56), 1f))
        actions.addView(button(getString(R.string.save), true) {
            editor.currentRectForSource()?.let { AirPlayPersistence.saveClusterSafeAreaRect(this, it) }
            dialog.dismiss()
            render()
            markReconnectNeeded()
        }, LinearLayout.LayoutParams(0, dp(56), 1f))
        panel.addView(actions)
        dialog.setContentView(panel, ViewGroup.LayoutParams(-1, -1))
        clusterSafeAreaDialog = dialog
        dialog.setOnDismissListener {
            editor.onRectChanged = null
            if (clusterSafeAreaDialog === dialog) clusterSafeAreaDialog = null
        }
        dialog.show()
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.9f).toInt(),
            (resources.displayMetrics.heightPixels * 0.85f).toInt())
    }

    private fun reconnectIfRunning(reason: String) {
        if (CarPlayBackgroundSession.hasSession()) connect(AirPlayPersistence.loadWirelessEnabled(this), reason)
    }

    // Saved without dropping CarPlay; the reconnect bar lets the driver choose when.
    private fun markReconnectNeeded() {
        CarPlayBackgroundSession.snapshot()?.controller?.let(PendingReconnect::mark)
        refreshReconnectBar()
    }

    /**
     * Only a map of another shape than this session's stream waits for a reconnect: until then its picture is stretched,
     * cut or fitted. A move applies now, and a map with its old shape again waits no longer.
     */
    private fun markMapReshaped() {
        CarPlayBackgroundSession.snapshot()?.controller?.let {
            PendingReconnect.markMap(it, GeelyClusterMap.mapNeedsReconnect(this))
        }
        refreshReconnectBar()
    }

    private fun refreshReconnectBar() {
        reconnectBar?.visibility =
            if (PendingReconnect.isShown(CarPlayBackgroundSession.snapshot()?.controller)) View.VISIBLE else View.GONE
    }

    private fun reconnectBar(): View = row().apply {
        gravity = Gravity.CENTER_VERTICAL
        background = rounded(RAIL_SELECTED, RAIL_SELECTED_BORDER)
        setPadding(dp(20), dp(10), dp(12), dp(10))
        addView(label(getString(R.string.settings_reconnect_pending), 16, TEXT), LinearLayout.LayoutParams(0, -2, 1f))
        addView(button(getString(R.string.settings_reconnect_now), true) {
            // No clear(): if connect() stops early (hotspot off, a permission prompt), the change is still pending.
            reconnectIfRunning("reconnect now button")
        }, LinearLayout.LayoutParams(-2, dp(52)).apply { marginStart = dp(12) })
        // The change stays pending; the next setting that waits for a reconnect shows the bar again.
        addView(button(getString(R.string.settings_reconnect_hide), false) {
            PendingReconnect.hide()
            refreshReconnectBar()
        }, LinearLayout.LayoutParams(-2, dp(52)).apply { marginStart = dp(12) })
        reconnectBar = this
        refreshReconnectBar()
    }

    private fun onLocationReportingChanged(enabled: Boolean) {
        if (enabled && !hasPreciseLocation()) {
            // Keep the switch off until precise location is actually granted.
            render()
            locationPermission.launch(arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION,
            ))
            return
        }
        applyLocationReporting(enabled)
    }

    private fun applyLocationReporting(enabled: Boolean) {
        if (AirPlayPersistence.loadLocationReportingEnabled(this) == enabled) return
        logSettingChange("location_to_iphone", enabled)
        AirPlayPersistence.saveLocationReportingEnabled(this, enabled)
        render()
        // Location support is advertised during iAP2 identification, so both enabling and
        // disabling it need a new session. The host also refreshes its location service type then.
        if (CarPlayBackgroundSession.hasSession()) markReconnectNeeded()
        else toast(getString(R.string.saved_for_your_next_connection))
    }

    private fun applyWirelessLink(mode: WirelessHotspotMode) {
        startupHotspotCancelled = true
        AirPlayPersistence.saveWirelessHotspotMode(this, mode)
        render()
        toast(getString(R.string.saved_for_your_next_connection))
    }

    private fun textInput(title: String, current: String, secret: Boolean, save: (String) -> Unit) {
        val input = EditText(appDialogContext()).apply {
            setText(current)
            setSingleLine()
            inputType = if (secret) {
                android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            } else {
                android.text.InputType.TYPE_CLASS_TEXT
            }
        }
        appDialogBuilder().setTitle(title).setView(input)
            .setPositiveButton(getString(R.string.save)) { _, _ -> save(input.text.toString().let { if (secret) it else it.trim() }) }
            .setNegativeButton(getString(R.string.cancel), null).show()
    }

    private fun resolutionSettingControl(
        parent: LinearLayout,
        titleId: Int,
        hintId: Int,
        range: IntRange,
        default: Int,
        summaryId: Int,
        load: () -> Int,
        nextConnection: Boolean = false,
        save: (Int) -> Unit,
    ) {
        val title = getString(titleId)
        fun summary() = getString(R.string.contrib_audio_home_choice_summary, title, getString(summaryId, load()))
        val control = button(summary(), false) {}
        control.setOnClickListener {
            val fields = column().apply { setPadding(dp(24), dp(8), dp(24), dp(8)) }
            val input = EditText(appDialogContext()).apply {
                setSingleLine()
                inputType = android.text.InputType.TYPE_CLASS_NUMBER
                setText(load().toString())
            }
            fields.addView(input)
            // A slider beside the number (2026-12-15): on the car's screen typing a number is the slow way.
            var syncing = false
            val slider = SeekBar(appDialogContext()).apply {
                max = range.last - range.first
                progress = (load() - range.first).coerceIn(0, max)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                        if (!fromUser || syncing) return
                        syncing = true
                        input.setText((range.first + progress).toString())
                        input.setSelection(input.text.length)
                        input.error = null
                        syncing = false
                    }
                    override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                    override fun onStopTrackingTouch(seekBar: SeekBar?) {}
                })
            }
            // Typing, and the reset button, move the slider too.
            input.doAfterTextChanged { text ->
                if (syncing) return@doAfterTextChanged
                val value = text?.toString()?.trim()?.toIntOrNull() ?: return@doAfterTextChanged
                if (value in range) {
                    syncing = true
                    slider.progress = value - range.first
                    syncing = false
                }
            }
            fields.addView(slider, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(SETTINGS_NOTE_GAP_DP) })
            fields.addView(label(getString(hintId), 14, MUTED))
            val dialog = appDialogBuilder().setTitle(title).setView(fields)
                .setPositiveButton(getString(R.string.save), null)
                .setNegativeButton(getString(R.string.cancel), null)
                .setNeutralButton(getString(R.string.resolution_reset_defaults), null).create()
            dialog.setOnShowListener {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    val value = input.text.toString().trim().toIntOrNull()
                    if (value == null || value !in range) {
                        input.error = getString(R.string.resolution_number_error, range.first, range.last)
                    } else {
                        val changed = value != load()
                        save(value)
                        control.text = summary()
                        dialog.dismiss()
                        if (changed && nextConnection) markReconnectNeeded()
                    }
                }
                dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                    input.setText(default.toString())
                    input.error = null
                }
            }
            showResolutionSettingsDialog(dialog, fields)
        }
        parent.addView(control, matchButton(0, 60))
        parent.addView(space(12))
    }

    private fun showResolutionSettingsDialog(dialog: AlertDialog, fields: LinearLayout) {
        dialog.show()
        // AlertDialog replaces the custom view's parameters with MATCH_PARENT. Keep numeric
        // content at its natural height, including on vendor dialog layouts with weighted panels.
        fields.layoutParams = fields.layoutParams.apply { height = ViewGroup.LayoutParams.WRAP_CONTENT }
        val decor = dialog.window?.decorView ?: return
        var panel = fields.parent as? ViewGroup
        while (panel != null && panel !== decor) {
            val params = panel.layoutParams
            if (params is LinearLayout.LayoutParams && params.weight > 0f) {
                panel.layoutParams = params.apply {
                    weight = 0f
                    height = ViewGroup.LayoutParams.WRAP_CONTENT
                }
                break
            }
            panel = panel.parent as? ViewGroup
        }
        dialog.window?.let { window ->
            window.setLayout(window.attributes.width, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        // Run another traversal after the platform has finished its initial button measurement.
        decor.post { if (dialog.isShowing) decor.requestLayout() }
    }

    private fun nightDelaySettingControl(
        parent: LinearLayout,
        titleId: Int,
        hintId: Int,
        range: IntRange,
        default: Int,
        summaryId: Int,
        load: () -> Int,
        nextConnection: Boolean = false,
        save: (Int) -> Unit,
    ) {
        val title = getString(titleId)
        fun summary() = getString(R.string.contrib_audio_home_choice_summary, title, getString(summaryId, load()))
        val control = button(summary(), false) {}
        control.setOnClickListener {
            val fields = column().apply { setPadding(dp(24), dp(8), dp(24), dp(8)) }
            val input = EditText(appDialogContext()).apply {
                setSingleLine()
                inputType = android.text.InputType.TYPE_CLASS_NUMBER
                setText(load().toString())
            }
            fields.addView(input)
            fields.addView(label(getString(hintId), 14, MUTED))
            val dialog = appDialogBuilder().setTitle(title).setView(fields)
                .setPositiveButton(getString(R.string.save), null)
                .setNegativeButton(getString(R.string.cancel), null)
                .setNeutralButton(getString(R.string.ambient_light_reset_defaults), null).create()
            dialog.setOnShowListener {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    val value = input.text.toString().trim().toIntOrNull()
                    if (value == null || value !in range) {
                        input.error = getString(R.string.custom_number_error, range.first, range.last)
                    } else {
                        val changed = value != load()
                        save(value)
                        control.text = summary()
                        dialog.dismiss()
                        if (changed && nextConnection) markReconnectNeeded()
                    }
                }
                dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                    input.setText(default.toString())
                    input.error = null
                }
            }
            showNightModeSettingsDialog(dialog, fields)
        }
        parent.addView(control, matchButton(0, 60))
        parent.addView(space(12))
    }

    private fun ambientLightThresholdControl(parent: LinearLayout) {
        val title = getString(R.string.ambient_light_threshold_title)
        fun summary(): String = getString(
            R.string.contrib_audio_home_choice_summary,
            title,
            getString(R.string.ambient_light_threshold_summary, AirPlayPersistence.loadAmbientLightThreshold(this).lux),
        )

        val control = button(summary(), false) {}
        control.setOnClickListener {
            val fields = column().apply { setPadding(dp(24), dp(8), dp(24), dp(8)) }
            val input = EditText(appDialogContext()).apply {
                setSingleLine()
                inputType = android.text.InputType.TYPE_CLASS_NUMBER
                setText(AirPlayPersistence.loadAmbientLightThreshold(this@DiPlayActivity).lux.toString())
            }
            fields.addView(input)
            fields.addView(label(getString(R.string.ambient_light_threshold_hint), 14, MUTED))
            val dialog = appDialogBuilder()
                .setTitle(title)
                .setView(fields)
                .setPositiveButton(getString(R.string.save), null)
                .setNegativeButton(getString(R.string.cancel), null)
                .setNeutralButton(getString(R.string.ambient_light_reset_defaults), null)
                .create()

            dialog.setOnShowListener {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener saveThreshold@{
                    val lux = input.text.toString().trim().toIntOrNull()
                    if (lux == null || !AmbientLightThreshold.isValid(lux)) {
                        input.error = getString(R.string.ambient_light_threshold_error)
                        return@saveThreshold
                    }
                    AirPlayPersistence.saveAmbientLightThreshold(this, AmbientLightThreshold(lux))
                    control.text = summary()
                    dialog.dismiss()
                }
                dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                    input.setText(AmbientLightThreshold.DEFAULT_LUX.toString())
                    input.error = null
                }
            }
            showNightModeSettingsDialog(dialog, fields)
        }
        parent.addView(control, matchButton(0, 60))
        parent.addView(space(12))
    }

    private fun showNightModeSettingsDialog(dialog: AlertDialog, fields: LinearLayout) {
        dialog.show()
        // AlertDialog replaces the custom view's parameters with MATCH_PARENT. Keep numeric
        // content at its natural height, including on vendor dialog layouts with weighted panels.
        fields.layoutParams = fields.layoutParams.apply { height = ViewGroup.LayoutParams.WRAP_CONTENT }
        val decor = dialog.window?.decorView ?: return
        var panel = fields.parent as? ViewGroup
        while (panel != null && panel !== decor) {
            val params = panel.layoutParams
            if (params is LinearLayout.LayoutParams && params.weight > 0f) {
                panel.layoutParams = params.apply {
                    weight = 0f
                    height = ViewGroup.LayoutParams.WRAP_CONTENT
                }
                break
            }
            panel = panel.parent as? ViewGroup
        }
        dialog.window?.let { window ->
            window.setLayout(window.attributes.width, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        // Run another traversal after the platform has finished its initial button measurement.
        decor.post { if (dialog.isShowing) decor.requestLayout() }
    }

    /** Where CarPlay puts its dock; between the two fixed edges it moves at once, otherwise on reconnect. */
    private fun carPlayDockControl(card: LinearLayout) {
        val docks = CarPlayDock.entries
        choice(card, getString(R.string.carplay_dock), listOf(
            getString(R.string.carplay_dock_automatic),
            getString(R.string.carplay_dock_driver_side),
            getString(R.string.carplay_dock_bottom),
        ), docks.indexOf(CarPlayDock.load(this)), nextConnection = false) {
            val from = CarPlayDock.load(this)
            val to = docks[it]
            CarPlayDock.save(this, to)
            val session = CarPlayBackgroundSession.snapshot()
            val areas = session?.display?.viewAreas
            val target = to.edge?.let { areas?.withDock(it) }
            if (CarPlayDock.movesLive(from, to) && areas != null && target != null) {
                if (session.controller.showViewArea(target)) areas.use(target)
            } else {
                markReconnectNeeded()
            }
        }
        card.addView(detailedNote(getString(R.string.settings_carplay_dock_short),
            getString(R.string.carplay_dock_hint), 14).apply { setPadding(0, 0, 0, dp(18)) })
    }

    // Detection reads system properties and SDK classes; filteredSection asks for every card.
    private var carMakeCache: CarMake? = null
    private fun carMake(): CarMake = carMakeCache ?: CarMake.current(this).also { carMakeCache = it }

    private fun carButtonControls(parent: LinearLayout) {
        val custom = AirPlayPersistence.loadCustomAirPlayIconFile(this)?.let { BitmapFactory.decodeFile(it.absolutePath) }
        val preview = row().apply { gravity = Gravity.CENTER_VERTICAL }
        preview.addView(ImageView(this).apply {
            setImageBitmap(custom ?: BitmapFactory.decodeResource(resources, carMake().carButtonIcon))
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = rounded(SURFACE, BORDER)
            clipToOutline = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(72), dp(72)).apply { marginEnd = dp(16) })
        val text = column()
        text.addView(label(getString(R.string.car_button_icon), 18, TEXT, true))
        text.addView(label(getString(if (custom != null) R.string.car_button_icon_custom else R.string.default_icon), 14, MUTED).apply { setPadding(0, dp(6), 0, 0) })
        preview.addView(text, LinearLayout.LayoutParams(0, -2, 1f))
        parent.addView(preview)
        parent.addView(button(getString(R.string.choose_image), false) {
            launchCarButtonImagePicker(
                openDocument = { iconDocumentPicker.launch(arrayOf("image/*")) },
                getContent = { iconPicker.launch("image/*") },
                documentPickerIsSystem = documentPickerIsSystem(),
            ).onFailure { toast(getString(R.string.this_head_unit_has_no_image_picker)) }
        }, matchButton(16, 60))
        if (custom != null) parent.addView(button(getString(R.string.default_icon), false) {
            AirPlayPersistence.clearCustomAirPlayIcon(this)
            refreshCarButton()
            carButtonSaved()
        }, matchButton(10, 60))
        val name = AirPlayPersistence.loadOemLabel(this)
        parent.addView(button("${getString(R.string.car_button_name)} · $name", false) {
            textInput(getString(R.string.car_button_name), name, secret = false) {
                AirPlayPersistence.saveOemLabel(this, it)
                refreshCarButton()
                carButtonSaved()
            }
        }, matchButton(10, 60))
        parent.addView(detailedNote(getString(R.string.settings_car_button_short),
            getString(R.string.car_button_description), 14).apply { setPadding(0, dp(12), 0, 0) })
    }

    private fun carButtonSaved() {
        markReconnectNeeded()
        if (CarPlayBackgroundSession.hasSession()) toast(getString(R.string.car_button_saved_next_connection))
    }

    // Rebuilds only this card: render() would scroll the page back to the top.
    private fun refreshCarButton() {
        val card = carButtonCard ?: return
        card.removeViews(1, card.childCount - 1)
        carButtonControls(card)
        normalizeSpacing(card)
    }

    /**
     * Choice rows that each build a button (and maybe a note) side by side on the expanded layout: one column each,
     * its note right under its button with one gap for all (2026-12-15). A narrow screen keeps them one under another.
     * [joined]: the first blocks that share one column, their notes under all their buttons.
     */
    private fun sideBySide(card: LinearLayout, vararg builds: (LinearLayout) -> Unit, joined: Int = 1) {
        if (!isExpandedSettingsLayout) {
            builds.forEach { it(card) }
            return
        }
        // Half the gap on each side of every button, so a joined column of N is exactly N plain columns wide.
        val half = dp(CONTROL_GAP_DP) / 2
        fun halves() = LinearLayout.LayoutParams(-1, -2).apply { marginStart = half; marginEnd = half }
        val columns = row().apply { gravity = Gravity.TOP }
        var shared: LinearLayout? = null
        var sharedButtons: LinearLayout? = null
        builds.forEachIndexed { index, build ->
            val scratch = column()
            build(scratch)
            val views = (0 until scratch.childCount).map { scratch.getChildAt(it) }.filter { it.tag != SPACER }
            scratch.removeAllViews()
            val target: LinearLayout
            if (joined > 1 && index < joined) {
                if (shared == null) {
                    sharedButtons = row()
                    shared = column().apply { addView(sharedButtons, LinearLayout.LayoutParams(-1, dp(60))) }
                    columns.addView(shared, LinearLayout.LayoutParams(0, -2, joined.toFloat()))
                }
                sharedButtons!!.addView(views.first(), LinearLayout.LayoutParams(0, dp(60), 1f).apply {
                    marginStart = half; marginEnd = half
                })
                target = shared!!
            } else {
                columns.addView(scratch, LinearLayout.LayoutParams(0, -2, 1f))
                scratch.addView(views.first(), LinearLayout.LayoutParams(-1, dp(60)).apply {
                    marginStart = half; marginEnd = half
                })
                target = scratch
            }
            views.drop(1).forEach { note ->
                placeUnderControl(note)
                columns.tag = NOTES_ROW
                target.addView(note, halves())
            }
        }
        card.addView(columns, LinearLayout.LayoutParams(-1, -2).apply {
            // A note carries its own air below; a row of buttons alone keeps the usual block gap.
            marginStart = -half; marginEnd = -half; bottomMargin = if (columns.tag == NOTES_ROW) 0 else dp(SETTINGS_BLOCK_GAP_DP)
        })
    }

    private fun carPlaySizeControl(parent: LinearLayout) {
        val title = getString(R.string.carplay_size)
        fun summary(): String {
            val saved = AirPlayPersistence.loadWidthPhysicalMm(this)
            return "$title · ${carPlaySizeChoices(this, saved).first { it.widthMillimeters == saved }.label}"
        }
        // Built with its title so Settings search indexes the row.
        val button = button(summary(), false) {}
        fun refresh() { button.text = summary() }
        fun apply(millimeters: Int) {
            AirPlayPersistence.saveWidthPhysicalMm(this, millimeters)
            refresh()
            markReconnectNeeded()
        }
        button.setOnClickListener {
            val saved = AirPlayPersistence.loadWidthPhysicalMm(this)
            val choices = carPlaySizeChoices(this, saved)
            var pending = choices.indexOfFirst { it.widthMillimeters == saved }
            appDialogBuilder().setTitle(title)
                .setSingleChoiceItems(choices.map { it.label }.toTypedArray(), pending) { _, index -> pending = index }
                .setPositiveButton(getString(R.string.save)) { _, _ ->
                    val pick = choices[pending]
                    if (pick.custom) askCarPlayLength(pick.widthMillimeters, ::apply)
                    else if (pick.widthMillimeters != saved) apply(pick.widthMillimeters)
                }.setNegativeButton(getString(R.string.cancel), null).show()
        }
        parent.addView(button, matchButton(0, 60)); parent.addView(space(12))
    }

    private fun frameRateControl(parent: LinearLayout) {
        val current = AirPlayPersistence.loadFps(this)
        val rates = AirPlayDisplaySettings.FRAME_RATES
        val labels = rates.map {
            getString(if (it == 30) R.string.s_30_fps_lighter_load else R.string.s_60_fps_smoother_motion)
        }
        // The button shares its row with two others: the explanation after the rate would not fit.
        val shown = rates.map { getString(R.string.frame_rate_value, it) }
        choice(parent, getString(R.string.frame_rate), labels, rates.indexOf(current), shown = shown) { AirPlayPersistence.saveFps(this, rates[it]) }
    }

    private fun askCarPlayLength(start: Int, onApply: (Int) -> Unit) {
        val steps = (AirPlayDisplaySettings.MIN_WIDTH_PHYSICAL_MM..AirPlayDisplaySettings.MAX_WIDTH_PHYSICAL_MM
            step AirPlayDisplaySettings.WIDTH_PHYSICAL_MM_STEP).toList()
        var length = start
        val title = getString(R.string.physical_length)
        val row = overlaySliderRow(title, steps, start) { "$it mm" }
        row.slider.contentDescription = title
        row.onSave = { length = it }
        appDialogBuilder().setTitle(getString(R.string.carplay_size))
            .setView(row.apply { setPadding(dp(24), 0, dp(24), 0) })
            .setPositiveButton(getString(R.string.save)) { _, _ ->
                if (length != start) onApply(length)
            }
            .setNegativeButton(getString(R.string.cancel), null).show()
    }

    private fun scheduleTimeControl(parent: LinearLayout, start: Boolean) {
        val title = getString(if (start) R.string.carplay_night_start else R.string.carplay_night_end)
        fun labelFor(minute: Int) = "$title · ${String.format(Locale.getDefault(), "%02d:%02d", minute / 60, minute % 60)}"
        val initial = AirPlayPersistence.loadCarPlayNightSchedule(this)
        val control = button(labelFor(if (start) initial.startMinute else initial.endMinute), false) {}
        control.setOnClickListener {
            val current = AirPlayPersistence.loadCarPlayNightSchedule(this)
            val selected = if (start) current.startMinute else current.endMinute
            TimePickerDialog(this, appDialogTheme(), { _, hour, minute ->
                val updatedMinute = hour * 60 + minute
                val other = if (start) current.endMinute else current.startMinute
                if (updatedMinute == other) {
                    toast(getString(R.string.carplay_night_schedule_same_time))
                } else {
                    val updated = if (start) current.copy(startMinute = updatedMinute)
                        else current.copy(endMinute = updatedMinute)
                    AirPlayPersistence.saveCarPlayNightSchedule(this, updated)
                    control.text = labelFor(updatedMinute)
                    handler.post(::checkForAppearanceChange)
                }
            }, selected / 60, selected % 60, true).apply { keepSystemBarsOf(this@DiPlayActivity) }.show()
        }
        parent.addView(control, matchButton(0, 60))
        parent.addView(space(12))
    }

    private fun connect(wireless: Boolean) = connect(wireless, afterRootRead = false, reason = "connect")

    private fun connect(wireless: Boolean, reason: String) = connect(wireless, afterRootRead = false, reason = reason)

    /** [reason] names what asked for it; with a session running it goes to the session log before the stop. */
    private fun connect(wireless: Boolean, afterRootRead: Boolean, reason: String = "connect") {
        startupHotspotCancelled = true
        // Car hotspot root read: a read still running may change the details, and missing ones may be read now.
        if (wireless && !afterRootRead && AirPlayPersistence.loadWirelessHotspotMode(this) == WirelessHotspotMode.MANUAL &&
            CarHotspotRootSync.available(this) &&
            (CarHotspotRootSync.reading || hotspotError(storedSsid(), storedPassword()) != null)) {
            // A second press while the read runs would connect twice.
            if (hotspotRootConnectPending) return
            val app = applicationContext
            val startsBefore = CarPlayBackgroundSession.connectionStarts
            val hadSession = CarPlayBackgroundSession.hasSession()
            val waiting = try {
                Thread({
                    val usable = CarHotspotRootSync.fillBeforeConnect(app)
                    runOnUiThread {
                        hotspotRootConnectPending = false
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        if (usable) pendingCarHotspotSetup = false
                        // The driver connected meanwhile, as by USB: switching now would drop that session.
                        if (CarPlayBackgroundSession.connectionStarts != startsBefore ||
                            (!hadSession && CarPlayBackgroundSession.hasSession())) {
                            CarHotspotRootSync.log(app, "refused: another connection started during the read")
                            return@runOnUiThread
                        }
                        connect(wireless, afterRootRead = true, reason = reason)
                    }
                }, "diplay-hotspot-root-connect").start()
                true
            } catch (failure: Throwable) {
                // No thread to wait in: connect with the details DiPlay has.
                CarHotspotRootSync.log(app, "error waiting for the read: ${ExperimentLog.errorName(failure)}")
                false
            }
            if (waiting) {
                // No message on the screen: the read is short, and the session log records it.
                hotspotRootConnectPending = true
                return
            }
        }
        if (wireless && pendingCarHotspotSetup) { toast(getString(R.string.save_your_hotspot_details_in_connection_setup_first)); page = "connection"; render(); return }
        if (setupError != null) { toast(setupError!!); return }
        if (wireless && AirPlayPersistence.loadWirelessHotspotMode(this) == WirelessHotspotMode.MANUAL &&
            hotspotError(storedSsid(), storedPassword()) != null) {
            pendingCarHotspotSetup = true
            page = "connection"
            render()
            toast(getString(R.string.save_the_name_and_password_from_the_car_s_hotspot_settings))
            return
        }
        if (wireless && carHotspotOff()) { carHotspotOffDialog(); return }
        if (wireless && DiPlayPreferences.phoneAddress(this) == null) {
            pendingWireless = true; choosePhone(); return
        }
        val preferences = getSharedPreferences("diplay", MODE_PRIVATE)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED && !preferences.getBoolean("notification_asked", false)) {
            preferences.edit().putBoolean("notification_asked", true).apply()
            notificationTransport = wireless
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        val open = {
            AirPlayPersistence.saveWirelessEnabled(this, wireless)
            openProjection()
        }
        CarPlayBackgroundSession.connectionStarted()
        if (CarPlayBackgroundSession.hasSession()) CarPlayBackgroundSession.stop("reconnect: $reason") { runOnUiThread { open() } }
        else open()
    }
    private fun openProjection() {
        OwnScreenStart.start(this, CarPlayScreen.intent(this).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
    }
    private fun choosePhone() {
        if (Build.VERSION.SDK_INT >= 31 && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            bluetoothPermission.launch(Manifest.permission.BLUETOOTH_CONNECT); return
        }
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter ?: BluetoothAdapter.getDefaultAdapter()
        if (adapter == null) {
            // Android here has no Bluetooth for apps at all, so there is no switch to send the driver to.
            pendingWireless = false
            appDialogBuilder().setTitle(getString(R.string.wireless_carplay_2))
                .setMessage(getString(R.string.bluetooth_cannot_open_connections))
                .setPositiveButton(getString(R.string.got_it), null).show(); return
        }
        if (!adapter.isEnabled) {
            // Back from Bluetooth settings and still off: on some head units the switch will not stay on.
            val message = getString(R.string.enable_the_car_s_bluetooth_and_pair_your_iphone_first) +
                if (bluetoothSettingsVisited) "\n\n" + getString(R.string.bluetooth_will_not_stay_on_hint) else ""
            appDialogBuilder().setTitle(getString(R.string.turn_on_bluetooth))
                .setMessage(message)
                .setPositiveButton(getString(R.string.open_bluetooth)) { _, _ ->
                    bluetoothSettingsVisited = true
                    openBluetoothSettings()
                }
                .setNegativeButton(getString(R.string.later), null).show(); return
        }
        val devices = runCatching { adapter.bondedDevices.sortedBy { it.name ?: "" } }.getOrDefault(emptyList())
        if (devices.isEmpty()) {
            appDialogBuilder().setTitle(getString(R.string.pair_your_iphone))
                .setMessage(getString(R.string.on_your_iphone_open_settings_bluetooth_and_pair_with_the_c))
                .setPositiveButton(getString(R.string.open_bluetooth)) { _, _ -> openBluetoothSettings() }
                .setNegativeButton(getString(R.string.got_it), null).show(); return
        }
        appDialogBuilder().setTitle(getString(R.string.choose_your_iphone))
            .setItems(devices.map { device ->
                val name = device.name ?: getString(R.string.paired_device)
                if (devices.count { it.name == device.name } > 1) "$name · ${device.address.takeLast(5)}" else name
            }.toTypedArray()) { _, index ->
                val device = devices[index]
                DiPlayPreferences.savePhone(this, device.address, device.name ?: "iPhone")
                val start = pendingWireless; pendingWireless = false
                render()
                if (start) connect(true)
            }.setNeutralButton(getString(R.string.pair_another)) { _, _ -> openBluetoothSettings() }
            .setNegativeButton(getString(R.string.cancel)) { _, _ -> pendingWireless = false }.show()
    }

    /**
     * What wireless CarPlay needs, for the mode chosen now: the common steps, then the mode's own, then what to
     * try when it still does not connect. Only Wi-Fi Direct has a group to reset; the other modes offer the report.
     */
    private fun wirelessHelp() {
        val mode = AirPlayPersistence.loadWirelessHotspotMode(this)
        val modeText = when (mode) {
            WirelessHotspotMode.MANUAL -> getString(R.string.settings_wireless_help_car_hotspot)
            WirelessHotspotMode.EXISTING_WIFI -> getString(R.string.settings_wireless_help_existing_wifi)
            WirelessHotspotMode.WIFI_P2P, WirelessHotspotMode.LOCAL_ONLY_HOTSPOT -> getString(R.string.settings_wireless_help_direct)
        }
        val message = listOf(
            getString(R.string.settings_wireless_help_common),
            modeText,
            getString(R.string.settings_wireless_help_still_fails),
        ).joinToString("\n\n")
        appDialogBuilder().setTitle(getString(R.string.wireless_connection_help))
            .setMessage(message)
            .setPositiveButton(getString(R.string.got_it), null)
            .apply {
                if (mode == WirelessHotspotMode.WIFI_P2P) {
                    setNeutralButton(getString(R.string.reset_carplay_wi_fi)) { _, _ -> confirmWirelessReset() }
                } else {
                    setNeutralButton(getString(R.string.settings_attention_report)) { _, _ -> saveReportToDownloads() }
                }
            }.show()
    }

    private fun handleWirelessRecovery() {
        if (page != "wireless-recovery") return
        page = "home"; render()
        confirmWirelessReset()
    }

    private fun confirmWirelessReset() {
        appDialogBuilder().setTitle(getString(R.string.reset_carplay_wi_fi_2))
            .setMessage(getString(R.string.this_ends_the_existing_wi_fi_direct_connection_including_o))
            .setPositiveButton(getString(R.string.reset_and_connect)) { _, _ ->
                CarPlayBackgroundSession.stop("Wi-Fi group reset") { runOnUiThread { resetWirelessGroup() } }
            }.setNegativeButton(getString(R.string.cancel), null).show()
    }

    private fun resetWirelessGroup() {
        val manager = getSystemService(android.net.wifi.p2p.WifiP2pManager::class.java)
        if (manager == null) { toast(getString(R.string.this_head_unit_does_not_support_wi_fi_direct)); return }
        val channel = manager.initialize(this, mainLooper, null)
        try {
            manager.requestGroupInfo(channel) { group ->
                if (group == null) { channel.closeCompat(); connect(true); return@requestGroupInfo }
                manager.removeGroup(channel, object : android.net.wifi.p2p.WifiP2pManager.ActionListener {
                    override fun onSuccess() {
                        val deadline = android.os.SystemClock.elapsedRealtime() + 4000
                        fun waitUntilRemoved() {
                            manager.requestGroupInfo(channel) { remaining ->
                                when {
                                    remaining == null -> { channel.closeCompat(); if (!isFinishing && !isDestroyed) connect(true) }
                                    android.os.SystemClock.elapsedRealtime() >= deadline -> {
                                        channel.closeCompat(); toast(getString(R.string.wi_fi_direct_is_still_busy_close_the_other_projection_app))
                                    }
                                    else -> handler.postDelayed({ waitUntilRemoved() }, 200)
                                }
                            }
                        }
                        waitUntilRemoved()
                    }
                    override fun onFailure(reason: Int) { channel.closeCompat(); toast(getString(R.string.could_not_reset_wi_fi_direct_close_the_other_projection_ap)) }
                })
            }
        } catch (_: SecurityException) {
            channel.closeCompat(); permissionHelp(getString(R.string.wireless_permissions), getString(R.string.allow_nearby_devices_and_on_older_android_versions_locatio))
        }
    }

    private fun refreshStatus() {
        val running = CarPlayBackgroundSession.hasSession()
        // A USB session shares this card's status and Disconnect, but not its wireless title or Wi-Fi hint (#742).
        val wired = HomeCardTransport.wired(running, AirPlayPersistence.loadWirelessEnabled(this))
        homeCardTitle?.text = getString(if (wired) R.string.home_usb_carplay else R.string.wireless_carplay)
        homeConnectionHint?.visibility = if (wired) View.GONE else View.VISIBLE
        status?.text = when {
            setupError != null -> getString(R.string.setup_needs_attention)
            CarPlayBackgroundSession.active -> getString(R.string.carplay_connected)
            running -> getString(R.string.connecting_to_your_iphone)
            DiPlayPreferences.phoneAddress(this) != null -> "${getString(R.string.status_ready_for_prefix)}${DiPlayPreferences.phoneName(this)}"
            else -> getString(R.string.ready_when_you_are)
        }
        homeLastProblem?.apply {
            val line = if (CarPlayBackgroundSession.active) null else LastConnectionProblem.homeLine(this@DiPlayActivity)
            visibility = if (line == null) View.GONE else View.VISIBLE
            if (line != null) text = line
        }
        if (lastRunning != running) {
            connectButton?.text = if (running) getString(R.string.open_carplay) else getString(R.string.connect_phone)
            disconnectButton?.visibility = if (running) View.VISIBLE else View.GONE
            disconnectButton?.isEnabled = true
            lastRunning = running
        }
        connectButton?.isEnabled = setupError == null
        refreshReconnectBar()
        refreshReadiness()
        refreshPhoneLinks()
        refreshAttention()
        refreshHotspotBandBar()
    }
    private fun reportFileName(wholeLog: Boolean = false) =
        "${if (wholeLog) DiagnosticExportStore.FULL_LOG_PREFIX else "DiPlay-"}${SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US).format(Date())}.txt"

    /**
     * The detailed log: its switch, since when it keeps lines and how much, and the export of all of it.
     * Off, DiPlay logs as before: eight session files that the next sessions replace.
     */
    private fun detailedLogControls(card: LinearLayout) {
        toggle(card, getString(R.string.settings_detailed_log_title), getString(R.string.settings_detailed_log_short, DetailedLog.MAX_DAYS),
            DetailedLog.enabled(this), details = getString(R.string.settings_detailed_log_description,
                DetailedLog.MAX_DAYS, DetailedLog.MAX_BYTES / (1024 * 1024))) { on ->
            DetailedLog.setEnabled(this, on)
            refreshDetailedLogSummary()
        }
        detailedLogSummary = label("", 14, MUTED).apply { setPadding(0, dp(SETTINGS_NOTE_GAP_DP), 0, 0) }
        card.addView(detailedLogSummary)
        wholeLogButton = button(getString(if (exportInProgress) R.string.saving_report else R.string.settings_detailed_log_save),
            false) { saveReportToDownloads(wholeLog = true) }.apply { isEnabled = !exportInProgress }
        card.addView(wholeLogButton, matchButton(10, 60))
        refreshDetailedLogSummary()
    }

    private fun refreshDetailedLogSummary() {
        val view = detailedLogSummary ?: return
        val appContext = applicationContext
        Thread({
            // The switch's own line is on its way to the file; count it.
            DetailedLog.awaitIdle(500)
            val summary = runCatching { DetailedLog.summary(appContext) }.getOrNull()
            runOnUiThread {
                if (detailedLogSummary !== view) return@runOnUiThread
                view.text = detailedLogSummaryText(summary, DetailedLog.enabled(appContext))
            }
        }, "diplay-detailed-summary").start()
    }

    private fun detailedLogSummaryText(summary: DetailedLog.Summary?, on: Boolean): String {
        val since = summary?.since
        if (summary == null || summary.files == 0 || since == null) {
            return getString(if (on) R.string.settings_detailed_log_empty_on else R.string.settings_detailed_log_empty_off)
        }
        val date = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM, resources.configuration.locales[0]).format(Date(since))
        return getString(R.string.settings_detailed_log_summary, date, summary.files,
            android.text.format.Formatter.formatShortFileSize(this, summary.bytes))
    }

    private fun saveReportToDownloads(wholeLog: Boolean = false) {
        if (exportInProgress) return
        pendingWholeLogExport = wholeLog
        if (DiagnosticExportStore.needsStoragePermission(this)) {
            runCatching { reportStoragePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE) }
                .onFailure { exportDiagnostics(wholeLog = wholeLog) }
        } else exportDiagnostics(wholeLog = wholeLog)
    }

    /** [wholeLog]: the picked place gets the whole log, as when "Choose location" follows a failed whole-log save. */
    @JvmOverloads
    private fun chooseReportDestination(wholeLog: Boolean = false) {
        // Some head units omit or disable DocumentsUI. Launch itself can throw, before
        // the result callback and the background writer's exception handler ever run.
        if (exportInProgress) return
        pickedWholeLogExport = wholeLog
        runCatching { export.launch(reportFileName(wholeLog)) }.onFailure { exportDiagnostics(wholeLog = wholeLog) }
    }

    /** [wholeLog]: the report, then every file of the detailed log, written as it is read. */
    private fun exportDiagnostics(uri: Uri? = null, wholeLog: Boolean = false) {
        if (exportInProgress) return
        exportInProgress = true
        pendingWholeLogExport = false
        exportButton?.apply { isEnabled = false; if (!wholeLog) text = getString(R.string.saving_report) }
        wholeLogButton?.apply { isEnabled = false; if (wholeLog) text = getString(R.string.saving_report) }
        val appContext = applicationContext
        val fileName = reportFileName(wholeLog)
        Thread({
            val result = runCatching {
                val report = diagnosticReportText(appContext)
                val savedReport = when {
                    uri != null && wholeLog -> {
                        DiagnosticExportStore.write(appContext.contentResolver, uri) { out ->
                            DetailedLog.writeWithReport(appContext, report, out)
                        }
                        DiagnosticExportStore.SavedReport(uri)
                    }
                    uri != null -> {
                        DiagnosticExportStore.write(appContext.contentResolver, uri, report)
                        DiagnosticExportStore.SavedReport(uri)
                    }
                    wholeLog -> DiagnosticExportStore.saveWithoutPicker(appContext, fileName) { out ->
                        DetailedLog.writeWithReport(appContext, report, out)
                    }
                    else -> DiagnosticExportStore.saveWithoutPicker(appContext, fileName, report)
                }
                // "View" after a whole log: the report and the log's latest lines; the file is too large for a dialog.
                val shown = if (wholeLog) {
                    report + "\n--- Detailed log, latest lines (the saved file has every file) ---\n" +
                        runCatching { DetailedLog.latestLines(appContext) }.getOrDefault("")
                } else report
                savedReport to shown
            }
            runOnUiThread {
                exportInProgress = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                exportButton?.apply { isEnabled = true; text = getString(R.string.save_diagnostic_report) }
                wholeLogButton?.apply { isEnabled = true; text = getString(R.string.settings_detailed_log_save) }
                refreshDetailedLogSummary()
                if (result.isSuccess) {
                    val (savedReport, report) = result.getOrThrow()
                    appDialogBuilder().setTitle(getString(R.string.diagnostic_report_saved))
                        .setMessage(when {
                            savedReport.savedInApp -> getString(R.string.diagnostic_report_saved_in_app)
                            savedReport.savedPath != null -> getString(R.string.diagnostic_report_saved_to_path, savedReport.savedPath)
                            uri == null -> "Downloads/DiPlay/$fileName"
                            else -> getString(R.string.your_report_was_saved_to_the_selected_location)
                        })
                        .setPositiveButton(getString(R.string.view_diagnostic_report)) { _, _ -> showDiagnosticReport(report, wholeLog) }
                        .setNegativeButton(getString(R.string.done), null)
                        .setNeutralButton(getString(R.string.share)) { _, _ ->
                            runCatching {
                                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"; putExtra(Intent.EXTRA_STREAM, savedReport.uri)
                                    clipData = android.content.ClipData.newRawUri(getString(R.string.report_clip_label), savedReport.uri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }, getString(R.string.share_diagnostic_report)))
                            }.onFailure { showDiagnosticReport(report, wholeLog) }
                        }.show()
                } else {
                    appDialogBuilder().setTitle(getString(R.string.could_not_save_the_report))
                        .setMessage(getString(R.string.check_that_storage_is_available_or_choose_another_save_loc))
                        .setPositiveButton(getString(R.string.choose_location)) { _, _ -> chooseReportDestination(wholeLog) }
                        .setNegativeButton(getString(R.string.close), null).show()
                }
            }
        }, "diplay-export").start()
    }

    /** The text of a diagnostic report. It reads the session logs, so call it off the main thread. */
    private fun diagnosticReportText(appContext: Context): String = buildString {
        appendLine("DiPlay ${version()} · private beta diagnostic report" +
            (GeelyUpdates.upstreamBase?.let { " · based on DiPlay $it" } ?: ""))
        appendLine(LastConnectionProblem.report(appContext))
        appendLine("Android ${Build.VERSION.RELEASE} / API ${Build.VERSION.SDK_INT}")
        appendLine("Head unit: ${Build.MANUFACTURER} ${Build.MODEL}")
        appendLine("Build: ${AppBuild.describe(appContext)}")
        appendLine("Connection: ${if (AirPlayPersistence.loadWirelessEnabled(appContext)) "wireless" else "USB"}")
        AirPlayPersistence.loadUsbChargingCurrent(appContext).let {
            appendLine("USB charging offer: ${it.key} (${it.milliAmps} mA)")
        }
        appendLine("Authentication: local experimental beta identity; no remote fallback")
        appendLine("CarPlay setup: ${if (setupError == null) "ready" else "authentication unavailable"}")
        appendLine("Saved video preference (may differ from active session): ${if (AirPlayPersistence.loadHevcEnabled(appContext)) "HEVC" else "H.264"}; ${AirPlayPersistence.loadFps(appContext)} fps")
        appendLine("Media-key audio focus: ${if (AirPlayPersistence.loadDisableMediaKeyAudioFocus(appContext)) "disabled" else "enabled"}")
        // Out of Experiments in 1.4.0, so no longer in that block: their current values, defaults included.
        appendLine("Video settings: directVideoOutput=${AirPlayPersistence.loadDirectVideoOutput(appContext)} " +
            "lowLatencyDecoder=${AirPlayPersistence.loadLowLatencyDecoder(appContext)}")
        appendLine("Audio settings: bufferedMusic=${AirPlayPersistence.loadMainBufferedAudio(appContext)}")
        // Out of Experiments in 1.5.0: the last result of each repair, as the Experiments block printed it.
        appendLine("Connection repair: wifiSingleChannel=${ExperimentLog.lastAction(appContext, ExperimentKeys.WIFI_SINGLE_CHANNEL) ?: "none"} " +
            "bootRepair=${ExperimentLog.lastAction(appContext, ExperimentKeys.BOOT_REPAIR) ?: "none"}")
        appendLine("Dashboard map settings: clusterMap=${AirPlayPersistence.loadClusterMapEnabled(appContext)} " +
            "hudMap=${GeelyClusterMap.hudMode(appContext)}")
        appendLine("CarPlay size: ${AirPlayPersistence.loadWidthPhysicalMm(appContext).let { mm -> "${com.shilapi.xcertplay.airplay.CarPlaySize.exact(mm)?.label ?: "Custom"}, $mm mm" }}")
        appendLine("Saved resolution preference (may differ from active session): ${AirPlayPersistence.loadDisplayScalePercent(appContext)}%")
        appendLine("Session: ${if (CarPlayBackgroundSession.active) "active" else if (CarPlayBackgroundSession.hasSession()) "connecting" else "stopped"}")
        appendLine("CarPlay screen: ${CarPlayScreen.report()}")
        appendLine(PhoneWakeDiagnostics.report(appContext))
        appendLine("Head-unit board: ${Build.BOARD}; hardware: ${Build.HARDWARE}; build: ${Build.DISPLAY}")
        appendLine()
        appendLine(BluetoothDiagnosticSnapshot.report(appContext))
        appendLine()
        appendLine(runCatching {
            val summary = DetailedLog.summary(appContext)
            "Detailed log: ${if (DetailedLog.enabled(appContext)) "on" else "off"}, ${summary.files} files, " +
                "${summary.bytes / 1024} KB" + (summary.since?.let { ", since ${ExperimentLog.reportTime(it)}" } ?: "")
        }.getOrElse { "Detailed log: unavailable" })
        appendLine()
        appendLine("--- Experimental features (each one's events: search the logs for \"exp <name>:\") ---")
        runCatching { Experiments.report(appContext, CarMake.current(appContext)) }
            .getOrElse { listOf("unavailable: ${it.javaClass.simpleName}") }
            .forEach { appendLine(it) }
        appendLine()
        appendLine("--- ECARX climate probe ---")
        runCatching { com.shilapi.xcertplay.climate.ClimateProbe.report(appContext) }
            .getOrElse { listOf("unavailable: ${ExperimentLog.errorName(it)}") }
            .forEach { appendLine(it) }
        appendLine()
        appendLine("--- Current cluster display diagnostics (even when disabled) ---")
        appendLine(ClusterMapPresentation.diagnosticReport(appContext))
        appendLine()
        appendLine("--- Last display negotiation (timestamps distinguish it from current settings) ---")
        appendLine(DisplayDiagnosticSnapshot.report(appContext))
        appendLine()
        appendLine("--- Last received boot and app-launch result ---")
        appendLine(StartupDiagnosticSnapshot.report(appContext))
        appendLine("Startup settings: openAfterBoot=${AirPlayPersistence.loadAutoStartOnBoot(appContext)} " +
            "connectWhenOpened=${DiPlayPreferences.autoConnect(appContext)} " +
            "earlyStart=${EarlyStart.enabled(appContext)} notificationAccess=${EarlyStart.hasAccess(appContext)}")
        appendLine("Car hotspot control: autoEnable=${CarHotspotSettings.enabled(appContext)} " +
            "writeSettings=${CarHotspotTethering.permitted(appContext)} " +
            "hotspotOn=${runCatching { com.shilapi.xcertplay.network.CarHotspotStatus.isEnabled(appContext) }.getOrNull()}")
        appendLine(DiPlayExit.report(appContext))
        appContext.resources.let { res ->
            appendLine("DiPlay window: ${res.configuration.screenWidthDp}x${res.configuration.screenHeightDp} dp " +
                "density=${res.displayMetrics.density} fontScale=${res.configuration.fontScale}")
        }
        appendLine(WheelKeyService.report(appContext))
        WheelKeyLog.report(WheelKeyService.connected()).forEach { appendLine(it) }
        appendLine()
        appendLine(HeadUnitServiceProbe.report(appContext))
        appendLine()
        appendLine(UpdateAvailability.report(appContext, System.currentTimeMillis()))
        appendLine()
        appendLine("--- Head-unit sound settings (read only) ---")
        CarAudioProbe.report(appContext).lineSequence().forEach { line ->
            DiagnosticRedactor.redact(line)?.let { appendLine(it) }
        }
        appendLine()
        appendLine("--- Recent own-app process exits (Android 11+) ---")
        appendLine(ProcessExitDiagnostics.report(appContext))
        appendLine()
        appendLine("--- Last crash recorded by DiPlay ---")
        appendLine(CrashRecord.report(appContext))
        appendLine()
        for (name in SessionLogFile.REPORT_NAMES) {
            val file = File(appContext.filesDir, "logs/$name")
            if (file.isFile) {
                appendLine("--- $name ---")
                file.useLines { lines -> lines.forEach { line -> DiagnosticRedactor.redact(line)?.let { appendLine(it) } } }
            }
        }
    }

    /**
     * A selectable TextView cannot lay out a multi-megabyte report; the saved file keeps the full text.
     * The view keeps the head (everything above the first log section: version, head unit, settings, snapshots)
     * and the newest part, with a "…" line between them.
     */
    private fun reportTail(report: String): String {
        if (report.length <= REPORT_VIEW_MAX_CHARS) return report
        val cut = report.length - REPORT_VIEW_MAX_CHARS
        val lineStart = report.indexOf('\n', cut - 1) + 1
        // A line start that leaves little text (a long final line) is worse than a mid-line cut.
        val start = if (lineStart > 0 && report.length - lineStart >= REPORT_VIEW_MAX_CHARS / 2) lineStart
        else if (Character.isLowSurrogate(report[cut])) cut + 1 else cut
        val head = reportHead(report)
        if (head.length >= start) return report
        return head + "…\n" + report.substring(start)
    }

    private fun reportHead(report: String): String {
        val firstLog = SessionLogFile.REPORT_NAMES
            .map { name -> "--- $name ---" }
            .mapNotNull { marker ->
                if (report.startsWith(marker)) 0 else report.indexOf("\n$marker").takeIf { it >= 0 }?.plus(1)
            }
            .minOrNull() ?: return ""
        if (firstLog <= REPORT_HEAD_MAX_CHARS) return report.substring(0, firstLog)
        val lineEnd = report.lastIndexOf('\n', REPORT_HEAD_MAX_CHARS - 1) + 1
        val end = when {
            lineEnd > 0 -> lineEnd
            Character.isHighSurrogate(report[REPORT_HEAD_MAX_CHARS - 1]) -> REPORT_HEAD_MAX_CHARS - 1
            else -> REPORT_HEAD_MAX_CHARS
        }
        return report.substring(0, end)
    }

    /** [wholeLog]: [report] is the report and the detailed log's latest lines; the saved file has all of it. */
    @JvmOverloads
    private fun showDiagnosticReport(report: String, wholeLog: Boolean = false) {
        val body = column().apply { setPadding(dp(24), dp(12), dp(24), dp(12)) }
        if (wholeLog) body.addView(label(getString(R.string.settings_detailed_log_view_hint), 14, MUTED))
        body.addView(label(getString(R.string.diagnostic_report_copy_hint), 14, MUTED))
        body.addView(label(reportTail(report), 13, TEXT).apply {
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
        })
        appDialogBuilder().setTitle(getString(R.string.view_diagnostic_report))
            .setView(ScrollView(appDialogContext()).apply { addView(body) })
            .setPositiveButton(getString(R.string.close), null).show()
    }
    private fun permissionHelp(title: String, body: String) {
        appDialogBuilder().setTitle(title).setMessage(body).setPositiveButton(getString(R.string.app_settings)) { _, _ ->
            openAppPermissions()
        }.setNegativeButton(getString(R.string.later), null).show()
    }
    /** The system's screen for DiPlay's permissions; without one, DiPlay asks for the missing ones itself. */
    private fun openAppPermissions() {
        if (AppPermissionsScreen.open(this)) return
        val missing = AppPermissionsScreen.missing(this)
        SessionLogLines.append(this, "App permissions: no settings screen on this head unit; missing=${missing.size}")
        if (missing.isEmpty()) showAppPermissionsState() else appPermissionsRequest.launch(missing.toTypedArray())
    }

    private fun showAppPermissionsState() {
        val missing = AppPermissionsScreen.missing(this)
        val message = if (missing.isEmpty()) getString(R.string.settings_app_permissions_all_granted)
        else getString(R.string.settings_app_permissions_missing,
            AppPermissionsScreen.names(missing).joinToString(", ") { getString(it) })
        appDialogBuilder().setTitle(getString(R.string.app_permissions)).setMessage(message)
            .setPositiveButton(getString(R.string.close), null).show()
    }

    private fun openSystem(intent: Intent) { runCatching { startActivity(intent) }.onFailure { toast(getString(R.string.open_this_setting_from_your_car_s_settings_app)) } }
    private fun toast(message: String) { Toast.makeText(this, message, Toast.LENGTH_LONG).show() }

    private fun playTestTone(streamType: Int) {
        toneStop?.let { handler.removeCallbacks(it) }
        toneStop = null
        testToneTrack?.let { runCatching { it.stop(); it.release() } }
        testToneTrack = null
        var candidate: AudioTrack? = null
        val track = try {
            val pcm = assets.open("navigation_test.pcm").use { it.readBytes() }
            AudioTrack(streamType, 44100, AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT, pcm.size, AudioTrack.MODE_STREAM).also {
                candidate = it
                check(it.state == AudioTrack.STATE_INITIALIZED)
                check(it.write(pcm, 0, pcm.size) == pcm.size)
                it.play()
            }
        } catch (error: Exception) {
            val state = candidate?.state ?: AudioTrack.STATE_UNINITIALIZED
            candidate?.let { runCatching { it.release() } }
            Log.w("DiPlay", "playTestTone streamType=$streamType unavailable", error)
            toast(getString(R.string.audio_stream_unavailable, streamType, state))
            return
        }
        Log.i("DiPlay", "playTestTone streamType=$streamType state=${track.state} playState=${track.playState}")
        testToneTrack = track
        val stop = Runnable {
            track.stop()
            track.release()
            if (testToneTrack === track) testToneTrack = null
            toneStop = null
        }
        toneStop = stop
        handler.postDelayed(stop, 4500)
    }

    private val channelButtons = mutableListOf<Button>()

    private fun paintChannel(index: Int, selected: Boolean) {
        val target = channelButtons.getOrNull(index) ?: return
        target.isSelected = selected
        target.setTextColor(if (selected) ON_ACCENT else TEXT)
        target.background = android.graphics.drawable.RippleDrawable(
            ColorStateList.valueOf(RIPPLE),
            buttonShape(if (selected) ACCENT else SURFACE, if (selected) ACCENT else BORDER, target.height),
            null
        )
    }

    private fun channelSelector(): ViewGroup {
        channelButtons.clear()
        val grid = GridLayout(this).apply {
            columnCount = 7
            rowCount = 3
            setPadding(0, dp(8), 0, dp(8))
        }
        for (i in 0..20) {
            val btn = Button(this).apply {
                text = i.toString()
                isAllCaps = false
                textSize = 16f
                minHeight = dp(48)
                stateListAnimator = null
                setOnClickListener {
                    val previous = navigationStreamType
                    navigationStreamType = i
                    if (previous != i) {
                        paintChannel(previous, false)
                        paintChannel(i, true)
                    }
                    playTestTone(i)
                }
            }
            val params = GridLayout.LayoutParams().apply {
                width = 0
                height = dp(48)
                columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                setMargins(dp(4), dp(4), dp(4), dp(4))
            }
            grid.addView(btn, params)
            channelButtons.add(btn)
            paintChannel(i, i == navigationStreamType)
        }
        return grid
    }
    private fun version() = packageManager.getPackageInfo(packageName, 0).versionName ?: "0.1.0-beta.1"
    private fun languageSettings(content: LinearLayout) {
        filteredSection(content, SettingsSection.LANGUAGE,
            getString(R.string.language_section_title), R.drawable.ic_dp_language) { card ->
            card.addView(label(getString(R.string.language_hint), 14, MUTED))
            val current = AppLocale.preference(this)
            val languageButton = button("${getString(R.string.language_app_language)} · ${AppLocale.displayName(this, current)}", false) { }
            languageButton.setOnClickListener { AppLocale.showPicker(this) }
            card.addView(languageButton, matchButton(12, 60))
        }
    }

    /** An empty [title]: no heading, for a card whose group header already names it. */
    private fun section(parent: LinearLayout, title: String, icon: Int? = null, build: (LinearLayout) -> Unit) {
        val card = card()
        if (title.isNotEmpty()) sectionHeading(card, title, icon)
        build(card)
        if (page == "settings") normalizeSpacing(card)
        parent.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(SETTINGS_BLOCK_GAP_DP) })
    }

    private fun sectionHeading(card: LinearLayout, title: String, icon: Int?) {
        searchIndexSink?.add(title)
        val heading = row().apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, 0, 0, dp(16)) }
        if (icon != null) heading.addView(ImageView(this).apply {
            setImageResource(icon); imageTintList = ColorStateList.valueOf(ACCENT)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginEnd = dp(12) })
        heading.addView(label(title, 22, TEXT, true,
            centreGlyphs = icon != null && usesChineseGlyphAlignment(resources.configuration.locales[0].language, title)),
            LinearLayout.LayoutParams(0, -2, 1f))
        card.addView(heading)
    }
    private fun audioFocusControls(parent: LinearLayout) {
        val enabled = AirPlayPersistence.loadAudioFocusEnabled(this)
        val dependent = column().apply { visibility = if (enabled) View.VISIBLE else View.GONE }
        toggle(parent, getString(R.string.contrib_audio_home_toggle_audio_focus),
            getString(R.string.settings_media_audio_focus_short), enabled,
            details = getString(R.string.contrib_audio_home_toggle_audio_focus_desc)) {
            AirPlayPersistence.saveAudioFocusEnabled(this, it)
            markReconnectNeeded()
            dependent.visibility = if (it) View.VISIBLE else View.GONE
        }
        toggle(dependent, getString(R.string.audio_focus_auto_yield), getString(R.string.settings_audio_focus_auto_yield_short),
            AirPlayPersistence.loadAudioFocusAutoYield(this), details = getString(R.string.audio_focus_auto_yield_desc)) {
            AirPlayPersistence.saveAudioFocusAutoYield(this, it)
            markReconnectNeeded()
        }
        toggle(dependent, getString(R.string.settings_navigation_prompt_audio_focus),
            getString(R.string.settings_navigation_prompt_audio_focus_short),
            AirPlayPersistence.loadNavigationPromptAudioFocus(this),
            details = getString(R.string.settings_navigation_prompt_audio_focus_description)) {
            AirPlayPersistence.saveNavigationPromptAudioFocus(this, it)
            markReconnectNeeded()
        }
        parent.addView(dependent)
    }


    /** The folding groups of the Connection page; automatic and wireless start open, the rest folded. */
    private enum class ConnectionGroup(val title: Int, val summary: Int, val icon: Int) {
        AUTOMATIC(R.string.automatic_connection, R.string.settings_connection_group_automatic_summary,
            R.drawable.ic_dp_automation),
        REPAIR(R.string.settings_connection_repair, R.string.settings_connection_repair_note, R.drawable.ic_dp_controls),
        WIRELESS(R.string.settings_connection_group_wireless, R.string.settings_connection_group_wireless_summary,
            R.drawable.ic_dp_connection),
        USB(R.string.settings_connection_group_usb, R.string.settings_connection_group_usb_summary, R.drawable.ic_dp_usb),
        HELP(R.string.permissions_and_connection_help, R.string.settings_connection_group_help_summary,
            R.drawable.ic_dp_permissions),
    }

    private val expandedConnectionGroups = mutableSetOf(ConnectionGroup.AUTOMATIC, ConnectionGroup.WIRELESS)

    /**
     * A folding group of cards: a header row with a chevron, and the cards [build] adds under it. The header
     * is left out when no card of the group is on this page. Folding keeps the cards in the view tree, so
     * Search still finds them; [openSearchResult] opens a folded group.
     */
    private fun connectionGroup(parent: LinearLayout, group: ConnectionGroup, build: (LinearLayout) -> Unit) {
        val body = column().apply { tag = group }
        build(body)
        if (body.childCount == 0) return
        // Open, the group is one card and each of its cards a pale blue plate inside it (variant П2, 2026-12-15).
        val parts = (0 until body.childCount).map { body.getChildAt(it) }
        parts.forEachIndexed { index, part ->
            part.background = rounded(RAIL_SELECTED, RAIL_SELECTED_BORDER)
            (part.layoutParams as? LinearLayout.LayoutParams)?.let {
                it.topMargin = if (index > 0) dp(CONTROL_GAP_DP) else 0
                it.bottomMargin = 0
            }
        }
        val frame = column()
        val title = getString(group.title)
        searchIndexSink?.add(title)
        var expanded = group in expandedConnectionGroups
        val chevron = ImageView(this).apply {
            setImageResource(R.drawable.ic_dp_chevron)
            imageTintList = ColorStateList.valueOf(ACCENT)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val header = row().apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(CONTROL_HEIGHT_DP)
            setPadding(dp(SETTINGS_CARD_PADDING_DP), 0, dp(SETTINGS_CARD_PADDING_DP), 0)
            isClickable = true
            isFocusable = true
            contentDescription = title
        }
        header.addView(ImageView(this).apply {
            setImageResource(group.icon)
            imageTintList = ColorStateList.valueOf(ACCENT)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginEnd = dp(SETTINGS_BLOCK_GAP_DP) })
        header.addView(column().apply {
            setPadding(0, dp(SETTINGS_NOTE_GAP_DP), 0, dp(SETTINGS_NOTE_GAP_DP))
            addView(label(title, 22, TEXT, true))
            addView(label(getString(group.summary), 14, MUTED))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(chevron, LinearLayout.LayoutParams(dp(24), dp(24)))
        fun show() {
            body.visibility = if (expanded) View.VISIBLE else View.GONE
            frame.background = if (expanded) rounded(SURFACE, BORDER) else null
            header.background = if (expanded) null else rounded(SURFACE, BORDER)
            chevron.rotation = if (expanded) 90f else 0f
            androidx.core.view.ViewCompat.setStateDescription(header,
                getString(if (expanded) R.string.settings_group_expanded else R.string.settings_group_collapsed))
        }
        header.setOnClickListener {
            expanded = !expanded
            if (expanded) expandedConnectionGroups += group else expandedConnectionGroups -= group
            show()
        }
        show()
        frame.addView(header, LinearLayout.LayoutParams(-1, -2))
        val inset = dp(CONTROL_GAP_DP)
        frame.addView(body, LinearLayout.LayoutParams(-1, -2).apply {
            marginStart = inset; marginEnd = inset; bottomMargin = inset
        })
        parent.addView(frame, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(SETTINGS_BLOCK_GAP_DP) })
    }

    /** The CH341 bridge that carries an MFi chip, as [CarPlayHostActivity] opens it. */
    private fun ch341Attached(): Boolean = runCatching {
        getSystemService(android.hardware.usb.UsbManager::class.java)?.deviceList?.values
            ?.any { it.vendorId == 0x1a86 && it.productId == 0x5512 } == true
    }.getOrDefault(false)

    /** Expert targets set elsewhere (remote signing) are not shown here, so this never overwrites them. */
    private fun mfiChoiceNeeded(): Boolean = when (AirPlayPersistence.loadMfiTarget(this)) {
        MfiTarget.USB_CH341 -> true
        MfiTarget.LOCAL -> ch341Attached()
        else -> false
    }

    private fun saveMfiTarget(target: MfiTarget) {
        AirPlayPersistence.saveMfiTarget(this, target)
        setupError = runCatching { DiPlayBootstrap.ensure(this, target) }.exceptionOrNull()?.let {
            android.util.Log.e("DiPlaySetup", "CarPlay authentication could not be loaded", it)
            getString(R.string.setup_error_auth)
        }
        render()
    }

    private fun filteredSection(
        parent: LinearLayout,
        key: SettingsSection,
        title: String,
        icon: Int? = null,
        build: (LinearLayout) -> Unit,
    ) {
        if (settingsSectionFilter?.contains(key) == false) return
        if (key in SettingsInformationArchitecture.hiddenFor(carMake())) return
        section(parent, title, icon, build)
    }
    /**
     * The dashboard map switch. The iPhone learns of the second display when it connects, so turning the map
     * on waits for the next connection (the host opens no window for a stream the session lacks). Off hides the
     * centre card at once; on a Geely head unit it also closes the map window and stops the session's map, and the
     * host leaves that stream without a surface. Another cluster keeps its presentation until the host resumes,
     * so there off waits for the next connection as well.
     */
    private fun saveClusterMap(on: Boolean, reason: String? = null) {
        logSettingChange(ExperimentKeys.CLUSTER_MAP, on, reason)
        AirPlayPersistence.saveClusterMapEnabled(this, on)
        // The centre card shows the map's stream on every car; with the setting off nothing shows it again.
        if (!on) CenterMapOverlay.hide()
        if (!on && GeelyClusterMap.available(this)) GeelyClusterMap.closeForSettingOff() else markReconnectNeeded()
        render()
    }

    private fun showDetails(title: String?, text: String) = showDetailsDialog(title, text)

    /** The same gap for every note under a button or a row of them, so it reads as that button's note (2026-12-15). */
    private fun placeUnderControl(note: View) {
        note.setPadding(note.paddingLeft, dp(NOTE_AIR_DP), note.paddingRight, dp(NOTE_AIR_DP))
        // A note with an "i" button: the button is taller than one text line and pushed the text down. Let it
        // overhang the line instead; the padding has room for it.
        if (note is LinearLayout && note.childCount == 2) {
            note.clipToPadding = false
            val text = note.getChildAt(0)
            text.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
            (note.getChildAt(1).layoutParams as LinearLayout.LayoutParams).apply {
                val overhang = (height - text.measuredHeight).coerceAtLeast(0)
                topMargin = -(overhang / 2)
                bottomMargin = -(overhang - overhang / 2)
            }
        }
    }

    /** A note cut to one line; [details] opens from its "i" button, as on a switch row. */
    private fun detailedNote(short: String, details: String, size: Int): LinearLayout = LinearLayout(this).apply {
        tag = DETAILED_NOTE
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(label(short, size, MUTED), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val theme = SettingsTheme.card(palette)
        val button = SettingsWidgets.detailsButtonSize(this@DiPlayActivity, theme)
        addView(SettingsWidgets.createDetailsButton(this@DiPlayActivity, theme, getString(R.string.settings_more_details)) {
            showDetails(null, details)
        }, LinearLayout.LayoutParams(button, button).apply { marginStart = dp(NOTE_ATTACH_GAP_DP) })
    }

    /** [details]: a longer explanation behind an "i" button, so [description] can stay one line. */
    private fun toggle(parent: LinearLayout, title: String, description: String, value: Boolean, enabled: Boolean = true,
        details: String? = null, save: (Boolean) -> Unit): Switch {
        searchIndexSink?.add(title)
        val result = SettingsWidgets.createSwitchRow(
            context = this,
            label = title,
            description = description,
            checked = value,
            theme = SettingsTheme.card(palette),
            contentDescription = title,
            enabled = enabled,
            onDetails = details?.let { text -> { showDetails(title, text) } },
            detailsDescription = getString(R.string.settings_more_details),
            onChanged = save,
        )
        parent.addView(result.rowView)
        return result.switch
    }

    /** Music buffer for one transport. A change waits for the next connection only when the session uses that transport. */
    private fun musicBufferChoice(card: LinearLayout, wireless: Boolean) {
        val buffer = com.shilapi.xcertplay.media.MediaAudioBuffer
        val presets = if (wireless) buffer.wirelessPresets else buffer.wiredPresets
        val labels = presets.map { millis ->
            when (millis) {
                buffer.DEFAULT_MILLIS -> getString(R.string.s_300_ms_default)
                buffer.MOST_STABLE_MILLIS -> getString(R.string.s_1000_ms_most_stable)
                else -> getString(R.string.settings_music_buffer_ms, millis)
            }
        }
        val title = getString(if (wireless) R.string.settings_music_buffer_wireless else R.string.settings_music_buffer_wired)
        val sessionTransport = AirPlayPersistence.loadWirelessEnabled(this) == wireless
        choice(card, title, labels,
            presets.indexOf(AirPlayPersistence.loadMediaBufferMillis(this, wireless)).coerceAtLeast(0),
            nextConnection = sessionTransport) {
            AirPlayPersistence.saveMediaBufferMillis(this, wireless, presets[it])
        }
    }

    /** Where MConfig+ 49 sets the SRC key to open the map, as its own menus name it, and the commands DiPlay takes. */
    private fun showClusterMapHowTo() {
        // Which place the key opens now comes first: with the HUD chosen, the cluster stayed empty (2026-12-23).
        val place = getString(when {
            !GeelyClusterMap.hudMode(this) -> R.string.settings_cluster_map_howto_on_cluster
            GeelyClusterMap.hudKeyMoves(this) -> R.string.settings_cluster_map_howto_moves
            else -> R.string.settings_cluster_map_howto_on_hud
        })
        val dialog = appDialogBuilder()
            .setTitle(getString(R.string.settings_cluster_map_howto))
            .setMessage(place + "\n\n" + getString(R.string.settings_cluster_map_howto_message,
                GeelyClusterMap.ACTION_SHOW, GeelyClusterMap.ACTION_HIDE, GeelyClusterMap.ACTION_TOGGLE, packageName,
                GeelyClusterMap.STOCK_KEY_COMMAND))
            .setPositiveButton(getString(R.string.settings_cluster_map_howto_try)) { _, _ ->
                SessionLogLines.append(applicationContext, "Cluster map: open or close asked from the how-to")
                GeelyClusterMap.toggle()
            }
            .setNegativeButton(getString(R.string.close), null)
            .show()
        // The commands are typed into MConfig+ on the same screen: copying beats retyping them.
        dialog.findViewById<TextView>(android.R.id.message)?.setTextIsSelectable(true)
    }

    private fun turnHintLabel(mode: TurnHintMode): Int = when (mode) {
        TurnHintMode.AUTO -> R.string.settings_turn_hints_auto
        TurnHintMode.ALWAYS -> R.string.settings_turn_hints_always
        TurnHintMode.OFF -> R.string.settings_turn_hints_off
    }

    /** [nextConnection]: the choice takes effect only in a new session, so a change shows the reconnect bar. */
    private fun choice(parent: LinearLayout, title: String, options: List<String>, current: Int, nextConnection: Boolean = true,
        enabled: Boolean = true, shown: List<String> = options, pictures: () -> List<Drawable> = ::emptyList, save: (Int) -> Unit) {
        var selection = current
        val button = button("$title · ${shown[selection]}", false) {}.apply { isEnabled = enabled }
        button.setOnClickListener {
            var pendingSelection = selection
            val pick = DialogInterface.OnClickListener { _, index -> pendingSelection = index }
            val drawn = pictures()
            appDialogBuilder().setTitle(title).apply {
                if (drawn.isEmpty()) setSingleChoiceItems(options.toTypedArray(), selection, pick)
                else setSingleChoiceItems(pictureChoices(context, options, drawn), selection, pick)
            }
                .setPositiveButton(getString(R.string.save)) { _, _ ->
                    if (pendingSelection != selection) {
                        selection = pendingSelection
                        save(selection)
                        button.text = "$title · ${shown[selection]}"
                        if (nextConnection) markReconnectNeeded()
                    }
                }.setNegativeButton(getString(R.string.cancel), null).show()
        }
        parent.addView(button, matchButton(0, 60)); parent.addView(space(12))
    }

    /** As wide as the list, which in some dialogs lets a row be as narrow as its text: the pictures stay in one column. */
    private class PictureChoice(context: Context) : CheckedTextView(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) = super.onMeasure(
            if (MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.AT_MOST) widthMeasureSpec
            else MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY), heightMeasureSpec)
    }

    private val choicePictureBeside get() = resources.configuration.screenWidthDp >= CHOICE_PICTURE_BESIDE_MIN_DP

    /** A choice's options with a picture each: beside the text, on a narrow screen under it. */
    private fun pictureChoices(themed: Context, options: List<String>, pictures: List<Drawable>) =
        object : ArrayAdapter<String>(themed, 0, options) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val radio = themed.obtainStyledAttributes(intArrayOf(android.R.attr.listChoiceIndicatorSingle))
                    .run { getDrawable(0).also { recycle() } }
                val picture = pictures[position]
                return (convertView as? PictureChoice ?: PictureChoice(themed)).apply {
                    text = options[position]
                    textSize = 18f
                    setTextColor(TEXT)
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(SETTINGS_CARD_PADDING_DP), dp(CONTROL_GAP_DP), dp(SETTINGS_CARD_PADDING_DP), dp(CONTROL_GAP_DP))
                    compoundDrawablePadding = dp(SETTINGS_CONTROL_INSET_DP)
                    // The list measures a row before it is in the list, where a start or end drawable has no side yet.
                    layoutDirection = resources.configuration.layoutDirection
                    if (choicePictureBeside) setCompoundDrawablesRelativeWithIntrinsicBounds(radio, null, picture, null)
                    else setCompoundDrawablesRelativeWithIntrinsicBounds(radio, null, null, picture)
                }
            }
        }

    private fun card() = column().apply {
        background = rounded(SURFACE, BORDER)
        val padding = dp(SETTINGS_CARD_PADDING_DP)
        setPadding(padding, padding, padding, padding)
    }
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(-1, -2) }
    private fun row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; layoutParams = LinearLayout.LayoutParams(-1, -2) }
    private class SettingsSearchEditText(context: android.content.Context) : EditText(context) {
        private val glyphBounds = android.graphics.Rect()
        private var measuredHint: String? = null
        private var measuredHintHeight = -1
        private var measuredHintTextSize = -1f
        private var measuredHintBaseline = 0

        override fun onDraw(canvas: android.graphics.Canvas) {
            val value: CharSequence = if (text.isNullOrEmpty()) hint ?: "" else text
            val drawingBaseline = if (text.isNullOrEmpty() && value.isNotEmpty()) hintBaseline(value) else baseline
            val offset = if (baseline >= 0) {
                val contentCentre = paddingTop + (height - paddingTop - paddingBottom) / 2f
                contentCentre - alignedTextCentreY(this, value, glyphBounds, drawingBaseline)
            } else 0f
            // Text, selection and cursor move together.
            val checkpoint = canvas.save()
            canvas.translate(0f, offset)
            super.onDraw(canvas)
            canvas.restoreToCount(checkpoint)
        }

        /**
         * TextView.baseline describes the editable layout, even while it draws a hint, and a hint in
         * a fallback font can sit differently. Measured once per hint, height and text size rather
         * than on every frame of the blinking cursor.
         */
        private fun hintBaseline(value: CharSequence): Int {
            if (value.toString() != measuredHint || height != measuredHintHeight || paint.textSize != measuredHintTextSize) {
                // The editor scrolls horizontally rather than wrapping: lay the hint out on one line.
                val hintWidth = maxOf(
                    (width - compoundPaddingLeft - compoundPaddingRight).coerceAtLeast(1),
                    kotlin.math.ceil(android.text.Layout.getDesiredWidth(value, paint).toDouble()).toInt(),
                )
                val hintLayout = android.text.StaticLayout.Builder.obtain(value, 0, value.length, paint, hintWidth)
                    .setMaxLines(1).setIncludePad(includeFontPadding).apply {
                        if (Build.VERSION.SDK_INT >= 28) setUseLineSpacingFromFallbacks(isFallbackLineSpacing)
                    }.build()
                measuredHintBaseline = extendedPaddingTop +
                    ((height - extendedPaddingTop - extendedPaddingBottom - hintLayout.height).coerceAtLeast(0) / 2) +
                    hintLayout.getLineBaseline(0)
                measuredHint = value.toString()
                measuredHintHeight = height
                measuredHintTextSize = paint.textSize
            }
            return measuredHintBaseline
        }
    }

    private class HeaderTitleView(context: android.content.Context) : TextView(context) {
        private val glyphBounds = android.graphics.Rect()

        override fun onDraw(canvas: android.graphics.Canvas) {
            val value = text.toString()
            paint.getTextBounds(value, 0, value.length, glyphBounds)
            val checkpoint = canvas.save()
            if (layout?.lineCount == 1 && !glyphBounds.isEmpty && baseline >= 0) {
                val textCentre = alignedTextCentreY(this, value, glyphBounds)
                val contentCentre = paddingTop + (height - paddingTop - paddingBottom) / 2f
                canvas.translate(0f, contentCentre - textCentre)
            }
            super.onDraw(canvas)
            canvas.restoreToCount(checkpoint)
        }
    }

    private fun label(value: String, size: Int, color: Int, bold: Boolean = false, centreGlyphs: Boolean = false) =
        (if (centreGlyphs) HeaderTitleView(this) else TextView(this)).apply {
        text = value; textSize = size.toFloat(); setTextColor(color); gravity = Gravity.CENTER_VERTICAL
        typeface = if (bold) Typeface.create("sans-serif-medium", Typeface.NORMAL) else Typeface.create("sans-serif", Typeface.NORMAL)
        setLineSpacing(dp(3).toFloat(), 1f)
    }
    private fun headerIconSize(compact: Boolean) = dp(if (compact) 20 else 24)

    private fun headerButton(title: String, icon: Int, compact: Boolean, click: () -> Unit) = button(title, false, click).apply {
        alignVisibleGlyphs = false
        if (compact) textSize = 16f
        includeFontPadding = false
        setTextColor(TEXT)
        setSingleLine(true)
        gravity = Gravity.CENTER
        val iconSize = headerIconSize(compact)
        val drawable = getDrawable(icon)?.mutate()?.apply {
            setTint(TEXT)
            setBounds(0, 0, iconSize, iconSize)
        }
        setCompoundDrawablesRelative(drawable, null, null, null)
        compoundDrawablePadding = dp(8)
        doOnLayout {
            // Use the same text alignment reference as other buttons in this locale.
            if (baseline >= 0 && text.isNotEmpty()) {
                val glyphCentre = textAlignmentCentreY()
                val drawableCentre = paddingTop + (height - paddingTop - paddingBottom) / 2f
                val offset = (glyphCentre - drawableCentre).roundToInt()
                drawable?.setBounds(0, offset, iconSize, iconSize + offset)
                // Move the aligned icon/text group to the button's visual centre.
                contentOffsetY = drawableCentre - glyphCentre
                invalidate()
            }
        }
    }

    private fun layoutCornerRadius(): Float {
        val compact = isCompactLayout && (page != "settings" || !SettingsLayoutPreferences.isActive(this))
        return dp(if (compact) 44 else 52) * 20f / 56
    }

    private fun buttonShape(color: Int, stroke: Int, heightPx: Int = 0) = rounded(color, stroke).apply {
        cornerRadius = if (heightPx > 0) minOf(dp(24).toFloat(), heightPx * 20f / 56) else layoutCornerRadius()
    }

    private fun buttonFocusRing() = focusRing(
        (layoutCornerRadius() / resources.displayMetrics.density).roundToInt(),
    )

    private fun button(title: String, primary: Boolean, click: () -> Unit) = SettingButton(this, MUTED, ACCENT).apply {
        isAllCaps = false; textSize = 18f; setTextColor(if (primary) ON_ACCENT else TEXT)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        background = android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(RIPPLE), buttonShape(if (primary) ACCENT else BUTTON, if (primary) ACCENT else BORDER), null)
        setPadding(dp(16), 0, dp(16), 0); minHeight = dp(56); stateListAnimator = null
        compoundDrawablePadding = dp(12)
        foreground = buttonFocusRing()
        text = title
        searchIndexSink?.add(title.substringBefore(VALUE_SEPARATOR))
        setOnClickListener { click() }
        doOnLayout {
            val shape = buttonShape(if (primary) ACCENT else BUTTON, if (primary) ACCENT else BORDER, height)
            background = android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(RIPPLE), shape, null)
            foreground = focusRing((shape.cornerRadius / resources.displayMetrics.density).roundToInt())
        }
    }

    /** A pale red fill for a control that ends something (Disconnect, Exit); same shape and height as its row. */
    private fun View.paleDanger() {
        val fill = androidx.core.graphics.ColorUtils.blendARGB(BUTTON, palette.danger, 0.35f)
        val stroke = androidx.core.graphics.ColorUtils.blendARGB(BORDER, palette.danger, 0.6f)
        fillShape(fill, stroke)
    }

    private fun View.fillShape(fill: Int, stroke: Int) {
        background = android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(RIPPLE), buttonShape(fill, stroke), null)
        // button() sets its own shape at first layout; this runs after it. Icon buttons keep a fixed radius.
        if (this is Button) doOnLayout {
            background = android.graphics.drawable.RippleDrawable(
                ColorStateList.valueOf(RIPPLE), buttonShape(fill, stroke, height), null)
        }
    }

    private fun iconButton(icon: Int, description: String, click: () -> Unit) = ImageButton(this).apply {
        setImageResource(icon)
        imageTintList = ColorStateList.valueOf(ACCENT)
        contentDescription = description
        scaleType = ImageView.ScaleType.CENTER
        setPadding(dp(12), dp(12), dp(12), dp(12))
        minimumWidth = dp(48)
        minimumHeight = dp(48)
        stateListAnimator = null
        background = android.graphics.drawable.RippleDrawable(
            ColorStateList.valueOf(RIPPLE),
            buttonShape(BUTTON, BORDER),
            null,
        )
        foreground = buttonFocusRing()
        setOnClickListener { click() }
    }

    // For an action whose label happens to contain the separator, such as "Turn on … · ADB".
    private fun actionButton(title: String, primary: Boolean, click: () -> Unit) =
        button(title, primary, click).apply { action = true; text = title }

    /**
     * Text in the "Title · Value" form opens a choice, so it reads as a setting row:
     * start-aligned, muted value, chevron. Any other text stays a centred action button.
     * The plain text is unchanged, so callers and tests keep matching "Title · Value".
     */
    private class SettingButton(
        context: android.content.Context,
        private val muted: Int,
        private val accent: Int,
    ) : Button(context) {
        var action = false
        var contentOffsetY = 0f
        var alignVisibleGlyphs = true
        private val glyphBounds = android.graphics.Rect()

        fun textAlignmentCentreY(): Float {
            return alignedTextCentreY(this, text, glyphBounds)
        }

        override fun onDraw(canvas: android.graphics.Canvas) {
            var offset = contentOffsetY
            if (alignVisibleGlyphs) {
                offset = 0f
                // Wrapped labels keep Android's multiline layout. Measure single-line labels
                // on every draw so changing a setting value also updates its visual centre.
                if (layout?.lineCount == 1 && baseline >= 0) {
                    val textCentre = textAlignmentCentreY()
                    val contentCentre = paddingTop + (height - paddingTop - paddingBottom) / 2f
                    offset = contentCentre - textCentre
                }
                // The chevron is already centred by TextView; compensate for the text shift.
                compoundDrawablesRelative.filterNotNull().forEach { drawable ->
                    val bounds = drawable.bounds
                    val top = -offset.roundToInt()
                    drawable.setBounds(bounds.left, top, bounds.right, top + bounds.height())
                }
            }
            val checkpoint = canvas.save()
            canvas.translate(0f, offset)
            super.onDraw(canvas)
            canvas.restoreToCount(checkpoint)
        }

        override fun setText(text: CharSequence?, type: BufferType?) {
            val split = if (action) -1 else text?.indexOf(VALUE_SEPARATOR) ?: -1
            if (text == null || split <= 0) {
                super.setText(text, type)
                gravity = Gravity.CENTER
                setCompoundDrawablesRelative(null, null, null, null)
                return
            }
            val styled = android.text.SpannableString(text).apply {
                setSpan(android.text.style.ForegroundColorSpan(muted), split, text.length,
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            super.setText(styled, BufferType.SPANNABLE)
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            setCompoundDrawablesRelativeWithIntrinsicBounds(null, null,
                context.getDrawable(R.drawable.ic_dp_chevron)?.mutate()?.apply { setTint(accent) }, null)
        }
    }
    // Remote and D-pad users need to see where they are; touch mode never shows it.
    private fun focusRing(radiusDp: Int = 20) = android.graphics.drawable.StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), GradientDrawable().apply {
            setColor(Color.TRANSPARENT); cornerRadius = dp(radiusDp).toFloat(); setStroke(dp(3), FOCUS_RING)
        })
    }

    private fun rounded(color: Int, stroke: Int) = GradientDrawable().apply { setColor(color); cornerRadius = layoutCornerRadius() * 1.35f; setStroke(dp(1), stroke) }
    private fun matchButton(top: Int = 0, height: Int = 68) = LinearLayout.LayoutParams(-1, dp(height)).apply { topMargin = dp(top) }
    private fun space(height: Int) = View(this).apply { layoutParams = LinearLayout.LayoutParams(1, dp(height)); tag = SPACER }

    /**
     * The one-line explanation under a choice row: same 16 dp inset as the control's text so the two
     * line up, and a bottom gap so the note does not touch the control below it.
     */
    private fun choiceNote(value: String) = label(value, 13, MUTED).apply {
        setPadding(
            dp(SETTINGS_CONTROL_INSET_DP), 0,
            dp(SETTINGS_CONTROL_INSET_DP), dp(SETTINGS_NOTE_GAP_DP),
        )
    }

    /**
     * One vertical rhythm for every card, whatever margins each control builder chose:
     * buttons are one height with one gap, a note under a button closes its group with a larger gap,
     * and the last item adds nothing to the card's own padding.
     */
    private fun normalizeSpacing(container: LinearLayout, isCard: Boolean = true) {
        if (container.orientation != LinearLayout.VERTICAL) return
        for (i in container.childCount - 1 downTo 0) {
            if (container.getChildAt(i).tag == SPACER) container.removeViewAt(i)
        }
        fun isNote(view: View?) = view is TextView && view !is Button
        fun isToggleRow(view: View?) = view is LinearLayout && view.orientation == LinearLayout.HORIZONTAL &&
            (0 until view.childCount).any { view.getChildAt(it) is Switch }
        fun isButtons(view: View?) = view is Button || view is LinearLayout && view.childCount > 0 &&
            view.orientation == LinearLayout.HORIZONTAL && !isToggleRow(view) &&
            (0 until view.childCount).all { view.getChildAt(it).let { child -> child is Button || child.tag == SPACER } }
        fun isControl(view: View?) = isButtons(view) || isToggleRow(view)
        // A note with an "i" button brings its own gap to the control above it, see [placeUnderControl].
        fun gapAfterControl(control: View, next: View?) = when {
            next?.tag == DETAILED_NOTE -> 0
            isNote(next) -> if (isButtons(control)) NOTE_AIR_DP else NOTE_ATTACH_GAP_DP
            else -> CONTROL_GAP_DP
        }
        var previous: View? = null
        var last: View? = null
        var noteOf: View? = null
        for (i in 0 until container.childCount) {
            val child = container.getChildAt(i)
            val next = container.getChildAt(i + 1)
            val lp = child.layoutParams as? LinearLayout.LayoutParams ?: continue
            when {
                child is Button -> {
                    lp.height = dp(CONTROL_HEIGHT_DP); lp.topMargin = 0
                    lp.bottomMargin = dp(gapAfterControl(child, next))
                }
                // Toggle rows carried their own vertical padding, which doubled the gap after a button.
                isToggleRow(child) -> {
                    child.setPadding(child.paddingLeft, 0, child.paddingRight, 0)
                    lp.topMargin = 0
                    lp.bottomMargin = dp(gapAfterControl(child, next))
                }
                isButtons(child) -> { lp.topMargin = 0; lp.bottomMargin = dp(gapAfterControl(child, next)) }
                child.tag == DETAILED_NOTE && isControl(previous) -> {
                    placeUnderControl(child)
                    lp.topMargin = 0; lp.bottomMargin = dp(CONTROL_GAP_DP)
                }
                child is TextView -> {
                    if (!isNote(previous)) noteOf = previous?.takeIf(::isControl)
                    child.setPadding(child.paddingLeft, 0, child.paddingRight, 0)
                    lp.topMargin = 0
                    // Lines of one note stay together; the gap after the last line closes the group.
                    lp.bottomMargin = dp(when {
                        isNote(next) -> NOTE_LINE_GAP_DP
                        isButtons(noteOf) -> NOTE_AIR_DP + CONTROL_GAP_DP
                        noteOf != null -> GROUP_GAP_DP
                        else -> CONTROL_GAP_DP
                    })
                }
                child is LinearLayout && child.orientation == LinearLayout.VERTICAL -> {
                    normalizeSpacing(child, isCard = false)
                    lp.topMargin = 0; lp.bottomMargin = 0
                }
                // Any other row (an icon preview, a status line) gets the same gap; the card heading keeps its padding.
                i > 0 || !isCard -> { lp.topMargin = 0; lp.bottomMargin = dp(CONTROL_GAP_DP) }
            }
            child.layoutParams = lp
            if (child.visibility != View.GONE) last = child
            previous = child
        }
        // A nested group keeps its trailing gap so it does not touch the control after it.
        if (isCard && !(last is LinearLayout && last.orientation == LinearLayout.VERTICAL)) {
            // A note with an "i" button keeps the padding its button overhangs into, so that goes over the card's own.
            val air = when (last?.tag) {
                DETAILED_NOTE -> last.paddingBottom
                NOTES_ROW -> dp(NOTE_AIR_DP)
                else -> 0
            }
            if (air > 0) container.clipToPadding = false
            (last?.layoutParams as? LinearLayout.LayoutParams)?.let { it.bottomMargin = -air; last.layoutParams = it }
        }
    }
    // Rounded, not truncated: below 160 dpi dp(1) became 0 and every border vanished.
    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

    private fun startAppearanceUpdates() {
        appearanceUpdatesResumed = true
        appearanceObserverRemoval?.invoke()
        appearanceObserverRemoval = AppAppearanceRuntime.observeHost {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                checkForAppearanceChange()
            } else {
                handler.post { if (appearanceUpdatesResumed) checkForAppearanceChange() }
            }
        }
        handler.removeCallbacks(appearancePoll)
        handler.post(appearancePoll)
        applyPendingAppearanceRender()
    }

    private fun checkForAppearanceChange() {
        if (refreshAppearance()) {
            requestAppearanceRender()
        }
    }

    private fun requestAppearanceRender(focusAppearanceButton: Boolean = false) {
        appearanceRenderPending = true
        appearanceButtonFocusPending = appearanceButtonFocusPending || focusAppearanceButton
        if (!appearanceUpdatesResumed || shouldDeferAppearanceRender(
                windowKeyLearning = windowLearning != null,
                serviceKeyLearning = WheelKeyService.isLearning(),
            )
        ) return
        appearanceRenderPending = false
        val restoreAppearanceButton = appearanceButtonFocusPending
        appearanceButtonFocusPending = false
        render(
            appearanceOnly = true,
            preferredFocusTag = APPEARANCE_BUTTON_TAG.takeIf { restoreAppearanceButton },
        )
        refitHudWindowEditor()
    }

    private fun applyPendingAppearanceRender() {
        if (!appearanceRenderPending) return
        handler.post {
            if (appearanceRenderPending && appearanceUpdatesResumed &&
                !shouldDeferAppearanceRender(
                    windowKeyLearning = windowLearning != null,
                    serviceKeyLearning = WheelKeyService.isLearning(),
                )
            ) {
                requestAppearanceRender()
            }
        }
    }

    private fun refreshAppearance(): Boolean {
        val resolved = resolveAppNightNow()
        if (resolved == appNight && palette === DiPlayPalette.of(resolved)) return false
        appNight = resolved
        palette = DiPlayPalette.of(resolved)
        return true
    }

    // The system draws the next launch's starting window before any app code runs. API 33 is the first
    // release that lets the app choose it; older head units keep the dark frame. Auto stays dark: the time
    // of the next launch is unknown, and a dark frame in daylight is safer than a bright frame at night.
    private fun rememberLaunchAppearance() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val light = AirPlayPersistence.loadAppAppearance(this) == AppAppearance.LIGHT
        splashScreen.setSplashScreenTheme(if (light) R.style.Theme_Xcertplay_Light else R.style.Theme_Xcertplay)
    }

    private fun applyWindowAppearance() {
        window.setBackgroundDrawable(ColorDrawable(palette.background))
        window.statusBarColor = palette.systemBar
        window.navigationBarColor = palette.systemBar
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = palette.systemBarIconsAreDark
            isAppearanceLightNavigationBars = palette.systemBarIconsAreDark
        }
        applyFullscreenMode()
    }

    private val BG get() = palette.background
    private val SURFACE get() = palette.surface
    private val BUTTON get() = palette.button
    private val BORDER get() = palette.outline
    private val ACCENT get() = palette.accent
    private val ON_ACCENT get() = palette.onAccent
    private val RAIL_SELECTED get() = palette.railSelected
    private val RAIL_SELECTED_BORDER get() = palette.railSelectedOutline
    private val TEXT get() = palette.primaryText
    private val MUTED get() = palette.secondaryText
    private val WARNING get() = palette.warning
    private val READY get() = palette.success
    private val RIPPLE get() = palette.ripple
    private val FOCUS_RING get() = palette.focusRing

    companion object {
        /** pm install of DiPlay takes well under this on the KX11. */
        private const val QUIET_INSTALL_WATCH_SECONDS = 180

        private fun alignedTextCentreY(
            view: TextView,
            text: CharSequence,
            bounds: android.graphics.Rect,
            drawingBaseline: Int = view.baseline,
        ): Float {
            if (usesChineseGlyphAlignment(view.resources.configuration.locales[0].language, text)) {
                val value = text.toString()
                view.paint.getTextBounds(value, 0, value.length, bounds)
                return drawingBaseline + (bounds.top + bounds.bottom) / 2f
            }
            // Keep the baseline stable when labels contain descenders or accents.
            val metrics = view.paint.fontMetrics
            return drawingBaseline + (metrics.ascent + metrics.descent) / 2f
        }

        private fun usesChineseGlyphAlignment(language: String, text: CharSequence): Boolean {
            return language == "zh" && text.isNotBlank() &&
                text.none { it in 'A'..'Z' || it in 'a'..'z' }
        }

        // Any app can start this exported activity, so an intent may only open pages that do nothing on their own.
        // "backup" is absent: it starts a network server and only a driver tap may open it.
        private val INTENT_PAGES = setOf("home", "settings", "connection", "setup", "wireless-recovery")

        private fun requestedPage(intent: Intent): String? = intent.getStringExtra("page")?.takeIf { it in INTENT_PAGES }

        internal fun isLauncherIntent(intent: Intent): Boolean =
            intent.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_LAUNCHER) &&
                !intent.hasExtra("page")

        private const val VEHICLE_VALIDATION_RETRY_MILLIS = 500L

        private const val ADB_KEY_SAVE_WAIT_MILLIS = 500L
        private const val REPORT_VIEW_MAX_CHARS = 200_000
        private const val REPORT_HEAD_MAX_CHARS = 20_000
        private const val APPEARANCE_POLL_MILLIS = 2_000L
        private const val APPEARANCE_BUTTON_TAG = "app_appearance_button"
        private const val LANGUAGE_BUTTON_TAG = "app_language_button"
        private const val OVERVIEW_TILE_HEIGHT_DP = 150
        private const val UPDATE_BAR_TAG = "update_bar"
        private const val HOTSPOT_BAND_BAR_TAG = "hotspot_band_bar"
        private const val HOTSPOT_BAND_SLOT_TAG = "hotspot_band_slot"
        private const val UPDATE_BAR_STATUS_TAG = "update_bar_status"
        /** About eight lines of notes: the page below the bar stays in view on the 656 px high car screen. */
        private const val UPDATE_WINDOW_TAG = "update_window"
        private const val UPDATE_WINDOW_STATUS_TAG = "update_window_status"
        private const val UPDATE_WINDOW_WIDTH_DP = 720
        /** Everything in the window but the changes; they take the rest of the screen's height, within bounds. */
        private const val UPDATE_WINDOW_REST_DP = 280
        /** Half a card of the About page holds "Копировать ссылку" on one line from this window width on. */
        private const val ABOUT_PAIR_MIN_WIDTH_DP = 1300
        private const val AUTHOR_TELEGRAM = "@harms"
        internal const val SUPPORT_URL = "https://pay.cloudtips.ru/p/611907cd"
        private const val SUPPORT_QR_DP = 200
        /** The code stands beside the texts from this window width on, else under them. */
        private const val SUPPORT_ROW_MIN_WIDTH_DP = 840
        private const val CHANGES_WINDOW_TAG = "changes_window"
        /** The window's title, its button and the margins around it. */
        private const val CHANGES_WINDOW_REST_DP = 190
        private const val UPDATE_WINDOW_NOTES_MIN_DP = 72
        private const val UPDATE_WINDOW_NOTES_MAX_DP = 280
        private const val UPDATE_BAR_ONE_ROW_DP = 720
        private const val SETTINGS_SEARCH_BUTTON_TAG = "settings_search_button"
        private const val SETTINGS_HEADER_COMPACT_GAP_DP = 8
        private const val SETTINGS_HEADER_GAP_DP = 12
        private const val SETTINGS_SEARCH_RESULTS_GAP_DP = 6
        private const val SETTINGS_SEARCH_RESULTS_SHORT_HEIGHT_DP = 200
        private const val SETTINGS_SEARCH_RESULTS_HEIGHT_DP = 380
        private const val VALUE_SEPARATOR = " · "
        private const val SEARCH_HIGHLIGHT_MILLIS = 900L
        private const val SPACER = "spacer"
        private const val DETAILED_NOTE = "detailed_note"
        /** Columns of buttons with notes under them, see [sideBySide]. */
        private const val NOTES_ROW = "notes_row"
        private const val CONTROL_HEIGHT_DP = 60
        /** A row of short action buttons that share one line (check, change, restore). */
        private const val SETTINGS_ACTION_ROW_HEIGHT_DP = 46
        private const val CONTROL_GAP_DP = 12
        private const val GROUP_GAP_DP = 20
        private const val NOTE_LINE_GAP_DP = 4
        private const val NOTE_ATTACH_GAP_DP = 6
        private const val ABOUT_NOTES_MAX_DP = 160
        private const val SETTINGS_BLOCK_GAP_DP = 16
        /** Above and below a note under a button or a row of them; [CONTROL_GAP_DP] more before the next control. */
        private const val NOTE_AIR_DP = 16
        /** What the HUD window editor holds besides the picture of the glass. */
        private const val HUD_EDITOR_REST_DP = 300
        /** The same without the map and its sliders. */
        private const val HUD_EDITOR_INFO_REST_DP = 140
        private const val HUD_EDITOR_BUTTON_DP = 56
        /** A picture beside a choice in a dialog: small, two of them and the buttons fit a low screen as well. */
        private const val CHOICE_PICTURE_DP = 240
        private const val CHOICE_PICTURE_BESIDE_MIN_DP = 720
        private const val HUD_EDITOR_GAP_DP = 8
        private const val HUD_EDITOR_PADDING_DP = 16
        private const val HUD_EDITOR_COLUMN_GAP_DP = 24
        private const val HUD_EDITOR_GLASS_MIN_DP = 360
        private const val HUD_EDITOR_HINT = "hud_editor_hint"
        private val HUD_WINDOW_SETTINGS = listOf(R.string.settings_hud_look, R.string.settings_hud_look_zoom,
            R.string.settings_hud_look_cut, R.string.settings_hud_window_x, R.string.settings_hud_window_y,
            R.string.settings_hud_window_width, R.string.settings_hud_window_height, R.string.settings_hud_window_grid,
            R.string.settings_hud_window_reset)
        /** HUD map window steps on display 2: fine enough for the windshield, coarse enough for a finger. */
        private val HUD_POSITION_STEPS_X = (0..1920 step HUD_STEP).toList()
        // Where the finger stops as well: whole steps from the middle of the free band.
        private val HUD_POSITION_STEPS_Y = (HUD_CENTRE_Y % HUD_STEP..1080 step HUD_STEP).toList()
        private val HUD_SIZE_STEPS = (16..1920 step HUD_STEP_SIZE).toList()
        private val HUD_HEIGHT_STEPS = (16..1080 step HUD_STEP_SIZE).toList()
        private val HUD_CUT_STEPS = (0..100 step 5).toList()
        private val DIALS_WIDTH_STEPS = (DialsWindow.MIN_WIDTH..DialsWindow.MAX_WIDTH step 8).toList()
        private val DIALS_Y_STEPS = (0..GeelyClusterMap.CANVAS_HEIGHT - DialsWindow.MIN_HEIGHT step 8).toList()
        private val DIALS_HEIGHT_STEPS = (DialsWindow.MIN_HEIGHT..GeelyClusterMap.CANVAS_HEIGHT step 8).toList()

        /** The step closest to [value], so a window set by MConfig+ in other steps still shows where it is. */
        internal fun nearestStep(steps: List<Int>, value: Int): Int = steps.minByOrNull { kotlin.math.abs(it - value) } ?: value
        /** Inside a card, and a folding group's header so its title lines up with the cards' titles. */
        private const val SETTINGS_CARD_PADDING_DP = 24
        /** The inset a control uses for its text, so a note below it lines up instead of starting at 0. */
        private const val SETTINGS_CONTROL_INSET_DP = 16
        /** Gap between an explanatory note and a control it does not belong to, above or below it. */
        private const val SETTINGS_NOTE_GAP_DP = 12
        /** The rail's count of experiments that are on: a pill as tall as one line of rail text. */
        private const val SETTINGS_BADGE_HEIGHT_DP = 18
        private const val SETTINGS_BADGE_OFFSET_DP = 8
        private const val SETTINGS_BADGE_PADDING_DP = 5
        internal const val EXPERIMENT_COUNT_BADGE_TAG = "experiment_count_badge"
        internal const val EXPERIMENTS_ENABLED_TAG = "experiments_enabled"
        internal const val OVERVIEW_EXPERIMENTS_ON_TAG = "overview_experiments_on"
        internal const val OVERVIEW_SESSION_SUMMARY_TAG = "overview_session_summary"
        internal const val EXPERIMENTS_TURN_OFF_ALL_TAG = "experiments_turn_off_all"
    }
}
