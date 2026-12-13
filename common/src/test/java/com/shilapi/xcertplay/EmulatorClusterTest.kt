package com.shilapi.xcertplay

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EmulatorClusterTest {
    @Test fun anEmulatorWithTheFlagActsAsTheCar() {
        assertTrue(EmulatorCluster.active(qemu = "1", flag = "1"))
        assertTrue(EmulatorCluster.active(qemu = " 1\n", flag = "1 "))
    }

    @Test fun aCarNeverEntersTheModeWhateverItsProperties() {
        assertFalse(EmulatorCluster.active(qemu = "", flag = "1"))
        assertFalse(EmulatorCluster.active(qemu = null, flag = "1"))
        assertFalse(EmulatorCluster.active(qemu = "0", flag = "1"))
    }

    @Test fun anEmulatorWithoutTheFlagBehavesAsBefore() {
        assertFalse(EmulatorCluster.active(qemu = "1", flag = ""))
        assertFalse(EmulatorCluster.active(qemu = "1", flag = "0"))
        assertFalse(EmulatorCluster.active(qemu = "1", flag = null))
    }
}
