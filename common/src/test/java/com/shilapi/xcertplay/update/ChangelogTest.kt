package com.shilapi.xcertplay.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class ChangelogTest {
    @Test fun sectionsKeepTheirNumberDateAndText() {
        val versions = Changelog.parse("""
            |Not a version yet
            |# DiPlay 1.9.0 — 2026-12-24
            |
            |Summary.
            |
            |- One
            |## Part
            |- Two
            |
            |# DiPlay 1.8.1
            |- Three
            |# Source reset — 2026-09-25
            |- Not DiPlay's
        """.trimMargin())
        assertEquals(listOf(
            Changelog.Version("1.9.0", "2026-12-24", "Summary.\n\n- One\n## Part\n- Two"),
            Changelog.Version("1.8.1", "", "- Three"),
        ), versions)
        assertEquals(emptyList<Changelog.Version>(), Changelog.parse(""))
        assertEquals(1, Changelog.parse("# DiPlay 1.1\n- a\n# DiPlay 1.0\n- b", limit = 1).size)
    }

    /** The build packs the repository's own file, and each version shown has a date and a text. */
    @Test fun theBuildCarriesTheRealList() {
        val versions = Changelog.load(RuntimeEnvironment.getApplication())
        assertEquals(10, versions.size)
        assertTrue(versions.toString(), versions.all { it.date.isNotEmpty() && it.notes.isNotEmpty() })
    }
}
