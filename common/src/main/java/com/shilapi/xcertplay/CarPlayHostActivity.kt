package com.shilapi.xcertplay

import com.shilapi.xcertplay.setup.CarMake
import android.Manifest
import android.content.ActivityNotFoundException
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.content.res.Resources
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.TextureView
import android.view.ViewConfiguration
import android.view.ViewTreeObserver
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.shilapi.xcertplay.adb.LocalAdb
import com.shilapi.xcertplay.airplay.CarPlayMediaButton
import com.shilapi.xcertplay.airplay.AirPlayConfig
import com.shilapi.xcertplay.airplay.AirPlayDisplaySettings
import com.shilapi.xcertplay.airplay.AirPlayPhysicalSizeMm
import com.shilapi.xcertplay.airplay.CarPlayDisplayScale
import com.shilapi.xcertplay.airplay.CarPlayUiScale
import com.shilapi.xcertplay.airplay.AirPlayDisplayConfig
import com.shilapi.xcertplay.airplay.AirPlayInsets
import com.shilapi.xcertplay.airplay.AirPlayIdentity
import com.shilapi.xcertplay.airplay.AirPlayIcon
import com.shilapi.xcertplay.airplay.CarPlayClusterDisplay
import com.shilapi.xcertplay.airplay.AirPlaySafeArea
import com.shilapi.xcertplay.airplay.AirPlaySession
import com.shilapi.xcertplay.airplay.AirPlaySessionListener
import com.shilapi.xcertplay.airplay.CarPlayMediaEngine
import com.shilapi.xcertplay.airplay.SafeAreaRect
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.location.AndroidCarPlayLocationProvider
import com.shilapi.xcertplay.media.AndroidMediaSink
import com.shilapi.xcertplay.media.CarPlayTouchMapper
import com.shilapi.xcertplay.media.CarPlayVideoLayout
import com.shilapi.xcertplay.media.MediaAudioBuffer
import com.shilapi.xcertplay.network.CarHotspotSettings
import com.shilapi.xcertplay.network.CarHotspotTethering
import com.shilapi.xcertplay.network.CarPlayBonjour
import com.shilapi.xcertplay.network.CarPlayVpnService
import com.shilapi.xcertplay.orchestration.CarPlayController
import com.shilapi.xcertplay.orchestration.CarPlayRuntimeConfig
import com.shilapi.xcertplay.network.CarHotspotStatus
import com.shilapi.xcertplay.network.WirelessStartupFailure
import com.shilapi.xcertplay.network.WirelessStartupPolicy
import com.shilapi.xcertplay.orchestration.CarPlayStatus
import com.shilapi.xcertplay.orchestration.CarPlayTransport
import com.shilapi.xcertplay.orchestration.ConnectionFailureCause
import com.shilapi.xcertplay.orchestration.ManualHotspotSecurity
import com.shilapi.xcertplay.orchestration.ManualHotspotValidation
import com.shilapi.xcertplay.orchestration.MfiTarget
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode
import com.shilapi.xcertplay.transport.Iap2IdentificationConfig
import com.shilapi.xcertplay.transport.Iap2LocationProvider
import com.shilapi.xcertplay.transport.BluetoothLinkCheck
import com.shilapi.xcertplay.transport.BluetoothRadioCheck
import com.shilapi.xcertplay.transport.IphoneUsbMatcher
import com.shilapi.xcertplay.transport.UsbDeviceId
import com.shilapi.xcertplay.transport.VehicleSpeedLocationProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Full-screen CarPlay host. It renders decoded video through a [TextureView], forwards touch to
 * the active AirPlay session, and drives the complete wired or wireless bring-up through
 * [CarPlayController].
 *
 * Apple devices are discovered by vendor ID; CH341 uses the configured VID/PID below.
 */
open class CarPlayHostActivity : ComponentActivity(), SystemBarsOwner {
    private data class PendingAssignedSiriDoublePress(
        val physicalKey: Triple<Int, Int, Int>,
        val assignedKey: WheelKey,
        val keyCode: Int,
        val session: AirPlaySession,
        val confirmedAtMillis: Long,
        val intervalMillis: Int,
        val triggerDelayMillis: Int,
    )

