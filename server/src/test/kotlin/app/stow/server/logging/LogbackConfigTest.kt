package app.stow.server.logging

import app.stow.server.testing.RequestLogSupport.REQUEST_LOGGER
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test

/**
 * T-11 (AC-23; design §8.6): the production Logback configuration,
 * `server/src/main/resources/logback.xml`, loaded with Logback's own
 * `JoranConfigurator` into a fresh `LoggerContext`.
 *
 * Contract assumed here (for the implementer):
 * - The log directory comes from `${STOW_LOG_DIR}` in `logback.xml`; Logback
 *   resolves it from a system property or an environment variable of that
 *   name (the tests set the system property). The default when it is unset
 *   is the implementer's choice.
 * - Log files are written by a `RollingFileAppender` with a
 *   `TimeBasedRollingPolicy` (or a subclass, such as size-and-time) whose
 *   file name pattern rolls over once a day and whose `maxHistory` is 7.
 *   Every rolling appender in the configuration does so, and writes under
 *   `STOW_LOG_DIR`.
 * - The request log ([REQUEST_LOGGER]) is enabled at INFO and reaches the
 *   log files.
 * - No DEBUG (or TRACE) is enabled for the root logger, the server, Ktor,
 *   Exposed, HikariCP, Flyway, db-scheduler or the MariaDB driver.
 * - The configuration loads without Logback errors.
 *
 * Logback is only on the server's runtime classpath, so its classes are
 * reached by reflection (as in `LogCapture`).
 */
class LogbackConfigTest {
    companion object {
        const val LOG_DIR_VARIABLE = "STOW_LOG_DIR"
        private const val STATUS_ERROR = 2

        /** Loggers that must not run at DEBUG: they may log SQL values, URLs, headers or bodies. */
        val QUIET_LOGGERS =
            listOf(
                "ROOT",
                "app.stow",
                "app.stow.server",
                "io.ktor",
                "io.ktor.server",
                "io.ktor.server.routing",
                "io.ktor.server.plugins.calllogging",
                "io.ktor.server.auth",
                "io.netty",
                "Exposed",
                "org.jetbrains.exposed",
                "com.zaxxer.hikari",
                "org.flywaydb",
                "com.github.kagkarlsson.scheduler",
                "org.mariadb.jdbc",
            )
    }

    private val configFile = File("src/main/resources/logback.xml")
    private lateinit var logDir: Path
    private var previousLogDir: String? = null
    private var context: Any? = null

    @BeforeTest
    fun pointLogsAtTempDir() {
        logDir = Files.createTempDirectory("stow-logs").toAbsolutePath()
        previousLogDir = System.getProperty(LOG_DIR_VARIABLE)
        System.setProperty(LOG_DIR_VARIABLE, logDir.toString())
    }

    @AfterTest
    fun restore() {
        context?.let { call(it, "stop") }
        previousLogDir?.let { System.setProperty(LOG_DIR_VARIABLE, it) } ?: System.clearProperty(LOG_DIR_VARIABLE)
        logDir.toFile().deleteRecursively()
    }

    @Test
    fun `AC-23 the production logback config loads without errors`() {
        val loaded = configured()
        val statuses = call(requireNotNull(call(loaded, "getStatusManager")), "getCopyOfStatusList") as List<*>
        val errors =
            statuses.filterNotNull().filter { call(it, "getLevel") == STATUS_ERROR }.map { call(it, "getMessage") }
        errors.shouldBeEmpty()
    }

    @Test
    fun `AC-23 log files roll over daily and are kept 7 days`() {
        val loaded = configured()
        val rolling = rollingAppenders(loaded)
        withClue("rolling file appenders in logback.xml") { rolling.shouldNotBeEmpty() }
        rolling.forEach { appender ->
            val name = call(appender, "getName")
            val policy = call(appender, "getRollingPolicy")
            withClue("$name rolling policy is time based") {
                policy shouldNotBe null
                Class.forName("ch.qos.logback.core.rolling.TimeBasedRollingPolicy").isInstance(policy) shouldBe true
            }
            withClue("$name maxHistory") { call(requireNotNull(policy), "getMaxHistory") shouldBe 7 }
            val pattern = call(requireNotNull(policy), "getFileNamePattern") as String
            withClue("$name file name pattern '$pattern' rolls over daily") {
                periodicityOf(pattern, loaded) shouldBe "TOP_OF_DAY"
            }
        }
    }

