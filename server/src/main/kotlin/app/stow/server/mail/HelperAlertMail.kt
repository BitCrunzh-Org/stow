package app.stow.server.mail

/**
 * The email to a helper about alerts (spec 005 AC-38): that something in the
 * user's plan may need them, and a link. It never says what or which task
 * (design §8.5). The Danish texts are in `resources/mail/`.
 */
class HelperAlertMail private constructor(
    private val subjectTemplate: String,
    private val bodyTemplate: String,
) {
    /** The subject about the plan of the user called [nickname]. */
    fun subject(nickname: String): String = subjectTemplate.replace(WHOSE, genitive(nickname))

    /** The body, with [link] on a line of its own. */
    fun body(
        nickname: String,
        link: String,
    ): String =
        // The nickname last: the user chose it, and it may look like a placeholder.
        bodyTemplate.replace(LINK, link).replace(WHOSE, genitive(nickname))

    companion object {
        private const val WHOSE = "{whose}"
        private const val LINK = "{link}"

        /** The endings after which Danish writes the genitive with an apostrophe alone. */
        private const val S_SOUNDS = "sxz"

        /** Loads the texts from the classpath; fails at start-up if one is missing or lacks a placeholder. */
        fun load(): HelperAlertMail {
            val subject = mailText("helper-alert-subject.txt").trim()
            val body = mailText("helper-alert-body.txt")
            check(subject.hasOnce(WHOSE) && !subject.contains('\n')) { "Alert mail subject must be a line with $WHOSE" }
            check(body.hasOnce(WHOSE) && body.hasOnce(LINK)) { "Alert mail body must hold $WHOSE and $LINK once each" }
            return HelperAlertMail(subject, body)
        }

        private fun genitive(nickname: String): String {
            val endsInS = nickname.lastOrNull()?.lowercaseChar()?.let { it in S_SOUNDS } == true
            return nickname + if (endsInS) "'" else "s"
        }
    }
}
