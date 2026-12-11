package app.stow.server.testing

import java.io.BufferedReader
import java.io.Closeable
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.io.Writer
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * A tiny SMTP server for testing `SmtpMailer` (plan 002 "Test strategy": a
 * plain socket server written in the test, no extra library).
 *
 * It speaks just enough SMTP: greeting `220`, `EHLO`/`HELO`, `AUTH PLAIN`
 * (with or without an initial response), `MAIL FROM`, `RCPT TO`, `DATA`,
 * `RSET`, `NOOP` and `QUIT`. Its `EHLO` answer offers `AUTH PLAIN` only, so
 * it never offers STARTTLS. `AUTH` succeeds only with [user] and [password].
 *
 * Every command line is kept in [commands] and every accepted message in
 * [messages]. Bytes are read as ISO-8859-1 so the raw message survives
 * unchanged (the mailer sends 7-bit MIME, as no `8BITMIME` is offered).
 */
class SmtpStub(
    private val user: String,
    private val password: String,
) : Closeable {
    data class Message(
        val mailFrom: String,
        val recipients: List<String>,
        val authenticatedUser: String?,
        /** The message as sent after `DATA`, with dot-stuffing removed and CRLF line ends. */
        val data: String,
    )

    private val server = ServerSocket(0, BACKLOG, InetAddress.getLoopbackAddress())
    private val receivedCommands = CopyOnWriteArrayList<String>()
    private val receivedMessages = CopyOnWriteArrayList<Message>()

    val host: String = server.inetAddress.hostAddress
    val port: Int = server.localPort

    /** Every command line received, in order (`DATA` content excluded). */
    val commands: List<String> get() = receivedCommands.toList()

    /** Every message the stub accepted with `250` after `DATA`. */
    val messages: List<Message> get() = receivedMessages.toList()

    init {
        thread(isDaemon = true, name = "smtp-stub-$port") {
            while (!server.isClosed) {
                // accept() fails once close() was called.
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                thread(isDaemon = true, name = "smtp-stub-session") { socket.use(::serve) }
            }
        }
    }

    override fun close() = server.close()

    private class Session {
        var authenticatedUser: String? = null
        var mailFrom: String? = null
        val recipients = mutableListOf<String>()

        fun reset() {
            mailFrom = null
            recipients.clear()
        }
    }

    private fun serve(socket: Socket) {
        val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.ISO_8859_1))
        val writer = OutputStreamWriter(socket.getOutputStream(), Charsets.ISO_8859_1)
        val session = Session()
        writer.reply("220 smtp-stub ESMTP")
        while (true) {
            val line = reader.readLine() ?: return
            receivedCommands += line
            val verb = line.substringBefore(' ').uppercase()
            val argument = line.substringAfter(' ', "")
            when (verb) {
                "EHLO" -> {
                    writer.reply("250-smtp-stub", "250 AUTH PLAIN")
                }

                "HELO" -> {
                    writer.reply("250 smtp-stub")
                }

                "AUTH" -> {
                    authenticate(argument, reader, writer, session)
                }

                "MAIL" -> {
                    session.mailFrom = address(argument)
                    writer.reply("250 2.1.0 OK")
                }

                "RCPT" -> {
                    session.recipients += address(argument)
                    writer.reply("250 2.1.5 OK")
                }

                "DATA" -> {
                    receiveData(reader, writer, session)
                }

                "RSET" -> {
                    session.reset()
                    writer.reply("250 2.0.0 OK")
                }

                "NOOP" -> {
                    writer.reply("250 2.0.0 OK")
                }

                "QUIT" -> {
                    writer.reply("221 2.0.0 Bye")
                    return
                }

                else -> {
                    writer.reply("502 5.5.2 Command not implemented")
                }
            }
        }
    }

    private fun authenticate(
        argument: String,
        reader: BufferedReader,
        writer: Writer,
        session: Session,
    ) {
        val mechanism = argument.substringBefore(' ').uppercase()
        if (mechanism != "PLAIN") {
            writer.reply("504 5.5.4 Mechanism not supported")
            return
        }
        val initial = argument.substringAfter(' ', "")
        val encoded =
            initial.ifEmpty {
                writer.reply("334 ")
                reader.readLine().orEmpty().also { receivedCommands += "<auth response>" }
            }
        val parts = String(Base64.getDecoder().decode(encoded.trim()), Charsets.UTF_8).split('\u0000')
        val (givenUser, givenPassword) = parts.takeLast(2).let { it.getOrElse(0) { "" } to it.getOrElse(1) { "" } }
        if (givenUser == user && givenPassword == password) {
            session.authenticatedUser = givenUser
            writer.reply("235 2.7.0 Authentication succeeded")
        } else {
            writer.reply("535 5.7.8 Authentication credentials invalid")
        }
    }

    private fun receiveData(
        reader: BufferedReader,
        writer: Writer,
        session: Session,
    ) {
        val from = session.mailFrom
        if (from == null || session.recipients.isEmpty()) {
            writer.reply("503 5.5.1 Need MAIL and RCPT first")
            return
        }
        writer.reply("354 End data with <CR><LF>.<CR><LF>")
        val lines = mutableListOf<String>()
        while (true) {
            val line = reader.readLine() ?: return
            if (line == ".") break
            lines += if (line.startsWith("..")) line.substring(1) else line
        }
        receivedMessages +=
            Message(
                mailFrom = from,
                recipients = session.recipients.toList(),
                authenticatedUser = session.authenticatedUser,
                data = lines.joinToString("\r\n", postfix = "\r\n"),
            )
        session.reset()
        writer.reply("250 2.0.0 Queued")
    }

    /** `FROM:<a@b> SIZE=1` or `TO:<a@b>` -> `a@b`. */
    private fun address(argument: String): String = argument.substringAfter('<').substringBefore('>')

    private fun Writer.reply(vararg lines: String) {
        lines.forEach { write(it + "\r\n") }
        flush()
    }

    private companion object {
        const val BACKLOG = 10
    }
}
