package app.stow.server.mail

/** The text of [name] in `resources/mail/`; fails when it is missing. */
internal fun mailText(name: String): String =
    checkNotNull(Mailer::class.java.classLoader.getResource("mail/$name")) { "Missing resource mail/$name" }
        .readText(Charsets.UTF_8)

/** Whether this text holds [placeholder] exactly once. */
internal fun String.hasOnce(placeholder: String): Boolean = split(placeholder).size == 2
