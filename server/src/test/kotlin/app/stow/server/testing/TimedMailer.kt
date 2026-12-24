package app.stow.server.testing

import app.stow.server.mail.Mailer
import java.io.IOException
import java.time.Clock
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * A [Mailer] that keeps every message with the time it was sent by [clock] (spec 005 T-22). It refuses those to the
 * addresses in [refused], with a message that holds everything about the mail, as real mail-server errors can.
 */
class TimedMailer(
    private val clock: Clock,
) : Mailer {
    data class Mail(
        val to: String,
        val subject: String,
        val body: String,
        val at: Instant,
    )

    private val mails = CopyOnWriteArrayList<Mail>()
    private val refusals = AtomicInteger()

    @Volatile
    var refused: Set<String> = emptySet()

    /** Runs while a message to the address it is given is being sent. */
    @Volatile
    var whileSending: (to: String) -> Unit = {}

    /** How many messages have been refused. */
    val refusedCount: Int get() = refusals.get()

    fun sentTo(address: String): List<Mail> = mails.filter { it.to == address }

    /** Every address that got a message. */
    val addresses: Set<String> get() = mails.map { it.to }.toSet()

    override fun send(
        to: String,
        subject: String,
        body: String,
    ) {
        whileSending(to)
        if (to in refused) {
            refusals.incrementAndGet()
            throw IOException("550 5.1.1 <$to>: refused $MESSAGE_MARKER $subject $body")
        }
        mails += Mail(to, subject, body, clock.instant())
    }

    companion object {
        const val MESSAGE_MARKER = "Mail-Error-Marker-W3"
    }
}
