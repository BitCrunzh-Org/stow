package app.stow.server.mail

import app.stow.server.config.ServerConfig
import app.stow.server.config.SmtpSecurity
import jakarta.mail.Message
import jakarta.mail.Session
import jakarta.mail.Transport
import jakarta.mail.internet.InternetAddress
import jakarta.mail.internet.MimeMessage
import java.util.Date
import java.util.Properties

/**
 * A [Mailer] that sends over SMTP with Jakarta Mail (Eclipse Angus; plan 002
 * module `mail`), using the SMTP settings of [config].
 *
 * - [SmtpSecurity.STARTTLS] requires STARTTLS: when the server does not offer
 *   it, nothing is sent, not even the password, and [send] throws.
 * - [SmtpSecurity.TLS] uses implicit TLS (SMTPS).
 * - [SmtpSecurity.NONE] uses plain SMTP, for a local relay.
 *
 * With TLS the server's certificate and host name are always checked. It
 * signs in with `AUTH` when the server offers it. Debug output stays off, so
 * the password and the message never reach the log.
 */
class SmtpMailer(
    private val config: ServerConfig,
) : Mailer {
    private val session: Session = Session.getInstance(properties(config))

    override fun send(
        to: String,
        subject: String,
        body: String,
    ) {
        val message =
            MimeMessage(session).apply {
                setFrom(InternetAddress(config.mailFrom, true))
                setRecipient(Message.RecipientType.TO, InternetAddress(to, true))
                setSubject(subject, UTF_8)
                setText(body, UTF_8)
                sentDate = Date()
            }
        Transport.send(message, config.smtpUser, config.smtpPassword)
    }

    private companion object {
        const val UTF_8 = "UTF-8"
        const val TIMEOUT_MS = "10000"

        fun properties(config: ServerConfig): Properties =
            Properties().apply {
                put("mail.transport.protocol", "smtp")
                put("mail.smtp.host", config.smtpHost)
                put("mail.smtp.port", config.smtpPort.toString())
                put("mail.smtp.from", config.mailFrom)
                put("mail.smtp.auth", "true")
                put("mail.smtp.connectiontimeout", TIMEOUT_MS)
                put("mail.smtp.timeout", TIMEOUT_MS)
                put("mail.smtp.writetimeout", TIMEOUT_MS)
                put("mail.smtp.ssl.checkserveridentity", "true")
                when (config.smtpSecurity) {
                    SmtpSecurity.STARTTLS -> {
                        put("mail.smtp.starttls.enable", "true")
                        put("mail.smtp.starttls.required", "true")
                    }

                    SmtpSecurity.TLS -> {
                        put("mail.smtp.ssl.enable", "true")
                    }

                    SmtpSecurity.NONE -> {
                        put("mail.smtp.starttls.enable", "false")
                    }
                }
            }
    }
}
