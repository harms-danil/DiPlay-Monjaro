package com.shilapi.xcertplay

import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.update.GeelyUpdates
import com.shilapi.xcertplay.update.UpdateAvailability
import com.shilapi.xcertplay.update.UpdateRelease
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

/** The rollback to a previous release, in About of the car build. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "en-w900dp-h600dp-land")
class UpdateRollbackUiTest {
    @After fun clear() {
        GeelyUpdates.configure(null)
        UpdateAvailability.clearAllForTest(RuntimeEnvironment.getApplication())
    }

    @Test fun aboutOffersPreviousVersionsOnlyWithTheForksUpdates() {
        val screen = about(repository = "harms-danil/DiPlay-Monjaro")
        assertTrue(shown(screen, screen.getString(R.string.settings_rollback_open)))
        GeelyUpdates.configure(null)
        openAbout(screen)
        assertFalse(shown(screen, screen.getString(R.string.settings_rollback_open)))
    }

    @Test fun aChosenVersionShowsItsNotesTheRollbackNoteAndCanBeCancelled() {
        val screen = about(repository = "harms-danil/DiPlay-Monjaro")
        pick(screen, release("v1.0.16"))
        assertTrue(shown(screen, screen.getString(R.string.update_whats_new, "v1.0.16")))
        assertTrue(shown(screen, screen.getString(R.string.settings_rollback_note)))
        assertTrue(shown(screen, screen.getString(R.string.update_download)))
        texts(screen).single { it.text == screen.getString(R.string.settings_rollback_cancel) }.performClick()
        assertNull(ReflectionHelpers.getField<UpdateRelease?>(screen, "rollbackRelease"))
        assertFalse(shown(screen, screen.getString(R.string.settings_rollback_note)))
        assertTrue(shown(screen, screen.getString(R.string.update_check)))
    }

    /** An update opened from Home is the update flow again, not the rollback. */
    @Test fun anUpdateOpenedFromHomeLeavesTheRollback() {
        val screen = about(repository = "harms-danil/DiPlay-Monjaro")
        pick(screen, release("v1.0.16"))
        ReflectionHelpers.callInstanceMethod<Unit>(screen, "openAvailableUpdate",
            ClassParameter(UpdateRelease::class.java, release("v1.0.19")))
        assertNull(ReflectionHelpers.getField<UpdateRelease?>(screen, "rollbackRelease"))
        assertFalse(shown(screen, screen.getString(R.string.settings_rollback_note)))
    }

    private fun about(repository: String?): DiPlayActivity {
        val screen = Robolectric.buildActivity(
            DiPlayActivity::class.java,
            Intent(RuntimeEnvironment.getApplication(), DiPlayActivity::class.java).putExtra("page", "settings"),
        ).setup().get()
        // After setup: the activity attaches the source from its manifest first.
        GeelyUpdates.configure(repository)
        openAbout(screen)
        return screen
    }

    private fun openAbout(screen: DiPlayActivity) = ReflectionHelpers.callInstanceMethod<Unit>(screen, "openSettingsCategory",
        ClassParameter(SettingsCategory::class.java, SettingsCategory.ABOUT))

    private fun pick(screen: DiPlayActivity, release: UpdateRelease) =
        ReflectionHelpers.callInstanceMethod<Unit>(screen, "pickRollback", ClassParameter(UpdateRelease::class.java, release))

    private fun release(tag: String): UpdateRelease {
        val download = "https://github.com/harms-danil/DiPlay-Monjaro/releases/download/$tag/"
        val apk = "DiPlay-${tag.removePrefix("v")}-geely.apk"
        return UpdateRelease(tag, apk, download + apk, download + "SHA256SUMS.txt", "- Notes of $tag")
    }

    private fun shown(screen: DiPlayActivity, text: String) = texts(screen).any { it.text.toString() == text }

    private fun texts(screen: DiPlayActivity) = descendants(screen.window.decorView).filterIsInstance<TextView>()

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) yieldAll(descendants(view.getChildAt(index)))
    }
}