    private var connectionPanel: View? = null
    private var connectionInstructionsView: TextView? = null
    private var connectionHelpView: TextView? = null
    private var wifiRecoveryButton: View? = null
    private var reconnectAttempts = 0
    private val siriKey = WheelSiriKey()
    private val siriKeyPresses = WheelKeyPresses()
    private val mediaKeyPresses = WheelKeyPresses()
    private var doubleSiriFirstPressWasInCall = false
    private var pendingDoubleSiri: PendingAssignedSiriDoublePress? = null
    private var delayedDoubleSiri: PendingAssignedSiriDoublePress? = null
    private val legacySiriPresses = mutableSetOf<Triple<Int, Int, Int>>()
    private val startupRetryBudget = WirelessStartupRetryBudget()
    private var startupRetryStopped = false
    // The quick retries are used up and the stage line says DiPlay retries once a minute; until the next attempt
    // starts, a later failure of the same attempt (its cleanup) keeps that line.
    private var startupRetrySlow = false
    private var startupRetryButton: View? = null
    private var hotspotActions: View? = null
    private var hotspotAutoButton: TextView? = null
    /** The driver left for the hotspot's or the access screen from here: coming back may connect at once. */
    private var hotspotScreenOpened = false
    private var startupFailureGeneration = -1
    private lateinit var airPlayIdentity: AirPlayIdentity
    private var languagePreferenceAtCreate = AppLocale.SYSTEM

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocale.wrap(newBase))
    }

    // CH341 USB\VID_1A86&PID_5512&REV_0304 is the deployment-supplied bridge identity.
    private fun createRuntimeConfig(): CarPlayRuntimeConfig = CarPlayRuntimeConfig(
        mfiTarget = mfiTarget,
        ch341Devices = if (mfiTarget == MfiTarget.USB_CH341) {
            listOf(UsbDeviceId(0x1a86, 0x5512))
        } else {
            emptyList()
        },
        // The CP latches its I2C address from the RST level at its own power-up, so the host must
        // not pulse RST before discovery. Driving D0 re-latches the part onto the alternate
        // address (0x10), where the accessory certificate is not readable. Leave RST at its
        // hardware pull (VCC -> 0x11) and let the scanner find the part with its certificate.
        // Set this back to 0 to restore the D0 pulse.
        ch341MfiResetGpio = null,
        linuxI2cPath = if (mfiTarget == MfiTarget.I2C) mfiI2cPath.trim() else null,
        remoteMfiServer = remoteMfiServer.trim().takeIf { it.isNotEmpty() },
        remoteMfiToken = remoteMfiToken.takeIf { it.isNotEmpty() },
        identification = Iap2IdentificationConfig(
            name = "DiPlay",
            modelIdentifier = normalizedModel(),
            manufacturer = normalizedManufacturer(),
            serialNumber = "DIPLAY-" + DiPlayBootstrap.deviceId(airPlayIdentity).replace(":", ""),
            firmwareVersion = "0.1.0",
            hardwareVersion = "1.0",
            carPlayUsbInterfaceNumber = 3,
            locationInformationEnabled = locationReportingEnabled,
            vehicleSpeedEnabled = locationReportingEnabled && EcarxWheelSpeed.present(),
        ),
        label = "DiPlay",
        hostName = "diplay-" + DiPlayBootstrap.deviceId(airPlayIdentity).replace(":", "").lowercase(),
        hostMac = DiPlayBootstrap.deviceId(airPlayIdentity).split(":").map { it.toInt(16).toByte() }.toByteArray(),
        wirelessBluetoothDeviceAddress = DiPlayPreferences.phoneAddress(this),
        transport = if (wirelessEnabled) CarPlayTransport.WIRELESS else CarPlayTransport.WIRED,
        wirelessHotspotMode = wirelessHotspotMode,
        wifiP2pPreferredChannel = AirPlayPersistence.loadWifiP2pPreferredChannel(this),
        manualHotspotSsid = manualHotspotSsid,
        manualHotspotPassphrase = manualHotspotPassphrase,
        manualHotspotSecurity = manualHotspotSecurity,
        manualHotspotInterface = manualHotspotInterface,
        existingWifiSsid = existingWifiSsid,
        existingWifiPassphrase = existingWifiPassphrase,
        existingWifiInterface = existingWifiInterface.trim().takeIf { it.isNotEmpty() },
        wirelessIpv4Only = EcarxWheelSpeed.present(),
        wifiClientBesideHotspot = EcarxWheelSpeed.present(),
        locationReportingEnabled = locationReportingEnabled,
        availableCurrentMilliAmps = AirPlayPersistence.loadUsbChargingCurrent(this).milliAmps,
    )

    private val vpnConsent =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            onVpnConsentResult(result.resultCode)
        }
    private val wirelessPermissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            awaitingWirelessPermissions = false
            wirelessPermissionsReady = hasRequiredWirelessPermissions()
            appendLog(
                if (wirelessPermissionsReady) {
                    "Wireless startup permissions granted"
                } else {
                    "Wireless startup permissions denied missing=" +
                        missingWirelessPermissions().joinToString(",") { it.substringAfterLast('.') }
                },
            )
            wirelessPermissionsRefused = !wirelessPermissionsReady
            showMissingWirelessPermission()
            maybeStartCarPlay()
        }
    private val wiredPermissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
            awaitingWiredPermissions = false
            wiredPermissionsResolved = true
            appendLog(
                if (grants.values.all { it }) {
                    "Wired startup permissions granted"
                } else {
                    "Local network access denied: Android 17 may drop the iPhone's AirPlay connection over USB"
                },
            )
            requestStartupPrerequisites()
        }
    private val microphonePermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            microphoneAvailable = granted
            microphonePermissionResolved = true
            appendLog(if (granted) "Microphone permission granted" else "Microphone permission denied")
            requestStartupPrerequisites()
        }
    private val locationPermission =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
            awaitingLocationPermission = false
            locationPermissionAvailable = hasFineLocationPermission()
            if (locationPermissionAvailable) {
                appendLog("Location permission granted")
            } else if (locationReportingEnabled) {
                locationReportingEnabled = false
                AirPlayPersistence.saveLocationReportingEnabled(this@CarPlayHostActivity, false)
                val approximateOnly =
                    grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
                appendLog(
                    if (approximateOnly) {
                        "Precise location permission denied; location reporting disabled"
                    } else {
                        "Location permission denied; location reporting disabled"
                    },
                )
            }
            requestStartupPrerequisites()
        }

    // The full-window viewport stays independent of the letterboxed SurfaceView dimensions.
    private var videoView: View? = null
    private var blackCornerOverlay: CarPlayBlackCornerOverlay? = null
    private var pendingIphoneCornerMask: Pair<AirPlaySession, Pair<ByteArray, Int>>? = null
    private var iphoneCornerMaskDecodeGeneration = 0

    private fun localCornerRadius(): Int =
        if (blackCornerRadiusDp == CarPlayBlackCornerOverlay.IPHONE_MASK) 24 else blackCornerRadiusDp

    private fun clearIphoneCornerMask() {
        ++iphoneCornerMaskDecodeGeneration
        pendingIphoneCornerMask = null
        blackCornerOverlay?.setIphoneMask(null)
    }

    /** The UI owns session identity; Android decodes the streamed PNG off the control and UI threads. */
    private fun installIphoneCornerMask(session: AirPlaySession, png: ByteArray, displayWidth: Int) {
        val revision = ++iphoneCornerMaskDecodeGeneration
        Thread({
            val decoded = runCatching { IphoneCornerMask.decode(png, displayWidth) }.getOrNull()
            runOnUiThread {
                if (revision == iphoneCornerMaskDecodeGeneration && activeAirPlaySession === session &&
                    !shuttingDown.get() && blackCornerRadiusDp == CarPlayBlackCornerOverlay.IPHONE_MASK) {
                    if (decoded != null) {
                        blackCornerOverlay?.setIphoneMask(decoded)
                        appendLog("iPhone corner mask applied: ${decoded.size}px for width $displayWidth")
                    } else {
                        blackCornerOverlay?.setIphoneMask(null)
                        appendLog("iPhone corner mask rejected; using local radius fallback")
                    }
                } else decoded?.blackPixels?.recycle()
            }
        }, "diplay-iphone-corner-mask").start()
    }
    private var fallbackVideoView: SurfaceView? = null
    private var fallbackVideoBounds: CarPlaySurfaceBounds? = null
    // The last picture of a SurfaceView video output, kept when its surface goes (DiPlay leaves the screen) and
    // shown over the new surface until a new frame is rendered there: a still CarPlay screen sends no frame, so
    // the new surface would otherwise stay black until the next change (a touch).
    private var lastPicture: Bitmap? = null
    private var pictureHold: ImageView? = null
    private var pictureHoldBaseline = -1L
    private var pictureHoldStartMillis = 0L
    private var pictureCopyThreadStarted = false
    private val pictureCopyThread by lazy {
        pictureCopyThreadStarted = true
        android.os.HandlerThread("diplay-picture-copy").apply { start() }
    }
    private val pictureHoldTick = object : Runnable {
        override fun run() {
            val hold = pictureHold ?: return
            val rendered = sink?.liveVideoCounters()?.rendered ?: -1L
            val elapsed = SystemClock.uptimeMillis() - pictureHoldStartMillis
            if (lastPictureDone(rendered, pictureHoldBaseline, elapsed, PICTURE_HOLD_MAX_MILLIS)) {
                appendLog("Last picture hidden after ${elapsed} ms (${if (elapsed > PICTURE_HOLD_MAX_MILLIS) "timeout" else "new frame"})")
                hold.animate().alpha(0f).setDuration(150L).withEndAction {
                    hold.visibility = View.GONE
                    hold.setImageDrawable(null)
                }.start()
                return
            }
            mainHandler.postDelayed(this, 50L)
        }
    }
    // Asks the iPhone for a picture again while the new surface has shown none.
    private val pictureRetry = Runnable {
        if (pictureHold?.visibility == View.VISIBLE) {
            appendLog("No frame yet after returning; asking for a keyframe again")
            sink?.refreshPicture(SCREEN_TYPE_MAIN)
        }
    }
    // Direct video output (a setting): SurfaceView output with frames shown as soon as they are decoded.
    private var directVideoOutput = false
    // Diagnostics setting: a game-style FPS counter over the picture.
    private var fpsCounter: FpsCounterOverlay? = null
    // Sinks whose sessions are being torn down; their decoders may still render to the current surface
    // until they have released their codecs, so a destroyed surface is detached from them too. A restart
    // and a shutdown can overlap, so this is a set.
    private val retiringSinks = java.util.concurrent.CopyOnWriteArraySet<AndroidMediaSink>()
    internal var sinkReleaseWaitMillis = SINK_RELEASE_WAIT_MILLIS
    private var videoSurfaceProbe: ViewTreeObserver.OnPreDrawListener? = null
    private var pictureBinding: CarPlayPicture.Binding? = null
    private var picturePanel: View? = null
    private var picturePanelGeneration = 0
    private var gestureOverlay: View? = null
    private var quickMenu: QuickMenu? = null
    private var safeAreaWaits = 0
    /**
     * The safe area is drawn for one window size: with the system bars just switched in Settings, the editor opens
     * only after the size settled and CarPlay followed it.
     */
    private val openSafeAreaWhenSettled = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed || !hostAppearanceResumed) return
            val busy = pendingDisplaySize != null || handshakeResetInProgress || controller == null ||
                !CarPlayBackgroundSession.active
            if (busy && safeAreaWaits++ < SAFE_AREA_MAX_WAITS) {
                mainHandler.postDelayed(this, SAFE_AREA_SETTLE_MILLIS)
            } else if (!busy) openSafeAreaEditor()
        }
    }
    private var statusView: TextView? = null
    private var statusScrollView: ScrollView? = null
    private var stageStatusView: TextView? = null
    private var safeAreaEditor: View? = null
    private var safeAreaEditorView: SafeAreaEditorView? = null
    private var safeAreaCard: LinearLayout? = null
    private var safeAreaCancel: View? = null
    private var safeAreaEditSize: DisplaySize? = null
    private var safeAreaEditorActive = false
    private var sink: AndroidMediaSink? = null
    private var controller: CarPlayController? = null
    private val videoSurfaceOwner = CarPlayVideoSurfaceOwner<Surface>(
        detach = { surface ->
            sink?.clearSurface(SCREEN_TYPE_MAIN, surface)
            sink?.clearSurface(SCREEN_TYPE_ALT, surface)
        },
        release = { it.release() },
    )
    private val currentSurface: Surface? get() = videoSurfaceOwner.current
    private var currentSurfaceTexture: SurfaceTexture? = null
    private var clusterPresentation: ClusterMapPresentation? = null
    private var clusterSurface: Surface? = null
    private var clusterTurnGuidance: com.shilapi.xcertplay.hud.ClusterTurnGuidance? = null
    private val clusterTurnOverlayListener: (com.shilapi.xcertplay.hud.ClusterTurnGuidance?) -> Unit = { guidance ->
        runOnUiThread {
            clusterTurnGuidance = guidance
            applyClusterTurnOverlay()
        }
    }
    // Copies of stream 111 outside the dashboard (centre card, launcher maps) each get their own decoder.
    private val mirrorSink: (String, Surface?) -> Unit = { key, surface -> sink?.setMirrorSurface(SCREEN_TYPE_ALT, key, surface) }
    private val mirrorsChanged: () -> Unit = {
        updateClusterMapShown()
        if (MapMirrors.launcherShowsMap) CenterMapOverlay.hide()
    }
    // With Usage Access the card shows only over a home screen; null = not known (no monitor).
    private var homeMonitor: HomeScreenMonitor? = null
    private var homeScreenVisible: Boolean? = null
    private var isActivityStarted = false
    private val hideIdleCenterMap = Runnable {
        if (SCREEN_TYPE_ALT !in activeScreenStreamTypes) CenterMapOverlay.hide()
    }
    // Set while the cluster is handed back to the car because CarPlay's cluster stream stopped (#883).
    private var clusterReleasedWhileIdle = false
    private val releaseIdleCluster = Runnable {
        if (SCREEN_TYPE_ALT in activeScreenStreamTypes || isDestroyed || clusterReleasedWhileIdle) return@Runnable
        if (!AirPlayPersistence.loadClusterMapEnabled(this)) return@Runnable
        clusterReleasedWhileIdle = true
        appendLog("Cluster map: no CarPlay map for ${CLUSTER_IDLE_RELEASE_MILLIS / 1000} s; handing the cluster back to the car")
        dismissClusterPresentation()
    }
    // Set while the CarPlay screen says that the iPhone sends no picture.
    private var noPictureShown = false
    // A stuck iPhone opens the main screen stream but sends only keepalives on it until it is restarted (#975, #249).
    // A still screen sends no frames either, so only a session that never had one counts.
    private val noPictureCheck = object : Runnable {
        override fun run() {
            if (isDestroyed) return
            val missing = SCREEN_TYPE_MAIN in activeScreenStreamTypes && sink?.mainVideoReceived == false
            if (missing && !noPictureShown) {
                appendLog("Screen stream open ${NO_PICTURE_MILLIS / 1000} s with no video frame; asking to restart the iPhone")
            }
            noPictureShown = missing
            updateDebugOverlays()
            if (missing) mainHandler.postDelayed(this, NO_PICTURE_RECHECK_MILLIS)
        }
    }
    private var activeDisplaySize: DisplaySize? = null
    private var pendingDisplaySize: DisplaySize? = null
    private var sessionDisplay: CarPlaySessionDisplay? = null
    /** The session a restart replaces: its window may be larger than the one DiPlay has in the background. */
    private var replacedDisplay: CarPlaySessionDisplay? = null
    /** Height of the status bar on screen now, 0 when it is hidden or unknown; tests replace it. */
    private var shownStatusBarHeight: () -> Int = {
        ViewCompat.getRootWindowInsets(window.decorView)
            ?.takeIf { it.isVisible(WindowInsetsCompat.Type.statusBars()) }
            ?.getInsets(WindowInsetsCompat.Type.statusBars())?.top ?: 0
    }
    private var touchOutsideContent = false
    private var displayScalePercent = 100
    private var uiScalePercent = CarPlayUiScale.DEFAULT
    private var displayDiagnosticAttempt: String? = null
    private var hevcEnabled = true
    private var hevcSoftwareDecoderEnabled = false
    private val hevcDecoders by lazy { HevcSupport.decoders() }
    /** The codec a session asks for: the HEVC setting falls back to H.264 without a decoder for it (#727). */
    private val sessionHevc: Boolean
        get() = HevcSupport.usable(hevcEnabled, hevcSoftwareDecoderEnabled, hevcDecoders)
    private var advancedAudioChannelMappingSupported = false
    private var advancedAudioChannelMapping = false
    private var navigationStreamType = 14
    private var manufacturer = AirPlayPersistence.DEFAULT_MANUFACTURER
    private var model = AirPlayPersistence.DEFAULT_MODEL
    private var oemLabel = AirPlayPersistence.DEFAULT_OEM_LABEL
    private var fps = AirPlayDisplaySettings.DEFAULT_FPS
    private var widthPhysicalMm = AirPlayDisplaySettings.DEFAULT_WIDTH_PHYSICAL_MM
    private var physicalSizeBasis = AirPlayDisplaySettings.DEFAULT_PHYSICAL_SIZE_BASIS
    private var maximumDetectedWidthPixels = 0
    private var maximumDetectedHeightPixels = 0
    private var rightHandDrive = false
    /** The view areas the next session declares (see createAirPlayConfig). */
    private var pendingViewAreas: CarPlayViewAreas? = null
    /** The dock the running session declared; null before the first connection. */
    private var sessionDock: CarPlayDock? = null
    private var hideTopBar = true
    private var hideBottomBar = true
    private var temporarySystemBarsEnabled = false
    private var temporarySystemBarsVisible = false
    private val hideTemporarySystemBars = Runnable {
        temporarySystemBarsVisible = false
        applyFullscreenMode()
    }
    private var safeAreaDrawOutside = true
    private var mainDisplayDisableSafeArea = false
    private var blackCornerRadiusDp = 0
    private var locationReportingEnabled = false
    private var locationPermissionAvailable = false
    private var microphoneAvailable = false
    private var microphonePermissionResolved = false
    private var wirelessEnabled = false
    private var mfiTarget = MfiTarget.LOCAL
    private var mfiI2cPath = AirPlayPersistence.DEFAULT_MFI_I2C_PATH
    private var remoteMfiServer = ""
    private var remoteMfiToken = ""
    private var wirelessPermissionsReady = false
    private var wirelessHotspotMode = WirelessHotspotMode.WIFI_P2P
    private var manualHotspotSsid = ""
    private var existingWifiSsid = ""
    private var existingWifiPassphrase = ""
    private var existingWifiInterface = ""
    private var manualHotspotPassphrase = ""
    private var manualHotspotSecurity = ManualHotspotSecurity.OPEN
    private var manualHotspotInterface = ""
    private var awaitingVpnConsent = false
    private var vpnAdbConsentTried = false
    private var awaitingWirelessPermissions = false
    private var wirelessPermissionsRefused = false
    private var awaitingWiredPermissions = false
    private var wiredPermissionsResolved = false
    private var awaitingLocationPermission = false
    private var vpnReady = false
    private var latestStage = "Preparing CarPlay"
    /** English strings for [friendlyStage], whose keywords are English whatever the UI language. */
    private val englishResources: Resources by lazy {
        createConfigurationContext(Configuration(resources.configuration).apply { setLocale(Locale.ENGLISH) })
            .resources
    }
    private var darkMode = false
    private var appNight = true
    private var hostAppearanceResumed = false
    private var paintWaitingScreen: () -> Unit = {}
    private var carPlayNightMode = CarPlayNightMode.SYSTEM
    private var nightSchedule = CarPlayNightSchedule()
    private var ambientLightThreshold = AmbientLightThreshold()
    private var ambientDelaySeconds = 2
    private var nightModeDiagnosticSource = ThemeModeDiagnostics.Source.CARPLAY_MODE
    private val nightModeController by lazy {
        CarPlayNightModeController(
            light = AndroidAmbientLight(this),
            scheduler = MainThreadNightModeScheduler(),
            initialNight = darkMode,
            onNightChanged = { night ->
                darkMode = night
                if (hostAppearanceResumed) AppAppearanceRuntime.publishHost(this, night)
                refreshAppAppearance()
                paintWaitingScreen()
                applyClusterTurnOverlay()
                appendLog("CarPlay switched to ${if (night) "night" else "day"} mode")
                logThemeState(nightModeDiagnosticSource, resources.configuration)
                syncAirPlayDarkMode(nightModeDiagnosticSource)
            },
        )
    }
    private val themeDiagnostics = ThemeModeDiagnostics()
    private var lastConfiguration: Configuration? = null
    private var activeAirPlaySession: AirPlaySession? = null
    private val activeScreenStreamTypes = mutableSetOf<Int>()
    private var handshakeResetInProgress = false
    // Volatile: a car hotspot restart checks it off the main thread before switching the hotspot off.
    @Volatile private var restartGeneration = 0
    private var reconnectScheduled = false
    // The scheduled retry, and whether its failure asked the driver to turn Bluetooth on. Bluetooth
    // turning on then runs it at once, instead of after a back-off of up to 30 s.
    private var pendingReconnect: Runnable? = null
    private var reconnectWaitsForBluetooth = false
    private val bluetoothOnReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR) != BluetoothAdapter.STATE_ON) return
            val retry = pendingReconnect ?: return
            if (!reconnectScheduled || !reconnectWaitsForBluetooth) return
            appendLog("Bluetooth turned on; retrying now")
            mainHandler.removeCallbacks(retry)
            mainHandler.post(retry)
        }
    }
    // How often the current controller reached its control loop, and whether a loss came after the
    // last time. A retry scheduled before the count went up leaves the attempt alone only while it is
    // still running when the retry fires (#873).
    private var controlRunningCount = 0
    private var lossSinceControlRunning = false
    private var sessionLog: SessionLogFile? = null
    private var sessionLinesSink: ((String) -> Unit)? = null
    /** This window's token from [ExperimentLog.sessionStarted]: only the window that holds it ends the session. */
    private var experimentSessionOwner: Any? = null
    private var externalControllerLogged = false
    private var gestureFingerCount = 3
    private var dimOverlay: View? = null
    private var sessionNightOverride = false
    private var settingsGestureHint: TextView? = null
    private var gestureSequenceActive = false
    private var gestureTracking = false
    private var gestureStartX = 0f
    private var gestureStartY = 0f
    // With the settings swipe on, a new touch reaches the iPhone only after SETTINGS_SWIPE_HOLD_MILLIS,
    // a lift or a move past the touch slop. The swipe's other fingers land inside that time; a first
    // finger already pressed on the iPhone was released by the swipe and became a tap on what lay under it.
    private var heldTouch: MotionEvent? = null
    private var heldTouchContent: CarPlayVideoLayout? = null
    private var heldTouchX = 0f
    private var heldTouchY = 0f
    private val sendHeldTouch = Runnable { flushHeldTouch() }
    private val shuttingDown = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val requestDelayedAssignedSiri = Runnable {
        val pending = delayedDoubleSiri
        delayedDoubleSiri = null
        if (pending == null || !WheelZoomSettings.siriDoublePress(this) ||
            !WheelZoomSettings.isSiriKey(this, pending.assignedKey) ||
            activeAirPlaySession !== pending.session || inCall(this)) return@Runnable
        val sent = controller?.requestSiri() == true
        appendLog("Siri: assigned double key ${pending.keyCode} sent=$sent " +
            "intervalMs=${pending.intervalMillis} delayMs=${pending.triggerDelayMillis}")
    }
    private var sidePanel: LinearLayout? = null
    // Everything on the panel's card, in one layout so the resize blur covers it as a whole.
    private var sidePanelContents: LinearLayout? = null
    // The side panel's whole screen in window pixels and the panel edge that faces CarPlay (Gravity.START when
    // the panel is right of CarPlay, END when left of it, TOP when below it), for dragging that edge.
    private var sidePanelScreen: RectF? = null
    private var sidePanelEdge = Gravity.START
    private var sidePanelDrag: FloatArray? = null
    // The grip on the panel edge shows for a few seconds when the panel opens or its edge is touched, then fades.
    private var sidePanelGrip: Drawable? = null
    private var sidePanelGripAlpha = 255
    private var sidePanelGripAnimator: ValueAnimator? = null
    private val sidePanelGripFade = Runnable { animateSidePanelGrip(0, 600L) }
    // The tab at the screen edge the side panel takes; dragging it out opens the panel (null drag: not dragged yet).
    private var sidePanelTab: View? = null
    private var sidePanelTabDrag: FloatArray? = null
    // Until a touch on the tab shows it is a drag, copies of its events wait here; CarPlay under the tab
    // gets them when it is not (a tap, a scroll along the edge, a long press), and the rest of that touch.
    private val sidePanelTabHeld = mutableListOf<MotionEvent>()
    private var sidePanelTabToCarPlay = false
    private val sidePanelTabLongPress = Runnable {
        val tab = sidePanelTab
        if (tab != null && sidePanelTabDrag?.get(1) == 0f) handSidePanelTabTouchToCarPlay(tab)
    }
    private var sidePanelTabFrom: Int? = null
    // While the panel edge moves: CarPlay's last picture blurred over the video, and the panel's contents blurred.
    // It fades as soon as the finger lifts: in the car CarPlay's own resize transition looked quicker without it held.
    private var sidePanelBlur: ImageView? = null
    private var sidePanelBlurring = false
    private var sidePanelBlurActive = false
    private var sidePanelBlurGeneration = 0
    private val sidePanelBlurEnd = Runnable { finishSidePanelBlur() }
    private fun finishSidePanelBlur() {
        sidePanelBlurActive = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            sidePanelContents?.setRenderEffect(null)
        }
        sidePanelBlur?.let { overlay ->
            if (overlay.visibility != View.VISIBLE) return@let
            overlay.animate().alpha(0f).setDuration(400L).withEndAction {
                if (sidePanelBlurActive) return@withEndAction
                overlay.visibility = View.GONE
                overlay.setImageDrawable(null)
            }.start()
        }
    }

    // The tab's pill shows for a few seconds when a session starts or the tab is tapped, then fades; the tab still drags without it.
    private var sidePanelTabHintFor: CarPlayViewAreas? = null
    private var sidePanelTabHint = false
    private val sidePanelTabFade = Runnable {
        sidePanelTabHint = false
        sidePanelTab?.background?.let { pill ->
            ObjectAnimator.ofInt(pill, "alpha", pill.alpha, 0).setDuration(600L).start()
        }
    }
    private var sidePanelShown = false
    private val teardownExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val airPlayCommandExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val logLines = ArrayDeque<LogEntry>()
    private val expireOldLogLines = Runnable { refreshLogView(System.currentTimeMillis()) }
    private val refreshTurnOverlay = object : Runnable {
        override fun run() {
            com.shilapi.xcertplay.hud.NavigationOutputs.refreshTurnOverlay()
            mainHandler.postDelayed(this, 1_000L)
        }
    }
    // Some head units (e.g. BYD DiLink) update resources.configuration for day/night
    // without delivering onConfigurationChanged, so poll while the activity is visible.
    private val pollConfiguration = object : Runnable {
        override fun run() {
            refreshConfiguration(source = ThemeModeDiagnostics.Source.POLL)
            mainHandler.postDelayed(this, CONFIGURATION_POLL_INTERVAL_MILLIS)
        }
    }
    private val applyDisplaySize = Runnable {
        val size = pendingDisplaySize ?: return@Runnable
        pendingDisplaySize = null
        applyDisplaySize(size)
    }

    private val textureListener = object : TextureView.SurfaceTextureListener {
        override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
            val existing = currentSurface
            val surface = if (
                existing != null &&
                currentSurfaceTexture === texture &&
                existing.isValid
            ) {
                existing
            } else {
                Surface(texture).also {
                    videoSurfaceOwner.replace(it, releaseOnDetach = true)
                    currentSurfaceTexture = texture
                }
            }
            appendLog(if (existing === surface) "Texture surface reused" else "Texture surface created")
            attachSurface(surface)
            updateVideoLayout(width, height)
            scheduleDisplaySize(width, height)
        }

        override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) {
            updateVideoLayout(width, height)
            scheduleDisplaySize(width, height)
        }

        override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
            if (currentSurfaceTexture !== texture) return true
            currentSurface?.let(videoSurfaceOwner::clear)
            currentSurfaceTexture = null
            appendLog("Texture surface destroyed")
            return true
        }

        override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
    }

    private val fallbackSurfaceCallback = object : SurfaceHolder.Callback {
        override fun surfaceCreated(holder: SurfaceHolder) {
            if (isDestroyed || holder !== fallbackVideoView?.holder) return
            val surface = holder.surface
            videoSurfaceOwner.replace(surface, releaseOnDetach = false)
            appendLog("SurfaceView video surface created valid=${surface.isValid}")
            attachSurface(surface)
            videoView?.let { updateVideoLayout(it.width, it.height) }
            showLastPicture()
            // A still CarPlay screen sends no frames, so ask for one instead of showing the gap, in every
            // SurfaceView output, and again while none has come.
            sink?.refreshPicture(SCREEN_TYPE_MAIN)
            mainHandler.removeCallbacks(pictureRetry)
            mainHandler.postDelayed(pictureRetry, 1_000L)
            mainHandler.postDelayed(pictureRetry, 2_000L)
        }

        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            if (holder !== fallbackVideoView?.holder) return
            // Holder dimensions describe the fitted video, not the host window/CarPlay canvas.
            videoView?.let { updateVideoLayout(it.width, it.height) }
        }

        override fun surfaceDestroyed(holder: SurfaceHolder) {
            val surface = holder.surface
            captureLastPicture()
            // The SurfaceHolder contract: nothing may render to the surface once this returns. Every decoder
            // is asked at once, then waited for against one deadline; each confirms once it has moved,
            // parked or released its codec, and closing decoders count once their workers exit. Nothing
            // parks: the decoder is released and the next frame after the surface returns starts a new one.
            val detaches = (listOfNotNull(sink) + retiringSinks).distinct()
                .map { owner -> owner.beginSurfaceDetach(surface, parkMain = false) }
            val confirmed = detaches.map { it.await() }.all { it }
            videoSurfaceOwner.clear(surface)
            appendLog("SurfaceView video surface destroyed detachConfirmed=$confirmed")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DetailedLog.init(this)
        // An old plug-in (Recents, a restored screen) goes on as a plain start of the CarPlay screen.
        val usbAttached = isNewUsbAttachment(intent, savedInstanceState)
        if (!usbAttached && isIphoneUsbAttachment(intent)) intent = withoutUsbAttachment(intent)
        CarPlayScreen.opened(this)
        val bluetoothState = IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(bluetoothOnReceiver, bluetoothState, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(bluetoothOnReceiver, bluetoothState)
        }
        NavigationWidgetUpdater.attach(applicationContext)
        attachGeelyOutputs()
        CenterMapOverlay.requestShow = ::showCenterMap
        MapMirrors.sink = mirrorSink
        MapMirrors.onChanged = mirrorsChanged
        languagePreferenceAtCreate = AppLocale.preference(this)
        if (usbAttached) {
            CarPlayBackgroundSession.connectionStarted()
            AirPlayPersistence.saveWirelessEnabled(this, false)
        }
        RetiredSettings.apply(this)
        if (runCatching { DiPlayBootstrap.ensure(this, AirPlayPersistence.loadMfiTarget(this)) }.isFailure) {
            OwnScreenStart.start(this, Intent(this, DiPlayActivity::class.java), ::appendLog)
            finish(); return
        }
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        getSystemService(android.hardware.display.DisplayManager::class.java)
            ?.registerDisplayListener(clusterDisplayListener, mainHandler)
        initializeSessionLog()
        lastConfiguration = Configuration(resources.configuration)
        darkMode = savedInstanceState?.getBoolean("carplay_night_active")
            ?: nightModeOrNull(resources.configuration.uiMode) ?: false
        appNight = resolveAppNightNow(darkMode)
        logThemeState(ThemeModeDiagnostics.Source.CREATE, resources.configuration)
        advancedAudioChannelMappingSupported =
            resources.getBoolean(R.bool.config_advanced_audio_channel_mapping)
        airPlayIdentity = AirPlayPersistence.loadIdentity(this)
        loadPersistedSettings()
        locationPermissionAvailable = hasFineLocationPermission()
        setContentView(buildContentView())
        applyFullscreenMode()
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (picturePanel != null) {
                        closePicturePanel()
                    } else if (quickMenu != null) {
                        closeQuickMenu()
                    } else if (safeAreaEditorActive) {
                        closeSafeAreaEditor()
                    } else {
                        showDiPlayHome()
                    }
                }
            },
        )

        appendLog(
            "Host started; MFI target=${mfiTargetLabel(mfiTarget)}; " +
                "transport=${if (wirelessEnabled) "wireless" else "wired"}; " +
                "task=$taskId",
        )
        val reusedBackgroundSession = adoptBackgroundSession()
        microphoneAvailable =
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        microphonePermissionResolved = microphoneAvailable
        if (reusedBackgroundSession) {
            updateDebugOverlays()
        } else if (microphonePermissionResolved) {
            requestStartupPrerequisites()
        } else {
            microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun loadPersistedSettings() {
        carPlayNightMode = AirPlayPersistence.loadCarPlayNightMode(this)
        ambientLightThreshold = AirPlayPersistence.loadAmbientLightThreshold(this)
        ambientDelaySeconds = AirPlayPersistence.loadAmbientDelaySeconds(this)
        nightSchedule = AirPlayPersistence.loadCarPlayNightSchedule(this)
        nightModeController.configure(
            carPlayNightMode,
            nightModeOrNull(resources.configuration.uiMode) ?: false,
            ambientLightThreshold,
            ambientDelaySeconds,
            nightSchedule,
        )
        loadQuickMenuGesture()
        AirPlayPersistence.loadMaximumDetectedDisplay(this).let { (width, height) ->
            maximumDetectedWidthPixels = width
            maximumDetectedHeightPixels = height
        }
        hideTopBar = AirPlayPersistence.loadHideTopBar(this)
        hideBottomBar = AirPlayPersistence.loadHideBottomBar(this)
        temporarySystemBarsEnabled = AirPlayPersistence.loadTemporarySystemBars(this)
        loadSessionSettings()
        loadCornerRadius()
        locationPermissionAvailable = hasFineLocationPermission()
        loadConnectionSettings()
        wirelessPermissionsReady = !wirelessEnabled || hasRequiredWirelessPermissions()
    }

    /** What a session is asked for. Read again before each one: DiPlay's settings change it while this screen lives. */
    private fun loadSessionSettings() {
        displayScalePercent = AirPlayPersistence.loadDisplayScalePercent(this)
        // Size is now chosen only through CarPlaySize; ignore the canvas scale older builds stored.
        uiScalePercent = CarPlayUiScale.DEFAULT
        hevcEnabled = AirPlayPersistence.loadHevcEnabled(this)
        hevcSoftwareDecoderEnabled =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                AirPlayPersistence.loadHevcSoftwareDecoderEnabled(this)
        advancedAudioChannelMapping =
            advancedAudioChannelMappingSupported &&
                AirPlayPersistence.loadAdvancedAudioChannelMapping(this)
        navigationStreamType = AirPlayPersistence.loadNavigationStreamType(this)
        manufacturer = AirPlayPersistence.loadManufacturer(this)
        model = AirPlayPersistence.loadModel(this)
        oemLabel = AirPlayPersistence.loadOemLabel(this)
        fps = AirPlayPersistence.loadFps(this)
        widthPhysicalMm = AirPlayPersistence.loadWidthPhysicalMm(this)
        physicalSizeBasis = AirPlayPersistence.loadPhysicalSizeBasis(this)
        rightHandDrive = AirPlayPersistence.loadRightHandDrive(this)
        safeAreaDrawOutside = AirPlayPersistence.loadSafeAreaDrawOutside(this)
        mainDisplayDisableSafeArea = AirPlayPersistence.loadMainDisplayDisableSafeArea(this)
    }

    /** The black corners are DiPlay's own drawing, so a radius applies at once; the iPhone's mask needs a new session. */
    private fun loadCornerRadius() {
        blackCornerRadiusDp = AirPlayPersistence.loadBlackCornerRadiusDp(this)
        blackCornerOverlay?.radiusDp = localCornerRadius()
        if (blackCornerRadiusDp != CarPlayBlackCornerOverlay.IPHONE_MASK) clearIphoneCornerMask()
    }

    private fun loadQuickMenuGesture() {
        gestureFingerCount = AirPlayPersistence.loadSettingsGestureFingers(this)
        // No fingers, no quick menu: nothing could undo what its buttons did.
        if (gestureFingerCount == 0) {
            clearDim()
            clearSessionNight()
        }
    }

    /**
     * Connection settings owned by the settings screen ([DiPlayActivity]). It saves them in this
     * process while this screen keeps running, so they are re-read on every resume instead of
     * relying on the snapshot [onCreate] took: otherwise the next handshake would keep using the
     * mode, hotspot and MFI settings that were current when this screen was first opened.
     */
    private fun loadConnectionSettings() {
        wirelessEnabled = AirPlayPersistence.loadWirelessEnabled(this)
        mfiTarget = AirPlayPersistence.loadMfiTarget(this)
        mfiI2cPath = AirPlayPersistence.loadMfiI2cPath(this)
        remoteMfiServer = AirPlayPersistence.loadRemoteMfiServer(this)
        remoteMfiToken = AirPlayPersistence.loadRemoteMfiToken(this)
        locationReportingEnabled = AirPlayPersistence.loadLocationReportingEnabled(this)
        wirelessHotspotMode = AirPlayPersistence.loadWirelessHotspotMode(this)
        existingWifiSsid = AirPlayPersistence.loadExistingWifiSsid(this)
        existingWifiPassphrase = AirPlayPersistence.loadExistingWifiPassphrase(this)
        existingWifiInterface = AirPlayPersistence.loadExistingWifiInterface(this)
        manualHotspotSsid = AirPlayPersistence.loadManualHotspotSsid(this)
        manualHotspotPassphrase = AirPlayPersistence.loadManualHotspotPassphrase(this)
        manualHotspotSecurity = AirPlayPersistence.loadManualHotspotSecurity(this)
        manualHotspotInterface = AirPlayPersistence.loadManualHotspotInterface(this)
    }

    private fun requestStartupPrerequisites() {
        if (locationReportingEnabled && !locationPermissionAvailable) {
            requestLocationPermission()
            return
        }
        if (wirelessEnabled) {
            requestWirelessPermissions()
        } else if (!requestWiredPermissions()) {
            requestVpnConsent()
        }
    }

    /**
     * Asks once for the permissions a wired start needs ([WiredPermissions]); true while that request
     * is open. A refusal is logged and the start goes on: the USB network may still pass on some ROMs.
     */
    private fun requestWiredPermissions(): Boolean {
        if (wiredPermissionsResolved) return false
        val missing = WiredPermissions.required(Build.VERSION.SDK_INT)
            .filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) return false
        if (!awaitingWiredPermissions) {
            awaitingWiredPermissions = true
            wiredPermissions.launch(missing.toTypedArray())
        }
        return true
    }

    private fun requestLocationPermission() {
        if (locationPermissionAvailable || awaitingLocationPermission) return
        awaitingLocationPermission = true
        locationPermission.launch(
            arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION,
            ),
        )
    }

    private fun hasFineLocationPermission(): Boolean =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    private fun requestVpnConsent() {
        if (awaitingVpnConsent) return
        val consent = try {
            CarPlayVpnService.prepare(this)
        } catch (error: ActivityNotFoundException) {
            onVpnConsentUnavailable("prepare", null, error)
            return
        } catch (error: SecurityException) {
            onVpnConsentUnavailable("prepare", null, error)
            return
        }
        if (consent == null) {
            vpnReady = true
            // Consent can arrive after the ADB step was shown, from the command run on a computer; the step is done.
            showConnectionHelp(null)
            maybeStartCarPlay()
            return
        }
        vpnReady = false
        awaitingVpnConsent = true
        try {
            vpnConsent.launch(consent)
        } catch (error: ActivityNotFoundException) {
            onVpnConsentUnavailable("launch", consent, error)
        } catch (error: SecurityException) {
            onVpnConsentUnavailable("launch", consent, error)
        }
    }

    private fun onVpnConsentResult(resultCode: Int) {
        // A failed launch clears the pending state; a late result must not authorize that attempt.
        if (!awaitingVpnConsent) return
        awaitingVpnConsent = false
        vpnReady = resultCode == RESULT_OK
        if (vpnReady) {
            maybeStartCarPlay()
        } else {
            setStatus(R.string.vpn_consent_was_denied)
        }
    }

    private fun onVpnConsentUnavailable(operation: String, consent: Intent?, error: RuntimeException) {
        awaitingVpnConsent = false
        vpnReady = false
        val diagnostic = "VPN consent unavailable operation=$operation " +
            "failureClass=${error.javaClass.simpleName} " +
            "component=${consent?.component?.flattenToString() ?: "none"}"
        Log.w(TAG, diagnostic, error)
        appendLog(diagnostic)
        setStatus(R.string.vpn_authorization_unavailable)
        if (!vpnAdbConsentTried) preConsentVpnOverAdb()
    }

    /** Without a consent dialog, the car's approved adb can allow the VPN instead (#604). */
    private fun preConsentVpnOverAdb() {
        vpnAdbConsentTried = true
        val app = applicationContext
        Thread({
            val access = runCatching { VpnPreConsent.grant(app) }.getOrDefault(LocalAdb.Access.UNREACHABLE)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                val granted = runCatching { CarPlayVpnService.prepare(this) == null }.getOrDefault(false)
                appendLog("VPN consent over adb access=$access granted=$granted")
                if (granted && !awaitingVpnConsent && !vpnReady) {
                    vpnReady = true
                    maybeStartCarPlay()
                } else if (!granted && !awaitingVpnConsent && !wirelessEnabled) {
                    setStatus(VpnPreConsent.stage(access))
                    connectionInstructionsView?.visibility = View.GONE
                    connectionHelpView?.apply {
                        text = getString(R.string.vpn_authorization_adb_command, packageName)
                        visibility = View.VISIBLE
                    }
                }
            }
        }, "diplay-vpn-adb-consent").start()
    }

    private fun requestWirelessPermissions() {
        val permissions = requiredWirelessPermissions()
        if (permissions.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) {
            wirelessPermissionsReady = true
            maybeStartCarPlay()
            return
        }
        wirelessPermissionsReady = false
        awaitingWirelessPermissions = true
        wirelessPermissions.launch(permissions.toTypedArray())
    }

    private fun hasRequiredWirelessPermissions(): Boolean =
        requiredWirelessPermissions().all {
            checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
        }

    private fun missingWirelessPermissions(): List<String> =
        requiredWirelessPermissions().filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }

    /**
     * Once the wireless start permissions were refused, by the driver or silently by Android (#290), the
     * screen names the access to allow instead of waiting for the iPhone. Allowing it in the app permissions
     * brings the driver back here, where the start goes on.
     */
    private fun showMissingWirelessPermission() {
        if (wirelessPermissionsReady || !wirelessEnabled) {
            wirelessPermissionsRefused = false
            return
        }
        if (!wirelessPermissionsRefused) return
        setConnectionStage(WirelessPermissions.refusalMessage(missingWirelessPermissions()))
    }

    /**
     * What to fill in when a wireless start lacks usable network details, by the check DiPlay's Connect button uses;
     * null when they are usable or the mode needs none.
     */
    private fun missingWirelessNetworkStage(): Int? = when {
        !wirelessEnabled -> null
        wirelessHotspotMode == WirelessHotspotMode.MANUAL &&
            ManualHotspotValidation.error(manualHotspotSsid, manualHotspotPassphrase) != null ->
            R.string.save_the_name_and_password_from_the_car_s_hotspot_settings
        wirelessHotspotMode == WirelessHotspotMode.EXISTING_WIFI &&
            ManualHotspotValidation.error(existingWifiSsid, existingWifiPassphrase) != null ->
            R.string.save_your_hotspot_details_in_connection_setup_first
        else -> null
    }

    private fun requiredWirelessPermissions(): List<String> =
        WirelessPermissions.required(wirelessHotspotMode, Build.VERSION.SDK_INT)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (isNewUsbAttachment(intent, savedInstanceState = null)) {
            CarPlayBackgroundSession.connectionStarted()
            if (wirelessEnabled) {
                closeSafeAreaEditor()
                AirPlayPersistence.saveWirelessEnabled(this, false)
                wirelessEnabled = false
                wirelessPermissionsReady = true
                if (controller != null) {
                    restartCarPlay("switching to USB")
                }
                requestStartupPrerequisites()
            } else if (controller == null) {
                requestStartupPrerequisites()
            }
        }
    }

    /**
     * An iPhone plugged in just now. A recreation (DiPlay's language, the video output) or a start from Recents
     * brings back the intent of a plug-in long past: counting it again would cancel a wireless connection waiting
     * for the root read and switch the driver back to USB.
     */
    private fun isNewUsbAttachment(intent: Intent, savedInstanceState: Bundle?): Boolean =
        savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0 &&
            isIphoneUsbAttachment(intent)

    private fun withoutUsbAttachment(intent: Intent): Intent =
        Intent(intent).setAction(null).apply { removeExtra(UsbManager.EXTRA_DEVICE) }

    private fun isIphoneUsbAttachment(intent: Intent): Boolean {
        if (intent.action != UsbManager.ACTION_USB_DEVICE_ATTACHED) return false
        val device = androidx.core.content.IntentCompat.getParcelableExtra(intent, UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        return device?.vendorId == IphoneUsbMatcher.APPLE_VENDOR_ID
    }

    override fun onStart() {
        super.onStart()
        isActivityStarted = true
        GeelyHudBroadcasts.onScreen = true
        logThemeState(ThemeModeDiagnostics.Source.START, resources.configuration)
        mainHandler.removeCallbacks(pollConfiguration)
        mainHandler.post(pollConfiguration)
        CenterMapOverlay.onDiPlayScreenShown()
        LauncherBubble.attach(this)
        LauncherBubble.onAppScreenShown()
        homeMonitor?.stop()
        homeScreenVisible = null
        // Read here so a change made in Settings applies when the projection comes back.
        if (AirPlayPersistence.loadFpsCounter(this)) fpsCounter?.start() else fpsCounter?.stop()
    }

    override fun onResume() {
        super.onResume()
        WheelKeyService.restoreIfNeeded(this)
        hostAppearanceResumed = true
        val savedNightMode = AirPlayPersistence.loadCarPlayNightMode(this)
        val savedThreshold = AirPlayPersistence.loadAmbientLightThreshold(this)
        val savedDelay = AirPlayPersistence.loadAmbientDelaySeconds(this)
        val savedSchedule = AirPlayPersistence.loadCarPlayNightSchedule(this)
        val systemNight = nightModeOrNull(resources.configuration.uiMode) ?: false
        if (savedNightMode != carPlayNightMode || savedThreshold != ambientLightThreshold ||
            savedDelay != ambientDelaySeconds || savedSchedule != nightSchedule) {
            carPlayNightMode = savedNightMode
            ambientLightThreshold = savedThreshold
            ambientDelaySeconds = savedDelay
            nightSchedule = savedSchedule
            nightModeController.configure(carPlayNightMode, systemNight, ambientLightThreshold, ambientDelaySeconds,
                nightSchedule)
        }
        nightModeController.resume(systemNight)
        AppAppearanceRuntime.publishHost(this, darkMode)
        refreshAppAppearance()
        if (intent.getBooleanExtra("picture_controls", false)) {
            intent.removeExtra("picture_controls")
            openPicturePanel()
        }
        val languagePreference = AppLocale.preference(this)
        if (Build.VERSION.SDK_INT < 33 && languagePreference != languagePreferenceAtCreate) {
            languagePreferenceAtCreate = languagePreference
            recreate()
            return
        }
        if (CarPlayBackgroundSession.safeAreaRequested) {
            CarPlayBackgroundSession.safeAreaRequested = false
            mainHandler.removeCallbacks(openSafeAreaWhenSettled)
            safeAreaWaits = 0
            mainHandler.postDelayed(openSafeAreaWhenSettled, SAFE_AREA_SETTLE_MILLIS)
        }
        // The settings screen returns here with FLAG_ACTIVITY_REORDER_TO_FRONT, so this screen is
        // resumed, not recreated: refresh what that screen can change before it is used again.
        loadConnectionSettings()
        locationPermissionAvailable = hasFineLocationPermission()
        if (locationReportingEnabled && !locationPermissionAvailable) {
            requestLocationPermission()
        }
        wirelessPermissionsReady = !wirelessEnabled || hasRequiredWirelessPermissions()
        showMissingWirelessPermission()
        loadQuickMenuGesture()
        loadCornerRadius()
        temporarySystemBarsEnabled = AirPlayPersistence.loadTemporarySystemBars(this)
        settingsGestureHint?.text = settingsGestureHintText()
        ensureClusterPresentation()
        AirPlayPersistence.overlaySettingsListener = { runOnUiThread { applyClusterTurnOverlay() } }
        com.shilapi.xcertplay.hud.NavigationOutputs.setTurnOverlayListener(clusterTurnOverlayListener)
        mainHandler.removeCallbacks(refreshTurnOverlay)
        mainHandler.post(refreshTurnOverlay)
        val savedHideTopBar = AirPlayPersistence.loadHideTopBar(this)
        val savedHideBottomBar = AirPlayPersistence.loadHideBottomBar(this)
        val systemBarsChanged = hideTopBar != savedHideTopBar || hideBottomBar != savedHideBottomBar
        hideTopBar = savedHideTopBar
        hideBottomBar = savedHideBottomBar
        returnedFromHotspotScreen()
        maybeStartCarPlay()
        applyFullscreenMode()
        if (systemBarsChanged) refreshDisplaySizeAfterLayout()
        videoView?.post {
            val view = videoView ?: return@post
            if (view.width > 0 && view.height > 0) {
                scheduleDisplaySize(view.width, view.height)
            }
        }
    }


    private fun clusterOutputReady(): Boolean = activeAirPlaySession?.hasRenderedMainFrame == true &&
        !isDestroyed && !handshakeResetInProgress && !shuttingDown.get()

    /**
     * The map is on, and the running session (if any) asked for its stream. Settings can turn the map on during a
     * session that did not: it then waits for the next connection, with no window and no reconnect here.
     */
    private fun clusterMapInSession(): Boolean = AirPlayPersistence.loadClusterMapEnabled(this) &&
        controller?.let { it.configuredClusterSize() != null } != false

    private fun ensureClusterPresentation() {
        if (!clusterMapInSession()) {
            dismissClusterPresentation()
            return
        }
        // The cluster stream is described before the handshake; its window opens after the first main frame.
        if (!clusterOutputReady()) return
        // Handed back after CarPlay left; the next cluster stream takes the cluster again.
        if (clusterReleasedWhileIdle) return
        clusterSurface?.let { sink?.setSurface(SCREEN_TYPE_ALT, it) }
        if (clusterPresentation != null) return
        val display = ClusterMapPresentation.findDisplay(this) ?: run {
            // A Monjaro (KX11) shows the map through GeelyClusterMap, so the missing FX11 projection display is
            // no fault there; the line came at every session with the map on (2026-12-13).
            if (!GeelyClusterMap.available(this)) {
                appendLog("Cluster map: no cluster projection display among ${ClusterMapPresentation.describeDisplays(this)}")
            }
            return
        }
        val presentation = ClusterMapPresentation(this, display) { surface -> runOnUiThread { onClusterSurface(surface) } }
        // The system dismisses a presentation when its display goes away; allow a new one on resume.
        presentation.setOnDismissListener {
            if (clusterPresentation === presentation) {
                clusterPresentation = null
                updateClusterMapShown()
            }
        }
        try {
            presentation.show()
            clusterPresentation = presentation
            updateClusterMapShown()
            presentation.setStreamActive(SCREEN_TYPE_ALT in activeScreenStreamTypes)
            applyClusterTurnOverlay()
            Log.i(ClusterMapPresentation.TAG, "cluster presentation shown display=${display.displayId} name=${display.name}")
            appendLog("Cluster map: presentation shown display=${display.displayId} name=${display.name}")
            experimentDetail(ExperimentKeys.CLUSTER_MAP, "presentation shown display=${display.displayId}")
        } catch (error: RuntimeException) {
            Log.w(ClusterMapPresentation.TAG, "cluster presentation failed", error)
            appendLog("Cluster map: presentation failed ${error.javaClass.simpleName}: ${error.message}")
            experimentLog(ExperimentKeys.CLUSTER_MAP, "error: presentation failed ${ExperimentLog.errorName(error)}")
        }
    }

    private fun applyClusterTurnOverlay() {
        val overlay = CarPlayClusterDisplay.usesCustomTurnCard(AirPlayPersistence.loadClusterContent(this))
        val xPercent = AirPlayPersistence.loadClusterTurnCardOverlayXPercent(this)
        val yPercent = AirPlayPersistence.loadClusterTurnCardOverlayYPercent(this)
        val sizePercent = AirPlayPersistence.loadClusterTurnCardOverlaySizePercent(this)
        val cardNight = when (AirPlayPersistence.loadClusterTurnCardTheme(this)) {
            1 -> false
            2 -> true
            else -> darkMode
        }
        clusterPresentation?.let { presentation ->
            presentation.setTurnCardOverlay(xPercent, yPercent, sizePercent)
            presentation.setTurnCardOpacity(AirPlayPersistence.loadClusterTurnCardOpacityPercent(this))
            presentation.setTurnCardNightMode(cardNight)
            presentation.setTurnCardGuidance(if (overlay) clusterTurnGuidance else null)
        }
    }
    private fun dismissClusterPresentation() {
        val presentation = clusterPresentation
        clusterPresentation = null
        clusterSurface?.let { sink?.clearSurface(SCREEN_TYPE_ALT, it) }
        clusterSurface = null
        presentation?.let { runCatching { it.dismiss() } }
        controller?.setDashboardMapOutputVisible(false)
    }

    private fun onClusterSurface(surface: Surface?) {
        if (clusterSurface === surface) return
        clusterSurface?.let { old -> sink?.clearSurface(SCREEN_TYPE_ALT, old) }
        clusterSurface = surface
        // Never fall back to the main surface: two decoders must not draw into one Surface.
        if (surface != null && clusterOutputReady()) sink?.setSurface(SCREEN_TYPE_ALT, surface)
        updateClusterMapShown()
    }

    // Whether the running session's cluster stream was sized for a physical cluster display.
    private var clusterStreamOnDisplay = false

    // DiLink 3 creates its cluster display only after DiPlay first projects to the cluster, which can
    // finish after the session has already asked for the virtual fallback stream.
    private val clusterDisplayListener = object : android.hardware.display.DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {
            if (isDestroyed || !clusterMapInSession()) return
            val display = ClusterMapPresentation.findDisplay(this@CarPlayHostActivity)
            if (display?.displayId != displayId) return
            appendLog("Cluster map: display ${display.name} appeared")
            ensureClusterPresentation()
            if (controller != null && !clusterStreamOnDisplay) {
                reconnectAfterLoss("Cluster display appeared; requesting its stream")
            }
        }
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) = Unit
    }

    private fun clusterDisplayConfig(): AirPlayDisplayConfig? {
        clusterStreamOnDisplay = false
        if (!AirPlayPersistence.loadClusterMapEnabled(this)) return null
        // Geely's cluster panel is the stream: no scale presets, the safe area carries the readouts.
        val display = ClusterMapPresentation.findDisplay(this)
        if (display != null) {
            val size = ClusterMapPresentation.sizeOf(display)
            clusterStreamOnDisplay = true
            return GeelyClusterDisplay.streamConfig(
                AirPlayPersistence.loadClusterContent(this),
                safeAreaRect = AirPlayPersistence.loadClusterSafeAreaRect(this),
                markerXPercent = AirPlayPersistence.loadClusterMarkerXPercent(this),
                markerYPercent = AirPlayPersistence.loadClusterMarkerYPercent(this),
            ).also {
                MapMirrors.streamAspect = it.widthPixels.toDouble() / it.heightPixels
                appendLog("Cluster map: Geely instrument ${size.x}x${size.y}; stream ${it.widthPixels}x${it.heightPixels}; safeArea=${it.safeArea}")
            }
        }
        if (GeelyClusterMap.available(this)) {
            val requestedScale = AirPlayPersistence.loadClusterMapScalePercent(this)
            if (GeelyClusterMap.hudMode(this)) {
                // The small map in the free band of the windshield HUD. The iPhone draws a stream a few times the
                // window's size, as it would for a normal screen, and the window shows it scaled down.
                val rect = GeelyClusterMap.hudRect(this)
                val view = GeelyClusterMap.hudStream(this)
                fun streamAt(factor: Int) = CarPlayClusterDisplay.config(
                    rect.width * factor,
                    rect.height * factor,
                    100,
                    content = view.content,
                    markerXPercent = view.markerX,
                    markerYPercent = view.markerY,
                    baseSafeArea = AirPlayInsets(view.edge, view.edge, view.edge, view.edge),
                )
                // At most display 2's size, smaller than the 1760x720 main stream this decoder already takes.
                return streamAt(hudStreamFactor(view.factor, rect.width, rect.height)).also {
                    MapMirrors.streamAspect = it.widthPixels.toDouble() / it.heightPixels
                    GeelyClusterMap.hudStreamWindow = rect.width to rect.height
                    appendLog("HUD map (Geely): requesting ${it.widthPixels}x${it.heightPixels} for a ${rect.width}x${rect.height} window, " +
                        "content=${view.content} marker=${view.markerX},${view.markerY} edge=${view.edge}% safeArea=${it.safeArea}")
                    experimentLog(ExperimentKeys.HUD_MAP, "applied: stream ${it.widthPixels}x${it.heightPixels} " +
                        "for a ${rect.width}x${rect.height} window")
                }
            }
            // The stream has the size of the map window between the cluster's own readings.
            val window = GeelyClusterMap.layout(this)
            fun streamAt(scale: Int) = CarPlayClusterDisplay.config(
                window.width,
                window.height,
                scale,
                content = AirPlayPersistence.loadClusterContent(this),
                markerXPercent = AirPlayPersistence.loadClusterMarkerXPercent(this),
                markerYPercent = AirPlayPersistence.loadClusterMarkerYPercent(this),
                baseSafeArea = CarPlayClusterDisplay.VIRTUAL_SAFE_AREA_PERCENT,
            )
            val requested = streamAt(requestedScale)
            val effective = if (requestedScale > 100 && !largerCanvasSupport(requested).supported) streamAt(100) else requested
            return effective.also {
                MapMirrors.streamAspect = it.widthPixels.toDouble() / it.heightPixels
                GeelyClusterMap.hudStreamWindow = null
                appendLog("Cluster map (Geely): requesting ${it.widthPixels}x${it.heightPixels} safeArea=${it.safeArea} url=${it.initialUrl}")
            }
        }
        // Fallback for head units without physical cluster projection (e.g. DiLink 3.0/3.5 without digital cluster):
        // Provide standard virtual cluster stream (1280x720, 16:9 aspect) for CenterMapOverlay and MapEmbedService.
        MapMirrors.streamAspect = MapMirrors.VIRTUAL_STREAM_ASPECT
        return CarPlayClusterDisplay.config(
            widthPixels = 1280,
            heightPixels = 720,
            scalePercent = 100,
            content = AirPlayPersistence.loadClusterContent(this),
            baseSafeArea = CarPlayClusterDisplay.VIRTUAL_SAFE_AREA_PERCENT,
        ).also {
            appendLog("Cluster map: requesting virtual ${it.widthPixels}x${it.heightPixels} (16:9) stream for launcher/center card")
        }
    }

    // Hardware navigation belongs to the iPhone-rendered CarPlay UI, not Android View focus.
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val physicalKey = Triple(event.deviceId, event.keyCode, event.scanCode)
        val downOrUp = event.action == KeyEvent.ACTION_DOWN || event.action == KeyEvent.ACTION_UP
        if (downOrUp && physicalKey in legacySiriPresses) {
            if (event.action == KeyEvent.ACTION_UP) {
                legacySiriPresses.remove(physicalKey)
                requestLegacySiri(event.keyCode)
            }
            return true
        }
        // A release/repeat belongs to its original press even if a call, session or setting changed.
        if (downOrUp && siriKeyPresses.hasConsumedPress(physicalKey)) {
            siriKeyPresses.filter(physicalKey, event.action == KeyEvent.ACTION_DOWN, event.repeatCount == 0) {
                WheelZoomKeys.Action.PASS
            }
            return true
        }
        // Foreground fallback for head units with no accessible wheel-key service. The service
        // owns the same physical key when its input filter is active, so only one route fires.
        // Leave all existing remote/keyboard events completely untouched when the opt-in
        // remap is off. A consumed release still belongs to its original down after toggling.
        val remappedMedia = if (downOrUp &&
            (WheelZoomSettings.mediaPlayPause(this) || mediaKeyPresses.hasConsumedPress(physicalKey))) mediaKeyPresses.filter(
            physicalKey, event.action == KeyEvent.ACTION_DOWN, event.repeatCount == 0,
        ) {
            if (activeAirPlaySession == null || inCall(this) ||
                !WheelZoomSettings.isMediaPlayPauseKey(this, WheelKey.of(event))) {
                WheelZoomKeys.Action.PASS
            } else {
                val sent = controller?.sendMediaButton(CarPlayMediaButton.PLAY_PAUSE) == true
                if (sent) MediaPauseWitness.commandSent("assigned wheel key ${event.keyCode} -> CarPlay play/pause")
                appendLog("Media: assigned wheel key ${event.keyCode} -> CarPlay play/pause sent=$sent")
                WheelZoomKeys.Action.CONSUME
            }
        } else WheelZoomKeys.Action.PASS
        if (remappedMedia != WheelZoomKeys.Action.PASS) return true
        val overlayOpen = safeAreaEditorActive || quickMenu != null
        val knobPrimary = !overlayOpen && AndroidTvInputMode.shouldUseKnobAsPrimaryInput(this)
        val fromController = CarPlayRemoteKeys.fromExternalController(event, AirPlayPersistence.loadExternalController(this))
        val externalController = !overlayOpen && !knobPrimary && fromController
        val dispatched = (knobPrimary || externalController) && CarPlayRemoteKeys.dispatch(event, controller)
        if (fromController && event.repeatCount == 0) {
            // Each key press: the text is built only while the detailed log is on.
            ExperimentLog.detail(this, ExperimentKeys.EXTERNAL_CONTROLLER) {
                "key ${KeyEvent.keyCodeToString(event.keyCode)} action=${event.action} " + when {
                    overlayOpen -> "refused: DiPlay's menu is open"
                    knobPrimary && dispatched -> "sent as the knob, the primary input"
                    dispatched -> "sent to CarPlay"
                    controller == null -> "refused: no CarPlay session"
                    else -> "refused: no CarPlay key for it"
                }
            }
        }
        if (dispatched) {
            if (event.repeatCount == 0) {
                Log.d(
                    TAG,
                    "remote key ${KeyEvent.keyCodeToString(event.keyCode)} action=${event.action}",
                )
                if (externalController && !externalControllerLogged) {
                    externalControllerLogged = true
                    experimentLog(ExperimentKeys.EXTERNAL_CONTROLLER,
                        "applied: first key ${KeyEvent.keyCodeToString(event.keyCode)} went to CarPlay")
                }
            }
            return true
        }

        // During a CarPlay call the wheel's call key answers on the iPhone instead of the car's phone app.
        if (CarPlayCallKeys.onKey(this, event.keyCode, event.action == KeyEvent.ACTION_DOWN, controller)) return true

        // The wheel key service, when it runs, takes an assigned Siri key before this window sees it.
        val wheelKey = WheelKey.of(event)
        val assignedKey = WheelZoomSettings.isSiriKey(this, wheelKey)
        val doublePress = WheelZoomSettings.siriDoublePress(this)
        val activeSession = activeAirPlaySession
        val calling = inCall(this)
        pendingDoubleSiri?.let { pending ->
            if (!doublePress || !WheelZoomSettings.isSiriKey(this, pending.assignedKey) ||
                activeSession !== pending.session) {
                pendingDoubleSiri = null
                doubleSiriFirstPressWasInCall = false
                siriKey.reset()
            }
        }
        if (downOrUp && assignedKey && doublePress && activeSession != null) {
            var confirmed = false
            var confirmedPair = false
            var doubleAction: WheelSiriKey.DoublePressAction? = null
            val handledByService = WheelKeyService.observedDoubleSiri(event)
            if (handledByService && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                pendingDoubleSiri = null
                doubleSiriFirstPressWasInCall = false
                siriKey.reset()
            }
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 &&
                pendingDoubleSiri?.physicalKey == physicalKey) {
                pendingDoubleSiri = null
            }
            if (!handledByService && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                val intervalMillis = WheelZoomSettings.siriDoublePressIntervalMillis(this)
                doubleAction = siriKey.onDoublePress(event.eventTime, intervalMillis.toLong())
                if (doubleAction == WheelSiriKey.DoublePressAction.FIRST) {
                    doubleSiriFirstPressWasInCall = calling
                }
                confirmedPair = doubleAction == WheelSiriKey.DoublePressAction.CONFIRMED
                confirmed = confirmedPair && !doubleSiriFirstPressWasInCall
                if (confirmedPair) doubleSiriFirstPressWasInCall = false
                if (confirmed) {
                    pendingDoubleSiri = PendingAssignedSiriDoublePress(
                        physicalKey,
                        wheelKey,
                        event.keyCode,
                        activeSession,
                        event.eventTime,
                        intervalMillis,
                        WheelZoomSettings.siriTriggerDelayMillis(this),
                    )
                }
            }
            val matchingRelease = pendingDoubleSiri?.takeIf {
                event.action == KeyEvent.ACTION_UP && it.physicalKey == physicalKey
            }
            val release = matchingRelease?.takeIf {
                event.eventTime - it.confirmedAtMillis in 0L..WheelSiriKey.MAX_SECOND_PRESS_MILLIS
            }
            if (matchingRelease != null) pendingDoubleSiri = null
            if (release != null) {
                delayedDoubleSiri = release
                mainHandler.removeCallbacks(requestDelayedAssignedSiri)
                mainHandler.postDelayed(requestDelayedAssignedSiri, release.triggerDelayMillis.toLong())
            }
            return super.dispatchKeyEvent(event)
        }
        val assignedAction = if (downOrUp) siriKeyPresses.filter(
            physicalKey, event.action == KeyEvent.ACTION_DOWN, event.repeatCount == 0,
        ) {
            if (activeAirPlaySession == null || !assignedKey || inCall(this)) {
                return@filter WheelZoomKeys.Action.PASS
            }
            if (siriKey.opens(event.eventTime)) {
                val message = "Siri: assigned key ${event.keyCode} sent=${controller?.requestSiri() == true}"
                Log.i(WheelKeyService.TAG, message)
                appendLog(message)
            }
            WheelZoomKeys.Action.CONSUME
        } else WheelZoomKeys.Action.PASS
        if (assignedAction != WheelZoomKeys.Action.PASS) return true
        if (downOrUp && assignedKey) return super.dispatchKeyEvent(event)

        // Steering-wheel next/previous, claimed by the CarPlay screen itself. Head units give these keys to
        // whichever window is in front, and this is the only route that reaches CarPlay without the
        // wheel key service — which a head unit with no ADB cannot turn on at all.
        val mediaPress = CarPlayMediaButton.forCarPlayWindow(
            event.keyCode,
            sessionActive = activeAirPlaySession != null,
            inCall = inCall(this),
        )
        if (downOrUp && mediaPress != null) {
            // A media button is a tap, and some cars send each tap as an instant down/up pair: send once,
            // on the press. The release is swallowed rather than passed on, or the car's own player would
            // receive an unpaired key.
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                val sent = controller?.sendMediaButton(mediaPress) == true
                if (sent) MediaPauseWitness.commandSent("wheel key ${event.keyCode} -> CarPlay $mediaPress")
                appendLog("Media: wheel key ${event.keyCode} -> CarPlay $mediaPress sent=$sent")
            }
            return true
        }

        // Keep DiPlay's existing steering-wheel/voice-key Siri handling intact.
        if (!CarPlayMediaButton.opensSiri(event.keyCode)) return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_DOWN) legacySiriPresses.add(physicalKey)
        if (event.action == KeyEvent.ACTION_UP) {
            requestLegacySiri(event.keyCode)
        }
        return true
    }

    private fun requestLegacySiri(keyCode: Int) {
        val sent = controller?.requestSiri() == true
        appendLog("Siri: voice key $keyCode sent=$sent")
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            refreshConfiguration(source = ThemeModeDiagnostics.Source.WINDOW_FOCUS)
            applyFullscreenMode()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("carplay_night_active", darkMode)
        super.onSaveInstanceState(outState)
    }

    override fun onPause() {
        cancelTemporarySystemBars()
        gestureTracking = false
        mainHandler.removeCallbacks(watchHotspot)
        hostAppearanceResumed = false
        AppAppearanceRuntime.clearHost(this)
        nightModeController.pause()
        super.onPause()
    }

    override fun onStop() {
        fpsCounter?.stop()
        closePicturePanel()
        closeQuickMenu()
        // The controller, USB/iAP2 link, and VPN attachment intentionally outlive the UI.
        isActivityStarted = false
        GeelyHudBroadcasts.onScreen = false
        logThemeState(ThemeModeDiagnostics.Source.STOP, resources.configuration)
        mainHandler.removeCallbacks(pollConfiguration)
        super.onStop()
        if (!isFinishing && !isChangingConfigurations) {
            CenterMapOverlay.scheduleShow()
            LauncherBubble.scheduleShow()
        }
    }

    /** Shows the dashboard map as a card on the centre screen while DiPlay is in the background. */
    private fun showCenterMap() {
        if (isDestroyed || shuttingDown.get() || sink == null || isActivityStarted) return
        if (!AirPlayPersistence.loadCenterMapOverlay(this) || !AirPlayPersistence.loadClusterMapEnabled(this)) return
        if (MapMirrors.launcherShowsMap) return // the launcher has the map on its own screen
        // Without the stream the card would stay black; it follows once the stream starts.
        if (SCREEN_TYPE_ALT !in activeScreenStreamTypes) return
        if (!CenterMapOverlay.permitted(this)) {
            appendLog("Centre map: no permission to draw over other apps")
            return
        }
        // Without Usage Access or when auto-hide is disabled, the card shows over any app, as before.
        if (AirPlayPersistence.loadCenterMapAutoHide(this) && HomeScreenMonitor.hasAccess(this)) {
            val monitor = homeMonitor ?: HomeScreenMonitor(this, ::onHomeScreenVisible).also { homeMonitor = it }
            if (!monitor.running) {
                monitor.start() // its first answer shows the card
                return
            }
            if (homeScreenVisible != true) {
                CenterMapOverlay.hide()
                return
            }
        }
        if (CenterMapOverlay.shown) return
        val shown = CenterMapOverlay.show(applicationContext, MapMirrors.streamAspect, ::onCenterMapSurface) {
            OwnScreenStart.start(this, CarPlayScreen.intent(this).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), ::appendLog)
        }
        appendLog("Centre map: card ${if (shown) "shown" else "failed"} streamActive=${SCREEN_TYPE_ALT in activeScreenStreamTypes}")
    }

    private fun onHomeScreenVisible(visible: Boolean) {
        homeScreenVisible = visible
        appendLog("Centre map: home screen ${if (visible) "in front" else "not in front"}")
        if (!AirPlayPersistence.loadCenterMapAutoHide(this)) {
            homeMonitor?.stop()
            if (!isActivityStarted && !CenterMapOverlay.diPlayInFront()) showCenterMap()
        } else if (!visible) CenterMapOverlay.hide()
        else if (!isActivityStarted && !CenterMapOverlay.diPlayInFront()) showCenterMap()
    }

    private fun onCenterMapSurface(surface: Surface?) {
        MapMirrors.set(MapMirrors.CARD, surface)
        appendLog(if (surface != null) "Centre map: mirroring the dashboard stream" else "Centre map: mirror stopped")
    }

    // Tells the session whether its map is on the cluster now.
    private fun updateClusterMapShown() {
        // Wheel zoom needs a physical map; centre-screen copies must not suppress that eligibility.
        val surface = clusterSurface?.takeIf { it.isValid }
        val presentation = clusterPresentation
        val presented = surface != null && presentation?.isShowing == true && presentation.mapVisible &&
            presentation.outputSurface === surface
        controller?.setDashboardMapOutputVisible(presented)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        refreshConfiguration(newConfig, ThemeModeDiagnostics.Source.CALLBACK)
        applyFullscreenMode()
        stageStatusView?.maxWidth = (resources.displayMetrics.widthPixels * 0.78f).toInt()
        connectionHelpView?.maxWidth = (resources.displayMetrics.widthPixels * 0.78f).toInt()
        scrollLogsToBottom()
        videoView?.post {
            val view = videoView ?: return@post
            scheduleDisplaySize(view.width, view.height)
        }
    }

    override fun onMultiWindowModeChanged(isInMultiWindowMode: Boolean, newConfig: Configuration) {
        super.onMultiWindowModeChanged(isInMultiWindowMode, newConfig)
        if (isInMultiWindowMode) cancelTemporarySystemBars()
        applyFullscreenMode()
        videoView?.post {
            val view = videoView ?: return@post
            scheduleDisplaySize(view.width, view.height)
        }
    }

    override fun onDestroy() {
        CarPlayScreen.destroyed(this)
        CallCardOutput.detachHost(callCardHost)
        runCatching { unregisterReceiver(bluetoothOnReceiver) }
        mainHandler.removeCallbacks(hideTemporarySystemBars)
        dropHeldTouch()
        discardLastPicture()
        if (pictureCopyThreadStarted) pictureCopyThread.quitSafely()
        resetSidePanel()
        releaseSidePanelEffects()
        hostAppearanceResumed = false
        AppAppearanceRuntime.clearHost(this)
        nightModeController.pause()
        pictureBinding?.close()
        pictureBinding = null
        removeVideoSurfaceProbe()
        fallbackVideoView?.holder?.removeCallback(fallbackSurfaceCallback)
        mainHandler.removeCallbacks(refreshTurnOverlay)
        mainHandler.removeCallbacks(requestDelayedAssignedSiri)
        doubleSiriFirstPressWasInCall = false
        pendingDoubleSiri = null
        delayedDoubleSiri = null
        AirPlayPersistence.overlaySettingsListener = null
        com.shilapi.xcertplay.hud.NavigationOutputs.setTurnOverlayListener(null)
        getSystemService(android.hardware.display.DisplayManager::class.java)
            ?.unregisterDisplayListener(clusterDisplayListener)
        mainHandler.removeCallbacks(hideIdleCenterMap)
        mainHandler.removeCallbacks(releaseIdleCluster)
        homeMonitor?.stop()
        CenterMapOverlay.hide()
        if (CenterMapOverlay.requestShow == (::showCenterMap)) CenterMapOverlay.requestShow = null
        if (MapMirrors.sink === mirrorSink) {
            MapMirrors.sink = null
            MapMirrors.setStreamActive(false)
        }
        if (MapMirrors.onChanged === mirrorsChanged) MapMirrors.onChanged = null
        dismissClusterPresentation()
        mainHandler.removeCallbacks(applyDisplaySize)
        mainHandler.removeCallbacks(expireOldLogLines)
        mainHandler.removeCallbacks(pollConfiguration)
        videoSurfaceOwner.clear()
        currentSurfaceTexture = null
        fallbackVideoView = null
        fallbackVideoBounds = null
        runCatching { ExperimentLog.sessionEnded(this, CarMake.current(this), experimentSessionOwner) }
        sessionLog?.append(formattedLogLine("Activity destroyed finishing=$isFinishing " +
            "changingConfigurations=$isChangingConfigurations", System.currentTimeMillis()))
        // Only this window's sink: a newer CarPlay window may already have set its own.
        if (SessionLogLines.sink === sessionLinesSink) SessionLogLines.sink = null
        sessionLinesSink = null
        sessionLog?.close()
        sessionLog = null
        super.onDestroy()
    }

    private fun buildContentView(): View {
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val video = TextureView(this).apply {
            isOpaque = false
            surfaceTextureListener = textureListener
        }
        pictureBinding = CarPlayPicture.Binding(video)
        val gestureLayer = View(this).apply {
            isClickable = true
            setOnTouchListener { view, event -> onHostTouch(view, event) }
        }
        root.addView(video, FrameLayout.LayoutParams(-1, -1))
        blackCornerOverlay = CarPlayBlackCornerOverlay(this).also { overlay ->
            overlay.radiusDp = localCornerRadius()
            root.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        }
        // The quick menu dims the picture; below the gesture layer, so every touch still reaches CarPlay.
        dimOverlay = View(this).apply {
            setBackgroundColor(Color.argb(150, 0, 0, 0))
            visibility = View.GONE
            isClickable = false
            isFocusable = false
        }
        root.addView(dimOverlay, FrameLayout.LayoutParams(-1, -1))
        root.addView(gestureLayer, FrameLayout.LayoutParams(-1, -1))
        // Measure the preparation content naturally, then fit it inside the safe viewport.
        val viewport = object : FrameLayout(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
                getChildAt(0)?.measure(
                    View.MeasureSpec.makeMeasureSpec((measuredWidth - paddingLeft - paddingRight).coerceAtLeast(0), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                )
            }
        }.apply {
            isClickable = true
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        val icon = ImageView(this).apply {
            setImageResource(R.drawable.ic_carplay)
            contentDescription = getString(R.string.carplay)
        }
        panel.addView(icon, LinearLayout.LayoutParams(dp(88), dp(88)))
        val title = TextView(this).apply {
            text = getString(R.string.diplay)
            gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        panel.addView(title)
        val stage = TextView(this).apply {
            text = getString(R.string.getting_carplay_ready)
            gravity = Gravity.CENTER
        }
        panel.addView(stage)
        val instructions = TextView(this).apply {
            text = connectionInstructions(null)
            gravity = Gravity.CENTER
        }
        panel.addView(instructions)
        val help = TextView(this).apply {
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        panel.addView(help)
        val hotspotSettings = DiPlayButton(this).apply {
            text = getString(R.string.open_car_hotspot_settings)
            setOnClickListener { leaveForHotspotScreen(CarHotspotHelp.openHotspotSettings(this@CarPlayHostActivity)) }
        }
        val hotspotAuto = DiPlayButton(this).apply {
            setOnClickListener { acceptHotspotOffer() }
            hotspotAutoButton = this
        }
        val hotspotRow = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            visibility = View.GONE
            addView(hotspotSettings, LinearLayout.LayoutParams(dp(HOTSPOT_ACTION_WIDTH_DP), dp(64)))
            addView(hotspotAuto, LinearLayout.LayoutParams(dp(HOTSPOT_ACTION_WIDTH_DP), dp(64)).apply { topMargin = dp(12) })
            hotspotActions = this
        }
        panel.addView(hotspotRow, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(12) })
        val recovery = DiPlayButton(this).apply {
            text = getString(R.string.reset_carplay_wi_fi)
            visibility = View.GONE
            setOnClickListener { showDiPlayHome("wireless-recovery") }
            wifiRecoveryButton = this
        }
        panel.addView(recovery, LinearLayout.LayoutParams(dp(300), dp(64)).apply { bottomMargin = dp(12) })
        val retry = DiPlayButton(this).apply {
            text = getString(R.string.retry_carplay_connection)
            visibility = View.GONE
            setOnClickListener { retryStartupNow() }
            startupRetryButton = this
        }
        panel.addView(retry, LinearLayout.LayoutParams(dp(300), dp(64)).apply { bottomMargin = dp(12) })
        val back = DiPlayButton(this).apply {
            text = getString(R.string.back_to_diplay)
            setOnClickListener { showDiPlayHome() }
        }
        panel.addView(back, LinearLayout.LayoutParams(dp(300), dp(64)))
        val gestureHint = TextView(this).apply {
            text = settingsGestureHintText()
            gravity = Gravity.CENTER
        }
        panel.addView(gestureHint)
        paintWaitingScreen = {
            // The connection screen is DiPlay chrome: follow the app theme, not the day/night mode sent to CarPlay.
            val colors = WaitingScreenColors.of(appNight)
            viewport.setBackgroundColor(colors.background)
            title.setTextColor(colors.text)
            stage.setTextColor(colors.text)
            instructions.setTextColor(colors.secondary)
            help.setTextColor(colors.secondary)
            gestureHint.setTextColor(colors.secondary)
            val buttonPalette = DiPlayPalette.of(appNight)
            back.style(DiPlayButtonKind.PRIMARY, buttonPalette, overlay = false)
            retry.style(DiPlayButtonKind.SECONDARY, buttonPalette, overlay = false)
            recovery.style(DiPlayButtonKind.SECONDARY, buttonPalette, overlay = false)
            hotspotSettings.style(DiPlayButtonKind.SECONDARY, buttonPalette, overlay = false)
            hotspotAuto.style(DiPlayButtonKind.SECONDARY, buttonPalette, overlay = false)
        }
        paintWaitingScreen()
        viewport.addView(panel, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        root.addView(viewport, FrameLayout.LayoutParams(-1, -1))
        // Above the video and gesture layer, below the menus.
        sidePanelBlur = ImageView(this).apply {
            visibility = View.GONE
            scaleType = ImageView.ScaleType.FIT_XY
        }.also { root.addView(it, FrameLayout.LayoutParams(0, 0)) }
        sidePanel = buildSidePanel().also { root.addView(it, FrameLayout.LayoutParams(0, 0)) }
        sidePanelTab = buildSidePanelTab().also { root.addView(it, FrameLayout.LayoutParams(0, 0)) }
        var preparationHeight = -1
        fun updatePreparationLayout() {
            val height = viewport.height - viewport.paddingTop - viewport.paddingBottom
            if (height <= 0) return
            // Interpolate within the short viewport range; keep regular screens at their existing size.
            val fraction = ((height.toFloat() / resources.displayMetrics.density - 240f) / 240f).coerceIn(0f, 1f)
            fun size(short: Float, regular: Float) = short + (regular - short) * fraction
            fun spacing(short: Float, regular: Float) = dp(size(short, regular).toInt())
            val availableWidth = viewport.width - viewport.paddingLeft - viewport.paddingRight - dp(48)
            // A large font needs wider buttons: their height is fixed, and a second line would be cut off.
            val fontScale = resources.configuration.fontScale.coerceAtLeast(1f)
            fun fitted(widthDp: Int) = minOf((dp(widthDp) * fontScale).toInt(), availableWidth.coerceAtLeast(dp(48)))
            val buttonWidth = fitted(300)
            for (button in listOf(back, recovery, retry)) {
                if (button.layoutParams.width != buttonWidth) {
                    button.layoutParams = button.layoutParams.apply { width = buttonWidth }
                }
            }
            // Side by side where they fit: one row more would shrink the whole panel on a low screen.
            val gap = dp(12)
            val actionWidth = fitted(HOTSPOT_ACTION_WIDTH_DP)
            val beside = availableWidth >= 2 * actionWidth + gap
            val direction = if (beside) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            val actionParams = hotspotAuto.layoutParams as LinearLayout.LayoutParams
            if (actionParams.width != actionWidth || hotspotRow.orientation != direction) {
                hotspotRow.orientation = direction
                hotspotSettings.layoutParams = hotspotSettings.layoutParams.apply { width = actionWidth }
                hotspotAuto.layoutParams = actionParams.apply {
                    width = actionWidth
                    marginStart = if (beside) gap else 0
                    topMargin = if (beside) 0 else gap
                }
            }
            if (preparationHeight == height) return
            preparationHeight = height
            panel.setPadding(dp(24), spacing(16f, 32f), dp(24), spacing(16f, 32f))
            val iconSize = spacing(54f, 88f)
            icon.layoutParams = LinearLayout.LayoutParams(iconSize, iconSize)
            title.textSize = size(26f, 34f)
            title.setPadding(0, spacing(8f, 18f), 0, spacing(6f, 14f))
            stage.textSize = size(19f, 22f)
            instructions.textSize = size(15f, 17f)
            instructions.setPadding(0, spacing(8f, 14f), 0, spacing(12f, 24f))
            help.textSize = size(15f, 17f)
            help.setPadding(0, spacing(8f, 14f), 0, spacing(12f, 24f))
            for (button in listOf(back, recovery, retry, hotspotSettings, hotspotAuto)) {
                button.textSize = size(17f, 18f)
                button.layoutParams = button.layoutParams.apply { this.height = spacing(50f, 64f) }
            }
            gestureHint.textSize = size(12.5f, 13f)
            gestureHint.setPadding(0, spacing(10f, 20f), 0, 0)
        }
        fun fitPreparationContent() {
            val availableHeight = viewport.height - viewport.paddingTop - viewport.paddingBottom
            if (panel.height <= 0 || availableHeight <= 0) return
            val scale = minOf(1f, availableHeight.toFloat() / panel.height)
            panel.scaleX = scale
            panel.scaleY = scale
        }
        panel.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fitPreparationContent() }
        viewport.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updatePreparationLayout()
            fitPreparationContent()
        }
        ViewCompat.setOnApplyWindowInsetsListener(viewport) { _, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            viewport.setPadding(safe.left, safe.top, safe.right, safe.bottom)
            viewport.post { updatePreparationLayout() }
            insets
        }
        ViewCompat.requestApplyInsets(viewport)
        // Over the picture and the connection panel, under the quick menu.
        fpsCounter = FpsCounterOverlay(this, mainHandler) { sink?.liveVideoCounters() }.also { counter ->
            // CarPlay's picture is never mirrored, so the counter stays top-right in right-to-left locales too.
            root.addView(counter.view, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.RIGHT).apply {
                setMargins(0, dp(12), dp(12), 0)
            })
        }
        safeAreaEditor = buildSafeAreaEditor().apply { visibility = View.GONE }
        root.addView(safeAreaEditor, FrameLayout.LayoutParams(-1, -1))
        videoView = video
        directVideoOutput = AirPlayPersistence.loadDirectVideoOutput(this)
        observeVideoWindow(video)
        gestureOverlay = gestureLayer
        settingsGestureHint = gestureHint
        stageStatusView = stage
        connectionInstructionsView = instructions
        connectionHelpView = help
        connectionPanel = viewport
        updateDebugOverlays()
        return root
    }

    // DiPlay's side panel: placed over the part of the stream CarPlay leaves black (placeSidePanel), so it
    // follows the video when it is letterboxed; touches elsewhere still reach the gesture layer and CarPlay.
    private fun buildSidePanel(): LinearLayout {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            isClickable = true
            visibility = View.GONE
            background = sidePanelBackground()
        }
        panel.setOnTouchListener { view, event -> onSidePanelTouch(view, event) }
        val contents = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(24), dp(24), dp(24))
        }
        sidePanelContents = contents
        panel.addView(contents, LinearLayout.LayoutParams(-1, -1))
        contents.addView(android.widget.TextClock(this).apply {
            format24Hour = "HH:mm"
            format12Hour = "h:mm"
            textSize = 72f
            setTextColor(SIDE_PANEL_PRIMARY)
            gravity = Gravity.CENTER
        })
        return panel
    }

    // A rounded card like CarPlay's, with a grip on the edge that faces CarPlay.
    private fun sidePanelBackground(): Drawable {
        val card = GradientDrawable().apply {
            setColor(SIDE_PANEL_CARD)
            cornerRadius = dp(28).toFloat()
        }
        val across = sidePanelEdge != Gravity.TOP
        val grip = GradientDrawable().apply {
            // The grip sits in the black gap beside CarPlay, so it stays light in either theme.
            setColor(Color.rgb(170, 180, 190))
            cornerRadius = dp(3).toFloat()
            setSize(if (across) dp(6) else dp(72), if (across) dp(72) else dp(6))
        }
        grip.alpha = sidePanelGripAlpha
        sidePanelGrip = grip
        return LayerDrawable(arrayOf(card, grip)).apply {
            // A gap only towards CarPlay, with the grip in it; beside CarPlay the bottom ends level with its dock.
            val bottom = if (across) dp(6) else 0
            when (sidePanelEdge) {
                Gravity.TOP -> setLayerInset(0, 0, dp(10), 0, 0)
                Gravity.END -> setLayerInset(0, 0, 0, dp(10), bottom)
                else -> setLayerInset(0, dp(10), 0, 0, bottom)
            }
            setLayerInset(1, 0, 0, 0, bottom)
            setLayerGravity(1, when (sidePanelEdge) {
                Gravity.TOP -> Gravity.TOP or Gravity.CENTER_HORIZONTAL
                Gravity.END -> Gravity.RIGHT or Gravity.CENTER_VERTICAL
                else -> Gravity.LEFT or Gravity.CENTER_VERTICAL
            })
        }
    }

    /**
     * Drags the panel edge that faces CarPlay: the panel follows the finger, and on release CarPlay moves to the
     * declared share nearest to where the edge was let go (two thirds, half or one third of the screen), or to
     * the whole screen, closing the panel, when it was let go nearer the far side.
     */
    private fun onSidePanelTouch(panel: View, event: MotionEvent): Boolean {
        val screen = sidePanelScreen ?: return false
        val params = panel.layoutParams as? FrameLayout.LayoutParams ?: return false
        val vertical = sidePanelEdge == Gravity.TOP
        val raw = if (vertical) event.rawY else event.rawX
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // Only a touch near that edge drags; the rest of the panel keeps its taps.
                val distance = when (sidePanelEdge) {
                    Gravity.TOP -> event.y
                    Gravity.END -> panel.width - event.x
                    else -> event.x
                }
                if (distance > dp(56)) return false
                showSidePanelGripHint()
                val edge = when (sidePanelEdge) {
                    Gravity.TOP -> params.topMargin.toFloat()
                    Gravity.END -> (params.leftMargin + params.width).toFloat()
                    else -> params.leftMargin.toFloat()
                }
                sidePanelDrag = floatArrayOf(raw, edge)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val drag = sidePanelDrag ?: return false
                // CarPlay keeps at least a quarter of the screen and can take all of it.
                val quarter = sidePanelEdgeAt(screen, 0.25f)
                val whole = sidePanelEdgeAt(screen, 1f)
                val edge = (drag[1] + raw - drag[0]).coerceIn(minOf(quarter, whole), maxOf(quarter, whole))
                startSidePanelBlur()
                panel.alpha = if (sidePanelCarPlayShare(screen, edge) > SIDE_PANEL_CLOSE_SHARE) 0.5f else 1f
                when (sidePanelEdge) {
                    Gravity.TOP -> { params.topMargin = Math.round(edge); params.height = Math.round(screen.bottom - edge) }
                    Gravity.END -> { params.leftMargin = Math.round(screen.left); params.width = Math.round(edge - screen.left) }
                    else -> { params.leftMargin = Math.round(edge); params.width = Math.round(screen.right - edge) }
                }
                panel.layoutParams = params
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val drag = sidePanelDrag ?: return false
                sidePanelDrag = null
                panel.alpha = 1f
                val carPlay = sidePanelCarPlayShare(screen, drag[1] + raw - drag[0])
                if (event.actionMasked == MotionEvent.ACTION_UP && carPlay > SIDE_PANEL_CLOSE_SHARE) {
                    appendLog("Side panel closed by dragging its edge")
                    endSidePanelBlur()
                    showSidePanel(false)
                    if (sidePanelShown) videoView?.let { updateVideoLayout(it.width, it.height) }
                    return true
                }
                val sixths = CarPlayViewAreas.nearestSidePanelSixths(carPlay.toDouble())
                if (event.actionMasked == MotionEvent.ACTION_UP && sixths != SidePanelSettings.sixths(this)) {
                    SidePanelSettings.setSixths(this, sixths)
                    appendLog("Side panel resized: CarPlay $sixths/6 of the screen")
                    endSidePanelBlur()
                    showSidePanel(true)
                } else {
                    endSidePanelBlur()
                    videoView?.let { updateVideoLayout(it.width, it.height) }
                }
                return true
            }
        }
        return false
    }

    private fun showSidePanelGripHint() {
        if (sidePanelGripAlpha < 255) animateSidePanelGrip(255, 200L)
        mainHandler.removeCallbacks(sidePanelGripFade)
        mainHandler.postDelayed(sidePanelGripFade, SIDE_PANEL_TAB_HINT_MILLIS)
    }

    private fun animateSidePanelGrip(to: Int, millis: Long) {
        sidePanelGripAnimator?.cancel()
        sidePanelGripAnimator = ValueAnimator.ofInt(sidePanelGripAlpha, to).setDuration(millis).apply {
            addUpdateListener {
                sidePanelGripAlpha = it.animatedValue as Int
                sidePanelGrip?.alpha = sidePanelGripAlpha
            }
            start()
        }
    }

    // Where the panel edge is when CarPlay has [share] of the screen, and CarPlay's share with the edge at [edge].
    private fun sidePanelEdgeAt(screen: RectF, share: Float): Float = when (sidePanelEdge) {
        Gravity.TOP -> screen.top + screen.height() * share
        Gravity.END -> screen.right - screen.width() * share
        else -> screen.left + screen.width() * share
    }

    private fun sidePanelCarPlayShare(screen: RectF, edge: Float): Float = when (sidePanelEdge) {
        Gravity.TOP -> (edge - screen.top) / screen.height()
        Gravity.END -> (screen.right - edge) / screen.width()
        else -> (edge - screen.left) / screen.width()
    }

    // The panel's strip of the stream, mapped through the video's layout in the window.
    private fun placeSidePanel(viewWidth: Int, viewHeight: Int) {
        val panel = sidePanel ?: return
        val display = sessionDisplay ?: return
        val strip = display.viewAreas?.let { it.panelRect(it.current) } ?: return
        val content = contentRect(viewWidth, viewHeight)
        val scaleX = content.width / display.width
        val scaleY = content.height / display.height
        val left = Math.round(content.left + strip.originX * scaleX)
        val top = Math.round(content.top + strip.originY * scaleY)
        panel.layoutParams = FrameLayout.LayoutParams(
            Math.round(content.left + (strip.originX + strip.width) * scaleX) - left,
            Math.round(content.top + (strip.originY + strip.height) * scaleY) - top,
            // Stream coordinates are physical pixels, independent of the UI's reading direction.
            Gravity.TOP or Gravity.LEFT,
        ).apply { leftMargin = left; topMargin = top }
        val screen = display.viewAreas?.let { it.layoutArea(it.current) } ?: return
        sidePanelScreen = sidePanelScreenRect(viewWidth, viewHeight)
        sidePanelEdge = when {
            strip.height < screen.height -> Gravity.TOP
            strip.originX > screen.originX -> Gravity.START
            else -> Gravity.END
        }
        panel.background = sidePanelBackground()
    }

    // The whole screen CarPlay lays out by (the panel's strip included), in the window.
    private fun sidePanelScreenRect(viewWidth: Int, viewHeight: Int): RectF? {
        val display = sessionDisplay ?: return null
        val screen = display.viewAreas?.let { it.layoutArea(it.current) } ?: return null
        val content = contentRect(viewWidth, viewHeight)
        val scaleX = content.width / display.width
        val scaleY = content.height / display.height
        return RectF(content.left + screen.originX * scaleX, content.top + screen.originY * scaleY,
            content.left + (screen.originX + screen.width) * scaleX, content.top + (screen.originY + screen.height) * scaleY)
    }

    // A small pill on CarPlay's edge, a little in from the screen edge, whose own back swipe the head unit keeps.
    private fun buildSidePanelTab(): View = View(this).apply {
        visibility = View.GONE
        setOnTouchListener { view, event -> onSidePanelTabTouch(view, event) }
    }

    private fun placeSidePanelTab(viewWidth: Int, viewHeight: Int) {
        val tab = sidePanelTab ?: return
        val from = sidePanelOpenEdge()
        val screen = sidePanelScreenRect(viewWidth, viewHeight)
        if (from == null || screen == null || sidePanelTabDrag != null) {
            if (sidePanelTabDrag == null) tab.visibility = View.GONE
            return
        }
        val across = from != Gravity.BOTTOM
        val reach = dp(64)
        val length = dp(160)
        if (from != sidePanelTabFrom) tab.background = sidePanelTabPill(from).apply { alpha = if (sidePanelTabHint) 255 else 0 }
        sidePanelTabFrom = from
        val areas = sessionDisplay?.viewAreas
        if (areas !== sidePanelTabHintFor) {
            sidePanelTabHintFor = areas
            showSidePanelTabHint()
        }
        val params = FrameLayout.LayoutParams(if (across) reach else length, if (across) length else reach,
            Gravity.TOP or Gravity.LEFT).apply {
            leftMargin = Math.round(when (from) {
                Gravity.BOTTOM -> screen.centerX() - length / 2f
                Gravity.LEFT -> screen.left
                else -> screen.right - reach
            })
            topMargin = Math.round(if (across) screen.centerY() - length / 2f else screen.bottom - reach)
        }
        val old = tab.layoutParams as? FrameLayout.LayoutParams
        if (old == null || old.width != params.width || old.height != params.height ||
            old.leftMargin != params.leftMargin || old.topMargin != params.topMargin) tab.layoutParams = params
        tab.visibility = View.VISIBLE
    }

    private fun showSidePanelTabHint() {
        sidePanelTabHint = true
        sidePanelTab?.background?.let { pill ->
            if (pill.alpha < 255) ObjectAnimator.ofInt(pill, "alpha", pill.alpha, 255).setDuration(200L).start()
        }
        mainHandler.removeCallbacks(sidePanelTabFade)
        mainHandler.postDelayed(sidePanelTabFade, SIDE_PANEL_TAB_HINT_MILLIS)
    }

    private fun sidePanelTabPill(from: Int): Drawable {
        val across = from != Gravity.BOTTOM
        val pill = GradientDrawable().apply {
            setColor(0xDDFFFFFF.toInt())
            setStroke(dp(1), 0x66000000)
            cornerRadius = dp(4).toFloat()
            setSize(if (across) dp(8) else dp(88), if (across) dp(88) else dp(8))
        }
        return LayerDrawable(arrayOf(pill)).apply {
            setLayerGravity(0, when (from) {
                Gravity.BOTTOM -> Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                Gravity.LEFT -> Gravity.LEFT or Gravity.CENTER_VERTICAL
                else -> Gravity.RIGHT or Gravity.CENTER_VERTICAL
            })
            when (from) {
                Gravity.BOTTOM -> setLayerInsetBottom(0, dp(20))
                Gravity.LEFT -> setLayerInsetLeft(0, dp(20))
                else -> setLayerInsetRight(0, dp(20))
            }
        }
    }

    /**
     * The tab follows the finger out as the panel itself; on release CarPlay moves to the declared share nearest to
     * where it was let go, and nothing happens when it was let go nearer the screen edge. A tap shows the pill again.
     */
    private fun onSidePanelTabTouch(tab: View, event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            sidePanelTabToCarPlay = false
            dropHeldSidePanelTabTouch()
        }
        if (sidePanelTabToCarPlay) {
            forwardSidePanelTabTouch(tab, event)
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                sidePanelTabToCarPlay = false
            }
            return true
        }
        val panel = sidePanel ?: return false
        val vertical = sidePanelOpenEdge() == Gravity.BOTTOM
        val position = if (vertical) tab.y + event.y else tab.x + event.x
        val across = if (vertical) tab.x + event.x else tab.y + event.y
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val from = sidePanelOpenEdge() ?: return false
                val view = videoView ?: return false
                sidePanelScreen = sidePanelScreenRect(view.width, view.height) ?: return false
                sidePanelEdge = when (from) {
                    Gravity.BOTTOM -> Gravity.TOP
                    Gravity.LEFT -> Gravity.END
                    else -> Gravity.START
                }
                // The panel comes out from the left towards the right, otherwise towards smaller x or y.
                sidePanelTabDrag = floatArrayOf(position, 0f, across, if (from == Gravity.LEFT) 1f else -1f)
                holdSidePanelTabTouch(event)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val drag = sidePanelTabDrag ?: return false
                val screen = sidePanelScreen ?: return false
                if (drag[1] == 0f) {
                    when (sidePanelTabIntent((position - drag[0]) * drag[3], Math.abs(across - drag[2]), dp(8).toFloat())) {
                        SidePanelTabIntent.UNDECIDED -> {
                            holdSidePanelTabTouch(event)
                            return true
                        }
                        SidePanelTabIntent.CARPLAY -> {
                            handSidePanelTabTouchToCarPlay(tab, event)
                            return true
                        }
                        SidePanelTabIntent.OPEN_PANEL -> dropHeldSidePanelTabTouch()
                    }
                }
                drag[1] = 1f
                tab.alpha = 0f
                startSidePanelBlur()
                val quarter = sidePanelEdgeAt(screen, 0.25f)
                val whole = sidePanelEdgeAt(screen, 1f)
                val edge = position.coerceIn(minOf(quarter, whole), maxOf(quarter, whole))
                panel.alpha = if (sidePanelCarPlayShare(screen, edge) > SIDE_PANEL_CLOSE_SHARE) 0.5f else 1f
                panel.layoutParams = (panel.layoutParams as FrameLayout.LayoutParams).apply {
                    gravity = Gravity.TOP or Gravity.LEFT
                    when (sidePanelEdge) {
                        Gravity.TOP -> { leftMargin = Math.round(screen.left); width = Math.round(screen.width()); topMargin = Math.round(edge); height = Math.round(screen.bottom - edge) }
                        Gravity.END -> { leftMargin = Math.round(screen.left); width = Math.round(edge - screen.left); topMargin = Math.round(screen.top); height = Math.round(screen.height()) }
                        else -> { leftMargin = Math.round(edge); width = Math.round(screen.right - edge); topMargin = Math.round(screen.top); height = Math.round(screen.height()) }
                    }
                }
                if (panel.visibility != View.VISIBLE) {
                    panel.background = sidePanelBackground()
                    panel.visibility = View.VISIBLE
                }
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> {
                // More fingers never drag the panel (the settings swipe, a pinch): they go to CarPlay.
                if (sidePanelTabDrag?.get(1) == 0f) handSidePanelTabTouchToCarPlay(tab, event)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val drag = sidePanelTabDrag ?: return false
                if (drag[1] == 0f) {
                    // Not a drag: a tap goes to CarPlay under the tab and shows the pill again.
                    if (event.actionMasked == MotionEvent.ACTION_UP) {
                        handSidePanelTabTouchToCarPlay(tab, event)
                        sidePanelTabToCarPlay = false
                        showSidePanelTabHint()
                    } else {
                        dropHeldSidePanelTabTouch()
                        sidePanelTabDrag = null
                    }
                    return true
                }
                sidePanelTabDrag = null
                panel.alpha = 1f
                tab.alpha = 1f
                val screen = sidePanelScreen
                val carPlay = if (screen != null) sidePanelCarPlayShare(screen, position) else null
                if (event.actionMasked == MotionEvent.ACTION_UP && carPlay != null && carPlay <= SIDE_PANEL_CLOSE_SHARE) {
                    SidePanelSettings.setSixths(this, CarPlayViewAreas.nearestSidePanelSixths(carPlay.toDouble()))
                    appendLog("Side panel opened from its tab: CarPlay ${SidePanelSettings.sixths(this)}/6 of the screen")
                    showSidePanel(true)
                }
                endSidePanelBlur()
                if (!sidePanelShown) panel.visibility = View.GONE
                videoView?.let { updateVideoLayout(it.width, it.height) }
                return true
            }
        }
        return false
    }

    private fun holdSidePanelTabTouch(event: MotionEvent) {
        if (sidePanelTabHeld.isEmpty()) {
            mainHandler.postDelayed(sidePanelTabLongPress, ViewConfiguration.getLongPressTimeout().toLong())
        }
        sidePanelTabHeld += MotionEvent.obtain(event)
    }

    private fun dropHeldSidePanelTabTouch() {
        mainHandler.removeCallbacks(sidePanelTabLongPress)
        sidePanelTabHeld.forEach(MotionEvent::recycle)
        sidePanelTabHeld.clear()
    }

    /** The touch on the tab is not a drag: CarPlay gets what it held back, [event], and the rest of the touch. */
    private fun handSidePanelTabTouchToCarPlay(tab: View, event: MotionEvent? = null) {
        mainHandler.removeCallbacks(sidePanelTabLongPress)
        sidePanelTabHeld.forEach { held ->
            forwardSidePanelTabTouch(tab, held)
            held.recycle()
        }
        sidePanelTabHeld.clear()
        event?.let { forwardSidePanelTabTouch(tab, it) }
        sidePanelTabDrag = null
        sidePanelTabToCarPlay = true
    }

    /** Delivers a tab touch to the CarPlay touch layer under the tab, in that layer's coordinates. */
    private fun forwardSidePanelTabTouch(tab: View, event: MotionEvent) {
        val layer = gestureOverlay ?: return
        val forwarded = MotionEvent.obtain(event)
        forwarded.offsetLocation(tab.x - layer.x, tab.y - layer.y)
        try {
            onHostTouch(layer, forwarded)
        } finally {
            forwarded.recycle()
        }
    }

    /**
     * Blurs CarPlay and the panel's contents while the panel edge moves, as CarPlay blurs apps whose size changes:
     * CarPlay's last picture, copied small and blurred, covers the video until the finger lifts.
     * Android 12 and later only (RenderEffect).
     */
    private fun startSidePanelBlur() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || sidePanelBlurring) return
        val overlay = sidePanelBlur ?: return
        val view = videoView ?: return
        sidePanelBlurring = true
        sidePanelBlurActive = true
        val generation = ++sidePanelBlurGeneration
        mainHandler.removeCallbacks(sidePanelBlurEnd)
        overlay.animate().cancel()
        val radius = dp(24).toFloat()
        val contents = dp(32).toFloat()
        sidePanelContents?.setRenderEffect(
            RenderEffect.createBlurEffect(contents, contents, Shader.TileMode.DECAL))
        val content = contentRect(view.width, view.height)
        val width = (content.width / 4).toInt().coerceAtLeast(1)
        val height = (content.height / 4).toInt().coerceAtLeast(1)
        val show = { picture: Bitmap ->
            if (generation == sidePanelBlurGeneration && sidePanelBlurActive) {
                overlay.setImageBitmap(picture)
                overlay.layoutParams = FrameLayout.LayoutParams(Math.round(content.width), Math.round(content.height),
                    Gravity.TOP or Gravity.LEFT).apply {
                    leftMargin = Math.round(content.left)
                    topMargin = Math.round(content.top)
                }
                overlay.setRenderEffect(RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP))
                overlay.alpha = 1f
                overlay.visibility = View.VISIBLE
            }
        }
        val surface = fallbackVideoView
        if (surface != null) {
            val picture = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            runCatching {
                PixelCopy.request(surface, picture, { result ->
                    if (result == PixelCopy.SUCCESS) show(picture)
                }, mainHandler)
            }
        } else {
            (view as? TextureView)?.getBitmap(width, height)?.let(show)
        }
    }

    // Lifts the blur when the finger lifts; CarPlay then blurs its own picture while it changes size.
    private fun endSidePanelBlur() {
        if (!sidePanelBlurring) return
        sidePanelBlurring = false
        mainHandler.removeCallbacks(sidePanelBlurEnd)
        mainHandler.post(sidePanelBlurEnd)
    }

    private fun showSidePanel(show: Boolean) {
        val areas = sessionDisplay?.viewAreas ?: return
        val view = videoView ?: return
        val split = isMultiWindowActive()
        val portrait = if (split) screenPortrait() else view.height > view.width
        val target = if (show) areas.sidePanel(portrait, SidePanelSettings.sixths(this)) else areas.indexFor(view.width, view.height, split, portrait)
        val sent = target != null && controller?.showViewArea(target) == true
        appendLog("Side panel ${if (show) "shown" else "hidden"}: view area $target sent=$sent")
        if (!sent || target == null) return
        areas.use(target)
        sidePanelShown = show
        sidePanel?.visibility = if (show) View.VISIBLE else View.GONE
        if (show) showSidePanelGripHint()
        updateVideoLayout(view.width, view.height)
    }

    private fun resetSidePanel() {
        sidePanelShown = false
        sidePanel?.visibility = View.GONE
        videoView?.let { placeSidePanelTab(it.width, it.height) }
    }

    // Stops the hints and the blur of a host that goes away.
    private fun releaseSidePanelEffects() {
        dropHeldSidePanelTabTouch()
        sidePanelTabToCarPlay = false
        mainHandler.removeCallbacks(sidePanelGripFade)
        mainHandler.removeCallbacks(sidePanelTabFade)
        mainHandler.removeCallbacks(sidePanelBlurEnd)
        sidePanelGripAnimator?.cancel()
        sidePanelBlurring = false
        sidePanelBlurActive = false
        sidePanelBlur?.animate()?.cancel()
        sidePanelBlur?.setImageDrawable(null)
    }

    // The screen edge the side panel would take now (where its tab is), or null when it is shown or unavailable.
    private fun sidePanelOpenEdge(): Int? {
        if (sidePanelShown) return null
        val areas = sessionDisplay?.viewAreas ?: return null
        val view = videoView ?: return null
        val portrait = if (isMultiWindowActive()) screenPortrait() else view.height > view.width
        val index = areas.sidePanel(portrait, SidePanelSettings.sixths(this)) ?: return null
        return when {
            portrait -> Gravity.BOTTOM
            areas.areas[index].originX > 0 -> Gravity.LEFT
            else -> Gravity.RIGHT
        }
    }

    private val overlayPalette: DiPlayPalette get() = DiPlayPalette.of(appNight)
    private val MENU_BACKGROUND: Int get() = overlayPalette.overlayBackground
    // The side panel card follows the app theme: black when dark, white (for now) when light.
    private val SIDE_PANEL_CARD: Int get() = if (appNight) Color.BLACK else Color.WHITE
    private val SIDE_PANEL_PRIMARY: Int get() = MENU_PRIMARY
    private val MENU_PRIMARY: Int get() = overlayPalette.overlayPrimaryText
    private val MENU_SECONDARY: Int get() = overlayPalette.overlaySecondaryText

    private fun refreshAppAppearance() {
        val nextNight = resolveAppNightNow(darkMode)
        if (nextNight == appNight) return
        appNight = nextNight
        paintWaitingScreen()
        refreshQuickMenu()

        safeAreaCard?.let { card ->
            safeAreaEditorView?.applyPalette(overlayPalette)
            card.background = safeAreaCardBackground()
            (card.getChildAt(0) as? TextView)?.setTextColor(MENU_PRIMARY)
            (card.getChildAt(1) as? TextView)?.setTextColor(MENU_SECONDARY)
            (card.getChildAt(2) as? ViewGroup)?.let { buttons ->
                for (index in 0 until buttons.childCount) {
                    (buttons.getChildAt(index) as? DiPlayButton)?.style(
                        if (index == 0) DiPlayButtonKind.PRIMARY else DiPlayButtonKind.SECONDARY, overlayPalette, overlay = true)
                }
            }
        }
        sidePanel?.let { panel ->
            panel.background = sidePanelBackground()
            val contents = sidePanelContents ?: return@let
            (contents.getChildAt(0) as? TextView)?.setTextColor(SIDE_PANEL_PRIMARY)
        }
        (picturePanel as? CarPlayPicturePanel)?.applyPalette(overlayPalette)
    }

    private fun settingsGestureHintText(): String =
        if (gestureFingerCount == 0) getString(R.string.settings_gesture_disabled_hint)
        else getString(R.string.open_diplay_settings_hint, gestureFingerCount)

    private fun mfiTargetLabel(target: MfiTarget): String = when (target) {
        MfiTarget.LOCAL -> getString(R.string.local_offline)
        MfiTarget.USB_CH341 -> getString(R.string.usb_ch341)
        MfiTarget.I2C -> getString(R.string.i2c)
        MfiTarget.REMOTE -> getString(R.string.remote)
    }

    /** The boundaries lie over the picture itself; the buttons stand in the middle, where no boundary is dragged. */
    private fun buildSafeAreaEditor(): View {
        val editor = SafeAreaEditorView(this, overlayPalette).apply { isFocusable = false }
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun add(text: Int, kind: DiPlayButtonKind, onClick: () -> Unit) = DiPlayButton(this).apply {
            setText(text)
            style(kind, overlayPalette, overlay = true)
            setOnClickListener { onClick() }
            buttons.addView(this, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            })
        }
        add(R.string.save_and_reconnect, DiPlayButtonKind.PRIMARY) {
            safeAreaEditorView?.currentRectForSource()?.let(::saveSafeArea)
        }
        add(R.string.safe_area_full_screen, DiPlayButtonKind.SECONDARY) { saveSafeArea(null) }
        safeAreaCancel = add(R.string.cancel, DiPlayButtonKind.SECONDARY) { closeSafeAreaEditor() }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = safeAreaCardBackground()
            isClickable = true
            isFocusable = false
            setPadding(dp(20), dp(16), dp(20), dp(16))
            addView(menuText(getString(R.string.safe_area), 22f, MENU_PRIMARY, bold = true))
            addView(menuText(getString(R.string.safe_area_editor_hint), 15f, MENU_SECONDARY).apply {
                setPadding(0, dp(6), 0, dp(6))
            })
            addView(buttons)
        }
        safeAreaEditorView = editor
        safeAreaCard = card
        return FrameLayout(this).apply {
            isClickable = true
            isFocusable = false
            addView(editor, FrameLayout.LayoutParams(-1, -1))
            addView(card, FrameLayout.LayoutParams(dp(SAFE_AREA_CARD_WIDTH_DP), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        }
    }

    private fun safeAreaCardBackground() = GradientDrawable().apply {
        setColor(MENU_BACKGROUND)
        cornerRadius = dp(24).toFloat()
    }

    private fun menuText(
        text: String,
        sizeSp: Float,
        color: Int,
        bold: Boolean = false,
    ): TextView = TextView(this).apply {
        this.text = text
        textSize = sizeSp
        setTextColor(color)
        typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        includeFontPadding = false
    }

    private data class CanvasSupport(val supported: Boolean, val reason: String, val details: String)

    private fun largerCanvasSupport(display: AirPlayDisplayConfig): CanvasSupport =
        if (maxOf(display.widthPixels, display.heightPixels) > 3840 || minOf(display.widthPixels, display.heightPixels) > 2160) {
            CanvasSupport(false, "canvas_4k_limit", "Decoder capability check skipped: canvas exceeds enlargement limit")
        } else decoderCanvasSupport(display)

    private fun decoderCanvasSupport(display: AirPlayDisplayConfig): CanvasSupport = try {
        val mime = if (sessionHevc) MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC
        // Match MediaCodec.createDecoderByType's first suitable decoder; do not silently force
        // an enlarged stream through a software decoder on a slower head unit.
        val decoder = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull {
            !it.isEncoder && it.supportedTypes.any { type -> type.equals(mime, ignoreCase = true) }
        }
        if (decoder == null) {
            CanvasSupport(false, "no_decoder", "Decoder capability mime=$mime result=no_decoder")
        } else {
            val hardware = if (Build.VERSION.SDK_INT >= 29) decoder.isHardwareAccelerated
                else !decoder.name.startsWith("OMX.google.") && !decoder.name.startsWith("c2.android.")
            val video = decoder.getCapabilitiesForType(mime).videoCapabilities
            val sizeSupported = video?.isSizeSupported(display.widthPixels, display.heightPixels) == true
            val rateSupported = sizeSupported && video?.areSizeAndRateSupported(
                display.widthPixels, display.heightPixels, display.fps.toDouble()) == true
            val reason = when {
                !hardware -> "software_decoder"
                sessionHevc && hevcSoftwareDecoderEnabled -> "software_hevc_selected"
                video == null -> "no_video_capabilities"
                !sizeSupported -> "canvas_dimensions_unsupported"
                !rateSupported -> "frame_rate_unsupported"
                else -> "supported"
            }
            CanvasSupport(reason == "supported", reason,
                "Decoder capability codec=${decoder.name} mime=$mime hardware=$hardware " +
                    "sizeSupported=$sizeSupported rateSupported=$rateSupported " +
                    "widths=${video?.supportedWidths} heights=${video?.supportedHeights} " +
                    "alignment=${video?.widthAlignment}x${video?.heightAlignment} " +
                    "fpsRange=${video?.supportedFrameRates} result=$reason")
        }
    } catch (error: Exception) {
        CanvasSupport(false, "capability_query_${error.javaClass.simpleName}",
            "Decoder capability query failed error=${error.javaClass.simpleName}")
    }

    private fun createAirPlayConfig(size: DisplaySize): AirPlayConfig {
        val alignedSize = evenDisplaySize(size)
        val physical = resolvePhysicalSize(alignedSize)
        val knobPrimary = AndroidTvInputMode.shouldUseKnobAsPrimaryInput(this)
        val baseDisplay = AirPlayDisplayConfig(
            widthPixels = alignedSize.width,
            heightPixels = alignedSize.height,
            widthPhysicalMm = physical.widthMm,
            heightPhysicalMm = physical.heightMm,
            fps = fps,
            // Tell CarPlay to use its native knob/focus model on Android TV and other non-touch
            // hosts. Touch-capable head units remain touchscreen-primary.
            primaryInputDevice = if (knobPrimary) 3 else 1,
        )
        appendLog(
            "CarPlay primary input=${if (knobPrimary) "knob" else "touch"} " +
                "tv=${AndroidTvInputMode.isTelevision(this)} " +
                "touchscreen=${resources.configuration.touchscreen}",
        )
        val requestedResolutionPercent = displayScalePercent
        val requestedResolutionDisplay = CarPlayDisplayScale.applyPercent(baseDisplay, requestedResolutionPercent)
        var resolutionDisplay = requestedResolutionDisplay
        val requestedPercent = uiScalePercent
        var scaledDisplay = CarPlayUiScale.apply(resolutionDisplay, uiScalePercent)
        val candidate = scaledDisplay
        var support = when {
            uiScalePercent < CarPlayUiScale.DEFAULT && scaledDisplay === resolutionDisplay ->
                CanvasSupport(false, "canvas_4k_limit", "Decoder capability check skipped: canvas exceeds enlargement limit")
            uiScalePercent < CarPlayUiScale.DEFAULT || scaledDisplay.widthPixels > baseDisplay.widthPixels ||
                scaledDisplay.heightPixels > baseDisplay.heightPixels -> largerCanvasSupport(scaledDisplay)
            else -> CanvasSupport(true, "not_enlarging", "Decoder capability enlargement check not required")
        }
        var smallerUiFallback = false
        var resolutionFallback = false
        if (!support.supported && uiScalePercent < CarPlayUiScale.DEFAULT) {
            val failedCanvas = support
            smallerUiFallback = true
            uiScalePercent = CarPlayUiScale.DEFAULT
            AirPlayPersistence.saveUiScalePercent(this, uiScalePercent)
            scaledDisplay = resolutionDisplay
            appendLog("Larger CarPlay canvas unavailable reason=${failedCanvas.reason}; using Default icon and text size")
            // Removing the smaller-controls enlargement may leave a separately enlarged resolution.
            if (displayScalePercent > 100) {
                val resolutionSupport = largerCanvasSupport(scaledDisplay)
                support = resolutionSupport.copy(
                    reason = if (resolutionSupport.supported) failedCanvas.reason else resolutionSupport.reason,
                    details = "${failedCanvas.details}\n${resolutionSupport.details}",
                )
            }
        }
        if (!support.supported && displayScalePercent > 100) {
            resolutionFallback = true
            displayScalePercent = 100
            AirPlayPersistence.saveDisplayScalePercent(this, displayScalePercent)
            AirPlayPersistence.saveDisplayScaleTenths(this, CarPlayDisplayScale.DEFAULT_TENTHS)
            resolutionDisplay = baseDisplay
            scaledDisplay = CarPlayUiScale.apply(resolutionDisplay, uiScalePercent)
            appendLog("Enlarged CarPlay resolution unavailable reason=${support.reason}; using 100%")
        }
        if (smallerUiFallback || resolutionFallback) {
            runOnUiThread {
                android.widget.Toast.makeText(this,
                    getString(if (resolutionFallback) R.string.resolution_canvas_unsupported
                        else R.string.this_head_unit_cannot_use_the_smaller_size_at_this_resolut),
                    android.widget.Toast.LENGTH_LONG).show()
            }
        }
        appendLog("CarPlay size=${CarPlayUiScale.label(uiScalePercent)} canvas=${scaledDisplay.widthPixels}x${scaledDisplay.heightPixels}")
        val nativeMasks = blackCornerRadiusDp == CarPlayBlackCornerOverlay.IPHONE_MASK
        val disableSafeArea = mainDisplayDisableSafeArea || nativeMasks
        val display = scaledDisplay.copy(
            safeArea = if (disableSafeArea) null else AirPlaySafeArea.toInsets(
                mapping = AirPlayPersistence.loadSafeAreaRect(this, size.width, size.height),
                activityWidthPixels = size.width,
                activityHeightPixels = size.height,
                displayWidthPixels = scaledDisplay.widthPixels,
                displayHeightPixels = scaledDisplay.heightPixels,
            ),
            safeAreaDrawOutside = if (nativeMasks) false else safeAreaDrawOutside,
            mainDisplayCornerMasks = if (disableSafeArea) true else null,
            mainDisplayDisableSafeArea = disableSafeArea,
            useIphoneCornerMask = nativeMasks,
        )
        // A fixed dock, split-screen support or the side panel declares several areas the car switches
        // between live. A session that starts in split screen sizes its canvas to that window, so it keeps
        // the plain canvas and one area for it.
        val inSplitScreen = isMultiWindowActive()
        // The whole screen and CarPlay's full window in each orientation: the system bars take their
        // place in both, so a remembered split window is sized against the window of its orientation.
        val screen = android.util.DisplayMetrics().also { windowManager.defaultDisplay.getRealMetrics(it) }
        val savedDock = CarPlayDock.load(this)
        val dock = CarPlayDock.forSession(savedDock, portrait = screen.heightPixels > screen.widthPixels)
            .also { sessionDock = it }
        if (dock != savedDock) appendLog("Dock: automatic → ${dock.name.lowercase()} beside the side panel")
        val screenLong = maxOf(screen.widthPixels, screen.heightPixels)
        val screenShort = minOf(screen.widthPixels, screen.heightPixels)
        val (landscapeWindow, portraitWindow) = SplitScreenSettings.turnedWindows(size.width, size.height,
            screen.widthPixels, screen.heightPixels)
        // Before DiPlay has seen a split window, expect one from the screen, its bars and Android's divider.
        val statusBar = systemDimension("status_bar_height")
        val navigationBar = systemDimension("navigation_bar_height")
        val divider = (systemDimension("docked_stack_divider_thickness") -
            2 * systemDimension("docked_stack_divider_insets")).coerceAtLeast(0)
        val splitWindow: (Boolean) -> Pair<Float, Float>? = { portrait ->
            if (SplitScreenSettings.enabled(this) && !inSplitScreen) {
                val window = if (portrait) portraitWindow else landscapeWindow
                val expected = SplitScreenSettings.expectedWindow(portrait, screenLong, screenShort,
                    statusBar, navigationBar, divider)
                SplitScreenSettings.ofWindow(SplitScreenSettings.window(this, portrait, expected),
                    if (portrait) screenShort else screenLong, if (portrait) screenLong else screenShort,
                    window.first, window.second)
            } else null
        }
        val canvas = display
        // The side panel is always offered: CarPlay stays full screen until the driver pulls the panel out.
        val viewAreas = CarPlayViewAreas.build(display.widthPixels, display.heightPixels, listOf(
            CarPlayViewAreas.Screen(display.widthPixels, display.heightPixels, portrait = display.heightPixels > display.widthPixels),
        ), dock, splitWindow, startPortrait = display.heightPixels > display.widthPixels,
            sidePanel = true, rightHandDrive = rightHandDrive)
        pendingViewAreas = viewAreas
        appendLog(if (viewAreas != null) "Side panel: areas=${viewAreas.areas.size}" else "Side panel: this screen has no view areas")
        val declared = if (viewAreas == null) canvas else canvas.copy(viewAreas = viewAreas.areas, initialViewArea = viewAreas.current)
        if (SplitScreenSettings.enabled(this) && !inSplitScreen) {
            appendLog("Split screen expected from status bar=$statusBar navigation bar=$navigationBar divider=$divider px")
        }
        val requestSummary = "Display request selected=${CarPlayUiScale.label(requestedPercent)} percent=$requestedPercent " +
            "surface=${size.width}x${size.height} resolution=${requestedResolutionPercent}% " +
            "base=${requestedResolutionDisplay.widthPixels}x${requestedResolutionDisplay.heightPixels} " +
            "candidate=${candidate.widthPixels}x${candidate.heightPixels} fps=$fps " +
            "codec=${if (sessionHevc) "HEVC" else "H.264"} softwareHevc=$hevcSoftwareDecoderEnabled"
        val effectiveSummary = "Display effective percent=$uiScalePercent resolution=${displayScalePercent}% " +
            "canvas=${display.widthPixels}x${display.heightPixels} decision=${support.reason} " +
            "physical=${physical.widthMm}x${physical.heightMm}mm safeArea=${display.safeArea} " +
            "drawOutside=${display.safeAreaDrawOutside}"
        displayDiagnosticAttempt = DisplayDiagnosticSnapshot.begin(this, requestSummary, support.details, effectiveSummary)
        appendLog(requestSummary)
        if (hevcEnabled && !sessionHevc) {
            appendLog("HEVC is on, but no hardware decoder plays it (${hevcDecoders.joinToString { it.name }.ifEmpty { "none" }}); " +
                "this session uses H.264")
        }
        appendLog(support.details)
        appendLog(effectiveSummary)
        logOfferedAudioExperiments()
        return AirPlayConfig(
            deviceName = "DiPlay",
            deviceId = DiPlayBootstrap.deviceId(airPlayIdentity),
            btMac = DiPlayBluetooth.localAddress(this) ?: DiPlayBootstrap.deviceId(airPlayIdentity),
            sourceVersion = "950.7.1",
            main = declared,
            cluster = clusterDisplayConfig(),
            rightHandDrive = rightHandDrive,
            hevc = sessionHevc,
            microphone = microphoneAvailable,
            microphoneOpus = com.shilapi.xcertplay.media.OpusEncoderSupport.isAvailable(),
            manufacturer = normalizedManufacturer(),
            model = normalizedModel(),
            oemLabel = oemLabel,
            icons = listOf(loadAirPlayIcon()),
            videoInCar = EcarxWheelSpeed.present() && com.shilapi.xcertplay.hud.CarOutputSettings.videoWhileParked(this),
            mainBufferedAudio = AirPlayPersistence.loadMainBufferedAudio(this),
            speechWithout8And16Khz = AirPlayPersistence.loadSpeechWithout8And16Khz(this),
            callAtCallRate = AirPlayPersistence.loadCallAtCallRate(this),
            voiceLatencies = AirPlayPersistence.loadVoiceLossConcealment(this),
        )
    }

    /** What this connection offers the iPhone for each audio experiment that is on. */
    private fun logOfferedAudioExperiments() {
        if (AirPlayPersistence.loadMainBufferedAudio(this)) experimentLog(ExperimentKeys.BUFFERED_MUSIC, "offered")
        if (AirPlayPersistence.loadSpeechWithout8And16Khz(this)) {
            experimentLog(ExperimentKeys.SPEECH_WITHOUT_LOW_RATES, "offered without 8 and 16 kHz")
        }
    }

    /** Through [ExperimentLog], so the session summary of the detailed log counts it. */
    private fun experimentLog(key: String, event: String) = ExperimentLog.event(this, key, event)

    /** Only while the detailed log is on. */
    private fun experimentDetail(key: String, event: String) = ExperimentLog.detail(this, key, event)

    /** [event] under the direct video output setting's `exp` name while that setting is on. */
    private fun videoOutputExperiments(event: String, detailOnly: Boolean) {
        if (!directVideoOutput) return
        val key = ExperimentKeys.DIRECT_VIDEO_OUTPUT
        if (detailOnly) experimentDetail(key, event) else experimentLog(key, event)
    }

    private fun loadAirPlayIcon(): AirPlayIcon {
        val customBytes = try {
            AirPlayPersistence.loadCustomAirPlayIconFile(this)?.readBytes()
        } catch (_: Exception) {
            null
        }
        if (customBytes != null) {
            decodeAirPlayIcon(customBytes)?.let { return it }
            AirPlayPersistence.clearCustomAirPlayIcon(this)
        }
        return decodeAirPlayIcon(defaultAirPlayIconBytes())
            ?: throw IllegalStateException("Packaged AirPlay icon is invalid")
    }

    private fun decodeAirPlayIcon(encoded: ByteArray): AirPlayIcon? {
        val (size, bytes) = AirPlayIconSizing.fit(encoded) ?: return null
        if (bytes !== encoded) appendLog("CarPlay car-button icon resized bytes=${encoded.size}->${bytes.size} pixels=$size")
        return AirPlayIcon(size, size, bytes)
    }

    private fun defaultAirPlayIconBytes(): ByteArray =
        // Shown in CarPlay's app list as the "back to the car" button.
        resources.openRawResource(com.shilapi.xcertplay.setup.CarMake.current(this).carButtonIcon).use { it.readBytes() }

    private fun currentActivitySize(): DisplaySize? {
        val view = videoView
        if (view != null && view.width > 0 && view.height > 0) {
            return DisplaySize(view.width, view.height)
        }
        return activeDisplaySize
    }

    private fun resolvePhysicalSize(size: DisplaySize): AirPlayPhysicalSizeMm =
        AirPlayDisplaySettings.resolvePhysicalSizeMm(
            currentWidthPixels = size.width,
            currentHeightPixels = size.height,
            maximumWidthPixels = maxOf(maximumDetectedWidthPixels, size.width),
            maximumHeightPixels = maxOf(maximumDetectedHeightPixels, size.height),
            referenceMillimeters = widthPhysicalMm,
            basis = physicalSizeBasis,
        )

    /** Opens over CarPlay from DiPlay's settings: the four boundaries are dragged at the size CarPlay is shown at. */
    private fun openSafeAreaEditor() {
        val size = currentActivitySize()
        if (size == null) {
            appendLog("Safe area editor is unavailable before display layout")
            return
        }
        val editorView = safeAreaEditorView ?: return
        closeQuickMenu()
        closePicturePanel()
        cancelTemporarySystemBars()
        releaseCarPlayTouches()
        val initial = AirPlayPersistence.loadSafeAreaRect(this, size.width, size.height)
            ?: SafeAreaRect(0, 0, size.width, size.height)
        safeAreaEditSize = size
        safeAreaEditorActive = true
        safeAreaEditor?.visibility = View.VISIBLE
        editorView.setRect(initial, size.width, size.height)
        // A knob would stop on the whole screen and never reach the buttons.
        gestureOverlay?.isFocusable = false
        safeAreaCancel?.requestFocus()
        appendLog("Safe area editor opened for ${size.width}x${size.height}")
    }

    private fun closeSafeAreaEditor() {
        if (!safeAreaEditorActive) return
        safeAreaEditorActive = false
        safeAreaEditSize = null
        safeAreaEditor?.visibility = View.GONE
        letGestureLayerTakeFocus()
        appendLog("Safe area editor closed")
    }

    /** Null goes back to the full screen. The iPhone takes the area only when a session starts. */
    private fun saveSafeArea(chosen: SafeAreaRect?) {
        val size = safeAreaEditSize ?: return
        val rect = chosen?.takeIf { it != SafeAreaRect(0, 0, size.width, size.height) }
        val before = AirPlayPersistence.loadSafeAreaRect(this, size.width, size.height)
        closeSafeAreaEditor()
        if (rect == before) return
        if (rect != null) AirPlayPersistence.saveSafeAreaRect(this, size.width, size.height, rect)
        else AirPlayPersistence.clearSafeAreaRect(this, size.width, size.height)
        appendLog("Safe area for ${size.width}x${size.height}: " +
            (rect?.let { "${it.width}x${it.height} at (${it.left}, ${it.top})" } ?: "full screen"))
        startupRetryBudget.manualRetry()
        startupRetryStopped = false
        restartCarPlay("Safe area changed; reconnecting")
    }

    private fun refreshDisplaySizeAfterLayout() {
        videoView?.post {
            val view = videoView ?: return@post
            scheduleDisplaySize(view.width, view.height)
        }
    }

    private fun normalizedManufacturer(): String =
        manufacturer.trim().ifBlank { AirPlayPersistence.DEFAULT_MANUFACTURER }

    private fun normalizedModel(): String =
        model.trim().ifBlank { AirPlayPersistence.DEFAULT_MODEL }

    private fun createMediaSink(
        videoWidth: Int,
        videoHeight: Int,
        controllerGeneration: Int,
    ): AndroidMediaSink {
        // Capture this session's log: late decoder shutdown must not write into a new session.
        val diagnosticLog = sessionLog
        return AndroidMediaSink(
            surface = null,
            videoWidth = videoWidth,
            videoHeight = videoHeight,
            preferSoftwareHevcDecoder = hevcSoftwareDecoderEnabled,
            advancedAudioChannelMapping = advancedAudioChannelMapping,
            audioFocusEnabled = AirPlayPersistence.loadAudioFocusEnabled(this),
            audioFocusAutoYield = AirPlayPersistence.loadAudioFocusAutoYield(this),
            mediaChannel = AirPlayPersistence.loadMediaAudioChannel(this),
            navigationChannel = AirPlayPersistence.loadNavigationAudioChannel(this),
            navigationAttenuationDb = AirPlayPersistence.loadNavigationAudioAttenuationDb(this),
            context = this,
            navigationStreamType = navigationStreamType,
            onScreenStreamActiveChanged = { type, active ->
                onScreenStreamStateChanged(controllerGeneration, type, active)
            },
            mediaBufferMillis = AirPlayPersistence.loadMediaBufferMillis(this, wireless = wirelessEnabled),
            callBufferMillis = MediaAudioBuffer.callMillis(wireless = wirelessEnabled),
            onAudioDiagnostic = { message ->
                if (message.startsWith("exp ")) {
                    ExperimentLog.eventLine(this, message)
                } else if (message.startsWith("Microphone: ")) {
                    AsyncDiagnosticLog.append(diagnosticLog, message)
                } else {
                    diagnosticLog?.append(formattedLogLine(message, System.currentTimeMillis()))
                }
            },
            onMediaAudioChanged = CarPlayMediaKeys::onMediaAudioChanged,
            onMediaFocusTaken = CarPlayMediaKeys::onMediaFocusTaken,
            callEchoCancellation = AirPlayPersistence.loadCallEchoCancellation(this),
            callVoiceFilter = AirPlayPersistence.loadCallVoiceFilter(this),
            // Wi-Fi loses voice packets; a cable does not, and keeps the hardware decoder.
            voiceLossConcealment = AirPlayPersistence.loadVoiceLossConcealment(this) && wirelessEnabled,
            callSpeakerphone = { AirPlayPersistence.loadCallSpeakerphone(this) },
            mainVideoFrameRate = fps,
            vendorLowLatencyDecoder = AirPlayPersistence.loadLowLatencyDecoder(this),
            navigationPromptAudioFocus = AirPlayPersistence.loadNavigationPromptAudioFocus(this),
            audioFormatExperiments = setOfNotNull(
                ExperimentKeys.BUFFERED_MUSIC.takeIf { AirPlayPersistence.loadMainBufferedAudio(this) },
                ExperimentKeys.SPEECH_WITHOUT_LOW_RATES.takeIf { AirPlayPersistence.loadSpeechWithout8And16Khz(this) },
                // Offered over a cable only (see the session's call-rate offer).
                ExperimentKeys.CALL_AT_CALL_RATE.takeIf { AirPlayPersistence.loadCallAtCallRate(this) && !wirelessEnabled },
            ),
        )
    }

    private fun createMediaEngine(sink: AndroidMediaSink): CarPlayMediaEngine =
        CarPlayMediaEngine(
            sink = sink,
            microphoneEnabled = microphoneAvailable,
            audioCaptureDirectory = audioCaptureDirectory(),
        )

    private fun createSessionListener(controllerGeneration: Int): AirPlaySessionListener =
        object : AirPlaySessionListener {
            private val diagnosticLog = sessionLog

            override fun onCommand(session: AirPlaySession, type: String, params: Map<String, Any?>) {
                // Wireless CarPlay names the iPhone whose Bluetooth the car should let go of.
                if (type.equals("disableBluetooth", ignoreCase = true) || type.equals("disable-bluetooth", ignoreCase = true)) {
                    GeelyBluetoothMusic.sessionNamedPhone(params["deviceID"])
                }
            }

            override fun onCornerMask(session: AirPlaySession, png: ByteArray, displayWidth: Int) {
                runOnUiThread {
                    if (controllerGeneration != restartGeneration || shuttingDown.get() ||
                        blackCornerRadiusDp != CarPlayBlackCornerOverlay.IPHONE_MASK) return@runOnUiThread
                    val active = activeAirPlaySession
                    if (active != null && active !== session) return@runOnUiThread
                    pendingIphoneCornerMask = session to (png to displayWidth)
                    if (active === session) installIphoneCornerMask(session, png, displayWidth)
                }
            }

            override fun onSessionActive(session: AirPlaySession) {
                runOnUiThread {
                    if (controllerGeneration != restartGeneration) {
                        return@runOnUiThread
                    }
                    activeAirPlaySession = session
                    if (!session.hasRenderedMainFrame) clusterSurface?.let { sink?.clearSurface(SCREEN_TYPE_ALT, it) }
                    val pending = pendingIphoneCornerMask
                    if (pending?.first === session) {
                        installIphoneCornerMask(session, pending.second.first, pending.second.second)
                    } else clearIphoneCornerMask()
                    CarPlayBackgroundSession.activeSinceMillis = android.os.SystemClock.elapsedRealtime()
                    CarPlayBackgroundSession.active = true
                    mainHandler.post { refreshQuickMenu() }
                    LastConnectionProblem.clear(this@CarPlayHostActivity)
                    showConnectionHelp(null)
                    reconnectAttempts = 0
                    logThemeState(ThemeModeDiagnostics.Source.SESSION_ACTIVE, resources.configuration)
                    syncAirPlayDarkMode(ThemeModeDiagnostics.Source.SESSION_ACTIVE)
                    ensureClusterPresentation()
                    applyClusterTurnOverlay()
                    appendLog("AirPlay session active")
                }
            }

            override fun onVideoFrameRendered(session: AirPlaySession) {
                runOnUiThread {
                    if (controllerGeneration != restartGeneration || activeAirPlaySession !== session || shuttingDown.get()) return@runOnUiThread
                    val firstFrame = startupRetryBudget.firstFrame(session, android.os.SystemClock.elapsedRealtime())
                    if (firstFrame) appendLog("Main video first frame rendered; cluster output may start")
                    ensureClusterPresentation()
                    if (!firstFrame) return@runOnUiThread
                    mainHandler.postDelayed({
                        if (controllerGeneration == restartGeneration && activeAirPlaySession === session &&
                            !shuttingDown.get() && CarPlayBackgroundSession.isOwner(this@CarPlayHostActivity) &&
                            startupRetryBudget.resetIfStable(session, android.os.SystemClock.elapsedRealtime())) {
                            appendLog("wireless startup retry budget reset after stable video session")
                        }
                    }, WirelessStartupPolicy.STABLE_SESSION_MILLIS)
                }
            }

            override fun onSessionEnded(session: AirPlaySession) {
                runOnUiThread {
                    val active = activeAirPlaySession
                    if (active != null && active !== session) {
                        // 探针或非活动握手结束时，保留当前播放会话。
                        appendLog("Non-active AirPlay connection ended; keeping the live session")
                        return@runOnUiThread
                    }
                    if (controllerGeneration != restartGeneration || startupRetryStopped) return@runOnUiThread
                    startupRetryBudget.disconnected()
                    activeAirPlaySession = null
                    clusterSurface?.let { sink?.clearSurface(SCREEN_TYPE_ALT, it) }
                    clearIphoneCornerMask()
                    CarPlayBackgroundSession.active = false
                    CarPlayBackgroundSession.activeSinceMillis = 0L
                    activeScreenStreamTypes.clear()
                    setConnectionStage(R.string.carplay_session_ended_reconnecting)
                    appendLog("AirPlay session ended; reconnecting from scratch")
                    reconnectAfterLoss("AirPlay session ended")
                }
            }

            override fun onTransportError(message: String) {
                runOnUiThread {
                    if (controllerGeneration != restartGeneration || startupRetryStopped) return@runOnUiThread
                    startupRetryBudget.disconnected()
                    activeScreenStreamTypes.clear()
                    setConnectionStage(R.string.transport_error_reconnecting)
                    appendLog("CarPlay transport error: $message; reconnecting from scratch")
                    reconnectAfterLoss("CarPlay transport error: $message")
                }
            }

            override val wantsTrace: Boolean get() = false

            override fun onDebugLog(message: String) {
                if (DiagnosticRedactor.redact(message) == null) return
                if (message.startsWith(CarPlayController.CONNECTION_DIAGNOSTIC_PREFIX + " ")) {
                    // Retain old-controller teardown evidence without accepting its UI/session state.
                    AsyncDiagnosticLog.append(diagnosticLog, message)
                    return
                }
                runOnUiThread {
                    if (controllerGeneration != restartGeneration) {
                        return@runOnUiThread
                    }
                    DisplayDiagnosticSnapshot.record(this@CarPlayHostActivity, displayDiagnosticAttempt, message)
                    if (message.startsWith(PROTOCOL_TRACE_PREFIX)) {
                        appendFileLog(message)
                    } else {
                        appendLog(message)
                    }
                }
            }
        }

    private fun createStatusReporter(
        controllerGeneration: Int,
    ): (CarPlayStatus) -> Unit = report@{ status ->
        if (controllerGeneration != restartGeneration) return@report
        if (status is CarPlayStatus.RunningControl || status is CarPlayStatus.RunningWireless) {
            controlRunningCount++
            lossSinceControlRunning = false
        } else if (status is CarPlayStatus.Failed || status is CarPlayStatus.ControlEnded) {
            lossSinceControlRunning = true
        }
        val description = status.describe()
        val englishDescription = status.describe(englishResources)
        val knownCause = (status as? CarPlayStatus.Failed)?.knownCause
        // Once the retries stopped, a later failure of the same attempt, such as its cleanup, keeps the line saying so.
        if (!(startupRetryStopped || startupRetrySlow) || status !is CarPlayStatus.Failed) {
            if (knownCause != null) setConnectionStage(ConnectionFailureGuidance.stage(knownCause))
            else setConnectionStage(description, englishDescription)
            LastConnectionProblem.follow(this, status)
        }
        connectionInstructionsView?.text = connectionInstructions(status)
        // Keep the actionable tip readable while automatic retries are in progress.
        // Only a working AirPlay session, or a new failure, replaces it.
        if (status is CarPlayStatus.Failed) showConnectionHelp(status)
        when (status) {
            is CarPlayStatus.Failed -> if (status.wifiResetRequired) {
                wifiRecoveryButton?.visibility = View.VISIBLE
            } else {
                wifiRecoveryButton?.visibility = View.GONE
                if (status.startupFailure != null) {
                    if (startupFailureGeneration == controllerGeneration) return@report
                    startupFailureGeneration = controllerGeneration
                }
                reconnectAfterLoss(description, status.startupFailure, englishDescription, status.knownCause)
            }
            else -> Unit
        }
    }

    /** Experiment call_card on this screen's cluster presentations; handed over when another screen adopts the session. */
    private val callCardHost: (CallCardLines?) -> Unit = { lines ->
        clusterPresentation?.setCallCard(lines)
    }

    private fun adoptBackgroundSession(): Boolean {
        val snapshot = CarPlayBackgroundSession.snapshot() ?: return false
        if (snapshot.controller.isClosed()) {
            CarPlayBackgroundSession.clear(snapshot.controller)
            return false
        }
        displayDiagnosticAttempt = DisplayDiagnosticSnapshot.currentAttempt(this)
        controller = snapshot.controller
        updateClusterMapShown()
        sink = snapshot.sink
        sessionDisplay = snapshot.display
        resetSidePanel()
        if (snapshot.display.viewAreas?.let { it.kindOf(it.current) == CarPlayViewAreas.Kind.SIDE_PANEL } == true) {
            // The live stream can outlast its Activity. Restore the Android view covering its
            // unused strip instead of leaving a blank third when a new host adopts the session.
            sidePanelShown = true
            sidePanel?.visibility = View.VISIBLE
            showSidePanelGripHint()
        }
        MapMirrors.reapply()
        CallCardOutput.attachHost(callCardHost)
        CarPlayBackgroundSession.store(snapshot.controller, snapshot.sink, snapshot.width, snapshot.height,
            this, snapshot.display) { completion ->
            runOnUiThread {
                shutdown(false, "DiPlay disconnect: ${CarPlayBackgroundSession.stopReason}", completion)
                finish()
            }
        }
        if (snapshot.width > 0 && snapshot.height > 0) {
            activeDisplaySize = DisplaySize(snapshot.width, snapshot.height)
        }
        videoView?.let { updateVideoLayout(it.width, it.height) }
        videoView?.post {
            val view = videoView ?: return@post
            if (view.width > 0 && view.height > 0) {
                scheduleDisplaySize(view.width, view.height)
            }
        }

        val generation = restartGeneration
        snapshot.controller.attachUi(
            createSessionListener(generation),
            createStatusReporter(generation),
        )
        // A new Activity adopts the running stream without another AirPlay SETUP or session-active
        // callback, so it takes the live session from the controller: day/night, the Siri key and the
        // wheel keys reach the iPhone through it. Restore iOS's captured mask when the controller still
        // owns that live session.
        activeAirPlaySession = snapshot.controller.activeAirPlaySession()
        ensureClusterPresentation()
        if (blackCornerRadiusDp == CarPlayBlackCornerOverlay.IPHONE_MASK) {
            snapshot.controller.activeIphoneCornerMask()?.let { (session, png, width) ->
                activeAirPlaySession = session
                installIphoneCornerMask(session, png, width)
            }
        }
        snapshot.sink.setScreenStreamActiveChangedListener { type, active ->
            onScreenStreamStateChanged(restartGeneration, type, active)
        }
        currentSurface?.let(::attachSurface)
        val serviceReused = snapshot.controller.hasActiveAirPlayAttachment()
        appendLog(
            if (serviceReused) {
                "Reusing existing background CarPlay service"
            } else {
                "Reusing existing background CarPlay session"
            },
        )
        setConnectionStage(
            if (serviceReused) {
                R.string.carplay_service_already_running
            } else {
                R.string.carplay_session_already_running
            },
        )
        updateDebugOverlays()
        return true
    }

    /**
     * The Geely HUD and cluster outputs attach once their head unit is seen. At boot display 2, the ECARX
     * classes or MConfig+ may not be up yet when this screen is created, so each connection asks again;
     * an output that is attached stays attached.
     */
    private fun attachGeelyOutputs() {
        GeelyHudBroadcasts.attach(applicationContext)
        GeelyClusterMap.attach(applicationContext)
        if (GeelyClusterMap.available(applicationContext)) {
            GeelyHudTest.attach(applicationContext)
            GeelyHudInfo.attach(applicationContext)
            GeelyBluetoothMusic.attach(applicationContext)
        }
    }

    private fun startCarPlay(size: DisplaySize) {
        if (CarPlayBackgroundSession.hasSession() && !CarPlayBackgroundSession.isOwner(this)) return
        if (shuttingDown.get() || handshakeResetInProgress || controller != null) return
        loadSessionSettings()
        // Before the session's config, which asks for the Geely stream when the head unit is seen.
        attachGeelyOutputs()
        val controllerGeneration = restartGeneration
        // Settings → Connection can change the target while this screen stays open (#696).
        mfiTarget = AirPlayPersistence.loadMfiTarget(this)
        runCatching { DiPlayBootstrap.ensure(this, mfiTarget) }
        // A fresh install is wireless in the car hotspot mode with no hotspot name. DiPlay's Connect button sends the
        // driver to connection setup first, but this screen also opens directly (Picture adjustments, the map card):
        // say what to fill in and wait instead of failing the config check. The resume after setup tries again.
        missingWirelessNetworkStage()?.let { stage ->
            // Without "SSID" or "password": the session log drops such lines.
            if (latestStage != getString(stage)) appendLog("CarPlay not started: Wi-Fi details missing, mode=$wirelessHotspotMode")
            setConnectionStage(stage)
            return
        }
        val config = createRuntimeConfig()
        val effectiveSize = if (isMultiWindowActive() && !AirPlayPersistence.loadAdaptPipResolution(this) &&
            maximumDetectedWidthPixels >= size.width && maximumDetectedHeightPixels >= size.height &&
            (maximumDetectedWidthPixels > size.width || maximumDetectedHeightPixels > size.height)) {
            DisplaySize(maximumDetectedWidthPixels, maximumDetectedHeightPixels)
        } else {
            size
        }
        val airPlayConfig = createAirPlayConfig(effectiveSize).let {
            // Over Wi-Fi a PCM-only call offer made the iPhone keep all CarPlay audio, music included, on
            // itself (Geely KX11, iOS 27, 2026-11-18); the setting applies to wired sessions only.
            if (config.transport == CarPlayTransport.WIRELESS && it.callAtCallRate) {
                appendLog("Calls at the call's own rate: wired only, not offered over Wi-Fi")
                experimentLog(ExperimentKeys.CALL_AT_CALL_RATE, "refused: wired only, this session is Wi-Fi")
                it.copy(callAtCallRate = false)
            } else {
                if (it.callAtCallRate) experimentLog(ExperimentKeys.CALL_AT_CALL_RATE, "offered PCM at 8–32 kHz")
                it
            }
        }.let {
            when {
                !it.voiceLatencies -> it
                config.transport != CarPlayTransport.WIRELESS -> {
                    experimentLog(ExperimentKeys.VOICE_LOSS_CONCEALMENT, "refused: Wi-Fi only, this session is wired")
                    it.copy(voiceLatencies = false)
                }
                else -> {
                    experimentLog(ExperimentKeys.VOICE_LOSS_CONCEALMENT, "applied: voice latencies declared")
                    it
                }
            }
        }
        val locationProvider: Iap2LocationProvider? =
            when {
                !config.locationReportingEnabled -> null
                config.identification.vehicleSpeedEnabled ->
                    // ECARX: the KX11 has no GPS of its own, so only the wheel speed goes to the iPhone there;
                    // a unit with a receiver keeps sending its position.
                    VehicleSpeedLocationProvider(
                        if (EcarxWheelSpeed.hasGps(this)) AndroidCarPlayLocationProvider(this) else EcarxWheelSpeed.NoPosition,
                        EcarxWheelSpeed.attach(applicationContext),
                        log = ::appendLog,
                    )
                else -> AndroidCarPlayLocationProvider(this)
            }
        appendLog(
            "Starting CarPlay controller at ${size.width}x${size.height} -> " +
                "${airPlayConfig.main.widthPixels}x${airPlayConfig.main.heightPixels} " +
                "(${displayScalePercent}%) " +
                "physical=${airPlayConfig.main.widthPhysicalMm}x" +
                "${airPlayConfig.main.heightPhysicalMm}mm " +
                "video=${if (airPlayConfig.hevc) "HEVC" else "H.264"} " +
                "decoder=${if (airPlayConfig.hevc && hevcSoftwareDecoderEnabled) "software" else "hardware"} " +
                "microphone=${airPlayConfig.microphone} " +
                "location=${if (config.locationReportingEnabled) "enabled" else "disabled"}" +
                "${if (config.identification.vehicleSpeedEnabled) "+wheel-speed" else ""} " +
                "mfi=${mfiTargetLabel(config.mfiTarget)}" +
                if (config.transport == CarPlayTransport.WIRED) " usbCharging=${config.availableCurrentMilliAmps}mA" else "",
        )
        Log.i(
            TAG,
            "starting controller display=${size.width}x${size.height} " +
                "negotiated=${airPlayConfig.main.widthPixels}x${airPlayConfig.main.heightPixels} " +
                "scale=${displayScalePercent}% " +
                "hevc=${airPlayConfig.hevc} " +
                "softwareHevc=${airPlayConfig.hevc && hevcSoftwareDecoderEnabled} " +
                "microphone=${airPlayConfig.microphone} " +
                "location=${config.locationReportingEnabled} " +
                "mfi=${config.mfiTarget}",
        )
        val renderer = createMediaSink(
            videoWidth = airPlayConfig.main.widthPixels,
            videoHeight = airPlayConfig.main.heightPixels,
            controllerGeneration = controllerGeneration,
        )
        sink = renderer
        currentSurface?.let(::attachSurface)
        MapMirrors.reapply()
        val media = createMediaEngine(renderer)
        val pairings = AirPlayPersistence.loadPairings(this) { id, key ->
            AirPlayPersistence.savePairing(this, id, key)
        }
        val next = CarPlayController(
            context = this,
            config = config,
            airPlayConfig = airPlayConfig,
            identity = airPlayIdentity,
            pairings = pairings,
            listener = createSessionListener(controllerGeneration),
            media = media,
            reportStatus = createStatusReporter(controllerGeneration),
            loadPairRecord = { AirPlayPersistence.loadLockdownRecord(this) },
            savePairRecord = { record -> AirPlayPersistence.saveLockdownRecord(this, record) },
            clearPairRecord = { AirPlayPersistence.clearLockdownRecord(this) },
            locationProvider = locationProvider,
        )
        controller = next
        resetSidePanel() // a new session starts without the side panel
        updateClusterMapShown()
        CarPlayMediaKeys.attach(this, next)
        MConfigCommands.sessionStarted(this)
        CallCardOutput.sessionStarted(this, callCardHost)
        if (airPlayConfig.videoInCar) CarPlayVideo.attach(this, next)
        val display = CarPlaySessionDisplay(
            airPlayConfig.main.widthPixels, airPlayConfig.main.heightPixels,
            displayRotation(), hideTopBar, hideBottomBar, effectiveSize.width, effectiveSize.height,
            viewAreas = pendingViewAreas,
            statusBarShown = statusBarShown(),
        )
        sessionDisplay = display
        videoView?.let { updateVideoLayout(it.width, it.height) }
        CarPlayBackgroundSession.kind = CarPlayBackgroundSession.Kind(wirelessEnabled, airPlayConfig.main.fps)
        CarPlayBackgroundSession.store(next, renderer, size.width, size.height, this, display) { completion ->
            runOnUiThread {
                shutdown(terminateProcess = false, reason = "DiPlay disconnect: ${CarPlayBackgroundSession.stopReason}",
                    completion = completion)
                finish()
            }
        }
        try {
            DiPlaySessionService.start(this)
            next.start()
        } catch (error: RuntimeException) {
            appendLog("Connection could not start: ${error.javaClass.simpleName}")
            shutdown(false, "foreground service could not start")
            setConnectionStage(R.string.could_not_start_carplay_return_to_diplay_and_check_app_per)
        }
    }

    private fun refreshConfiguration(
        newConfig: Configuration = resources.configuration,
        source: ThemeModeDiagnostics.Source,
    ) {
        if (lastConfiguration == newConfig) {
            logThemeState(source, newConfig)
            return
        }
        // resources.configuration is mutated in place, so keep a copy to compare against.
        lastConfiguration = Configuration(newConfig)
        nightModeDiagnosticSource = source
        try {
            nightModeOrNull(newConfig.uiMode)?.let { nightModeController.systemChanged(it) }
        } finally {
            nightModeDiagnosticSource = ThemeModeDiagnostics.Source.CARPLAY_MODE
        }
        logThemeState(source, newConfig)
    }

    private fun logThemeState(source: ThemeModeDiagnostics.Source, configuration: Configuration) {
        themeDiagnostics.observe(
            source, configuration.uiMode, darkMode, activeAirPlaySession != null, SystemClock.elapsedRealtime(),
        )?.let(::appendLog)
    }

    private fun syncAirPlayDarkMode(source: ThemeModeDiagnostics.Source) {
        val session = activeAirPlaySession
        val night = darkMode
        if (session == null) {
            appendLog("THEME_DIAGNOSTIC request source=${source.label} applied=${if (night) "dark" else "light"} sessionActive=false")
            return
        }
        airPlayCommandExecutor.execute {
            try {
                val sent = session.setNightMode(night)
                // A successful write does not prove the iPhone changed its appearance.
                appendLog(
                    "THEME_DIAGNOSTIC send source=${source.label} applied=${if (night) "dark" else "light"} commandWritten=$sent",
                )
                Log.i(
                    TAG,
                    "AirPlay dark mode=${if (night) "dark" else "light"} eventChannelReady=$sent",
                )
            } catch (error: Throwable) {
                val failureClass = error.javaClass.simpleName.take(64)
                    .filter { it.isLetterOrDigit() || it == '_' || it == '$' }
                    .ifEmpty { "unknown" }
                appendLog("THEME_DIAGNOSTIC send source=${source.label} failureClass=$failureClass")
                Log.w(TAG, "Could not send AirPlay dark mode update", error)
            }
        }
    }

    private fun audioCaptureDirectory(): File? {
        if (!File(filesDir, AUDIO_CAPTURE_MARKER).isFile) return null
        return File(filesDir, AUDIO_CAPTURE_DIRECTORY)
    }

    private fun scheduleDisplaySize(width: Int, height: Int) {
        if (width <= 0 || height <= 0 || shuttingDown.get()) return
        val size = DisplaySize(width, height)
        if (size == pendingDisplaySize) return
        mainHandler.removeCallbacks(applyDisplaySize)
        if (size == activeDisplaySize && !displayLayoutChanged()) {
            pendingDisplaySize = null
            // A rotation back can cancel the last pending resize after teardown has finished.
            maybeStartCarPlay()
            return
        }
        pendingDisplaySize = size
        // With a turning screen's square canvas nothing reconnects, so the turn need not wait for the size to settle.
        mainHandler.postDelayed(applyDisplaySize,
            if (sessionDisplay?.viewAreas?.turnsWithScreen == true) 0L else DISPLAY_CHANGE_DEBOUNCE_MILLIS)
    }

    private fun isMultiWindowActive(): Boolean {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInMultiWindowMode
    }


    private fun statusBarShown(): Boolean? =
        ViewCompat.getRootWindowInsets(window.decorView)?.isVisible(WindowInsetsCompat.Type.statusBars())

    /**
     * The system bars as this window sees them, for the log line of a size change: on the Monjaro the
     * window went from 1760x656 to 1920x720 and back while CarPlay ran, and the log did not say why.
     */
    private fun windowBarsDiagnostic(): String {
        val insets = ViewCompat.getRootWindowInsets(window.decorView) ?: return "bars=unknown"
        val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
        return "statusBar=${insets.isVisible(WindowInsetsCompat.Type.statusBars())} " +
            "navigationBar=${insets.isVisible(WindowInsetsCompat.Type.navigationBars())} " +
            "barInsets=${bars.left},${bars.top},${bars.right},${bars.bottom} hideTop=$hideTopBar hideBottom=$hideBottomBar " +
            "multiWindow=${isMultiWindowActive()}"
    }

    private fun applyDisplaySize(size: DisplaySize) {
        // The boundaries were drawn for the window that is gone.
        if (safeAreaEditSize != size) closeSafeAreaEditor()
        val display = sessionDisplay
        if (display != null && applyViewArea(size, display)) return
        val layoutChanged = displayLayoutChanged(size)
        if (shuttingDown.get()) return
        if (size == activeDisplaySize && !layoutChanged) {
            // Teardown may have removed the session that made this same-size rotation pending.
            maybeStartCarPlay()
            return
        }
        closeSafeAreaEditor()
        val previous = activeDisplaySize
        if (previous != null) appendLog("Window ${previous.width}x${previous.height} -> ${size.width}x${size.height} " +
            windowBarsDiagnostic())
        activeDisplaySize = size
        recordDetectedMaximum(size)
        if (previous == null) {
            appendLog("Display detected: ${size.width}x${size.height}")
            maybeStartCarPlay()
        } else if (handshakeResetInProgress) {
            appendLog(
                "Display updated while handshake is reset: " +
                    "${previous.width}x${previous.height} -> ${size.width}x${size.height}",
            )
        } else if (controller == null && display == null) {
            appendLog(
                "Display updated before CarPlay startup: " +
                    "${previous.width}x${previous.height} -> ${size.width}x${size.height}",
            )
            maybeStartCarPlay()
        } else if (display != null && !layoutChanged &&
            statusBarHiddenByAnotherWindow(display, size.width, size.height, statusBarShown())) {
            val message = "Display changed ${previous.width}x${previous.height} -> ${size.width}x${size.height} " +
                "while another window hides the status bar; keeping CarPlay session canvas=${display.width}x${display.height}"
            appendLog(message)
            Log.i(TAG, message)
            videoView?.let { updateVideoLayout(it.width, it.height) }
        } else if (display != null && !layoutChanged &&
            size.width <= display.windowWidth && size.height <= display.windowHeight) {
            // Keep camera shrink/restore cycles within the original window connected. If the
            // session started in a camera window, growth beyond it needs a full-size canvas.
            val message = "Display changed ${previous.width}x${previous.height} -> ${size.width}x${size.height}; " +
                "keeping CarPlay session canvas=${display.width}x${display.height}"
            appendLog(message)
            Log.i(TAG, message)
            videoView?.let { updateVideoLayout(it.width, it.height) }
        } else {
            restartCarPlay(
                "Display changed ${previous.width}x${previous.height} -> ${size.width}x${size.height}",
            )
        }
    }

    /**
     * Entering or leaving the head unit's split screen, or turning the screen with a square canvas, moves
     * CarPlay to the matching view area instead of reconnecting. The split window is remembered per screen
     * orientation for the next session's area. False when the change is something else (a camera window,
     * a turn without a square canvas), which the usual path handles.
     */
    private fun applyViewArea(size: DisplaySize, display: CarPlaySessionDisplay): Boolean {
        val areas = display.viewAreas ?: return false
        if (controller == null || handshakeResetInProgress || shuttingDown.get()) return false
        val split = isMultiWindowActive()
        // A full window's own shape tells the screen's orientation; during a turn the display metrics and
        // rotation can lag behind the window. A split-screen window can have either shape, so it asks the
        // display, which is settled then.
        val portrait = if (split) screenPortrait() else size.height > size.width
        val previous = activeDisplaySize
        if (areas.turnsWithScreen && display.rotation != displayRotation() && size == previous) {
            // The turn arrived before the window's new size: note it and wait for the size, which picks
            // the area, instead of letting the old rotation look like a changed layout.
            sessionDisplay = display.copy(rotation = displayRotation())
            Log.i(TAG, "Screen turned before the window resized (${size.width}x${size.height}); waiting for its size")
            return true
        }
        val turned = previous != null && !split && (previous.height > previous.width) != portrait
        if (turned && !areas.turnsWithScreen) return false
        if (split) {
            // Against the whole screen, which the system bars (shown in BYD's split screen) do not change.
            val screen = android.util.DisplayMetrics().also { windowManager.defaultDisplay.getRealMetrics(it) }
            val screenLong = maxOf(screen.widthPixels, screen.heightPixels).toFloat()
            val screenShort = minOf(screen.widthPixels, screen.heightPixels).toFloat()
            if (screenLong > 0 && screenShort > 0) {
                if (portrait) SplitScreenSettings.saveWindow(this, true, size.width / screenShort, size.height / screenLong)
                else SplitScreenSettings.saveWindow(this, false, size.width / screenLong, size.height / screenShort)
            }
        }
        val target = areas.indexFor(size.width, size.height, split, portrait) ?: return false
        if (sidePanelShown) resetSidePanel() // a turn or the split screen ends the side panel
        // The same whole-screen area without a turn (a camera window, say) keeps the usual handling.
        if (!turned && target == areas.current && areas.kindOf(target) == CarPlayViewAreas.Kind.FULL_SCREEN) return false
        activeDisplaySize = size
        sessionDisplay = display.copy(rotation = displayRotation())
        val sent = if (target == areas.current) true else controller?.showViewArea(target) == true
        if (sent) areas.use(target)
        videoView?.let { updateVideoLayout(it.width, it.height) }
        val message = "Window ${previous?.width}x${previous?.height} -> ${size.width}x${size.height} " +
            "split=$split portrait=$portrait turned=$turned: view area $target sent=$sent"
        appendLog(message)
        Log.i(TAG, message)
        return true
    }

    /** Whether the screen itself is portrait now (DiPlay's own window may be a split-screen part of it). */
    @Suppress("DEPRECATION")
    private fun screenPortrait(): Boolean {
        val metrics = android.util.DisplayMetrics()
        windowManager.defaultDisplay.getRealMetrics(metrics)
        return metrics.heightPixels > metrics.widthPixels
    }

    @Suppress("DEPRECATION")
    private fun displayRotation(): Int = videoView?.display?.rotation ?: windowManager.defaultDisplay.rotation

    private fun displayLayoutChanged(newSize: DisplaySize? = activeDisplaySize): Boolean {
        val display = sessionDisplay ?: return false
        if (display.rotation != displayRotation()) return true
        if (display.hideTopBar != hideTopBar || display.hideBottomBar != hideBottomBar) return true
        // Another app's status bar is not a picture-in-picture window, though on a wide screen it changes the shape as much.
        if (newSize != null && !isMultiWindowActive() &&
            shrunkByAnotherAppsStatusBar(display, newSize.width, newSize.height, shownStatusBarHeight())) return false
        if (newSize != null && newSize.width > 0 && newSize.height > 0 &&
            display.windowWidth > 0 && display.windowHeight > 0) {
            // The negotiated canvas may be square to support screen rotation; compare the
            // actual startup window instead, or every return to a landscape window looks like PiP.
            val baseAspect = display.windowWidth.toDouble() / display.windowHeight
            val currentAspect = newSize.width.toDouble() / newSize.height
            val aspectDiff = kotlin.math.abs(currentAspect / baseAspect - 1.0)
            if (aspectDiff > 0.08 && AirPlayPersistence.loadAdaptPipResolution(this)) {
                return true
            }
        }
        return false
    }



    private fun contentRect(viewWidth: Int, viewHeight: Int): CarPlayVideoLayout {
        val display = sessionDisplay ?: return CarPlayVideoLayout(0f, 0f, viewWidth.toFloat(), viewHeight.toFloat())
        // In the head unit's split screen, or on a turning screen's square canvas, CarPlay draws in part of
        // the canvas; that area fills the window and the rest falls outside it. Video and touches both
        // follow this. An area of the whole canvas keeps the usual fit.
        display.viewAreas?.let { areas ->
            val area = areas.layoutArea(areas.current)
            if (area.width != display.width || area.height != display.height) {
                val scaleX = viewWidth.toFloat() / area.width
                val scaleY = viewHeight.toFloat() / area.height
                return CarPlayVideoLayout(-area.originX * scaleX, -area.originY * scaleY,
                    display.width * scaleX, display.height * scaleY)
            }
        }
        return CarPlayVideoLayout.fit(display.width, display.height, viewWidth, viewHeight)
    }

    private fun updateVideoLayout(viewWidth: Int, viewHeight: Int) {
        val view = videoView ?: return
        if (viewWidth <= 0 || viewHeight <= 0) return
        val content = contentRect(viewWidth, viewHeight)
        blackCornerOverlay?.setContentBounds(RectF(content.left, content.top,
            content.left + content.width, content.top + content.height))
        val fallback = fallbackVideoView
        if (fallback != null) {
            val bounds = CarPlaySurfaceBounds.from(content)
            if (fallbackVideoBounds != bounds) {
                fallbackVideoBounds = bounds
                fallback.layoutParams = FrameLayout.LayoutParams(bounds.width, bounds.height,
                    Gravity.TOP or Gravity.LEFT).apply {
                    leftMargin = bounds.left
                    topMargin = bounds.top
                }
            }
        } else {
            (view as? TextureView)?.setTransform(Matrix().apply {
                setScale(content.width / viewWidth, content.height / viewHeight)
                postTranslate(content.left, content.top)
            })
        }
        if (sidePanelShown) placeSidePanel(viewWidth, viewHeight)
        placeSidePanelTab(viewWidth, viewHeight)
    }

    private fun recordDetectedMaximum(size: DisplaySize) {
        val width = maxOf(maximumDetectedWidthPixels, size.width)
        val height = maxOf(maximumDetectedHeightPixels, size.height)
        if (width == maximumDetectedWidthPixels && height == maximumDetectedHeightPixels) return
        maximumDetectedWidthPixels = width
        maximumDetectedHeightPixels = height
        AirPlayPersistence.saveMaximumDetectedDisplay(this, width, height)
    }

    private fun maybeStartCarPlay() {
        if (shuttingDown.get()) return
        if (CarPlayBackgroundSession.hasSession() && !CarPlayBackgroundSession.isOwner(this)) {
            if (!adoptBackgroundSession()) mainHandler.postDelayed({ maybeStartCarPlay() }, 500)
            return
        }
        if (controller == null && adoptBackgroundSession()) return
        // The video view is chosen once per activity; a changed Direct video output setting needs a new one.
        if (controller == null && AirPlayPersistence.loadDirectVideoOutput(this) != directVideoOutput) {
            appendLog("Video output setting changed; rebuilding the video view")
            experimentDetail(ExperimentKeys.DIRECT_VIDEO_OUTPUT, "rebuilding the video view: direct video output " +
                "$directVideoOutput → ${AirPlayPersistence.loadDirectVideoOutput(this)}")
            // No session runs here, but a restart keeps this host as the session owner; the new instance
            // must be able to start its own.
            if (CarPlayBackgroundSession.isOwner(this)) CarPlayBackgroundSession.clear()
            recreate()
            return
        }
        val size = activeDisplaySize ?: return
        val transportReady = if (wirelessEnabled) wirelessPermissionsReady else vpnReady
        val locationReady = !locationReportingEnabled || locationPermissionAvailable
        if (
            !transportReady ||
            !locationReady ||
            !microphonePermissionResolved ||
            shuttingDown.get() ||
            handshakeResetInProgress ||
            pendingDisplaySize != null ||
            controller != null
        ) {
            return
        }
        startCarPlay(windowForReconnect(size))
    }

    /** The window CarPlay will be shown in, which is not the current one under another app's status bar. */
    private fun windowForReconnect(size: DisplaySize): DisplaySize {
        val replaced = replacedDisplay ?: return size
        if (isMultiWindowActive() || replaced.rotation != displayRotation() || replaced.hideTopBar != hideTopBar ||
            replaced.hideBottomBar != hideBottomBar ||
            !shrunkByAnotherAppsStatusBar(replaced, size.width, size.height, shownStatusBarHeight())) return size
        appendLog("Reconnecting for the full window ${replaced.windowWidth}x${replaced.windowHeight}: " +
            "another app's status bar left ${size.width}x${size.height}")
        return DisplaySize(replaced.windowWidth, replaced.windowHeight)
    }

    private fun reconnectAfterLoss(
        reason: String,
        startupFailure: WirelessStartupFailure? = null,
        englishReason: String = reason,
        knownCause: ConnectionFailureCause? = null,
    ) {
        if (!CarPlayBackgroundSession.isOwner(this)) return
        // Also when a retry is already pending and this loss is dropped: that retry must not skip.
        lossSinceControlRunning = true
        if (shuttingDown.get() || handshakeResetInProgress || startupRetryStopped) return
        if (reconnectScheduled) return
        val startupRetry = startupFailure?.let(startupRetryBudget::next)
        if (startupFailure != null && startupRetry == null) {
            startupRetryStopped = true
            startupRetryButton?.visibility = View.VISIBLE
            if (knownCause != null) {
                setConnectionStage("${getString(ConnectionFailureGuidance.stage(knownCause))}\n" +
                    getString(R.string.wireless_startup_retries_exhausted))
            } else if (startupFailure == WirelessStartupFailure.HOTSPOT_CONFIGURATION) {
                // Its cause is in English, for the report; the help line below says what to check.
                setConnectionStage("${getString(R.string.hotspot_network_not_ready)}\n" +
                    getString(R.string.wireless_startup_retries_exhausted))
            } else if (!startupFailure.retryable) {
                setConnectionStage(reason, englishReason)
            } else {
                setConnectionStage("$reason\n${getString(R.string.wireless_startup_retries_exhausted)}",
                    "$englishReason\n${englishResources.getString(R.string.wireless_startup_retries_exhausted)}")
            }
            appendLog("wireless startup recovery stopped generation=$restartGeneration reason=$startupFailure retries=${startupRetryBudget.retries}")
            return
        }
        if (startupRetry?.slow == true) {
            // The quick retries are used up: keep trying once a minute, and let the driver try at once.
            startupRetryButton?.visibility = View.VISIBLE
            val slowly = getString(R.string.wireless_startup_retrying_slowly)
            val slowlyEnglish = englishResources.getString(R.string.wireless_startup_retrying_slowly)
            if (knownCause != null) {
                setConnectionStage("${getString(ConnectionFailureGuidance.stage(knownCause))}\n$slowly")
            } else {
                setConnectionStage("$reason\n$slowly", "$englishReason\n$slowlyEnglish")
            }
            startupRetrySlow = true
            if (startupRetryBudget.retries == WirelessStartupPolicy.MAX_STARTUP_RETRIES + 1) {
                appendLog("wireless startup recovery slowed generation=$restartGeneration reason=$startupFailure " +
                    "retries=${WirelessStartupPolicy.MAX_STARTUP_RETRIES}; retrying every " +
                    "${WirelessStartupPolicy.SLOW_RETRY_MILLIS / 1000} s")
            }
        }
        reconnectScheduled = true
        val generation = restartGeneration
        val delayMillis = if (startupRetry != null) {
            startupRetry.delayMillis
        } else if (reason.contains("AirPlay iAP tunnel", ignoreCase = true)) {
            IAP_TUNNEL_RECONNECT_DELAY_MILLIS
        } else {
            (RECONNECT_DELAY_MILLIS * (1L shl reconnectAttempts.coerceAtMost(4))).coerceAtMost(30_000L)
        }
        reconnectAttempts += 1
        appendLog("$reason; retrying in ${delayMillis}ms generation=$generation startupFailure=$startupFailure startupRetries=${startupRetryBudget.retries}" +
            (if (startupRetry?.restartHotspot == true) " restartHotspot=true" else ""))
        val controlRunsAtFailure = controlRunningCount
        val retry = Runnable {
            reconnectScheduled = false
            pendingReconnect = null
            reconnectWaitsForBluetooth = false
            if (
                shuttingDown.get() ||
                    handshakeResetInProgress || startupRetryStopped ||
                generation != restartGeneration
            ) {
                return@Runnable
            }
            // A wired attempt can report a failure and still go on: a second CarPlay mode request
            // failed while the iPhone was already switching, and the switch then completed (#873).
            // Leave it alone only if it is still running; a loss after its recovery still restarts.
            if (controlRunningCount != controlRunsAtFailure && !lossSinceControlRunning) {
                appendLog("Not reconnecting after $reason: the same attempt is running again")
                return@Runnable
            }
            if (startupRetry?.restartHotspot == true) {
                restartCarHotspotThen(generation) { restartCarPlay("Reconnecting after $reason") }
            } else {
                restartCarPlay("Reconnecting after $reason")
            }
        }
        pendingReconnect = retry
        reconnectWaitsForBluetooth = englishReason.contains(BluetoothRadioCheck.RADIO_OFF_MARK, true)
        mainHandler.postDelayed(retry, delayMillis)
    }

    /**
     * The iPhone took the Wi-Fi details over Bluetooth but did not join the car's hotspot, several times in a row:
     * switches the hotspot off and on again ([CarHotspotTethering.restartForRecovery]), then runs [then]. Both on a
     * worker thread, so the hotspot is back on whatever happens to the attempt meanwhile.
     */
    private fun restartCarHotspotThen(generation: Int, then: () -> Unit) {
        val app = applicationContext
        if (!CarHotspotSettings.shouldEnable(app, wirelessEnabled, wirelessHotspotMode)) {
            appendLog("car hotspot restart skipped: DiPlay does not switch the car hotspot on " +
                "(auto-enable=${CarHotspotSettings.enabled(app)} mode=$wirelessHotspotMode)")
            then()
            return
        }
        appendLog("car hotspot restart: the iPhone did not join it after " +
            "${startupRetryBudget.hotspotMisses} attempts in a row")
        // Still a retry in progress: a late failure of the old attempt must not schedule another meanwhile, and
        // Retry waits for the hotspot to be back (its restart runs in this window; the post below shows it again).
        reconnectScheduled = true
        startupRetryButton?.visibility = View.GONE
        Thread({
            val lines = java.util.Collections.synchronizedList(mutableListOf<String>())
            // Disconnect or the menu may have started a new attempt meanwhile; its hotspot must stay on.
            val result = CarHotspotTethering.restartForRecovery(app,
                stillWanted = { generation == restartGeneration && !shuttingDown.get() }) { lines += it }
            mainHandler.post {
                lines.toList().forEach { appendLog("car hotspot restart: $it") }
                appendLog("car hotspot restart: $result")
                // A newer attempt (Disconnect, the menu) owns the retry state now.
                if (generation != restartGeneration) return@post
                reconnectScheduled = false
                if (startupRetrySlow) startupRetryButton?.visibility = View.VISIBLE
                if (shuttingDown.get()) return@post
                then()
            }
        }, "diplay-hotspot-restart").apply { isDaemon = true }.start()
    }

    /** The Retry button: starts over at once with the quick retries. */
    private fun retryStartupNow() {
        if (!CarPlayBackgroundSession.isOwner(this) || shuttingDown.get() || handshakeResetInProgress) return
        startupRetryBudget.manualRetry()
        startupRetryStopped = false
        startupRetrySlow = false
        reconnectAttempts = 0
        // A slow retry may be waiting: this attempt replaces it, and its failure must schedule the next.
        pendingReconnect?.let(mainHandler::removeCallbacks)
        pendingReconnect = null
        reconnectScheduled = false
        startupRetryButton?.visibility = View.GONE
        restartCarPlay(getString(R.string.connecting_to_your_iphone))
    }

    /** Full-stack fallback when an AirPlay-only reconnect is unavailable. */
    private fun restartCarPlay(reason: String) {
        if (!CarPlayBackgroundSession.isOwner(this)) return
        if (shuttingDown.get() || handshakeResetInProgress) return
        val size = activeDisplaySize ?: return
        startupRetryBudget.disconnected()
        startupRetrySlow = false
        // A retry may still be waiting (Retry tapped, the menu reconnected): this attempt replaces it, and its own
        // failure must be able to schedule the next one.
        pendingReconnect?.let(mainHandler::removeCallbacks)
        pendingReconnect = null
        reconnectScheduled = false
        startupRetryButton?.visibility = View.GONE
        showHotspotActions(false)
        appendLog(reason)
        activeScreenStreamTypes.clear()
        setConnectionStage(reason)
        Log.i(TAG, "$reason; rebuilding stack at ${size.width}x${size.height}")
        val generation = ++restartGeneration
        handshakeResetInProgress = true
        val oldController = controller
        val oldSink = sink
        CarPlayMediaKeys.detach(oldController)
        MConfigCommands.sessionEnded()
        CallCardOutput.sessionEnded()
        endSessionLook()
        CarPlayBackgroundSession.clear(oldController, keepOwner = true)
        controller = null
        // The dimming and the look ended with the session, and the map and the side panel went away.
        mainHandler.post { refreshQuickMenu() }
        oldSink?.let(retiringSinks::add)
        sink = null
        sessionDisplay?.let { replacedDisplay = it }
        sessionDisplay = null
        clearIphoneCornerMask()
        discardLastPicture()
        val diagnosticLog = sessionLog
        teardownExecutor.execute {
            val started = System.nanoTime()
            oldController?.close()
            val completed = oldController?.awaitClosed(CONTROLLER_CLOSE_TIMEOUT_MILLIS) ?: true
            AsyncDiagnosticLog.append(
                diagnosticLog,
                "${CarPlayController.CONNECTION_DIAGNOSTIC_PREFIX} generation=$generation " +
                    "restart teardownWaitCompleted=$completed " +
                    "elapsedMs=${((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(0)}",
            )
            oldSink?.let(::closeRetiringSink)
            runOnUiThread {
                if (!shuttingDown.get() && generation == restartGeneration) {
                    handshakeResetInProgress = false
                    // The display can rotate again while the old stack is closing. Use the
                    // latest accepted size, and wait for any pending resize to settle first.
                    maybeStartCarPlay()
                }
            }
        }
    }

    private fun showDiPlayHome(page: String = "home") {
        releaseCarPlayTouches()
        OwnScreenStart.start(this, Intent(this, DiPlayActivity::class.java)
            .putExtra("page", page).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT), ::appendLog)
    }

    /** Keep a timed-out sink visible to surface teardown until its codecs have actually been released. */
    private fun closeRetiringSink(owner: AndroidMediaSink) {
        owner.close()
        val owners = retiringSinks
        owner.whenVideoReleased { owners.remove(owner) }
        // Preserve bounded teardown sequencing without blocking the UI or forgetting a live worker.
        owner.awaitVideoReleased(sinkReleaseWaitMillis)
    }

    /** The swipe down over CarPlay. */
    private fun openQuickMenu() = openQuickMenu(null)

    /** [focus]: the button a knob or a remote was on. */
    private fun openQuickMenu(focus: CharSequence?) {
        if (safeAreaEditorActive || quickMenu != null) return
        val root = videoView?.parent as? FrameLayout ?: return
        cancelTemporarySystemBars()
        closePicturePanel()
        releaseCarPlayTouches()
        val menu = QuickMenu(this, overlayPalette, quickMenuActions())
        root.addView(menu, FrameLayout.LayoutParams(-1, -1))
        quickMenu = menu
        gestureOverlay?.isFocusable = false
        menu.focusButton(focus)
    }

    private fun closeQuickMenu() {
        val menu = quickMenu ?: return
        (menu.parent as? ViewGroup)?.removeView(menu)
        quickMenu = null
        letGestureLayerTakeFocus()
    }

    private fun letGestureLayerTakeFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) gestureOverlay?.focusable = View.FOCUSABLE_AUTO
    }

    /** The buttons again after one of them, or the light or dark theme, changed what they say. */
    private fun refreshQuickMenu() {
        val focus = (quickMenu ?: return).focusedButton()
        closeQuickMenu()
        openQuickMenu(focus)
    }

    private fun quickMenuActions(): QuickMenu.Actions {
        fun closing(action: () -> Unit): () -> Unit = { closeQuickMenu(); action() }
        return QuickMenu.Actions(
            status = quickMenuStatus(),
            mapPlaces = GeelyClusterMap.places(),
            mapPlace = GeelyClusterMap.place(),
            moveMap = { place -> GeelyClusterMap.moveTo(place); refreshQuickMenu() },
            sidePanelShown = sidePanelShown,
            sidePanel = closing { showSidePanel(!sidePanelShown) }.takeIf { sessionDisplay?.viewAreas?.sidePanel() != null },
            dimmed = dimOverlay?.visibility == View.VISIBLE,
            dim = closing { appendLog("Menu: ${toggleDim()}") },
            night = nightModeController.night,
            dayNight = closing { appendLog("Menu: ${toggleDayNight()}") },
            fullScreen = hideTopBar && hideBottomBar,
            toggleFullScreen = closing { appendLog("Menu: ${toggleFullScreen()}") }.takeIf { !isMultiWindowActive() },
            reconnect = closing {
                startupRetryBudget.manualRetry()
                startupRetryStopped = false
                restartCarPlay("Reconnect from the menu over CarPlay")
            },
            settings = closing { showDiPlayHome("settings") },
            disconnect = closing {
                showDiPlayHome()
                CarPlayBackgroundSession.stop("menu over CarPlay")
            },
            close = ::closeQuickMenu,
        )
    }

    /** One line: how CarPlay is connected and, on the car's own hotspot, its band and the car's own Wi-Fi. No names. */
    private fun quickMenuStatus(): String {
        if (!wirelessEnabled) return getString(R.string.quick_menu_status_usb)
        val parts = mutableListOf(getString(R.string.quick_menu_status_wireless))
        if (wirelessHotspotMode == WirelessHotspotMode.MANUAL) {
            when (com.shilapi.xcertplay.network.CarWifiClientState.band(com.shilapi.xcertplay.network.CarHotspotBand.lastFrequencyMHz)) {
                "2.4GHz" -> parts += getString(R.string.quick_menu_status_band_24)
                "5GHz" -> parts += getString(R.string.quick_menu_status_band_5)
            }
            val client = com.shilapi.xcertplay.network.CarWifiClientState.read(this)
            if (client.enabled == true) parts += getString(
                if (client.joined) R.string.quick_menu_status_wifi_on else R.string.quick_menu_status_wifi_off)
        }
        return parts.joinToString(" · ")
    }

    private fun openPicturePanel() {
        closePicturePanel()
        val generation = picturePanelGeneration
        val root = videoView?.parent as? FrameLayout ?: return
        releaseCarPlayTouches()
        root.post {
            if (generation != picturePanelGeneration || isFinishing || isDestroyed) return@post
            val panel = CarPlayPicturePanel(
                this,
                adjustmentsAvailable = fallbackVideoView == null,
                initialPalette = overlayPalette,
                close = ::closePicturePanel,
            )
            val availableWidth = (root.width - dp(24)).coerceAtLeast(1)
            val width = minOf(dp(420), if (root.width < dp(800)) availableWidth else (root.width * 0.42f).toInt())
            val height = minOf(dp(540), root.height - dp(24)).coerceAtLeast(1)
            root.addView(panel, FrameLayout.LayoutParams(width, height, Gravity.END or Gravity.TOP).apply {
                topMargin = dp(12); marginEnd = dp(12)
            })
            picturePanel = panel
        }
    }

    private fun closePicturePanel() {
        ++picturePanelGeneration
        picturePanel?.let { (it.parent as? ViewGroup)?.removeView(it) }
        picturePanel = null
        CarPlayPicture.showOriginal(false)
    }

    private fun shutdown(terminateProcess: Boolean, reason: String, completion: () -> Unit = {}) {
        if (!shuttingDown.compareAndSet(false, true)) { completion(); return }
        resetSidePanel()
        releaseSidePanelEffects()
        startupRetryBudget.disconnected()
        restartGeneration += 1
        mainHandler.removeCallbacks(applyDisplaySize)
        val serviceStart = DiPlaySessionService.latestStart()
        val oldController = controller
        val oldSink = sink
        CarPlayMediaKeys.detach(oldController)
        MConfigCommands.sessionEnded()
        CallCardOutput.sessionEnded()
        endSessionLook()
        CarPlayBackgroundSession.clear(oldController)
        controller = null
        oldSink?.let(retiringSinks::add)
        sink = null
        sessionDisplay = null
        discardLastPicture()
        Log.i(TAG, "shutdown reason=$reason terminateProcess=$terminateProcess")
        // Into the session log too: a window that is about to go may already have closed its own log.
        SessionLogLines.append(applicationContext, "Session shutdown reason=$reason terminateProcess=$terminateProcess")
        runCatching { ExperimentLog.sessionEnded(applicationContext, CarMake.current(applicationContext), experimentSessionOwner) }
        teardownExecutor.execute {
            oldController?.close()
            val clean = oldController?.awaitClosed(CONTROLLER_CLOSE_TIMEOUT_MILLIS) ?: true
            oldSink?.let(::closeRetiringSink)
            airPlayCommandExecutor.shutdown()
            if (terminateProcess) {
                applicationContext.stopService(Intent(applicationContext, CarPlayVpnService::class.java))
            }
            Log.i(TAG, "shutdown complete clean=$clean")
            if (terminateProcess) DiPlaySessionService.awaitStarted()
            DiPlaySessionService.stop(applicationContext, serviceStart)
            teardownExecutor.shutdown()
            mainHandler.post { completion() }
            if (terminateProcess) {
                // Bonjour says goodbye on a thread of its own; let the iPhone hear it before the process ends.
                CarPlayBonjour.awaitPreviousClose()
                Process.killProcess(Process.myPid())
            }
        }
    }

    private fun observeVideoWindow(texture: TextureView) {
        val probe = object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (!texture.isAttachedToWindow) return true
                removeVideoSurfaceProbe()
                if (isDestroyed || videoView !== texture) return true
                val unsafeDecoder = textureUnsafeVideoDecoder()
                val mode = carPlayVideoSurfaceMode(
                    texture.isHardwareAccelerated, directVideoOutput, textureUnsafeDecoder = unsafeDecoder != null)
                appendLog("Video output mode=$mode windowHardwareAccelerated=${texture.isHardwareAccelerated} " +
                    "directVideoOutput=$directVideoOutput textureUnsafeDecoder=${unsafeDecoder ?: "none"}")
                videoOutputExperiments("decision mode=$mode windowHardwareAccelerated=${texture.isHardwareAccelerated}",
                    detailOnly = true)
                if (mode == CarPlayVideoSurfaceMode.TEXTURE) {
                    videoOutputExperiments("refused: the video stays on TextureView", detailOnly = false)
                    return true
                }
                useFallbackVideoSurface(texture, unsafeDecoder)
                return false // Measure the replacement before drawing the software window.
            }
        }
        videoSurfaceProbe = probe
        texture.viewTreeObserver.addOnPreDrawListener(probe)
    }

    /** The default H.264 decoder, and the HEVC one when HEVC is on, if its pictures cannot be textures. */
    private fun textureUnsafeVideoDecoder(): String? = try {
        val decoders = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { !it.isEncoder }
            .map { VideoDecoderInfo(it.name, it.supportedTypes.toList()) }
        val mimes = listOfNotNull(MediaFormat.MIMETYPE_VIDEO_AVC, MediaFormat.MIMETYPE_VIDEO_HEVC.takeIf { hevcEnabled })
        textureUnsafeDecoder(decoders, mimes)
    } catch (error: RuntimeException) {
        appendLog("Video decoder list unavailable: ${error.message}")
        null
    }

    private fun removeVideoSurfaceProbe() {
        val probe = videoSurfaceProbe ?: return
        videoView?.viewTreeObserver?.takeIf { it.isAlive }?.removeOnPreDrawListener(probe)
        videoSurfaceProbe = null
    }

    private fun useFallbackVideoSurface(texture: TextureView, unsafeDecoder: String?) {
        val root = texture.parent as? FrameLayout ?: run {
            videoOutputExperiments("refused: the video view has no FrameLayout parent, it stays on TextureView",
                detailOnly = false)
            return
        }
        val index = root.indexOfChild(texture)
        val viewport = FrameLayout(this).apply { clipChildren = true }
        val surfaceView = SurfaceView(this)
        pictureBinding?.close()
        pictureBinding = null
        // Detach our wrapper before removing its TextureView; a late destruction callback
        // must not clear the framework-owned replacement surface.
        videoSurfaceOwner.clear()
        currentSurfaceTexture = null
        texture.surfaceTextureListener = null
        root.removeView(texture)
        videoView = viewport
        fallbackVideoView = surfaceView
        surfaceView.holder.addCallback(fallbackSurfaceCallback)
        viewport.addView(surfaceView, FrameLayout.LayoutParams(-1, -1))
        viewport.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            val width = right - left
            val height = bottom - top
            updateVideoLayout(width, height)
            if (width != oldRight - oldLeft || height != oldBottom - oldTop) {
                scheduleDisplaySize(width, height)
            }
        }
        root.addView(viewport, index, texture.layoutParams)
        if (directVideoOutput) experimentLog(ExperimentKeys.DIRECT_VIDEO_OUTPUT, "applied SurfaceView")
        appendLog(if (directVideoOutput) {
            "Using SurfaceView video output: direct video output, frames shown as soon as they are decoded; " +
                "picture adjustments unavailable"
        } else if (unsafeDecoder != null) {
            "Using SurfaceView video output: $unsafeDecoder pictures cannot be shown as a texture; " +
                "picture adjustments unavailable"
        } else {
            "Using SurfaceView video output: window has no hardware acceleration; picture adjustments unavailable"
        })
    }

    /** A dimension of the platform's own resources in pixels, or 0 when this build has none by [name]. */
    private fun systemDimension(name: String): Int {
        val id = resources.getIdentifier(name, "dimen", "android")
        return if (id != 0) runCatching { resources.getDimensionPixelSize(id) }.getOrDefault(0) else 0
    }

    // Copies the SurfaceView's current picture (at half size) before its surface goes, waiting briefly for it.
    private fun captureLastPicture() {
        val surfaceView = fallbackVideoView ?: return
        val bounds = fallbackVideoBounds ?: return
        if (!surfaceView.holder.surface.isValid) return
        val picture = Bitmap.createBitmap((bounds.width / 2).coerceAtLeast(1), (bounds.height / 2).coerceAtLeast(1),
            Bitmap.Config.ARGB_8888)
        val done = java.util.concurrent.CountDownLatch(1)
        val copied = java.util.concurrent.atomic.AtomicBoolean(false)
        val requested = runCatching {
            PixelCopy.request(surfaceView, picture, { result ->
                copied.set(result == PixelCopy.SUCCESS)
                done.countDown()
            }, Handler(pictureCopyThread.looper))
        }.isSuccess
        if (requested) done.await(PICTURE_COPY_WAIT_MILLIS, java.util.concurrent.TimeUnit.MILLISECONDS)
        // Not recycled by hand: the picture shown last may still be on screen when DiPlay leaves again.
        if (copied.get()) lastPicture = picture
        appendLog("Last picture kept=${copied.get()}")
    }

    private fun showLastPicture() {
        if (sink == null) return
        val picture = lastPicture ?: return
        val surfaceView = fallbackVideoView ?: return
        val viewport = surfaceView.parent as? FrameLayout ?: return
        val hold = pictureHold?.takeIf { it.parent === viewport } ?: ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_XY
            isClickable = false
            isFocusable = false
        }.also {
            pictureHold?.let { old -> (old.parent as? ViewGroup)?.removeView(old) }
            pictureHold = it
            viewport.addView(it)
        }
        (surfaceView.layoutParams as? FrameLayout.LayoutParams)?.let { hold.layoutParams = FrameLayout.LayoutParams(it) }
        hold.animate().cancel()
        hold.setImageBitmap(picture)
        hold.alpha = 1f
        hold.visibility = View.VISIBLE
        pictureHoldBaseline = sink?.liveVideoCounters()?.rendered ?: -1L
        pictureHoldStartMillis = SystemClock.uptimeMillis()
        mainHandler.removeCallbacks(pictureHoldTick)
        mainHandler.postDelayed(pictureHoldTick, 50L)
        appendLog("Last picture shown until a new frame")
    }

    // Forgets the last picture with its session, and stops showing or asking for one.
    private fun discardLastPicture() {
        mainHandler.removeCallbacks(pictureHoldTick)
        mainHandler.removeCallbacks(pictureRetry)
        pictureHold?.let { hold ->
            hold.animate().cancel()
            hold.visibility = View.GONE
            hold.setImageDrawable(null)
        }
        lastPicture = null
    }

    private fun attachSurface(surface: Surface) {
        sink?.setSurface(SCREEN_TYPE_MAIN, surface)
        // Settings can turn the map off during a session that asked for a cluster stream: that stream then
        // stays without a surface, never on the main one (two decoders must not draw into one Surface).
        if (AirPlayPersistence.loadClusterMapEnabled(this) || controller?.configuredClusterSize() != null) {
            if (clusterOutputReady()) clusterSurface?.let { sink?.setSurface(SCREEN_TYPE_ALT, it) }
        } else {
            sink?.setSurface(SCREEN_TYPE_ALT, surface)
        }
    }

    private fun onHostTouch(view: View, event: MotionEvent): Boolean {
        if (safeAreaEditorActive || quickMenu != null) return true

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                gestureSequenceActive = false
                gestureTracking = false
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (gestureFingerCount > 0 && event.pointerCount == gestureFingerCount && !gestureSequenceActive) {
                    gestureSequenceActive = true
                    gestureTracking = true
                    gestureStartX = pointerCentroid(event, horizontal = true)
                    gestureStartY = pointerCentroid(event, horizontal = false)
                    releaseCarPlayTouches()
                    appendLog("Settings swipe tracking started; fingers=$gestureFingerCount")
                    return true
                }
            }
        }

        if (gestureSequenceActive) {
            // A call or Home took the touch.
            if (event.actionMasked == MotionEvent.ACTION_CANCEL) {
                gestureTracking = false
                gestureSequenceActive = false
                return true
            }
            if (event.actionMasked == MotionEvent.ACTION_POINTER_UP || event.pointerCount != gestureFingerCount) {
                gestureTracking = false
            }
            if (!gestureTracking || event.pointerCount != gestureFingerCount) {
                if (event.actionMasked == MotionEvent.ACTION_UP ||
                    event.actionMasked == MotionEvent.ACTION_CANCEL
                ) {
                    gestureSequenceActive = false
                    gestureTracking = false
                } else if (event.actionMasked == MotionEvent.ACTION_POINTER_UP) {
                    gestureTracking = false
                }
                return true
            }
            if (event.actionMasked == MotionEvent.ACTION_MOVE) {
                val x = pointerCentroid(event, horizontal = true)
                val y = pointerCentroid(event, horizontal = false)
                val dx = x - gestureStartX
                val dy = y - gestureStartY
                if (abs(dy) >= dp(SWIPE_DISTANCE_DP) && abs(dy) >= abs(dx) * SWIPE_DIRECTION_RATIO) {
                    gestureTracking = false
                    if (dy > 0) {
                        // The menu takes the screen, and with it the fingers' release.
                        gestureSequenceActive = false
                        openQuickMenu()
                    } else showTemporarySystemBars()
                    // The remaining finger-up events stay swallowed: forwarding a release without its matching
                    // press creates phantom taps inside CarPlay.
                    return true
                }
            }
            return true
        }

        val content = contentRect(view.width, view.height)
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            touchOutsideContent = !content.contains(event.x, event.y)
        }
        if (touchOutsideContent) {
            // Ignore the entire touch sequence when it starts in a letterbox bar.
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                touchOutsideContent = false
            }
            return true
        }
        if (gestureFingerCount > 0 && holdTouch(event, content)) return true
        flushHeldTouch()
        val contacts = CarPlayTouchMapper.contacts(event, content)
        val queued = controller?.sendTouch(contacts) ?: false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN,
            MotionEvent.ACTION_POINTER_DOWN,
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_POINTER_UP,
            // The unmasked action keeps the pointer index: ACTION_POINTER_UP(1), not always (0).
            MotionEvent.ACTION_CANCEL -> Log.i(
                TAG,
                "touch action=${MotionEvent.actionToString(event.action)} " +
                    "pointer=${event.getPointerId(event.actionIndex)} pointers=${event.pointerCount} queued=$queued",
            )
        }
        return true
    }

    /** The dimming and a day or night chosen in the quick menu last only for the session. */
    private fun endSessionLook() {
        clearDim()
        clearSessionNight()
    }

    /** Off goes back to the bars as they were before it, one of them hidden included. */
    private fun toggleFullScreen(): String {
        val full = !(hideTopBar && hideBottomBar)
        val before = hideTopBar to hideBottomBar
        val (top, bottom) = if (full) true to true else AirPlayPersistence.loadBarsBeforeFullScreen(this) ?: (false to false)
        hideTopBar = top
        hideBottomBar = bottom
        AirPlayPersistence.saveHideTopBar(this, top)
        AirPlayPersistence.saveHideBottomBar(this, bottom)
        if (full) AirPlayPersistence.saveBarsBeforeFullScreen(this, before)
        applyFullscreenMode()
        refreshDisplaySizeAfterLayout()
        return if (full) "applied: full screen" else "applied: full screen off, top bar hidden=$top bottom bar hidden=$bottom"
    }

    private fun toggleDim(): String = dimOverlay?.let { overlay ->
        val dim = overlay.visibility != View.VISIBLE
        overlay.visibility = if (dim) View.VISIBLE else View.GONE
        if (dim) "applied: dimmed" else "applied: brightness back"
    } ?: "error: no overlay"

    private fun toggleDayNight(): String {
        val night = !nightModeController.night
        sessionNightOverride = true
        nightModeController.configure(if (night) CarPlayNightMode.NIGHT else CarPlayNightMode.DAY,
            nightModeOrNull(resources.configuration.uiMode) ?: false, ambientLightThreshold, ambientDelaySeconds,
            nightSchedule)
        return if (night) "applied: night until the session ends" else "applied: day until the session ends"
    }

    private fun clearDim() {
        dimOverlay?.visibility = View.GONE
    }

    private fun clearSessionNight() {
        if (!sessionNightOverride) return
        sessionNightOverride = false
        nightModeController.configure(carPlayNightMode, nightModeOrNull(resources.configuration.uiMode) ?: false,
            ambientLightThreshold, ambientDelaySeconds, nightSchedule)
    }

    /** Releases every finger on the iPhone, and drops a touch that has not reached it yet. */
    private fun releaseCarPlayTouches() {
        dropHeldTouch()
        controller?.sendTouch(emptyList())
    }

    /** True while [event] is kept back from the iPhone (see [heldTouch]). */
    private fun holdTouch(event: MotionEvent, content: CarPlayVideoLayout): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dropHeldTouch()
                heldTouch = MotionEvent.obtain(event)
                heldTouchContent = content
                heldTouchX = event.x
                heldTouchY = event.y
                mainHandler.postDelayed(sendHeldTouch, SETTINGS_SWIPE_HOLD_MILLIS)
                return true
            }
            // Nothing reached the iPhone yet, so there is nothing to release.
            MotionEvent.ACTION_CANCEL -> if (heldTouch != null) {
                dropHeldTouch()
                return true
            }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_POINTER_DOWN -> {
                val held = heldTouch ?: return false
                val moved = Math.hypot((event.getX(0) - heldTouchX).toDouble(), (event.getY(0) - heldTouchY).toDouble())
                if (moved > ViewConfiguration.get(this).scaledTouchSlop) return false
                held.recycle()
                heldTouch = MotionEvent.obtain(event)
                return true
            }
        }
        return false
    }

    /** Sends a held touch as it stands, every finger down. */
    private fun flushHeldTouch() {
        mainHandler.removeCallbacks(sendHeldTouch)
        val held = heldTouch ?: return
        val content = heldTouchContent
        heldTouch = null
        heldTouchContent = null
        val queued = content != null && controller?.sendTouch(CarPlayTouchMapper.contacts(held, content)) == true
        Log.i(TAG, "touch action=ACTION_DOWN pointers=${held.pointerCount} queued=$queued " +
            "heldMs=${SystemClock.uptimeMillis() - held.downTime}")
        held.recycle()
    }

    private fun dropHeldTouch() {
        mainHandler.removeCallbacks(sendHeldTouch)
        heldTouch?.recycle()
        heldTouch = null
        heldTouchContent = null
    }

    private fun pointerCentroid(event: MotionEvent, horizontal: Boolean): Float {
        var total = 0f
        for (index in 0 until event.pointerCount) {
            total += if (horizontal) event.getX(index) else event.getY(index)
        }
        return total / event.pointerCount
    }

    private fun onScreenStreamStateChanged(generation: Int, type: Int, active: Boolean) {
        runOnUiThread {
            if (shuttingDown.get() || generation != restartGeneration) return@runOnUiThread
            if (type == SCREEN_TYPE_MAIN && !active) clearIphoneCornerMask()
            if (active) {
                activeScreenStreamTypes.add(type)
            } else {
                activeScreenStreamTypes.remove(type)
            }
            if (type == SCREEN_TYPE_MAIN) {
                noPictureShown = false
                mainHandler.removeCallbacks(noPictureCheck)
                if (active) mainHandler.postDelayed(noPictureCheck, NO_PICTURE_MILLIS)
            }
            if (type == SCREEN_TYPE_ALT) {
                Log.i(ClusterMapPresentation.TAG, "cluster stream active=$active")
                appendLog("Cluster map: stream active=$active")
                clusterPresentation?.setStreamActive(active)
                MapMirrors.setStreamActive(active)
                if (active) {
                    mainHandler.removeCallbacks(hideIdleCenterMap)
                    mainHandler.removeCallbacks(releaseIdleCluster)
                    if (!CenterMapOverlay.shown) CenterMapOverlay.scheduleShow()
                    if (clusterReleasedWhileIdle) {
                        clusterReleasedWhileIdle = false
                        appendLog("Cluster map: CarPlay map is back; taking the cluster again")
                        ensureClusterPresentation()
                    }
                } else {
                    mainHandler.postDelayed(hideIdleCenterMap, CENTER_MAP_IDLE_MILLIS)
                    // A reconnect is quicker. When the iPhone has gone, the car may stop DiPlay soon after,
                    // and a cluster still held then stayed in BYD's simple mode until a restart (#883, #803).
                    mainHandler.removeCallbacks(releaseIdleCluster)
                    mainHandler.postDelayed(releaseIdleCluster, CLUSTER_IDLE_RELEASE_MILLIS)
                }
            }
            updateDebugOverlays()
        }
    }

    private fun setStatus(stringId: Int) {
        val message = getString(stringId)
        val englishMessage = englishResources.getString(stringId)
        runOnUiThread {
            setConnectionStage(message, englishMessage)
            appendLog(message)
        }
    }

    private fun setConnectionStage(stringId: Int) =
        setConnectionStage(getString(stringId), englishResources.getString(stringId))

    private fun connectionInstructions(status: CarPlayStatus?): String = getString(when {
        status is CarPlayStatus.IphoneNotListed ->
            if (status.nonHubDeviceListed) R.string.connection_help_usb_device_not_iphone else R.string.connection_help_no_usb_device
        wirelessEnabled -> R.string.keep_your_iphone_nearby_with_bluetooth_and_wi_fi_on_allow
        else -> R.string.use_a_usb_data_cable_and_unlock_your_iphone_allow_trust_an
    })

    private fun showConnectionHelp(failure: CarPlayStatus.Failed?) {
        connectionInstructionsView?.visibility = if (failure == null) View.VISIBLE else View.GONE
        connectionHelpView?.apply {
            visibility = if (failure == null) View.GONE else View.VISIBLE
            if (failure != null) text = getString(ConnectionFailureGuidance.message(failure, wirelessEnabled, wirelessHotspotMode))
        }
        // As the stage line: once the retries stopped, a later failure of the same attempt changes nothing here.
        if (failure == null || !startupRetryStopped) showHotspotActions(failure != null && hotspotToBlame(failure))
    }

    private fun hotspotToBlame(failure: CarPlayStatus.Failed): Boolean =
        wirelessEnabled && wirelessHotspotMode == WirelessHotspotMode.MANUAL && when (failure.knownCause) {
            ConnectionFailureCause.CAR_HOTSPOT_OFF, ConnectionFailureCause.CAR_HOTSPOT_START_TIMED_OUT,
            ConnectionFailureCause.CAR_HOTSPOT_START_FAILED -> true
            // The automatic start lacks Android's access, or this firmware does not let DiPlay start the hotspot.
            null -> failure.startupFailure == WirelessStartupFailure.HOTSPOT_CONFIGURATION &&
                when (CarHotspotStatus.isEnabled(this)) {
                    true -> false
                    false -> true
                    null -> CarHotspotHelp.offer(this) == CarHotspotHelp.Offer.ALLOW_ACCESS
                }
            else -> false
        }

    /** The offer the button shows: a tap acts on what the driver read, though the hotspot may have changed since. */
    private var hotspotOffer: CarHotspotHelp.Offer? = null

    private fun showHotspotActions(show: Boolean) {
        hotspotActions?.visibility = if (show) View.VISIBLE else View.GONE
        if (!show) {
            mainHandler.removeCallbacks(watchHotspot)
            return
        }
        val offer = CarHotspotHelp.offerAfterFailure(this)
        hotspotOffer = offer
        hotspotAutoButton?.visibility = if (offer == null) View.GONE else View.VISIBLE
        offer?.let { hotspotAutoButton?.setText(it.label) }
    }

    private fun acceptHotspotOffer() {
        if (hotspotOffer == null || hotspotOffer == CarHotspotHelp.Offer.ALREADY_ON) {
            if (CarHotspotStatus.isEnabled(this) == false) {
                CarHotspotSettings.setOffReportIgnored(this, true)
                appendLog("car hotspot: Android reports it off; the driver says it is on")
            }
            retryStartupNow()
            return
        }
        val ready = CarHotspotHelp.accept(this)
        appendLog("car hotspot automatic start turned on from the connection screen; writeSettings=$ready")
        if (ready) retryStartupNow() else leaveForHotspotScreen(CarHotspotHelp.openWriteAccess(this))
    }

    private fun leaveForHotspotScreen(opened: Boolean) {
        // Also when it did not open: the message sends the driver to the same setting.
        hotspotScreenOpened = true
        if (!opened) Toast.makeText(this, R.string.open_this_setting_from_your_car_s_settings_app, Toast.LENGTH_LONG).show()
        showHotspotActions(true)
    }

    /** Back from the hotspot's or the access screen: connect when the hotspot can work now, or show what is left. */
    private fun returnedFromHotspotScreen() {
        if (!hotspotScreenOpened) return
        hotspotScreenOpened = false
        // With nothing left to turn on, DiPlay's own start has failed or is not possible: only the hotspot itself counts.
        hotspotStartedByDriver = hotspotOffer == null || hotspotOffer == CarHotspotHelp.Offer.ALREADY_ON
        hotspotWatchesLeft = HOTSPOT_WATCHES
        mainHandler.removeCallbacks(watchHotspot)
        watchHotspot.run()
    }

    private var hotspotWatchesLeft = 0
    private var hotspotStartedByDriver = false

    /** The hotspot takes seconds to come up, so the driver may be back before it is on. */
    private val watchHotspot = object : Runnable {
        override fun run() {
            if (hotspotActions?.visibility != View.VISIBLE) return
            showHotspotActions(true)
            val host = this@CarPlayHostActivity
            val ready = if (hotspotStartedByDriver) CarHotspotStatus.isEnabled(host) != false else CarHotspotHelp.ready(host)
            if (ready) retryStartupNow()
            else if (--hotspotWatchesLeft > 0) mainHandler.postDelayed(this, HOTSPOT_WATCH_MILLIS)
        }
    }

    /** [englishMessage] is [message] in English, which [friendlyStage] reads for its keywords. */
    private fun setConnectionStage(message: String, englishMessage: String = message) {
        latestStage = message
        stageStatusView?.text = friendlyStage(message, englishMessage)
        updateDebugOverlays()
    }

    private fun updateDebugOverlays() {
        statusScrollView?.visibility = View.GONE
        // A session's end clears the streams and sets its own stage line before the next check clears the flag.
        val noPicture = noPictureShown && SCREEN_TYPE_MAIN in activeScreenStreamTypes
        if (noPicture) stageStatusView?.text = getString(R.string.iphone_sent_no_picture)
        connectionPanel?.visibility = if (activeScreenStreamTypes.isEmpty() || noPicture) View.VISIBLE else View.GONE
    }

    // The keywords are English; matching the English text keeps the result the same in every UI language.
    private fun friendlyStage(message: String, englishMessage: String = message): String = when {
        message == getString(R.string.vpn_authorization_unavailable) ||
            LocalAdb.Access.entries.any { message == getString(VpnPreConsent.stage(it)) } -> message
        // It says where to look itself; its word "permissions" would turn it into the generic permission line.
        message == getString(R.string.could_not_start_carplay_return_to_diplay_and_check_app_per) -> message
        // Missing hotspot details say what to fill in; "Getting CarPlay ready…" in their place would hide it.
        message == getString(R.string.save_the_name_and_password_from_the_car_s_hotspot_settings) ||
            message == getString(R.string.save_your_hotspot_details_in_connection_setup_first) -> message
        message == getString(R.string.waiting_for_mfi_coprocessor) ||
            message == getString(R.string.requesting_mfi_usb_permission) -> message
        // A startup failure that names its cause, and a line saying the retries stopped, are shown as they are.
        // "Getting CarPlay ready…" or "Retrying…" in their place said DiPlay was still connecting (#809).
        message == getString(R.string.hotspot_network_not_ready) || message == getString(R.string.first_tcp_timeout) ||
            message == getString(R.string.wifi_direct_refused_beside_hotspot) ||
            message.endsWith(getString(R.string.wireless_startup_retries_exhausted)) ||
            message.endsWith(getString(R.string.wireless_startup_retrying_slowly)) -> message
        ConnectionFailureCause.entries.any { message == getString(ConnectionFailureGuidance.stage(it)) } -> message
        message == getString(R.string.car_sees_no_usb_device) || message == getString(R.string.car_sees_usb_device_not_iphone) -> message
        message == getString(R.string.status_waiting_reenumeration) -> getString(R.string.getting_carplay_ready)
        englishMessage.contains("CarPlay configuration request", true) -> getString(R.string.iphone_usb_mode_rejected)
        englishMessage.contains("Turn on Wi-Fi", true) -> getString(R.string.turn_on_wi_fi_in_the_head_unit_s_settings_to_connect)
        englishMessage.contains(BluetoothRadioCheck.RADIO_OFF_MARK, true) -> getString(R.string.turn_on_bluetooth_in_the_head_unit_s_settings_to_connect)
        englishMessage.contains("Allow precise Location", true) -> getString(R.string.allow_precise_location_for_diplay_in_the_head_unit_s_app_p)
        englishMessage.contains("Allow Nearby devices", true) -> getString(R.string.allow_nearby_devices_for_diplay_in_the_head_unit_s_app_per)
        englishMessage.contains("createGroup failed", true) -> getString(R.string.the_head_unit_couldn_t_start_carplay_wi_fi_check_wi_fi_and)
        englishMessage.contains("needs a reset", true) -> getString(R.string.a_previous_wi_fi_direct_connection_is_still_running_reset)
        englishMessage.contains(BluetoothLinkCheck.UNREAL_MARK, true) -> getString(R.string.bluetooth_connections_not_real)
        englishMessage.contains(BluetoothLinkCheck.NO_SOCKETS_MARK, true) -> getString(R.string.bluetooth_cannot_open_connections)
        englishMessage.contains("socket", true) || englishMessage.contains("RFCOMM", true) -> getString(R.string.your_iphone_isn_t_available_unlock_it_and_check_bluetooth)
        englishMessage.contains("unsupported", true) || englishMessage.contains("not supported", true) -> getString(R.string.this_head_unit_may_not_support_wireless_carplay_try_a_usb)
        englishMessage.contains("denied", true) || englishMessage.contains("permission", true) -> getString(R.string.allow_the_connection_permission_to_continue)
        englishMessage.contains("Failed", true) || englishMessage.contains("error", true) -> getString(R.string.connection_interrupted_retrying)
        englishMessage.contains("Waiting for iPhone", true) || englishMessage.contains("Discovering iPhone", true) -> getString(R.string.connect_your_iphone_with_a_usb_cable)
        englishMessage.contains("paired", true) -> getString(R.string.looking_for_your_paired_iphone)
        englishMessage.contains("Bluetooth", true) -> getString(R.string.connecting_to_your_iphone)
        englishMessage.contains("reconnect", true) || englishMessage.contains("ended", true) -> getString(R.string.reconnecting_to_your_iphone)
        englishMessage.contains("active", true) || englishMessage.contains("running", true) -> getString(R.string.opening_carplay)
        else -> getString(R.string.getting_carplay_ready)
    }

    private fun appendLog(message: String) = appendFileLog(message)

    private fun appendFileLog(message: String) {
        sessionLog?.append(formattedLogLine(message, System.currentTimeMillis()))
    }

    private fun formattedLogLine(message: String, nowMillis: Long): String =
        "${SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date(nowMillis))}  $message"

    private fun initializeSessionLog() {
        val logFile = File(File(filesDir, "logs"), "diplay.log")
        val activeLog = SessionLogFile(logFile)
        // Lines from outside this window (DiPlay starting the hotspot as it opens) wait while the file rotates;
        // the ones already on their way to the file land first, so the rotation keeps them in previous.log.
        val early = java.util.concurrent.ConcurrentLinkedQueue<String>()
        SessionLogLines.sink = { line -> early.add(line) }
        SessionLogLines.awaitIdle()
        runCatching {
            activeLog.reset(
                "DiPlay log started " +
                    "${SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())} " +
                    "${AppBuild.describe(this)} pid=${Process.myPid()} path=${logFile.absolutePath}",
            )
        }
        sessionLog = activeLog
        // Which experiments this window runs with; switches made while it is open follow in the same log.
        runCatching { activeLog.append(formattedLogLine(ExperimentLog.activeLine(this, CarMake.current(this)),
            System.currentTimeMillis())) }
        val sink: (String) -> Unit = { line -> appendFileLog(line) }
        sessionLinesSink = sink
        SessionLogLines.sink = sink
        while (true) appendFileLog(early.poll() ?: break)
        // The detailed log only: the experiments that are on since when, and the settings this window starts with.
        experimentSessionOwner = runCatching { ExperimentLog.sessionStarted(this, CarMake.current(this)) }.getOrNull()
    }

    private fun refreshLogView(nowMillis: Long) {
        val cutoff = nowMillis - LOG_RETENTION_MILLIS
        while (logLines.firstOrNull()?.timestampMillis?.let { it <= cutoff } == true) {
            logLines.removeFirst()
        }
        statusView?.text = logLines.joinToString("\n") { it.text }
        scrollLogsToBottom()

        mainHandler.removeCallbacks(expireOldLogLines)
        logLines.firstOrNull()?.let { oldest ->
            val delay = (oldest.timestampMillis + LOG_RETENTION_MILLIS - nowMillis + 1L)
                .coerceAtLeast(1L)
            mainHandler.postDelayed(expireOldLogLines, delay)
        }
    }

    private fun scrollLogsToBottom() {
        statusScrollView?.post {
            statusScrollView?.fullScroll(View.FOCUS_DOWN)
        }
    }

    override val hiddenSystemBars: Int
        get() = if (isMultiWindowActive() || temporarySystemBarsVisible) 0 else
            (if (hideTopBar) WindowInsetsCompat.Type.statusBars() else 0) or
                (if (hideBottomBar) WindowInsetsCompat.Type.navigationBars() else 0)

    override fun applyFullscreenMode() {
        val multiWindow = isMultiWindowActive()
        val hideTop = hideTopBar && !multiWindow
        val hideBottom = hideBottomBar && !multiWindow
        WindowCompat.setDecorFitsSystemWindows(window, !(hideTop && hideBottom))
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        val hidden = hiddenSystemBars
        if (hidden and WindowInsetsCompat.Type.statusBars() != 0) {
            controller.hide(WindowInsetsCompat.Type.statusBars())
        } else {
            controller.show(WindowInsetsCompat.Type.statusBars())
        }
        if (hidden and WindowInsetsCompat.Type.navigationBars() != 0) {
            controller.hide(WindowInsetsCompat.Type.navigationBars())
        } else {
            controller.show(WindowInsetsCompat.Type.navigationBars())
        }
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    /** Temporary reveal without persisting bar visibility or changing AirPlay's negotiated size. */
    private fun showTemporarySystemBars(): Boolean {
        if (!temporarySystemBarsEnabled || gestureFingerCount == 0 ||
            isMultiWindowActive() || (!hideTopBar && !hideBottomBar)) {
            return false
        }
        mainHandler.removeCallbacks(hideTemporarySystemBars)
        temporarySystemBarsVisible = true
        applyFullscreenMode()
        mainHandler.postDelayed(hideTemporarySystemBars, 5_000L)
        return true
    }

    private fun cancelTemporarySystemBars() {
        mainHandler.removeCallbacks(hideTemporarySystemBars)
        if (temporarySystemBarsVisible) {
            temporarySystemBarsVisible = false
            applyFullscreenMode()
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    private fun CarPlayStatus.describe(res: Resources = resources): String = when (this) {
        CarPlayStatus.DiscoveringMfi -> res.getString(R.string.preparing_mfi_authentication)
        CarPlayStatus.WaitingForMfi -> res.getString(R.string.waiting_for_mfi_coprocessor)
        CarPlayStatus.RequestingMfiPermission -> res.getString(R.string.requesting_mfi_usb_permission)
        CarPlayStatus.MfiReady -> res.getString(R.string.mfi_authentication_ready)
        CarPlayStatus.StartingHotspot -> res.getString(if (wirelessHotspotMode == WirelessHotspotMode.EXISTING_WIFI)
            R.string.existing_wifi_attaching else R.string.starting_wireless_hotspot)
        is CarPlayStatus.HotspotReady ->
            if (wirelessHotspotMode == WirelessHotspotMode.EXISTING_WIFI) {
                res.getString(R.string.existing_wifi_ready, ssid, band, channel, address)
            } else res.getString(R.string.status_hotspot_ready, backend, ssid, band, if (channel == 0) res.getString(R.string.auto_value) else channel.toString())
        CarPlayStatus.WaitingForPairedIphone -> res.getString(R.string.waiting_for_paired_iphone)
        CarPlayStatus.ConnectingBluetooth -> res.getString(R.string.connecting_bluetooth)
        CarPlayStatus.RunningWireless -> res.getString(R.string.wireless_carplay_control_running)
        CarPlayStatus.WirelessActive, CarPlayStatus.WirelessActiveFallback -> res.getString(R.string.wireless_carplay_active)
        CarPlayStatus.DiscoveringIphone -> res.getString(R.string.discovering_iphone)
        CarPlayStatus.WaitingForIphone -> res.getString(R.string.waiting_for_iphone_over_usb)
        is CarPlayStatus.IphoneNotListed ->
            res.getString(if (nonHubDeviceListed) R.string.car_sees_usb_device_not_iphone else R.string.car_sees_no_usb_device)
        CarPlayStatus.RequestingIphonePermission -> res.getString(R.string.requesting_iphone_usb_permission)
        CarPlayStatus.WaitingForReenumeration -> res.getString(R.string.status_waiting_reenumeration)
        CarPlayStatus.SelectingConfiguration -> res.getString(R.string.selecting_carplay_configuration)
        CarPlayStatus.OpeningDataPaths -> res.getString(R.string.opening_usb_data_paths)
        CarPlayStatus.Pairing -> res.getString(R.string.pairing_with_iphone)
        CarPlayStatus.ConnectingControl -> res.getString(R.string.connecting_iap2_control)
        CarPlayStatus.AttachingNetwork ->
            if (wirelessEnabled) res.getString(R.string.starting_airplay_service) else res.getString(R.string.status_attaching_ncm)
        CarPlayStatus.RunningControl -> res.getString(R.string.carplay_control_running)
        CarPlayStatus.ControlEnded -> res.getString(R.string.carplay_control_window_ended)
        is CarPlayStatus.Failed -> when (startupFailure) {
            WirelessStartupFailure.HOTSPOT_NOT_READY -> res.getString(R.string.hotspot_network_not_ready)
            WirelessStartupFailure.FIRST_TCP_TIMEOUT -> res.getString(R.string.first_tcp_timeout)
            WirelessStartupFailure.WIFI_DIRECT_BESIDE_HOTSPOT -> res.getString(R.string.wifi_direct_refused_beside_hotspot)
            else -> res.getString(R.string.status_failed, message)
        }
    }

    private companion object {
        /** CarPlay's share past which letting go of the panel edge closes the panel: halfway from two thirds to all. */
        const val SIDE_PANEL_CLOSE_SHARE = 5f / 6f
        /** How long the last picture may stand in for the video after returning, and the wait to copy it. */
        const val PICTURE_HOLD_MAX_MILLIS = 30_000L
        const val PICTURE_COPY_WAIT_MILLIS = 150L
        /** How long the side panel tab's pill (and the panel's grip) shows when it appears or is tapped. */
        const val SIDE_PANEL_TAB_HINT_MILLIS = 10_000L
        const val TAG = "xcertplay-usb"
        const val SCREEN_TYPE_MAIN = 110
        const val SCREEN_TYPE_ALT = 111
        // On the teardown thread: bounded sequencing wait. Release notification retains ownership beyond
        // this budget when a codec is still busy.
        const val SINK_RELEASE_WAIT_MILLIS = 2_000L
        private const val CENTER_MAP_IDLE_MILLIS = 3_000L // a reconnect is quicker; a session end is not
        private const val CLUSTER_IDLE_RELEASE_MILLIS = 15_000L
        // The first frame normally comes within a second of the screen stream opening.
        private const val NO_PICTURE_MILLIS = 10_000L
        private const val NO_PICTURE_RECHECK_MILLIS = 250L
        const val LOG_RETENTION_MILLIS = 5 * 60_000L
        const val DISPLAY_CHANGE_DEBOUNCE_MILLIS = 500L
        const val CONFIGURATION_POLL_INTERVAL_MILLIS = 2_000L
        const val RECONNECT_DELAY_MILLIS = 2_000L
        const val IAP_TUNNEL_RECONNECT_DELAY_MILLIS = 15_000L
        const val CONTROLLER_CLOSE_TIMEOUT_MILLIS = 4_000L
        const val AUDIO_CAPTURE_MARKER = "audio-capture.enabled"
        const val AUDIO_CAPTURE_DIRECTORY = "audio-captures"
        const val PROTOCOL_TRACE_PREFIX = "TRACE "
        /** A Galaxy Note20 reported the third finger of a swipe 42 ms after the first. */
        const val SETTINGS_SWIPE_HOLD_MILLIS = 80L
        const val SWIPE_DISTANCE_DP = 72
        const val SWIPE_DIRECTION_RATIO = 1.15f
        const val SAFE_AREA_SETTLE_MILLIS = 800L
        const val SAFE_AREA_MAX_WAITS = 25
        const val SAFE_AREA_CARD_WIDTH_DP = 320
        const val HOTSPOT_ACTION_WIDTH_DP = 330
        const val HOTSPOT_WATCHES = 15
        const val HOTSPOT_WATCH_MILLIS = 1_000L
        val NO_VIDEO_BACKGROUND = Color.rgb(0x16, 0x16, 0x18)
    }

    private data class DisplaySize(val width: Int, val height: Int)

    /** Video decoders need even dimensions; an odd window side gives up its last pixel. */
    private fun evenDisplaySize(size: DisplaySize) =
        DisplaySize((size.width / 2 * 2).coerceAtLeast(2), (size.height / 2 * 2).coerceAtLeast(2))
    private data class LogEntry(val timestampMillis: Long, val text: String)
}

internal data class CarPlaySessionDisplay(
    val width: Int,
    val height: Int,
    val rotation: Int,
    val hideTopBar: Boolean,
    val hideBottomBar: Boolean,
    // Compare unscaled startup window dimensions, not the scaled video canvas.
    val windowWidth: Int,
    val windowHeight: Int,
    /** The view areas this session declared, or null for the whole screen as one area. */
    val viewAreas: CarPlayViewAreas? = null,
    /** Whether the status bar was on screen when the session started, or null when unknown. */
    val statusBarShown: Boolean? = null,
)

/**
 * The driver keeps the status bar, and another window (the head unit's reversing camera) hid it: the window
 * grew by the bar only for a while. A new session at that size stayed scaled down below the returning bar (#643).
 */
internal fun statusBarHiddenByAnotherWindow(display: CarPlaySessionDisplay, width: Int, height: Int,
    statusBarShown: Boolean?): Boolean =
    !display.hideTopBar && display.statusBarShown == true && statusBarShown == false &&
        width == display.windowWidth && height > display.windowHeight

/**
 * DiPlay hides the status bar, and another app in front shows it: DiPlay's window is shorter by the bar until it
 * comes back. A session started for that window was replaced as soon as DiPlay was on screen again.
 */
internal fun shrunkByAnotherAppsStatusBar(replaced: CarPlaySessionDisplay, width: Int, height: Int,
    statusBarHeight: Int): Boolean =
    replaced.hideTopBar && statusBarHeight > 0 && width == replaced.windowWidth &&
        height + statusBarHeight == replaced.windowHeight

/** Process-local hand-off for keeping the CarPlay session alive while no Activity is visible. */
internal object CarPlayBackgroundSession {
    @Volatile var active = false
    /** DiPlay's settings asked for the safe area editor, which opens over CarPlay at its window size. */
    @Volatile var safeAreaRequested = false
    private var stopAction: (((() -> Unit)) -> Unit)? = null
    private var stopping = false
    private var owner: Any? = null
    @Synchronized fun isOwner(candidate: Any): Boolean = owner === candidate
    @Synchronized fun hasSession(): Boolean = stopAction != null || stopping
    /**
     * Connections started in this process: by DiPlay's buttons, or by an iPhone plugged in, which opens the
     * host at once and stores its session only after the permissions. One counted while another connection
     * waits outranks the waiting one, even before [hasSession] sees it.
     */
    @Volatile var connectionStarts = 0
        private set
    @Synchronized fun connectionStarted() { connectionStarts++ }
    private val stopWaiters = mutableListOf<() -> Unit>()

    /** Forgets every session, a stop under way included, so that one test does not inherit another's. */
    @Synchronized internal fun resetForTest() {
        clear()
        stopping = false
        stopWaiters.clear()
    }

    /** Why the last stop was asked for, for the session log: what the driver did, or what DiPlay did by itself. */
    @Volatile var stopReason: String = "unspecified"
        private set

    fun stop(reason: String = "unspecified", completion: () -> Unit = {}) {
        val action: (((() -> Unit)) -> Unit)?
        synchronized(this) {
            if (stopping) { stopWaiters.add(completion); return }
            action = stopAction
            if (action != null) { stopping = true; stopReason = reason; stopWaiters.add(completion) }
        }
        if (action == null) { completion(); return }
        action.invoke {
            val callbacks = synchronized(this) {
                stopping = false
                stopWaiters.toList().also { stopWaiters.clear() }
            }
            callbacks.forEach { it() }
        }
    }

    /** How the session started, for Overview: over Wi-Fi or a cable, and the frame rate offered to the iPhone. */
    data class Kind(val wireless: Boolean, val fps: Int)

    /** Set with each new session, kept when another screen adopts it. */
    @Volatile var kind: Kind? = null
    /** When the iPhone's session last became active ([android.os.SystemClock.elapsedRealtime]); 0 while it is not. */
    @Volatile var activeSinceMillis = 0L

    data class Snapshot(
        val controller: CarPlayController,
        val sink: AndroidMediaSink,
        val width: Int,
        val height: Int,
        val display: CarPlaySessionDisplay,
    )

    private var controller: CarPlayController? = null
    private var sink: AndroidMediaSink? = null
    private var width = 0
    private var height = 0
    private var display: CarPlaySessionDisplay? = null

    @Synchronized
    fun snapshot(): Snapshot? {
        val currentController = controller ?: return null
        val currentSink = sink ?: return null
        val currentDisplay = display ?: return null
        return Snapshot(currentController, currentSink, width, height, currentDisplay)
    }

    @Synchronized
    fun store(controller: CarPlayController, sink: AndroidMediaSink, width: Int, height: Int,
        owner: Any, display: CarPlaySessionDisplay, stop: (() -> Unit) -> Unit) {
        this.stopAction = stop
        this.owner = owner
        this.controller = controller
        this.sink = sink
        this.width = width
        this.height = height
        this.display = display
    }

    @Synchronized
    fun clear(expected: CarPlayController? = null, keepOwner: Boolean = false) {
        if (expected != null && controller !== expected) return
        controller = null
        sink = null
        if (!keepOwner) { stopAction = null; owner = null }
        active = false
        width = 0
        height = 0
        display = null
        kind = null
        activeSinceMillis = 0L
    }
}
