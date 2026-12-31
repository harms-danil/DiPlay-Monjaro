package com.shilapi.xcertplay

import android.app.Activity
import android.os.Looper
import android.view.View
import java.time.Duration
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowActivity
import org.robolectric.shadows.ShadowProcess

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

    // 2026-12-27: the same refusal in Exit ended the app with a crash.
    @Test fun exitStillLeavesAndEndsTheProcess() {
        val controller = Robolectric.buildActivity(DiPlayActivity::class.java).setup()
        val screen = controller.get()
        val refusing = Shadow.extract<RefusingActivity>(screen)
        val process = android.os.Process.myPid()
        assertFalse(ShadowProcess.wasKilled(process))
        DiPlayActivity::class.java.getDeclaredMethod("exitDiPlay", View::class.java)
            .apply { isAccessible = true }.invoke(screen, View(screen))
        val deadline = System.nanoTime() + 20_000_000_000L
        while (!ShadowProcess.wasKilled(process) && System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
            Thread.sleep(10)
        }
        assertTrue(refusing.movedToBack)
        assertTrue("the process ends all the same", ShadowProcess.wasKilled(process))
        controller.pause().stop().destroy()
    }

    @Implements(Activity::class)
    class RefusingActivity : ShadowActivity() {
        var movedToBack = false

        @Implementation override fun onBackPressed() {
            throw IllegalArgumentException("removeChild: container=Task is not a child of container=Stack")
        }

        @Implementation override fun finishAndRemoveTask() {
            throw IllegalArgumentException("removeChild: container=Task is not a child of container=Stack")
        }

        @Implementation override fun moveTaskToBack(nonRoot: Boolean): Boolean {
            movedToBack = true
            return true
        }
    }
}
