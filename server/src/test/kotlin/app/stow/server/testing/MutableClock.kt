package app.stow.server.testing

import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicReference

/**
 * A [Clock] that tests move by hand (plan 002: "now" comes from an injected
 * `java.time.Clock`). Copies made with [withZone] share the same "now".
 */
class MutableClock private constructor(
    private val now: AtomicReference<Instant>,
    private val zone: ZoneId,
) : Clock() {
    constructor(start: Instant) : this(AtomicReference(start), ZoneOffset.UTC)

    override fun getZone(): ZoneId = zone

    override fun withZone(zone: ZoneId): Clock = MutableClock(now, zone)

    override fun instant(): Instant = now.get()

    fun advanceBy(duration: Duration) {
        now.updateAndGet { it + duration }
    }

    /** Sets "now" to [instant], for scenarios told as times of day. */
    fun setTo(instant: Instant) {
        now.set(instant)
    }
}
