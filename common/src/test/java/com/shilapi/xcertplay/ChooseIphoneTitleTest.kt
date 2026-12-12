package com.shilapi.xcertplay

import android.content.Context
import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.setup.SetupGuide
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/** The Choose iPhone buttons name the chosen iPhone, and no iPhone before one is chosen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "en-w1000dp-h700dp-land")
class ChooseIphoneTitleTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val opened = mutableListOf<DiPlayActivity>()

    @Before fun setUp() = clearSettings()

    @After fun tearDown() {
        opened.forEach { it.finish() }
        AppAppearanceRuntime.resetForTest()
        clearSettings()
    }

    private fun clearSettings() {
        context.getSharedPreferences("diplay", 0).edit().clear().commit()
        context.getSharedPreferences("xcertplay_airplay", 0).edit().clear().commit()
    }

    private fun open(page: String): DiPlayActivity = Robolectric.buildActivity(
        DiPlayActivity::class.java,
        Intent(context, DiPlayActivity::class.java).putExtra("page", page),
    ).setup().get().also { opened += it }

    /** Connection setup and the setup guide's iPhone step have the button; Settings has a line of its own. */
    private fun pages(): List<Pair<String, DiPlayActivity>> = listOf(
        "connection setup" to open("connection"),
        "setup guide" to open("setup").also {
            ReflectionHelpers.setField(it, "setupStep", SetupGuide.STEP_IPHONE)
            ReflectionHelpers.callInstanceMethod<Unit>(it, "render")
        },
    )

    private fun settingsConnection(): DiPlayActivity = open("settings").also {
        ReflectionHelpers.setField(it, "settingsCategory", SettingsCategory.CONNECTION)
        ReflectionHelpers.callInstanceMethod<Unit>(it, "render")
    }

    @Test fun settingsNamesTheChosenIphoneBesideAShortButton() {
        settingsConnection().let { screen ->
            assertTrue(texts(screen).toString(), screen.getString(R.string.settings_phone_none) in texts(screen))
            assertTrue(screen.getString(R.string.settings_phone_choose) in texts(screen))
        }
        DiPlayPreferences.savePhone(context, "AA:BB:CC:DD:EE:FF", "Test iPhone")
        settingsConnection().let { screen ->
            val name = textView(screen, screen.getString(R.string.settings_phone_chosen, "Test iPhone"))
            val change = textView(screen, screen.getString(R.string.settings_phone_change))
            // One row: the name on the start side, the short button beside it.
            assertTrue("the name and its button share a row", name.parent === change.parent)
            assertEquals(screen.getString(R.string.choose_iphone), change.contentDescription)
            // The button chooses the iPhone: here Bluetooth is off, so choosing first asks to turn it on.
            change.performClick()
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            val dialog = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
            assertTrue("the button opened the iPhone choice", dialog != null && dialog.isShowing)
        }
    }

    private fun textView(screen: DiPlayActivity, text: String): TextView =
        descendants(screen.window.decorView).filterIsInstance<TextView>().first { it.text.toString() == text }

    private fun texts(screen: DiPlayActivity): List<String> =
        descendants(screen.window.decorView).filterIsInstance<TextView>().map { it.text.toString() }.toList()

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) yieldAll(descendants(view.getChildAt(index)))
    }

    private fun chooseButtons(screen: DiPlayActivity): List<String> = texts(screen).filter {
        it == screen.getString(R.string.choose_iphone) || it.startsWith(screen.getString(R.string.choose_iphone_prefix))
    }

    @Test fun beforeAnIphoneIsChosenTheButtonNamesNone() {
        for ((name, screen) in pages()) {
            assertEquals(name, listOf(screen.getString(R.string.choose_iphone)), chooseButtons(screen))
            assertFalse(name, texts(screen).any { "Your iPhone" in it })
        }
    }

    @Test fun theSetupGuideNoLongerNamesAnIphoneUnderNoIphoneChosenYet() {
        val (_, guide) = pages()[1]
        val shown = texts(guide)
        val none = shown.indexOf(guide.getString(R.string.setup_iphone_none))
        assertTrue(shown.toString(), none >= 0)
        assertEquals(guide.getString(R.string.choose_iphone), shown[none + 1])
    }

    @Test fun aChosenIphoneIsNamedOnTheButton() {
        DiPlayPreferences.savePhone(context, "AA:BB:CC:DD:EE:FF", "Test iPhone")
        for ((name, screen) in pages()) {
            assertEquals(name, listOf(screen.getString(R.string.choose_iphone_prefix) + "Test iPhone"), chooseButtons(screen))
        }
    }

    // The placeholder was English in every language: a translation read "<Choose iPhone> · Your iPhone".
    @Config(qualifiers = "ru-w1000dp-h700dp-land")
    @Test fun inRussianTheButtonIsAllRussian() {
        for ((name, screen) in pages()) {
            assertEquals(name, listOf("Выбрать iPhone"), chooseButtons(screen))
        }
    }
}
