package app.stow.server.testing

import org.slf4j.Logger
import org.slf4j.LoggerFactory

/**
 * Collects every event that reaches the Logback root logger while it is open,
 * whatever appenders the server's `logback.xml` configures.
 *
 * Logback is only on the server's runtime classpath, so its classes are
 * reached by reflection: a `ch.qos.logback.core.read.ListAppender` is added to
 * the root logger and removed again by [close].
 */
class LogCapture : AutoCloseable {
    private val root = LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME)
    private val appenderType = Class.forName("ch.qos.logback.core.read.ListAppender")
    private val appenderInterface = Class.forName("ch.qos.logback.core.Appender")
    private val appender = appenderType.getDeclaredConstructor().newInstance()

    init {
        appenderType.getMethod("start").invoke(appender)
        root.javaClass.getMethod("addAppender", appenderInterface).invoke(root, appender)
    }

    /** One captured event: its level, logger name and formatted message, and [text] as [LogCapture.text] gives it. */
    data class Event(
        val level: String,
        val logger: String,
        val message: String,
        val text: String,
    )

    /** Every captured event as text: level, logger, message, arguments and any exception with its causes. */
    fun text(): String = events().joinToString("\n") { it.text }

    /** Every captured event, oldest first. */
    fun events(): List<Event> {
        val events = synchronized(appender) { (appenderType.getField("list").get(appender) as List<*>).toList() }
        return events.map { event ->
            val type = requireNotNull(event).javaClass
            Event(
                level = type.getMethod("getLevel").invoke(event).toString(),
                logger = type.getMethod("getLoggerName").invoke(event).toString(),
                message =
                    type
                        .getMethod("getFormattedMessage")
                        .invoke(event)
                        ?.toString()
                        .orEmpty(),
                text = render(event),
            )
        }
    }

    override fun close() {
        root.javaClass.getMethod("detachAppender", appenderInterface).invoke(root, appender)
        appenderType.getMethod("stop").invoke(appender)
    }

    private fun render(event: Any): String {
        val type = event.javaClass
        val level = type.getMethod("getLevel").invoke(event)
        val logger = type.getMethod("getLoggerName").invoke(event)
        val message = type.getMethod("getFormattedMessage").invoke(event)
        val arguments = (type.getMethod("getArgumentArray").invoke(event) as Array<*>?).orEmpty().joinToString()
        val mdc = type.getMethod("getMDCPropertyMap").invoke(event)
        val throwable = renderThrowable(type.getMethod("getThrowableProxy").invoke(event))
        return "$level $logger - $message [$arguments] $mdc $throwable"
    }

    private fun renderThrowable(proxy: Any?): String {
        if (proxy == null) return ""
        val type = proxy.javaClass
        val className = type.getMethod("getClassName").invoke(proxy)
        val message = type.getMethod("getMessage").invoke(proxy)
        val cause = renderThrowable(type.getMethod("getCause").invoke(proxy))
        return "$className: $message; caused by: $cause"
    }
}
