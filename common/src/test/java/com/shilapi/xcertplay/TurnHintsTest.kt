package com.shilapi.xcertplay

import android.content.Context
import android.content.Intent
import android.os.Looper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], manifest = Config.NONE)
class TurnHintsTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Test fun autoIsTheDefaultAndTheChoiceIsKept() {
        assertEquals(TurnHintMode.AUTO, TurnHints.mode(context))
        TurnHints.saveMode(context, TurnHintMode.OFF)
        assertEquals(TurnHintMode.OFF, TurnHints.mode(context))
        assertEquals(TurnHintMode.AUTO, TurnHintMode.of("something else"))
    }

    @Test fun yandexGuidesUntilItHasBeenQuietForTheHold() {
        assertFalse(TurnHints.yandexGuiding(yandexHeardAt = 0L, now = 10_000L))
        assertTrue(TurnHints.yandexGuiding(yandexHeardAt = 10_000L, now = 10_000L + TurnHints.YANDEX_HOLD_MILLIS - 1))
        assertFalse(TurnHints.yandexGuiding(yandexHeardAt = 10_000L, now = 10_000L + TurnHints.YANDEX_HOLD_MILLIS))
    }

    @Test fun onlyAnUnmarkedYandexBroadcastCountsAsYandex() {
        var now = 0L
        TurnHints.listen(context) { now }
        val before = TurnHints.yandexHeardAt
        now = 5_000L
        context.sendBroadcast(Intent(GeelyHudBroadcasts.ACTION_DISTANCE_TO_TURN)
            .putExtra(GeelyHudBroadcasts.EXTRA_SOURCE, GeelyHudBroadcasts.SOURCE_DIPLAY))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(before, TurnHints.yandexHeardAt)
        context.sendBroadcast(Intent(GeelyHudBroadcasts.ACTION_MANEUVER))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(5_000L, TurnHints.yandexHeardAt)
    }
}
