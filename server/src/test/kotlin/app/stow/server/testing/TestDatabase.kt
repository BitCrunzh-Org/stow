package app.stow.server.testing

import org.testcontainers.DockerClientFactory
import org.testcontainers.mariadb.MariaDBContainer
import org.testcontainers.utility.DockerImageName
import java.sql.Connection
import java.sql.DriverManager

/**
 * Test fixture (plan 002 "Test strategy", AC-1, ADR-0005): the real MariaDB
 * that server integration tests run against. Never an in-memory stand-in.
 *
 * - When `STOW_TEST_DB_URL` is set, that database is used, with
 *   `STOW_TEST_DB_USER` and `STOW_TEST_DB_PASSWORD`. This is for machines
 *   without Docker, for example a local MariaDB.
 * - Otherwise MariaDB 11.4 is started once per test JVM with Testcontainers.
 *   Ryuk (Testcontainers' reaper) removes the container when the JVM exits.
 * - If neither is possible the tests fail with a message saying what to set.
 *   They are never skipped, so CI cannot pass without a database.
 */
object TestDatabase {
    const val MARIADB_IMAGE = "mariadb:11.4"
    const val URL_VARIABLE = "STOW_TEST_DB_URL"
    const val USER_VARIABLE = "STOW_TEST_DB_USER"
    const val PASSWORD_VARIABLE = "STOW_TEST_DB_PASSWORD"

    /** How to reach the test database. */
    data class Target(
        val url: String,
        val user: String,
        val password: String,
    ) {
        override fun toString(): String = "Target(url=$url, user=$user, password=***)"
    }

    val target: Target by lazy { resolve(System.getenv()) }

    /** Where the database came from, for test output: "environment" or "testcontainers". */
    var source: String = "unresolved"
        private set

    fun connect(): Connection = DriverManager.getConnection(target.url, target.user, target.password)

    private fun resolve(env: Map<String, String>): Target {
        val url = env[URL_VARIABLE]?.takeIf { it.isNotBlank() }
        if (url != null) {
            source = "environment"
            return Target(
                url = url,
                user = env[USER_VARIABLE].orEmpty(),
                password = env[PASSWORD_VARIABLE].orEmpty(),
            )
        }
        check(DockerClientFactory.instance().isDockerAvailable) {
            "Server tests need a real MariaDB. Docker is not available, so set $URL_VARIABLE " +
                "(and $USER_VARIABLE, $PASSWORD_VARIABLE) to a MariaDB test database."
        }
        val container = MariaDBContainer(DockerImageName.parse(MARIADB_IMAGE))
        container.start()
        source = "testcontainers"
        return Target(url = container.jdbcUrl, user = container.username, password = container.password)
    }
}
