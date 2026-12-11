package app.stow.server.testing

import org.mariadb.jdbc.MariaDbDataSource
import org.testcontainers.DockerClientFactory
import org.testcontainers.mariadb.MariaDBContainer
import org.testcontainers.utility.DockerImageName
import java.sql.Connection
import java.sql.DriverManager
import javax.sql.DataSource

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

    /** A plain (unpooled) [DataSource] for the test database, for code that takes one, such as migrations. */
    fun dataSource(): DataSource =
        MariaDbDataSource(target.url).apply {
            setUser(target.user)
            setPassword(target.password)
        }

    /**
     * Makes the test database empty (AC-3): drops every table and view in the
     * connection's current schema, Flyway's history table included. It only
     * works on the schema of [target], and refuses unless that schema's name
     * contains "test" and is not a MariaDB system schema, so it cannot touch
     * any other database.
     */
    fun dropAllTables() {
        connect().use { connection ->
            val schema = currentSchema(connection)
            check(schema.isSafeToEmpty()) {
                "Refusing to drop tables in schema '$schema': only a test database (name containing 'test') " +
                    "may be emptied."
            }
            dropAll(connection, schema, objectsIn(connection, schema))
            check(objectsIn(connection, schema).isEmpty()) { "Test schema '$schema' is not empty after dropping." }
        }
    }

    private val SYSTEM_SCHEMAS = setOf("mysql", "information_schema", "performance_schema", "sys")

    private fun String.isSafeToEmpty(): Boolean {
        val notSystem = lowercase() !in SYSTEM_SCHEMAS
        return isNotBlank() && notSystem && contains("test", ignoreCase = true)
    }

    private fun dropAll(
        connection: Connection,
        schema: String,
        objects: List<Pair<String, String>>,
    ) {
        val statements =
            objects.map { (name, type) ->
                val kind = if (type == "VIEW") "VIEW" else "TABLE"
                "DROP $kind IF EXISTS ${quoted(schema)}.${quoted(name)}"
            }
        connection.createStatement().use { statement ->
            statement.execute("SET FOREIGN_KEY_CHECKS = 0")
            try {
                statements.forEach(statement::execute)
            } finally {
                statement.execute("SET FOREIGN_KEY_CHECKS = 1")
            }
        }
    }

    private fun quoted(identifier: String): String = "`" + identifier.replace("`", "``") + "`"

    private fun currentSchema(connection: Connection): String =
        connection.createStatement().use { statement ->
            statement.executeQuery("SELECT DATABASE()").use { rows ->
                check(rows.next()) { "No current schema" }
                checkNotNull(rows.getString(1)) { "The test database URL must name a database." }
            }
        }

    private fun objectsIn(
        connection: Connection,
        schema: String,
    ): List<Pair<String, String>> =
        connection
            .prepareStatement("SELECT TABLE_NAME, TABLE_TYPE FROM information_schema.TABLES WHERE TABLE_SCHEMA = ?")
            .use { query ->
                query.setString(1, schema)
                query.executeQuery().use { rows ->
                    buildList {
                        while (rows.next()) add(rows.getString(1) to rows.getString(2))
                    }
                }
            }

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
