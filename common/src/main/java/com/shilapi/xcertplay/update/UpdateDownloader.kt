package com.shilapi.xcertplay.update

import java.io.File
import java.net.URL
import java.net.URLConnection

/**
 * Downloads a release's APK into a folder of its own tag and checks it against the release's SHA256SUMS.txt.
 * An interrupted download stays as `<apk>.part` and continues where it stopped, at the next try or the next tap;
 * a network failure is retried [attempts] times, [waitMillis] apart. A file that fails its checksum is downloaded
 * once more from the start. Folders of other releases are removed. One download runs at a time in the process.
 */
internal class UpdateDownloader(
    private val root: File,
    private val openConnection: (URL) -> URLConnection,
    private val attempts: Int = UpdateRetry.ATTEMPTS,
    private val waitMillis: Long = UpdateRetry.WAIT_MILLIS,
    private val sleep: (Long) -> Unit = Thread::sleep,
    private val freeSpace: (File) -> Long = { it.usableSpace },
) {
    interface Listener {
        fun progress(percent: Int) {}
        fun retrying(next: Int, attempts: Int, waitSeconds: Int) {}
        fun verifying() {}
    }

    fun fetch(release: UpdateRelease, listener: Listener): File = synchronized(LOCK) {
        val directory = File(root, folder(release.tagName))
        root.listFiles()?.filter { it != directory }?.forEach { it.deleteRecursively() }
        directory.mkdirs()
        val checksumsFile = File(directory, UpdateCatalog.CHECKSUMS_FILE)
        retrying(listener) { UpdateClient.download(release.checksumsUrl, checksumsFile, openConnection) { _, _ -> } }
        val expected = UpdateChecksums.parse(checksumsFile.readText())
        val apk = File(directory, release.apkName)
        // Before any APK byte: a release that lists no checksum for it could never pass.
        if (release.apkName !in expected) {
            apk.delete()
            File(apk.path + UpdateClient.PART_SUFFIX).delete()
            throw UpdateUnlistedException(release.apkName)
        }
        // A download that finished earlier, but was never installed.
        if (apk.isFile) {
            listener.verifying()
            if (UpdateChecksums.matches(expected, release.apkName, UpdateChecksums.sha256Hex(apk))) return apk
            apk.delete()
        }
        repeat(2) {
            var reported = -1
            retrying(listener) {
                UpdateClient.downloadResumable(release.apkUrl, apk, openConnection, freeSpace) { written, total ->
                    val percent = total?.takeIf { it > 0 }?.let { (written * 100 / it).toInt() } ?: return@downloadResumable
                    if (percent != reported) {
                        reported = percent
                        listener.progress(percent)
                    }
                }
            }
            listener.verifying()
            if (UpdateChecksums.matches(expected, release.apkName, UpdateChecksums.sha256Hex(apk))) return apk
            // A resumed part of another build under the same tag, or damage on the way: start over once.
            apk.delete()
        }
        throw UpdateChecksumException(release.apkName)
    }

    private fun <T> retrying(listener: Listener, block: () -> T): T =
        UpdateRetry.run(attempts, waitMillis, sleep, { next, total, _ ->
            listener.retrying(next, total, (waitMillis / 1000).toInt())
        }, block)

    internal companion object {
        private val LOCK = Any()

        /** A folder name from a tag such as `v1.0.14`; the tag comes from the network. */
        fun folder(tagName: String): String =
            tagName.replace(Regex("[^A-Za-z0-9._-]"), "_").trim('.').ifEmpty { "release" }.take(64)
    }
}
