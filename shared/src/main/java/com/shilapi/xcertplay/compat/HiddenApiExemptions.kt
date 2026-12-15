package com.shilapi.xcertplay.compat

import android.os.Build
import java.lang.reflect.Method

/**
 * Hidden API exemptions for this process, on Android 9 and 10 only, where meta-reflection reaches
 * VMRuntime.setHiddenApiExemptions. That call replaces the whole list, so every caller adds its prefixes
 * here and the union is set each time: a second caller must not undo the first one's exemption.
 *
 * An exemption lasts for the process's life and DiPlay's process also runs CarPlay, so each caller names
 * only the members it uses, never a bare "L" or a whole package.
 */
object HiddenApiExemptions {
    private val list = ExemptionList(::applyToRuntime)

    /** Whether [prefixes] are exempted now; false off Android 9 and 10 or when the runtime refuses. */
    fun add(vararg prefixes: String, sdk: Int = Build.VERSION.SDK_INT): Boolean = add(prefixes, sdk, list)

    internal fun add(prefixes: Array<out String>, sdk: Int, to: ExemptionList): Boolean =
        sdk in Build.VERSION_CODES.P..Build.VERSION_CODES.Q && to.add(prefixes)

    private fun applyToRuntime(all: Array<String>): Boolean = runCatching {
        val forName = Class::class.java.getDeclaredMethod("forName", String::class.java)
        val getDeclaredMethod = Class::class.java.getDeclaredMethod(
            "getDeclaredMethod", String::class.java, arrayOf<Class<*>>()::class.java)
        val vmRuntime = forName.invoke(null, "dalvik.system.VMRuntime") as Class<*>
        val getRuntime = getDeclaredMethod.invoke(vmRuntime, "getRuntime", null) as Method
        val setExemptions = getDeclaredMethod.invoke(
            vmRuntime, "setHiddenApiExemptions", arrayOf<Class<*>>(Array<String>::class.java)) as Method
        setExemptions.invoke(getRuntime.invoke(null), all)
        true
    }.getOrDefault(false)
}

/** The union of every caller's prefixes, handed whole to [apply]; unchanged when [apply] refuses. */
internal class ExemptionList(private val apply: (Array<String>) -> Boolean) {
    private val granted = linkedSetOf<String>()

    @Synchronized
    fun add(prefixes: Array<out String>): Boolean {
        val next = LinkedHashSet(granted).apply { addAll(prefixes) }
        if (!apply(next.toTypedArray())) return false
        granted.clear()
        granted.addAll(next)
        return true
    }

    @Synchronized
    fun granted(): List<String> = granted.toList()
}
