package app.stow.server.auth

import java.security.SecureRandom
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.ArrayDeque
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Rate limits on sign-in link requests (AC-9, ADR-0009): at most
 * [limitPerAddress] links per normalised email address and [limitPerIp] per
 * client IP address within any [WINDOW] (a sliding window on [clock]).
 *
 * Every request with a usable address counts against its address, whether or
 * not the address has an account, so a 429 reveals nothing about accounts
 * (AC-5). A request is only counted when it is allowed, that is when a link is
 * actually made and mailed, so one key never holds more than its limit.
 *
 * Privacy (design §8): the state is kept in memory only and holds no raw IP
 * addresses or email addresses. Each key is an HMAC-SHA256 of the value under
 * a random key made when the process starts and never stored, so the keys
 * cannot be turned back into addresses, not even by guessing, once the
 * process is gone. Keys whose requests have all left the window are dropped.
 * A restart therefore resets the limits, which is acceptable for a single
 * self-hosted instance.
 */
class LinkRateLimiter(
    private val limitPerAddress: Int,
    private val limitPerIp: Int,
    private val clock: Clock,
) {
    private val mac: Mac =
        Mac.getInstance(HMAC).apply {
            init(SecretKeySpec(ByteArray(KEY_BYTES).also(SecureRandom()::nextBytes), HMAC))
        }
    private val byAddress = HashMap<String, ArrayDeque<Instant>>()
    private val byIp = HashMap<String, ArrayDeque<Instant>>()
    private var lastSweep: Instant = Instant.MIN

    /**
     * Returns true and counts the request when neither [email] (normalised)
     * nor [clientIp] is over its limit; returns false and counts nothing
     * otherwise.
     */
    @Synchronized
    fun tryAcquire(
        email: String,
        clientIp: String,
    ): Boolean {
        val now = clock.instant()
        val windowStart = now - WINDOW
        sweep(now, windowStart)
        val address = byAddress.getOrPut(key("address", email)) { ArrayDeque() }.prune(windowStart)
        val ip = byIp.getOrPut(key("ip", clientIp)) { ArrayDeque() }.prune(windowStart)
        val allowed = address.size < limitPerAddress && ip.size < limitPerIp
        if (allowed) {
            address.addLast(now)
            ip.addLast(now)
        }
        return allowed
    }

    private fun key(
        kind: String,
        value: String,
    ): String = Base64.getEncoder().encodeToString(mac.doFinal("$kind:$value".toByteArray(Charsets.UTF_8)))

    /** Drops every key without a request in the window, at most once per [WINDOW]. */
    private fun sweep(
        now: Instant,
        windowStart: Instant,
    ) {
        if (lastSweep.isAfter(windowStart)) return
        lastSweep = now
        listOf(byAddress, byIp).forEach { map -> map.values.removeIf { it.prune(windowStart).isEmpty() } }
    }

    private fun ArrayDeque<Instant>.prune(windowStart: Instant): ArrayDeque<Instant> {
        while (isNotEmpty() && !peekFirst().isAfter(windowStart)) removeFirst()
        return this
    }

    companion object {
        /** The length of the rate-limit window (AC-9: per hour). */
        val WINDOW: Duration = Duration.ofHours(1)
        private const val HMAC = "HmacSHA256"
        private const val KEY_BYTES = 32
    }
}
