package com.shilapi.xcertplay

import android.content.ComponentName
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import org.robolectric.RuntimeEnvironment
import com.geely.lib.oneosapi.input.IInputManager
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSystemProperties
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class HeadUnitServiceProbeTest {
    private val context get() = RuntimeEnvironment.getApplication()

    @Test
    fun describesAnAidlInterfaceWithItsTransactionCodes() {
        val lines = HeadUnitServiceProbe.describe(IInputManager.Stub::class.java)

        assertEquals("aidl com.geely.lib.oneosapi.input.IInputManager descriptor=com.geely.lib.oneosapi.input.IInputManager", lines[0])
        assertEquals(
            "    codes interceptKeyCode=1 releaseKeyCode=2 registerListener=3 unregisterListener=4 getControlIndex=5",
            lines[1],
        )
        assertTrue(lines.toString(), "    registerListener(com.geely.lib.oneosapi.input.IInputListener,java.lang.String,[I):void" in lines)
    }

    @Test
    fun saysWhenTheHeadUnitIsNotGeely() {
        assertEquals(
            "--- Head-unit services (volume knob, launcher music card) ---\nnot a Geely/ECARX head unit",
            HeadUnitServiceProbe.report(context),
        )
    }

    @Test
    fun neverWaitsForABindOnTheMainThread() {
        assertEquals(
            "skipped on the main thread",
            HeadUnitServiceProbe.boundDescriptor(context, ComponentName(HeadUnitServiceProbe.INPUT_PACKAGE, "x.Service")),
        )
    }

    @Test
    fun saysWhyClassesOfAMissingPackageCannotBeRead() {
        val lines = HeadUnitServiceProbe.aidlInterfaces(context, "absent.package", "/nonexistent.apk")

        assertEquals(listOf("code not loadable: NameNotFoundException"), lines)
    }

    // On Android 9 a system app's code sits in the oat folder next to its APK, or in the Dalvik cache.
    @Test
    fun zipsCompiledCodeBeforeTheApk() {
        val root = Files.createTempDirectory("probe").toFile()
        try {
            val folder = File(root, "system/app/Input").apply { mkdirs() }
            val apk = File(folder, "Input.apk").apply { writeText("apk") }
            File(folder, "oat/arm64").mkdirs()
            File(folder, "oat/arm64/Input.vdex").writeText("vdex")
            File(folder, "oat/arm64/Input.odex").writeText("odex")
            val cache = File(root, "dalvik-cache/arm64").apply { mkdirs() }
            val cached = File(cache, apk.path.trimStart('/').replace('/', '@') + "@classes.vdex").apply { writeText("cached") }

            val files = HeadUnitServiceProbe.codeFiles(apk.path, emptyList(), File(root, "dalvik-cache"))

            assertEquals(
                listOf(File(folder, "oat/arm64/Input.odex"), File(folder, "oat/arm64/Input.vdex"), cached, apk).map { it.path },
                files.map { it.path },
            )
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun offersNoButtonServiceFilesOffAGeelyHeadUnit() {
        assertFalse(HeadUnitServiceProbe.codeAvailable(context))
        assertNull(HeadUnitServiceProbe.codeArchive(context))
    }

    @Test
    fun zipsFilesUntilTheLimitAndSaysWhatWasLeftOut() {
        val root = Files.createTempDirectory("probe-zip").toFile()
        try {
            val vdex = File(root, "oat/arm64/Input.vdex").apply { parentFile!!.mkdirs(); writeBytes(ByteArray(6) { 1 }) }
            val apk = File(root, "Input.apk").apply { writeBytes(ByteArray(6) { 2 }) }
            val missing = File(root, "Gone.apk")

            val zip = HeadUnitServiceProbe.zip(listOf(vdex, missing, apk), StringBuilder("package=x\n"), limit = 10)

            val entries = java.util.zip.ZipInputStream(zip.inputStream()).use { input ->
                generateSequence { input.nextEntry }.associate { it.name to input.readBytes() }
            }
            assertEquals(listOf(vdex.path.trimStart('/'), "manifest.txt"), entries.keys.toList())
            assertTrue(ByteArray(6) { 1 }.contentEquals(entries.getValue(vdex.path.trimStart('/'))))
            assertEquals(
                "package=x\nadded ${vdex.path} 6 bytes\nunreadable ${missing.path}\n" +
                    "left out ${apk.path} 6 bytes: over the size limit\n",
                entries.getValue("manifest.txt").toString(Charsets.UTF_8),
            )
        } finally {
            root.deleteRecursively()
        }
    }

    // A debuggable build on a Geely preview stands in for the Monjaro, which has the button service.
    @Test
    fun zipsTheButtonServiceFilesThroughTheCacheAndLeavesNoFileBehind() {
        val root = Files.createTempDirectory("probe-archive").toFile()
        try {
            val apk = File(root, "Input.apk").apply { writeText("apk") }
            val vdex = File(root, "oat/arm64/Input.vdex").apply { parentFile!!.mkdirs(); writeText("vdex") }
            shadowOf(context.packageManager).installPackage(PackageInfo().apply {
                packageName = HeadUnitServiceProbe.INPUT_PACKAGE
                versionName = "1.2"
                applicationInfo = ApplicationInfo().apply {
                    packageName = HeadUnitServiceProbe.INPUT_PACKAGE
                    sourceDir = apk.path
                }
            })
            context.applicationInfo.flags = context.applicationInfo.flags or ApplicationInfo.FLAG_DEBUGGABLE
            ShadowSystemProperties.override("debug.diplay.head_unit", "geely")

            assertTrue(HeadUnitServiceProbe.codeAvailable(context))
            val zip = HeadUnitServiceProbe.codeArchive(context)!!

            val entries = java.util.zip.ZipInputStream(zip.inputStream()).use { input ->
                generateSequence { input.nextEntry }.associate { it.name to input.readBytes().toString(Charsets.UTF_8) }
            }
            assertEquals(listOf(vdex.path.trimStart('/'), apk.path.trimStart('/'), "manifest.txt"), entries.keys.toList())
            assertEquals("vdex", entries.getValue(vdex.path.trimStart('/')))
            assertTrue(entries.getValue("manifest.txt"), entries.getValue("manifest.txt")
                .startsWith("package=${HeadUnitServiceProbe.INPUT_PACKAGE} version=1.2 "))
            assertEquals(emptyList<String>(), context.cacheDir.list().orEmpty().filter { it.startsWith("head-unit-code") })
        } finally {
            ShadowSystemProperties.reset()
            root.deleteRecursively()
        }
    }
}
