package com.shilapi.xcertplay

import android.content.Context
import android.media.AudioManager
import com.shilapi.xcertplay.adb.AdbKeys
import com.shilapi.xcertplay.adb.LocalAdb

/**
 * Read-only: the head unit's sound settings, for the diagnostic report.
 *
 * A driver heard CarPlay music a little worse than the car's own Bluetooth music (Geely Monjaro,
 * 2026-12-08). The music data is similar on both paths (AAC), so the difference is likely the car's own
 * processing per source: equaliser, loudness or volume offsets. Which settings the firmware keeps, and under
 * which names, is unknown; this collects the candidates so a later version can compare and offer to match
 * them. It never writes a setting.
 */
internal object CarAudioProbe {
    private const val TIMEOUT_MS = 10_000
    private const val PATTERN = "audio|sound|eq|loud|bass|treble|middle|balance|fade|surround|dsp|effect|" +
        "volume|tone|music|a2dp|bluetooth_media|source"

    /** One shell line; every part only reads. */
    internal fun command(): String = listOf(
        "echo '# settings system'; settings list system | grep -iE '$PATTERN' | head -n 80",
        "echo '# settings global'; settings list global | grep -iE '$PATTERN' | head -n 60",
        "echo '# settings secure'; settings list secure | grep -iE '$PATTERN' | head -n 40",
        "echo '# props'; getprop | grep -iE 'audio|dsp|eq|sound|effect' | head -n 60",
        "echo '# effects'; dumpsys media.audio_flinger | grep -iE 'Effect|Output thread|Sample rate|HAL format' | head -n 40",
    ).joinToString("; ")

    /** Blocking; for the report thread. Never asks for ADB approval. */
    fun report(context: Context): String = buildString {
        val audio = context.getSystemService(AudioManager::class.java)
        appendLine("Android output: sampleRate=${audio?.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)} " +
            "framesPerBuffer=${audio?.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)} " +
            "musicVolume=${runCatching { "${audio?.getStreamVolume(AudioManager.STREAM_MUSIC)}/" +
                "${audio?.getStreamMaxVolume(AudioManager.STREAM_MUSIC)}" }.getOrDefault("unknown")}")
        val output = runCatching {
            LocalAdb(AdbKeys.load(context)).use { adb ->
                val access = adb.connect(mayAsk = false)
                if (access != LocalAdb.Access.READY) "ADB access=$access" else adb.shell(command(), TIMEOUT_MS)
            }
        }.getOrElse { "failed ${it.javaClass.simpleName}" }
        append(output?.trim()?.ifEmpty { "no output" } ?: "no output")
    }
}
