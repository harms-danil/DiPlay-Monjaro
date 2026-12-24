package com.shilapi.xcertplay.update

import android.content.Context
import android.util.Log

/** The changes of the installed version and the ones before it: CHANGELOG.md, packed by common/build.gradle.kts. */
internal object Changelog {
    /** [date] is as in the file, 2026-12-24; [notes] is the section's text without its title. */
    data class Version(val number: String, val date: String, val notes: String)

    internal const val FILE = "CHANGELOG.md"
    private const val SHOWN = 10
    private val TITLE = Regex("# DiPlay (\\d+(?:\\.\\d+)+)(?: — (\\d{4}-\\d{2}-\\d{2}))?\\s*")

    /** Newest first; empty when the file is missing. */
    fun load(context: Context): List<Version> = runCatching {
        context.assets.open(FILE).bufferedReader().use { parse(it.readText()) }
    }.onFailure { Log.w("DiPlay-Update", "no list of changes", it) }.getOrDefault(emptyList())

    internal fun parse(text: String, limit: Int = SHOWN): List<Version> {
        val versions = mutableListOf<Version>()
        val lines = text.replace("\r", "").lines()
        var index = 0
        while (index < lines.size && versions.size < limit) {
            val title = TITLE.matchEntire(lines[index++]) ?: continue
            val notes = lines.drop(index).takeWhile { !it.startsWith("# ") }
            index += notes.size
            versions += Version(title.groupValues[1], title.groupValues[2], notes.joinToString("\n").trim())
        }
        return versions
    }
}
