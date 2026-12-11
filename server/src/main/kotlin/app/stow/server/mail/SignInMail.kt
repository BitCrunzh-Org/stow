package app.stow.server.mail

/**
 * The sign-in email (AC-5): a fixed Danish subject and text from
 * `resources/mail/`, with the link as the only part that changes. Nothing
 * about the address, its account or its plan goes into it (design §8.5).
 */
class SignInMail private constructor(
    val subject: String,
    private val bodyTemplate: String,
) {
    /** The body with [link] in place of the `{link}` placeholder. */
    fun body(link: String): String = bodyTemplate.replace(PLACEHOLDER, link)

    companion object {
        private const val PLACEHOLDER = "{link}"

        /** Loads the text from the classpath; fails at start-up if it is missing or has no single placeholder. */
        fun load(): SignInMail {
            val subject = resource("mail/sign-in-link-subject.txt").trim()
            val body = resource("mail/sign-in-link-body.txt")
            check(subject.isNotEmpty() && !subject.contains('\n')) { "Sign-in mail subject must be one line" }
            check(body.split(PLACEHOLDER).size == 2) { "Sign-in mail body must hold $PLACEHOLDER exactly once" }
            return SignInMail(subject, body)
        }

        private fun resource(path: String): String =
            checkNotNull(SignInMail::class.java.classLoader.getResource(path)) { "Missing resource $path" }
                .readText(Charsets.UTF_8)
    }
}
