package com.shilapi.xcertplay

import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PendingReconnectTest {
    private val session = Any()

    @After fun tearDown() = PendingReconnect.clear()

    @Test fun hidingKeepsTheChangePendingButTakesTheBarAway() {
        PendingReconnect.mark(session)
        PendingReconnect.hide()

        assertTrue(PendingReconnect.isPending(session))
        assertFalse(PendingReconnect.isShown(session))
    }

    @Test fun theNextSettingThatWaitsShowsTheBarAgain() {
        PendingReconnect.mark(session)
        PendingReconnect.hide()
        PendingReconnect.mark(session)

        assertTrue(PendingReconnect.isShown(session))
    }

    @Test fun aNewSessionStartsWithoutTheBar() {
        PendingReconnect.mark(session)
        PendingReconnect.hide()

        assertFalse(PendingReconnect.isShown(Any()))
    }
}
