package com.shilapi.xcertplay

import android.app.Activity
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowActivity

/** Android 9 on the Geely KX11 can throw instead of closing the home screen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], shadows = [BackRefusedByAndroidTest.RefusingActivity::class])
class BackRefusedByAndroidTest {
    @Test fun backOnTheHomeScreenLeavesForTheBackground() {
        val controller = Robolectric.buildActivity(DiPlayActivity::class.java).setup()
        val screen = controller.get()
        val android = Shadow.extract<RefusingActivity>(screen)
        repeat(2) { press ->
            android.movedToBack = false
            screen.onBackPressedDispatcher.onBackPressed()
            assertTrue("press ${press + 1}", android.movedToBack)
        }
        assertFalse(screen.isFinishing)
        controller.pause().stop().destroy()
    }

    @Implements(Activity::class)
    class RefusingActivity : ShadowActivity() {
        var movedToBack = false

        @Implementation override fun onBackPressed() {
            throw IllegalArgumentException("removeChild: container=Task is not a child of container=Stack")
        }

        @Implementation override fun moveTaskToBack(nonRoot: Boolean): Boolean {
            movedToBack = true
            return true
        }
    }
}
