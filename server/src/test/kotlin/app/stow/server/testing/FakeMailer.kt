package app.stow.server.testing

import app.stow.server.mail.Mailer
import java.util.concurrent.CopyOnWriteArrayList

/** A [Mailer] that keeps every message instead of sending it (plan 002 "Test strategy"). */
class FakeMailer : Mailer {
    data class Mail(
        val to: String,
        val subject: String,
        val body: String,
    )

    private val mails = CopyOnWriteArrayList<Mail>()

    /** Every message handed to this mailer, oldest first. */
    val sent: List<Mail> get() = mails.toList()

    override fun send(
        to: String,
        subject: String,
        body: String,
    ) {
        mails += Mail(to, subject, body)
    }
}
