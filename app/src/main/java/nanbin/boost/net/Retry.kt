package nanbin.boost.net

import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.min
import kotlin.random.Random

/**
 * PROTOCOL 9.2: exponential backoff with jitter.
 *
 * delay = min(cap, base * 2^(attempt-1)) + jitter, jitter uniform in
 * [0, min(1000, 0.2 * delay)].
 */
object Retry {
    const val BASE_MS = 1_000L
    const val CAP_MS = 30_000L

    fun delayMs(attempt: Int, base: Long = BASE_MS, cap: Long = CAP_MS): Long {
        val safeAttempt = attempt.coerceIn(1, 16)
        val exp = base * (1L shl (safeAttempt - 1))
        val capped = min(cap, exp)
        val jitterMax = min(1_000L, (capped * 0.2).toLong())
        val jitter = if (jitterMax <= 0L) 0L else Random.nextLong(0, jitterMax + 1)
        return capped + jitter
    }

    /** Honours a Retry-After header given in seconds or as an HTTP date. */
    fun retryAfterMs(header: String?, nowMs: Long = System.currentTimeMillis()): Long? {
        if (header.isNullOrBlank()) return null
        val seconds = header.trim().toLongOrNull()
        if (seconds != null) return seconds.coerceAtLeast(0) * 1000L
        return try {
            val parsed = ZonedDateTime.parse(header, DateTimeFormatter.RFC_1123_DATE_TIME)
            val diff = parsed.toInstant().toEpochMilli() - nowMs
            if (diff <= 0) 0L else diff
        } catch (e: Exception) {
            null
        }
    }

    /** HTTP status codes the protocol allows to retry. */
    fun retryableStatus(code: Int): Boolean = when (code) {
        408, 429, 500, 502, 503, 504 -> true
        else -> false
    }
}
