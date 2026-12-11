package moe.okay.hermes_master.core.network

import kotlin.math.roundToLong
import kotlin.random.Random
import moe.okay.hermes_master.core.model.GatewayCloseCodes

/**
 * Exact heartbeat, liveness probe, timeout, and AWS Full Jitter reconnect policy
 * matching `docs/HERMES_API_CONTRACT.md` Section 10.
 */
object HermesReconnectPolicy {
    const val DEFAULT_CONNECT_TIMEOUT_MS: Long = 15_000L
    const val DEFAULT_REQUEST_TIMEOUT_MS: Long = 120_000L
    const val APPROVAL_RESPOND_TIMEOUT_MS: Long = 300_000L
    const val REPLAY_REQUEST_TIMEOUT_MS: Long = 10_000L

    const val DEFAULT_HEARTBEAT_INTERVAL_MS: Long = 15_000L
    const val DEFAULT_HEARTBEAT_DEADLINE_MS: Long = 45_000L
    const val LATE_TICK_INTERVALS: Double = 1.5

    const val LIVENESS_PROBE_TIMEOUT_MS: Long = 5_000L
    const val LIVENESS_REPROBE_DELAY_MS: Long = 3_000L
    const val LIVENESS_PROBE_FAILURE_STREAK: Int = 2

    const val DEFAULT_BASE_DELAY_MS: Long = 300L
    const val DEFAULT_CAP_MS: Long = 15_000L
    const val RECONNECT_STABLE_OPEN_MS: Long = 5_000L

    fun isFatalCloseCode(code: Int): Boolean = code in GatewayCloseCodes.FATAL_CODES

    /**
     * AWS Full Jitter: `randomFraction * min(capMs, baseMs * 2^attempt)`.
     */
    fun computeDelayMs(
        attempt: Int,
        randomFraction: Double = Random.nextDouble(),
        baseDelayMs: Long = DEFAULT_BASE_DELAY_MS,
        capMs: Long = DEFAULT_CAP_MS,
    ): Long {
        val clampedAttempt = attempt.coerceIn(0, 20)
        val clampedRandom = randomFraction.coerceIn(0.0, 1.0)
        val multiplier = 1L shl clampedAttempt
        val exponential = if (baseDelayMs > Long.MAX_VALUE / multiplier) {
            capMs
        } else {
            minOf(capMs, baseDelayMs * multiplier)
        }
        return (clampedRandom * exponential.toDouble()).roundToLong().coerceIn(0L, capMs)
    }

    fun shouldResetAttempts(openDurationMs: Long): Boolean = openDurationMs >= RECONNECT_STABLE_OPEN_MS
}
