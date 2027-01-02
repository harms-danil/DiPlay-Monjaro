package com.shilapi.xcertplay

import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Handler
import com.shilapi.xcertplay.airplay.AirPlayConfig
import com.shilapi.xcertplay.airplay.AirPlayDisplayConfig
import com.shilapi.xcertplay.airplay.AirPlayIdentity
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowMediaCodecList
import org.robolectric.shadows.MediaCodecInfoBuilder
import org.robolectric.util.ReflectionHelpers
import java.util.concurrent.ExecutorService

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
@LooperMode(LooperMode.Mode.PAUSED)
class CarPlayHostResolutionTest {
    private lateinit var activity: CarPlayHostActivity

    @Before fun setUp() {
        activity = Robolectric.buildActivity(CarPlayHostActivity::class.java).get()
        set("airPlayIdentity", AirPlayIdentity.generate())
        set("hevcEnabled", false)
        ShadowMediaCodecList.reset()
    }

    @After fun tearDown() {
        (get("mainHandler") as Handler).removeCallbacksAndMessages(null)
        (get("teardownExecutor") as ExecutorService).shutdownNow()
        (get("airPlayCommandExecutor") as ExecutorService).shutdownNow()
        ShadowMediaCodecList.reset()
    }

    @Test fun unsupportedEnlargedResolutionFallsBackBeforeAdvertisingItToThePhone() {
        decoder(maxWidth = 1920, maxHeight = 1080)
        val display = config(160).main
        assertEquals(1920, display.widthPixels)
        assertEquals(990, display.heightPixels)
        assertEquals(100, get("displayScalePercent"))
        assertEquals(100, AirPlayPersistence.loadDisplayScalePercent(activity))
    }

    @Test fun supportedEnlargedResolutionKeepsItsPrecisePercentAndPhysicalSize() {
        decoder(maxWidth = 3840, maxHeight = 2160)
        val native = config(100).main
        val display = config(160).main
        assertEquals(DisplayDiagnosticSnapshot.report(activity), 3072, display.widthPixels)
        assertEquals(1584, display.heightPixels)
        assertEquals(native.widthPhysicalMm, display.widthPhysicalMm)
        assertEquals(native.heightPhysicalMm, display.heightPhysicalMm)
        assertEquals(160, AirPlayPersistence.loadDisplayScalePercent(activity))
    }

    @Test fun decoderFrameRateAlsoGatesTheEnlargedStream() {
        decoder(maxWidth = 3840, maxHeight = 2160, maxFps = 30.0)
        assertEquals(1920, config(160).main.widthPixels)
    }

    @Test fun decoderAlignmentAlsoGatesTheEnlargedStream() {
        decoder(maxWidth = 3840, maxHeight = 2160, alignment = 16)
        val display = config(160, height = 978).main
        assertEquals(1920, display.widthPixels)
        assertEquals(978, display.heightPixels)
    }

    @Test fun failedSmallerUiCanvasCanKeepASupportedSupersampledResolution() {
        decoder(maxWidth = 3120, maxHeight = 1700)
        val display = config(150, uiPercent = 75).main
        assertEquals(DisplayDiagnosticSnapshot.report(activity), 2880, display.widthPixels)
        assertEquals(1486, display.heightPixels)
        assertEquals(100, get("uiScalePercent"))
        assertEquals(150, AirPlayPersistence.loadDisplayScalePercent(activity))
    }

    @Test fun capabilityCheckUsesTheActualCanvasIncludingLargerUiControls() {
        decoder(maxWidth = 2200, maxHeight = 1200)
        val display = config(130, uiPercent = 115).main
        assertEquals(DisplayDiagnosticSnapshot.report(activity), 2170, display.widthPixels)
        assertEquals(1120, display.heightPixels)
        assertEquals(130, get("displayScalePercent"))
        assertEquals(115, get("uiScalePercent"))
    }

    @Test fun supersamplingCannotBypassTheExistingFourKEnlargementLimit() {
        decoder(maxWidth = 8192, maxHeight = 8192)
        val display = config(160, width = 3840, height = 2160).main
        assertEquals(3840, display.widthPixels)
        assertEquals(2160, display.heightPixels)
        assertEquals(100, get("displayScalePercent"))
    }

    @Test fun normalResolutionKeepsTheExistingStartupPathWithoutDecoderMetadata() {
        val display = config(100).main
        assertEquals(1920, display.widthPixels)
        assertEquals(990, display.heightPixels)
        assertEquals(100, get("displayScalePercent"))
    }

    @Test fun supersamplingDoesNotSilentlyFallBackToASoftwareDecoder() {
        decoder(maxWidth = 3840, maxHeight = 2160, hardware = false)
        val display = config(160).main
        assertEquals(1920, display.widthPixels)
        assertEquals(100, AirPlayPersistence.loadDisplayScalePercent(activity))
        assertTrue(DisplayDiagnosticSnapshot.report(activity).contains("software_decoder"))
    }

