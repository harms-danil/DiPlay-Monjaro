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

    // The map put between the dials and back, or taken off the HUD and back: there is nothing to reconnect for.
    @Test fun aMapThatHasItsShapeAgainWaitsNoLonger() {
        PendingReconnect.markMap(session, needed = false)
        assertFalse(PendingReconnect.isPending(session))
        PendingReconnect.markMap(session, needed = true)
        assertTrue(PendingReconnect.isShown(session))
        PendingReconnect.hide()
        PendingReconnect.markMap(session, needed = true)
        assertFalse("another touch of the same map does not bring the hidden bar back", PendingReconnect.isShown(session))
        PendingReconnect.markMap(session, needed = false)
        assertFalse(PendingReconnect.isPending(session))
        PendingReconnect.markMap(session, needed = true)
        assertTrue("a new shape does", PendingReconnect.isShown(session))
        assertFalse(PendingReconnect.isPending(Any()))
    }

    @Test fun theMapDoesNotTakeAnotherSettingsReminderAway() {
        PendingReconnect.mark(session)
        PendingReconnect.markMap(session, needed = true)
        PendingReconnect.markMap(session, needed = false)
        assertTrue(PendingReconnect.isShown(session))
        PendingReconnect.markMap(session, needed = true)
        PendingReconnect.clear()
        assertFalse(PendingReconnect.isPending(session))
    }

    @Test fun aBarHiddenForAnotherSettingStaysSoWhenTheMapIsPutBack() {
        PendingReconnect.mark(session)
        PendingReconnect.hide()
        PendingReconnect.markMap(session, needed = true)
        assertTrue("the map has a reason of its own", PendingReconnect.isShown(session))
        PendingReconnect.markMap(session, needed = false)
        assertFalse(PendingReconnect.isShown(session))
        assertTrue("still to come with the next connection", PendingReconnect.isPending(session))
        PendingReconnect.markMap(session, needed = true)
        PendingReconnect.hide()
        PendingReconnect.mark(session)
        assertTrue("and another setting brings it back", PendingReconnect.isShown(session))
        PendingReconnect.hide()
        assertFalse("one touch hides it for both", PendingReconnect.isShown(session))
    }

    @Test fun aNewSessionStartsWithoutTheBar() {
        PendingReconnect.mark(session)
        PendingReconnect.hide()

        assertFalse(PendingReconnect.isShown(Any()))
    }
}
