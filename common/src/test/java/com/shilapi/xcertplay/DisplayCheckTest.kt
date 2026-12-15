package com.shilapi.xcertplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The display check's reading of `dumpsys display` and its Monjaro roles, without an Android window. */
class DisplayCheckTest {

    @Test fun android11ListsEveryLogicalDisplayWithItsSizeTypeAndOwner() {
        val screens = DisplayCheck.parseDumpsys(ANDROID_11)

        assertEquals(listOf(0, 2), screens.map { it.id })
        val center = screens[0]
        assertEquals("Built-in Screen", center.name)
        assertEquals(1920 to 720, center.width to center.height)
        assertEquals(160, center.densityDpi)
        assertEquals("INTERNAL", center.type)
        assertEquals("ON", center.state)
        assertTrue("FLAG_SECURE" in center.flags)
        val cluster = screens[1]
        assertEquals(1920 to 1080, cluster.width to cluster.height)
        assertEquals("VIRTUAL", cluster.type)
        assertEquals("com.android.emulator.multidisplay", cluster.owner)
        assertEquals(60f, cluster.refreshHz)
    }

    @Test fun android9OrdersTheFieldsDifferentlyAndStillReadsTheSame() {
        val screen = DisplayCheck.parseDumpsys(ANDROID_9).single()

        assertEquals(0, screen.id)
        assertEquals(1920 to 720, screen.width to screen.height)
        assertEquals(160, screen.densityDpi)
        assertEquals("BUILT_IN", screen.type)
        assertEquals("ON", screen.state)
        assertEquals(listOf("FLAG_SECURE", "FLAG_SUPPORTS_PROTECTED_BUFFERS"), screen.flags)
    }

    @Test fun aDisplayDeviceThatNoDisplayUsesIsListedWithoutANumber() {
        val screens = DisplayCheck.parseDumpsys(ANDROID_9 + "\n" + HIDDEN_DEVICE)

        assertEquals(2, screens.size)
        val device = screens[1]
        assertNull(device.id)
        assertEquals("HUD Panel", device.name)
        assertEquals(728 to 190, device.width to device.height)
        // The built-in screen's device is the logical display 0 and is not listed twice.
        assertEquals(1, screens.count { it.name == "Built-in Screen" })
    }

    @Test fun aDeviceJoinedToThePreviousLineIsStillRead() {
        val screens = DisplayCheck.parseDumpsys("    mSupportedColorModes=[0]  $HIDDEN_DEVICE")

        assertEquals("HUD Panel", screens.single().name)
    }

    @Test fun numbersGiveTheCentreAndTheClusterAndNamesGiveTheRest() {
        fun role(id: Int?, name: String) = DisplayCheck.roleOf(DisplayCheck.Screen(id, name, 1920, 720, 160), geely = true)

        assertEquals(DisplayCheck.Role.CENTER, role(0, "Built-in Screen"))
        assertEquals(DisplayCheck.Role.CLUSTER, role(2, "Overlay #2"))
        assertEquals(DisplayCheck.Role.CLUSTER, role(5, "Instrument Cluster"))
        assertEquals(DisplayCheck.Role.PASSENGER, role(3, "Passenger Display"))
        assertEquals(DisplayCheck.Role.PASSENGER, role(4, "co-driver screen"))
        assertEquals(DisplayCheck.Role.HUD, role(null, "HUD Panel"))
        assertEquals(DisplayCheck.Role.HUD, role(2, "Head-up display"))
        // Displays 1 and 3 are Monjaro facts, not Geely ones.
        assertEquals(DisplayCheck.Role.OTHER, role(1, "Overlay #1"))
        assertEquals(DisplayCheck.Role.OTHER, role(3, "Overlay #3"))
        assertEquals(DisplayCheck.Role.HUD, role(8, "display_hud"))
        assertEquals(DisplayCheck.Role.HUD, role(9, "HUD_Display"))
        // "Chud" is not a HUD.
        assertEquals(DisplayCheck.Role.OTHER, role(6, "Chud"))
    }

