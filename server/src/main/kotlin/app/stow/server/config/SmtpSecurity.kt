package app.stow.server.config

/**
 * How the server talks to its SMTP server (`STOW_SMTP_SECURITY`, AC-2, AC-5).
 * The certificate of the SMTP server is always checked.
 */
enum class SmtpSecurity {
    /** Plain connection upgraded with STARTTLS; nothing is sent if the server does not offer it. The default. */
    STARTTLS,

    /** Implicit TLS from the first byte (SMTPS, usually port 465). */
    TLS,

    /** Plain SMTP without encryption, only for a local relay on the same host or network. */
    NONE,
}
