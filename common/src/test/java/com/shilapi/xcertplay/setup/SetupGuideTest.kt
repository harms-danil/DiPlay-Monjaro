package com.shilapi.xcertplay.setup

import com.shilapi.xcertplay.setup.DiLinkGeneration.Source
import com.shilapi.xcertplay.setup.SetupGuide.Feature
import com.shilapi.xcertplay.setup.SetupGuide.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SetupGuideTest {
    @Test fun gccHanDiLink3IsDetectedFromItsProduct() {
        val detection = DiLinkGeneration.detect("DiLink3.0",
            "BYD-AUTO/DiLink3.0/DiLink3.0:10/QKQ1.210910.001/eng.build.20260204.025317:user/release-keys", null, 29)
        assertEquals(DiLinkGeneration.DILINK_3, detection.generation)
        assertEquals(Source.SYSTEM_VERSION, detection.source)
        assertEquals("DiLink3.0", detection.evidence)
    }

    @Test fun diLink4And5AreDetectedFromTheFingerprint() {
        assertEquals(DiLinkGeneration.DILINK_4,
            DiLinkGeneration.detect("msmnile", "BYD-AUTO/DiLink4.0/DiLink4.0:11/x:user/release-keys", null, 30).generation)
        assertEquals(DiLinkGeneration.DILINK_5,
            DiLinkGeneration.detect(null, "BYD-AUTO/DiLink5.0/DiLink5.0:12/x:user/release-keys", null, 31).generation)
    }

    @Test fun genericIviBuildOnAndroid13IsOnlyALikelyDiLink5() {
        val detection = DiLinkGeneration.detect("IVI", "BYD-AUTO/IVI/IVI:13/TP1A.220624.014/x:user/release-keys", null, 33)
        assertEquals(DiLinkGeneration.DILINK_5, detection.generation)
        assertEquals(Source.LIKELY, detection.source)
    }

    @Test fun controllerVersionIsDetectedBeforeTheGenericIviFallback() {
        val expected = mapOf(
            DiLinkGeneration.DILINK_3 to listOf(13, 15, 18),
            DiLinkGeneration.DILINK_4 to listOf(16, 17, 21),
            DiLinkGeneration.DILINK_5 to listOf(23, 34, 57, 59),
        )
        expected.forEach { (generation, controllers) ->
            controllers.forEach { controller ->
                val version = "$controller.1.22.2304120.1"
                val detection = DiLinkGeneration.detect("IVI",
                    "BYD-AUTO/IVI/IVI:13/TP1A.220624.014/x:user/release-keys", null, 33, version)
                assertEquals(generation, detection.generation)
                assertEquals(Source.SYSTEM_VERSION, detection.source)
                assertEquals(version, detection.evidence)
            }
        }
    }

    @Test fun unknownControllerVersionKeepsTheExistingFallbacks() {
        val fingerprint = "BYD-AUTO/IVI/IVI:13/TP1A.220624.014/x:user/release-keys"
        for (version in listOf("", "unknown", "99.1.22.2304120.1")) {
            val detection = DiLinkGeneration.detect("IVI", fingerprint, null, 33, version)
            assertEquals(DiLinkGeneration.DILINK_5, detection.generation)
            assertEquals(Source.LIKELY, detection.source)
        }
    }

    @Test fun otherHeadUnitsAreUnknown() {
        val detection = DiLinkGeneration.detect("sdk_car_x86", "google/sdk_car_x86/generic:10/x:user/release-keys", "", 29)
        assertEquals(DiLinkGeneration.UNKNOWN, detection.generation)
        assertEquals(Source.NONE, detection.source)
        assertNull(DiLinkGeneration.detect(null, null, null, 28).evidence)
    }

    @Test fun generationsChooseTheirNavigationAudioDefaults() {
        assertEquals(14, SetupGuide.navigationAudioChannelDefault(DiLinkGeneration.DILINK_3))
        assertEquals(14, SetupGuide.navigationAudioChannelDefault(DiLinkGeneration.DILINK_4))
        assertEquals(15, SetupGuide.navigationAudioChannelDefault(DiLinkGeneration.DILINK_5))
        assertEquals(0, SetupGuide.navigationAudioChannelDefault(DiLinkGeneration.UNKNOWN))
    }

    @Test fun diLink4ClusterRouteIsOnlyOfferedOnDiLink4() {
        fun offered(generation: DiLinkGeneration) =
            SetupGuide.features(generation).any { it.feature == Feature.DILINK4_ADB_CLUSTER }
        assertTrue(offered(DiLinkGeneration.DILINK_4))
        assertFalse(offered(DiLinkGeneration.DILINK_3))
        assertFalse(offered(DiLinkGeneration.DILINK_5))
        assertFalse(offered(DiLinkGeneration.UNKNOWN))
    }

    @Test fun diLink3CallFeaturesAreExperimentalAndNeedAdb() {
        val features = SetupGuide.features(DiLinkGeneration.DILINK_3).associateBy { it.feature }
        assertEquals(Status.TESTED, features.getValue(Feature.CLUSTER_MAP).status)
        listOf(Feature.CALL_KEYS, Feature.CALLS_ON_DASHBOARD).forEach {
            assertEquals(Status.EXPERIMENTAL, features.getValue(it).status)
            assertTrue(features.getValue(it).needsAdb)
        }
        assertFalse(SetupGuide.features(DiLinkGeneration.DILINK_5).any { it.feature == Feature.CALL_KEYS })
    }

    @Test fun onlyDiLink3WithTheDiLink4RouteIsAConflict() {
        assertTrue(SetupGuide.hasConflictingClusterRoute(DiLinkGeneration.DILINK_3, true))
        assertFalse(SetupGuide.hasConflictingClusterRoute(DiLinkGeneration.DILINK_3, false))
        assertFalse(SetupGuide.hasConflictingClusterRoute(DiLinkGeneration.DILINK_4, true))
    }

    @Test fun guideOpensByItselfOnlyOnAFreshSetup() {
        assertTrue(SetupGuide.shouldOpenOnLaunch(seen = false, phoneChosen = false))
        assertFalse(SetupGuide.shouldOpenOnLaunch(seen = false, phoneChosen = true))
        assertFalse(SetupGuide.shouldOpenOnLaunch(seen = true, phoneChosen = false))
    }

    private fun geely(
        bydFirmware: Boolean = false,
        buildIds: List<String> = emptyList(),
        geelyBuild: Boolean = false,
        ecarxCarSdk: Boolean = false,
        ecarxDimSdk: Boolean = false,
        preview: Boolean = false,
    ) = GeelyEcarxHeadUnit.detect(bydFirmware, buildIds, geelyBuild, ecarxCarSdk, ecarxDimSdk, preview)

    @Test fun monjaroKx11IsGeelyByItsBuildNameOrEcarxSdk() {
        // The KX11 reports QUALCOMM KX11 / kx11_high: no "geely" in any build field.
        assertTrue(geely(buildIds = listOf("kx11_high", "kx11_high", "KX11", "msmnile")))
        assertTrue(geely(buildIds = listOf("msmnile"), ecarxCarSdk = true))
        assertTrue(geely(ecarxDimSdk = true))
        assertTrue(geely(geelyBuild = true))
    }

    @Test fun aGenericOrBydHeadUnitIsNotGeely() {
        assertFalse(geely(buildIds = listOf("sdk_phone_arm64", "generic_arm64", "msmnile")))
        assertFalse(geely(bydFirmware = true, buildIds = listOf("msmnile"), ecarxCarSdk = true))
    }

    @Test fun thePreviewPropertyShowsTheGeelyGuideAnywhere() {
        assertTrue(geely(preview = true, buildIds = listOf("sdk_phone_arm64")))
    }

    @Test fun geelyIsOfferedNoBydFeatureAndItsMapsOnlyWhereTheyOpen() {
        val withoutMap = SetupGuide.geelyFeatures(clusterMapAvailable = false).map { it.feature }
        assertEquals(listOf(Feature.AUTO_CONNECT, Feature.LOCATION), withoutMap)
        val withMap = SetupGuide.geelyFeatures(clusterMapAvailable = true)
        assertEquals(listOf(Feature.AUTO_CONNECT, Feature.LOCATION, Feature.CLUSTER_MAP, Feature.GEELY_HUD_MAP),
            withMap.map { it.feature })
        assertTrue(withMap.none { it.needsAdb })
        assertEquals(Status.EXPERIMENTAL, withMap.single { it.feature == Feature.GEELY_HUD_MAP }.status)
    }

    @Test fun geelyGetsNoBydNavigationStream() {
        // The guide plans Geely as UNKNOWN, which keeps Android's usage routing.
        assertEquals(0, SetupGuide.navigationAudioChannelDefault(DiLinkGeneration.UNKNOWN))
    }
}
