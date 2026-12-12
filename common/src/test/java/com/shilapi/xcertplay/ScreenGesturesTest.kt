package com.shilapi.xcertplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class ScreenGesturesTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val width = 1920f

    private fun swipe(startX: Float, startY: Float, x: Float, y: Float, density: Float = 1f, edges: Boolean = true) =
        ScreenGestureDetector.swipe(startX, startY, x, y, width, density, edges)

    @Test fun verticalSwipesNeed72DpAndMostlyVerticalMovement() {
        assertEquals(ScreenGestureSlot.DOWN, swipe(900f, 100f, 900f, 172f))
        assertEquals(ScreenGestureSlot.UP, swipe(900f, 400f, 910f, 328f))
        assertNull(swipe(900f, 100f, 900f, 171f))
        // Twice the density, twice the pixels.
        assertNull(swipe(900f, 100f, 900f, 172f, density = 2f))
        assertEquals(ScreenGestureSlot.DOWN, swipe(900f, 100f, 900f, 244f, density = 2f))
        // 1.15 times more vertical than horizontal, or it is not a vertical swipe.
        assertNull(swipe(900f, 100f, 970f, 180f, edges = false))
    }

    @Test fun edgeSwipesStartWithin110DpOfTheirEdgeAndGoInwards() {
        assertEquals(ScreenGestureSlot.EDGE_LEFT, swipe(100f, 300f, 180f, 310f))
        assertEquals(ScreenGestureSlot.EDGE_RIGHT, swipe(1850f, 300f, 1770f, 300f))
        assertNull(swipe(120f, 300f, 200f, 300f))
        assertNull(swipe(100f, 300f, 20f, 300f))
        assertNull(swipe(1850f, 300f, 1920f, 300f))
        assertNull(swipe(900f, 300f, 1000f, 300f))
        // Off, horizontal swipes do nothing, as before the experiment.
        assertNull(swipe(100f, 300f, 180f, 310f, edges = false))
    }

    @Test fun aLongPressAllows24DpOfMovement() {
        assertFalse(ScreenGestureDetector.moved(100f, 100f, 116f, 116f, 1f))
        assertTrue(ScreenGestureDetector.moved(100f, 100f, 125f, 100f, 1f))
        assertFalse(ScreenGestureDetector.moved(100f, 100f, 140f, 100f, 2f))
        assertEquals(700L, ScreenGestureDetector.LONG_PRESS_MILLIS)
    }

    @Test fun offTheGesturesKeepTheirUsualActions() {
        ScreenGestureSettings.setEnabled(app, false)
        ScreenGestureSettings.setAction(app, ScreenGestureSlot.DOWN, ScreenGestureAction.SIRI)
        val actions = ScreenGestureSettings.actions(app)
        assertEquals(ScreenGestureAction.MENU, actions[ScreenGestureSlot.DOWN])
        assertEquals(ScreenGestureAction.SYSTEM_BARS, actions[ScreenGestureSlot.UP])
        assertEquals(ScreenGestureAction.OFF, actions[ScreenGestureSlot.EDGE_LEFT])
        assertEquals(ScreenGestureAction.OFF, actions[ScreenGestureSlot.LONG_PRESS])
    }

    @Test fun onEachGestureRunsItsChosenAction() {
        ScreenGestureSettings.setEnabled(app, true)
        assertEquals(ScreenGestureAction.MENU, ScreenGestureSettings.action(app, ScreenGestureSlot.DOWN))
        assertEquals(ScreenGestureAction.OFF, ScreenGestureSettings.action(app, ScreenGestureSlot.EDGE_RIGHT))
        ScreenGestureSettings.setAction(app, ScreenGestureSlot.EDGE_RIGHT, ScreenGestureAction.DIM)
        ScreenGestureSettings.setAction(app, ScreenGestureSlot.LONG_PRESS, ScreenGestureAction.FULL_SCREEN)
        val actions = ScreenGestureSettings.actions(app)
        assertEquals(ScreenGestureAction.DIM, actions[ScreenGestureSlot.EDGE_RIGHT])
        assertEquals(ScreenGestureAction.FULL_SCREEN, actions[ScreenGestureSlot.LONG_PRESS])
        assertEquals(ScreenGestureAction.MENU, actions[ScreenGestureSlot.DOWN])
    }

    @Test fun keysAreStable() {
        assertEquals(listOf("down", "up", "edge_left", "edge_right", "long_press"), ScreenGestureSlot.entries.map { it.key })
        assertTrue(ScreenGestureAction.entries.map { it.key }.containsAll(
            listOf("off", "menu", "dim", "full_screen", "siri", "mute", "exit", "car_home", "day_night")))
    }
}
