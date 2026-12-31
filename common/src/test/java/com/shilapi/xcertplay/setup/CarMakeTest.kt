package com.shilapi.xcertplay.setup

import com.shilapi.xcertplay.SettingsInformationArchitecture
import com.shilapi.xcertplay.SettingsSection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CarMakeTest {
    @Test fun aGeelyHeadUnitIsGeelyAndAnythingElseIsAnotherCar() {
        assertEquals(CarMake.GEELY, CarMake.detect(geely = true))
        assertEquals(CarMake.OTHER, CarMake.detect(geely = false))
    }

    @Test fun theCarButtonNamesTheCar() {
        assertEquals("Geely", CarMake.GEELY.carButtonLabel)
        assertEquals("Car", CarMake.OTHER.carButtonLabel)
    }

    @Test fun geelyHidesBydOnlyCardsAndAnotherCarKeepsEveryCard() {
        val geely = SettingsInformationArchitecture.hiddenFor(CarMake.GEELY)
        assertTrue(SettingsInformationArchitecture.hiddenExperiments(CarMake.GEELY).isEmpty())
        assertTrue(SettingsSection.HEAD_UNIT_ADB !in geely)
        assertTrue(SettingsInformationArchitecture.hiddenFor(CarMake.OTHER).isEmpty())
        assertTrue(SettingsInformationArchitecture.hiddenExperiments(CarMake.OTHER).isEmpty())
    }
}
