package com.shilapi.xcertplay

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.util.DisplayMetrics
import android.view.Display
import java.util.Locale

/**
 * The display check on the Display settings page: every screen the head unit has, and which Monjaro screen each
 * one is. Android lists to apps only the displays they may use; with head-unit ADB, `dumpsys display` adds the
 * private ones and the display devices that have no display number.
 */
internal object DisplayCheck {
    /** A Monjaro screen. On a Geely the HUD has no display of its own: it is part of the cluster's display. */
    enum class Role(val logName: String) {
        CENTER("center"),
        CLUSTER("cluster"),
        // Not "passenger": DiagnosticRedactor drops every line with "pass" in it.
        PASSENGER("co_driver"),
        HUD("hud"),
        /** Not a screen of its own: a Monjaro lays this display over the centre screen's picture. */
        ON_CENTER("on_center"),
        OTHER("other"),
    }

    /** One display. [id] is null for a display device without a display number (dumpsys only). */
    data class Screen(
        val id: Int?,
        val name: String,
        val width: Int,
        val height: Int,
        val densityDpi: Int,
        val refreshHz: Float? = null,
        val state: String = "",
        val type: String = "",
        val flags: List<String> = emptyList(),
        val owner: String? = null,
        val uniqueId: String? = null,
        val visibleToApps: Boolean = false,
    )

    /** How far `dumpsys display` over head-unit ADB got. */
    enum class Adb(val logName: String) {
        OFF("off"),
        NOT_APPROVED("not_approved"),
        UNREACHABLE("unreachable"),
        UNSUPPORTED("unsupported"),
        NO_OUTPUT("no_output"),
        UNREAD("unread"),
        READ("read"),
    }

    /** What the ADB step brought back: the dumpsys text only when [adb] is [Adb.READ]. */
    data class Dump(val adb: Adb, val text: String? = null)

    data class Result(val screens: List<Screen>, val adb: Adb, val geely: Boolean, val monjaro: Boolean = false) {
        fun withRole(role: Role): List<Screen> = screens.filter { roleOf(it, geely, monjaro) == role }
    }

    /** DiPlay's dashboard map, HUD map and HUD test window all open on this display of a Geely. */
    const val CLUSTER_DISPLAY_ID = GeelyClusterMap.DISPLAY_ID

    /** On a Geely, MConfig+ draws the HUD on the cluster's display from this row down. */
    const val HUD_TOP_ON_CLUSTER = 720

    /**
     * A Monjaro KX11's other two displays, both HDMI 1920×720. The display check's numbers, 2026-12-15: 3 showed
     * on the passenger screen, 1 on the centre screen over DiPlay's own window.
     */
    const val PASSENGER_DISPLAY_ID = 3
    const val ON_CENTER_DISPLAY_ID = 1

    /** A Monjaro's head unit calls itself `QUALCOMM KX11` (`qti/kx11_high`). */
    private const val MONJARO_BUILD_NAME = "kx11"

    /** Whether the head unit's build names say Monjaro KX11; other Geely cars number their displays their own way. */
    fun monjaro(buildIds: List<String?>): Boolean =
        buildIds.any { it?.contains(MONJARO_BUILD_NAME, ignoreCase = true) == true }

    /** A display some app or phone made: it can take any free number, so a number says nothing of it. */
    private val MADE_TYPES = setOf("VIRTUAL", "WIFI")

    private val HUD_NAME = Regex("""(?<![a-z])hud(?![a-z])|head[ _-]?up""", RegexOption.IGNORE_CASE)
    private val PASSENGER_NAME = Regex("""passenger|psngr|co[ _-]?driver|co[ _-]?pilot""", RegexOption.IGNORE_CASE)
    private val CLUSTER_NAME = Regex("""cluster|instrument|(?<![a-z])meter(?![a-z])""", RegexOption.IGNORE_CASE)

    /**
     * A name says more than a number: a display called HUD is the HUD whatever its number. The cluster's number
     * is a Geely fact and the passenger screen's and on-centre display's are Monjaro facts, so elsewhere only a
     * name gives a display a role. Every extra Monjaro display is called "HDMI", so there the numbers are all there is.
     */
    fun roleOf(screen: Screen, geely: Boolean, monjaro: Boolean = false): Role = when {
        HUD_NAME.containsMatchIn(screen.name) -> Role.HUD
        PASSENGER_NAME.containsMatchIn(screen.name) -> Role.PASSENGER
        screen.id == Display.DEFAULT_DISPLAY -> Role.CENTER
        // No type check: DiPlay itself opens its cluster windows on display 2, and the emulator's is VIRTUAL.
        geely && screen.id == CLUSTER_DISPLAY_ID -> Role.CLUSTER
        CLUSTER_NAME.containsMatchIn(screen.name) -> Role.CLUSTER
        monjaro && screen.type !in MADE_TYPES && screen.id == PASSENGER_DISPLAY_ID -> Role.PASSENGER
        monjaro && screen.type !in MADE_TYPES && screen.id == ON_CENTER_DISPLAY_ID -> Role.ON_CENTER
        else -> Role.OTHER
    }