    @Test fun onAnotherMakeDisplay2IsNotTheClusterByItsNumber() {
        fun role(id: Int, name: String) = DisplayCheck.roleOf(DisplayCheck.Screen(id, name, 1920, 720, 160), geely = false)

        assertEquals(DisplayCheck.Role.CENTER, role(0, "Built-in Screen"))
        assertEquals(DisplayCheck.Role.OTHER, role(2, "HDMI Screen"))
        assertEquals(DisplayCheck.Role.CLUSTER, role(2, "Instrument cluster"))
    }

    @Test fun theActiveModeGivesTheRefreshRate() {
        val line = "    mBaseDisplayInfo=DisplayInfo{\"Built-in Screen\", real 1920 x 720, mode 2, defaultMode 1, " +
            "modes [{id=1, width=1920, height=720, fps=60.0}, {id=2, width=1920, height=720, fps=30.0}], density 160}"

        assertEquals(30f, DisplayCheck.parseDumpsys("    mDisplayId=0\n$line").single().refreshHz)
    }

    @Test fun anOwnerPrintedAsNullIsNoOwner() {
        val screen = DisplayCheck.parseDumpsys(
            "    mDisplayId=4\n    mBaseDisplayInfo=DisplayInfo{\"Virtual\", real 800 x 480, density 160, type VIRTUAL, owner null (uid 1000)}",
        ).single()

        assertNull(screen.owner)
    }

    @Test fun mergingKeepsDumpsysDetailsAndMarksWhatAppsSee() {
        val visible = listOf(
            DisplayCheck.Screen(0, "Built-in Screen", 1920, 720, 160, refreshHz = 59.9f, visibleToApps = true),
            DisplayCheck.Screen(7, "Only apps", 800, 480, 160, visibleToApps = true),
        )
        val dumped = DisplayCheck.parseDumpsys(ANDROID_11)

        val merged = DisplayCheck.merge(visible, dumped)

        assertEquals(listOf(0, 2, 7), merged.map { it.id })
        assertTrue(merged[0].visibleToApps)
        assertEquals(59.9f, merged[0].refreshHz)
        assertEquals("INTERNAL", merged[0].type)
        assertFalse("display 2 is not in the apps' list", merged[1].visibleToApps)
        assertTrue(merged[2].visibleToApps)
    }

    @Test fun theResultSaysHowFarAdbGot() {
        val visible = listOf(DisplayCheck.Screen(0, "Built-in Screen", 1920, 720, 160, visibleToApps = true))
        fun adb(dump: DisplayCheck.Dump) = DisplayCheck.result(visible, dump, geely = true).adb

        assertEquals(DisplayCheck.Adb.OFF, adb(DisplayCheck.Dump(DisplayCheck.Adb.OFF)))
        assertEquals(DisplayCheck.Adb.NOT_APPROVED, adb(DisplayCheck.Dump(DisplayCheck.Adb.NOT_APPROVED)))
        assertEquals(DisplayCheck.Adb.UNREAD, adb(DisplayCheck.Dump(DisplayCheck.Adb.READ, "Can't find service: display")))
        assertEquals(DisplayCheck.Adb.READ, adb(DisplayCheck.Dump(DisplayCheck.Adb.READ, ANDROID_11)))
        // Text that came with a failure is not read.
        assertEquals(1, DisplayCheck.result(visible, DisplayCheck.Dump(DisplayCheck.Adb.UNREACHABLE, ANDROID_11), true).screens.size)
    }

    @Test fun theLogHasAHeaderAndOneLineForEachDisplayButNoUniqueId() {
        val lines = DisplayCheck.logLines(DisplayCheck.result(emptyList(), DisplayCheck.Dump(DisplayCheck.Adb.READ, ANDROID_11), true))

        assertEquals("Display check: adb=read make=geely displays=2", lines[0])
        assertEquals("Display check 1/2: id=0 1920x720 160dpi 60Hz ON INTERNAL hidden role=center \"Built-in Screen\"", lines[1])
        // A virtual display's name could be someone's device: the log keeps its owner, not its name.
        assertEquals("Display check 2/2: id=2 1920x1080 160dpi 60Hz ON VIRTUAL hidden role=cluster " +
            "owner com.android.emulator.multidisplay", lines[2])
        assertFalse(lines.any { "local:" in it || "virtual:" in it })
    }

