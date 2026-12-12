package com.shilapi.xcertplay.setup

import com.shilapi.xcertplay.ExperimentKeys
import com.shilapi.xcertplay.SettingsInformationArchitecture
import com.shilapi.xcertplay.SettingsSection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CarMakeTest {
    @Test fun geelyWinsOverBydSignsBecauseItsCheckAlreadyRefusesBydFirmware() {
        assertEquals(CarMake.GEELY, CarMake.detect(geely = true, byd = true))
        assertEquals(CarMake.BYD, CarMake.detect(geely = false, byd = true))
        assertEquals(CarMake.OTHER, CarMake.detect(geely = false, byd = false))
    }

    @Test fun aSavedChoiceRoundTripsAndAnUnknownKeyIsNoChoice() {
        CarMake.entries.forEach { assertEquals(it, CarMake.fromKey(it.key)) }
        assertNull(CarMake.fromKey("tesla"))
        assertNull(CarMake.fromKey(null))
    }

    @Test fun theCarButtonNamesTheCarAndKeepsBydForOtherCars() {
        assertEquals("Geely", CarMake.GEELY.carButtonLabel)
        assertEquals("BYD", CarMake.BYD.carButtonLabel)
        assertEquals("BYD", CarMake.OTHER.carButtonLabel)
    }

    @Test fun geelyHidesBydOnlyCardsAndAnotherCarKeepsEveryCard() {
        val geely = SettingsInformationArchitecture.hiddenFor(CarMake.GEELY)
        assertTrue(ExperimentKeys.AMBIENT_LIGHTING in SettingsInformationArchitecture.hiddenExperiments(CarMake.GEELY))
        assertTrue(SettingsSection.BYD_NAVIGATION in geely)
        assertTrue(SettingsSection.HEAD_UNIT_ADB !in geely)
        assertTrue(SettingsSection.CAR_MAKE !in geely)
        assertTrue(SettingsInformationArchitecture.hiddenFor(CarMake.OTHER).isEmpty())
        assertTrue(SettingsInformationArchitecture.hiddenExperiments(CarMake.OTHER).isEmpty())
        CarMake.entries.forEach { assertTrue(SettingsSection.CAR_MAKE !in SettingsInformationArchitecture.hiddenFor(it)) }
    }
}