    /** The displays Android lets this app use. */
    fun visibleScreens(context: Context): List<Screen> {
        val manager = context.getSystemService(DisplayManager::class.java) ?: return emptyList()
        return manager.displays.map { display ->
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION") display.getRealMetrics(metrics)
            Screen(
                id = display.displayId,
                name = display.name.orEmpty(),
                width = metrics.widthPixels,
                height = metrics.heightPixels,
                densityDpi = metrics.densityDpi,
                refreshHz = display.refreshRate,
                state = stateName(display.state),
                type = typeName(display),
                flags = flagNames(display.flags),
                visibleToApps = true,
            )
        }
    }

    fun result(visible: List<Screen>, dump: Dump, geely: Boolean, monjaro: Boolean = false): Result {
        val dumped = dump.text?.takeIf { dump.adb == Adb.READ }?.let(::parseDumpsys).orEmpty()
        val adb = if (dump.adb == Adb.READ && dumped.isEmpty()) Adb.UNREAD else dump.adb
        return Result(merge(visible, dumped), adb, geely, monjaro)
    }

    /** The apps' view and dumpsys's, one entry per display; dumpsys knows the type, owner and hidden ones. */
    fun merge(visible: List<Screen>, dumped: List<Screen>): List<Screen> {
        val byId = visible.filter { it.id != null }.associateBy { it.id }
        val merged = dumped.map { screen ->
            val seen = byId[screen.id] ?: return@map screen
            screen.copy(refreshHz = seen.refreshHz ?: screen.refreshHz, visibleToApps = true)
        }
        val dumpedIds = dumped.mapNotNull { it.id }.toSet()
        return (merged + visible.filter { it.id !in dumpedIds })
            .sortedWith(compareBy<Screen> { it.id == null }.thenBy { it.id ?: Int.MAX_VALUE })
    }

    /**
     * `dumpsys display`: each logical display's `mBaseDisplayInfo` (Android 9 to 11 order their fields
     * differently), then the display devices that no logical display uses.
     */
    fun parseDumpsys(text: String): List<Screen> {
        val logical = LinkedHashMap<Int, Screen>()
        val devices = mutableListOf<Screen>()
        var id: Int? = null
        for (line in text.lineSequence()) {
            DISPLAY_ID.find(line)?.let { id = it.groupValues[1].toIntOrNull() }
            val current = id
            if (line.contains("mBaseDisplayInfo=DisplayInfo{") && current != null && current !in logical) {
                info(line, current)?.let { logical[current] = it }
            }
            // Android 11 can print a device on the previous device's last line.
            val device = line.indexOf("DisplayDeviceInfo{")
            if (device >= 0) device(line.substring(device))?.let(devices::add)
        }
        val used = logical.values.mapNotNull { it.uniqueId }.toSet()
        return logical.values.toList() + devices.filter { it.uniqueId !in used }
    }