    // The dashboard map is asked for in the shape of its window, and the picture's crop goes by what was asked for.
    @Test fun theDashboardMapIsAskedForInTheShapeOfItsWindow() {
        val aspect = MapMirrors.streamAspect
        ReflectionHelpers.setStaticField(GeelyClusterMap::class.java, "available", true)
        try {
            AirPlayPersistence.saveClusterMapEnabled(activity, true)
            AirPlayPersistence.saveClusterMarkerXPercent(activity, 50)
            AirPlayPersistence.saveClusterMarkerYPercent(activity, 50)
            GeelyClusterMap.saveHudMode(activity, false)
            fun asked() = ReflectionHelpers.callInstanceMethod<AirPlayDisplayConfig>(activity, "clusterDisplayConfig")
            fun sides(asked: AirPlayDisplayConfig) = asked.safeArea!!.let { it.left * 100 / asked.widthPixels to it.right * 100 / asked.widthPixels }
            val whole = asked()
            assertEquals(1920 to 720, whole.widthPixels to whole.heightPixels)
            assertEquals(7 to 7, sides(whole))
            assertEquals(GeelyClusterMap.ClusterStream(1920, 720, dials = false), GeelyClusterMap.clusterStream)

            GeelyClusterMap.saveDialsOn(activity, true)
            val plain = asked()
            assertEquals("no decoder for more than the window", 848 to 464, plain.widthPixels to plain.heightPixels)
            // Android reads the list of decoders once.
            ShadowMediaCodecList.reset()
            decoder(maxWidth = 3840, maxHeight = 2160)
            val between = asked()
            assertEquals("a quarter more map than the window's own size", 1064 to 584, between.widthPixels to between.heightPixels)
            assertEquals("the car's signs are off the dials", 20 to 20, sides(between))
            assertEquals(GeelyClusterMap.ClusterStream(848, 464, dials = true), GeelyClusterMap.clusterStream)
            assertNull(GeelyClusterMap.hudStreamWindow)
            assertEquals(1064.0 / 584, MapMirrors.streamAspect, 0.0001)
            AirPlayPersistence.saveClusterMarkerXPercent(activity, 40)
            AirPlayPersistence.saveClusterMarkerYPercent(activity, 60)
            asked()
            assertEquals(40 to 60, GeelyClusterMap.streamMarker)

            // The HUD's: always the full map's, whatever part of it a darkened look shows.
            GeelyClusterMap.saveHudMode(activity, true)
            GeelyClusterMap.saveHudLook(activity, HudLook.ROUTE)
            GeelyClusterMap.saveHudRect(activity, HudRect(300, 762, 112, 112))
            val glass = asked()
            assertEquals(2.0, glass.widthPixels.toDouble() / glass.heightPixels, 0.0001)
            assertEquals(192 to 96, GeelyClusterMap.hudStreamWindow)
            assertNull(GeelyClusterMap.clusterStream)
            assertEquals(36 to 50, GeelyClusterMap.streamMarker)
        } finally {
            ReflectionHelpers.setStaticField(GeelyClusterMap::class.java, "available", null)
            GeelyClusterMap.hudStreamWindow = null
            GeelyClusterMap.clusterStream = null
            GeelyClusterMap.streamMarker = 50 to 50
            MapMirrors.streamAspect = aspect
        }
    }

    private fun config(percent: Int, uiPercent: Int = 100, width: Int = 1920, height: Int = 990): AirPlayConfig {
        set("displayScalePercent", percent)
        set("uiScalePercent", uiPercent)
        AirPlayPersistence.saveDisplayScalePercent(activity, percent)
        AirPlayPersistence.saveUiScalePercent(activity, uiPercent)
        val sizeClass = Class.forName("com.shilapi.xcertplay.CarPlayHostActivity\$DisplaySize")
        val size = sizeClass.getDeclaredConstructor(Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            .apply { isAccessible = true }.newInstance(width, height)
        return activity.javaClass.getDeclaredMethod("createAirPlayConfig", sizeClass)
            .apply { isAccessible = true }.invoke(activity, size) as AirPlayConfig
    }

    private fun decoder(maxWidth: Int, maxHeight: Int, maxFps: Double = 120.0, alignment: Int = 2, hardware: Boolean = true) {
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, maxWidth, maxHeight).apply {
            setString("alignment", "${alignment}x$alignment")
            setString("frame-rate-range", "1-${maxFps.toInt()}")
        }
        val level = MediaCodecInfo.CodecProfileLevel().apply {
            profile = MediaCodecInfo.CodecProfileLevel.AVCProfileHigh
            this.level = MediaCodecInfo.CodecProfileLevel.AVCLevel52
        }
        val capabilities = MediaCodecInfoBuilder.CodecCapabilitiesBuilder.newBuilder()
            .setMediaFormat(format)
            .setColorFormats(intArrayOf(MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface))
            .setProfileLevels(arrayOf(level)).build()
        val codec = MediaCodecInfoBuilder.newBuilder().setName("c2.test.hardware")
            .setIsHardwareAccelerated(hardware).setIsSoftwareOnly(!hardware).setCapabilities(capabilities).build()
        ShadowMediaCodecList.addCodec(codec)
    }

    private fun get(name: String): Any? = activity.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.get(activity)
    private fun set(name: String, value: Any?) {
        activity.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(activity, value)
    }
}
