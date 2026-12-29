package com.shilapi.xcertplay

import android.app.AlertDialog
import android.os.Looper
import android.widget.Button
import android.widget.LinearLayout
import com.shilapi.xcertplay.host.R
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "en", manifest = Config.NONE)
class FrameRateSettingTest {
    private val activity = Robolectric.buildActivity(DiPlayActivity::class.java).get()

    @Test fun thirtyAndSixtyCanBeChosenAndTheRowShowsTheOneInUse() {
        val title = activity.getString(R.string.frame_rate)
        val lightest = activity.getString(R.string.s_30_fps_lighter_load)
        AirPlayPersistence.saveFps(activity, 60)
        val row = row()
        assertEquals("$title · 60 fps", row.text.toString())
        assertEquals(listOf(lightest, activity.getString(R.string.s_60_fps_smoother_motion)), choose(row, 0))
        assertEquals(30, AirPlayPersistence.loadFps(activity))
        assertEquals("the row has no room for the explanation", "$title · 30 fps", row.text.toString())
        choose(row, 1)
        assertEquals(60, AirPlayPersistence.loadFps(activity))
    }

    /** Builds up to 1.13.0 also offered the steps between. */
    @Test fun aRateNoLongerOfferedBecomesSixty() {
        val prefs = activity.getSharedPreferences("xcertplay_airplay", android.content.Context.MODE_PRIVATE)
        for ((saved, used) in listOf(30 to 30, 35 to 60, 45 to 60, 55 to 60, 60 to 60)) {
            prefs.edit().putInt("display_fps", saved).commit()
            assertEquals("saved $saved", used, AirPlayPersistence.loadFps(activity))
        }
        prefs.edit().putInt("display_fps", 45).commit()
        assertEquals("${activity.getString(R.string.frame_rate)} · 60 fps", row().text.toString())
    }

    private fun row(): Button {
        val parent = LinearLayout(activity)
        DiPlayActivity::class.java.getDeclaredMethod("frameRateControl", LinearLayout::class.java)
            .apply { isAccessible = true }.invoke(activity, parent)
        return parent.getChildAt(0) as Button
    }

    /** Opens the row's dialog, picks [index] and saves; returns the listed choices. */
    private fun choose(row: Button, index: Int): List<String> {
        row.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        val list = dialog.listView
        val labels = (0 until list.adapter.count).map { list.adapter.getItem(it).toString() }
        shadowOf(dialog).clickOnItem(index)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        return labels
    }
}