    @Test
    fun `AC-23 log files are written under STOW_LOG_DIR`() {
        val loaded = configured()
        val rolling = rollingAppenders(loaded)
        withClue("rolling file appenders in logback.xml") { rolling.shouldNotBeEmpty() }
        rolling.forEach { appender ->
            val name = call(appender, "getName")
            val pattern = call(requireNotNull(call(appender, "getRollingPolicy")), "getFileNamePattern") as String
            withClue("$name archives '$pattern' under $logDir") { isUnderLogDir(pattern) shouldBe true }
            (call(appender, "getFile") as String?)?.let { file ->
                withClue("$name active file '$file' under $logDir") { isUnderLogDir(file) shouldBe true }
            }
        }
    }

    @Test
    fun `AC-23 request-log lines reach the log files`() {
        val loaded = configured()
        val probe = "GET /health 200 7ms probe-Qz42"
        val logger = requireNotNull(call(loaded, "getLogger", REQUEST_LOGGER))
        withClue("$REQUEST_LOGGER enabled at INFO") { call(logger, "isInfoEnabled") shouldBe true }
        call(logger, "info", probe)
        call(loaded, "stop")
        context = null

        val written =
            logDir
                .toFile()
                .walkTopDown()
                .filter { it.isFile }
                .filter { file -> file.readText().contains(probe) }
                .toList()
        withClue("a log file under $logDir holds the request-log line") { written.shouldNotBeEmpty() }
    }

    @Test
    fun `AC-23 no logger that may log SQL values, URLs or bodies runs at DEBUG`() {
        val loaded = configured()
        QUIET_LOGGERS.forEach { name ->
            val logger = requireNotNull(call(loaded, "getLogger", name))
            withClue("$name has DEBUG enabled") { call(logger, "isDebugEnabled") shouldBe false }
        }
    }

    // ---- reflection over Logback ----

    /** A fresh `LoggerContext` configured from the production `logback.xml`. */
    private fun configured(): Any {
        withClue("production config at ${configFile.absolutePath}") { configFile.isFile shouldBe true }
        val loaded = Class.forName("ch.qos.logback.classic.LoggerContext").getDeclaredConstructor().newInstance()
        context = loaded
        // Only SLF4J's normal start-up gives a context its MDC adapter; without one, appenders drop every event.
        call(loaded, "setMDCAdapter", org.slf4j.MDC.getMDCAdapter())
        val configurator =
            Class.forName("ch.qos.logback.classic.joran.JoranConfigurator").getDeclaredConstructor().newInstance()
        call(configurator, "setContext", loaded)
        call(configurator, "doConfigure", configFile)
        return loaded
    }

    /** Every `RollingFileAppender` attached to any logger, also inside wrappers such as `AsyncAppender`. */
    private fun rollingAppenders(loaded: Any): List<Any> {
        val rollingType = Class.forName("ch.qos.logback.core.rolling.RollingFileAppender")
        val loggers = (call(loaded, "getLoggerList") as List<*>).filterNotNull()
        return loggers.flatMap(::attached).distinct().filter(rollingType::isInstance)
    }

    private fun attached(owner: Any): List<Any> {
        val attachable = Class.forName("ch.qos.logback.core.spi.AppenderAttachable")
        if (!attachable.isInstance(owner)) return emptyList()
        val appenders = (call(owner, "iteratorForAppenders") as Iterator<*>).asSequence().filterNotNull().toList()
        return appenders + appenders.flatMap(::attached)
    }

    /** The `PeriodicityType` name of the primary `%d` token in a file name [pattern], as Logback computes it. */
    private fun periodicityOf(
        pattern: String,
        loaded: Any,
    ): String {
        val contextType = Class.forName("ch.qos.logback.core.Context")
        val fileNamePattern =
            Class
                .forName("ch.qos.logback.core.rolling.helper.FileNamePattern")
                .getConstructor(String::class.java, contextType)
                .newInstance(pattern, loaded)
        val converter = call(fileNamePattern, "getPrimaryDateTokenConverter")
        withClue("'$pattern' has a %d date token") { converter shouldNotBe null }
        val datePattern = call(requireNotNull(converter), "getDatePattern") as String
        val calendar =
            Class
                .forName("ch.qos.logback.core.rolling.helper.RollingCalendar")
                .getConstructor(String::class.java)
                .newInstance(datePattern)
        return call(calendar, "getPeriodicityType").toString()
    }

    private fun isUnderLogDir(path: String): Boolean =
        Path
            .of(path)
            .toAbsolutePath()
            .normalize()
            .startsWith(logDir)

    /** Calls the public method [name] of [target] whose parameters accept [args]. */
    private fun call(
        target: Any,
        name: String,
        vararg args: Any,
    ): Any? {
        val method =
            target.javaClass.methods.first { method ->
                method.name == name &&
                    method.parameterCount == args.size &&
                    method.parameterTypes.zip(args).all { (type, arg) -> type.isInstance(arg) }
            }
        return method.invoke(target, *args)
    }
}