    @Test fun everyLogLineSurvivesTheRedactorEvenWithAPassengerScreen() {
        val screens = listOf(
            DisplayCheck.Screen(0, "Built-in Screen", 1920, 720, 160, type = "INTERNAL"),
            DisplayCheck.Screen(2, "HDMI Screen", 1920, 1080, 160, type = "EXTERNAL", owner = "com.ecarx.xui.cluster"),
            DisplayCheck.Screen(3, "Passenger Display", 1920, 720, 160, type = "INTERNAL", owner = "com.ecarx.codriver"),
            DisplayCheck.Screen(4, "Password keeper", 800, 480, 160, type = "INTERNAL", owner = "com.example.token"),
            DisplayCheck.Screen(5, "Jane's TV", 1920, 1080, 160, type = "WIFI"),
            DisplayCheck.Screen(6, "Overlay #1", 1920, 720, 160, type = "OVERLAY", owner = "com.android.systemui.very.long.package.name"),
            DisplayCheck.Screen(null, "HUD Panel", 728, 190, 120, type = "BUILT_IN"),
        )
        val lines = DisplayCheck.logLines(DisplayCheck.Result(screens, DisplayCheck.Adb.READ, geely = true))

        assertEquals(8, lines.size)
        for (line in lines) assertEquals(line, DiagnosticRedactor.redact(line))
        assertTrue(lines[3], "role=co_driver" in lines[3] && "\"Passenger Display\"" !in lines[3])
        // The owner stays when only the name is refused.
        assertTrue(lines[3], "owner com.ecarx.codriver" in lines[3])
        assertTrue(lines[4], "Password" !in lines[4] && "token" !in lines[4])
        assertFalse(lines[5], "Jane" in lines[5])
        assertTrue(lines[7], "id=- 728x190" in lines[7] && "role=hud" in lines[7])
    }

    @Test fun aRealMonjaroKx11GetsEveryScreenFromItsNumbers() {
        // What 1.6.2 logged in a Monjaro KX11 (Android 9, head-unit ADB read) on 2026-12-15. The check's numbers
        // showed 1 on the centre screen over DiPlay, 2 on the cluster and 3 on the passenger screen.
        fun hdmi(id: Int, dpi: Int, hz: Float, height: Int = 720) =
            DisplayCheck.Screen(id, "Экран HDMI", 1920, height, dpi, hz, "ON", "HDMI", visibleToApps = true)
        val screens = listOf(
            DisplayCheck.Screen(0, "Встроенный экран", 1920, 720, 160, 60f, "ON", "BUILT_IN", visibleToApps = true),
            hdmi(1, 213, 60f),
            hdmi(2, 320, 30f, height = 1080),
            hdmi(3, 160, 60f),
        )
        val result = DisplayCheck.Result(screens, DisplayCheck.Adb.READ, geely = true, monjaro = true)

        assertEquals(listOf(0), result.withRole(DisplayCheck.Role.CENTER).map { it.id })
        assertEquals(listOf(DisplayCheck.CLUSTER_DISPLAY_ID), result.withRole(DisplayCheck.Role.CLUSTER).map { it.id })
        // The cluster has room for the HUD DiPlay draws below row 720.
        assertTrue(result.withRole(DisplayCheck.Role.CLUSTER).single().height > DisplayCheck.HUD_TOP_ON_CLUSTER)
        assertEquals(listOf(3), result.withRole(DisplayCheck.Role.PASSENGER).map { it.id })
        assertEquals(listOf(1), result.withRole(DisplayCheck.Role.ON_CENTER).map { it.id })
        // The HUD has no display of its own.
        assertTrue(result.withRole(DisplayCheck.Role.HUD).isEmpty())
        assertTrue(result.withRole(DisplayCheck.Role.OTHER).isEmpty())
        assertEquals(listOf(
            "Display check: adb=read make=monjaro displays=4",
            "Display check 1/4: id=0 1920x720 160dpi 60Hz ON BUILT_IN apps role=center \"Встроенный экран\"",
            "Display check 2/4: id=1 1920x720 213dpi 60Hz ON HDMI apps role=on_center",
            "Display check 3/4: id=2 1920x1080 320dpi 30Hz ON HDMI apps role=cluster",
            "Display check 4/4: id=3 1920x720 160dpi 60Hz ON HDMI apps role=co_driver",
        ), DisplayCheck.logLines(result))
        // Another Geely with the same displays: only the centre and the cluster are known.
        val geely = result.copy(monjaro = false)
        assertTrue(geely.withRole(DisplayCheck.Role.PASSENGER).isEmpty())
        assertTrue(geely.withRole(DisplayCheck.Role.ON_CENTER).isEmpty())
        assertTrue(DisplayCheck.logLines(geely)[0], "make=geely" in DisplayCheck.logLines(geely)[0])
    }

