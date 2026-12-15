package com.shilapi.xcertplay

import org.junit.Assert.assertEquals
import org.junit.Test

class AppBuildTest {
    @Test
    fun namesVersionCodeAndShortCommit() {
        assertEquals("version=1.4.3-geely code=1040003 commit=0123abcd",
            AppBuild.line("1.4.3-geely", "1040003", "0123abcd4567ef"))
    }

    @Test
    fun missingPartsReadUnknown() {
        assertEquals("version=unknown code=unknown commit=unknown", AppBuild.line(null, "unknown", "  "))
    }
}