    private val DISPLAY_ID = Regex("""^\s*mDisplayId=(\d+)""")
    private val INFO_NAME = Regex("""DisplayInfo\{"([^"]*)"""")
    private val DEVICE_NAME = Regex("""DisplayDeviceInfo\{"([^"]*)":""")
    private val REAL = Regex("""\breal (\d+) x (\d+)""")
    private val DEVICE_SIZE = Regex("""uniqueId="[^"]*", (\d+) x (\d+)""")
    private val DENSITY = Regex("""\bdensity (\d+)""")
    private val ACTIVE_MODE = Regex("""\bmode(?:Id)? (\d+)""")
    private val MODE = Regex("""\{id=(\d+), [^}]*fps=([\d.]+)""")
    private val STATE = Regex("""\bstate (\w+)""")
    private val TYPE = Regex("""\btype (\w+)""")
    private val FLAG = Regex("""\bFLAG_[A-Z_]+""")
    private val OWNER = Regex("""\bowner ([\w.]+)""")
    private val UNIQUE_ID = Regex("""uniqueId[ =]"([^"]*)"""")

    private fun info(line: String, id: Int): Screen? {
        val name = INFO_NAME.find(line)?.groupValues?.get(1) ?: return null
        val size = REAL.find(line) ?: return null
        return screen(line, id, name, size)
    }

    private fun device(line: String): Screen? {
        val name = DEVICE_NAME.find(line)?.groupValues?.get(1) ?: return null
        val size = DEVICE_SIZE.find(line) ?: return null
        return screen(line, null, name, size)
    }

    private fun screen(line: String, id: Int?, name: String, size: MatchResult): Screen? {
        val width = size.groupValues[1].toIntOrNull() ?: return null
        val height = size.groupValues[2].toIntOrNull() ?: return null
        return Screen(
            id = id,
            name = name,
            width = width,
            height = height,
            densityDpi = DENSITY.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: 0,
            refreshHz = refresh(line),
            state = STATE.find(line)?.groupValues?.get(1).orEmpty(),
            type = TYPE.find(line)?.groupValues?.get(1).orEmpty(),
            flags = FLAG.findAll(line).map { it.value }.distinct().toList(),
            owner = OWNER.find(line)?.groupValues?.get(1)?.takeIf { it != "null" },
            uniqueId = UNIQUE_ID.find(line)?.groupValues?.get(1),
        )
    }

    /** The active mode's rate; the first listed mode's when the active one is not named. */
    private fun refresh(line: String): Float? {
        val modes = MODE.findAll(line).associate { it.groupValues[1] to it.groupValues[2].toFloatOrNull() }
        val active = ACTIVE_MODE.find(line)?.groupValues?.get(1)
        return modes[active] ?: modes.values.firstOrNull()
    }

    /**
     * The type apps are not given: without it an emulator's or a phone's display that took number 1 or 3 would
     * get a Monjaro role. Empty when Android hides it.
     */
    private fun typeName(display: Display): String = runCatching {
        typeName(Display::class.java.getMethod("getType").invoke(display) as Int, Build.VERSION.SDK_INT)
    }.getOrDefault("")

    /** `Display.getType()` as `dumpsys display` prints it; Android 10 renamed built-in and HDMI. */
    fun typeName(type: Int, sdk: Int): String = when (type) {
        1 -> if (sdk >= Build.VERSION_CODES.Q) "INTERNAL" else "BUILT_IN"
        2 -> if (sdk >= Build.VERSION_CODES.Q) "EXTERNAL" else "HDMI"
        3 -> "WIFI"
        4 -> "OVERLAY"
        5 -> "VIRTUAL"
        else -> ""
    }

    fun stateName(state: Int): String = when (state) {
        Display.STATE_OFF -> "OFF"
        Display.STATE_ON -> "ON"
        Display.STATE_DOZE -> "DOZE"
        Display.STATE_DOZE_SUSPEND -> "DOZE_SUSPEND"
        Display.STATE_VR -> "VR"
        Display.STATE_ON_SUSPEND -> "ON_SUSPEND"
        else -> "UNKNOWN"
    }

    fun flagNames(flags: Int): List<String> = listOf(
        Display.FLAG_SECURE to "FLAG_SECURE",
        Display.FLAG_SUPPORTS_PROTECTED_BUFFERS to "FLAG_SUPPORTS_PROTECTED_BUFFERS",
        Display.FLAG_PRIVATE to "FLAG_PRIVATE",
        Display.FLAG_PRESENTATION to "FLAG_PRESENTATION",
        Display.FLAG_ROUND to "FLAG_ROUND",
    ).filter { (bit, _) -> flags and bit != 0 }.map { it.second }

    /** Only the head unit's own panels: a wireless or virtual display can carry the name of someone's TV or phone. */
    private val NAMED_TYPES = setOf("BUILT_IN", "INTERNAL", "OVERLAY")

    /**
     * Lines for the session log, so a diagnostic report carries the check: a header, then one line per display,
     * each well under the redactor's 700 characters. No unique ids (they name hardware), and a name only where
     * it cannot be a person's device.
     */
    fun logLines(result: Result): List<String> {
        val total = result.screens.size
        val make = when {
            result.monjaro -> "monjaro"
            result.geely -> "geely"
            else -> "other"
        }
        val header = "Display check: adb=${result.adb.logName} make=$make displays=$total"
        return listOf(header) + result.screens.mapIndexed { index, screen ->
            fun line(owner: Boolean, name: Boolean) = "Display check ${index + 1}/$total: " + listOfNotNull(
                "id=${screen.id ?: "-"}",
                "${screen.width}x${screen.height}",
                "${screen.densityDpi}dpi",
                screen.refreshHz?.let { String.format(Locale.US, "%.0fHz", it) },
                screen.state.ifEmpty { null },
                screen.type.ifEmpty { null },
                if (screen.visibleToApps) "apps" else "hidden",
                "role=${roleOf(screen, result.geely, result.monjaro).logName}",
                screen.owner?.takeIf { owner }?.let { "owner $it" },
                screen.name.takeIf { name && screen.type in NAMED_TYPES }?.let { "\"$it\"" },
            ).joinToString(" ")
            // A name or owner the redactor refuses would cost the whole line: drop the name, then the owner too.
            listOf(line(owner = true, name = true), line(owner = true, name = false))
                .firstOrNull { DiagnosticRedactor.redact(it) == it } ?: line(owner = false, name = false)
        }
    }
}