    @Test fun aMonjaroIsToldByItsHeadUnitsBuildNames() {
        assertTrue(DisplayCheck.monjaro(listOf("kx11_high", "kx11", "KX11", "msmnile")))
        assertTrue(DisplayCheck.monjaro(listOf(null, "KX11")))
        assertFalse(DisplayCheck.monjaro(listOf("geely_fx11", "msmnile_gvmq", "CS11_A4", "msmnile")))
        assertFalse(DisplayCheck.monjaro(emptyList()))
    }

    @Test fun displays1And3AreMonjaroFactsThatAMadeDisplayOrAnotherCarDoesNotGet() {
        fun role(id: Int, type: String, monjaro: Boolean = true) =
            DisplayCheck.roleOf(DisplayCheck.Screen(id, "Screen", 1920, 720, 160, type = type), geely = true, monjaro = monjaro)

        // Apps alone do not say the type: the number still counts.
        assertEquals(DisplayCheck.Role.PASSENGER, role(3, ""))
        assertEquals(DisplayCheck.Role.ON_CENTER, role(1, "OVERLAY"))
        // A phone's or an app's display can take a free number on a Geely without those screens.
        assertEquals(DisplayCheck.Role.OTHER, role(3, "VIRTUAL"))
        assertEquals(DisplayCheck.Role.OTHER, role(1, "WIFI"))
        // Display 2 is the cluster whatever its type: DiPlay opens its cluster windows there.
        assertEquals(DisplayCheck.Role.CLUSTER, role(2, "VIRTUAL"))
        assertEquals(DisplayCheck.Role.OTHER, role(3, "HDMI", monjaro = false))
        assertEquals(DisplayCheck.Role.OTHER, role(1, "HDMI", monjaro = false))
        // A name still says more than a number.
        assertEquals(DisplayCheck.Role.HUD, DisplayCheck.roleOf(DisplayCheck.Screen(3, "HUD", 728, 190, 120), true, true))
        assertEquals(DisplayCheck.Role.CLUSTER,
            DisplayCheck.roleOf(DisplayCheck.Screen(1, "Instrument cluster", 1920, 720, 160), true, true))
    }

    @Test fun theTypeAppsCanReadIsNamedAsDumpsysNamesIt() {
        assertEquals("BUILT_IN", DisplayCheck.typeName(1, 28))
        assertEquals("HDMI", DisplayCheck.typeName(2, 28))
        assertEquals("INTERNAL", DisplayCheck.typeName(1, 30))
        assertEquals("EXTERNAL", DisplayCheck.typeName(2, 30))
        assertEquals("WIFI", DisplayCheck.typeName(3, 30))
        assertEquals("OVERLAY", DisplayCheck.typeName(4, 28))
        assertEquals("VIRTUAL", DisplayCheck.typeName(5, 30))
        assertEquals("", DisplayCheck.typeName(0, 30))
    }

