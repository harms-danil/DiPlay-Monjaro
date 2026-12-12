package com.shilapi.xcertplay

import com.shilapi.xcertplay.WifiSingleChannelDefault.Decision
import com.shilapi.xcertplay.network.WifiSingleChannel
import com.shilapi.xcertplay.network.WifiSingleChannel.State
import org.junit.Assert.assertEquals
import org.junit.Test

class WifiSingleChannelDefaultTest {
    private fun check(state: State) = WifiSingleChannel.Check(state, "", "", emptyList())

    @Test fun changesOnlyAStockValue() {
        assertEquals(Decision.ENABLE, WifiSingleChannelDefault.decide(check(State.OFF), driverRestored = false))
        for (state in listOf(State.ON, State.OTHER, State.PROTECTED, State.NO_FILES)) {
            assertEquals(state.name, Decision.LEAVE, WifiSingleChannelDefault.decide(check(state), driverRestored = false))
        }
    }

    @Test fun waitsForAdbOrRootInsteadOfGivingUp() {
        assertEquals(Decision.RETRY_LATER, WifiSingleChannelDefault.decide(check(State.UNAVAILABLE), driverRestored = false))
    }

    @Test fun aRestoreFromBeforeTheDefaultIsKept() {
        val restored = WifiSingleChannel.Check(State.OFF, "", "", listOf(
            WifiSingleChannel.FileState(WifiSingleChannel.FILES.first(), "0", backup = true)))
        assertEquals(Decision.LEAVE, WifiSingleChannelDefault.decide(restored, driverRestored = false))
        // The same files after DiPlay's own try failed halfway: the backup is DiPlay's, so it tries again.
        assertEquals(Decision.ENABLE, WifiSingleChannelDefault.decide(restored, driverRestored = false, triedBefore = true))
    }

    @Test fun theDriversRestoreIsFinal() {
        assertEquals(Decision.LEAVE, WifiSingleChannelDefault.decide(check(State.OFF), driverRestored = true))
    }

    @Test fun onlyAHeadUnitWithTheQca6174ConfigurationIsProbed() {
        assertEquals(false, WifiSingleChannelDefault.applies { false })
        assertEquals(true, WifiSingleChannelDefault.applies { it.endsWith("qca6174/WCNSS_qcom_cfg.ini") })
    }
}
