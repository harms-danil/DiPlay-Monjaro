package com.shilapi.xcertplay

import android.app.Activity
import android.app.Dialog
import android.content.ContextWrapper
import android.graphics.drawable.ColorDrawable
import android.os.Looper
import android.view.View
import android.view.Window
import android.view.WindowManager
import androidx.core.view.WindowInsetsCompat
import com.shilapi.xcertplay.host.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

@Suppress("DEPRECATION")
private const val FULLSCREEN = View.SYSTEM_UI_FLAG_FULLSCREEN

@Suppress("DEPRECATION")
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], manifest = Config.NONE)
class AppDialogsTest {
    private val context get() = RuntimeEnvironment.getApplication()

    @Before fun clearPreferences() {
        context.getSharedPreferences("xcertplay_airplay", 0).edit().clear().commit()
        AppAppearanceRuntime.resetForTest()
    }

    @Test fun dialogThemesUseTheResolvedAppAppearance() {
        AirPlayPersistence.saveAppAppearance(context, AppAppearance.DARK)
        assertDialogColors(context.appDialogContext(), DiPlayPalette.DARK)

        AirPlayPersistence.saveAppAppearance(context, AppAppearance.LIGHT)
        assertDialogColors(context.appDialogContext(), DiPlayPalette.LIGHT)
    }

    @Test fun anExistingDialogContextKeepsItsAppearanceAfterThePreferenceChanges() {
        AirPlayPersistence.saveAppAppearance(context, AppAppearance.LIGHT)
        val existingContext = context.appDialogBuilder().context

        AirPlayPersistence.saveAppAppearance(context, AppAppearance.DARK)

        assertDialogColors(existingContext, DiPlayPalette.LIGHT)
        assertDialogColors(context.appDialogBuilder().context, DiPlayPalette.DARK)
    }

    @Test fun dialogUsesTheOwnersCurrentAppearanceInsteadOfResolvingItAgain() {
        AirPlayPersistence.saveAppAppearance(context, AppAppearance.DARK)
        val lightOwner = object : ContextWrapper(context), AppAppearanceOwner {
            override val currentAppNight = false
        }

        assertDialogColors(lightOwner.appDialogContext(), DiPlayPalette.LIGHT)
    }

    class Screen : Activity(), SystemBarsOwner {
        override var hiddenSystemBars = 0
        override fun applyFullscreenMode() { window.decorView.systemUiVisibility = if (hiddenSystemBars == 0) 0 else FULLSCREEN }
    }

    /** A dialog that brings the status bar back moves the whole page under it. */
    @Test @Config(sdk = [28])
    fun everyDialogKeepsTheBarsItsScreenHides() {
        val screen = Robolectric.buildActivity(Screen::class.java).setup().get()
        val dialogs = listOf(
            { screen.appDialogBuilder().setMessage("text").show() },
            { screen.appDialog().apply { requestWindowFeature(Window.FEATURE_NO_TITLE); setContentView(View(screen)); show() } },
        )
        for (open in dialogs) {
            // The page's own flags are gone, as after a permission request: what it wants hidden counts.
            screen.hiddenSystemBars = WindowInsetsCompat.Type.statusBars()
            screen.window.decorView.systemUiVisibility = 0
            shadowOf(Looper.getMainLooper()).pause()
            val dialog = open()
            assertTrue(hides(dialog.window!!))
            assertTrue("the page takes its flags back", hides(screen.window))
            assertFalse("the system would clear them for a window that has the focus already", focusable(dialog))
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue("takes the focus once laid out", focusable(dialog))
            assertTrue("a text field still opens the keyboard", dialog.window!!.attributes.softInputMode and
                WindowManager.LayoutParams.SOFT_INPUT_IS_FORWARD_NAVIGATION != 0)
            dialog.dismiss()

            screen.hiddenSystemBars = 0
            assertFalse("a shown bar stays", hides(open().window!!))
        }
    }

    @Test @Config(sdk = [28])
    fun theSettingsScreenHidesTheBarsItsSettingsName() {
        val screen = Robolectric.buildActivity(DiPlayActivity::class.java).setup().get()
        for ((top, bottom) in listOf(true to true, true to false, false to true, false to false)) {
            AirPlayPersistence.saveHideTopBar(screen, top)
            AirPlayPersistence.saveHideBottomBar(screen, bottom)
            assertEquals(top, screen.hiddenSystemBars and WindowInsetsCompat.Type.statusBars() != 0)
            assertEquals(bottom, screen.hiddenSystemBars and WindowInsetsCompat.Type.navigationBars() != 0)
            screen.applyFullscreenMode()
            assertEquals(top, hides(screen.window))
        }
    }

    private fun hides(window: Window) = window.decorView.systemUiVisibility and FULLSCREEN != 0

    private fun focusable(dialog: Dialog) =
        dialog.window!!.attributes.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE == 0

    @Test fun dialogsAreBuiltOnlyHere() {
        val sources = File("src/main/java/com/shilapi/xcertplay").walk().filter { it.extension == "kt" }.toList()
        assertTrue(sources.size > 100)
        assertEquals(listOf("AppDialogs.kt"),
            sources.filter { Regex("""AlertDialog\.Builder\(|[ =]Dialog\(""").containsMatchIn(it.readText()) }.map { it.name })
        for (source in sources) for (picker in Regex("""(Time|Date)PickerDialog\([\s\S]*?\.show\(\)""").findAll(source.readText())) {
            assertTrue("a picker in ${source.name}", "keepSystemBarsOf" in picker.value)
        }
    }

    /** Android 9 and older drop a literal colour here, and dialogs showed through (#640, #617). */
    @Test fun windowBackgroundsAreResourcesThatAndroid9CanLoad() {
        for (theme in listOf(
            R.style.Theme_Xcertplay, R.style.Theme_Xcertplay_Light,
            R.style.Theme_Xcertplay_Dialog_Dark, R.style.Theme_Xcertplay_Dialog_Light,
        )) {
            val attributes = android.view.ContextThemeWrapper(context, theme).theme
                .obtainStyledAttributes(intArrayOf(android.R.attr.windowBackground))
            try {
                // PhoneWindow.generateLayout() on API 28 uses exactly this lookup.
                assertNotEquals("theme $theme", 0, attributes.getResourceId(0, 0))
            } finally {
                attributes.recycle()
            }
        }
    }

    private fun assertDialogColors(themedContext: android.content.Context, palette: DiPlayPalette) {
        val attributes = themedContext.theme.obtainStyledAttributes(
            intArrayOf(android.R.attr.colorAccent, android.R.attr.windowBackground),
        )
        try {
            assertEquals(palette.accent, attributes.getColor(0, 0))
            assertEquals(palette.surface, (attributes.getDrawable(1) as ColorDrawable).color)
        } finally {
            attributes.recycle()
        }
    }
}
