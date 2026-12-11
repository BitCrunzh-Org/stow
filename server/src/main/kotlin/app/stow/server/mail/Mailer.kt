package app.stow.server.mail

/** Sends plain-text email (AC-5). */
interface Mailer {
    /**
     * Sends a plain-text message with [subject] and [body] to [to]. Blocks
     * until the mail server has accepted it and throws when it cannot be sent.
     */
    fun send(
        to: String,
        subject: String,
        body: String,
    )
}
