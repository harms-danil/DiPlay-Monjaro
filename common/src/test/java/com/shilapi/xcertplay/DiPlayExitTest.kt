package com.shilapi.xcertplay

import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DiPlayExitTest {
    @Test fun clearingTheCacheKeepsTheDirectoryAndRemovesEverythingInIt() {
        val cache = Files.createTempDirectory("diplay-cache").toFile()
        cache.resolve("update/abc").mkdirs()
        cache.resolve("update/abc/DiPlay.apk").writeText("apk")
        cache.resolve("loose.tmp").writeText("x")

        assertEquals(2, DiPlayExit.clear(cache))

        assertTrue(cache.isDirectory)
        assertTrue(cache.listFiles()!!.isEmpty())
        cache.delete()
    }

    @Test fun aMissingDirectoryClearsNothing() {
        val missing = Files.createTempDirectory("diplay-gone").toFile().also { it.delete() }
        assertEquals(0, DiPlayExit.clear(missing))
    }
}
