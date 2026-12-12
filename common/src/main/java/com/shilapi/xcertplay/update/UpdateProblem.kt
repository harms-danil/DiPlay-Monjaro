package com.shilapi.xcertplay.update

import java.io.IOException
import java.net.UnknownHostException

/** An HTTP answer outside 2xx. [rateLimited]: GitHub refused because this address used up its hourly checks. */
internal class UpdateHttpException(val url: String, val status: Int, val rateLimited: Boolean) :
    IOException("Request to $url failed: $status")

internal class UpdateTooLargeException(url: String) : IOException("Download from $url is too large")

internal class UpdateNoSpaceException(val needed: Long, val free: Long) :
    IOException("Not enough space: $needed bytes needed, $free free")

internal class UpdateChecksumException(name: String) : IOException("Checksum mismatch for $name")

/** The release's SHA256SUMS.txt has no line for its APK: no download could ever be checked. */
internal class UpdateUnlistedException(name: String) : IOException("SHA256SUMS.txt does not list $name")

/** Why a check or download failed, in the words the driver sees. */
internal enum class UpdateProblem(val diagnostic: String) {
    NO_INTERNET("no internet"),
    GITHUB_UNREACHABLE("GitHub not responding"),
    RATE_LIMIT("GitHub rate limit"),
    CORRUPT("damaged file"),
    LOW_SPACE("low space"),
    OTHER("other"),
    ;

    companion object {
        /** [internet]: a validated internet network was there when the request failed. */
        fun of(failure: Throwable, internet: Boolean): UpdateProblem = when {
            failure is UpdateNoSpaceException || noSpace(failure) -> LOW_SPACE
            failure is UpdateChecksumException -> CORRUPT
            failure is UpdateHttpException && failure.rateLimited -> RATE_LIMIT
            failure is UpdateHttpException && failure.status >= 500 -> GITHUB_UNREACHABLE
            failure is UpdateHttpException || failure is UpdateTooLargeException || failure is UpdateUnlistedException -> OTHER
            !internet || failure is UnknownHostException -> NO_INTERNET
            failure is IOException -> GITHUB_UNREACHABLE
            else -> OTHER
        }

        // The kernel's "No space left on device" reaches Java as a plain IOException.
        private fun noSpace(failure: Throwable): Boolean =
            generateSequence(failure) { it.cause }.take(5).any { cause ->
                cause.message?.let { "ENOSPC" in it || "No space left" in it } == true
            }
    }
}

/** Retries a download step after a network failure, as long as another try can help. */
internal object UpdateRetry {
    const val ATTEMPTS = 5
    const val WAIT_MILLIS = 15_000L

    fun retryable(failure: Throwable): Boolean = when (failure) {
        is UpdateHttpException -> failure.status >= 500 || failure.status == 408
        is UpdateTooLargeException, is UpdateNoSpaceException, is UpdateChecksumException, is UpdateUnlistedException -> false
        is IOException -> failure.message?.let { "ENOSPC" in it || "No space left" in it } != true
        else -> false
    }

    /** [onRetry] gets the number of the next attempt, from 2 to [attempts], before the wait. */
    fun <T> run(
        attempts: Int = ATTEMPTS,
        waitMillis: Long = WAIT_MILLIS,
        sleep: (Long) -> Unit = Thread::sleep,
        onRetry: (next: Int, attempts: Int, failure: Throwable) -> Unit = { _, _, _ -> },
        block: () -> T,
    ): T {
        var attempt = 1
        while (true) {
            try {
                return block()
            } catch (failure: IOException) {
                if (attempt >= attempts || !retryable(failure)) throw failure
                attempt++
                onRetry(attempt, attempts, failure)
                sleep(waitMillis)
            }
        }
    }
}