    private companion object {
        /** `dumpsys display` from an Android 11 emulator with a second display, shortened. */
        val ANDROID_11 = """
            Logical Displays: size=2
              Display 0:
                mDisplayId=0
                mLayerStack=0
                mBaseDisplayInfo=DisplayInfo{"Built-in Screen", displayId 0, FLAG_SECURE, FLAG_SUPPORTS_PROTECTED_BUFFERS, FLAG_TRUSTED, real 1920 x 720, largest app 1920 x 720, smallest app 1920 x 720, appVsyncOff 1000000, presDeadline 16666666, mode 1, defaultMode 1, modes [{id=1, width=1920, height=720, fps=60.000004}], hdrCapabilities HdrCapabilities{mSupportedHdrTypes=[], mMaxLuminance=500.0, mMaxAverageLuminance=500.0, mMinLuminance=0.0}, minimalPostProcessingSupported false, rotation 0, state ON, type INTERNAL, uniqueId "local:8141241408256768", app 1920 x 720, density 160 (160.0 x 160.0) dpi, layerStack 0, colorMode 0, supportedColorModes [0], removeMode 0}
                mOverrideDisplayInfo=DisplayInfo{"Built-in Screen", displayId 0, real 1920 x 720, app 1920 x 672, density 160 (160.0 x 160.0) dpi}
              Display 2:
                mDisplayId=2
                mLayerStack=2
                mBaseDisplayInfo=DisplayInfo{"Emulator 2D Display", displayId 2, FLAG_SHOULD_SHOW_SYSTEM_DECORATIONS, FLAG_TRUSTED, real 1920 x 1080, largest app 1920 x 1080, smallest app 1920 x 1080, appVsyncOff 0, presDeadline 16666666, mode 3, defaultMode 3, modes [{id=3, width=1920, height=1080, fps=60.0}], hdrCapabilities null, minimalPostProcessingSupported false, rotation 0, state ON, type VIRTUAL, uniqueId "virtual:com.android.emulator.multidisplay:1234563", app 1920 x 1080, density 160 (160.0 x 160.0) dpi, layerStack 2, colorMode 0, supportedColorModes [0], deviceProductInfo null, owner com.android.emulator.multidisplay (uid 1000), removeMode 0}
        """.trimIndent()

        /** `dumpsys display` from the Android 9 Monjaro emulator, shortened. */
        val ANDROID_9 = """
            Display Devices: size=1
              DisplayDeviceInfo{"Built-in Screen": uniqueId="local:0", 1920 x 720, modeId 1, defaultModeId 1, density 160, 160.0 x 160.0 dpi, touch INTERNAL, rotation 0, type BUILT_IN, state ON, FLAG_DEFAULT_DISPLAY, FLAG_ROTATES_WITH_CONTENT, FLAG_SECURE, FLAG_SUPPORTS_PROTECTED_BUFFERS}
            Logical Displays: size=1
              Display 0:
                mDisplayId=0
                mBaseDisplayInfo=DisplayInfo{"Built-in Screen", uniqueId "local:0", app 1920 x 720, real 1920 x 720, largest app 1920 x 720, smallest app 1920 x 720, mode 1, defaultMode 1, modes [{id=1, width=1920, height=720, fps=60.000004}], colorMode -1, supportedColorModes [-1], hdrCapabilities android.view.Display${'$'}HdrCapabilities@40f16308, rotation 0, density 160 (160.0 x 160.0) dpi, layerStack 0, appVsyncOff 1000000, presDeadline 16666666, type BUILT_IN, state ON, FLAG_SECURE, FLAG_SUPPORTS_PROTECTED_BUFFERS, removeMode 0}
        """.trimIndent()

        /** A made-up device that no logical display uses. */
        const val HIDDEN_DEVICE = """DisplayDeviceInfo{"HUD Panel": uniqueId="local:42", 728 x 190, modeId 1, density 120, 120.0 x 120.0 dpi, type BUILT_IN, state ON}"""
    }
}
