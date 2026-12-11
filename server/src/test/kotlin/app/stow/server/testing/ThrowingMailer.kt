package app.stow.server.testing

import app.stow.server.mail.Mailer
import java.io.IOException

/**
 * A [Mailer] whose mail server always refuses. The failure message holds the
 * address and [MESSAGE_MARKER], as real mail-server errors can (design §8.6),
 * so tests can check neither reaches the log.
 */
class ThrowingMailer : Mailer {
    override fun send(
        to: String,
        subject: String,
        body: String,
    ): Unit = throw IOException("550 5.1.1 <$to>: mailbox unavailable $MESSAGE_MARKER")

    companion object {
        const val MESSAGE_MARKER = "Mail-Error-Marker-Q7"
    }
}
