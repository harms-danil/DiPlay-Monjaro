package com.shilapi.xcertplay

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.os.Looper
import android.view.Surface
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import com.shilapi.xcertplay.adb.LocalAdb
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode
import com.shilapi.xcertplay.setup.CarMake
import com.shilapi.xcertplay.orchestration.CarPlayController
import com.shilapi.xcertplay.media.AndroidMediaSink
import java.time.Duration
import java.nio.file.Files
import java.nio.file.Paths
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicReference
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.shadows.ShadowDialog
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "en-w600dp-h700dp")
class AdaptiveSettingsUiTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private var activity: DiPlayActivity? = null

    @Test
    @Config(sdk = [29], qualifiers = "ru-w320dp-h600dp")
    fun russianSettingsDoNotEllipsizeVisibleTextOnNarrowScreens() {
        verifySettingsDoNotEllipsizeVisibleText("Язык приложения")
    }

    @Test
    @Config(sdk = [29], qualifiers = "ru-w320dp-h600dp-xhdpi")
    fun russianSettingsFitNarrowScreensWithLargeFonts() {
        RuntimeEnvironment.setFontScale(1.3f)
        AirPlayPersistence.saveAudioFocusEnabled(context, true)
        verifySettingsDoNotEllipsizeVisibleText("Язык приложения")
    }

    @Test
    @Config(sdk = [29], qualifiers = "ru-w1000dp-h700dp-xhdpi")
    fun russianSettingsFitExpandedScreensWithLargeFonts() {
        RuntimeEnvironment.setFontScale(1.3f)
        AirPlayPersistence.saveAudioFocusEnabled(context, true)
        verifySettingsDoNotEllipsizeVisibleText("Язык приложения")
    }

    private fun verifySettingsDoNotEllipsizeVisibleText(languageLabel: String) {
        val screen = openSettings()
        assertEquals(languageLabel, screen.getString(R.string.language_app_language))

        fun verifyVisibleText() {
            layoutRoot(screen)
            for (view in texts(screen)) {
                if (view.visibility != View.VISIBLE) continue
                val lines = view.layout ?: continue
                for (line in 0 until lines.lineCount) {
                    assertEquals("Truncated localized label: ${view.text}", 0, lines.getEllipsisCount(line))
                }
            }
        }

        verifyVisibleText()
        for (category in SettingsCategory.entries.filter { it != SettingsCategory.OVERVIEW }) {
            ReflectionHelpers.callInstanceMethod<Unit>(
                screen, "openSettingsCategory",
                ReflectionHelpers.ClassParameter(SettingsCategory::class.java, category),
            )
            verifyVisibleText()
        }
    }

    @After fun tearDown() {
        activity?.finish()
        RuntimeEnvironment.setFontScale(1f)
        AppAppearanceRuntime.resetForTest()
        context.getSharedPreferences("diplay", 0).edit().clear().commit()
        context.getSharedPreferences("xcertplay_airplay", 0).edit().clear().commit()
    }

    @Test fun compactSettingsOpenOnAnEverydayDriverOverview() {
        val screen = openSettings()

        assertTrue(texts(screen).any { it.text == screen.getString(R.string.settings_overview) })
        assertTrue(texts(screen).any { it.text == screen.getString(R.string.settings_quick_settings) })
    }

    @Test fun savedLightAppearanceThemesTheSettingsCanvasAndSystemBars() {
        AirPlayPersistence.saveAppAppearance(context, AppAppearance.LIGHT)
        val screen = openSettings()
        val palette = ReflectionHelpers.getField<DiPlayPalette>(screen, "palette")
        val scroll = ReflectionHelpers.getField<ScrollView>(screen, "rootScroll")

        assertSame(DiPlayPalette.LIGHT, palette)
        assertEquals(DiPlayPalette.LIGHT.background, (scroll.background as ColorDrawable).color)
        assertEquals(
            DiPlayPalette.LIGHT.background,
            (screen.window.decorView.background as ColorDrawable).color,
        )
        assertEquals(DiPlayPalette.LIGHT.systemBar, screen.window.navigationBarColor)
    }

    @Test fun headerShortcutTogglesAppearanceAndReturnsFocusToItself() {
        val screen = openSettings()
        val switchToLight = screen.getString(R.string.settings_switch_to_light_appearance)
        val button = descendants(screen.window.decorView).single {
            it.contentDescription == switchToLight
        }
        assertEquals(Math.round(52 * screen.resources.displayMetrics.density), button.layoutParams.width)
        assertTrue(button.requestFocus())

        button.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        layoutRoot(screen)

        assertEquals(AppAppearance.LIGHT, AirPlayPersistence.loadAppAppearance(screen))
        assertSame(DiPlayPalette.LIGHT, ReflectionHelpers.getField<DiPlayPalette>(screen, "palette"))
        val replacement = descendants(screen.window.decorView).single {
            it.contentDescription == screen.getString(R.string.settings_switch_to_dark_appearance)
        }
        assertTrue(replacement.isFocused)
    }

    @Test fun autoAppearanceRepaintsWhenTheCarPlayPolicyChanges() {
        AirPlayPersistence.saveAppAppearance(context, AppAppearance.AUTO)
        AirPlayPersistence.saveCarPlayNightMode(context, CarPlayNightMode.DAY)
        val screen = openSettings()
        assertSame(DiPlayPalette.LIGHT, ReflectionHelpers.getField<DiPlayPalette>(screen, "palette"))

        AirPlayPersistence.saveCarPlayNightMode(screen, CarPlayNightMode.NIGHT)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))

        assertSame(DiPlayPalette.DARK, ReflectionHelpers.getField<DiPlayPalette>(screen, "palette"))
        val scroll = ReflectionHelpers.getField<ScrollView>(screen, "rootScroll")
        assertEquals(DiPlayPalette.DARK.background, (scroll.background as ColorDrawable).color)
    }

    @Test fun hostAppearancePublishedOffMainRepaintsOnMain() {
        AirPlayPersistence.saveAppAppearance(context, AppAppearance.AUTO)
        AirPlayPersistence.saveCarPlayNightMode(context, CarPlayNightMode.DAY)
        val screen = openSettings()
        assertSame(DiPlayPalette.LIGHT, ReflectionHelpers.getField<DiPlayPalette>(screen, "palette"))
        val owner = Any()
        val failure = AtomicReference<Throwable?>()

        val publisher = Thread {
            try {
                AppAppearanceRuntime.publishHost(owner, true)
            } catch (throwable: Throwable) {
                failure.set(throwable)
            }
        }
        publisher.start()
        publisher.join()

        assertNull(failure.get())
        shadowOf(Looper.getMainLooper()).idle()
        assertSame(DiPlayPalette.DARK, ReflectionHelpers.getField<DiPlayPalette>(screen, "palette"))
        AppAppearanceRuntime.clearHost(owner)
    }

    @Test
    @Config(sdk = [29], qualifiers = "en-w500dp-h400dp")
    fun appearanceRepaintKeepsTheCurrentSettingsPageAndScrollPosition() {
        val screen = openSettings()
        descendants(screen.window.decorView).single {
            it.contentDescription == screen.getString(
                R.string.settings_open_category,
                screen.getString(R.string.settings_display),
            )
        }.performClick()
        layoutRoot(screen)
        val oldScroll = ReflectionHelpers.getField<ScrollView>(screen, "rootScroll")
        oldScroll.scrollTo(0, oldScroll.getChildAt(0).height)
        val previousY = oldScroll.scrollY
        assertTrue(previousY > 0)

        descendants(screen.window.decorView).single {
            it.contentDescription == screen.getString(R.string.settings_switch_to_light_appearance)
        }.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        layoutRoot(screen)

        assertEquals(SettingsCategory.DISPLAY, ReflectionHelpers.getField<SettingsCategory>(screen, "settingsCategory"))
        assertEquals(previousY, ReflectionHelpers.getField<ScrollView>(screen, "rootScroll").scrollY)
    }

    @Test fun openDialogKeepsItsAppearanceAndEditsWhileTheScreenRepaints() {
        AirPlayPersistence.saveAppAppearance(context, AppAppearance.LIGHT)
        val screen = openSettings()
        // Search is an inline box now; any themed text dialog shows the same behaviour.
        DiPlayActivity::class.java.getDeclaredMethod("textInput", String::class.java, String::class.java,
            Boolean::class.javaPrimitiveType, Function1::class.java).apply { isAccessible = true }
            .invoke(screen, screen.getString(R.string.settings_search), "", false, { _: String -> })
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        val input = descendants(dialog.window!!.decorView).filterIsInstance<EditText>().single()
        input.setText("display")
        val dialogAccent = dialog.context.theme.obtainStyledAttributes(
            intArrayOf(android.R.attr.colorAccent),
        ).let { attributes ->
            try {
                attributes.getColor(0, 0)
            } finally {
                attributes.recycle()
            }
        }

        AirPlayPersistence.saveAppAppearance(screen, AppAppearance.DARK)
        ReflectionHelpers.callInstanceMethod<Unit>(screen, "checkForAppearanceChange")

        assertTrue(dialog.isShowing)
        assertEquals("display", input.text.toString())
        assertEquals(DiPlayPalette.LIGHT.accent, dialogAccent)
        assertSame(DiPlayPalette.DARK, ReflectionHelpers.getField<DiPlayPalette>(screen, "palette"))
    }

    @Config(qualifiers = "en-w700dp-h400dp-land")
    @Test fun fullSettingsOverrideIsIndependentAndCanBeDisabledFromDisplay() {
        val screen = openSettings()
        assertFalse(ReflectionHelpers.callInstanceMethod<Boolean>(screen, "isExpandedSettingsLayout"))
        ReflectionHelpers.setField(screen, "settingsCategory", SettingsCategory.DISPLAY)
        ReflectionHelpers.callInstanceMethod<Unit>(screen, "render")
        fun settingsSwitch() = descendants(screen.window.decorView).filterIsInstance<Switch>()
            .single { it.contentDescription == screen.getString(R.string.settings_force_full_settings) }

        settingsSwitch().isChecked = true
        assertTrue(SettingsLayoutPreferences.forceFull(context))
        assertTrue(ReflectionHelpers.callInstanceMethod<Boolean>(screen, "isExpandedSettingsLayout"))

        settingsSwitch().isChecked = false
        assertFalse(SettingsLayoutPreferences.forceFull(context))
        assertFalse(ReflectionHelpers.callInstanceMethod<Boolean>(screen, "isExpandedSettingsLayout"))
    }

    @Config(qualifiers = "en-w400dp-h700dp-port")
    @Test fun portraitIgnoresFullSettingsOverrideWithoutClearingPreference() {
        SettingsLayoutPreferences.saveForceFull(context, true)
        val screen = openSettings()
        assertFalse(SettingsLayoutPreferences.isActive(screen))
        assertFalse(ReflectionHelpers.callInstanceMethod<Boolean>(screen, "isExpandedSettingsLayout"))
        assertTrue(SettingsLayoutPreferences.forceFull(context))
    }

    @Test
    @Config(qualifiers = "en-w1000dp-h700dp-land")
    fun naturallyExpandedSettingsHideTheForceLayoutSwitch() {
        SettingsLayoutPreferences.saveForceFull(context, true)
        val screen = openSettings()
        ReflectionHelpers.setField(screen, "settingsCategory", SettingsCategory.DISPLAY)
        ReflectionHelpers.callInstanceMethod<Unit>(screen, "render")
        assertFalse(descendants(screen.window.decorView).filterIsInstance<Switch>().any {
            it.contentDescription == screen.getString(R.string.settings_force_full_settings)
        })
    }

    @Test fun readinessAsksForAnIphoneBeforeWirelessCanConnect() {
        AirPlayPersistence.saveWirelessEnabled(context, true)
        val screen = openSettings()
        // Robolectric has no CarPlay authentication assets, which is a setup error of its own.
        ReflectionHelpers.setField(screen, "setupError", null)
        ReflectionHelpers.callInstanceMethod<Unit>(screen, "render")

        assertTrue(texts(screen).any { it.text == screen.getString(R.string.settings_choose_iphone_title) })
        assertTrue(texts(screen).any { it.text == screen.getString(R.string.settings_choose_iphone_action) })
        assertFalse(texts(screen).any { it.text == screen.getString(R.string.settings_ready_to_connect) })
    }

    @Test fun readinessFollowsTheDefaultConnectionAndOffersToConnect() {
        // Last used was USB, but the driver chose wireless as the default: the card speaks of wireless.
        AirPlayPersistence.saveWirelessEnabled(context, false)
        DiPlayPreferences.saveDefaultConnectionMode(context, DefaultConnectionMode.WIRELESS)
        AirPlayPersistence.saveWirelessHotspotMode(context, WirelessHotspotMode.WIFI_P2P)
        DiPlayPreferences.savePhone(context, "AA:BB:CC:DD:EE:FF", "My iPhone")
        val screen = openSettings()
        ReflectionHelpers.setField(screen, "setupError", null)
        ReflectionHelpers.callInstanceMethod<Unit>(screen, "render")

        val shown = texts(screen).map { it.text.toString() }.toList()
        assertTrue(shown.toString(), screen.getString(R.string.settings_ready_to_connect) in shown)
        assertTrue(shown.toString(), screen.getString(R.string.settings_ready_wireless, "My iPhone") in shown)
        assertFalse(shown.toString(), screen.getString(R.string.settings_ready_usb) in shown)
        assertTrue(shown.toString(), screen.getString(R.string.connect_phone) in shown)
    }

    @Test fun readinessForUsbSaysTheCableStartsCarPlay() {
        DiPlayPreferences.saveDefaultConnectionMode(context, DefaultConnectionMode.USB)
        val screen = openSettings()
        ReflectionHelpers.setField(screen, "setupError", null)
        ReflectionHelpers.callInstanceMethod<Unit>(screen, "render")

        val shown = texts(screen).map { it.text.toString() }.toList()
        assertTrue(shown.toString(), screen.getString(R.string.settings_ready_to_connect) in shown)
        assertTrue(shown.toString(), screen.getString(R.string.settings_ready_usb) in shown)
    }

    @Test fun chosenPhoneWithMissingManualHotspotOffersConnectionSetup() {
        AirPlayPersistence.saveWirelessEnabled(context, true)
        AirPlayPersistence.saveWirelessHotspotMode(context, WirelessHotspotMode.MANUAL)
        DiPlayPreferences.savePhone(context, "AA:BB:CC:DD:EE:FF", "My iPhone")
        val screen = openSettings()
        ReflectionHelpers.setField(screen, "setupError", null)
        ReflectionHelpers.callInstanceMethod<Unit>(screen, "render")

        assertTrue(texts(screen).any { it.text == screen.getString(R.string.setup_needs_attention) })
        assertFalse(texts(screen).any { it.text == screen.getString(R.string.settings_ready_to_connect) })
        texts(screen).single { it.text == screen.getString(R.string.open_connection_setup) }.performClick()
        assertEquals("connection", ReflectionHelpers.getField<String>(screen, "page"))
        screen.onBackPressedDispatcher.onBackPressed()
        assertEquals("settings", ReflectionHelpers.getField<String>(screen, "page"))
    }

    // #965: the CarPlay menu calls this switch HEVC (H.265), and search matches titles only.
    @Test fun searchFindsTheHevcSwitchByItsCodec() {
        val screen = openSettings()
        val index = ReflectionHelpers.callInstanceMethod<List<Any>>(screen, "buildSettingsSearchIndex")
        val results = ReflectionHelpers.callInstanceMethod<List<Any>>(screen, "searchSettings",
            ReflectionHelpers.ClassParameter(List::class.java, index),
            ReflectionHelpers.ClassParameter(String::class.java, "hevc"))
        val hevc = results.single {
            ReflectionHelpers.getField<String>(it, "title") == screen.getString(R.string.efficient_video)
        }

        ReflectionHelpers.callInstanceMethod<Unit>(screen, "openSearchResult",
            ReflectionHelpers.ClassParameter(hevc.javaClass, hevc))

        assertTrue(texts(screen).any { it.text == screen.getString(R.string.efficient_video) })
    }

    @Test fun searchOpensTheCategoryThatOwnsTheSetting() {
        val screen = openSettings()
        val index = ReflectionHelpers.callInstanceMethod<List<Any>>(screen, "buildSettingsSearchIndex")
        val results = ReflectionHelpers.callInstanceMethod<List<Any>>(screen, "searchSettings",
            ReflectionHelpers.ClassParameter(List::class.java, index),
            ReflectionHelpers.ClassParameter(String::class.java, "FRAME rate"))
        val frameRate = results.single {
            ReflectionHelpers.getField<String>(it, "title") == screen.getString(R.string.frame_rate)
        }

        ReflectionHelpers.callInstanceMethod<Unit>(screen, "openSearchResult",
            ReflectionHelpers.ClassParameter(frameRate.javaClass, frameRate))

        assertEquals(SettingsCategory.DISPLAY, ReflectionHelpers.getField<SettingsCategory>(screen, "settingsCategory"))
        assertTrue(texts(screen).any { it.text.startsWith(screen.getString(R.string.frame_rate) + " · ") })
    }

    @Test fun theConnectionPageFoldsUsbAndSearchOpensIt() {
        val screen = openSettings()
        val title = screen.getString(R.string.settings_usb_charging)
        fun usbCharging() = texts(screen).first { it.text.startsWith("$title · ") }
        fun shown(view: View) = generateSequence(view) { it.parent as? View }.all { it.visibility == View.VISIBLE }
        val index = ReflectionHelpers.callInstanceMethod<List<Any>>(screen, "buildSettingsSearchIndex")
        val results = ReflectionHelpers.callInstanceMethod<List<Any>>(screen, "searchSettings",
            ReflectionHelpers.ClassParameter(List::class.java, index),
            ReflectionHelpers.ClassParameter(String::class.java, title))
        val charging = results.single { ReflectionHelpers.getField<String>(it, "title") == title }
        ReflectionHelpers.callInstanceMethod<Unit>(screen, "openSettingsCategory",
            ReflectionHelpers.ClassParameter(SettingsCategory::class.java, SettingsCategory.CONNECTION))
        // Wireless is open, USB folded: its controls are there but hidden.
        assertTrue(shown(texts(screen).first { it.text == screen.getString(R.string.connect_when_iphone_bluetooth_connects) }))
        assertFalse(shown(usbCharging()))

        ReflectionHelpers.callInstanceMethod<Unit>(screen, "openSearchResult",
            ReflectionHelpers.ClassParameter(charging.javaClass, charging))

        assertEquals(SettingsCategory.CONNECTION, ReflectionHelpers.getField<SettingsCategory>(screen, "settingsCategory"))
        assertTrue(shown(usbCharging()))
        // The result is looked up in the page on screen, not in the one the group's opening replaced.
        screen.window.decorView.measure(
            View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(700, View.MeasureSpec.EXACTLY))
        screen.window.decorView.layout(0, 0, 1000, 700)
        shadowOf(Looper.getMainLooper()).idle()
        val scroll = ReflectionHelpers.getField<View>(screen, "rootScroll")
        assertTrue(generateSequence<View>(usbCharging()) { it.parent as? View }.any { it === scroll })
        assertTrue(generateSequence<View>(usbCharging()) { it.parent as? View }.any { it.isPressed })
    }

    @Test fun searchFindsASliderAndOpensItsCategory() {
        val screen = openSettings()
        val index = ReflectionHelpers.callInstanceMethod<List<Any>>(screen, "buildSettingsSearchIndex")
        val results = ReflectionHelpers.callInstanceMethod<List<Any>>(screen, "searchSettings",
            ReflectionHelpers.ClassParameter(List::class.java, index),
            ReflectionHelpers.ClassParameter(String::class.java, "guidance volume"))
        val title = screen.getString(R.string.settings_navigation_attenuation)
        val slider = results.single { ReflectionHelpers.getField<String>(it, "title") == title }

        ReflectionHelpers.callInstanceMethod<Unit>(screen, "openSearchResult",
            ReflectionHelpers.ClassParameter(slider.javaClass, slider))

        assertEquals(SettingsCategory.AUDIO, ReflectionHelpers.getField<SettingsCategory>(screen, "settingsCategory"))
        assertTrue(texts(screen).any { it.text.toString() == title })
    }

    // Android 7.1 and 9 too: the result list once called a PopupWindow method that Android 10 added.
    @Test
    @Config(sdk = [25, 28, 29])
    fun headerSearchBoxListsMatchesAsYouTypeAndOpensTheChosenSetting() {
        val screen = openSettings()
        fun box() = descendants(screen.window.decorView).filterIsInstance<EditText>()
            .single { it.contentDescription == screen.getString(R.string.settings_search) }
        assertTrue(descendants(screen.window.decorView).none { it is EditText })
        descendants(screen.window.decorView).single {
            it.contentDescription == screen.getString(R.string.settings_search)
        }.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(box().hasFocus())

        val editor = box()
        box().setText("FRAME rate")
        shadowOf(Looper.getMainLooper()).idle()

        // Typing and clearing a query must keep the keyboard's original editor.
        assertSame(editor, box())
        box().setText("")
        shadowOf(Looper.getMainLooper()).idle()
        box().setText("FRAME rate")
        shadowOf(Looper.getMainLooper()).idle()
        assertSame(editor, box())
        assertEquals("FRAME rate", box().text.toString())
        assertTrue(box().hasFocus())
        val popup = ReflectionHelpers.getField<PopupWindow>(screen, "settingsSearchPopup")
        assertTrue(popup.isShowing)
        // The list's position is worked out in screen coordinates, so it is laid out in the screen.
        assertTrue(ReflectionHelpers.getField<Boolean>(popup, "mLayoutInScreen"))
        val row = descendants(popup.contentView).first {
            it.isClickable && it.contentDescription?.startsWith(screen.getString(R.string.frame_rate) + ", ") == true
        }
        row.performClick()
        shadowOf(Looper.getMainLooper()).idle()

        assertFalse(popup.isShowing)
        assertEquals(SettingsCategory.DISPLAY, ReflectionHelpers.getField<SettingsCategory>(screen, "settingsCategory"))
        assertTrue(texts(screen).any { it.text.startsWith(screen.getString(R.string.frame_rate) + " · ") })
        assertTrue(descendants(screen.window.decorView).none { it is EditText })
    }

    @Test fun searchFindsTheCarPlaySizeRow() {
        val screen = openSettings()
        descendants(screen.window.decorView).single {
            it.contentDescription == screen.getString(R.string.settings_search)
        }.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        descendants(screen.window.decorView).filterIsInstance<EditText>()
            .single { it.contentDescription == screen.getString(R.string.settings_search) }
            .setText(screen.getString(R.string.carplay_size))
        shadowOf(Looper.getMainLooper()).idle()
        val popup = ReflectionHelpers.getField<PopupWindow>(screen, "settingsSearchPopup")
        assertTrue(descendants(popup.contentView).any {
            it.isClickable && it.contentDescription?.startsWith(screen.getString(R.string.carplay_size) + ", ") == true
        })
    }

    @Test fun backClosesAnOpenSearchBeforeLeavingSettings() {
        val screen = openSettings()
        fun box() = descendants(screen.window.decorView).filterIsInstance<EditText>()
            .single { it.contentDescription == screen.getString(R.string.settings_search) }
        descendants(screen.window.decorView).single {
            it.contentDescription == screen.getString(R.string.settings_search)
        }.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        box().setText("no such setting zz")
        shadowOf(Looper.getMainLooper()).idle()
        val popup = ReflectionHelpers.getField<PopupWindow>(screen, "settingsSearchPopup")
        assertTrue(descendants(popup.contentView).filterIsInstance<TextView>()
            .any { it.text == screen.getString(R.string.settings_search_empty) })

        screen.onBackPressedDispatcher.onBackPressed()

        assertEquals("settings", ReflectionHelpers.getField<String>(screen, "page"))
        assertFalse(popup.isShowing)
        assertTrue(descendants(screen.window.decorView).none { it is EditText })
        screen.onBackPressedDispatcher.onBackPressed()
        assertEquals("home", ReflectionHelpers.getField<String>(screen, "page"))
    }

    @Test fun rebuiltSearchFieldsDoNotLeaveLayoutListenersOnTheWindow() {
        val screen = openSettings()
        descendants(screen.window.decorView).single {
            it.contentDescription == screen.getString(R.string.settings_search)
        }.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        fun globalLayoutListeners(): Int {
            val listeners = ReflectionHelpers.getField<Any?>(screen.window.decorView.viewTreeObserver, "mOnGlobalLayoutListeners")
                ?: return 0
            return ReflectionHelpers.callInstanceMethod<Int>(listeners, "size")
        }
        val before = globalLayoutListeners()
        repeat(5) {
            ReflectionHelpers.callInstanceMethod<Unit>(screen, "render")
            shadowOf(Looper.getMainLooper()).idle()
        }
        assertTrue(descendants(screen.window.decorView).any { it is EditText })
        assertEquals(before, globalLayoutListeners())
    }

    @Test
    @Config(qualifiers = "en-w900dp-h600dp-land")
    fun backCollapsesAnEmptySearchAndFullLayoutKeepsItsExistingLabel() {
        val screen = openSettings()
        val button = descendants(screen.window.decorView).single {
            it.contentDescription == screen.getString(R.string.settings_search)
        }
        assertTrue(button is android.widget.Button)
        assertEquals(screen.getString(R.string.settings_search_hint), (button as TextView).text.toString())
        button.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(descendants(screen.window.decorView).any { it is EditText && it.hasFocus() })
        screen.onBackPressedDispatcher.onBackPressed()
        assertEquals("settings", ReflectionHelpers.getField<String>(screen, "page"))
        assertTrue(descendants(screen.window.decorView).none { it is EditText })
        assertTrue(descendants(screen.window.decorView).single {
            it.contentDescription == screen.getString(R.string.settings_search)
        }.hasFocus())
    }

    @Test
    @Config(qualifiers = "en-w500dp-h400dp-land")
    fun compactSearchUsesAnIconTheSameSizeAsAppearanceAndCollapsesAfterBack() {
        val screen = openSettings()
        fun search() = descendants(screen.window.decorView).single {
            it.contentDescription == screen.getString(R.string.settings_search)
        }
        val appearance = descendants(screen.window.decorView).single { it.tag == "app_appearance_button" }
        assertTrue(search() is android.widget.ImageButton)
        assertEquals(appearance.layoutParams.width, search().layoutParams.width)
        assertEquals(appearance.layoutParams.height, search().layoutParams.height)
        search().performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(search() is EditText)
        screen.onBackPressedDispatcher.onBackPressed()
        assertTrue(search() is android.widget.ImageButton)
        assertEquals("settings", ReflectionHelpers.getField<String>(screen, "page"))
    }

    @Test
    @Config(shadows = [HotspotSearchProbe::class])
    fun hotspotSearchOpensTheSwitchWithoutAnAdbProbe() {
        AirPlayPersistence.saveWirelessHotspotMode(context, WirelessHotspotMode.MANUAL)
        HotspotSearchProbe.workers.clear()
        val screen = openSettings()
        val title = screen.getString(R.string.auto_car_hotspot_title)
        val result = ReflectionHelpers.callInstanceMethod<List<DiPlayActivity.SettingsSearchResult>>(
            screen, "buildSettingsSearchIndex").single { it.title == title }

        assertEquals(SettingsCategory.CONNECTION, result.category)
        assertFalse(texts(screen).any { it.text == title })

        ReflectionHelpers.callInstanceMethod<Unit>(screen, "openSearchResult",
            ReflectionHelpers.ClassParameter(result.javaClass, result))
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue("The hotspot switch must not contact ADB", HotspotSearchProbe.workers.isEmpty())
        assertEquals(SettingsCategory.CONNECTION,
            ReflectionHelpers.getField<SettingsCategory>(screen, "settingsCategory"))
        assertEquals(1, descendants(screen.window.decorView).filterIsInstance<Switch>().count {
            it.contentDescription == title
        })
    }

    @Test
    @Config(shadows = [HotspotSearchProbe::class])
    fun hotspotSearchKeepsTheCarHotspotAudienceGateAndNeedsNoAdb() {
        AirPlayPersistence.saveWirelessHotspotMode(context, WirelessHotspotMode.EXISTING_WIFI)
        HotspotSearchProbe.workers.clear()
        HotspotSearchProbe.entered = CountDownLatch(1)
        val screen = openSettings()
        fun index() = ReflectionHelpers.callInstanceMethod<List<DiPlayActivity.SettingsSearchResult>>(
            screen, "buildSettingsSearchIndex")
        val title = screen.getString(R.string.auto_car_hotspot_title)

        assertFalse(index().any { it.title == title })
        AirPlayPersistence.saveWirelessHotspotMode(context, WirelessHotspotMode.MANUAL)
        // Head units up to Android 10 get the switch through "Modify system settings" access instead of ADB.
        assertEquals(SettingsCategory.CONNECTION, index().single { it.title == title }.category)
        assertTrue(HotspotSearchProbe.workers.isEmpty())
    }

    @Test
    @Config(sdk = [25, 33], shadows = [HotspotSearchProbe::class])
    fun hotspotSwitchStaysHiddenWhereAndroidLetsNoAppStartTethering() {
        AirPlayPersistence.saveWirelessHotspotMode(context, WirelessHotspotMode.MANUAL)
        HotspotSearchProbe.workers.clear()
        HotspotSearchProbe.entered = CountDownLatch(1)
        val screen = openSettings()
        val index = ReflectionHelpers.callInstanceMethod<List<DiPlayActivity.SettingsSearchResult>>(
            screen, "buildSettingsSearchIndex")
        assertFalse(index.any { it.title == screen.getString(R.string.auto_car_hotspot_title) })
    }

    @Test fun cardControlsShareOneHeightAndGap() {
        val screen = openSettings()
        descendants(screen.window.decorView)
            .first { it.contentDescription == screen.getString(R.string.settings_open_category,
                screen.getString(R.string.settings_display)) }
            .performClick()
        val density = screen.resources.displayMetrics.density
        fun dp(value: Int) = Math.round(value * density)
        val scroll = ReflectionHelpers.getField<ScrollView>(screen, "rootScroll")

        val buttons = descendants(scroll).filterIsInstance<android.widget.Button>()
            .filter { it !is Switch && (it.parent as? LinearLayout)?.orientation == LinearLayout.VERTICAL }
            .toList()

        assertTrue(buttons.size >= 4)
        buttons.forEach { button ->
            val lp = button.layoutParams as LinearLayout.LayoutParams
            assertEquals(button.text.toString(), dp(60), lp.height)
            assertEquals(button.text.toString(), 0, lp.topMargin)
            assertTrue(button.text.toString(), lp.bottomMargin in setOf(0, dp(16), dp(12)))
        }
        val page = scroll.getChildAt(0)
        assertFalse(descendants(scroll).any { it.tag == "spacer" && it.parent !== page })
    }

    @Test fun searchNamesOpenTheirOwnCategoryNotACardThatLinksToIt() {
        val screen = openSettings()
        val index = ReflectionHelpers.callInstanceMethod<List<Any>>(screen, "buildSettingsSearchIndex")
        // Vehicle has a card named Experiments that only links there.
        val experiments = index.single { ReflectionHelpers.getField<String>(it, "title") == screen.getString(R.string.settings_experiments) }

        assertEquals(SettingsCategory.EXPERIMENTS, ReflectionHelpers.getField<SettingsCategory>(experiments, "category"))
    }

    @Test fun searchFindsTheFormerAdvancedSettingsOnTheirNewPages() {
        val screen = openSettings()
        val index = ReflectionHelpers.callInstanceMethod<List<Any>>(screen, "buildSettingsSearchIndex")
        fun categoryOf(title: Int) = index.single { ReflectionHelpers.getField<String>(it, "title") == screen.getString(title) }
            .let { ReflectionHelpers.getField<SettingsCategory>(it, "category") }

        assertEquals(SettingsCategory.DISPLAY, categoryOf(R.string.split_screen_areas))
        assertEquals(SettingsCategory.AUDIO, categoryOf(R.string.contrib_audio_home_toggle_audio_focus))
        assertEquals(SettingsCategory.CONNECTION, categoryOf(R.string.car_bluetooth_mode))
        assertEquals(SettingsCategory.CONNECTION, categoryOf(R.string.settings_car_bluetooth))
        // From the menu over CarPlay, gone in 1.13.0.
        for (title in listOf(R.string.black_corner_overlay, R.string.temporary_system_bars)) {
            assertEquals(screen.getString(title), SettingsCategory.DISPLAY, categoryOf(title))
        }
    }

    @Test fun aRowBeforeAButtonKeepsTheGap() {
        val screen = openSettings()
        descendants(screen.window.decorView)
            .first { it.contentDescription == screen.getString(R.string.settings_open_category,
                screen.getString(R.string.settings_vehicle)) }
            .performClick()
        val chooseImage = texts(screen).single { it.text == screen.getString(R.string.choose_image) }
        val card = chooseImage.parent as LinearLayout
        val preview = card.getChildAt(card.indexOfChild(chooseImage) - 1)

        assertEquals(Math.round(12 * screen.resources.displayMetrics.density),
            (preview.layoutParams as LinearLayout.LayoutParams).bottomMargin)
    }

    @Test fun tappingAToggleRowChangesTheSetting() {
        AirPlayPersistence.saveHideTopBar(context, false)
        AirPlayPersistence.saveHideBottomBar(context, false)
        val screen = openSettings()
        val fullScreen = descendants(screen.window.decorView).filterIsInstance<Switch>()
            .single { it.contentDescription == screen.getString(R.string.full_screen) }

        (fullScreen.parent as View).performClick()

        assertTrue(fullScreen.isChecked)
        assertTrue(AirPlayPersistence.loadHideTopBar(context))
    }

    @Test fun compactDetailReturnsToOverviewBeforeLeavingSettings() {
        val screen = openSettings()
        descendants(screen.window.decorView)
            .single { it.contentDescription == screen.getString(R.string.settings_open_category,
                screen.getString(R.string.settings_display)) }
            .performClick()
        assertTrue(texts(screen).any { it.text == screen.getString(R.string.display_and_performance) })

        screen.onBackPressedDispatcher.onBackPressed()

        assertTrue(texts(screen).any { it.text == screen.getString(R.string.settings_quick_settings) })
    }

    @Test fun openingACompactCategoryAlwaysStartsAtTheTop() {
        val screen = openSettings()
        val firstScroll = descendants(screen.window.decorView).filterIsInstance<ScrollView>().single()
        firstScroll.measure(
            View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(700, View.MeasureSpec.EXACTLY),
        )
        firstScroll.layout(0, 0, 600, 700)
        firstScroll.scrollTo(0, 400)
        assertTrue(firstScroll.scrollY > 0)

        descendants(screen.window.decorView)
            .single { it.contentDescription == screen.getString(R.string.settings_open_category,
                screen.getString(R.string.settings_display)) }
            .performClick()

        val detailScroll = descendants(screen.window.decorView).filterIsInstance<ScrollView>().single()
        assertEquals(0, detailScroll.scrollY)
    }

    @Test fun quickFullScreenChangesBothExistingPreferencesTogether() {
        AirPlayPersistence.saveHideTopBar(context, false)
        AirPlayPersistence.saveHideBottomBar(context, false)
        val screen = openSettings()
        val fullScreen = descendants(screen.window.decorView).filterIsInstance<Switch>()
            .single { it.contentDescription == screen.getString(R.string.full_screen) }

        fullScreen.performClick()

        assertTrue(AirPlayPersistence.loadHideTopBar(context))
        assertTrue(AirPlayPersistence.loadHideBottomBar(context))
        assertEquals(true, fullScreen.isChecked)
    }

    @Test fun quickSettingsOfferTheConnectionModeAndGuidanceVolume() {
        AirPlayPersistence.saveAutoStartOnBoot(context, false)
        val screen = openSettings()
        val shown = texts(screen).map { it.text.toString() }.toList()
        assertTrue(shown.toString(), shown.any { it.startsWith(screen.getString(R.string.default_connection_mode) + " · ") })
        assertTrue(shown.toString(), screen.getString(R.string.settings_navigation_attenuation) in shown)
        // Set once: CarPlay's day/night look and the car's GPS stay on their pages.
        assertFalse(shown.toString(), shown.any { it.startsWith(screen.getString(R.string.carplay_night_mode) + " · ") })
        val switches = descendants(screen.window.decorView).filterIsInstance<Switch>().toList()
        assertTrue(switches.none { it.contentDescription == screen.getString(R.string.report_location_to_iphone) })
        val openAfterStart = switches.single { it.contentDescription == screen.getString(R.string.open_after_the_car_starts) }

        // Without the manual car hotspot no ADB is needed, so the switch saves at once.
        openAfterStart.performClick()
        assertTrue(AirPlayPersistence.loadAutoStartOnBoot(context))
    }

    @Test fun systemBackFromConnectionSetupReturnsToConnectionSettings() {
        val screen = openConnectionSetupFromSettings()

        screen.onBackPressedDispatcher.onBackPressed()

        assertEquals("settings", ReflectionHelpers.getField<String>(screen, "page"))
        assertTrue(texts(screen).any { it.text == screen.getString(R.string.connection_setup) })
        assertFalse(texts(screen).any { it.text == screen.getString(R.string.settings_quick_settings) })
    }

    @Test fun toolbarBackFromConnectionSetupReturnsToConnectionSettings() {
        val screen = openConnectionSetupFromSettings()

        texts(screen).single { it.text == screen.getString(R.string.back) }.performClick()

        assertEquals("settings", ReflectionHelpers.getField<String>(screen, "page"))
        assertTrue(texts(screen).any { it.text == screen.getString(R.string.connection_setup) })
    }

    @Test fun connectionSetupOpenedDirectlyStillReturnsHome() {
        val screen = Robolectric.buildActivity(
            DiPlayActivity::class.java,
            Intent(context, DiPlayActivity::class.java).putExtra("page", "connection"),
        ).setup().get().also { activity = it }

        screen.onBackPressedDispatcher.onBackPressed()

        assertEquals("home", ReflectionHelpers.getField<String>(screen, "page"))
    }

    @Test fun displayOpensPictureAdjustments() {
        val screen = openSettings()
        descendants(screen.window.decorView)
            .single { it.contentDescription == screen.getString(R.string.settings_open_category,
                screen.getString(R.string.settings_display)) }
            .performClick()

        assertTrue(texts(screen).any { it.text == screen.getString(R.string.picture_adjustments) })
    }

    @Test fun settingsLiveWhereDriversLookForThem() {
        val screen = openSettings()
        // Plain strings: a "Title · Value" button's text is styled, and a styled text never equals a string.
        fun visibleIn(category: Int): List<String> {
            descendants(screen.window.decorView).first { candidate ->
                candidate.contentDescription == screen.getString(R.string.settings_open_category, screen.getString(category))
            }.performClick()
            return texts(screen).map { it.text.toString() }.toList().also { screen.onBackPressedDispatcher.onBackPressed() }
        }
        fun text(id: Int) = screen.getString(id)

        val display = visibleIn(R.string.settings_display)
        val audio = visibleIn(R.string.audio)
        val vehicle = visibleIn(R.string.settings_vehicle)
        val navigation = visibleIn(R.string.settings_navigation)
        val experiments = visibleIn(R.string.settings_experiments)
        val connection = visibleIn(R.string.connection)

        assertTrue(display.any { it.startsWith(text(R.string.carplay_dock)) })
        // The home-screen icon is how DiPlay shows on the head unit's screen, no longer an experiment.
        assertTrue(text(R.string.settings_launcher_bubble) in display)
        // The owner's choice: the display check sits with the screen settings, not in Diagnostics.
        assertTrue(text(R.string.settings_display_check) in display)
        assertTrue(text(R.string.efficient_video) in display)
        assertFalse(vehicle.any { it.startsWith(text(R.string.carplay_dock)) })

        assertTrue(connection.any { it.startsWith(text(R.string.settings_usb_charging)) })
        assertTrue(audio.any { it.startsWith(text(R.string.settings_navigation_attenuation)) })
        assertTrue(audio.any { it.startsWith(text(R.string.settings_music_buffer_wireless)) })
        assertTrue(audio.any { it.startsWith(text(R.string.settings_music_buffer_wired)) })
        // Experiments live on their own page and nowhere else.
        listOf(R.string.call_echo_cancellation,
            R.string.call_voice_filter, R.string.settings_disable_media_key_audio_focus, R.string.settings_navigation_wheel_volume,
            R.string.settings_external_controller).forEach {
            assertTrue(text(it), text(it) in experiments)
            listOf(display, audio, vehicle, navigation, connection).forEach { page -> assertFalse(text(it), text(it) in page) }
        }
        // Out of Experiments in 1.5.0: both are buttons of Connection's repair card.
        assertTrue(connection.toString(), text(R.string.settings_boot_start_repair_button) in connection)
        assertTrue(connection.toString(), text(R.string.settings_wifi_single_channel_button) in connection)
        assertFalse(text(R.string.boot_start_repair) in experiments)
        assertFalse(text(R.string.settings_wifi_single_channel_title) in experiments)
        // Rarely changed but not experimental: on the page of the driver's goal, and only there. The video
        // settings, buffered music and the dashboard map left Experiments in 1.4.0.
        mapOf(R.string.split_screen_areas to display, R.string.contrib_audio_home_toggle_audio_focus to audio,
            R.string.car_bluetooth_mode_music_off_short to connection,
            R.string.settings_direct_video_output to display, R.string.settings_low_latency_decoder to display,
            R.string.main_buffered_audio to audio, R.string.carplay_map_on_instrument_cluster to navigation,
        ).forEach { (id, home) ->
            assertTrue(text(id), text(id) in home)
            listOf(display, audio, vehicle, navigation, connection, experiments).filter { it !== home }
                .forEach { page -> assertFalse(text(id), text(id) in page) }
        }
        // Next to the decoder setting they tune, and to the music buffer.
        assertTrue(display.indexOf(text(R.string.settings_direct_video_output)) > display.indexOf(text(R.string.efficient_video)))
        assertTrue(audio.indexOf(text(R.string.main_buffered_audio)) >
            audio.indexOfFirst { it.startsWith(text(R.string.settings_music_buffer_wired)) })
        assertTrue(vehicle.any { it.startsWith(text(R.string.settings_gesture_fingers_label) + " · ") })
        assertTrue(text(R.string.car_button_in_carplay) in vehicle)
        assertTrue(text(R.string.wheel_siri_key) in vehicle)
        assertTrue(text(R.string.settings_wheel_keys) in vehicle)
        assertTrue(text(R.string.settings_car_phone_calls_only) in audio)
        assertTrue(display.any { it.startsWith(text(R.string.settings_app_appearance)) })
        assertFalse(audio.any { it.startsWith(text(R.string.settings_app_appearance)) })
        assertFalse(vehicle.any { it.startsWith(text(R.string.settings_app_appearance)) })
        assertFalse(text(R.string.car_button_in_carplay) in display)
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(sdk = [29], qualifiers = "ru-w320dp-h600dp")
    fun theHudWindowFitsANarrowScreen() = verifyHudWindowButtonsFit(looksInOneRow = false)

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(sdk = [29], qualifiers = "ru-w853dp-h480dp-land")
    fun theHudWindowFitsAnExpandedScreenThatIsNotWide() = verifyHudWindowButtonsFit(looksInOneRow = true)

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(sdk = [29], qualifiers = "ru-w1760dp-h656dp-land")
    fun theHudWindowFitsTheCar() = verifyHudWindowButtonsFit(looksInOneRow = true, doneToo = true)

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(sdk = [29], qualifiers = "ar-ldrtl-w320dp-h600dp")
    fun theHudWindowFitsANarrowScreenRightToLeft() = verifyHudWindowButtonsFit(looksInOneRow = false)

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(sdk = [29], qualifiers = "ru-w320dp-h600dp")
    fun theReadoutsWindowFitsANarrowScreen() = verifyReadoutWindowFits(oneRow = false)

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(sdk = [29], qualifiers = "ar-ldrtl-w320dp-h600dp")
    fun theReadoutsWindowFitsANarrowScreenRightToLeft() = verifyReadoutWindowFits(oneRow = false)

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(sdk = [29], qualifiers = "ru-w1760dp-h656dp-land")
    fun theReadoutsWindowFitsTheCar() = verifyReadoutWindowFits(oneRow = true)

    // Room for the buttons in one row, but not with the title.
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(sdk = [29], qualifiers = "ru-w700dp-h600dp")
    fun theReadoutsWindowLeavesRoomForItsTitle() = verifyReadoutWindowFits(oneRow = false)

    private fun verifyReadoutWindowFits(oneRow: Boolean) {
        RuntimeEnvironment.setFontScale(1.3f)
        val screen = openSettings()
        val root = openHudWindow(screen, View.MeasureSpec.AT_MOST)
        val at = buttonsThatFit(root)
        assertEquals(listOf(R.string.settings_hud_window_grid, R.string.settings_hud_info_place_reset, R.string.done)
            .map(screen::getString).toSet(), at.keys)
        assertEquals("$at", oneRow, at.values.distinct().size == 1)
        assertTrue(descendants(root).none { it is SeekBar })
        val title = descendants(root).filterIsInstance<TextView>().single { it.text.toString() == screen.getString(R.string.settings_hud_info) }
        val breaks = (1 until title.layout.lineCount).map { title.text[title.layout.getLineStart(it) - 1] }
        assertTrue("the title has room for its words: $breaks", breaks.all { it == ' ' } && (!oneRow || breaks.isEmpty()))
        saveHudWindow(root, "hud-info-window")
        val page = descendants(root).filterIsInstance<ScrollView>().single()
        if (oneRow) assertEquals("no scrolling, and no empty space", page.getChildAt(0).height, page.height)
    }

    // A line more with the camera's answer would push the sliders away from under the finger.
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(sdk = [29], qualifiers = "ru-w1760dp-h656dp-land")
    fun theHudWindowsSlidersStayWhereTheyAreWhenTheCameraAnswers() = verifySlidersStay()

    // The car's screen with the interface at 150 and 200 %.
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(sdk = [29], qualifiers = "ru-w1173dp-h437dp-land-hdpi")
    fun theHudWindowsSlidersStayOnALargerInterface() = verifySlidersStay()

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(sdk = [29], qualifiers = "en-w880dp-h328dp-land-xhdpi")
    fun theHudWindowsSlidersStayInEnglishToo() = verifySlidersStay()

    private fun verifySlidersStay() {
        AirPlayPersistence.saveClusterMapEnabled(context, true)
        GeelyClusterMap.saveHudMode(context, true)
        val screen = openSettings()
        val glass = HudShot(Bitmap.createBitmap(728, 186, Bitmap.Config.ARGB_8888), HudShot.Scene(null, HudLook.FULL, 100, 50, null, null))
        for (look in HudLook.entries) {
            GeelyClusterMap.saveHudLook(context, look)
            // Where the words begin and where they end, with the first slider of a darkened look under them; by the words.
            val at = mutableMapOf<String, Pair<Int, Int>>()
            for (refuses in listOf(true, false)) {
                var show: (HudShot?) -> Unit = {}
                screen.hudCamera = { app, answer ->
                    show = answer
                    fakeHudCamera(app, answer, FakeHudSource(refuses))
                }
                val root = openHudWindow(screen)
                fun layout() {
                    root.run { measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)); layout(0, 0, width, height) }
                    val words = descendants(root).filterIsInstance<TextView>()
                        .single { it.text.startsWith(screen.getString(R.string.settings_hud_window_drag)) }
                    fun top(view: View) = generateSequence(view) { it.parent as? View }.takeWhile { it !== root }.sumOf { it.top }
                    at[words.text.toString()] = top(words) + words.totalPaddingTop to
                        (descendants(root).filterIsInstance<SeekBar>().firstOrNull()?.let(::top) ?: top(words) + words.height)
                }
                layout()
                shadowOf(Looper.getMainLooper()).idle()
                layout()
                show(glass)
                layout()
                ShadowDialog.getLatestDialog().dismiss()
            }
            assertEquals("$at", 4, at.size)
            assertEquals("$look: $at", 1, at.values.distinct().size)
        }
        // The room is made for the longest words.
        fun length(text: Int) = screen.getString(text).length
        for (text in listOf(R.string.settings_hud_window_taking, R.string.settings_hud_window_shot, R.string.settings_hud_window_drawing))
            assertTrue(length(text) < length(R.string.settings_hud_window_no_adb))
        for (text in listOf(R.string.settings_hud_window_live, R.string.settings_hud_window_no_map, R.string.settings_hud_window_no_info))
            assertTrue(length(text) < length(R.string.settings_hud_window_nothing_there))
    }

    /** Laid out as in a window of the size the settings ask for. */
    private fun openHudWindow(screen: DiPlayActivity, height: Int = View.MeasureSpec.EXACTLY): View {
        ReflectionHelpers.callInstanceMethod<Unit>(screen, "openHudWindowEditor")
        val metrics = screen.resources.displayMetrics
        return ShadowDialog.getLatestDialog().window!!.decorView.apply {
            measure(View.MeasureSpec.makeMeasureSpec((metrics.widthPixels * 0.9f).toInt(), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec((metrics.heightPixels * 0.95f).toInt(), height))
            layout(0, 0, measuredWidth, measuredHeight)
        }
    }

    /** Every button's top in [root] by its text, which has to fit it. */
    private fun buttonsThatFit(root: View): Map<String, Int> {
        val width = root.width
        return descendants(root).filterIsInstance<android.widget.Button>().associate { button ->
            var x = 0
            var y = 0
            var view: View = button
            while (view !== root) {
                x += view.left
                y += view.top
                view = view.parent as View
            }
            val text = button.text.toString()
            assertTrue("$text: $x + ${button.width} of $width", x >= 0 && x + button.width <= width)
            // Only a text wider than the whole window goes on a second line.
            assertTrue(text, button.layout.lineCount == 1 || button.width == (button.parent as View).width)
            assertTrue(text, button.layout.getLineWidth(0) <= button.width - button.paddingLeft - button.paddingRight)
            text to y
        }
    }

    private fun saveHudWindow(root: View, name: String) {
        val folder = System.getenv("DIPLAY_SCREENSHOT_DIR") ?: return
        val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        val file = root.resources.configuration.let { "$name-${it.locales[0].language}-${it.screenWidthDp}.png" }
        Files.newOutputStream(Files.createDirectories(Paths.get(folder)).resolve(file)).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }

    private fun verifyHudWindowButtonsFit(looksInOneRow: Boolean, doneToo: Boolean = false) {
        RuntimeEnvironment.setFontScale(1.3f)
        AirPlayPersistence.saveClusterMapEnabled(context, true)
        GeelyClusterMap.saveHudMode(context, true)
        val screen = openSettings()
        val root = openHudWindow(screen)
        val at = buttonsThatFit(root)
        val looks = listOf(R.string.settings_hud_look_full, R.string.settings_hud_look_dim, R.string.settings_hud_look_route)
            .map { at.getValue(screen.getString(it)) }
        assertEquals("$at", looksInOneRow, looks.distinct().size == 1)
        saveHudWindow(root, "hud-window")
        val done = at.getValue(screen.getString(R.string.done))
        assertEquals("$at", doneToo, at.values.all { it == done })
        assertTrue("$at", at.values.all { it >= done })
        // Where the window scrolls, the button that was pressed stays under the finger.
        fun page() = descendants(root).filterIsInstance<ScrollView>().single()
        val lowest = page().run { getChildAt(0).height - height }
        assertTrue("$lowest", looksInOneRow || lowest > 0)
        for (title in listOf(R.string.settings_hud_window_grid, R.string.settings_hud_look_route)) {
            page().scrollTo(0, 40)
            val before = page()
            val scrolled = before.scrollY
            descendants(root).filterIsInstance<android.widget.Button>().single { it.text.toString() == screen.getString(title) }.performClick()
            assertTrue(page() !== before)
            root.measure(View.MeasureSpec.makeMeasureSpec(root.width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(root.height, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, root.measuredWidth, root.measuredHeight)
            assertEquals(screen.getString(title), scrolled, page().scrollY)
            assertTrue(looksInOneRow || scrolled == 40)
        }
        // "Route only" has the most sliders. In the car they stand in one row, and nothing is left to scroll to.
        saveHudWindow(root, "hud-window-route")
        val sliders = descendants(root).filterIsInstance<SeekBar>().toList()
        assertEquals(3, sliders.size)
        if (doneToo) {
            fun top(view: View) = generateSequence(view) { it.parent as? View }.takeWhile { it !== root }.sumOf { it.top }
            assertEquals("one row", 1, sliders.map(::top).distinct().size)
            assertTrue("all of it in sight", page().run { getChildAt(0).height <= height })
        }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(sdk = [29], qualifiers = "ru-w320dp-h600dp")
    fun theDashboardPicturesFitANarrowScreen() = verifyClusterPlacePictures(beside = false)

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(sdk = [29], qualifiers = "ar-ldrtl-w320dp-h600dp")
    fun theDashboardPicturesFitANarrowScreenRightToLeft() = verifyClusterPlacePictures(beside = false)

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(sdk = [29], qualifiers = "ru-w1760dp-h656dp-land")
    fun theDashboardPicturesFitTheCar() = verifyClusterPlacePictures(beside = true)

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(sdk = [29], qualifiers = "ar-ldrtl-w1760dp-h656dp-land")
    fun theDashboardPicturesFitTheCarRightToLeft() = verifyClusterPlacePictures(beside = true)

    private fun verifyClusterPlacePictures(beside: Boolean) {
        RuntimeEnvironment.setFontScale(1.3f)
        ReflectionHelpers.setStaticField(GeelyClusterMap::class.java, "available", true)
        try {
            AirPlayPersistence.saveClusterMapEnabled(context, true)
            val screen = openSettings()
            ReflectionHelpers.setField(screen, "settingsCategory", SettingsCategory.NAVIGATION)
            ReflectionHelpers.callInstanceMethod<Unit>(screen, "render")
            texts(screen).single { it.text.startsWith("${screen.getString(R.string.settings_cluster_place)} · ") }.performClick()
            val dialog = ShadowAlertDialog.getLatestAlertDialog()
            val root = dialog.window!!.decorView
            val metrics = screen.resources.displayMetrics
            root.measure(View.MeasureSpec.makeMeasureSpec((metrics.widthPixels * if (beside) 0.55f else 0.95f).toInt(), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec((metrics.heightPixels * 0.95f).toInt(), View.MeasureSpec.AT_MOST))
            root.layout(0, 0, root.measuredWidth, root.measuredHeight)
            val list = dialog.listView
            assertEquals("both are there without scrolling", 2, list.childCount)
            assertTrue("${list.getChildAt(1).bottom} of ${list.height}", list.getChildAt(1).bottom <= list.height)
            for (index in 0..1) (list.getChildAt(index) as TextView).let { row ->
                val picture = row.compoundDrawablesRelative[if (beside) 2 else 3]
                assertTrue("${picture.bounds} in ${row.width}x${row.height}", picture.intrinsicWidth < row.width && picture.intrinsicHeight < row.height)
                assertEquals("no word is broken", 1, row.layout.lineCount)
            }
            System.getenv("DIPLAY_SCREENSHOT_DIR")?.let { folder ->
                // The rows only: the dialog around them draws itself in a real window.
                val bitmap = Bitmap.createBitmap(list.width, list.height, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap).apply { drawColor(Color.rgb(20, 30, 45)) }
                for (index in 0..1) list.getChildAt(index).let { row ->
                    val saved = canvas.save()
                    canvas.translate(row.left.toFloat(), row.top.toFloat())
                    row.draw(canvas)
                    canvas.restoreToCount(saved)
                }
                val name = screen.resources.configuration.let { "cluster-place-${it.locales[0].language}-${it.screenWidthDp}.png" }
                Files.newOutputStream(Files.createDirectories(Paths.get(folder)).resolve(name)).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                bitmap.recycle()
            }
        } finally {
            ReflectionHelpers.setStaticField(GeelyClusterMap::class.java, "available", null)
        }
    }

    @Test fun theDashboardAndHudMapsAreNavigationSettingsAndTheirExperimentsFollowTheMap() {
        // Robolectric has no display 2: claim the Geely map can open, as on a Monjaro.
        ReflectionHelpers.setStaticField(GeelyClusterMap::class.java, "available", true)
        try {
            AirPlayPersistence.saveClusterMapEnabled(context, true)
            GeelyClusterMap.saveHudMode(context, false)
            val screen = openSettings()
            fun page(category: SettingsCategory): List<String> {
                ReflectionHelpers.setField(screen, "settingsCategory", category)
                ReflectionHelpers.callInstanceMethod<Unit>(screen, "render")
                return texts(screen).map { it.text.toString() }.toList()
            }
            val map = screen.getString(R.string.carplay_map_on_instrument_cluster)
            // One choice row, "HUD map · Off", since the two HUD switches merged (2026-12-15).
            val hud = screen.getString(R.string.settings_hud_map_open)
            fun List<String>.hudRow() = indexOfFirst { it.startsWith("$hud · ") }
            val music = screen.getString(R.string.settings_cluster_music)
            val navigation = page(SettingsCategory.NAVIGATION)
            // Right under the dashboard map's row (its title, description and "i") and the how-to button, in its own
            // card after Location.
            val mapRow = navigation.indexOf(map)
            assertTrue(navigation.toString(), mapRow >= 0 && navigation.hudRow() in mapRow + 1..mapRow + 4)
            assertEquals("$hud · ${screen.getString(R.string.settings_hud_map_open_off)}", navigation[navigation.hudRow()])
            assertTrue(navigation.indexOf(screen.getString(R.string.settings_dashboard_map_card)) in 0 until mapRow)
            assertFalse(music in navigation)
            SettingsCategory.entries.filter { it != SettingsCategory.NAVIGATION }.forEach {
                val texts = page(it)
                assertFalse(it.name, texts.hudRow() >= 0)
                assertFalse(it.name, map in texts)
            }
            assertFalse(Experiments.all.any { it.key == ExperimentKeys.HUD_MAP || it.key == ExperimentKeys.CLUSTER_MAP })
            // The music and call cards left in 1.5.0 (the car shows both): on no page, map on or off.
            SettingsCategory.entries.forEach { assertFalse(it.name, music in page(it)) }

            ReflectionHelpers.setField(screen, "settingsCategory", SettingsCategory.NAVIGATION)
            ReflectionHelpers.callInstanceMethod<Unit>(screen, "render")
            SessionLogLines.sink = null
            texts(screen).single { it.text.startsWith("$hud · ") }.performClick()
            val dialog = ShadowAlertDialog.getLatestAlertDialog()
            shadowOf(dialog).clickOnItem(GeelyClusterMap.HudOpen.BUTTON.ordinal)
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(GeelyClusterMap.hudMode(context))
            assertEquals(GeelyClusterMap.HudOpen.BUTTON, GeelyClusterMap.hudOpen(context))
            val after = page(SettingsCategory.NAVIGATION)
            assertEquals("$hud · ${screen.getString(R.string.settings_hud_map_open_button)}", after[after.hudRow()])
            assertNull("A setting has no experiment change time", ExperimentLog.changedAt(context, ExperimentKeys.HUD_MAP))
            SessionLogLines.awaitIdle()
            val log = java.io.File(context.filesDir, "logs/diplay.log").readText()
            assertTrue(log, log.contains("Setting hud_map: off → on"))

            // The how-to says where the key opens the map now, and the key's choice changes it.
            fun howTo(): String {
                texts(screen).single { it.text.toString() == screen.getString(R.string.settings_cluster_map_howto) }.performClick()
                return shadowOf(ShadowAlertDialog.getLatestAlertDialog()).message.toString()
            }
            assertTrue(howTo().startsWith(screen.getString(R.string.settings_cluster_map_howto_on_hud)))
            // Each command stands alone on its line, to be copied into MConfig+ whole.
            howTo().lines().let { lines ->
                assertTrue(GeelyClusterMap.STOCK_KEY_COMMAND in lines)
                assertTrue(lines.any { it.endsWith(": " + GeelyClusterMap.ACTION_TOGGLE) })
            }
            val key = screen.getString(R.string.settings_hud_map_key)
            texts(screen).single { it.text.startsWith("$key · ") }.performClick()
            ShadowAlertDialog.getLatestAlertDialog().let {
                shadowOf(it).clickOnItem(1)
                it.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            }
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(GeelyClusterMap.hudKeyMoves(context))
            assertTrue(howTo().startsWith(screen.getString(R.string.settings_cluster_map_howto_moves)))
            GeelyClusterMap.saveHudMode(context, false)
            assertFalse("The key's choice is the HUD's", page(SettingsCategory.NAVIGATION).any { it.startsWith("$key · ") })
            assertTrue(howTo().startsWith(screen.getString(R.string.settings_cluster_map_howto_on_cluster)))
            GeelyClusterMap.saveHudMode(context, true)

            // The HUD map's look, place and size open over the page, on a picture of the windshield.
            fun List<String>.has(title: Int) = any { it.startsWith(screen.getString(title)) }
            val window = screen.getString(R.string.settings_hud_window)
            fun windowRow() = texts(screen).map { it.text.toString() }.single { it.startsWith("$window · ") }
            fun look(look: Int) = screen.getString(look)
            page(SettingsCategory.NAVIGATION).let {
                assertFalse("only in the window", it.has(R.string.settings_hud_look_zoom) || it.has(R.string.settings_hud_look_bright))
                assertFalse(it.has(R.string.settings_cluster_place_width))
            }
            assertEquals("$window · ${look(R.string.settings_hud_look_full)}, 192×96", windowRow())
            // Pictures of the windshield come while the window is open; here the test hands them out.
            val cameras = mutableListOf<FakeHudSource>()
            var showGlass: (HudShot?) -> Unit = {}
            screen.hudCamera = { app, show ->
                showGlass = show
                fakeHudCamera(app, show, FakeHudSource().also { cameras += it })
            }
            texts(screen).single { it.text.startsWith("$window · ") }.performClick()
            var editor = ShadowDialog.getLatestDialog()
            assertTrue(editor.isShowing)
            fun inEditor() = descendants(editor.window!!.decorView)
            fun editorTexts() = inEditor().filterIsInstance<TextView>().map { it.text.toString() }.toList()
            fun preview() = inEditor().filterIsInstance<HudPreview>().single()
            fun placed(at: HudRect) = editorTexts().count {
                it == screen.getString(R.string.settings_hud_window_place, at.x, at.y, at.width, at.height)
            }
            fun press(title: Int) {
                inEditor().filterIsInstance<TextView>().single { it.text.toString() == screen.getString(title) }.performClick()
                shadowOf(Looper.getMainLooper()).idle()
            }
            assertFalse(listOf(R.string.settings_hud_look_cut, R.string.settings_hud_look_zoom, R.string.settings_hud_look_bright)
                .any { editorTexts().has(it) })
            assertEquals(GeelyClusterMap.HUD_DEFAULT, preview().map)
            assertEquals("under the glass, in words", 1, placed(GeelyClusterMap.HUD_DEFAULT))
            assertTrue("the finger moves and sizes the map: it has no sliders", inEditor().filterIsInstance<SeekBar>().none())
            fun hint() = editorTexts().single { it.startsWith(screen.getString(R.string.settings_hud_window_drag)) }
            fun told(vararg parts: Int) = assertEquals(parts.joinToString(" ", transform = screen::getString),
                hint().removePrefix(screen.getString(R.string.settings_hud_window_drag)).trim())
            // Nothing is open on the glass in this test: the driver has to know why it does not follow.
            told(R.string.settings_hud_window_taking, R.string.settings_hud_window_nothing_there)
            shadowOf(Looper.getMainLooper()).idle()
            told(R.string.settings_hud_window_drawing, R.string.settings_hud_window_nothing_there)
            assertEquals("asked once, and it let go of ADB", listOf(1 to 1), cameras.map { it.taken to it.closed })
            val glass = HudShot(Bitmap.createBitmap(728, 186, Bitmap.Config.ARGB_8888), HudShot.Scene(null, HudLook.FULL, 100, 50,
                GeelyHudInfo.DEFAULT, listOf(HudInfoLine("-7°", HudInfoSeverity.ALERT))))
            showGlass(glass)
            assertTrue(preview().shot === glass)
            assertEquals("the readout says what it says on the glass", glass.scene.lines, preview().info)
            told(R.string.settings_hud_window_shot, R.string.settings_hud_window_nothing_there)
            // The temperature and the range go with the finger too, and the reset puts them back.
            preview().onInfoDrag(HudRect(352, 780, 260, 78))
            assertEquals(HudRect(352, 780, 260, 78), GeelyHudInfo.rect(context))
            press(R.string.settings_hud_look_dim)
            assertEquals(HudLook.DIM, GeelyClusterMap.hudLook(context))
            assertEquals("a darkened map has its own window", narrowHudRect(GeelyClusterMap.HUD_DEFAULT), preview().map)
            assertTrue("the picture stays for another look", preview().shot === glass)
            told(R.string.settings_hud_window_light, R.string.settings_hud_window_shot, R.string.settings_hud_window_nothing_there)
            assertEquals(HudRect(352, 780, 260, 78), preview().infoRect)
            assertFalse("only the route has a cut-off", editorTexts().has(R.string.settings_hud_look_cut))
            assertTrue(editorTexts().has(R.string.settings_hud_look_zoom) && editorTexts().has(R.string.settings_hud_look_bright))
            press(R.string.settings_hud_look_route)
            assertTrue(editorTexts().has(R.string.settings_hud_look_cut))
            fun on() = inEditor().filterIsInstance<TextView>().filter { it.isSelected }.map { it.text.toString() }.toSet()
            assertEquals(setOf(look(R.string.settings_hud_look_route), look(R.string.settings_hud_window_grid)), on())
            press(R.string.settings_hud_window_grid)
            assertFalse(preview().grid || GeelyClusterMap.hudGrid(context))
            assertEquals(setOf(look(R.string.settings_hud_look_route)), on())
            // A driver with a remote stays on the button, although the content is built again.
            fun grid() = inEditor().filterIsInstance<TextView>().single { it.text.toString() == look(R.string.settings_hud_window_grid) }
            assertTrue(grid().requestFocus())
            press(R.string.settings_hud_window_grid)
            assertTrue(preview().grid && GeelyClusterMap.hudGrid(context))
            assertTrue(grid().isFocused)
            // The finger saves the window, and the picture and the line under it show the same.
            preview().onDrag(HudRect(304, 780, 208, 120))
            assertEquals(HudRect(304, 780, 208, 120), GeelyClusterMap.hudRect(context))
            assertEquals(1, placed(HudRect(304, 780, 208, 120)))
            assertEquals("the full map keeps its own window", GeelyClusterMap.HUD_DEFAULT, GeelyClusterMap.hudFullRect(context))
            preview().onDrag(HudRect(1900, 780, 208, 120))
            assertEquals("the picture shows what was saved", GeelyClusterMap.hudRect(context), preview().map)
            assertEquals(1, placed(HudRect(1712, 780, 208, 120)))
            preview().onDrag(HudRect(262, 780, 208, 120))
            assertEquals("a place between two steps is shown as it is", 1, placed(HudRect(262, 780, 208, 120)))
            repeat(2) { press(R.string.settings_hud_window_grid) }
            assertEquals("and stays so when the content is built again", 1, placed(HudRect(262, 780, 208, 120)))
            GeelyClusterMap.saveHudZoom(context, 150)
            press(R.string.settings_hud_window_reset)
            assertEquals(narrowHudRect(GeelyClusterMap.HUD_DEFAULT), preview().map)
            assertEquals(1, placed(narrowHudRect(GeelyClusterMap.HUD_DEFAULT)))
            assertEquals(100, preview().zoom)
            assertEquals(GeelyHudInfo.DEFAULT, preview().infoRect)
            assertEquals(GeelyHudInfo.DEFAULT, GeelyHudInfo.rect(context))
            preview().onDrag(HudRect(304, 780, 208, 120))
            // Another screen size or theme: the window is built again for it.
            screen.onConfigurationChanged(Configuration(screen.resources.configuration))
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(editor.isShowing)
            editor = ShadowDialog.getLatestDialog()
            assertTrue(editor.isShowing)
            assertEquals(HudRect(304, 780, 208, 120), preview().map)
            assertEquals("another window, another camera", 2, cameras.size)
            // The schedule turned the theme over, without a word from the system.
            ReflectionHelpers.callInstanceMethod<Unit>(screen, "requestAppearanceRender",
                ReflectionHelpers.ClassParameter(Boolean::class.javaPrimitiveType, false))
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(editor.isShowing)
            editor = ShadowDialog.getLatestDialog()
            assertTrue(editor.isShowing)
            press(R.string.done)
            assertFalse(editor.isShowing)
            assertEquals("and another", 3, cameras.size)
            assertEquals("$window · ${look(R.string.settings_hud_look_route)}, 208×120", windowRow())
            GeelyClusterMap.resetHudRect(context)
            // The search knows what is inside the window and leads to its row, not to the sliders of the map between the dials.
            GeelyClusterMap.saveDialsOn(context, true)
            val index = ReflectionHelpers.callInstanceMethod<List<Any>>(screen, "buildSettingsSearchIndex")
            for (inside in listOf(R.string.settings_hud_look, R.string.settings_hud_look_cut, R.string.settings_hud_look_bright,
                R.string.settings_hud_window_grid)) {
                val result = index.single { ReflectionHelpers.getField<String>(it, "title") == screen.getString(inside) }
                page(SettingsCategory.AUDIO)
                ReflectionHelpers.callInstanceMethod<Unit>(screen, "openSearchResult",
                    ReflectionHelpers.ClassParameter(result.javaClass, result))
                layoutRoot(screen)
                assertTrue(screen.getString(inside), texts(screen).single { it.text.startsWith("$window · ") }.isPressed)
            }
            GeelyClusterMap.saveDialsOn(context, false)
            page(SettingsCategory.NAVIGATION)

            // The map between the dials gets its three sizes and its zoom.
            val place = screen.getString(R.string.settings_cluster_place)
            texts(screen).single { it.text.startsWith("$place · ") }.performClick()
            ShadowAlertDialog.getLatestAlertDialog().let {
                for (option in 0..1) {
                    val row = it.listView.adapter.getView(option, null, it.listView) as TextView
                    val picture = row.compoundDrawablesRelative.let { sides -> sides[2] ?: sides[3] }
                    assertTrue("a picture of what the choice gives", picture is ClusterPicture)
                    // As the list measures it for the dialog's height.
                    row.measure(View.MeasureSpec.makeMeasureSpec(560, View.MeasureSpec.AT_MOST), View.MeasureSpec.UNSPECIFIED)
                    assertEquals("the pictures stand in one column", 560, row.measuredWidth)
                    assertTrue("${row.measuredHeight}", row.measuredHeight > picture.intrinsicHeight)
                }
                shadowOf(it).clickOnItem(1)
                it.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            }
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(GeelyClusterMap.dialsOn(context))
            page(SettingsCategory.NAVIGATION).let {
                assertTrue(it.has(R.string.settings_cluster_place_width) && it.has(R.string.settings_cluster_place_zoom))
            }
            GeelyClusterMap.saveHudMode(context, false)
            page(SettingsCategory.NAVIGATION).let {
                assertFalse("the window is the HUD's", it.has(R.string.settings_hud_window))
                assertTrue(it.has(R.string.settings_cluster_place))
            }
            GeelyClusterMap.saveHudMode(context, true)

            // Without the dashboard map the HUD has no window to take.
            AirPlayPersistence.saveClusterMapEnabled(context, false)
            assertFalse(page(SettingsCategory.NAVIGATION).hudRow() >= 0)
            assertTrue(map in page(SettingsCategory.NAVIGATION))
            assertFalse(music in page(SettingsCategory.EXPERIMENTS))
        } finally {
            ReflectionHelpers.setStaticField(GeelyClusterMap::class.java, "available", null)
        }
    }

    // AGENTS.md: a title with the experimental suffix lives on the Experiments page only, and every such
    // title there is a registered experiment.
    @Test fun experimentalTitlesLiveOnlyOnTheExperimentsPage() {
        AirPlayPersistence.saveWirelessHotspotMode(context, WirelessHotspotMode.MANUAL)
        val screen = openSettings()
        val suffix = " (experimental)"
        val registered = Experiments.all.map { screen.getString(it.title) }.toSet()
        for (category in SettingsCategory.entries) {
            ReflectionHelpers.callInstanceMethod<Unit>(screen, "openSettingsCategory",
                ReflectionHelpers.ClassParameter(SettingsCategory::class.java, category))
            val marked = texts(screen).map { it.text.toString() }.filter { it.endsWith(suffix) }.toList()
            if (category == SettingsCategory.EXPERIMENTS) {
                assertTrue(marked.toString(), marked.isNotEmpty())
                assertEquals(emptyList<String>(), marked.filter { it !in registered })
            } else {
                assertEquals(category.name, emptyList<String>(), marked)
            }
        }
    }

    // A switch shows one short line; a longer explanation opens from its "i" button.
    @Test fun everySwitchDescriptionStaysShort() {
        AirPlayPersistence.saveWirelessHotspotMode(context, WirelessHotspotMode.MANUAL)
        val screen = openSettings()
        val long = mutableListOf<String>()
        for (category in SettingsCategory.entries) {
            ReflectionHelpers.callInstanceMethod<Unit>(screen, "openSettingsCategory",
                ReflectionHelpers.ClassParameter(SettingsCategory::class.java, category))
            for (switch in descendants(screen.window.decorView).filterIsInstance<Switch>()) {
                // Card rows only: a text column with the title and its description, then the switch.
                val column = (switch.parent as? LinearLayout)?.getChildAt(0) as? LinearLayout ?: continue
                val description = (column.getChildAt(1) as? TextView)?.text?.toString() ?: continue
                if (description.length > SHORT_DESCRIPTION_LIMIT) long += "${category.name}: $description"
            }
        }
        assertEquals(emptyList<String>(), long)
    }

    // Overview says how many experiments are on, only when some are, and its row opens their page.
    @Test fun overviewCountsTheExperimentsThatAreOnAndOpensTheirPage() = verifyOverviewExperimentsRow(expanded = false)

    @Test
    @Config(qualifiers = "en-w1000dp-h700dp")
    fun expandedOverviewCountsTheExperimentsThatAreOn() = verifyOverviewExperimentsRow(expanded = true)

    private fun verifyOverviewExperimentsRow(expanded: Boolean) {
        fun row(screen: DiPlayActivity) =
            descendants(screen.window.decorView).singleOrNull { it.tag == DiPlayActivity.OVERVIEW_EXPERIMENTS_ON_TAG }
        val none = openSettings()
        assertEquals(emptyList<Experiment>(), Experiments.enabled(none, CarMake.current(none)))
        // The tiles keep the experiments' strip at the bottom; with none on it only names the page.
        if (expanded) assertEquals(none.getString(R.string.settings_experiments), row(none)!!.contentDescription)
        else assertNull(row(none))
        none.finish()

        AirPlayPersistence.saveCallEchoCancellation(context, true)
        AirPlayPersistence.saveCallVoiceFilter(context, true)
        val screen = openSettings()
        val on = Experiments.enabled(screen, CarMake.current(screen)).size
        assertTrue(on >= 2)
        val text = screen.getString(R.string.settings_overview_experiments_on, on)
        assertTrue(texts(screen).any { it.text == text })
        assertEquals(text, row(screen)!!.contentDescription)
        row(screen)!!.performClick()
        assertEquals(SettingsCategory.EXPERIMENTS, ReflectionHelpers.getField<SettingsCategory>(screen, "settingsCategory"))
    }

    @Test
    @Config(qualifiers = "en-w1000dp-h700dp")
    fun theExperimentsPageCountsWhatIsOnAndTurnsItAllOff() {
        SessionLogLines.sink = null
        AirPlayPersistence.saveCallEchoCancellation(context, true)
        AirPlayPersistence.saveCallVoiceFilter(context, true)
        val screen = openSettings()
        fun badge() = descendants(screen.window.decorView).filterIsInstance<TextView>()
            .singleOrNull { it.tag == DiPlayActivity.EXPERIMENT_COUNT_BADGE_TAG }
        val on = Experiments.enabled(screen, CarMake.current(screen)).size
        assertTrue(on >= 2)
        assertEquals(on.toString(), badge()?.text?.toString())
        ReflectionHelpers.callInstanceMethod<Unit>(screen, "openSettingsCategory",
            ReflectionHelpers.ClassParameter(SettingsCategory::class.java, SettingsCategory.EXPERIMENTS))
        assertTrue(texts(screen).any { it.text == screen.getString(R.string.settings_experiments_enabled, on) })

        texts(screen).single { it.text == screen.getString(R.string.settings_experiments_turn_off_all) }.performClick()
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        assertTrue(shadowOf(dialog).message.contains(screen.getString(R.string.call_echo_cancellation)))
        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(android.os.Looper.getMainLooper()).idle()

        assertFalse(AirPlayPersistence.loadCallEchoCancellation(context))
        assertFalse(AirPlayPersistence.loadCallVoiceFilter(context))
        assertEquals(emptyList<Experiment>(), Experiments.enabled(screen, CarMake.current(screen)))
        assertNull(badge())
        assertTrue(texts(screen).any { it.text == screen.getString(R.string.settings_experiments_enabled, 0) })
        assertTrue(ExperimentLog.changedAt(context, ExperimentKeys.ECHO_CANCELLATION) != null)
        SessionLogLines.awaitIdle()
        val log = java.io.File(context.filesDir, "logs/diplay.log").readText()
        assertTrue(log, log.contains("exp echo_cancellation: on → off (turn off all)"))
    }

    @Test
    @Config(qualifiers = "en-w1000dp-h700dp")
    fun anExperimentSwitchWritesItsChangeToTheSessionLogAndUpdatesTheCount() {
        val lines = java.util.concurrent.CopyOnWriteArrayList<String>()
        SessionLogLines.sink = { lines += it }
        try {
            val screen = openSettings()
            ReflectionHelpers.callInstanceMethod<Unit>(screen, "openSettingsCategory",
                ReflectionHelpers.ClassParameter(SettingsCategory::class.java, SettingsCategory.EXPERIMENTS))
            val before = Experiments.enabled(screen, CarMake.current(screen)).size
            fun view(tag: String) = descendants(screen.window.decorView).single { it.tag == tag }
            assertEquals(before > 0, view(DiPlayActivity.EXPERIMENTS_TURN_OFF_ALL_TAG).isEnabled)
            descendants(screen.window.decorView).filterIsInstance<Switch>()
                .single { it.contentDescription == screen.getString(R.string.settings_external_controller) }
                .performClick()
            assertTrue(AirPlayPersistence.loadExternalController(context))
            // The read of the car's hotspot at launch writes its own line whenever it ends.
            assertEquals(listOf("exp external_controller: off → on"), lines.filter { it.startsWith("exp ") })
            // The page's count, "Turn off all" and the rail badge follow the switch at once.
            assertEquals(screen.getString(R.string.settings_experiments_enabled, before + 1),
                (view(DiPlayActivity.EXPERIMENTS_ENABLED_TAG) as TextView).text.toString())
            assertTrue(view(DiPlayActivity.EXPERIMENTS_TURN_OFF_ALL_TAG).isEnabled)
            assertEquals((before + 1).toString(), (view(DiPlayActivity.EXPERIMENT_COUNT_BADGE_TAG) as TextView).text.toString())
        } finally {
            SessionLogLines.sink = null
        }
    }

    @Test
    @Config(qualifiers = "en-w1000dp-h700dp")
    fun theRailLeavesLanguageToOverview() {
        val screen = openSettings()
        val rail = ReflectionHelpers.getField<ScrollView>(screen, "settingsRailScroll")
        val titles = descendants(rail).mapNotNull { it.contentDescription?.toString() }.toList()
        assertFalse(screen.getString(R.string.settings_open_category, screen.getString(R.string.language_section_title)) in titles)
        val experiments = screen.getString(R.string.settings_open_category, screen.getString(R.string.settings_experiments))
        val diagnostics = screen.getString(R.string.settings_open_category, screen.getString(R.string.diagnostics))
        val about = screen.getString(R.string.settings_open_category, screen.getString(R.string.about))
        assertEquals(titles.indexOf(diagnostics) + 1, titles.indexOf(experiments))
        assertEquals(titles.indexOf(experiments) + 1, titles.indexOf(about))
    }

    @Test fun navigationAttenuationSliderSavesAndUpdatesActiveAudioWithoutReconnect() {
        val screen = openSettings()
        val session = mock(CarPlayController::class.java)
        val sink = mock(AndroidMediaSink::class.java)
        var disconnects = 0
        CarPlayBackgroundSession.store(session, sink, 800, 480, Any(),
            CarPlaySessionDisplay(800, 480, Surface.ROTATION_0, false, false, 800, 480)) { disconnects++ }
        CarPlayBackgroundSession.active = true
        try {
            PendingReconnect.clear()
            ReflectionHelpers.setField(screen, "settingsCategory", SettingsCategory.AUDIO)
            ReflectionHelpers.callInstanceMethod<Unit>(screen, "render")
            val slider = descendants(screen.window.decorView).filterIsInstance<SeekBar>().single()
            assertEquals(20, slider.max)
            assertEquals(20, slider.progress)
            val listener = SeekBar::class.java.getDeclaredField("mOnSeekBarChangeListener")
                .apply { isAccessible = true }.get(slider) as SeekBar.OnSeekBarChangeListener
            slider.progress = 7
            listener.onProgressChanged(slider, 7, true)
            assertEquals(-13, AirPlayPersistence.loadNavigationAudioAttenuationDb(context))
            verify(sink).setNavigationAttenuationDb(-13)
            assertFalse(PendingReconnect.isPending(session))
            assertEquals(0, disconnects)
            assertSame(session, CarPlayBackgroundSession.snapshot()?.controller)
        } finally {
            CarPlayBackgroundSession.clear()
            PendingReconnect.clear()
        }
    }

    @Test @Config(sdk = [29], qualifiers = "ru-w320dp-h600dp")
    fun navigationSliderScreenshotCompactRussianLargeFont() = captureNavigationSlider("compact-ru", 1.3f)

    @Test @Config(sdk = [29], qualifiers = "en-w1000dp-h700dp")
    fun navigationSliderScreenshotExpandedLargeFont() = captureNavigationSlider("expanded-en", 1.3f)

    @Test @Config(sdk = [29], qualifiers = "ar-ldrtl-w320dp-h600dp")
    fun navigationSliderScreenshotCompactArabicRtlLargeFont() = captureNavigationSlider("compact-ar-rtl", 1.3f)

    private fun captureNavigationSlider(name: String, fontScale: Float) {
        RuntimeEnvironment.setFontScale(fontScale)
        val screen = openSettings()
        ReflectionHelpers.setField(screen, "settingsCategory", SettingsCategory.AUDIO)
        ReflectionHelpers.callInstanceMethod<Unit>(screen, "render")
        layoutRoot(screen)
        val slider = descendants(screen.window.decorView).filterIsInstance<SeekBar>().single()
        slider.requestRectangleOnScreen(Rect(0, 0, slider.width, slider.height), true)
        layoutRoot(screen)
        val rectangle = Rect()
        assertTrue("Navigation volume slider should be visible", slider.getGlobalVisibleRect(rectangle))
        assertTrue(rectangle.height() >= slider.height / 2)
        val root = screen.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        try {
            root.draw(Canvas(bitmap))
            val output = Paths.get("build/reports/navigation-audio-ui/$name.png")
            Files.createDirectories(output.parent)
            Files.newOutputStream(output).use { stream ->
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream))
            }
        } finally {
            bitmap.recycle()
        }
    }

    // A map window that opens over other apps without the permission for it is named on Overview, not only in the log.
    @Test fun overviewAsksForTheOverlayPermissionAMapWindowNeeds() {
        AirPlayPersistence.saveClusterMapEnabled(context, true)
        AirPlayPersistence.saveCenterMapOverlay(context, true)
        org.robolectric.shadows.ShadowSettings.setCanDrawOverlays(false)
        val missing = openSettings()
        val text = missing.getString(R.string.settings_attention_map_overlay)
        assertTrue(texts(missing).any { it.text == text })
        missing.finish()

        org.robolectric.shadows.ShadowSettings.setCanDrawOverlays(true)
        val granted = openSettings()
        assertTrue(texts(granted).none { it.text == text })
    }

    // Overview's status card says how the live session runs: link, picture, frame rate and time.
    @Test fun overviewDescribesTheLiveSession() {
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMinutes(13))
        val session = mock(CarPlayController::class.java)
        CarPlayBackgroundSession.store(session, mock(AndroidMediaSink::class.java), 1920, 720, Any(),
            CarPlaySessionDisplay(1920, 720, Surface.ROTATION_0, false, false, 1920, 720)) { it() }
        CarPlayBackgroundSession.kind = CarPlayBackgroundSession.Kind(wireless = true, fps = 60)
        CarPlayBackgroundSession.activeSinceMillis = android.os.SystemClock.elapsedRealtime() - 12 * 60_000L
        CarPlayBackgroundSession.active = true
        try {
            val screen = openSettings()
            // The test build has no CarPlay authentication: without this, the card would report that instead.
            ReflectionHelpers.setField(screen, "setupError", null)
            ReflectionHelpers.callInstanceMethod<Unit>(screen, "render")
            val line = descendants(screen.window.decorView).filterIsInstance<TextView>()
                .single { it.tag == DiPlayActivity.OVERVIEW_SESSION_SUMMARY_TAG }
            assertEquals("Wireless · 1920×720 · 60 fps · 12 min", line.text.toString())

            CarPlayBackgroundSession.active = false
            CarPlayBackgroundSession.activeSinceMillis = 0L
            ReflectionHelpers.callInstanceMethod<Unit>(screen, "render")
            assertTrue(descendants(screen.window.decorView).none { it.tag == DiPlayActivity.OVERVIEW_SESSION_SUMMARY_TAG && it.isShown })
        } finally {
            CarPlayBackgroundSession.clear()
        }
    }

    @Test fun usbChargingIsSavedForTheNextWiredConnectionWithoutDroppingTheSession() {
        AirPlayPersistence.saveWirelessEnabled(context, false)
        val screen = openSettings()
        val session = mock(CarPlayController::class.java)
        var stops = 0
        CarPlayBackgroundSession.store(session, mock(AndroidMediaSink::class.java), 800, 480, Any(),
            CarPlaySessionDisplay(800, 480, Surface.ROTATION_0, false, false, 800, 480)) { stops++ }
        CarPlayBackgroundSession.active = true
        try {
            PendingReconnect.clear()
            ReflectionHelpers.setField(screen, "settingsCategory", SettingsCategory.CONNECTION)
            ReflectionHelpers.callInstanceMethod<Unit>(screen, "render")
            val row = texts(screen).single { it.text.startsWith(screen.getString(R.string.settings_usb_charging)) }
            assertEquals("${screen.getString(R.string.settings_usb_charging)} · ${screen.getString(R.string.settings_usb_charging_normal)}", row.text.toString())
            row.performClick()
            val dialog = ShadowAlertDialog.getLatestAlertDialog()
            assertEquals(screen.getString(R.string.save), dialog.getButton(AlertDialog.BUTTON_POSITIVE).text.toString())
            shadowOf(dialog).clickOnItem(UsbChargingCurrent.entries.indexOf(UsbChargingCurrent.LOW))
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()

            assertEquals(UsbChargingCurrent.LOW, AirPlayPersistence.loadUsbChargingCurrent(context))
            assertTrue(PendingReconnect.isPending(session))
            assertEquals(0, stops)
            assertSame(session, CarPlayBackgroundSession.snapshot()?.controller)
        } finally {
            CarPlayBackgroundSession.clear()
            PendingReconnect.clear()
        }
    }

    @Test
    @Config(sdk = [28, 33])
    fun experimentalCallProcessingIsOptInAndMarksTheActiveSessionForReconnect() {
        assertFalse(AirPlayPersistence.loadCallEchoCancellation(context))
        assertFalse(AirPlayPersistence.loadCallVoiceFilter(context))
        val screen = openSettings()
        val session = mock(CarPlayController::class.java)
        var stops = 0
        CarPlayBackgroundSession.store(session, mock(AndroidMediaSink::class.java), 800, 480, Any(),
            CarPlaySessionDisplay(800, 480, Surface.ROTATION_0, false, false, 800, 480)) { stops++ }
        CarPlayBackgroundSession.active = true
        try {
            ReflectionHelpers.setField(screen, "settingsCategory", SettingsCategory.EXPERIMENTS)
            listOf(R.string.call_echo_cancellation, R.string.call_voice_filter).forEach { title ->
                PendingReconnect.clear()
                ReflectionHelpers.callInstanceMethod<Unit>(screen, "render")
                val setting = descendants(screen.window.decorView).filterIsInstance<Switch>()
                    .single { it.contentDescription == screen.getString(title) }
                assertFalse(setting.isChecked)
                setting.performClick()

                assertTrue(PendingReconnect.isPending(session))
                assertEquals(View.VISIBLE, ReflectionHelpers.getField<View>(screen, "reconnectBar").visibility)
                assertSame(session, CarPlayBackgroundSession.snapshot()?.controller)
                assertEquals(0, stops)
                assertEquals(null, shadowOf(screen).nextStartedActivity)
            }
            assertTrue(AirPlayPersistence.loadCallEchoCancellation(context))
            assertTrue(AirPlayPersistence.loadCallVoiceFilter(context))
        } finally {
            CarPlayBackgroundSession.clear()
            PendingReconnect.clear()
        }
    }

    // 2026-12-27 request: the driver looks the commands up in DiPlay while binding them in MConfig+.
    @Test
    @Config(sdk = [28])
    fun mconfigCommandsAreBehindTheInfoButtonAlsoWhileOff() {
        MConfigCommands.setEnabled(context, false)
        val screen = openSettings()
        ReflectionHelpers.setField(screen, "settingsCategory", SettingsCategory.EXPERIMENTS)
        ReflectionHelpers.callInstanceMethod<Unit>(screen, "render")
        assertFalse(texts(screen).any { it.text.contains(MConfigCommands.SIRI) })
        val summary = texts(screen).single { it.text == screen.getString(R.string.settings_mconfig_commands_short) }
        descendants(summary.parent.parent as View).filterIsInstance<android.widget.ImageButton>().single().performClick()
        val details = shadowOf(ShadowAlertDialog.getLatestAlertDialog()).message.toString()
        assertTrue(ShadowAlertDialog.getLatestAlertDialog().findViewById<TextView>(android.R.id.message).isTextSelectable)
        assertEquals(MConfigCommands.ALL, details.lines().filter { it.startsWith("cp.") }.map { it.substringBefore(" ") })
        ShadowAlertDialog.getLatestAlertDialog().dismiss()
        assertFalse(MConfigCommands.enabled(context))
    }

    @Test
    @Config(sdk = [28, 33])
    fun callAtCallRateIsOptInAndMarksTheActiveSessionForReconnectWithoutDroppingIt() {
        AirPlayPersistence.saveCallAtCallRate(context, false)
        val screen = openSettings()
        val session = mock(CarPlayController::class.java)
        var stops = 0
        CarPlayBackgroundSession.store(session, mock(AndroidMediaSink::class.java), 800, 480, Any(),
            CarPlaySessionDisplay(800, 480, Surface.ROTATION_0, false, false, 800, 480)) { stops++ }
        CarPlayBackgroundSession.active = true
        try {
            ReflectionHelpers.setField(screen, "settingsCategory", SettingsCategory.EXPERIMENTS)
            PendingReconnect.clear()
            ReflectionHelpers.callInstanceMethod<Unit>(screen, "render")
            val setting = descendants(screen.window.decorView).filterIsInstance<Switch>()
                .single { it.contentDescription == screen.getString(R.string.settings_call_at_call_rate) }
            assertFalse(setting.isChecked)

            setting.performClick()

            assertTrue(AirPlayPersistence.loadCallAtCallRate(context))
            assertTrue(PendingReconnect.isPending(session))
            assertEquals(View.VISIBLE, ReflectionHelpers.getField<View>(screen, "reconnectBar").visibility)
            assertSame(session, CarPlayBackgroundSession.snapshot()?.controller)
            assertEquals(0, stops)
        } finally {
            AirPlayPersistence.saveCallAtCallRate(context, false)
            CarPlayBackgroundSession.clear()
            PendingReconnect.clear()
        }
    }

    @Test
    @Config(sdk = [28, 33])
    fun disablingMediaKeyAudioFocusIsOptInAndMarksTheActiveSessionForReconnect() {
        AirPlayPersistence.saveDisableMediaKeyAudioFocus(context, false)
        val screen = openSettings()
        val session = mock(CarPlayController::class.java)
        var stops = 0
        CarPlayBackgroundSession.store(session, mock(AndroidMediaSink::class.java), 800, 480, Any(),
            CarPlaySessionDisplay(800, 480, Surface.ROTATION_0, false, false, 800, 480)) { stops++ }
        CarPlayBackgroundSession.active = true
        try {
            ReflectionHelpers.setField(screen, "settingsCategory", SettingsCategory.EXPERIMENTS)
            PendingReconnect.clear()
            ReflectionHelpers.callInstanceMethod<Unit>(screen, "render")
            val setting = descendants(screen.window.decorView).filterIsInstance<Switch>()
                .single { it.contentDescription == screen.getString(R.string.settings_disable_media_key_audio_focus) }
            assertFalse(setting.isChecked)

            setting.performClick()

            assertTrue(AirPlayPersistence.loadDisableMediaKeyAudioFocus(context))
            assertTrue(PendingReconnect.isPending(session))
            assertEquals(View.VISIBLE, ReflectionHelpers.getField<View>(screen, "reconnectBar").visibility)
            assertSame(session, CarPlayBackgroundSession.snapshot()?.controller)
            assertEquals(0, stops)
            assertEquals(null, shadowOf(screen).nextStartedActivity)
        } finally {
            AirPlayPersistence.saveDisableMediaKeyAudioFocus(context, false)
            CarPlayBackgroundSession.clear()
            PendingReconnect.clear()
        }
    }

    @Test
    @Config(sdk = [28, 33])
    fun theAudioFocusAutoYieldSwitchMarksTheActiveSessionForReconnect() {
        // The sink reads this flag once, when it is built, so the change lands on the next session.
        AirPlayPersistence.saveAudioFocusEnabled(context, true)
        assertTrue(AirPlayPersistence.loadAudioFocusAutoYield(context))
        val screen = openSettings()
        val session = mock(CarPlayController::class.java)
        var stops = 0
        CarPlayBackgroundSession.store(session, mock(AndroidMediaSink::class.java), 800, 480, Any(),
            CarPlaySessionDisplay(800, 480, Surface.ROTATION_0, false, false, 800, 480)) { stops++ }
        CarPlayBackgroundSession.active = true
        try {
            ReflectionHelpers.setField(screen, "settingsCategory", SettingsCategory.AUDIO)
            PendingReconnect.clear()
            ReflectionHelpers.callInstanceMethod<Unit>(screen, "render")
            val setting = descendants(screen.window.decorView).filterIsInstance<Switch>()
                .single { it.contentDescription == screen.getString(R.string.audio_focus_auto_yield) }
            assertTrue(setting.isChecked)
            setting.performClick()

            assertFalse(AirPlayPersistence.loadAudioFocusAutoYield(context))
            assertTrue(PendingReconnect.isPending(session))
            assertEquals(View.VISIBLE, ReflectionHelpers.getField<View>(screen, "reconnectBar").visibility)
            assertSame(session, CarPlayBackgroundSession.snapshot()?.controller)
            assertEquals(0, stops)
            assertEquals(null, shadowOf(screen).nextStartedActivity)
        } finally {
            CarPlayBackgroundSession.clear()
            PendingReconnect.clear()
        }
    }

    @Test
    @Config(sdk = [29], qualifiers = "en-w1000dp-h700dp")
    fun expandedRailStaysOutsideTheScrollingCategory() {
        val screen = openSettings()
        val categoryScroll = ReflectionHelpers.getField<ScrollView>(screen, "rootScroll")
        val railDestination = descendants(screen.window.decorView).first {
            it.contentDescription == screen.getString(R.string.settings_open_category,
                screen.getString(R.string.settings_display)) &&
                descendants(it).filterIsInstance<ImageView>().count() == 1
        }

        assertTrue(texts(screen).any { it.text == screen.getString(R.string.connect_when_diplay_opens) && isInside(it, categoryScroll) })
        assertFalse(isInside(railDestination, categoryScroll))
    }

    @Test
    @Config(sdk = [29], qualifiers = "en-w1000dp-h700dp")
    fun expandedRailUsesAnIconForEveryDestination() {
        val screen = openSettings()
        val rail = ReflectionHelpers.getField<ScrollView>(screen, "settingsRailScroll")
        val destinations = descendants(rail).filter { destination ->
            destination.contentDescription?.startsWith("Open ") == true &&
                destination.contentDescription?.endsWith(" settings") == true &&
                descendants(destination).filterIsInstance<ImageView>().count() == 1
        }.toList()
        // Every category but Language, which Overview links to.
        assertEquals(9, destinations.size)
        destinations.forEach { destination ->
            assertEquals(1, descendants(destination).filterIsInstance<ImageView>().count())
        }
    }

    @Test fun compactOverviewCategoriesHaveIcons() {
        val screen = openSettings()
        listOf(SettingsCategory.CONNECTION, SettingsCategory.DISPLAY, SettingsCategory.AUDIO,
            SettingsCategory.NAVIGATION, SettingsCategory.VEHICLE).forEach { category ->
            val title = ReflectionHelpers.callInstanceMethod<String>(screen, "settingsCategoryTitle",
                ReflectionHelpers.ClassParameter(SettingsCategory::class.java, category))
            val destination = descendants(screen.window.decorView).single {
                it.contentDescription == screen.getString(R.string.settings_open_category, title)
            }
            assertEquals(1, descendants(destination).filterIsInstance<ImageView>().count())
        }
    }

    @Test fun overviewLinksToEveryOtherCategory() {
        val screen = openSettings()
        (SettingsCategory.entries - SettingsCategory.OVERVIEW).forEach { category ->
            val title = ReflectionHelpers.callInstanceMethod<String>(screen, "settingsCategoryTitle",
                ReflectionHelpers.ClassParameter(SettingsCategory::class.java, category))
            assertTrue(category.name, descendants(screen.window.decorView).any {
                it.contentDescription == screen.getString(R.string.settings_open_category, title)
            })
        }
    }

    @Test fun headerActionsShareOneHeight() = assertHeaderActionsShareOneHeight()

    @Test
    @Config(sdk = [29], qualifiers = "en-w400dp-h700dp-port")
    fun compactHeaderActionsShareOneHeight() = assertHeaderActionsShareOneHeight()

    private fun assertHeaderActionsShareOneHeight() {
        val screen = openSettings()
        val appearance = descendants(screen.window.decorView).single { it.tag == "app_appearance_button" }
        val actions = (appearance.parent as ViewGroup).let { header ->
            (0 until header.childCount).map(header::getChildAt)
                .filter { it is android.widget.Button || it is android.widget.ImageButton || it is EditText }
        }
        assertTrue(actions.size >= 3)
        assertEquals(1, actions.map { it.layoutParams.height }.toSet().size)
    }

    @Test fun compactLanguageAndAboutDestinationsWork() {
        verifyLanguageAndAboutDestinations(expanded = false)
    }

    @Test
    @Config(qualifiers = "en-w1000dp-h700dp")
    fun expandedLanguageAndAboutDestinationsWork() {
        verifyLanguageAndAboutDestinations(expanded = true)
    }

    private fun verifyLanguageAndAboutDestinations(expanded: Boolean) {
        val screen = openSettings()
        val categoryScroll = ReflectionHelpers.getField<ScrollView>(screen, "rootScroll")
        // The header has the language button on every layout, beside day and night.
        val header = descendants(screen.window.decorView).single { it.tag == "app_language_button" }
        assertTrue(header.contentDescription.toString().startsWith(screen.getString(R.string.language_app_language)))
        fun open(title: Int) {
            descendants(screen.window.decorView).first {
                it.contentDescription == screen.getString(R.string.settings_open_category, screen.getString(title))
            }.performClick()
        }
        if (expanded) {
            // The side menu lists the rest; Overview no longer repeats Language below quick settings.
            assertFalse(descendants(categoryScroll).any {
                it.contentDescription == screen.getString(R.string.settings_open_category,
                    screen.getString(R.string.language_section_title))
            })
        } else {
            val titles = descendants(categoryScroll).mapNotNull { it.contentDescription?.toString() }.toList()
            val vehicle = screen.getString(R.string.settings_open_category, screen.getString(R.string.settings_vehicle))
            val language = screen.getString(R.string.settings_open_category, screen.getString(R.string.language_section_title))
            val about = screen.getString(R.string.settings_open_category, screen.getString(R.string.about))
            assertEquals(titles.indexOf(vehicle) + 1, titles.indexOf(language))
            assertEquals(titles.indexOf(language) + 1, titles.indexOf(about))
            assertFalse(texts(screen).any { it.text == screen.getString(R.string.language_app_language) })
            open(R.string.language_section_title)
            assertEquals(SettingsCategory.LANGUAGE, ReflectionHelpers.getField<SettingsCategory>(screen, "settingsCategory"))
            assertTrue(texts(screen).any { it.text == screen.getString(R.string.language_hint) })
            assertTrue(texts(screen).any { it.text == screen.getString(R.string.settings_language_summary) })
        }
        ReflectionHelpers.callInstanceMethod<Unit>(screen, "openSettingsCategory",
            ReflectionHelpers.ClassParameter(SettingsCategory::class.java, SettingsCategory.OVERVIEW))
        open(R.string.about)
        assertEquals(SettingsCategory.ABOUT, ReflectionHelpers.getField<SettingsCategory>(screen, "settingsCategory"))
        assertTrue(texts(screen).any { it.text == screen.getString(R.string.carplay_at_home_in_your_car) })
        screen.onBackPressedDispatcher.onBackPressed()
        if (expanded) {
            assertEquals("home", ReflectionHelpers.getField<String>(screen, "page"))
        } else {
            assertEquals("settings", ReflectionHelpers.getField<String>(screen, "page"))
            assertEquals(SettingsCategory.OVERVIEW, ReflectionHelpers.getField<SettingsCategory>(screen, "settingsCategory"))
        }
    }

    @Test
    @Config(sdk = [29], qualifiers = "en-w1000dp-h400dp")
    fun selectingTheBottomRailDestinationKeepsItVisibleAndFocusedOnAShortScreen() {
        val screen = openSettings()
        val density = screen.resources.displayMetrics.density
        fun layout() {
            val root = screen.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
            val width = Math.round(1000 * density)
            val height = Math.round(400 * density)
            root.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
            )
            root.layout(0, 0, width, height)
        }
        fun rail() = ReflectionHelpers.getField<ScrollView>(screen, "settingsRailScroll")
        fun experiments(scroll: ScrollView) = descendants(scroll).single {
            it.contentDescription == screen.getString(R.string.settings_open_category,
                screen.getString(R.string.settings_experiments))
        }
        layout()
        val previousRail = rail()
        previousRail.scrollTo(0, previousRail.getChildAt(0).height)
        assertTrue("This window must require rail scrolling", previousRail.scrollY > 0)
        val destination = experiments(previousRail)
        assertTrue(destination.requestFocus())
        assertTrue(previousRail.hasFocus())

        destination.performClick()
        layout()

        val currentRail = rail()
        val selected = experiments(currentRail)
        assertFalse(previousRail === currentRail)
        assertTrue(selected.isSelected)
        assertTrue("D-pad focus must follow the selected category", selected.isFocused)
        assertTrue(currentRail.scrollY > 0)
        val top = selected.top + currentRail.getChildAt(0).top
        assertTrue("Selected row starts inside the rail viewport", top >= currentRail.scrollY)
        assertTrue("Selected row ends inside the rail viewport",
            top + selected.height <= currentRail.scrollY + currentRail.height)
        assertEquals("Category scrolling remains independent", 0,
            ReflectionHelpers.getField<ScrollView>(screen, "rootScroll").scrollY)
        val railContent = currentRail.getChildAt(0) as ViewGroup
        val railPanel = railContent.getChildAt(0)
        currentRail.scrollTo(0, railContent.height)
        val panelBottom = railContent.top + railPanel.bottom - currentRail.scrollY
        assertEquals("Bottom spacing is reachable inside the scroll content",
            Math.round(12 * density), currentRail.height - panelBottom)
    }

    @Test fun overviewUtilitiesFollowAboutAsSeparateCategoryCards() {
        val screen = openSettings()
        fun categoryCard(category: Int) = descendants(screen.window.decorView).single { candidate ->
            candidate.contentDescription == screen.getString(
                R.string.settings_open_category,
                screen.getString(category),
            ) && descendants(candidate).filterIsInstance<TextView>().count() == 2
        }
        val about = categoryCard(R.string.about)
        val diagnostics = categoryCard(R.string.diagnostics)
        val experiments = categoryCard(R.string.settings_experiments)
        assertSame(about.parent, diagnostics.parent)
        assertSame(diagnostics.parent, experiments.parent)
        val categories = about.parent as LinearLayout
        assertEquals(categories.indexOfChild(about) + 1, categories.indexOfChild(diagnostics))
        assertEquals(categories.indexOfChild(diagnostics) + 1, categories.indexOfChild(experiments))
        val gap = Math.round(16 * screen.resources.displayMetrics.density)
        assertEquals(gap, (diagnostics.layoutParams as LinearLayout.LayoutParams).bottomMargin)
        assertEquals(gap, (experiments.layoutParams as LinearLayout.LayoutParams).bottomMargin)
    }
    @Implements(CarHotspotSetup::class, isInAndroidSdk = false)
    class HotspotSearchProbe {
        @Implementation fun check(context: Context, adb: LocalAdb): LocalAdb.Access {
            workers += Thread.currentThread()
            entered.countDown()
            return LocalAdb.Access.READY
        }

        companion object {
            val workers = CopyOnWriteArrayList<Thread>()
            var entered = CountDownLatch(1)
        }
    }

    // The report is troubleshooting evidence: its way onto a phone starts in Diagnostics and returns there.
    @Test fun diagnosticsOpensThePhonePageAndBackReturnsToDiagnostics() {
        val screen = openSettings()
        descendants(screen.window.decorView).first { candidate ->
            candidate.contentDescription == screen.getString(R.string.settings_open_category, screen.getString(R.string.diagnostics))
        }.performClick()
        texts(screen).first { it.text == screen.getString(R.string.settings_report_on_phone) }.performClick()
        // The phone page, under the name the driver tapped.
        assertTrue(texts(screen).any { it.text == screen.getString(R.string.settings_report_on_phone) })
        assertFalse(texts(screen).any { it.text == screen.getString(R.string.backup_title) })
        assertFalse(texts(screen).any { it.text == screen.getString(R.string.save_diagnostic_report) })
        screen.onBackPressedDispatcher.onBackPressed()
        assertTrue(texts(screen).any { it.text == screen.getString(R.string.save_diagnostic_report) })
    }

    private fun openSettings(): DiPlayActivity = Robolectric.buildActivity(
        DiPlayActivity::class.java,
        Intent(context, DiPlayActivity::class.java).putExtra("page", "settings"),
    ).setup().get().also { screen ->
        activity = screen
        screen.hudCamera = { app, show -> fakeHudCamera(app, show) }
    }

    private fun openConnectionSetupFromSettings(): DiPlayActivity = openSettings().also { screen ->
        descendants(screen.window.decorView)
            .single { it.contentDescription == screen.getString(R.string.settings_open_category,
                screen.getString(R.string.connection)) }
            .performClick()
        texts(screen).single { it.text == screen.getString(R.string.open_connection_setup) }.performClick()
        assertEquals("connection", ReflectionHelpers.getField<String>(screen, "page"))
    }

    private fun layoutRoot(screen: DiPlayActivity) {
        val root = screen.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        val metrics = screen.resources.displayMetrics
        root.measure(
            View.MeasureSpec.makeMeasureSpec(metrics.widthPixels, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(metrics.heightPixels, View.MeasureSpec.EXACTLY),
        )
        root.layout(0, 0, metrics.widthPixels, metrics.heightPixels)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun isInside(view: View, ancestor: View): Boolean =
        generateSequence(view.parent) { it.parent }.any { it === ancestor }

    private fun texts(screen: DiPlayActivity) = descendants(screen.window.decorView).filterIsInstance<TextView>()

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) yieldAll(descendants(view.getChildAt(index)))
    }

    private companion object {
        /** About two lines on a narrow window; [SettingsTranslationsTest] holds the short strings to it too. */
        const val SHORT_DESCRIPTION_LIMIT = 100
    }
}
