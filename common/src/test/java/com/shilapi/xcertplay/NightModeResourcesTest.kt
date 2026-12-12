package com.shilapi.xcertplay

import android.content.res.Configuration
import com.shilapi.xcertplay.host.R
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], manifest = Config.NONE)
class NightModeResourcesTest {
    private fun context(tag: String) = RuntimeEnvironment.getApplication().let { base ->
        base.createConfigurationContext(Configuration(base.resources.configuration).apply {
            setLocale(Locale.forLanguageTag(tag))
        })
    }

    @Test fun customSettingsFollowEverySupportedResourceLocale() {
        val expected = mapOf("en" to "Transition delay", "ru" to "Задержка переключения")
        for ((tag, title) in expected) {
            val c = context(tag)
            assertEquals(tag, title, c.getString(R.string.ambient_delay_title))
            assertFalse(c.getString(R.string.carplay_night_time_note).isBlank())
            assertTrue(c.getString(R.string.ambient_light_threshold_summary, 30).endsWith(" lux"))
            assertFalse(c.getString(R.string.ambient_delay_title).contains("("))
        }
    }

    @Test fun aLanguageWithoutTranslationsShowsEnglishThroughout() {
        val english = context("en")
        // No partial override: an untranslated system language falls back to English for every string.
        for (tag in listOf("zh-TW", "ar")) {
            val c = context(tag)
            assertEquals(tag, english.getString(R.string.resolution), c.getString(R.string.resolution))
            assertEquals(tag, "Transition delay", c.getString(R.string.ambient_delay_title))
        }
        assertEquals("Transition delay", english.getString(R.string.ambient_delay_title))
        assertEquals("2 s", english.getString(R.string.ambient_delay_summary, 2))
    }
}
