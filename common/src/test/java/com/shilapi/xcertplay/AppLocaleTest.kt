package com.shilapi.xcertplay

import android.app.LocaleManager
import android.content.Context
import android.os.LocaleList
import android.view.View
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
class AppLocaleTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val manager get() = context.getSystemService(LocaleManager::class.java)
    private val prefs get() = context.getSharedPreferences("diplay", Context.MODE_PRIVATE)

    /** Languages that earlier builds offered and this one no longer ships. */
    private val removedLanguages = listOf("ar", "zh", "zh-TW", "es", "uk", "ja", "ko", "it", "tr")

    @Test fun onlySystemDefaultEnglishAndRussianAreOffered() {
        assertEquals(listOf(AppLocale.SYSTEM, AppLocale.ENGLISH, AppLocale.RUSSIAN), AppLocale.ALL)
        assertEquals("English", AppLocale.displayName(context, AppLocale.ENGLISH))
        assertEquals("Русский", AppLocale.displayName(context, AppLocale.RUSSIAN))
        assertEquals("System default", AppLocale.displayName(context, AppLocale.SYSTEM))
    }

    @Test fun pickerAndSystemSettingsShareTheSamePreference() {
        AppLocale.save(context, AppLocale.RUSSIAN)
        assertEquals("ru", manager.applicationLocales.toLanguageTags())
        manager.applicationLocales = LocaleList.forLanguageTags("en")
        assertEquals(AppLocale.ENGLISH, AppLocale.preference(context))
        assertSame(context, AppLocale.wrap(context))
        AppLocale.save(context, AppLocale.SYSTEM)
        assertTrue(manager.applicationLocales.isEmpty)
        assertEquals(AppLocale.SYSTEM, AppLocale.preference(context))
    }

    @Test fun oldPreferenceMigratesOnceAndCannotOverrideLaterSystemChanges() {
        prefs.edit().putString("app_language", "ru").commit()
        AppLocale.wrap(context)
        assertEquals("ru", manager.applicationLocales.toLanguageTags())
        manager.applicationLocales = LocaleList.getEmptyLocaleList()
        AppLocale.wrap(context)
        assertEquals(AppLocale.SYSTEM, AppLocale.preference(context))
    }

    @Test fun existingSystemChoiceWinsOverLegacyPreference() {
        prefs.edit().putString("app_language", "ru").commit()
        manager.applicationLocales = LocaleList.forLanguageTags("en")
        AppLocale.wrap(context)
        assertEquals(AppLocale.ENGLISH, AppLocale.preference(context))
        assertEquals("en", manager.applicationLocales.toLanguageTags())
    }

    @Test fun regionalVariantsOfASupportedLanguageAreRecognized() {
        for ((tag, language) in listOf("ru-RU" to AppLocale.RUSSIAN, "ru-KZ" to AppLocale.RUSSIAN,
                "en-GB" to AppLocale.ENGLISH, "en-US" to AppLocale.ENGLISH)) {
            manager.applicationLocales = LocaleList.forLanguageTags(tag)
            assertEquals(tag, language, AppLocale.preference(context))
            AppLocale.wrap(context)
            assertEquals(tag, tag, manager.applicationLocales.toLanguageTags())
        }
    }

    @Test fun russianIsSelectableOnAndroid13() {
        AppLocale.save(context, AppLocale.RUSSIAN)
        assertEquals("ru", manager.applicationLocales.toLanguageTags())
        assertEquals(AppLocale.RUSSIAN, AppLocale.preference(context))
        assertSame(context, AppLocale.wrap(context))
        assertEquals("ru", manager.applicationLocales.toLanguageTags())
        AppLocale.save(context, AppLocale.SYSTEM)
        assertTrue(manager.applicationLocales.isEmpty)
    }

    @Test @Config(sdk = [28, 32])
    fun olderAndroidWrapsRussianAndReturnsToSystemWithoutChangingGlobalResources() {
        val original = context.resources.configuration.locales.toLanguageTags()
        AppLocale.save(context, AppLocale.RUSSIAN)
        val wrapped = AppLocale.wrap(context)
        assertEquals(Locale("ru"), wrapped.resources.configuration.locales[0])
        assertEquals("Язык приложения", wrapped.getString(R.string.language_app_language))
        assertEquals(View.LAYOUT_DIRECTION_LTR, wrapped.resources.configuration.layoutDirection)
        assertEquals(AppLocale.RUSSIAN, AppLocale.preference(context))
        assertEquals(original, context.resources.configuration.locales.toLanguageTags())
        AppLocale.save(context, AppLocale.SYSTEM)
        assertSame(context, AppLocale.wrap(context))
    }

    @Test fun aRemovedLanguageChosenEarlierFallsBackToSystemDefaultOnAndroid13() {
        for (tag in removedLanguages + listOf("zh-Hant-HK", "ar-SA")) {
            manager.applicationLocales = LocaleList.forLanguageTags(tag)
            assertEquals(tag, AppLocale.SYSTEM, AppLocale.preference(context))
            assertSame(context, AppLocale.wrap(context))
            assertTrue(tag, manager.applicationLocales.isEmpty)
            assertEquals(tag, AppLocale.SYSTEM, AppLocale.preference(context))
        }
    }

    @Test fun aRemovedLanguageSavedBeforeAndroid13IsNotMigrated() {
        for (language in removedLanguages) {
            prefs.edit().clear().putString("app_language", language).commit()
            AppLocale.wrap(context)
            assertTrue(language, manager.applicationLocales.isEmpty)
            assertFalse(language, prefs.contains("app_language"))
            assertEquals(language, AppLocale.SYSTEM, AppLocale.preference(context))
        }
    }

    @Test @Config(sdk = [28, 32])
    fun aRemovedLanguageSavedOnOlderAndroidFallsBackToSystemDefault() {
        for (language in removedLanguages) {
            prefs.edit().putString("app_language", language).commit()
            assertEquals(language, AppLocale.SYSTEM, AppLocale.preference(context))
            assertSame(language, context, AppLocale.wrap(context))
            assertFalse(language, prefs.contains("app_language"))
            assertEquals(language, AppLocale.SYSTEM, AppLocale.preference(context))
        }
    }

    @Test @Config(sdk = [28, 32])
    fun systemRussianResolvesRussianResourcesWithoutAnOverride() {
        AppLocale.save(context, AppLocale.SYSTEM)
        for (tag in listOf("ru", "ru-RU", "ru-KZ")) {
            val systemContext = systemContext(tag)
            assertSame(systemContext, AppLocale.wrap(systemContext))
            assertEquals(tag, "Язык приложения", systemContext.getString(R.string.language_app_language))
        }
    }

    @Test @Config(sdk = [28, 32])
    fun systemLanguageWithoutATranslationFallsBackToEnglish() {
        AppLocale.save(context, AppLocale.SYSTEM)
        for (tag in listOf("ar", "zh-TW", "ja", "uk")) {
            val systemContext = systemContext(tag)
            assertSame(systemContext, AppLocale.wrap(systemContext))
            assertEquals(tag, "App language", systemContext.getString(R.string.language_app_language))
        }
    }

    private fun systemContext(tag: String) = context.createConfigurationContext(
        android.content.res.Configuration(context.resources.configuration).apply {
            setLocale(Locale.forLanguageTag(tag))
        },
    )
}
