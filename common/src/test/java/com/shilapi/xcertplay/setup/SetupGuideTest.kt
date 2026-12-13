package com.shilapi.xcertplay.setup

import com.shilapi.xcertplay.setup.SetupGuide.Feature
import com.shilapi.xcertplay.setup.SetupGuide.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SetupGuideTest {
    @Test fun anotherCarIsOfferedTheGenericFeaturesWithoutAdb() {
        val features = SetupGuide.features()
        assertEquals(listOf(Feature.AUTO_CONNECT, Feature.LOCATION, Feature.CLUSTER_MAP), features.map { it.feature })
        assertTrue(features.none { it.needsAdb })
        // A plain setting since 1.4.0: no "Experimental" badge.
        assertEquals(null, features.single { it.feature == Feature.CLUSTER_MAP }.status)
    }

    @Test fun guideOpensByItselfOnlyOnAFreshSetup() {
        assertTrue(SetupGuide.shouldOpenOnLaunch(seen = false, phoneChosen = false))
        assertFalse(SetupGuide.shouldOpenOnLaunch(seen = false, phoneChosen = true))
        assertFalse(SetupGuide.shouldOpenOnLaunch(seen = true, phoneChosen = false))
    }

    private fun geely(
        buildIds: List<String> = emptyList(),
        geelyBuild: Boolean = false,
        ecarxCarSdk: Boolean = false,
        ecarxDimSdk: Boolean = false,
        preview: Boolean = false,
    ) = GeelyEcarxHeadUnit.detect(buildIds, geelyBuild, ecarxCarSdk, ecarxDimSdk, preview)

    @Test fun monjaroKx11IsGeelyByItsBuildNameOrEcarxSdk() {
        // The KX11 reports QUALCOMM KX11 / kx11_high: no "geely" in any build field.
        assertTrue(geely(buildIds = listOf("kx11_high", "kx11_high", "KX11", "msmnile")))
        assertTrue(geely(buildIds = listOf("msmnile"), ecarxCarSdk = true))
        assertTrue(geely(ecarxDimSdk = true))
        assertTrue(geely(geelyBuild = true))
    }

    @Test fun aGenericHeadUnitIsNotGeely() {
        assertFalse(geely(buildIds = listOf("sdk_phone_arm64", "generic_arm64", "msmnile")))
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
        assertEquals(null, withMap.single { it.feature == Feature.GEELY_HUD_MAP }.status)
        assertEquals(null, withMap.single { it.feature == Feature.CLUSTER_MAP }.status)
        assertEquals(Status.TESTED, withMap.single { it.feature == Feature.LOCATION }.status)
    }
}
